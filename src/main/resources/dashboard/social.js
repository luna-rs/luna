import {Choices} from './choices.js';
import {LiveList, addressOf, create, label, setText} from './dom.js';
import {number} from './format.js';
import {GroupedLayout, Springs, around, circlesOf, feelingsByPersonality, groupsOf, isBad, mutual, relationsOf, strengthOf,
  viewOf} from './graph.js';
import {Grid} from './grid.js';
import {InsightPage} from './insight.js';
import {MapView} from './view.js';

const REFRESH_SECONDS = 120;

/**
 * How long the layout may work before the browser draws again, in milliseconds.
 */
const WORK_MILLIS = 12;

/**
 * How long a step of the springs is, in milliseconds, and how many of them a slow browser catches up with at most.
 */
const STEP_MILLIS = 1000 / 60;
const MOST_STEPS = 4;

const CALM = matchMedia('(prefers-reduced-motion: reduce)');

const GRUDGE = '#e2574c';
const LIKING = '#338ced';

/**
 * How many people have their name beside them, unless there is room for all.
 */
const NAMED = 12;

/**
 * How many people can all have their name beside them.
 */
const ALL_NAMED = 45;

/**
 * How many ties can all have an arrow that tells who feels it. With more, only those of the one under the pointer do.
 */
const ALL_ARROWS = 400;

/**
 * The least size of what is shown, in steps of the layout, so that two people do not fill the window.
 */
const LEAST_WIDTH = 320;
const LEAST_HEIGHT = 200;

/**
 * The ways to look at the ties, with the first one for a start. Those with `kinds` can be narrowed down to grudges or
 * likings.
 */
const VIEWS = [
  {name: 'resented', title: 'Most resented'},
  {name: 'liked', title: 'Best liked'},
  {name: 'mutual', title: 'Mutual', kinds: true},
  {name: 'circles', title: 'Circles'},
  {name: 'online', title: 'Online now', kinds: true},
  {name: 'all', title: 'Everybody', kinds: true},
];

/**
 * The colors of the largest circles of friends. The others share the last one.
 */
const CIRCLE_COLORS = ['#fbb315', '#3fb68b', '#c77dff', '#4cc9f0', '#ff8c61', '#9aa2b2'];

/**
 * How many members of a circle its entry names.
 */
const CIRCLE_NAMES = 4;

/**
 * The least strengths to choose from.
 */
const STRENGTHS = ['', '0.1', '0.2', '0.4'];

/**
 * How many entries each ranking has.
 */
const RANKED = 6;

/**
 * The pixels for a step of the layout from which on everybody has their name beside them.
 */
const NAMING_ZOOM = 2.5;

/**
 * What last happened between two people, told by the one who remembers it.
 */
const DEALINGS = {
  KILLED_ME: 'was killed by them',
  CHASED_ME: 'was chased off by them',
  SCAMMED_ME: 'was scammed by them',
  LURED_ME: 'was lured by them',
  KILLED_THEM: 'killed them',
  GREETED_ME: 'was greeted by them',
  TRADED: 'traded with them',
  SEEN_AROUND: 'is often near them',
  TALKED: 'talked with them',
  PARTNERED: 'worked with them',
  TEAMED: 'was on a team with them',
  HEARD_ABOUT: 'was warned about them',
};

const canvas = document.getElementById('social-canvas');

/**
 * Who knows whom, as a graph of everybody that a bot feels something about.
 */
export class SocialPage extends InsightPage {

  #chosenView = VIEWS[0].name;

  #kind = 'all';

  /**
   * The least strength of a tie as a text, or an empty string for any.
   */
  #least = '';

  /**
   * What everybody feels about everybody, whatever is shown.
   */
  #relations = [];

  /**
   * The name of the chosen one, or an empty string.
   */
  #who = '';

  /**
   * What the graph shows, or undefined before the first answer.
   */
  #graph;

  /**
   * What {@link #graph} was made from.
   */
  #made = {};

  #pointed;

  /**
   * The place of the one who is being dragged, or undefined.
   */
  #held;

  #frame;

  /**
   * The next frame of the springs, while they move.
   */
  #bounce;

  #kinds;

  #views;

  #strength = this.find('#social-strength');

  #temper = new Grid(this.find('#social-temper'), ({personality}) => personality, [
    {title: 'Personality', text: ({personality}) => label(personality),
      hint: ({people}) => `${number(people)} ${people === 1 ? 'bot' : 'bots'} with ties`},
    {title: 'Resented by', number: true, text: ({resented}) => resented.toFixed(1)},
    {title: 'Resents', number: true, text: ({resents}) => resents.toFixed(1)},
    {title: 'Liked by', number: true, text: ({liked}) => liked.toFixed(1)},
  ], 'No bot feels anything about anybody yet.');

  #view = new MapView(canvas, {
    hovered: (markers, point) => this.#point(markers[0]?.place, point),
    clicked: markers => {
      // Until a new picture is there, the old one can hold people who are gone.
      if (this.#graph?.layout.resting) {
        this.#choose(this.#graph.relations[markers[0]?.place]?.person.name ?? '');
      }
    },
    grabbed: ({place}) => this.#grab(place),
    moved: () => {},
  });

  #tip = this.find('#social-point');

  #search = this.find('#social-search');

  #names = this.find('#social-names');

  #person = this.find('#social-person');

  #rankings = this.find('#social-rankings');

  #feels = new LiveList(this.find('#person-feels'), ({name}) => name, () => new Tie(name => this.#choose(name)));

  #felt = new LiveList(this.find('#person-felt'), ({name}) => name, () => new Tie(name => this.#choose(name)));

  #lists = Object.fromEntries(['known', 'resented', 'liked', 'feuds', 'friends', 'circles'].map(name =>
      [name, new LiveList(this.find(`#social-${name}`), ({key}) => key, () => new Ranked(who => this.#choose(who)))]));

  constructor(signedOut) {
    super('social', REFRESH_SECONDS, signedOut);
    this.#kinds = new Choices(this.find('#social-kinds'), [{name: 'all', title: 'All ties'},
      {name: 'grudges', title: 'Grudges'}, {name: 'likings', title: 'Likings'}], kind => {
      this.#kind = kind;
      this.refresh();
    });
    this.#views = new Choices(this.find('#social-views'), VIEWS, view => {
      this.#chosenView = view;
      // Whoever was chosen would hide the view.
      this.#who = '';
      this.refresh();
    });
    this.#strength.addEventListener('change', () => {
      this.#least = this.#strength.value;
      this.refresh();
    });
    this.#search.addEventListener('change', () => this.#choose(this.#search.value.trim()));
    this.find('#person-close').addEventListener('click', () => this.#choose(''));
    this.find('#social-zoom-in').addEventListener('click', () => this.#view.zoom(1.5));
    this.find('#social-zoom-out').addEventListener('click', () => this.#view.zoom(1 / 1.5));
    this.find('#social-fit').addEventListener('click', () => this.#view.fit());
  }

  get route() {
    return '/api/social';
  }

  get state() {
    // A kind that the view does not use is not a part of what is shown. With one, the view is named in any case.
    const used = this.#who !== '' || VIEWS.find(({name}) => name === this.#chosenView).kinds;
    const ties = used && this.#kind !== 'all' ? this.#kind : undefined;
    return {
      view: this.#chosenView === VIEWS[0].name && ties === undefined ? undefined : this.#chosenView,
      ties,
      least: this.#least,
      who: this.#who,
    };
  }

  set state({view, ties = 'all', least = '', who = ''}) {
    this.#kind = ['grudges', 'likings'].includes(ties) ? ties : 'all';
    // One kind of ties alone means all of that kind.
    this.#chosenView = VIEWS.find(({name}) => name === view)?.name ?? (this.#kind === 'all' ? VIEWS[0].name : 'all');
    this.#least = STRENGTHS.includes(least) ? least : '';
    this.#who = who;
  }

  hide() {
    super.hide();
    cancelAnimationFrame(this.#frame);
    this.#frame = undefined;
    this.#view.leave();
    cancelAnimationFrame(this.#bounce);
    this.#bounce = undefined;
    this.#graph?.springs?.settle();
  }

  #choose(name) {
    this.#who = name;
    this.refresh();
  }

  render() {
    const {people, ties, bots} = this.answer;
    this.#makeGraph();
    const {view, focus} = this.#graph;
    this.#views.show(focus === undefined ? this.#chosenView : undefined);
    this.find('#social-kinds').hidden = focus === undefined && !view.kinds;
    this.#kinds.show(this.#kind);
    this.#strength.value = this.#least;
    const loners = bots - people.filter(({personality}) => personality !== undefined).length;
    const groups = groupsOf(people.length, ties);
    setText(this.find('#social-summary'), `${number(people.length)} people, ${number(ties.length)} ties`);
    setText(this.find('#social-about'), this.#about());
    setText(this.find('#social-facts'), people.length === 0 ? 'No bot feels anything about anybody yet.'
        : `${Math.round(100 * ties.filter(isBad).length / ties.length)}% of all ties are grudges. `
            + `${number(groups.length)} separate ${groups.length === 1 ? 'group' : 'groups'}, `
            + `the largest with ${number(groups[0].length)} people. ${number(loners)} bots know nobody.`);
    this.#names.replaceChildren(...people.map(({name}) => create('option', {value: name})));
    if (document.activeElement !== this.#search) {
      this.#search.value = this.#who;
    }
    this.#showPerson(this.#relations.find(({person}) => person.name === this.#who));
    this.#showRankings(this.#relations);
    this.#temper.show(feelingsByPersonality(this.#relations));
    this.#work();
  }

  /**
   * Says what the graph shows.
   */
  #about() {
    const {there, ties, hubs, focus, view} = this.#graph;
    if (focus !== undefined) {
      return `Everybody that ${this.#who} has a tie with, and the ties between those. An arrow points at whom a feeling is `
          + 'about. Choose somebody else to go on from there.';
    }
    if (ties.length === 0) {
      return view.name === 'online' ? 'Nobody who is online feels anything about somebody else who is.'
          : view.name === 'circles' ? 'No circle of three or more friends has formed yet.'
          : 'There are no such ties.';
    }
    const all = this.answer.ties;
    switch (view.name) {
      case 'resented':
      case 'liked': {
        const bad = view.name === 'resented';
        const same = all.filter(tie => isBad(tie) === bad).length;
        return `The ${hubs.length} people with the most ${bad ? 'grudges against' : 'likings for'} them, and everybody who `
            + `feels that: ${number(ties.length)} of ${number(same)} ${bad ? 'grudges' : 'likings'} in the world.`;
      }
      case 'mutual':
        return `${number(there.length)} people who feel the same about each other: red pairs are feuds, blue ones friends.`;
      case 'circles':
        return `${number(there.length)} bots in ${number(circlesOf(this.answer.people).length)} circles of friends, which `
            + 'formed by themselves. Each of the largest has a color.';
      case 'online':
        return `${number(ties.length)} ties between ${number(there.length)} people who are online now.`;
      default:
        return `${number(ties.length)} ties between ${number(there.length)} people. Point at somebody to see only theirs, or `
            + 'click to see them alone.';
    }
  }

  /**
   * Chooses what to show and places everybody, unless the same people are shown with the same ties.
   */
  #makeGraph() {
    const {people, ties} = this.answer;
    const asked = JSON.stringify([this.#chosenView, this.#kind, this.#least, this.#who]);
    if (this.#made.answer === this.answer && this.#made.asked === asked) {
      return;
    }
    if (this.#made.answer !== this.answer) {
      this.#relations = relationsOf(people, ties);
    }
    const view = VIEWS.find(({name}) => name === this.#chosenView);
    const strong = ties.filter(tie => strengthOf(tie) >= Number(this.#least));
    const ofKind = strong.filter(tie => this.#kind === 'all' || isBad(tie) === (this.#kind === 'grudges'));
    const place = people.findIndex(({name}) => name === this.#who);
    const near = place < 0 ? [] : around(ofKind, place);
    const focus = near.length > 0 ? place : undefined;
    const {ties: shown, hubs} = focus !== undefined ? {ties: near, hubs: []}
        : viewOf(people, view.kinds ? ofKind : strong, view.name);
    const relations = relationsOf(people, shown);
    // Only those with a tie take part, and get a place of their own.
    const there = relations.filter(({feels, felt}) => feels.length + felt.length > 0).map(({place}) => place);
    const places = new Map(there.map((place, index) => [place, index]));
    const links = [...new Map(shown.map(({from, to}) =>
        [[from, to].sort((a, b) => a - b).join(), [places.get(from), places.get(to)]])).values()];
    const signature = JSON.stringify([there.map(place => people[place].name), links]);
    const same = signature === this.#made.signature;
    const layout = same ? this.#graph.layout
        : new GroupedLayout(there.length, links, this.#made.asked === asked ? this.#positionsOf(there) : []);
    const known = there.toSorted((a, b) => knownBy(relations[b]) - knownBy(relations[a]));
    const named = new Set(there.length <= ALL_NAMED ? there : hubs.length > 0 ? hubs : known.slice(0, NAMED));
    // Another question gets another picture, and the same one stays where it is.
    const fresh = this.#made.asked !== asked || this.#graph.fresh;
    this.#made = {answer: this.answer, asked, signature};
    // Places are only good for one answer.
    this.#pointed = undefined;
    this.#held = same && this.#held !== undefined ? there[this.#graph.places.get(this.#held)] : undefined;
    this.#graph = {people, view, focus, hubs, relations, there, places, ties: shown, links, layout, named, fresh,
      springs: same ? this.#graph.springs : undefined};
  }

  /**
   * Finds where people are in the graph that is shown now, so that it does not jump when a few ties change.
   *
   * @param there The places of the people in the last answer.
   */
  #positionsOf(there) {
    const {people, places, layout} = this.#graph;
    const positions = layout.positions;
    const byName = new Map([...places].map(([place, index]) => [people[place].name, positions[index]]));
    return there.map(place => byName.get(this.answer.people[place].name));
  }

  /**
   * Goes on with the layout until it rests, and then shows it. Until then the last picture stays.
   */
  #work() {
    const {layout} = this.#graph;
    if (layout.resting) {
      this.#draw();
      return;
    }
    this.#frame ??= requestAnimationFrame(() => {
      this.#frame = undefined;
      const {layout} = this.#graph;
      const start = performance.now();
      while (!layout.resting && performance.now() - start < WORK_MILLIS) {
        layout.step();
      }
      this.#work();
    });
  }

  #draw() {
    this.#graph.springs ??= new Springs(this.#graph.layout, this.#graph.links);
    if (this.#graph.fresh || this.#view.place === undefined) {
      this.#graph.fresh = false;
      this.#view.go(this.#scene());
    } else {
      this.#view.update(this.#scene());
    }
  }

  /**
   * Lets somebody be dragged, with everybody else moving around them.
   *
   * @param place The place of the one who is grabbed.
   * @returns {{pull: function(number, number): void, drop: function(): void}|undefined} What the {@link MapView} tells
   *     about them. It does nothing once there is another picture.
   */
  #grab(place) {
    const {springs, places} = this.#graph;
    const index = places.get(place);
    // Until a new picture is there, the old one can hold people who are gone.
    if (springs === undefined || index === undefined) {
      return undefined;
    }
    const pull = (x, y) => {
      if (this.#graph.springs === springs) {
        springs.hold(index, x, y);
        this.#animate();
      }
    };
    this.#held = place;
    pull(springs.x[index], springs.y[index]);
    return {
      pull,
      drop: () => {
        if (this.#graph.springs !== springs) {
          return;
        }
        this.#held = undefined;
        springs.drop();
        if (CALM.matches) {
          springs.settle();
        }
        this.#view.update(this.#scene());
      },
    };
  }

  /**
   * Moves everybody by the springs until they rest, as fast on every screen.
   */
  #animate() {
    if (this.#bounce !== undefined) {
      return;
    }
    let last = performance.now();
    const frame = now => {
      const {springs} = this.#graph;
      if (springs === undefined || springs.resting) {
        this.#bounce = undefined;
        return;
      }
      last = Math.max(last, now - MOST_STEPS * STEP_MILLIS);
      for (; now - last >= STEP_MILLIS; last += STEP_MILLIS) {
        springs.step();
      }
      this.#view.update(this.#scene());
      this.#bounce = requestAnimationFrame(frame);
    };
    this.#bounce = requestAnimationFrame(frame);
  }

  /**
   * The graph for the {@link MapView}. While somebody is pointed at or dragged, everybody they have no tie with fades.
   */
  #scene() {
    const {relations, there, places, ties, layout, springs, named, focus} = this.#graph;
    const chosen = this.#held ?? this.#pointed;
    const near = chosen === undefined ? undefined
        : new Set([chosen, ...[...relations[chosen].feels, ...relations[chosen].felt].map(({other}) => other)]);
    // Names must not disappear under others, so whoever has one is drawn last.
    const isNamed = place => near === undefined ? named.has(place) || place === focus || this.#view.zoomed >= NAMING_ZOOM : near.has(place);
    const inOrder = [...there.filter(place => !isNamed(place)), ...there.filter(isNamed)];
    const at = place => ({x: springs.x[places.get(place)], y: springs.y[places.get(place)]});
    return {
      plain: true,
      bounds: roomy(layout.bounds),
      images: [],
      markers: inOrder.map(place => ({place, ...at(place), draw: (context, x, y) => this.#drawPerson(context, x, y, {
        relation: relations[place],
        faded: near !== undefined && !near.has(place),
        chosen: place === chosen || place === focus,
        named: isNamed(place),
      })})),
      under: (context, pointOf) => {
        for (const tie of ties) {
          const one = at(tie.from);
          const other = at(tie.to);
          const from = pointOf(one.x, one.y);
          const to = pointOf(other.x, other.y);
          const touches = chosen === undefined || tie.from === chosen || tie.to === chosen;
          context.globalAlpha = touches ? 0.35 + 0.65 * Math.min(1, 2 * strengthOf(tie)) : 0.08;
          context.lineWidth = 1 + 2 * strengthOf(tie);
          context.strokeStyle = isBad(tie) ? GRUDGE : LIKING;
          context.beginPath();
          context.moveTo(from.x, from.y);
          context.lineTo(to.x, to.y);
          context.stroke();
          if (ties.length <= ALL_ARROWS || chosen !== undefined && touches) {
            drawArrow(context, from, to, radiusOf(relations[tie.to]));
          }
        }
      },
    };
  }

  /**
   * Draws somebody as a circle that is filled while they are online, or as a square if they are no bot. The size follows
   * how many people feel something about them.
   */
  #drawPerson(context, x, y, {relation, faded, chosen, named}) {
    const {person: {name, personality, online, circle}} = relation;
    const radius = radiusOf(relation);
    context.save();
    context.globalAlpha = faded ? 0.2 : 1;
    context.beginPath();
    if (personality === undefined) {
      context.rect(x - radius, y - radius, 2 * radius, 2 * radius);
    } else {
      context.arc(x, y, radius, 0, 2 * Math.PI);
    }
    context.fillStyle = online ? '#e8ebf1' : '#14171e';
    context.fill();
    const colored = circle !== undefined && this.#graph.view.name === 'circles' && this.#graph.focus === undefined;
    context.lineWidth = chosen ? 3 : colored ? 2.5 : 1.5;
    context.strokeStyle = colored ? CIRCLE_COLORS[Math.min(circle, CIRCLE_COLORS.length - 1)]
        : chosen ? '#fbb315' : '#9aa2b2';
    context.stroke();
    if (named) {
      context.font = '12px system-ui, sans-serif';
      context.textBaseline = 'middle';
      context.lineJoin = 'round';
      context.lineWidth = 3;
      context.strokeStyle = '#0b0b0b';
      context.strokeText(name, x + radius + 4, y);
      context.fillStyle = '#e8ebf1';
      context.fillText(name, x + radius + 4, y);
    }
    context.restore();
  }

  #point(marker, point) {
    // Until a new picture is there, the old one can hold people who are gone.
    const place = this.#graph?.layout.resting ? marker : undefined;
    this.#tip.hidden = place === undefined;
    if (place !== undefined) {
      const {person, feels, felt} = this.#relations[place];
      setText(this.#tip, `${person.name}: feels something about ${feels.length}, felt about by ${felt.length}`);
      const {offsetWidth: width, offsetParent: frame} = this.#tip;
      this.#tip.style.left = `${Math.max(0, Math.min(point.x + 14, frame.clientWidth - width))}px`;
      this.#tip.style.top = `${Math.max(0, point.y - 40)}px`;
    }
    if (place !== this.#pointed) {
      this.#pointed = place;
      this.#view.update(this.#scene());
    }
  }

  #showPerson(relation) {
    const missing = this.find('#social-missing');
    missing.hidden = this.#who === '' || relation !== undefined;
    setText(missing, `Nobody knows ${this.#who}, and they know nobody.`);
    this.#person.hidden = relation === undefined;
    this.#rankings.hidden = relation !== undefined;
    if (relation === undefined) {
      return;
    }
    const {person: {name, personality, combatLevel, online}, feels, felt} = relation;
    const relations = this.#relations;
    const link = this.find('#person-name');
    setText(link, name);
    if (personality === undefined) {
      link.removeAttribute('href');
    } else {
      link.href = addressOf(name);
    }
    setText(this.find('#person-facts'), personality === undefined ? 'A real player, or a bot without a save'
        : `${label(personality)}, combat level ${combatLevel}, ${online ? 'online' : 'offline'}`);
    const named = list => list.map(entry => ({...entry, name: relations[entry.other].person.name}));
    this.#feels.show(named(feels));
    this.#felt.show(named(felt));
  }

  #showRankings(relations) {
    const nameAt = place => relations[place].person.name;
    const rank = (list, countOf) => list.show(relations.map(relation => ({relation, count: countOf(relation)}))
        .filter(({count}) => count > 0).sort((a, b) => b.count - a.count).slice(0, RANKED)
        .map(({relation: {person: {name}}, count}) => ({key: name, names: [name], text: number(count)})));
    rank(this.#lists.known, knownBy);
    rank(this.#lists.resented, ({felt}) => felt.filter(({bad}) => bad).length);
    rank(this.#lists.liked, ({felt}) => felt.filter(({bad}) => !bad).length);
    this.#lists.circles.show(circlesOf(this.answer.people).slice(0, RANKED).map(members => {
      const best = members.toSorted((a, b) => knownBy(relations[b]) - knownBy(relations[a])).slice(0, CIRCLE_NAMES);
      const names = best.map(nameAt);
      return {key: names.join(' '), names, text: number(members.length)};
    }));
    for (const [name, bad] of [['feuds', true], ['friends', false]]) {
      this.#lists[name].show(mutual(this.answer.ties, bad).slice(0, RANKED).map(({one, other, strength}) =>
          ({key: `${one} ${other}`, names: [nameAt(one), nameAt(other)], text: strength.toFixed(2)})));
    }
  }
}

/**
 * Tells how large the circle of somebody is, in pixels.
 */
function radiusOf(relation) {
  return 3.5 + 1.6 * Math.sqrt(knownBy(relation));
}

/**
 * Makes the rectangle around everybody at least as large as {@link LEAST_WIDTH} by {@link LEAST_HEIGHT}, with room for the
 * legend at the bottom.
 */
function roomy({minX, minY, maxX, maxY}) {
  const across = Math.max(0, LEAST_WIDTH - (maxX - minX)) / 2;
  const down = Math.max(0, LEAST_HEIGHT - (maxY - minY)) / 2;
  return {minX: minX - across, minY: minY - down - 0.07 * (maxY - minY + 2 * down), maxX: maxX + across, maxY: maxY + down};
}

/**
 * Draws the head of an arrow that ends at the edge of somebody's circle.
 */
function drawArrow(context, from, to, radius) {
  const length = Math.hypot(to.x - from.x, to.y - from.y);
  if (length < radius + 12) {
    return;
  }
  const right = (to.x - from.x) / length;
  const down = (to.y - from.y) / length;
  const x = to.x - right * (radius + 2);
  const y = to.y - down * (radius + 2);
  context.fillStyle = context.strokeStyle;
  context.beginPath();
  context.moveTo(x, y);
  context.lineTo(x - 7 * right + 3 * down, y - 7 * down - 3 * right);
  context.lineTo(x - 7 * right - 3 * down, y - 7 * down + 3 * right);
  context.fill();
}

function knownBy({felt}) {
  return felt.length;
}

/**
 * Makes a button that chooses somebody.
 */
function chooser(choose) {
  const element = create('button', {type: 'button', className: 'plain'});
  element.addEventListener('click', () => choose(element.textContent));
  return element;
}

/**
 * One feeling of the chosen one, or about them.
 */
class Tie {

  #name;

  #feeling = create('span', {className: 'feeling'});

  #last = create('span', {className: 'note'});

  element;

  constructor(choose) {
    this.#name = chooser(choose);
    this.element = create('li', {}, this.#name, this.#feeling, this.#last);
  }

  update({name, tie, bad}) {
    setText(this.#name, name);
    setText(this.#feeling, `${bad ? '\u25BC grudge' : '\u25B2 liking'} ${strengthOf(tie).toFixed(2)}`);
    this.#feeling.className = `feeling ${bad ? 'bad' : 'good'}`;
    setText(this.#last, tie.last === undefined ? '' : `Last: ${DEALINGS[tie.last] ?? label(tie.last)}`);
  }
}

/**
 * An entry of a ranking, with one person or several.
 */
class Ranked {

  #choose;

  #names = create('span', {className: 'name'});

  #value = create('span', {className: 'kills'});

  element = create('li', {}, this.#names, this.#value);

  constructor(choose) {
    this.#choose = choose;
  }

  update({names, text}) {
    if (this.#names.children.length === 0) {
      names.forEach((_, index) => this.#names.append(...index > 0 ? [index === names.length - 1 ? ' and ' : ', '] : [], chooser(this.#choose)));
    }
    names.forEach((name, index) => setText(this.#names.children[index], name));
    setText(this.#value, text);
  }
}

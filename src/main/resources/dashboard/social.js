import {Choices} from './choices.js';
import {LiveList, addressOf, create, label, setText} from './dom.js';
import {number} from './format.js';
import {Layout, groupsOf, isBad, mutual, relationsOf, strengthOf} from './graph.js';
import {InsightPage} from './insight.js';
import {MapView} from './view.js';

const REFRESH_SECONDS = 120;

/**
 * How long the layout may work before the browser draws again, in milliseconds.
 */
const WORK_MILLIS = 12;

const GRUDGE = '#e2574c';
const LIKING = '#338ced';

/**
 * How many people have their name beside them while nobody is chosen.
 */
const NAMED = 12;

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
  PARTNERED: 'worked with them',
};

const canvas = document.getElementById('social-canvas');

/**
 * Who knows whom, as a graph of everybody that a bot feels something about.
 */
export class SocialPage extends InsightPage {

  #kind = 'all';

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

  #frame;

  #kinds;

  #view = new MapView(canvas, {
    hovered: (markers, point) => this.#point(markers[0]?.place, point),
    clicked: markers => this.#choose(markers.length === 0 ? '' : this.#graph.relations[markers[0].place].person.name),
    moved: () => {},
  });

  #tip = this.find('#social-point');

  #search = this.find('#social-search');

  #names = this.find('#social-names');

  #person = this.find('#social-person');

  #rankings = this.find('#social-rankings');

  #feels = new LiveList(this.find('#person-feels'), ({name}) => name, () => new Tie(name => this.#choose(name)));

  #felt = new LiveList(this.find('#person-felt'), ({name}) => name, () => new Tie(name => this.#choose(name)));

  #lists = Object.fromEntries(['known', 'resented', 'liked', 'feuds', 'friends'].map(name =>
      [name, new LiveList(this.find(`#social-${name}`), ({key}) => key, () => new Ranked(who => this.#choose(who)))]));

  constructor(signedOut) {
    super('social', REFRESH_SECONDS, signedOut);
    this.#kinds = new Choices(this.find('#social-kinds'), [{name: 'all', title: 'All ties'},
      {name: 'grudges', title: 'Grudges'}, {name: 'likings', title: 'Likings'}], kind => {
      this.#kind = kind;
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
    return {ties: this.#kind === 'all' ? undefined : this.#kind, who: this.#who};
  }

  set state({ties = 'all', who = ''}) {
    this.#kind = ['grudges', 'likings'].includes(ties) ? ties : 'all';
    this.#who = who;
  }

  hide() {
    super.hide();
    cancelAnimationFrame(this.#frame);
    this.#frame = undefined;
    this.#view.leave();
  }

  #choose(name) {
    this.#who = name;
    this.refresh();
  }

  render() {
    this.#makeGraph();
    const {people, ties, bots} = this.answer;
    const {relations} = this.#graph;
    const grudges = ties.filter(isBad).length;
    this.#kinds.show(this.#kind, new Map([['all', ties.length], ['grudges', grudges],
      ['likings', ties.length - grudges]]));
    const loners = bots - people.filter(({personality}) => personality !== undefined).length;
    const groups = groupsOf(people.length, ties);
    setText(this.find('#social-summary'), `${number(people.length)} people, ${number(ties.length)} ties`);
    setText(this.find('#social-facts'), people.length === 0 ? 'No bot feels anything about anybody yet.'
        : `${number(groups.length)} separate ${groups.length === 1 ? 'group' : 'groups'}, `
            + `the largest with ${number(groups[0].length)} people. ${number(loners)} bots know nobody.`);
    this.#names.replaceChildren(...people.map(({name}) => create('option', {value: name})));
    if (document.activeElement !== this.#search) {
      this.#search.value = this.#who;
    }
    this.#showPerson(relations.find(({person}) => person.name === this.#who));
    this.#showRankings(relations);
    this.#work();
    this.#draw();
  }

  /**
   * Places everybody, unless the same people are shown with the same ties.
   */
  #makeGraph() {
    const {people, ties} = this.answer;
    if (this.#made.answer === this.answer && this.#made.kind === this.#kind) {
      return;
    }
    const shown = ties.filter(tie => this.#kind === 'all' || isBad(tie) === (this.#kind === 'grudges'));
    const relations = relationsOf(people, shown);
    // Only those with a tie take part, and get a place of their own.
    const there = relations.filter(({feels, felt}) => feels.length + felt.length > 0).map(({place}) => place);
    const places = new Map(there.map((place, index) => [place, index]));
    const links = [...new Map(shown.map(({from, to}) =>
        [[from, to].sort((a, b) => a - b).join(), [places.get(from), places.get(to)]])).values()];
    const signature = JSON.stringify([there.map(place => people[place].name), links]);
    const same = signature === this.#made.signature;
    const layout = same ? this.#graph.layout : new Layout(there.length, links, this.#positionsOf(there));
    const named = new Set(there.toSorted((a, b) => knownBy(relations[b]) - knownBy(relations[a])).slice(0, NAMED));
    this.#made = {answer: this.answer, kind: this.#kind, signature};
    // Places are only good for one answer.
    this.#pointed = undefined;
    this.#graph = {relations, there, places, ties: shown, layout, named};
  }

  /**
   * Finds where people are in the graph that is shown now, so that it does not jump when a few ties change.
   *
   * @param there The places of the people in the last answer.
   */
  #positionsOf(there) {
    if (this.#graph === undefined) {
      return [];
    }
    const {relations, places, layout} = this.#graph;
    const positions = new Map(relations.filter(({place}) => places.has(place)).map(({person: {name}, place}) =>
        [name, {x: layout.x[places.get(place)], y: layout.y[places.get(place)]}]));
    return there.map(place => positions.get(this.answer.people[place].name));
  }

  /**
   * Goes on with the layout until it rests. It is shown on the way, unless the system asks for less motion.
   */
  #work() {
    if (this.#frame !== undefined || this.#graph.layout.resting) {
      return;
    }
    const still = matchMedia('(prefers-reduced-motion: reduce)').matches;
    this.#frame = requestAnimationFrame(() => {
      this.#frame = undefined;
      const {layout} = this.#graph;
      const start = performance.now();
      while (!layout.resting && performance.now() - start < WORK_MILLIS) {
        layout.step();
      }
      if (!still || layout.resting) {
        this.#draw();
      }
      this.#work();
    });
  }

  #draw() {
    if (this.#view.place === undefined) {
      this.#view.go(this.#scene());
    } else {
      this.#view.update(this.#scene());
    }
  }

  /**
   * The graph for the {@link MapView}. While somebody is chosen or pointed at, everybody they have no tie with fades.
   */
  #scene() {
    const {relations, there, places, ties, layout, named} = this.#graph;
    const chosen = relations.find(({person, place}) => person.name === this.#who && places.has(place))?.place
        ?? this.#pointed;
    const near = chosen === undefined ? undefined
        : new Set([chosen, ...[...relations[chosen].feels, ...relations[chosen].felt].map(({other}) => other)]);
    // Names must not disappear under others, so whoever has one is drawn last.
    const isNamed = place => near === undefined ? named.has(place) || this.#view.zoomed >= NAMING_ZOOM : near.has(place);
    const inOrder = [...there.filter(place => !isNamed(place)), ...there.filter(isNamed)];
    const at = place => ({x: layout.x[places.get(place)], y: layout.y[places.get(place)]});
    return {
      plain: true,
      bounds: layout.bounds,
      images: [],
      markers: inOrder.map(place => ({place, ...at(place), draw: (context, x, y) => this.#drawPerson(context, x, y, {
        relation: relations[place],
        faded: near !== undefined && !near.has(place),
        chosen: place === chosen,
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
        }
      },
    };
  }

  /**
   * Draws somebody as a circle that is filled while they are online, or as a square if they are no bot. The size follows
   * how many people feel something about them.
   */
  #drawPerson(context, x, y, {relation, faded, chosen, named}) {
    const {person: {name, personality, online}} = relation;
    const radius = 3.5 + 1.6 * Math.sqrt(knownBy(relation));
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
    context.lineWidth = chosen ? 3 : 1.5;
    context.strokeStyle = chosen ? '#fbb315' : '#9aa2b2';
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

  #point(place, point) {
    this.#tip.hidden = place === undefined;
    if (place !== undefined) {
      const {person, feels, felt} = this.#graph.relations[place];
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
    const {relations} = this.#graph;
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
    for (const [name, bad] of [['feuds', true], ['friends', false]]) {
      this.#lists[name].show(mutual(this.answer.ties, bad).slice(0, RANKED).map(({one, other, strength}) =>
          ({key: `${one} ${other}`, names: [nameAt(one), nameAt(other)], text: strength.toFixed(2)})));
    }
  }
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
 * An entry of a ranking, with one person or a pair.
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
      names.forEach((_, index) => this.#names.append(...index > 0 ? [' and '] : [], chooser(this.#choose)));
    }
    names.forEach((name, index) => setText(this.#names.children[index], name));
    setText(this.#value, text);
  }
}

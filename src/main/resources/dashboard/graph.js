/**
 * How strongly people push each other away, how long a tie wants to be, and how strongly everybody is pulled to the
 * middle, which keeps those apart from the others from drifting away.
 */
const PUSH = 260;
const LENGTH = 30;
const PULL = 0.05;

/**
 * How much of the heat is left after each step. The layout rests once it is below {@link COLD}.
 */
const COOLING = 0.977;
const COLD = 0.002;

/**
 * The heat for people who have places already and only have to make room for a few others.
 */
const WARM = 0.15;

/**
 * Places people so that those who know each other are close. The same people and ties always give the same picture.
 */
export class Layout {

  #links;

  #heat = 1;

  #speedX;

  #speedY;

  x;

  y;

  /**
   * @param count How many people there are.
   * @param links Who knows whom, as pairs of their places.
   * @param before Where each of them was before, as `{x, y}`, or undefined for whoever is new.
   */
  constructor(count, links, before = []) {
    const degrees = new Uint32Array(count);
    links.forEach(link => link.forEach(place => degrees[place]++));
    // A tie to somebody with many others gives way, so that they do not all end up on one spot.
    this.#links = links.map(([a, b]) => ({a, b, strength: 1 / Math.min(degrees[a], degrees[b]),
      share: degrees[b] / (degrees[a] + degrees[b])}));
    this.x = new Float64Array(count);
    this.y = new Float64Array(count);
    this.#speedX = new Float64Array(count);
    this.#speedY = new Float64Array(count);
    for (let place = 0; place < count; place++) {
      const distance = 9 * Math.sqrt(place + 0.5);
      const angle = place * Math.PI * (3 - Math.sqrt(5));
      this.x[place] = distance * Math.cos(angle);
      this.y[place] = distance * Math.sin(angle);
    }
    // Whoever is new starts beside somebody they know, if that one has a place.
    const beside = place => {
      const link = links.find(([a, b]) => a === place && before[b] || b === place && before[a]);
      const other = link && before[link[0] === place ? link[1] : link[0]];
      return other && {x: other.x + LENGTH / 2, y: other.y + place % 7};
    };
    if (before.some(position => position !== undefined)) {
      this.#heat = WARM;
      for (let place = 0; place < count; place++) {
        const {x, y} = before[place] ?? beside(place) ?? {x: this.x[place], y: this.y[place]};
        this.x[place] = x;
        this.y[place] = y;
      }
    }
  }

  get resting() {
    return this.#heat < COLD;
  }

  /**
   * Moves everybody a little.
   */
  step() {
    const {x, y} = this;
    const speedX = this.#speedX;
    const speedY = this.#speedY;
    const heat = this.#heat *= COOLING;
    for (const {a, b, strength, share} of this.#links) {
      const right = x[b] + speedX[b] - x[a] - speedX[a] || 1e-3;
      const up = y[b] + speedY[b] - y[a] - speedY[a] || 1e-3;
      const distance = Math.hypot(right, up);
      const force = (distance - LENGTH) / distance * heat * strength;
      speedX[b] -= right * force * (1 - share);
      speedY[b] -= up * force * (1 - share);
      speedX[a] += right * force * share;
      speedY[a] += up * force * share;
    }
    for (let a = 0; a < x.length; a++) {
      for (let b = a + 1; b < x.length; b++) {
        const right = x[b] - x[a] || 1e-3;
        const up = y[b] - y[a] || 1e-3;
        const force = PUSH * heat / Math.max(20, right * right + up * up);
        speedX[a] -= right * force;
        speedY[a] -= up * force;
        speedX[b] += right * force;
        speedY[b] += up * force;
      }
    }
    for (let place = 0; place < x.length; place++) {
      speedX[place] = 0.6 * (speedX[place] - x[place] * PULL * heat);
      speedY[place] = 0.6 * (speedY[place] - y[place] * PULL * heat);
      x[place] += speedX[place];
      y[place] += speedY[place];
    }
  }

  /**
   * The rectangle around everybody, with a margin.
   */
  get bounds() {
    const least = values => values.reduce((a, b) => Math.min(a, b), 0);
    const most = values => values.reduce((a, b) => Math.max(a, b), 0);
    return {minX: least(this.x) - LENGTH, minY: least(this.y) - LENGTH, maxX: most(this.x) + LENGTH,
      maxY: most(this.y) + LENGTH};
  }
}

/**
 * How strongly everybody is drawn to their own place, how strongly a tie passes a movement on, and how strongly people
 * who come too close push each other aside.
 */
const HOME = 0.03;
const TIE = 0.15;
const SHOVE = 0.15;

/**
 * How much of their speed people keep in each step. The less they lose, the longer they bounce.
 */
const KEPT = 0.88;

/**
 * How close people come before they push each other aside, unless their own places are closer.
 */
const ROOM = LENGTH;

/**
 * The speed and the distance to their own place below which people stand still.
 */
const STILL = 0.05;

/**
 * Lets somebody be dragged through a finished layout. Those they have a tie with follow, others make room, and everybody
 * bounces back to their own place afterwards. Somebody with many ties is heavy and hardly follows one of them.
 */
export class Springs {

  #homeX;

  #homeY;

  #speedX;

  #speedY;

  #weights;

  #links;

  #held;

  #resting = true;

  x;

  y;

  /**
   * @param layout Has the own places of everybody as `x` and `y`.
   * @param links Who knows whom, as for {@link Layout}.
   */
  constructor({x, y}, links) {
    this.#homeX = x;
    this.#homeY = y;
    this.x = x.slice();
    this.y = y.slice();
    this.#speedX = new Float64Array(x.length);
    this.#speedY = new Float64Array(x.length);
    const degrees = new Uint32Array(x.length);
    links.forEach(link => link.forEach(place => degrees[place]++));
    this.#weights = degrees.map(degree => Math.max(1, degree));
    this.#links = links.map(([a, b]) => ({a, b, strength: TIE / Math.min(degrees[a], degrees[b])}));
  }

  /**
   * Whether everybody stands still in their own place and nobody is held.
   */
  get resting() {
    return this.#resting;
  }

  /**
   * Holds somebody at a position until {@link drop}, whatever pulls at them.
   */
  hold(place, x, y) {
    this.#held = place;
    this.#resting = false;
    this.x[place] = x;
    this.y[place] = y;
  }

  drop() {
    this.#held = undefined;
  }

  /**
   * Puts everybody in their own place at once.
   */
  settle() {
    this.#held = undefined;
    this.#resting = true;
    this.x.set(this.#homeX);
    this.y.set(this.#homeY);
    this.#speedX.fill(0);
    this.#speedY.fill(0);
  }

  /**
   * Moves everybody for a sixtieth of a second.
   */
  step() {
    if (this.#resting) {
      return;
    }
    const {x, y} = this;
    const homeX = this.#homeX;
    const homeY = this.#homeY;
    const speedX = this.#speedX;
    const speedY = this.#speedY;
    for (const {a, b, strength} of this.#links) {
      this.#push(a, b, strength * (x[b] - homeX[b] - x[a] + homeX[a]), strength * (y[b] - homeY[b] - y[a] + homeY[a]));
    }
    for (let a = 0; a < x.length; a++) {
      for (let b = a + 1; b < x.length; b++) {
        const right = x[b] - x[a];
        const up = y[b] - y[a];
        if (right * right + up * up >= ROOM * ROOM) {
          continue;
        }
        const distance = Math.hypot(right, up) || 1e-3;
        const least = Math.min(ROOM, Math.hypot(homeX[b] - homeX[a], homeY[b] - homeY[a]));
        if (distance < least) {
          const force = SHOVE * (distance - least) / distance;
          this.#push(a, b, right * force, up * force);
        }
      }
    }
    let still = this.#held === undefined;
    for (let place = 0; place < x.length; place++) {
      if (place === this.#held) {
        speedX[place] = 0;
        speedY[place] = 0;
        continue;
      }
      speedX[place] = KEPT * (speedX[place] + HOME * (homeX[place] - x[place]));
      speedY[place] = KEPT * (speedY[place] + HOME * (homeY[place] - y[place]));
      x[place] += speedX[place];
      y[place] += speedY[place];
      still &&= Math.hypot(speedX[place], speedY[place]) < STILL
          && Math.hypot(x[place] - homeX[place], y[place] - homeY[place]) < STILL;
    }
    if (still) {
      this.settle();
    }
  }

  /**
   * Speeds one up by a force and another one against it, the lighter one more.
   */
  #push(a, b, right, up) {
    const share = this.#weights[b] / (this.#weights[a] + this.#weights[b]);
    this.#speedX[a] += right * share;
    this.#speedY[a] += up * share;
    this.#speedX[b] -= right * (1 - share);
    this.#speedY[b] -= up * (1 - share);
  }
}

/**
 * Sorts out who feels what about whom.
 *
 * @param people Everybody, each with a `name`.
 * @param ties The feelings, each `from` one place in the list `to` another, with its `grudge` and `liking`.
 * @returns {{person: object, place: number, feels: object[], felt: object[]}[]} For each of the people what they feel
 *     about others and what others feel about them. Each entry has the `other` one's place, the `tie`, and whether it is
 *     `bad`.
 */
export function relationsOf(people, ties) {
  const relations = people.map((person, place) => ({person, place, feels: [], felt: []}));
  for (const tie of ties) {
    const bad = isBad(tie);
    relations[tie.from].feels.push({other: tie.to, tie, bad});
    relations[tie.to].felt.push({other: tie.from, tie, bad});
  }
  const strongestFirst = (a, b) => strengthOf(b.tie) - strengthOf(a.tie);
  relations.forEach(({feels, felt}) => [feels, felt].forEach(list => list.sort(strongestFirst)));
  return relations;
}

/**
 * Tells whether a feeling is more grudge than liking.
 */
export function isBad({grudge, liking}) {
  return grudge > liking;
}

export function strengthOf({grudge, liking}) {
  return Math.max(grudge, liking);
}

/**
 * Finds the pairs who bear each other a grudge, or who like each other, with the strongest first.
 *
 * @param ties The feelings.
 * @param bad Whether to find the grudges.
 * @returns {{one: number, other: number, strength: number}[]}
 */
export function mutual(ties, bad) {
  const chosen = new Map(ties.filter(tie => isBad(tie) === bad).map(tie => [`${tie.from} ${tie.to}`, tie]));
  return [...chosen.values()].filter(({from, to}) => from < to && chosen.has(`${to} ${from}`))
      .map(tie => ({one: tie.from, other: tie.to,
        strength: strengthOf(tie) + strengthOf(chosen.get(`${tie.to} ${tie.from}`))}))
      .sort((a, b) => b.strength - a.strength);
}

/**
 * Finds the groups of people who are connected to each other, whoever feels it, with the largest first.
 *
 * @param count How many people there are.
 * @param ties The feelings.
 * @returns {number[][]} The places of the people in each group.
 */
export function groupsOf(count, ties) {
  const leader = Array.from({length: count}, (_, place) => place);
  const find = place => {
    while (leader[place] !== place) {
      leader[place] = leader[leader[place]];
      place = leader[place];
    }
    return place;
  };
  ties.forEach(({from, to}) => leader[find(from)] = find(to));
  const groups = Map.groupBy(leader.keys(), find);
  return [...groups.values()].sort((a, b) => b.length - a.length);
}

/**
 * Finds the circles of friends that people are in, by their `circle`, with the largest first.
 *
 * @returns {number[][]} The places of the members of each.
 */
export function circlesOf(people) {
  const members = [...people.keys()].filter(place => people[place].circle !== undefined);
  return [...Map.groupBy(members, place => people[place].circle)].sort(([a], [b]) => a - b).map(([, places]) => places);
}

/**
 * How many people stand in the middle of the views about those that most others feel something about.
 */
export const HUBS = 8;

/**
 * Chooses the ties of a view, so that a graph answers one question instead of showing everything at once.
 *
 * @param people Everybody, each with `online` while they are.
 * @param ties The feelings.
 * @param view `resented` or `liked` for the {@link HUBS} who get the most grudges or likings, with everybody who feels
 *     that, `mutual` for pairs who feel the same about each other, `circles` for the
 *     likings within circles of friends, `online` for those between people who are online, and anything else for all.
 * @returns {{ties: object[], hubs: number[]}} The ties, and the places of the people in the middle, if the view has any.
 */
export function viewOf(people, ties, view) {
  if (view === 'resented' || view === 'liked') {
    const felt = ties.filter(tie => isBad(tie) === (view === 'resented'));
    const counts = Array(people.length).fill(0);
    felt.forEach(({to}) => counts[to]++);
    const hubs = [...counts.keys()].filter(place => counts[place] > 0).sort((a, b) => counts[b] - counts[a]).slice(0, HUBS);
    return {ties: felt.filter(({to}) => hubs.includes(to)), hubs};
  }
  if (view === 'mutual') {
    const pairs = new Set([true, false].flatMap(bad => mutual(ties, bad)).flatMap(({one, other}) =>
        [`${one} ${other}`, `${other} ${one}`]));
    return {ties: ties.filter(({from, to}) => pairs.has(`${from} ${to}`)), hubs: []};
  }
  if (view === 'circles') {
    return {ties: ties.filter(tie => !isBad(tie) && people[tie.from].circle !== undefined
        && people[tie.from].circle === people[tie.to].circle), hubs: []};
  }
  if (view === 'online') {
    return {ties: ties.filter(({from, to}) => people[from].online && people[to].online), hubs: []};
  }
  return {ties, hubs: []};
}

/**
 * Finds the ties of one of the people, and those between the people they are tied to.
 */
export function around(ties, place) {
  const near = new Set([place]);
  for (const {from, to} of ties) {
    if (from === place || to === place) {
      near.add(from).add(to);
    }
  }
  return ties.filter(({from, to}) => near.has(from) && near.has(to));
}

/**
 * Compares the personalities by the grudges and likings that their bots feel and get, each for one of them on average.
 *
 * @returns {{personality: string, people: number, resents: number, resented: number, likes: number, liked: number}[]}
 *     Those who are resented the most first.
 */
export function feelingsByPersonality(relations) {
  const groups = Map.groupBy(relations.filter(({person}) => person.personality !== undefined),
      ({person}) => person.personality);
  return [...groups].map(([personality, members]) => {
    const average = (side, bad) => members.reduce((sum, relation) =>
        sum + relation[side].filter(entry => entry.bad === bad).length, 0) / members.length;
    return {personality, people: members.length, resents: average('feels', true), resented: average('felt', true),
      likes: average('feels', false), liked: average('felt', false)};
  }).sort((a, b) => b.resented - a.resented);
}

/**
 * How much wider than high the picture of all groups should be.
 */
const ASPECT = 1.5;

/**
 * Places each group of people who are connected on its own, and then the groups beside each other. So they never lie over
 * each other, and small ones are as easy to read as a large one.
 */
export class GroupedLayout {

  /**
   * The groups with the largest first, each with the places of its `people` and its own `layout`.
   */
  #groups;

  #bounds;

  x;

  y;

  /**
   * @param count As for {@link Layout}.
   * @param links As for {@link Layout}.
   * @param before What {@link positions} said about each of them before, or undefined for whoever is new.
   */
  constructor(count, links, before = []) {
    this.x = new Float64Array(count);
    this.y = new Float64Array(count);
    const places = new Map();
    const groups = groupsOf(count, links.map(([from, to]) => ({from, to})));
    groups.forEach((people, group) => people.forEach((place, index) => places.set(place, {group, index})));
    const inside = groups.map(() => []);
    links.forEach(([a, b]) => inside[places.get(a).group].push([places.get(a).index, places.get(b).index]));
    this.#groups = groups.map((people, group) => ({
      people,
      layout: new Layout(people.length, inside[group], people.map(place => before[place])),
    }));
  }

  get resting() {
    return this.#bounds !== undefined;
  }

  /**
   * Goes on with the first group that is not done, and puts all of them in their places after the last.
   */
  step() {
    const next = this.#groups.find(({layout}) => !layout.resting);
    if (next) {
      next.layout.step();
    } else {
      this.#pack();
    }
  }

  /**
   * Where everybody is within their group, for the layout that comes after this one.
   */
  get positions() {
    const positions = [];
    this.#groups.forEach(({people, layout}) => people.forEach((place, index) =>
        positions[place] = {x: layout.x[index], y: layout.y[index]}));
    return positions;
  }

  /**
   * Fills rows from the left to the right with the groups.
   */
  #pack() {
    const boxes = this.#groups.map(({people, layout}) => {
      const {minX, minY, maxX, maxY} = layout.bounds;
      return {people, layout, minX, maxY, width: maxX - minX, height: maxY - minY};
    }).sort((a, b) => b.height - a.height);
    const area = boxes.reduce((sum, {width, height}) => sum + width * height, 0);
    const widest = Math.max(Math.sqrt(area * ASPECT), ...boxes.map(({width}) => width));
    let left = 0;
    let top = 0;
    let row = 0;
    let right = 0;
    for (const {people, layout, minX, maxY, width, height} of boxes) {
      if (left > 0 && left + width > widest) {
        left = 0;
        top -= row;
        row = 0;
      }
      people.forEach((place, index) => {
        this.x[place] = left + layout.x[index] - minX;
        this.y[place] = top + layout.y[index] - maxY;
      });
      left += width;
      row = Math.max(row, height);
      right = Math.max(right, left);
    }
    this.#bounds = {minX: 0, minY: top - row, maxX: right, maxY: 0};
  }

  /**
   * The rectangle around everybody, with a margin, once this is {@link resting}.
   */
  get bounds() {
    return this.#bounds;
  }
}

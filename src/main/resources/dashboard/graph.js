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

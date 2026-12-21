import {LiveList, addressOf, create, label, setText} from './dom.js';
import {duration, number} from './format.js';
import {BossIcon} from './icons.js';
import {BossReadiness} from './readiness.js';

/**
 * The bosses that bots go to again and again, some of which are one trip together. The first of its bosses stands for it
 * in pictures.
 */
const TRIPS = [
  {name: 'Giant Mole', bosses: ['Giant Mole']},
  {name: 'King Black Dragon', bosses: ['King Black Dragon']},
  {name: 'Chaos Elemental', bosses: ['Chaos Elemental']},
  {name: 'Kalphite Queen', bosses: ['Kalphite Queen']},
  {name: 'Dagannoth Kings', bosses: ['Dagannoth Rex', 'Dagannoth Prime', 'Dagannoth Supreme']},
  {name: 'Barrows brothers', bosses: ['Dharok the Wretched', 'Ahrim the Blighted', 'Guthan the Infested',
    'Karil the Tainted', 'Torag the Corrupted', 'Verac the Defiled']},
  {name: 'TzTok-Jad', bosses: ['TzTok-Jad']},
];

/**
 * What each phase of a group is called.
 */
const PHASES = {FIGHTING: 'Fighting', TRAVELLING: 'On the way', RECRUITING: 'Gathering', PREPARING: 'Getting ready'};

/**
 * Finds the trip that a boss belongs to, by its own name or that of the trip. The game is not consistent about capital
 * letters. A boss that bots only meet once, as in a quest, is a trip of its own.
 */
export function tripOf(name) {
  const same = other => other.toLowerCase() === name.toLowerCase();
  return TRIPS.find(trip => same(trip.name) || trip.bosses.some(same)) ?? {name, bosses: [name]};
}

/**
 * Sums up the kills and the bots that are after a boss for every trip, with those that bots go to again and again first.
 *
 * @param bosses The bosses that were killed, each with its `name` and `kills`.
 * @param groups The groups that are after one now, each with its `boss` and `members`.
 * @returns {{name: string, bosses: string[], kills: number, bots: number}[]}
 */
export function tripsOf(bosses, groups) {
  const trips = new Map(TRIPS.map(trip => [trip.name, {...trip, kills: 0, bots: 0}]));
  const find = name => {
    const trip = tripOf(name);
    if (!trips.has(trip.name)) {
      trips.set(trip.name, {...trip, kills: 0, bots: 0});
    }
    return trips.get(trip.name);
  };
  bosses.forEach(({name, kills}) => find(name).kills += kills);
  groups.forEach(({boss, members}) => find(boss).bots += members.length);
  return [...trips.values()];
}

/**
 * The page about bosses: who is after which one right now, how often each was killed and who could go. A boss that is
 * chosen hides the others.
 */
export class BossPage {

  /**
   * The name of the chosen trip, or an empty string for all.
   */
  #chosen = '';

  #changed;

  #tiles;

  #groups;

  #board;

  #readiness;

  #find;

  /**
   * @param page The element with everything about bosses.
   * @param changed Called after somebody chose a boss.
   */
  constructor(page, changed) {
    this.#find = id => page.querySelector(`#${id}`);
    this.#changed = changed;
    this.#tiles = new LiveList(this.#find('boss-tiles'), ({name}) => name, () => new Tile(name => {
      this.#chosen = name === this.#chosen ? '' : name;
      changed();
    }));
    this.#groups = new LiveList(this.#find('boss-groups'), keyOf, () => new Group());
    this.#board = new LiveList(this.#find('boss-list'), ({boss}) => boss.name, () => new Boss());
    this.#readiness = new BossReadiness(this.#find('boss-readiness'), this.#find('readiness-note'));
  }

  get chosen() {
    return this.#chosen;
  }

  set chosen(name) {
    this.#chosen = name === '' ? '' : tripOf(name).name;
  }

  /**
   * Asks for what is not in the live stream.
   */
  async load() {
    await this.#readiness.load();
    this.#changed();
  }

  /**
   * @param fleet The last update, or undefined before the first.
   * @param online Every online bot by username.
   */
  show(fleet, online) {
    const {bosses = [], bossGroups = [], time} = fleet ?? {};
    const accepts = name => this.#chosen === '' || tripOf(name).name === this.#chosen;

    this.#tiles.show(tripsOf(bosses, bossGroups).map(trip => ({...trip, chosen: trip.name === this.#chosen,
      ready: this.#readiness.readyFor(name => tripOf(name).name === trip.name)})));

    const groups = bossGroups.filter(({boss}) => accepts(boss));
    this.#groups.show(groups, time);
    const bots = groups.reduce((sum, {members}) => sum + members.length, 0);
    const what = this.#chosen === '' ? 'a boss' : this.#chosen;
    setText(this.#find('groups-note'), fleet === undefined ? 'Waiting for the first update.'
        : bots === 0 ? `No bot is after ${what} right now. A party shows up here as soon as one gathers.`
            : `${number(bots)} ${bots === 1 ? 'bot is' : 'bots are'} after ${what}. This follows them live.`);

    const killed = bosses.filter(({name}) => accepts(name));
    this.#board.show(killed.map(boss => ({boss, online})));
    const none = this.#find('no-bosses');
    none.hidden = killed.length > 0;
    setText(none, `No bot has killed ${what} yet.`);

    this.#readiness.show(accepts);
    this.#find('no-readiness').hidden = this.#chosen === '' || this.#find('boss-readiness').children.length > 0;
  }
}

/**
 * Tells groups apart by what stays the same while they last.
 */
function keyOf({boss, phase, members}) {
  return `${boss} ${phase} ${members.find(({host}) => host)?.bot ?? (phase === 'FIGHTING' ? members[0].bot : '')}`;
}

/**
 * A boss to choose, with its picture.
 */
class Tile {

  #icon = new BossIcon();

  #name = create('span', {className: 'name'});

  #kills = create('span', {className: 'soft'});

  #ready = create('span', {className: 'soft'});

  #bots = create('span', {className: 'badge live'});

  #button = create('button', {type: 'button'}, create('span', {className: 'portrait'}, this.#icon.element), this.#name,
      this.#kills, this.#ready, this.#bots);

  element = create('li', {}, this.#button);

  #trip = '';

  constructor(choose) {
    this.#button.addEventListener('click', () => choose(this.#trip));
  }

  update({name, bosses, kills, bots, ready, chosen}) {
    this.#trip = name;
    this.#icon.show(bosses[0]);
    this.#button.ariaPressed = chosen;
    setText(this.#name, name);
    setText(this.#kills, `${number(kills)} ${kills === 1 ? 'kill' : 'kills'}`);
    setText(this.#ready, ready === undefined ? '' : `${number(ready)} ready`);
    this.#bots.hidden = bots === 0;
    setText(this.#bots, `${number(bots)} ${bots === 1 ? 'bot' : 'bots'} now`);
  }
}

/**
 * Bots that go for a boss together.
 */
class Group {

  #icon = new BossIcon();

  #name = create('span');

  #phase = create('span', {className: 'phase'});

  #where = create('p', {className: 'soft'});

  #members = create('ul', {className: 'members'});

  #rows = new LiveList(this.#members, ({bot}) => bot, () => new Member());

  #health = create('ul', {className: 'targets'});

  #targets = new LiveList(this.#health, ({name}) => name, () => new Target());

  element = create('li', {className: 'panel'}, create('div', {className: 'head'},
      create('span', {className: 'portrait'}, this.#icon.element),
      create('div', {}, create('h3', {}, this.#name, this.#phase), this.#where, this.#health)), this.#members);

  update({boss, phase, zone, size, until, members, targets}, time) {
    this.#icon.show(targets[0]?.name ?? tripOf(boss).bosses[0]);
    setText(this.#name, tripOf(boss).name);
    setText(this.#phase, PHASES[phase] ?? label(phase));
    this.#phase.dataset.phase = phase;
    const left = until === undefined ? undefined : duration(until - time);
    const parts = [
      size === undefined ? `${number(members.length)} ${members.length === 1 ? 'bot' : 'bots'}`
          : `${number(members.length)} of ${number(size)} bots`,
      zone && phase !== 'PREPARING' ? `${phase === 'TRAVELLING' ? 'to' : 'at'} ${label(zone)}` : undefined,
      left && (phase === 'RECRUITING' ? `gives up in ${left}` : `has ${left} to get there`),
    ];
    setText(this.#where, parts.filter(Boolean).join(', '));
    this.#targets.show(targets);
    this.#rows.show(members);
  }
}

/**
 * How much health a boss has left.
 */
class Target {

  #name = create('span', {className: 'name'});

  #bar = create('progress', {className: 'boss-health'});

  #health = create('span', {className: 'value'});

  element = create('li', {}, this.#name, this.#bar, this.#health);

  update({name, health, totalHealth}) {
    setText(this.#name, name);
    this.#bar.max = Math.max(1, totalHealth);
    this.#bar.value = health;
    this.#bar.ariaLabel = `Health of ${name}`;
    setText(this.#health, `${number(health)}/${number(totalHealth)}`);
  }
}

/**
 * One bot of a group, with its health and what it is attacking.
 */
class Member {

  #name = create('a', {className: 'name'});

  #level = create('span', {className: 'soft'});

  #doing = create('span', {className: 'doing soft'});

  #bar = create('progress');

  #health = create('span', {className: 'value'});

  element = create('li', {}, this.#name, this.#level, this.#doing, this.#bar, this.#health);

  update({bot, combatLevel, health, totalHealth, host, ready, target}) {
    setText(this.#name, bot);
    this.#name.href = addressOf(bot);
    setText(this.#level, `Level ${combatLevel}`);
    setText(this.#doing, [host && 'Host', target && `Attacks ${target}`,
      ready === undefined ? undefined : ready ? 'Ready' : 'Packing'].filter(Boolean).join(', '));
    this.#bar.max = Math.max(1, totalHealth);
    this.#bar.value = health;
    this.#bar.ariaLabel = `Hitpoints of ${bot}`;
    setText(this.#health, `${health}/${totalHealth}`);
  }
}

/**
 * One boss and its best killers. Bots that are offline count as well.
 */
class Boss {

  #icon = new BossIcon();

  #name = create('span');

  #kills = create('span', {className: 'figure'});

  #bots = create('p', {className: 'soft'});

  #best = create('ol', {className: 'rows'});

  #killers = new LiveList(this.#best, ({bot}) => bot, () => new Killer());

  element = create('li', {className: 'panel'}, create('h3', {}, this.#icon.element, this.#name, this.#kills), this.#best,
      this.#bots);

  update({boss: {name, kills, bots, best}, online}) {
    this.#icon.show(name);
    setText(this.#name, name);
    setText(this.#kills, `${number(kills)} ${kills === 1 ? 'kill' : 'kills'}`);
    this.#killers.show(best.map((killer, index) => ({...killer, rank: index + 1, online: online.has(killer.bot)})));
    const others = bots - best.length;
    setText(this.#bots, others > 0 ? `and ${number(others)} more ${others === 1 ? 'bot' : 'bots'}` : '');
  }
}

/**
 * One of the best killers.
 */
class Killer {

  #rank = create('span', {className: 'rank'});

  #name = create('a', {className: 'name'});

  #offline = create('span', {className: 'badge'}, 'Offline');

  #kills = create('span', {className: 'kills'});

  element = create('li', {}, this.#rank, this.#name, this.#offline, this.#kills);

  update({bot, kills, rank, online}) {
    setText(this.#rank, String(rank));
    setText(this.#name, bot);
    this.#name.href = addressOf(bot);
    this.#offline.hidden = online;
    setText(this.#kills, number(kills));
  }
}

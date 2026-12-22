import {writeAddress} from './address.js';
import {LiveList, create, label, lineList, setText, textList} from './dom.js';
import {ago, clock, duration, number} from './format.js';
import {ItemIcon, SkillIcon} from './icons.js';
import {markAs} from './marks.js';

const MINUTE_MILLIS = 60_000;

/**
 * A strength below this counts as gone in the bot's memory.
 */
const FORGOTTEN = 0.02;

/**
 * How things have been going, by the run of the bot's outlook.
 */
const RUNS = {
  BAD: 'On a bad run',
  FAIR: 'Nothing much either way lately',
  GOOD: 'On a good run',
};

/**
 * What stays with a bot for a day or two, by the event of its outlook.
 */
const EVENTS = {
  KILLED_BY_PLAYER: {good: false, text: 'Killed by a player'},
  KILLED_BY_MONSTER: {good: false, text: 'Killed by a monster'},
  KILLED_PLAYER: {good: true, text: 'Killed a player'},
  NARROW_ESCAPE: {good: false, text: 'Got away with almost no health'},
  LEVELLED: {good: true, text: 'Gained a level'},
  REACHED_GOAL: {good: true, text: 'Reached its goal'},
  GAVE_UP_GOAL: {good: false, text: 'Gave up on a goal'},
  RARE_DROP: {good: true, text: 'Got a rare drop'},
  SCAMMED: {good: false, text: 'Was scammed'},
  LURED: {good: false, text: 'Was lured into the Wilderness'},
  GAINED_WEALTH: {good: true, text: 'Got richer'},
  LOST_WEALTH: {good: false, text: 'Got poorer'},
};

/**
 * What last happened between the bot and somebody, told about the bot.
 */
const DEALINGS = {
  KILLED_ME: 'Killed it',
  CHASED_ME: 'Chased it off',
  SCAMMED_ME: 'Scammed it',
  LURED_ME: 'Lured it',
  KILLED_THEM: 'Was killed by it',
  GREETED_ME: 'Greeted it',
  TRADED: 'Traded with it',
  SEEN_AROUND: 'Often near it',
  TALKED: 'Talked with it',
  PARTNERED: 'Worked with it',
  TEAMED: 'Was on a team with it',
  HEARD_ABOUT: 'It was warned about them',
};

/**
 * What can be taken by others at a place.
 */
const RESOURCES = {
  ROCKS: 'rocks',
  TREES: 'trees',
  STALLS: 'stalls',
  CHESTS: 'chests',
  CROPS: 'crops',
  GROUND_ITEMS: 'items on the ground',
};

/**
 * What a moment was about. Names are missing when nobody knew them.
 */
const MOMENTS = {
  DROP: ({item, size, name}) => `${item}, worth ${number(size)}${name === undefined ? '' : `, from ${name}`}`,
  FIRST_BOSS_KILL: ({name}) => `First kill of ${name}`,
  FIRST_PLAYER_KILL: ({name}) => `First player it killed${name === undefined ? '' : `: ${name}`}`,
  PLAYER_KILLS: ({size}) => `${number(size)} players killed`,
  FIRST_CHEATED: ({name}) => `Cheated for the first time${name === undefined ? '' : `, by ${name}`}`,
  WORTH: ({size}) => `Worth ${number(size)} coins`,
};

/**
 * What the bot counts all its life, for one and for more of it.
 */
const COUNTS = {
  PLAYER_KILLS: ['player killed', 'players killed'],
  MONSTER_KILLS: ['monster killed', 'monsters killed'],
  DEATHS_TO_PLAYERS: ['death to a player', 'deaths to players'],
  DEATHS_TO_MONSTERS: ['death to a monster', 'deaths to monsters'],
  GOOD_DROPS: ['good drop', 'good drops'],
  CHEATED: ['time cheated', 'times cheated'],
};

/**
 * How a session went in words, from the best down to the least it has to reach.
 */
const VERDICTS = [
  [0.5, 'Went very well'],
  [0.1, 'Went well'],
  [-0.1, 'Went as usual'],
  [-0.5, 'Went badly'],
  [-Infinity, 'Went very badly'],
];

/**
 * What the bot remembers and feels, told as a journal. Parts with nothing in them are left out.
 */
export class JournalPanel {

  #parts;

  #nothing;

  #hours;

  #text;

  #lines;

  #username;

  /**
   * Whether the server's answer with those lines is on its way.
   */
  #loading = false;

  #people;

  #graph;

  constructor(elements) {
    this.#graph = elements.getElementById('people-graph');
    this.#people = new People(elements);
    this.#parts = [new Diary(elements), new Mood(elements), this.#people, new Bosses(elements), new Monsters(elements),
      new Places(elements), new Trophies(elements)];
    this.#nothing = elements.getElementById('journal-nothing');
    this.#hours = elements.getElementById('journal-hours');
    this.#text = elements.getElementById('journal-text');
    this.#lines = lineList(elements.getElementById('memory'));
    this.#text.addEventListener('toggle', () => this.#loadText());
  }

  show(detail) {
    const {mind} = detail;
    this.#parts.forEach(part => part.show(detail));
    this.#nothing.hidden = !remembersNothing(mind);
    setText(this.#hours, mind.hours === undefined ? '' : hoursOf(mind.hours));
    this.#username = detail.bot.username;
    this.#graph.href = writeAddress('social', {who: this.#username});
    this.#loadText();
  }

  showFleet({bots}) {
    this.#people.showOnline(new Set(bots.map(bot => bot.username)));
  }

  /**
   * Shows the lines of the developer item while somebody looks at them. The stream leaves them out, because they tell
   * the same as the journal and take as much room.
   */
  async #loadText() {
    if (!this.#text.open || this.#loading) {
      return;
    }
    this.#loading = true;
    try {
      const response = await fetch(`/api/bots/${encodeURIComponent(this.#username)}`);
      if (response.ok) {
        this.#lines.show((await response.json()).mind.memory);
      }
    } catch {
      // The connection is lost, which the page tells already. The next update tries again.
    } finally {
      this.#loading = false;
    }
  }
}

function remembersNothing({diary, outlook, people, monsters, places, self}) {
  return [diary, outlook.events, people, monsters, places, self.moments, Object.keys(self.counts)]
      .every(list => list.length === 0);
}

function hoursOf({from, until, weekendFrom, weekendUntil}) {
  return `Usually plays from ${timeOfDay(from)} to ${timeOfDay(until)}, on weekends from ${timeOfDay(weekendFrom)} to `
      + `${timeOfDay(weekendUntil)}, server time`;
}

/**
 * Writes minutes after midnight as a time of day. They can also lie on the day before or after.
 */
function timeOfDay(minutes) {
  const inDay = (minutes % 1440 + 1440) % 1440;
  return [Math.floor(inDay / 60), inDay % 60].map(part => String(part).padStart(2, '0')).join(':');
}

/**
 * A part of the journal with a list that can be empty.
 */
class Part {

  #section;

  #more;

  /**
   * @param id The id of the part's section. The text for what does not fit into the list has the same id with `-more`.
   */
  constructor(elements, id) {
    this.#section = elements.getElementById(id);
    this.#more = elements.getElementById(`${id}-more`);
  }

  set empty(empty) {
    this.#section.hidden = empty;
  }

  /**
   * Tells how many more there are than those in the list.
   */
  set more(count) {
    setText(this.#more, count > 0 ? `and ${number(count)} more` : '');
  }
}

/**
 * The sessions as a ribbon. Those that went well rise above its line and the others fall below it.
 */
class Diary {

  #part;

  #sessions;

  #totals;

  constructor(elements) {
    this.#part = new Part(elements, 'diary-part');
    this.#sessions = new LiveList(elements.getElementById('diary'), block => block.key, () => new Block());
    this.#totals = elements.getElementById('diary-totals');
  }

  show({time, mind: {diary}, doing: {activity}}) {
    const blocks = diary.map(session => ({
      key: `${session.ended} ${session.activity}`,
      day: dayOf(session.ended),
      activity: session.activity,
      skill: session.skill,
      minutes: session.minutes,
      went: session.went,
      hint: hintOf(session, time),
    }));
    if (activity !== undefined) {
      const minutes = Math.floor(activity.elapsedMillis / MINUTE_MILLIS);
      blocks.push({
        key: 'now',
        day: dayOf(time),
        activity: activity.name,
        skill: activity.skill,
        minutes,
        hint: `${nameOf(activity.name, activity.skill)}\nNow, for ${played(minutes)}`,
      });
    }
    this.#part.empty = blocks.length === 0;
    this.#sessions.show(blocks.map((block, index) => ({...block, newDay: block.day !== blocks[index - 1]?.day})));
    setText(this.#totals, totalsOf(diary));
  }
}

/**
 * One session on the ribbon.
 */
class Block {

  #day = create('span', {className: 'day'});

  #mark = create('span');

  #skill = new SkillIcon();

  #bar = create('span', {className: 'bar'}, this.#mark);

  element = create('li', {tabIndex: 0}, this.#day, this.#bar, this.#skill.element);

  update({day, newDay, activity, skill, minutes, went, hint}) {
    const {style, classList} = this.element;
    // The square root keeps an hour from being sixty times as wide as a minute.
    style.setProperty('--length', String(Math.sqrt(Math.max(1, minutes)).toFixed(2)));
    style.setProperty('--went', String(Math.abs(went ?? 0)));
    classList.toggle('below', went < 0);
    classList.toggle('now', went === undefined);
    classList.toggle('new-day', newDay);
    setText(this.#day, newDay ? day : '');
    markAs(this.#mark, activity);
    this.#bar.style.backgroundColor = this.#mark.style.backgroundColor;
    this.#skill.show(skill);
    if (this.element.dataset.hint !== hint) {
      this.element.dataset.hint = hint;
      this.element.ariaLabel = hint.replaceAll('\n', ', ');
    }
  }
}

function dayOf(time) {
  return new Date(time).toLocaleDateString(undefined, {month: 'short', day: 'numeric'});
}

function nameOf(activity, skill) {
  return skill === undefined ? label(activity) : `${label(activity)}: ${skill}`;
}

/**
 * Writes how long the bot played, which is known to the minute.
 */
function played(minutes) {
  return minutes < 60 ? `${minutes} m` : `${Math.floor(minutes / 60)} h ${minutes % 60} m`;
}

function signed(value) {
  return value > 0 ? `+${number(value)}` : number(value).replace('-', '−');
}

function counted(count, one, many) {
  return `${number(count)} ${count === 1 ? one : many}`;
}

function hintOf({activity, skill, ended, minutes, experience, levels, coins, kills, deaths, went}, time) {
  return [
    nameOf(activity, skill),
    `${played(minutes)}, until ${dayOf(ended)}, ${clock(ended)} (${ago(time - ended)})`,
    [
      experience > 0 && `${signed(experience)} XP`,
      levels > 0 && counted(levels, 'level', 'levels'),
      coins !== 0 && `${signed(coins)} coins`,
      kills > 0 && counted(kills, 'player killed', 'players killed'),
      deaths > 0 && counted(deaths, 'death', 'deaths'),
    ].filter(Boolean).join(', ') || 'Changed nothing',
    `${VERDICTS.find(([least]) => went >= least)[1]} (${went})`,
  ].join('\n');
}

function totalsOf(diary) {
  if (diary.length === 0) {
    return '';
  }
  const total = read => diary.reduce((sum, session) => sum + read(session), 0);
  const best = diary.reduce((best, session) => session.went >= best.went ? session : best);
  return [
    counted(diary.length, 'session', 'sessions'),
    played(total(session => session.minutes)),
    `${number(total(session => session.experience))} XP`,
    `${signed(total(session => session.coins))} coins`,
    best.went > 0 ? `best: ${nameOf(best.activity, best.skill)} on ${dayOf(best.ended)}` : '',
  ].filter(Boolean).join(', ');
}

/**
 * The emotions, and what they are about.
 */
class Mood {

  #run;

  #emotions;

  #events;

  constructor(elements) {
    this.#run = elements.getElementById('mood-run');
    this.#emotions = new LiveList(elements.getElementById('emotions'), emotion => emotion.name, () => new Emotion());
    this.#events = textList(elements.getElementById('mood-events'), ({event, time}) => `${time} ${event}`, {
      arrow: ({event}) => EVENTS[event].good ? '▲' : '▼',
      name: ({event}) => EVENTS[event].text,
      time: ({time}, now) => ago(now - time),
    });
  }

  show({time, mind: {emotions, outlook}}) {
    setText(this.#run, RUNS[outlook.run]);
    this.#emotions.show(Object.entries(emotions).map(([name, score]) =>
        ({name: label(name), score, lean: outlook.leans[name]})));
    this.#events.show(outlook.events.toReversed(), time);
  }
}

/**
 * How likely the bot is to feel an emotion, and which way the last day has moved that.
 */
class Emotion {

  #name = create('span', {className: 'name'});

  #bar = create('progress', {max: 1});

  #pointer = create('span', {className: 'pointer', ariaHidden: 'true'});

  #score = create('span', {className: 'value'});

  #lean = create('span', {className: 'note'});

  element = create('li', {}, this.#name, create('span', {className: 'scale'}, this.#bar, this.#pointer), this.#score,
      this.#lean);

  update({name, score, lean}) {
    setText(this.#name, name);
    this.#bar.ariaLabel = name;
    this.#bar.value = Math.min(1, Math.max(0, score));
    setText(this.#score, score.toFixed(2));
    this.#pointer.hidden = lean === 0;
    setText(this.#pointer, lean > 0 ? '▶' : '◀');
    this.#pointer.style.left = `${100 * this.#bar.value}%`;
    setText(this.#lean, lean === 0 ? '' : `${lean > 0 ? 'more' : 'less'} than usual lately (${signedScore(lean)})`);
  }
}

function signedScore(value) {
  return value > 0 ? `+${value}` : String(value).replace('-', '−');
}

/**
 * Who the bot knows, from the strongest feeling to the weakest.
 */
class People {

  #part;

  #chips;

  #people = [];

  #online = new Set();

  constructor(elements) {
    this.#part = new Part(elements, 'people-part');
    this.#chips = new LiveList(elements.getElementById('people'), person => person.name, () => new Chip());
  }

  show({mind: {people, peopleKnown}}) {
    this.#people = people;
    this.#part.empty = people.length === 0;
    this.#part.more = peopleKnown - people.length;
    this.#showChips();
  }

  /**
   * @param online The names of the bots that have a page now.
   */
  showOnline(online) {
    this.#online = online;
    this.#showChips();
  }

  #showChips() {
    this.#chips.show(this.#people.map(person => ({...person, online: this.#online.has(person.name)})));
  }
}

/**
 * One person. It is a link while there is a page about them, which there is not for real players.
 */
class Chip {

  element = create('li');

  /**
   * What says more about the person. It is replaced when it becomes a link or stops being one.
   */
  #chip;

  #name = create('span', {className: 'name'});

  #feeling = create('span', {className: 'note'});

  update({name, feeling, grudge, deep, liking, last, playedSinceMillis, online}) {
    if (this.#chip === undefined || online !== (this.#chip.tagName === 'A')) {
      const focused = this.#chip !== undefined && this.#chip === document.activeElement;
      this.#chip = online ? create('a', {href: `#/bot/${encodeURIComponent(name)}`}) : create('span', {tabIndex: 0});
      this.#chip.append(this.#name, this.#feeling);
      this.element.replaceChildren(this.#chip);
      if (focused) {
        this.#chip.focus({preventScroll: true});
      }
    }
    setText(this.#name, name);
    setText(this.#feeling, feelingOf({feeling, deep}));
    this.#chip.className = feeling === 0.5 ? 'chip' : `chip ${feeling < 0.5 ? 'grudge' : 'liking'}`;
    // At a feeling of 0 or 1 the color is at its strongest.
    this.#chip.style.setProperty('--strength', `${Math.round(200 * Math.abs(feeling - 0.5))}%`);
    const hint = [
      name,
      `Feeling ${feeling}, where 0.5 is neutral`,
      [grudge > 0 && `${deep ? 'deep grudge' : 'grudge'} ${grudge}`, liking > 0 && `liking ${liking}`]
          .filter(Boolean).join(', '),
      last === undefined ? '' : `${DEALINGS[last]}, ${duration(playedSinceMillis)} of play ago`,
    ].filter(Boolean).join('\n');
    if (this.#chip.dataset.hint !== hint) {
      this.#chip.dataset.hint = hint;
    }
  }
}

function feelingOf({feeling, deep}) {
  if (feeling === 0.5) {
    return '● neutral';
  }
  return feeling > 0.5 ? '▲ likes' : deep ? '▼ deep grudge' : '▼ grudge';
}

/**
 * The bosses the bot has killed, with how often it did in all its life. Unlike other monsters it never forgets them.
 */
class Bosses {

  #part;

  #bosses;

  constructor(elements) {
    this.#part = new Part(elements, 'bosses-part');
    this.#bosses = textList(elements.getElementById('boss-kills'), ({name}) => name, {
      name: ({name}) => name,
      kills: ({kills}) => `${number(kills)} killed`,
    });
  }

  show({mind: {self: {bossKills, bossesKnown}}}) {
    const bosses = Object.entries(bossKills).map(([name, kills]) => ({name, kills}));
    this.#part.empty = bosses.length === 0;
    this.#part.more = bossesKnown - bosses.length;
    this.#bosses.show(bosses);
  }
}

/**
 * The monsters the bot has fought. The ones that killed it are at the top.
 */
class Monsters {

  #part;

  #monsters;

  constructor(elements) {
    this.#part = new Part(elements, 'monsters-part');
    this.#monsters = textList(elements.getElementById('monsters'), ({name, level}) => `${name} ${level}`, {
      name: ({name, level}) => `${name} (level ${level})`,
      kills: ({kills}) => `${number(kills)} killed`,
      deaths: ({deaths}) => deaths === 0 ? '' : `☠ killed it ${counted(deaths, 'time', 'times')}`,
      note: ({biggestHit, style, respect}) => [
        biggestHit === 0 ? 'never hurt it' : `hit up to ${biggestHit}`,
        style && `uses ${style.toLowerCase()}`,
        respect >= FORGOTTEN && `wary of it (${respect})`,
      ].filter(Boolean).join(', '),
    });
  }

  show({mind: {monsters, monstersKnown}}) {
    this.#part.empty = monsters.length === 0;
    this.#part.more = monstersKnown - monsters.length;
    this.#monsters.show(monsters);
  }
}

/**
 * The places the bot knows, with a warning at those it stays away from.
 */
class Places {

  #part;

  #places;

  constructor(elements) {
    this.#part = new Part(elements, 'places-part');
    this.#places = textList(elements.getElementById('places'), place => place.name, {
      name: ({name}) => label(name),
      warning: ({avoided}) => avoided ? '⚠ stays away' : '',
      note: ({familiarity, danger, crowding}) => [
        familiarity > 0 && `familiar ${familiarity}`,
        danger > 0 && `danger ${danger}`,
        ...Object.entries(crowding).map(([resource, crowded]) => `${RESOURCES[resource]} crowded ${crowded}`),
      ].filter(Boolean).join(', '),
    });
  }

  show({mind: {places, placesKnown}}) {
    this.#part.empty = places.length === 0;
    this.#part.more = placesKnown - places.length;
    this.#places.show(places);
  }
}

/**
 * The moments the bot would tell somebody about, and what it has counted.
 */
class Trophies {

  #part;

  #moments;

  #counts;

  constructor(elements) {
    this.#part = new Part(elements, 'trophies-part');
    this.#moments = textList(elements.getElementById('moments'), ({kind, time, id}) => `${kind} ${time} ${id}`, {
      name: moment => `${moment.best ? 'Best drop: ' : ''}${MOMENTS[moment.kind](moment)}`,
      time: ({time}, now) => ago(now - time),
    }, () => new MomentPicture());
    this.#counts = textList(elements.getElementById('counts'), ({name}) => name, {
      value: ({value}) => number(value),
      name: ({name}) => name,
    });
  }

  show({time, mind: {self: {counts, richest, moments, bestDrop}}}) {
    // The best drop comes first, also when it is too old to be among the moments.
    const isBest = moment => bestDrop !== undefined && moment.kind === bestDrop.kind && moment.time === bestDrop.time
        && moment.id === bestDrop.id;
    const shown = moments.filter(moment => !isBest(moment)).toReversed();
    if (bestDrop !== undefined) {
      shown.unshift({...bestDrop, best: true});
    }
    const numbers = Object.entries(counts).map(([name, value]) => ({name: COUNTS[name][value === 1 ? 0 : 1], value}));
    if (richest !== undefined) {
      numbers.push({name: 'coins at its richest', value: richest});
    }
    // Every bot has been worth something, so that alone is no trophy.
    this.#part.empty = shown.length === 0 && Object.keys(counts).length === 0;
    this.#moments.show(shown, time);
    this.#counts.show(numbers);
  }
}

/**
 * The item of a drop, or a star for a moment that is about none.
 */
class MomentPicture {

  #icon = new ItemIcon();

  #star = create('span', {className: 'star', ariaHidden: 'true'}, '★');

  element = create('span', {className: 'picture'}, this.#icon.element, this.#star);

  show({id}) {
    this.#star.hidden = id !== undefined;
    this.#icon.show(id === undefined ? undefined : {id, amount: 1});
  }
}

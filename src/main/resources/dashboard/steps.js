import {label} from './dom.js';

/**
 * How many lines of a bot's decision log are kept.
 */
export const MOST_LINES = 2000;

/**
 * How many steps one trip can have.
 */
const LONGEST_TRIP = 8;

/**
 * What a step can be about.
 */
export const KINDS = {
  trouble: {icon: '⚠️', word: 'Trouble'},
  reflex: {icon: '⚡', word: 'Reflex'},
  travel: {icon: '🚶', word: 'Travel'},
  bank: {icon: '🏦', word: 'Bank'},
  talk: {icon: '💬', word: 'Talk'},
  trade: {icon: '🤝', word: 'Trade'},
  fight: {icon: '⚔️', word: 'Fight'},
  work: {icon: '🔨', word: 'Work'},
  script: {icon: '📜', word: 'Script'},
  other: {icon: '▫️', word: 'Other'},
};

/**
 * The kinds that tell what a trip is for, with the most telling first.
 */
const PURPOSES = ['work', 'fight', 'trade', 'talk', 'bank', 'reflex', 'script', 'travel', 'other'];

/**
 * Stands for a click or a target, whose kind depends on what the bot is doing.
 */
const CLICK = 'click';
const TARGET = 'target';

/**
 * What a line is about, by its text. The first rule that matches wins. The texts come from hundreds of scripts that do
 * not know they are read here, so a line can always match none of them and then belongs to the step that is open.
 */
const RULES = [
  // These sound like trouble or banking and are neither.
  [undefined, /^(Banking request aborted|Cleared targeting cache|Shuffled |Rejected )/],
  ['script', /^Skipping candidate zone/],
  ['trouble', /\bfail(s|ed|ure)?\b|\bdid(n't| not)\b|\bcan(no|')t\b|\bcould(n't| not)\b|\b(don't|doesn't) have\b|no longer (have|available)|\bunavailable\b|\bnot (available|found|enough)\b|\bunreachable\b|timed out|took too long|stopped making progress|\bno space\b|isn't open\b|giving up|\bstuck\b|\bis missing\b|aborted because|exhausted attempts|stopping script/i],
  ['script', /^(Running script|Pausing script|Paused \{|Pushed \{|Terminating script|Initializing|Initialization (complete|hook)|Initial setup|Initial banking skipped|Skipping initial bank|Select(ing|ed) active zone|Trying candidate zone|Duration expired|(Started|Ended) aim stint)/],
  ['reflex', /^(Reflex \[|Running reflex script)/],
  ['travel', /^(WebWalk: |Web-walking |Walking |Travell?ing |Trying to travel)|\bwalking to /i],
  ['bank', /\bbank(ing)?\b|^(Depositing|Withdrawing) |^Clicking (deposit|withdraw) /i],
  ['talk', /\bdialogue\b/i],
  ['trade', /\btrad(e|ing)\b|\boffer(s|ed|ing)?\b/i],
  [CLICK, /^Attempting interaction w\/ /],
  [TARGET, /^(Selected new focus target (PersistentNpc|Bot|Player)|Selected target |Searching for a new target )/],
  ['work', /^(Using |Clicking item |Selected new focus target )/],
];

/**
 * The lines that only say what comes next. A step that has nothing else becomes a part of what follows, so the way to
 * the bank is one step with the reason for it.
 */
const ANNOUNCEMENT = /^(Banking required|Travell?ing to nearest bank|Web-walking to the nearest bank)/;

/**
 * The activities and scripts in which the bot attacks what it clicks.
 */
const FIGHTING_ACTIVITIES = new Set(['TRAINING_COMBAT', 'PROFIT_COMBAT', 'PKING']);
const FIGHTING_SCRIPT = /combat|pk|slayer|npcdrop/i;

/**
 * How many items the options of the bank move.
 */
const AMOUNTS = {1: '1', 2: '5', 3: '10', 4: 'all'};

const CLICKED = {NPC: 'NPC', OBJECT: 'Object', ITEM: 'Item'};

/**
 * What the lines say that is worth a place in the title or the note of their step. Each gets the step, the groups of
 * its pattern and the zone that the bot works in, if that is known.
 */
const FACTS = [
  [/^Banking required|nearest bank/, step => step.toBank = true],
  [/WebWalkPlan\(.*\((-?\d+),(-?\d+),\d+\)/, (step, [, x, y]) => {
    step.place = `${x}, ${y}`;
    step.underway = true;
    step.arrived = false;
  }],
  [/^WebWalk: Arrived/, step => {
    step.underway = false;
    step.arrived = true;
  }],
  [/^(Depositing|Withdrawing) (.+?)\.?$/, (step, [, way, item]) => {
    const move = step.moves.get(`${way} ${item}`) ?? {way, item};
    step.moves.set(`${way} ${item}`, move);
    step.lastMove = move;
  }],
  [/^Clicking (?:deposit|withdraw) option (\d)/, (step, [, option]) => setAmount(step, AMOUNTS[option])],
  [/^Entering amount \((\d+)\)/, (step, [, amount]) => setAmount(step, amount)],
  [/^Using (.+?) on /, (step, [, item]) => count(step, `Using ${item}`)],
  [/^Clicking item (.+?), option/, (step, [, item]) => count(step, `Clicking ${item}`)],
  [/^Running (?:reflex )?script \{(.+?)\}/, (step, [, script]) => count(step, nameOf(script))],
  [/^Reflex \[(.+?)\]/, (step, [, reflex]) => count(step, capitalized(reflex))],
  [/^Clicking dialogue option (\d+)/, (step, [, option]) => count(step, `Answer ${option}`)],
  [/^Attempting interaction w\/ (\w+)=(\d+)/, (step, [, clicked, id], zone) =>
      count(step, zone === undefined ? `${CLICKED[clicked] ?? label(clicked)} ${id}` : label(zone))],
];

/**
 * Adds the amount to what was last put into or taken out of the bank. An amount can also belong to something else, such
 * as how many items to make.
 */
function setAmount(step, amount) {
  const move = step.lastMove;
  if (move !== undefined) {
    move.amount = amount === 'all' || move.amount === 'all' ? 'all' : (move.amount ?? 0) + Number(amount);
    step.lastMove = undefined;
  }
}

function count({actions}, action) {
  actions.set(action, (actions.get(action) ?? 0) + 1);
}

/**
 * Shortens the name of a script's class: game.bot.scripts.NpcCombatScript becomes NpcCombatScript.
 */
function nameOf(className) {
  return className.slice(className.lastIndexOf('.') + 1).replace(/\$.*/, '');
}

function capitalized(text) {
  return text.charAt(0).toUpperCase() + text.slice(1);
}

/**
 * Lines in a row that are about the same thing.
 */
class Step {

  type = 'step';

  /**
   * The number of the first line. It stays when that line is forgotten, and tells the step apart from all others.
   */
  id;

  kind;

  from;

  to;

  lines = [];

  /**
   * How many of the oldest lines are forgotten.
   */
  forgotten = 0;

  /**
   * Another number for each change.
   */
  version = 0;

  /**
   * The text of the first line.
   */
  first;

  /**
   * What the bot did, with how often.
   */
  actions = new Map();

  /**
   * What the bot put into the bank and took out of it, once for each item and way.
   */
  moves = new Map();

  /**
   * The one of them whose amount comes next.
   */
  lastMove;

  /**
   * The tile the bot goes to.
   */
  place;

  toBank = false;

  underway = false;

  arrived = false;

  /**
   * Whether something else came before the bot arrived. Scripts that are paused say nothing about their trip.
   */
  stopped = false;

  /**
   * Whether a line told more than what comes next. Until then the step can become a part of that.
   */
  begun = false;

  constructor(kind, {id, time, text}) {
    this.kind = kind;
    this.id = id;
    this.from = time;
    this.first = text;
  }

  get title() {
    return TITLES[this.kind]?.(this) ?? this.first;
  }

  /**
   * What does not fit the title, or an empty text.
   */
  get note() {
    return NOTES[this.kind]?.(this) ?? '';
  }

  /**
   * What the step is about without any numbers. Steps of two trips are the same if they share it.
   */
  get key() {
    return `${this.kind} ${this.title.replace(/\d[\d,.]*/g, '#')}`;
  }

  add(line, zone) {
    this.lines.push(line);
    this.to = line.time;
    if (this.kind === 'trouble') {
      if (line.text === this.first) {
        count(this, line.text);
      }
      return;
    }
    for (const [pattern, note] of FACTS) {
      const found = pattern.exec(line.text);
      if (found) {
        note(this, found, zone);
        return;
      }
    }
  }

  /**
   * Forgets the oldest line.
   *
   * @param version The number of this change.
   */
  forget(version) {
    this.lines.shift();
    this.forgotten++;
    this.version = version;
  }
}

/**
 * Finds what the bot did most often in a step.
 */
function mainAction({actions}) {
  let main = [undefined, 0];
  for (const action of actions) {
    if (action[1] > main[1]) {
      main = action;
    }
  }
  return main;
}

const actionName = step => mainAction(step)[0];

const TITLES = {
  travel: ({place, toBank}) => toBank ? 'To the bank' : place && `To ${place}`,
  bank({moves}) {
    const parts = [['Depositing', 'put in'], ['Withdrawing', 'took']]
        .map(([way, words]) => [words, [...moves.values()].filter(move => move.way === way).map(move => move.item)])
        .filter(([, items]) => items.length > 0)
        .map(([words, items]) => `${words} ${shortList(items)}`);
    return parts.length === 0 ? 'At the bank' : capitalized(parts.join(', '));
  },
  work: step => actionName(step) ?? 'Looking for something to work on',
  fight: step => actionName(step) ?? 'Looking for a target',
  reflex: actionName,
  talk: actionName,
  script: actionName,
};

const NOTES = {
  travel: ({place, toBank, underway, arrived, stopped}) => [
    toBank ? place : undefined,
    stopped ? 'stopped on the way' : underway ? 'on its way' : arrived ? 'arrived' : undefined,
  ].filter(text => text !== undefined).join(', '),
  bank: ({moves}) => shortList([...moves.values()].filter(move => move.amount !== undefined)
      .map(({way, item, amount}) => `${way === 'Depositing' ? 'in' : 'out'} ${amount} ${item}`)),
  trouble: times,
  work: times,
  fight: times,
  reflex: times,
  talk: times,
};

function times(step) {
  const often = mainAction(step)[1];
  return often > 1 ? `${often} times` : '';
}

function shortList(items) {
  return items.length < 5 ? items.join(', ') : `${items.slice(0, 3).join(', ')} and ${items.length - 3} more`;
}

/**
 * A block of steps that repeats right after itself. The last trip can be unfinished.
 */
class Trip {

  type = 'trip';

  /**
   * The number of the first line, as for a step.
   */
  id;

  /**
   * The steps of all trips, oldest first.
   */
  steps = [];

  /**
   * How many of the oldest steps are forgotten.
   */
  #dropped = 0;

  forgotten = 0;

  /**
   * The steps of the first trip, which stay known when their lines are forgotten.
   */
  block;

  from;

  #lastFrom;

  #changed = 0;

  /**
   * Whether something else came after the trips.
   */
  ended = false;

  /**
   * @param size How many steps one trip has.
   * @param steps The steps of two trips.
   */
  constructor(size, steps) {
    this.id = steps[0].id;
    this.from = steps[0].from;
    this.block = steps.slice(0, size).map(({kind, title, key}) => ({kind, title, key}));
    steps.forEach(step => this.add(step));
  }

  add(step) {
    if (this.next === 0) {
      this.#lastFrom = step.from;
    }
    this.steps.push(step);
  }

  /**
   * Makes the same trips with one more step.
   */
  with(step) {
    const trip = new Trip(this.block.length, this.steps);
    trip.id = this.id;
    trip.from = this.from;
    trip.block = this.block;
    trip.forgotten = this.forgotten;
    trip.#dropped = this.#dropped;
    trip.#lastFrom = this.#lastFrom;
    trip.#changed = this.#changed;
    trip.add(step);
    return trip;
  }

  /**
   * The place in the block of the step that comes next.
   */
  get next() {
    return (this.#dropped + this.steps.length) % this.block.length;
  }

  /**
   * How many trips there were, with the one that is not finished.
   */
  get times() {
    return Math.ceil((this.#dropped + this.steps.length) / this.block.length);
  }

  /**
   * How long one trip takes from its start to the start of the next one, in milliseconds.
   */
  get average() {
    return (this.#lastFrom - this.from) / (this.times - 1);
  }

  get to() {
    return this.steps.at(-1).to;
  }

  get version() {
    return Math.max(this.#changed, this.steps.at(-1).version);
  }

  get title() {
    return this.block.toSorted((a, b) => PURPOSES.indexOf(a.kind) - PURPOSES.indexOf(b.kind))[0].title;
  }

  get lines() {
    return this.steps.flatMap(step => step.lines);
  }

  /**
   * Keeps later steps out, because something else came in between.
   *
   * @param version The number of this change.
   */
  end(version) {
    this.ended = true;
    this.#changed = version;
  }

  /**
   * Forgets the oldest line.
   *
   * @param version The number of this change.
   */
  forget(version) {
    this.steps[0].forget(version);
    if (this.steps[0].lines.length === 0) {
      this.steps.shift();
      this.#dropped++;
    }
    this.forgotten++;
    this.#changed = version;
  }
}

/**
 * Turns the lines of one bot's decision log into steps, and steps that repeat into trips. It only works on lines that
 * are new to it, so it does not get slower the longer it runs.
 */
export class StepLog {

  /**
   * The lines it keeps, oldest first.
   */
  lines = [];

  /**
   * The numbers of the kept lines that tell about trouble.
   */
  #troubles = [];

  /**
   * How often the log has started over. Numbers of lines and entries from before mean nothing afterwards.
   */
  run = 0;

  /**
   * Everything before the open step, oldest first.
   */
  #settled = [];

  /**
   * The step that the next line can still belong to.
   */
  #open;

  #version = 0;

  /**
   * The zone the bot works in and the script it runs, as far as the lines tell.
   */
  #zone;

  #script;

  /**
   * Takes in the newest lines of the log. Those it has already are left out, and when the log has started over, so
   * does this.
   *
   * @param lines Lines in a row with the number `id`, the `time` in epoch milliseconds and the `text`, oldest first.
   * @param activity The name of the activity the bot is in, or undefined.
   * @param script The name of the script the bot runs, or undefined. It counts until a line names one.
   */
  add(lines, activity, script) {
    if (this.#hasStartedOver(lines)) {
      this.#clear();
    }
    const last = this.lines.at(-1)?.id;
    const added = last === undefined ? lines : lines.filter(line => line.id > last);
    if (added.length === 0) {
      return;
    }
    if (last !== undefined && added[0].id > last + 1) {
      this.#settle();
      this.#settled.push({type: 'gap', id: last + 1, missed: added[0].id - last - 1, version: ++this.#version});
    }
    const fights = script === undefined ? FIGHTING_ACTIVITIES.has(activity) : FIGHTING_SCRIPT.test(script);
    for (const line of added) {
      this.#take(line, fights);
    }
    this.#forget();
  }

  /**
   * How many of the kept lines tell about trouble.
   */
  get troubles() {
    return this.#troubles.length;
  }

  /**
   * The steps, the trips and the gaps, oldest first. Each has a `type`, an `id` that never changes and rises from entry
   * to entry, and a `version` that changes with what there is to show. The step that is going on counts as a part of a
   * trip as soon as its kind fits.
   */
  get entries() {
    const open = this.#open;
    if (open === undefined) {
      return [...this.#settled];
    }
    const last = this.#settled.at(-1);
    if (last?.type === 'trip' && !last.ended && last.block[last.next].kind === open.kind) {
      return [...this.#settled.slice(0, -1), last.with(open)];
    }
    for (let size = 2; size <= LONGEST_TRIP; size++) {
      const steps = [...this.#settled.slice(1 - 2 * size), open];
      if (repeats(steps, size, (step, earlier) => step === open ? step.kind === earlier.kind : step.key === earlier.key)) {
        return [...this.#settled.slice(0, 1 - 2 * size), new Trip(size, steps)];
      }
    }
    return [...this.#settled, open];
  }

  #hasStartedOver(lines) {
    const last = this.lines.at(-1);
    if (last === undefined) {
      return false;
    }
    const newest = lines.at(-1);
    return newest === undefined || newest.id < last.id
        || lines.some(line => line.id === last.id && (line.time !== last.time || line.text !== last.text));
  }

  #clear() {
    this.run++;
    this.lines = [];
    this.#troubles = [];
    this.#settled = [];
    this.#open = undefined;
    this.#zone = undefined;
    this.#script = undefined;
  }

  #take(line, fights) {
    this.lines.push(line);
    this.#follow(line.text);
    const kind = this.#kindOf(line.text, fights);
    if (kind === 'trouble') {
      this.#troubles.push(line.id);
    }
    if (!this.#belongs(line, kind)) {
      this.#settle();
      this.#open = new Step(kind ?? 'other', line);
    }
    this.#open.add(line, this.#zone);
    this.#open.begun ||= kind !== undefined && !ANNOUNCEMENT.test(line.text);
    this.#open.version = ++this.#version;
  }

  /**
   * Tells whether a line goes on with the open step, which can turn it into another kind.
   */
  #belongs(line, kind) {
    const open = this.#open;
    if (open === undefined) {
      return false;
    }
    if (kind === undefined) {
      return true;
    }
    if (kind === 'trouble') {
      // Every trouble is named, so only the same one again can share a step.
      return open.kind === 'trouble' && open.first === line.text;
    }
    if (open.kind !== kind && (open.kind === 'other' || (kind === 'travel' || kind === 'bank') && !open.begun)) {
      open.kind = kind;
      this.#joinPrevious();
    }
    return open.kind === kind;
  }

  /**
   * Puts the open step together with the one before it if they are of one kind after all, as when the bot sets out for
   * the bank it stands at.
   */
  #joinPrevious() {
    const previous = this.#settled.at(-1);
    if (previous?.type === 'step' && previous.kind === this.#open.kind) {
      this.#settled.pop();
      previous.stopped = false;
      this.#open.lines.forEach(line => previous.add(line, this.#zone));
      this.#open = previous;
    }
  }

  /**
   * @param fights Whether the bot fights, as far as anybody knows without the lines.
   */
  #kindOf(text, fights) {
    const kind = RULES.find(([, pattern]) => pattern.test(text))?.[0];
    const open = this.#open;
    // Doors, ships and those who have to be asked are a part of the way.
    if (open?.kind === 'travel' && open.underway
        && (kind === CLICK || kind === 'talk' || text.startsWith('Reflex [continue dialogue]'))) {
      return 'travel';
    }
    if (kind === CLICK && open?.kind === 'bank' && open.moves.size === 0) {
      return 'bank';
    }
    if (kind === TARGET || kind === CLICK) {
      const fighting = this.#script === undefined ? fights : FIGHTING_SCRIPT.test(this.#script);
      return fighting && (kind === TARGET || text.includes('NPC=')) ? 'fight' : 'work';
    }
    return kind;
  }

  /**
   * Remembers where the bot works and what it runs.
   */
  #follow(text) {
    const script = /^Running script \{(.+?)\}/.exec(text);
    if (script) {
      this.#script = nameOf(script[1]);
      this.#zone = undefined;
      return;
    }
    const zone = /[zZ]one=([A-Z][A-Z0-9_]+)|new target in ([A-Z][A-Z0-9_]+) because/.exec(text);
    if (zone) {
      this.#zone = zone[1] ?? zone[2];
    }
  }

  /**
   * Closes the open step, and folds the last steps into trips if they repeat.
   */
  #settle() {
    const step = this.#open;
    this.#open = undefined;
    if (step === undefined) {
      return;
    }
    if (step.underway) {
      step.stopped = true;
      step.version = ++this.#version;
    }
    const last = this.#settled.at(-1);
    if (last?.type === 'trip' && !last.ended) {
      if (last.block[last.next].key === step.key) {
        last.add(step);
        return;
      }
      last.end(++this.#version);
    }
    this.#settled.push(step);
    for (let size = 2; size <= LONGEST_TRIP; size++) {
      const steps = this.#settled.slice(-2 * size);
      if (repeats(steps, size, (step, earlier) => step.key === earlier.key)) {
        this.#settled.splice(-2 * size, 2 * size, new Trip(size, steps));
        return;
      }
    }
  }

  /**
   * Forgets the oldest lines beyond those that are kept.
   */
  #forget() {
    let surplus = this.lines.length - MOST_LINES;
    if (surplus <= 0) {
      return;
    }
    const version = ++this.#version;
    this.lines.splice(0, surplus);
    while (this.#troubles[0] < this.lines[0].id) {
      this.#troubles.shift();
    }
    // A gap goes with the lines before it.
    while (surplus > 0 || this.#settled[0]?.type === 'gap') {
      const oldest = this.#settled[0] ?? this.#open;
      if (oldest.type !== 'gap') {
        oldest.forget(version);
        surplus--;
      }
      if (oldest.type === 'gap' || oldest.lines.length === 0) {
        this.#settled.shift();
      }
    }
  }
}

/**
 * Tells whether steps are one block twice. Trouble is never a part of one.
 *
 * @param same Compares a step of the second block with that of the first.
 */
function repeats(steps, size, same) {
  return steps.length === 2 * size
      && steps.every(step => step.type === 'step' && step.kind !== 'trouble')
      && steps.slice(size).every((step, index) => same(step, steps[index]));
}

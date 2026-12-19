import assert from 'node:assert/strict';
import {test} from 'node:test';
import {MOST_LINES, StepLog} from '../../main/resources/dashboard/steps.js';

/**
 * One trip of a bot that fills vials, as it logged it. The next one began 15 seconds later.
 */
const TRIP = `
[11:20:36] Banking request aborted by hook. inventoryFull=true, forceBanking=false, activeZone=ARDOUGNE_WATER
[11:20:36] Banking required. reason=forceBanking, activeZone=ARDOUGNE_WATER
[11:20:36] WebWalk: WebWalkPlan(cost=45.0, legs=WALK(2611,3324,0) > DOOR(2610,3324,0) > WALK(2655,3286,0))
[11:20:41] WebWalk: Arrived.
[11:20:41] Preparing to interact with bank. cachedBank=GameObject{id=2213, x=2656, y=3286, z=0, type=DEFAULT, direction=NORTH, view=ChunkUpdatableView{GLOBAL}}, bankOpen=false
[11:20:41] Attempting interaction w/ OBJECT=2213
[11:20:41] Interaction successful.
[11:20:41] Depositing Vial of water.
[11:20:41] Clicking deposit option 4.
[11:20:41] Running banking hook. initial=false
[11:20:41] Withdrawing Vial.
[11:20:41] Entering amount (28).
[11:20:41] Banking hook complete. Returning to active zone. activeZone=ARDOUGNE_WATER
[11:20:41] WebWalk: WebWalkPlan(cost=45.0, legs=WALK(2610,3324,0) > DOOR(2611,3324,0) > WALK(2616,3325,0))
[11:20:46] WebWalk: Arrived.
[11:20:47] WebWalk: WebWalkPlan(cost=2.0, legs=WALK(2616,3325,0))
[11:20:47] WebWalk: Arrived.
[11:20:47] Using Vial on GameObject{id=874, x=2617, y=3325, z=0, type=DEFAULT, direction=EAST, view=ChunkUpdatableView{GLOBAL}}.
[11:20:48] Entering amount (28).`.trim().split('\n').map(line => {
  const [, hours, minutes, seconds, text] = /^\[(\d+):(\d+):(\d+)] (.*)$/.exec(line);
  return {time: Date.UTC(2026, 11, 10, hours, minutes, seconds), text};
});

const TRIP_MILLIS = 15_000;

const TROUBLE = 'Interaction failed: web approach did not reach the target.';

/**
 * Numbers lines from 1 on.
 */
const numbered = lines => lines.map((line, index) => ({id: index + 1, ...line}));

const trips = count => Array.from({length: count}, (_, trip) =>
    TRIP.map(({time, text}) => ({time: time + trip * TRIP_MILLIS, text}))).flat();

/**
 * Makes lines a second apart out of their texts.
 */
const lines = (...texts) => numbered(texts.map((text, index) => ({time: 1000 * index, text})));

function logOf(lines, activity) {
  const log = new StepLog();
  log.add(lines, activity);
  return log;
}

const kinds = log => log.entries.map(entry => entry.type === 'step' ? entry.kind : entry.type);

const titles = log => log.entries.map(entry => entry.title);

/**
 * Checks that every line the log keeps is in exactly one entry, in the right order.
 */
function assertComplete(log) {
  assert.deepEqual(log.entries.flatMap(entry => entry.lines ?? []), log.lines);
}

test('one trip is a step for each thing the bot does', () => {
  const log = logOf(numbered(trips(1)));

  assert.deepEqual(kinds(log), ['travel', 'bank', 'travel', 'work']);
  assert.deepEqual(titles(log), ['To the bank', 'Put in Vial of water, took Vial', 'To 2616, 3325', 'Using Vial']);
  assert.deepEqual(log.entries.map(entry => entry.note),
      ['2655, 3286, arrived', 'in all Vial of water, out 28 Vial', 'arrived', '']);
  assertComplete(log);
});

test('three trips are one entry', () => {
  const log = logOf(numbered(trips(3)));

  assert.deepEqual(kinds(log), ['trip']);
  const [trip] = log.entries;
  assert.equal(trip.times, 3);
  assert.equal(trip.average, TRIP_MILLIS);
  assert.equal(trip.title, 'Using Vial');
  assert.deepEqual(trip.block.map(step => step.kind), ['travel', 'bank', 'travel', 'work']);
  assert.equal(trip.next, 0);
  assertComplete(log);
});

test('trips come out the same however the lines arrive', () => {
  const all = numbered(trips(6));
  for (const size of [1, 2, 7, 19, 30]) {
    const log = new StepLog();
    for (let end = size; end < all.length + size; end += size) {
      // As the server does, with lines that the page has already.
      log.add(all.slice(Math.max(0, end - 100), end));
      assertComplete(log);
    }
    assert.deepEqual(kinds(log), ['trip'], `${size} lines at a time`);
    assert.equal(log.entries[0].times, 6);
    assert.equal(log.lines.length, all.length);
  }
});

test('a trip that is going on is counted', () => {
  const all = numbered(trips(4));
  const log = logOf(all.slice(0, 3 * TRIP.length + 5));

  assert.deepEqual(kinds(log), ['trip']);
  assert.equal(log.entries[0].times, 4);
  assert.notEqual(log.entries[0].next, 0);
  assert.equal(log.entries[0].average, TRIP_MILLIS);
});

test('trouble ends the trips and stands by itself', () => {
  const before = trips(2).concat(trips(3).slice(2 * TRIP.length, 2 * TRIP.length + 4));
  const time = before.at(-1).time;
  const after = trips(2).map(line => ({...line, time: line.time + 60_000}));
  const log = logOf(numbered([...before, {time, text: TROUBLE}, ...after]));

  assert.deepEqual(kinds(log), ['trip', 'trouble', 'trip']);
  const [cut, trouble, next] = log.entries;
  assert.equal(cut.times, 3);
  assert.ok(cut.ended);
  assert.notEqual(cut.next, 0);
  assert.equal(trouble.title, TROUBLE);
  assert.equal(next.times, 2);
  assert.equal(log.troubles, 1);
  assertComplete(log);
});

test('trips that end are something new to show', () => {
  const all = numbered([...trips(3), ...trips(4).slice(3 * TRIP.length, 3 * TRIP.length + 13),
    {time: 1, text: TROUBLE}, {time: 2, text: 'Opening bank.'}]);
  const log = logOf(all.slice(0, -2));
  const before = log.entries[0].version;
  log.add(all.slice(0, -1));
  log.add(all);

  assert.ok(log.entries[0].ended);
  assert.notEqual(log.entries[0].version, before);
});

test('failures of many wordings are trouble', () => {
  for (const text of ['WebWalk: all 3 attempts failed. No trip to an interaction stand.',
    'Banking aborted because no usable bank was resolved.', 'Initialization hook returned false. Stopping script.',
    'No active zone could be selected. Stopping script.', 'Not enough coins.', 'No space for the items.',
    "Shop doesn't have that item.", 'bob took too long to accept.', 'Alchemy cast did not consume Coal.',
    'Trade negotiation expired or stopped making progress.', 'Temple Trekking: bridge stage 2 is missing at 1.',
    "Can't find Coal.", 'WebWalk: the bank at 1 is unavailable.', "The bank isn't open."]) {
    assert.deepEqual(kinds(logOf(lines(text))), ['trouble'], text);
  }
  for (const text of ["WebWalk: the trip from the bank needs nothing from it, so the bank isn't opened.",
    "Skipping candidate zone the bot can't enter. zone=EDGEVILLE_MAIN, reason=x", 'Duration expired. Completing script normally.',
    'Marketplace visit expired.', 'Initialization complete.']) {
    assert.equal(logOf(lines(text)).troubles, 0, text);
  }
});

test('what goes through the bank is added up by item', () => {
  const round = ['Depositing Coal.', 'Clicking deposit option 2.'];
  const log = logOf(lines(...round, ...round, ...round, 'Depositing Bones.', 'Clicking deposit option 4.',
      'Withdrawing Iron ore.', 'Entering amount (10).', 'Entering amount (28).'));

  assert.deepEqual(titles(log), ['Put in Coal, Bones, took Iron ore']);
  assert.equal(log.entries[0].note, 'in 15 Coal, in all Bones, out 10 Iron ore');
});

test('steps that repeat with trouble in each are not folded', () => {
  const round = ['Using Vial on GameObject{id=874}.', TROUBLE];
  assert.deepEqual(kinds(logOf(lines(...round, ...round, ...round))),
      ['work', 'trouble', 'work', 'trouble', 'work', 'trouble']);
});

test('every trouble is named, and the same one again is counted', () => {
  const log = logOf(lines(TROUBLE, 'No target found. Delaying before retry.', TROUBLE, "I don't have Bronze arrow."));

  assert.deepEqual(titles(log), [TROUBLE, "I don't have Bronze arrow."]);
  assert.equal(log.entries[0].note, '2 times');
  assert.equal(log.troubles, 3);
});

test('what only sounds like trouble is none', () => {
  const log = logOf(lines('Using Vial on GameObject{id=874}.',
      'Banking request aborted by hook. inventoryFull=true, forceBanking=false, activeZone=EDGEVILLE_MAIN',
      'Rejected combat target id=3 at Position{x=1, y=2, z=0}: multi-combat check failed.',
      'Cleared targeting cache because target search timed out.',
      'Shuffled 3 target option(s); dexterity distance-sort did not trigger.'));

  assert.deepEqual(kinds(log), ['work']);
  assert.equal(log.troubles, 0);
});

test('a different step ends the trips', () => {
  const log = logOf(numbered([...trips(2), {time: 1, text: 'Reflex [responding to combat] triggered.'}]));

  assert.deepEqual(kinds(log), ['trip', 'reflex']);
  assert.equal(log.entries[0].times, 2);
});

test('a step that starts like the next one of a trip but is another leaves it', () => {
  const other = [{time: 1, text: 'Banking required. reason=forceBanking'}, {time: 1, text: 'WebWalk: Arrived.'},
    {time: 2, text: 'Depositing Coal.'}];
  const log = logOf(numbered([...trips(2), ...other]));
  assert.deepEqual(kinds(log), ['trip']);

  log.add([{id: log.lines.length + 1, time: 3, text: 'Using Coal on GameObject{id=1}.'}]);
  assert.deepEqual(kinds(log), ['trip', 'bank', 'work']);
  assertComplete(log);
});

test('blocks of two to eight steps are trips, longer ones are not', () => {
  const step = index => `Running reflex script {game.Script${'abcdefghi'[index]}}.`;
  const others = ['Using Vial on GameObject{id=1}.', 'WebWalk: Arrived.'];
  for (let size = 2; size <= 9; size++) {
    const block = Array.from({length: size}, (_, index) => index % 2 === 0 ? step(index) : others[(index >> 1) % 2]);
    // A step of its own at the end, so that the first and the last of a block are not the same kind.
    if (size % 2 === 1) {
      block[size - 1] = `Clicking item Bones, option ${size}.`;
    }
    const log = logOf(lines(...block, ...block));
    assert.deepEqual(kinds(log).includes('trip'), size <= 8, `${size} steps: ${kinds(log)}`);
  }
});

test('an unknown line belongs to the step that is open', () => {
  const log = logOf(lines('Using Vial on GameObject{id=874}.', 'The wording of this changed yesterday.', ''));

  assert.deepEqual(kinds(log), ['work']);
  assertComplete(log);
});

test('a log of nothing but unknown lines is kept', () => {
  const log = logOf(lines('What is this?', 'And this?'));

  assert.deepEqual(kinds(log), ['other']);
  assert.deepEqual(titles(log), ['What is this?']);
  assertComplete(log);
});

test('unknown lines at the start go with the first step', () => {
  const log = logOf(lines('What is this?', 'WebWalk: WebWalkPlan(cost=2.0, legs=WALK(2616,3325,0))'));

  assert.deepEqual(kinds(log), ['travel']);
  assert.deepEqual(titles(log), ['To 2616, 3325']);
});

test('setting out for the bank that the bot stands at is one step with what it does there', () => {
  const log = logOf(lines('Using Vial on GameObject{id=1}.', 'Opening bank.', 'Travelling to nearest bank.',
      'Web-walking to the nearest bank.', 'Depositing Coal.', 'Clicking deposit option 4.'));

  assert.deepEqual(kinds(log), ['work', 'bank']);
  assert.equal(log.entries.at(-1).title, 'Put in Coal');
  assertComplete(log);
});

test('two steps in a row are never of one kind', () => {
  const log = logOf(lines('Opening bank.', 'Banking required. reason=x', 'Travelling to nearest bank.', 'Opening bank.',
      'WebWalk: Arrived.', 'Travelling to nearest bank.', 'WebWalk: WebWalkPlan(cost=2.0, legs=WALK(1,2,0))',
      'What is this?', 'Opening bank.'));
  const steps = kinds(log);

  assert.ok(steps.every((kind, index) => kind !== steps[index - 1]), String(steps));
  assertComplete(log);
});

test('a single line is a step', () => {
  const log = logOf(lines('Opening bank.'));

  assert.deepEqual(kinds(log), ['bank']);
  assertComplete(log);
});

test('an empty log has no entries', () => {
  assert.deepEqual(logOf([]).entries, []);
});

test('a click on an NPC is a fight only when the bot fights', () => {
  const click = 'Attempting interaction w/ NPC=45';
  assert.deepEqual(kinds(logOf(lines(click), 'TRAINING_COMBAT')), ['fight']);
  assert.deepEqual(kinds(logOf(lines(click), 'TRAINING_SKILLS')), ['work']);
  assert.deepEqual(kinds(logOf(lines(click))), ['work']);
  const script = name => lines(`Running script {game.bot.scripts.${name}}.`, click);
  assert.deepEqual(kinds(logOf(script('NpcCombatScript'), 'TRAINING_SKILLS')), ['script', 'fight']);
  assert.deepEqual(kinds(logOf(script('skills.PickpocketBotScript'), 'TRAINING_COMBAT')), ['script', 'work']);
  assert.deepEqual(kinds(logOf(lines('Opening bank.', click), 'TRAINING_COMBAT')), ['bank']);

  // The script that runs now tells it while no line does.
  const running = (name, ...texts) => {
    const log = new StepLog();
    log.add(lines(...texts), undefined, name);
    return kinds(log);
  };
  assert.deepEqual(running('NpcCombatScript', click), ['fight']);
  assert.deepEqual(running('NpcCombatScript', 'Running script {game.bot.scripts.skills.PickpocketBotScript}.', click),
      ['script', 'work']);
});

test('doors and guards on the way are a part of it', () => {
  const log = logOf(lines('WebWalk: WebWalkPlan(cost=9.0, legs=DOOR(1,2,0) > WALK(3,4,0))',
      'Attempting interaction w/ OBJECT=1530', 'Reflex [continue dialogue] triggered.', 'Clicking dialogue option 1.',
      'WebWalk: Arrived.', 'Attempting interaction w/ OBJECT=2090'));

  assert.deepEqual(kinds(log), ['travel', 'work']);
});

test('a trip that something else cuts short is not on its way any more', () => {
  const plan = 'WebWalk: WebWalkPlan(cost=9.0, legs=WALK(3,4,0))';
  const log = logOf(lines(plan));
  assert.equal(log.entries[0].note, 'on its way');
  const before = log.entries[0].version;

  log.add(lines(plan, 'Pausing script {game.bot.scripts.NpcCombatScript}.'));

  assert.equal(log.entries[0].note, 'stopped on the way');
  assert.notEqual(log.entries[0].version, before);
});

test('clicks without a name are called after the zone', () => {
  const log = logOf(lines('Selected active zone because bot is already inside it. zone=VARROCK_SW_MINE',
      'Attempting interaction w/ OBJECT=2090', 'Attempting interaction w/ OBJECT=2091'));

  assert.deepEqual(titles(log).at(-1), 'Varrock SW Mine');
  assert.equal(log.entries.at(-1).note, '2 times');
});

test('missed lines are a gap that nothing folds across', () => {
  const all = numbered(trips(4));
  const log = logOf(all.slice(0, 2 * TRIP.length));
  log.add(all.slice(2 * TRIP.length + 12));

  assert.deepEqual(kinds(log).slice(0, 2), ['trip', 'gap']);
  assert.equal(log.entries[1].missed, 12);
  assert.equal(log.entries[1].id, 2 * TRIP.length + 1);
  assertComplete(log);
});

test('the log starts over with the numbers', () => {
  const log = logOf(numbered(trips(2)));
  log.add(lines('Opening bank.'));
  assert.equal(log.run, 1);
  assert.deepEqual(kinds(log), ['bank']);
  assert.equal(log.lines.length, 1);

  // The bot is back and has logged more lines than the page knew, so only their content tells them apart.
  log.add(lines('Eating food.', 'Opening bank.', 'Depositing Coal.'));
  assert.equal(log.run, 2);
  assert.equal(log.lines.length, 3);

  log.add([]);
  assert.equal(log.run, 3);
  assert.deepEqual(log.entries, []);
});

test('lines that come again change nothing', () => {
  const all = numbered(trips(2));
  const log = logOf(all);
  const versions = log.entries.map(entry => entry.version);
  log.add(all);

  assert.deepEqual(log.entries.map(entry => entry.version), versions);
  assert.equal(log.lines.length, all.length);
});

test('numbers of entries rise, and only what changes gets a new version', () => {
  const texts = ['Using Vial on GameObject{id=1}.', TROUBLE, 'Opening bank.', TROUBLE, 'Clicking item Bones, option 1.'];
  const log = logOf(lines(...texts));
  const before = log.entries;
  log.add([...log.lines, {id: 6, time: 6000, text: 'Clicking item Bones, option 1.'}]);

  const after = log.entries;
  assert.ok(after.every((entry, index) => index === 0 || entry.id > after[index - 1].id));
  assert.deepEqual(after.slice(0, -1).map(entry => entry.version), before.slice(0, -1).map(entry => entry.version));
  assert.equal(after.at(-1).note, '2 times');
});

test('the oldest lines are forgotten, and trips go on counting', () => {
  const count = 150;
  const all = numbered(trips(count));
  const log = new StepLog();
  for (let end = 50; end < all.length + 50; end += 50) {
    log.add(all.slice(Math.max(0, end - 100), end));
  }

  assert.equal(log.lines.length, MOST_LINES);
  assert.deepEqual(kinds(log), ['trip']);
  const [trip] = log.entries;
  assert.equal(trip.times, count);
  assert.equal(trip.average, TRIP_MILLIS);
  assert.equal(trip.forgotten, all.length - MOST_LINES);
  assert.equal(trip.id, 1);
  assertComplete(log);
});

test('steps, gaps and trouble are forgotten with their lines', () => {
  const log = logOf(lines(TROUBLE, 'Opening bank.'));
  const rest = Array.from({length: MOST_LINES - 1}, (_, index) => ({id: index + 10, time: 5000,
    text: index % 2 === 0 ? `I don't have ${index}.` : 'Opening bank.'}));
  log.add(rest);
  assert.deepEqual(kinds(log).slice(0, 2), ['bank', 'gap']);
  assert.equal(log.troubles, MOST_LINES / 2);

  log.add([{id: MOST_LINES + 9, time: 6000, text: 'Opening bank.'}]);
  assert.equal(log.entries[0].type, 'step');
  assert.equal(log.lines.length, MOST_LINES);
  assertComplete(log);
});

test('markup in a line stays text', () => {
  const evil = '<img src=x onerror="alert(1)">';
  assert.deepEqual(titles(logOf(lines(`Using ${evil} on GameObject{id=1}.`, `I don't have ${evil}.`))),
      [`Using ${evil}`, `I don't have ${evil}.`]);
});

import assert from 'node:assert/strict';
import {test} from 'node:test';
import {readAddress, writeAddress} from '../../main/resources/dashboard/address.js';
import {band, roundTop, stack, timesBetween, withDots} from '../../main/resources/dashboard/chart.js';
import {changeOf, hourly} from '../../main/resources/dashboard/economy.js';
import {Layout, groupsOf, mutual, relationsOf} from '../../main/resources/dashboard/graph.js';
import {layersOf} from '../../main/resources/dashboard/history.js';
import {BANDS, byPersonality, combatBands, leaders, levelBands} from '../../main/resources/dashboard/people.js';

const bot = (username, more = {}) =>
    ({username, personality: 'NONE', combatLevel: 3, levels: [1, 1], wealth: 0, online: false, ...more});

test('every page has an address', () => {
  for (const view of ['population', 'social', 'history', 'health', 'economy']) {
    const {view: found, asked} = readAddress(writeAddress(view, {who: 'brad nomad', none: undefined}));
    assert.equal(found, view);
    assert.equal(asked.get('who'), 'brad nomad');
  }
});

test('levels fall into bands of ten', () => {
  const bots = [1, 9, 10, 89, 90, 99].map(level => bot('a', {levels: [level]}));
  assert.deepEqual(levelBands(bots, 0), [2, 1, 0, 0, 0, 0, 0, 0, 1, 2]);
  assert.deepEqual([BANDS[0], BANDS[9]], [{from: 1, until: 9}, {from: 90, until: 99}]);
});

test('combat levels reach up to 126', () => {
  const bands = combatBands([3, 9, 10, 126].map(combatLevel => bot('a', {combatLevel})));
  assert.deepEqual(bands[0], {from: 3, until: 9, count: 2});
  assert.deepEqual(bands.at(-1), {from: 120, until: 126, count: 1});
});

test('equal leaders share a rank and are in the order of their names', () => {
  const bots = [bot('cat', {wealth: 5}), bot('bob', {wealth: 5}), bot('amy', {wealth: 1}), bot('dan', {wealth: 9})];
  assert.deepEqual(leaders(bots, ({wealth}) => wealth, 4).map(({bot, rank}) => [bot.username, rank]),
      [['dan', 1], ['bob', 2], ['cat', 2], ['amy', 4]]);
  assert.equal(leaders(bots, ({wealth}) => wealth, 2).length, 2);
});

test('personalities are summed up', () => {
  const [most, other] = byPersonality([bot('a', {wealth: 1}), bot('b', {wealth: 9, online: true}),
    bot('c', {wealth: 3, combatLevel: 6}), bot('d', {personality: 'PKER'})]);
  assert.deepEqual(most, {personality: 'NONE', bots: 3, online: 1, combat: 4, total: 2, wealth: 3});
  assert.equal(other.personality, 'PKER');
});

test('those who know each other end up closer than the others', () => {
  const settle = () => {
    const layout = new Layout(20, [[0, 19], [1, 18]]);
    let steps = 0;
    while (!layout.resting) {
      layout.step();
      steps++;
    }
    return {layout, steps};
  };
  const {layout: {x, y, bounds}, steps} = settle();
  const distance = (a, b) => Math.hypot(x[a] - x[b], y[a] - y[b]);
  assert.ok(steps < 400);
  assert.ok(distance(0, 19) < distance(0, 1) && distance(1, 18) < distance(1, 19), 'ties do not pull');
  assert.ok([...x, ...y].every(Number.isFinite));
  assert.ok(x.every((value, place) => value > bounds.minX && value < bounds.maxX && y[place] > bounds.minY));
  assert.deepEqual(settle().layout.x, x);
});

test('people stay about where they were when somebody joins', () => {
  const links = [[0, 1], [1, 2]];
  const rest = layout => {
    while (!layout.resting) {
      layout.step();
    }
    return layout;
  };
  const first = rest(new Layout(3, links));
  const before = [0, 1, 2].map(place => ({x: first.x[place], y: first.y[place]}));
  const second = rest(new Layout(4, [...links, [2, 3]], [...before, undefined]));
  before.forEach(({x, y}, place) => assert.ok(Math.hypot(second.x[place] - x, second.y[place] - y) < 15));
  assert.ok(Math.hypot(second.x[3] - second.x[2], second.y[3] - second.y[2]) < 80);
});

test('people who start on one spot are pushed apart', () => {
  const layout = new Layout(2, []);
  layout.x.fill(0);
  layout.y.fill(0);
  layout.step();
  assert.notEqual(layout.x[0], layout.x[1]);
});

const ties = [
  {from: 0, to: 1, grudge: 0.2, liking: 0},
  {from: 1, to: 0, grudge: 0.5, liking: 0.1},
  {from: 2, to: 0, grudge: 0, liking: 0.3},
  {from: 0, to: 2, grudge: 0.4, liking: 0},
];

test('relations go both ways, with the strongest first', () => {
  const [first] = relationsOf([{name: 'a'}, {name: 'b'}, {name: 'c'}, {name: 'd'}], ties);
  assert.deepEqual(first.feels.map(({other, bad}) => [other, bad]), [[2, true], [1, true]]);
  assert.deepEqual(first.felt.map(({other, bad}) => [other, bad]), [[1, true], [2, false]]);
});

test('a feud takes a grudge from both sides', () => {
  assert.deepEqual(mutual(ties, true), [{one: 0, other: 1, strength: 0.7}]);
  assert.deepEqual(mutual(ties, false), []);
});

test('groups are found through others', () => {
  const link = (from, to) => ({from, to});
  assert.deepEqual(groupsOf(6, [link(0, 1), link(2, 1), link(4, 5)]).map(group => group.toSorted()), [[0, 1, 2], [4, 5], [3]]);
});

test('scales divide into four round steps', () => {
  for (const value of [0, 3, 5, 12, 99, 487, 5_400_000]) {
    const top = roundTop(value);
    assert.ok(top >= value && top % 4 === 0 && top <= Math.max(4, 1.7 * value + 4), `${value} gives ${top}`);
  }
});

test('layers lie on top of each other and share their gaps', () => {
  const layers = stack([[1, null, 2], [3, null, 4]]);
  assert.deepEqual(layers[1], {floor: [1, null, 2], top: [4, null, 6]});
  assert.equal(band(layers[1], 3, 8), 'M0 50L0 87.5ZM2 25L2 75Z');
  assert.deepEqual(stack([]), []);
});

test('a value without neighbors is a dot', () => {
  assert.equal(withDots('M0 75M3 50L4 50M6 1'), 'M0 75L0 75M3 50L4 50M6 1L6 1');
  assert.equal(withDots(''), '');
});

test('a week names its days and a day its hours', () => {
  const from = new Date(2026, 11, 14, 13, 20).getTime();
  const hour = 3_600_000;
  assert.equal(timesBetween(from, from + 168 * hour).length, 7);
  assert.deepEqual(timesBetween(from, from + 24 * hour).map(({time}) => new Date(time).getHours()), [16, 20, 0, 4, 8, 12]);
});

test('activities go into layers and nobody is lost', () => {
  const layers = layersOf({bots: 20, activities: {TRAINING_SKILLS: 5, PROFIT_SKILLS: 1, PKING: 2, FOOD_BULK: 3}});
  assert.deepEqual(layers, [6, 0, 0, 0, 2, 0, 3, 9]);
});

test('samples go into the hour they were taken in', () => {
  const hour = 3_600_000;
  const until = 100 * hour;
  const samples = [{time: until - 9 * hour, coins: 1}, {time: until - 2 * hour, coins: 2}, {time: until - 1, coins: 3}];
  assert.deepEqual(hourly(samples, until, 4, ({coins}) => coins), [null, null, 2, 3]);
});

test('changes of a price are short', () => {
  assert.deepEqual([changeOf(100, 105), changeOf(100, 150), changeOf(100, 340), changeOf(200, 50)],
      ['+5.0%', '+50%', '\u00d73.4', '\u221275%']);
});

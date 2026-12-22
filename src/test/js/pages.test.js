import assert from 'node:assert/strict';
import {test} from 'node:test';
import {addressOfItem, readAddress} from '../../main/resources/dashboard/address.js';
import {tripOf, tripsOf} from '../../main/resources/dashboard/bosses.js';
import {barsOf, rangeOf} from '../../main/resources/dashboard/chart.js';
import {search} from '../../main/resources/dashboard/economy.js';
import {GroupedLayout, around, circlesOf, feelingsByPersonality, relationsOf, viewOf} from '../../main/resources/dashboard/graph.js';
import {pricesOver, trendOf, volumeOver} from '../../main/resources/dashboard/item.js';

test('an item has an address', () => {
  const {view, asked} = readAddress(addressOfItem(453));
  assert.deepEqual([view, asked.get('id')], ['item', '453']);
});

test('a search takes every word and puts what starts with it first', () => {
  const items = ['Black rune', 'Rune arrow', 'Rune platebody', 'Coal'].map(name => ({name}));
  assert.deepEqual(search(items, ' RUNE ').map(({name}) => name), ['Rune arrow', 'Rune platebody', 'Black rune']);
  assert.deepEqual(search(items, 'plate rune').map(({name}) => name), ['Rune platebody']);
  assert.deepEqual(search(items, 'dragon'), []);
});

test('a price stays until it changes, and is unknown before the first', () => {
  const points = [{time: 15, price: 7}, {time: 31, price: 9}];
  assert.deepEqual(pricesOver(points, 5, 0, 0, 10, 5), [5, 7, 7, 9, 9]);
  assert.deepEqual(pricesOver(points, 5, 12, 0, 10, 5), [null, 7, 7, 9, 9]);
  assert.deepEqual(pricesOver([], 5, 0, 0, 10, 2), [5, 5]);
});

test('hours of trades are summed up, and those outside of the chart are left out', () => {
  const hour = (time, amount) => ({time, trades: 1, amount, sold: amount, coins: 2 * amount});
  const sums = volumeOver([hour(-1, 9), hour(0, 1), hour(5, 2), hour(12, 4), hour(20, 9)], 0, 10, 2);
  assert.deepEqual(sums, [{trades: 2, amount: 3, sold: 3, coins: 6}, {trades: 1, amount: 4, sold: 4, coins: 8}]);
});

test('small changes of a price are no trend', () => {
  assert.deepEqual([trendOf(1005, 1000), trendOf(1020, 1000), trendOf(900, 1000)], ['Steady', 'Rising', 'Falling']);
});

test('a scale that begins above 0 holds every value in four whole steps', () => {
  for (const values of [[150, 152], [150, 150], [1_500_000, 1_430_200], [98, 101, 107], [20, 24], [1, 2], [], [5, 5]]) {
    const {bottom, top} = rangeOf(values);
    assert.ok(values.every(value => value >= bottom && value <= top) && bottom >= 0 && top > bottom, `${values}: ${bottom} ${top}`);
    assert.ok((top - bottom) % 4 === 0 || bottom > 0 && Number.isInteger((top - bottom) / 4), `${values}: ${bottom} ${top}`);
  }
  assert.ok(rangeOf([1000, 1010]).bottom > 900);
  assert.equal(rangeOf([10, 1000]).bottom, 0);
});

test('only values above 0 have a bar', () => {
  assert.equal(barsOf([0, null, 5], 10), 'M1.6 100V50h0.8V100Z');
});

test('bosses belong to trips, whatever their capital letters', () => {
  assert.equal(tripOf('King black dragon').name, 'King Black Dragon');
  assert.equal(tripOf('Verac the Defiled').name, 'Barrows brothers');
  assert.equal(tripOf('Elvarg').name, 'Elvarg');
  const trips = tripsOf([{name: 'Dharok the Wretched', kills: 2}, {name: 'Ahrim the Blighted', kills: 3},
    {name: 'Elvarg', kills: 1}], [{boss: 'King black dragon', members: [{}, {}]}]);
  const of = name => trips.find(trip => trip.name === name);
  assert.deepEqual([of('Barrows brothers').kills, of('King Black Dragon').bots, of('Elvarg').kills], [5, 2, 1]);
  assert.equal(trips.length, 8);
});

const grudge = (from, to, strength = 0.5) => ({from, to, grudge: strength, liking: 0});
const liking = (from, to) => ({from, to, grudge: 0, liking: 0.3});
const people = Array.from({length: 14}, (_, place) => ({name: `p${place}`, personality: place < 2 ? 'PKER' : 'NONE',
  online: place < 3}));

test('a view keeps only the ties that answer its question', () => {
  const ties = [grudge(1, 0), grudge(2, 0), grudge(0, 1), liking(3, 1), liking(4, 5), liking(5, 4), grudge(6, 7), liking(7, 6)];
  assert.deepEqual(viewOf(people, ties, 'resented').hubs, [0, 1, 7]);
  assert.equal(viewOf(people, ties, 'resented').ties.length, 4);
  assert.deepEqual(viewOf(people, ties, 'liked').hubs, [1, 4, 5, 6]);
  assert.deepEqual(viewOf(people, ties, 'mutual').ties.map(({from, to}) => [from, to]), [[1, 0], [0, 1], [4, 5], [5, 4]]);
  assert.equal(viewOf(people, ties, 'online').ties.length, 3);
  assert.equal(viewOf(people, ties, 'all').ties.length, ties.length);
});

test('only some people stand in the middle', () => {
  const ties = Array.from({length: 13}, (_, place) => grudge(place, place + 1));
  assert.equal(viewOf(people, ties, 'resented').hubs.length, 8);
});

test('around somebody are their ties and those between the others', () => {
  const ties = [grudge(0, 1), liking(2, 0), grudge(1, 2), grudge(2, 3)];
  assert.deepEqual(around(ties, 0), ties.slice(0, 3));
  assert.deepEqual(around(ties, 9), []);
});

test('personalities are compared for one of their bots', () => {
  const relations = relationsOf(people.slice(0, 4), [grudge(2, 0), grudge(3, 0), grudge(3, 1), liking(0, 2)]);
  const [pker, none] = feelingsByPersonality(relations);
  assert.deepEqual([pker.personality, pker.resented, pker.likes], ['PKER', 1.5, 0.5]);
  assert.deepEqual([none.resents, none.liked], [1.5, 0.5]);
});

test('groups lie beside each other and never over each other', () => {
  const links = [[0, 1], [1, 2], [3, 4], [5, 6], [6, 7], [7, 5], [8, 9]];
  const settle = before => {
    const layout = new GroupedLayout(10, links, before);
    let steps = 0;
    while (!layout.resting) {
      layout.step();
      steps++;
    }
    return {layout, steps};
  };
  const {layout, steps} = settle();
  const boxes = [[0, 1, 2], [3, 4], [5, 6, 7], [8, 9]].map(group => [layout.x, layout.y].map(values =>
      [Math.min(...group.map(place => values[place])), Math.max(...group.map(place => values[place]))]));
  boxes.forEach((one, index) => boxes.slice(index + 1).forEach(other =>
      assert.ok([0, 1].some(axis => one[axis][1] < other[axis][0] || other[axis][1] < one[axis][0]))));
  const {minX, minY, maxX, maxY} = layout.bounds;
  assert.ok(layout.x.every(x => x > minX && x < maxX) && layout.y.every(y => y > minY && y < maxY));
  assert.ok(settle(layout.positions).steps < steps, 'It did not go on from where everybody was.');
});

test('a layout without anybody rests', () => {
  const layout = new GroupedLayout(0, []);
  layout.step();
  assert.ok(layout.resting);
});

test('the view of the circles leaves out grudges and friends in other circles', () => {
  const members = [0, 0, 0, 1, undefined].map((circle, place) => ({name: `p${place}`, circle}));
  assert.deepEqual(circlesOf(members), [[0, 1, 2], [3]]);
  const ties = [liking(0, 1), grudge(1, 2), liking(2, 3), liking(4, 4)];
  assert.deepEqual(viewOf(members, ties, 'circles').ties, [liking(0, 1)]);
});

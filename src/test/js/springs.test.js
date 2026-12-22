import assert from 'node:assert/strict';
import {test} from 'node:test';
import {Springs} from '../../main/resources/dashboard/graph.js';

/**
 * Two who know each other, a stranger beside the first one, and one far away.
 */
function some() {
  const layout = {x: Float64Array.of(0, 30, 0, 500), y: Float64Array.of(0, 0, 35, 0)};
  return {layout, springs: new Springs(layout, [[0, 1]])};
}

function run(springs, steps) {
  for (let step = 0; step < steps; step++) {
    springs.step();
  }
}

test('those who are tied follow, others make room and those far away stay', () => {
  const {springs} = some();
  springs.hold(0, 0, 25);
  run(springs, 100);
  assert.deepEqual([springs.x[0], springs.y[0]], [0, 25]);
  assert.ok(springs.y[1] > 5);
  assert.ok(springs.y[2] > 37);
  assert.ok(Math.abs(springs.x[3] - 500) < 1e-6);
});

test('everybody bounces past their own place and ends in it', () => {
  const {layout, springs} = some();
  springs.hold(0, -100, 0);
  run(springs, 100);
  springs.drop();
  let most = 0;
  for (let step = 0; step < 400 && !springs.resting; step++) {
    springs.step();
    most = Math.max(most, springs.x[0]);
  }
  assert.ok(most > 3);
  assert.ok(springs.resting);
  assert.deepEqual(springs.x, layout.x);
  assert.deepEqual(springs.y, layout.y);
});

test('somebody with many ties hardly follows one of them', () => {
  const count = 60;
  const x = Float64Array.from({length: count}, (_, place) => place === 0 ? 0 : 100 * Math.cos(place));
  const y = Float64Array.from({length: count}, (_, place) => place === 0 ? 0 : 100 * Math.sin(place));
  const springs = new Springs({x, y}, Array.from({length: count - 1}, (_, place) => [0, place + 1]));
  springs.hold(1, 400, 0);
  run(springs, 200);
  assert.ok(Math.hypot(springs.x[0], springs.y[0]) < 40);
});

test('a crowd comes to rest wherever somebody is dragged', () => {
  const count = 400;
  const x = Float64Array.from({length: count}, (_, place) => 9 * Math.sqrt(place) * Math.cos(place * 2.4));
  const y = Float64Array.from({length: count}, (_, place) => 9 * Math.sqrt(place) * Math.sin(place * 2.4));
  const links = Array.from({length: count - 1}, (_, place) => [place % 8, place + 1]).filter(([a, b]) => a !== b);
  const springs = new Springs({x, y}, links);
  for (let step = 0; step < 200; step++) {
    springs.hold(0, 300 * Math.sin(step / 9), 200 * Math.cos(step / 5));
    springs.step();
  }
  springs.drop();
  run(springs, 1000);
  assert.ok(springs.resting);
});

test('somebody who is only held in place moves nobody', () => {
  const {layout, springs} = some();
  springs.hold(0, 0, 0);
  run(springs, 5);
  assert.deepEqual(springs.x, layout.x);
  springs.drop();
  springs.step();
  assert.ok(springs.resting);
});

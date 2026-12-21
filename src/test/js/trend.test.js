import assert from 'node:assert/strict';
import {test} from 'node:test';
import {memory, minutes} from '../../main/resources/dashboard/format.js';
import {outline, topOf} from '../../main/resources/dashboard/trend.js';

test('a full list goes from edge to edge', () => {
  assert.deepEqual(outline([0, 2, 4], 3, 4), {
    line: 'M0 100L1 50L2 0',
    area: 'M0 100L0 100L1 50L2 0L2 100Z',
  });
});

test('the last value is at the right edge while there are few', () => {
  assert.equal(outline([1, 1], 240, 4).line, 'M238 75L239 75');
});

test('a missing value is a gap', () => {
  assert.deepEqual(outline([1, null, null, 2, 2, null], 6, 4), {
    line: 'M0 75M3 50L4 50',
    area: 'M0 100L0 75L0 100ZM3 100L3 50L4 50L4 100Z',
  });
});

test('nothing is drawn without values', () => {
  assert.deepEqual(outline([], 240, 4), {line: '', area: ''});
  assert.deepEqual(outline([null], 240, 4), {line: '', area: ''});
});

test('memory has one decimal at most', () => {
  assert.equal(memory(5048), '4.9 GiB');
  assert.equal(memory(6144), '6 GiB');
  assert.equal(memory(10240), '10 GiB');
  assert.equal(memory(300), '0.3 GiB');
});

test('the drawing reaches up to the limit once a value comes near it', () => {
  assert.equal(topOf([300, null, 50], 600), 600);
  assert.equal(topOf([900], 600), 900);
  assert.equal(topOf([], 600), 600);
  assert.equal(topOf([0, null], 600), 600);
});

test('and otherwise up to a round number above the values', () => {
  assert.equal(topOf([0.51, 0.3], 32), 0.6);
  assert.equal(topOf([0.9], 32), 1.5);
  assert.equal(topOf([81], 600), 100);
  assert.equal(topOf([95], 600), 150);
  assert.equal(topOf([0.01], 4), 0.015);
});

test('minutes have two units at most', () => {
  assert.equal(minutes(0), '< 1 m');
  assert.equal(minutes(59), '59 m');
  assert.equal(minutes(125), '2 h 5 m');
});

import assert from 'node:assert/strict';
import {test} from 'node:test';
import {readAddress, writeAddress} from '../../main/resources/dashboard/address.js';

const read = hash => {
  const {bot, view, asked} = readAddress(hash);
  return bot === undefined ? {view, ...Object.fromEntries(asked)} : {bot};
};

test('every page has its address', () => {
  assert.deepEqual(read(''), {view: 'home'});
  assert.deepEqual(read('#/'), {view: 'home'});
  assert.deepEqual(read('#/map'), {view: 'map'});
  assert.deepEqual(read('#/bosses'), {view: 'bosses'});
  assert.deepEqual(read('#/table'), {view: 'home'});
  assert.deepEqual(read('#/bot/brad_nomad'), {bot: 'brad_nomad'});
  assert.deepEqual(read('#/bot/a%2Fb%3Fc%23d'), {bot: 'a/b?c#d'});
  assert.deepEqual(read('#/bot/%zz'), {view: 'home'});
});

test('an address that was written reads the same', () => {
  const state = {search: 'a&b=c #1?', activity: 'PKING', zone: '-', at: '3200.5,3400.0,1.250'};
  assert.deepEqual(read(writeAddress('map', state)), {view: 'map', ...state});
});

test('what is not set is left out', () => {
  assert.equal(writeAddress('home', {search: '', zone: undefined}), '#/');
  assert.equal(writeAddress('map', {zone: 'VARROCK', at: '1,2,3'}), '#/map?zone=VARROCK&at=1,2,3');
});

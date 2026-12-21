import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {test} from 'node:test';
import {ERRANDS, MARKS} from '../../main/resources/dashboard/marks.js';

const styles = readFileSync(new URL('../../main/resources/dashboard/style.css', import.meta.url), 'utf8');
const surface = /--surface: (#\w{6})/.exec(styles)[1];

function luminance(color) {
  const [red, green, blue] = [1, 3, 5].map(at => parseInt(color.slice(at, at + 2), 16) / 255)
      .map(part => part <= 0.04045 ? part / 12.92 : ((part + 0.055) / 1.055) ** 2.4);
  return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
}

test('every mark stands out from the panels', () => {
  for (const [name, {color}] of Object.entries({...MARKS, ...ERRANDS})) {
    assert.ok((luminance(color) + 0.05) / (luminance(surface) + 0.05) >= 3, `${name} ${color}`);
  }
});

test('no two activities have the same mark', () => {
  const marks = Object.values({...MARKS, ...ERRANDS}).map(({color, shape}) => `${color} ${shape}`);
  assert.equal(new Set(marks).size, marks.length);
});

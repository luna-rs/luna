import {create, setText} from './dom.js';
import {clock} from './format.js';

/**
 * The height of the drawing. Its width is one less than the number of places, and the styles stretch both.
 */
const HEIGHT = 100;

/**
 * Draws values as a line and as the area below it. The last value is at the right edge, so a list that does not fill all
 * places yet leaves the left side empty.
 *
 * @param values The values, from 0 on. There is a gap where one is null.
 * @param places How many values fit.
 * @param top The value at the upper edge.
 * @return The `line` and the `area` as SVG paths.
 */
export function outline(values, places, top) {
  const runs = [];
  values.forEach((value, index) => {
    if (value === null) {
      return;
    }
    if (index === 0 || values[index - 1] === null) {
      runs.push([]);
    }
    runs.at(-1).push([places - values.length + index, heightOf(value, top)]);
  });
  const path = run => run.map(point => point.join(' ')).join('L');
  return {
    line: runs.map(run => `M${path(run)}`).join(''),
    area: runs.map(run => `M${run[0][0]} ${HEIGHT}L${path(run)}L${run.at(-1)[0]} ${HEIGHT}Z`).join(''),
  };
}

/**
 * Finds the value at the upper edge of a drawing. That is the limit once a value has come half way to it. Values that
 * stay far below it would all lie flat at the bottom, so they get a round number a little above the largest of them.
 *
 * @param values The values, from 0 on, or null for none.
 * @param limit The most that a value should be.
 */
export function topOf(values, limit) {
  const most = Math.max(0, ...values);
  if (most === 0 || most >= limit / 2) {
    return Math.max(limit, most);
  }
  const room = most * 1.15;
  const unit = 10 ** Math.floor(Math.log10(room));
  const step = [1, 1.5, 2, 3, 4, 5, 6, 8, 10].find(step => step * unit >= room);
  return Math.min(limit, Number((step * unit).toPrecision(2)));
}

/**
 * How far below the upper edge a value is.
 */
function heightOf(value, top) {
  return Math.round(100 * HEIGHT * (1 - value / top)) / 100;
}

/**
 * How a value went over time, with the limit it has once it comes near. A second line can show its peaks. A dot marks the
 * last value, or the one under the pointer. The arrow keys move it as well.
 */
export class Trend {

  #drawing = svg('svg', {preserveAspectRatio: 'none', 'aria-hidden': 'true'});

  #area = svg('path', {class: 'area'});

  #line = svg('path', {class: 'line'});

  #peaks = svg('path', {class: 'peaks'});

  #limit = svg('path', {class: 'limit'});

  #edge = svg('path', {class: 'edge', d: 'M0 0L1 0'});

  #top = create('span', {className: 'top'});

  /**
   * What the two lines are, while there are two.
   */
  #key = create('span', {className: 'key', hidden: true}, create('span', {className: 'average'}, 'Average'),
      create('span', {className: 'slowest'}, 'Slowest'));

  #cursor = create('div', {className: 'cursor', hidden: true});

  #dot = create('div', {className: 'dot', hidden: true});

  #value = create('strong');

  #time = create('span', {className: 'soft'});

  /**
   * It is not a part of the plot, whose contents screen readers skip, so that they read it when it changes.
   */
  #tip = create('p', {className: 'trend-tip', role: 'status', hidden: true}, this.#value, ' ', this.#time);

  #plot = create('div', {className: 'plot', tabIndex: 0, role: 'img'}, this.#drawing, this.#cursor, this.#dot);

  element = create('div', {className: 'trend'}, create('p', {className: 'scale'}, this.#key, this.#top), this.#plot,
      this.#tip);

  /**
   * What is shown, as {@link show} got it.
   */
  #shown = {values: [], places: 1};

  /**
   * The place under the pointer and the one that the keyboard is at, while there are any.
   */
  #pointed;

  #focused;

  constructor() {
    this.#drawing.append(this.#edge, this.#area, this.#peaks, this.#limit, this.#line);
    this.#plot.addEventListener('pointermove', event => {
      const {left, width} = this.#plot.getBoundingClientRect();
      this.#pointed = Math.round((event.clientX - left) / width * (this.#shown.places - 1));
      this.#mark();
    });
    this.#plot.addEventListener('pointerleave', () => {
      this.#pointed = undefined;
      this.#mark();
    });
    this.#plot.addEventListener('focus', () => {
      this.#focused = this.#plot.matches(':focus-visible') ? this.#shown.places - 1 : undefined;
      this.#mark();
    });
    this.#plot.addEventListener('blur', () => {
      this.#focused = undefined;
      this.#mark();
    });
    this.#plot.addEventListener('keydown', event => {
      const step = {ArrowLeft: -1, ArrowRight: 1}[event.key];
      if (step) {
        event.preventDefault();
        const {values, places} = this.#shown;
        const place = (this.#focused ?? places - 1) + step;
        this.#focused = Math.min(places - 1, Math.max(places - values.length, place));
        this.#mark();
      }
    });
  }

  /**
   * @param name What the values are, for screen readers.
   * @param values The values as for {@link outline}, with the oldest first.
   * @param places How many values fit.
   * @param peaks The highest that the value was around each of the `values`, or undefined for no second line.
   * @param limit The most that a value should be. It is a line once a value has come half way to it.
   * @param whole Whether the drawing reaches up to the limit in any case.
   * @param text Writes the value with an index.
   * @param more Writes what else to say about it, or undefined for nothing.
   * @param scale Writes the value at the upper edge.
   * @param timeOf Reads the time of the value with an index, in epoch milliseconds.
   */
  show({name, values, peaks, places, limit, whole = false, text, more, scale, timeOf}) {
    const all = [...values, ...peaks ?? []];
    const top = whole ? Math.max(limit, ...all) : topOf(all, limit);
    this.#shown = {values, places, top, text, more, timeOf};
    const {line, area} = outline(values, places, top);
    const edge = heightOf(limit, top);
    setText(this.#top, scale(top));
    this.#key.hidden = peaks === undefined;
    this.#peaks.setAttribute('d', peaks === undefined ? '' : outline(peaks, places, top).line);
    this.#edge.setAttribute('d', `M0 0L${places - 1} 0`);
    this.#drawing.setAttribute('viewBox', `0 0 ${places - 1} ${HEIGHT}`);
    this.#line.setAttribute('d', line);
    this.#area.setAttribute('d', area);
    this.#limit.setAttribute('d', limit > top ? '' : `M0 ${edge}L${places - 1} ${edge}`);
    const known = values.filter(value => value !== null);
    const range = known.length === 0 ? 'nothing yet'
        : `from ${text(values.indexOf(Math.min(...known)))} to ${text(values.indexOf(Math.max(...known)))}`;
    this.#plot.ariaLabel = `${name} over the last hour: ${range}. The left and right arrow keys read single values.`;
    this.#mark();
  }

  /**
   * Puts the dot where the pointer or the keyboard is, with the value and its time, or else at the last value.
   */
  #mark() {
    const {values, places, top, text, more, timeOf} = this.#shown;
    const chosen = this.#pointed ?? this.#focused;
    const first = places - values.length;
    const index = chosen === undefined ? values.length - 1 : Math.min(places - 1, Math.max(first, chosen)) - first;
    const known = values.length > 0 && values[index] !== null;
    this.#dot.hidden = !known;
    this.#cursor.hidden = this.#tip.hidden = chosen === undefined || !known;
    if (!known) {
      return;
    }
    const left = `${100 * (first + index) / (places - 1)}%`;
    this.#dot.style.left = this.#cursor.style.left = this.#tip.style.left = left;
    this.#dot.style.top = `${heightOf(values[index], top) / HEIGHT * 100}%`;
    this.#tip.classList.toggle('before', first + index > places / 2);
    setText(this.#value, text(index));
    setText(this.#time, [more?.(index), clock(timeOf(index))].filter(Boolean).join(', '));
  }
}

function svg(tag, attributes) {
  const element = document.createElementNS('http://www.w3.org/2000/svg', tag);
  Object.entries(attributes).forEach(([name, value]) => element.setAttribute(name, value));
  return element;
}

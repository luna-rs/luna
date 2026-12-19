import {arrange, compareText, create, label, setText} from './dom.js';
import {NONE} from './facet.js';
import {MARKS, colorsOf, swatch} from './marks.js';

/**
 * These activities are always listed, so that one no bot is doing shows up with a 0. Bots also have others, such as
 * FOOD_MARKET, which are listed while a bot is doing them.
 */
const ACTIVITIES = Object.keys(MARKS);

/**
 * What everybody is doing, as a bar that is split by share and a legend below it. Both set the same filter, and keep
 * their order whatever the numbers do, so that somebody clicks the activity they meant.
 */
export class ActivityBar {

  #facet;

  #bar;

  #legend;

  #entries = new Map();

  /**
   * @param facet The facet of the activities.
   * @param bar The element for the bar. The legend says the same, so only the mouse can use the bar.
   * @param legend The list element for the legend.
   */
  constructor(facet, bar, legend) {
    this.#facet = facet;
    this.#bar = bar;
    this.#legend = legend;
    bar.ariaHidden = 'true';
  }

  /**
   * @param counts How many bots are in each activity, among those that the other filters let through.
   */
  show(counts) {
    const listed = new Set([...ACTIVITIES, ...counts.keys()]);
    if (this.#facet.active) {
      listed.add(this.#facet.chosen);
    }
    const others = [...listed].filter(name => !ACTIVITIES.includes(name));
    others.sort((a, b) => (a === NONE) - (b === NONE) || compareText(a, b));
    const entries = [...ACTIVITIES, ...others].map(name => this.#entry(name));
    entries.forEach(entry => entry.show(counts.get(entry.name) ?? 0, this.#facet.chosen));
    arrange(this.#bar, entries.filter(entry => entry.count > 0).map(entry => entry.part));
    arrange(this.#legend, entries.map(entry => entry.line));
  }

  #entry(name) {
    let entry = this.#entries.get(name);
    if (!entry) {
      entry = new Entry(name, () => this.#facet.toggle(name));
      this.#entries.set(name, entry);
    }
    return entry;
  }
}

/**
 * An activity's part of the bar and its line in the legend.
 */
class Entry {

  name;

  count = 0;

  part;

  line;

  #text;

  #button;

  #numbers = [create('span', {className: 'number'}), create('span', {className: 'number'})];

  constructor(name, clicked) {
    this.name = name;
    this.#text = activityText(name);
    const activity = name === NONE ? undefined : name;
    const {color, ink} = colorsOf(activity);
    [this.part, this.#button] = [create('div'), create('button', {type: 'button'})];
    [this.part, this.#button].forEach((element, index) => {
      element.append(swatch(activity), create('span', {className: 'name'}, this.#text), this.#numbers[index]);
      element.addEventListener('click', clicked);
    });
    this.part.style.backgroundColor = color;
    this.part.style.color = ink;
    this.line = create('li', {}, this.#button);
  }

  /**
   * @param count How many bots are in the activity.
   * @param chosen The only activity that is shown, or an empty string for all.
   */
  show(count, chosen) {
    if (count !== this.count) {
      this.count = count;
      this.part.style.flexGrow = count;
      this.part.title = `${this.#text}: ${count}`;
    }
    this.#numbers.forEach(number => setText(number, String(count)));
    this.part.classList.toggle('faded', chosen !== '' && this.name !== chosen);
    this.#button.ariaPressed = this.name === chosen;
    this.#button.classList.toggle('zero', count === 0);
  }
}

/**
 * Writes the name of an activity, also for the bots that have none.
 */
export function activityText(name) {
  return name === NONE ? 'No activity' : label(name);
}

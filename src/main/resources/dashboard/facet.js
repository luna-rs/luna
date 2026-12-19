import {arrange, compareText, create, setText} from './dom.js';

/**
 * Stands for the value of a bot that has none. No activity, zone or script has this name.
 */
const NONE = '-';

/**
 * A property that bots are counted and filtered by, with its dropdown and its list of counts. Both set the same filter.
 */
export class Facet {

  #property;

  #texts;

  #always;

  #changed;

  #select;

  #list;

  /**
   * The value a bot must have, or an empty string for any.
   */
  #chosen = '';

  /**
   * The values that bots had in the last update.
   */
  #names = [];

  #options = new Map();

  #counts = new Map();

  /**
   * The names in the list of counts, from top to bottom.
   */
  #listed = [];

  /**
   * @param property The property of a bot. It is also the id of the dropdown, and with `-counts` that of the list.
   * @param texts The text for `all` values, the text for `none`, and `name`, which turns a name into its text. With
   *     `mark`, which makes an element for a name, that stands before the name in the list of counts.
   * @param always The names to list even when no bot has them.
   * @param changed Called after somebody changes the filter.
   */
  constructor(property, {texts, always = [], changed}) {
    this.#property = property;
    this.#texts = texts;
    this.#always = always;
    this.#changed = changed;
    this.#select = document.getElementById(property);
    this.#list = document.getElementById(`${property}-counts`);
    this.#select.append(create('option', {value: ''}, texts.all));
    this.#select.addEventListener('change', () => this.#choose(this.#select.value));
    // Either may open the dropdown.
    this.#select.addEventListener('pointerdown', () => this.#showOptions());
    this.#select.addEventListener('keydown', () => this.#showOptions());
  }

  get active() {
    return this.#chosen !== '';
  }

  /**
   * Drops the filter, without reporting a change.
   */
  clear() {
    this.#chosen = '';
  }

  valueOf(bot) {
    return bot[this.#property] ?? NONE;
  }

  accepts(bot) {
    return !this.active || this.valueOf(bot) === this.#chosen;
  }

  /**
   * Shows the values that bots have now.
   *
   * @param names The values of every online bot.
   * @param counts How many bots have each value, among those that the other filters let through.
   * @param live Whether this is an update from the stream, which must not disturb what somebody is about to click.
   */
  show(names, counts, live) {
    this.#names = names;
    // A dropdown that has the focus may be open.
    if (!live || document.activeElement !== this.#select) {
      this.#showOptions();
      this.#select.value = this.#chosen;
    }
    this.#showCounts(counts, live);
  }

  #choose(name) {
    this.#chosen = name;
    this.#changed();
  }

  #showOptions() {
    const offered = new Set(this.#names);
    if (this.active) {
      offered.add(this.#chosen);
    }
    const options = [...offered].sort((a, b) => this.#compare(a, b)).map(name => this.#option(name));
    arrange(this.#select, [this.#select.options[0], ...options]);
  }

  #showCounts(counts, live) {
    // Updates move nothing while the pointer or the keyboard is in the list, so that somebody picks the name they meant.
    const held = live && this.#list.matches(':hover, :has(:focus-visible)');
    const listed = new Set([...held ? this.#listed : [], ...this.#always, ...counts.keys()]);
    if (this.active) {
      listed.add(this.#chosen);
    }
    this.#listed = [...listed];
    if (!held) {
      this.#listed.sort((a, b) => (counts.get(b) ?? 0) - (counts.get(a) ?? 0) || this.#compare(a, b));
    }
    const most = Math.max(1, ...counts.values());
    arrange(this.#list, this.#listed.map(name => {
      const count = this.#count(name);
      count.show(counts.get(name) ?? 0, most, name === this.#chosen);
      return count.element;
    }));
  }

  /**
   * Compares by text, with the bots that have no value last.
   */
  #compare(a, b) {
    return (a === NONE) - (b === NONE) || compareText(this.#text(a), this.#text(b));
  }

  #text(name) {
    return name === NONE ? this.#texts.none : this.#texts.name(name);
  }

  #option(name) {
    let option = this.#options.get(name);
    if (!option) {
      option = create('option', {value: name}, this.#text(name));
      this.#options.set(name, option);
    }
    return option;
  }

  #count(name) {
    let count = this.#counts.get(name);
    if (!count) {
      const mark = this.#texts.mark?.(name === NONE ? undefined : name);
      count = new Count(this.#text(name), mark, () => this.#choose(name === this.#chosen ? '' : name));
      this.#counts.set(name, count);
    }
    return count;
  }
}

/**
 * A name in a list of counts, with how many bots have it.
 */
class Count {

  #number = create('span', {className: 'number'});

  #bar = create('span', {className: 'bar'});

  #button;

  /**
   * @param text The name's text.
   * @param mark What stands before it, or undefined for nothing.
   * @param clicked Called when somebody clicks it.
   */
  constructor(text, mark, clicked) {
    this.#button = create('button', {type: 'button', title: text}, ...mark ? [mark] : [],
        create('span', {className: 'name'}, text), this.#number, this.#bar);
    this.#button.addEventListener('click', clicked);
    this.element = create('li', {}, this.#button);
  }

  /**
   * @param count How many bots have the name.
   * @param most The highest count in the list, which gets the full width.
   * @param chosen Whether the filter is set to the name.
   */
  show(count, most, chosen) {
    setText(this.#number, String(count));
    this.#bar.style.width = `${100 * count / most}%`;
    this.#button.classList.toggle('zero', count === 0);
    this.#button.ariaPressed = chosen;
  }
}

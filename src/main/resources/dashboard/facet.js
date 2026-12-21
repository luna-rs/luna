import {arrange, compareText, create, setText} from './dom.js';

/**
 * Stands for the value of a bot that has none. No activity, zone or script has this name.
 */
export const NONE = '-';

/**
 * A property that bots are counted, grouped and filtered by.
 */
export class Facet {

  #property;

  #changed;

  /**
   * The value a bot must have, or an empty string for any.
   */
  #chosen = '';

  /**
   * @param property The property of a bot.
   * @param changed Called after somebody changes the filter.
   */
  constructor(property, changed) {
    this.#property = property;
    this.#changed = changed;
  }

  get property() {
    return this.#property;
  }

  get chosen() {
    return this.#chosen;
  }

  get active() {
    return this.#chosen !== '';
  }

  /**
   * Sets the filter as {@link choose} does, without reporting a change.
   */
  set(name) {
    this.#chosen = name;
  }

  /**
   * Sets the filter to a value, or to an empty string for any.
   */
  choose(name) {
    this.set(name);
    this.#changed();
  }

  /**
   * Sets the filter to a value, or drops it if it is set to that already.
   */
  toggle(name) {
    this.choose(name === this.#chosen ? '' : name);
  }

  valueOf(bot) {
    return bot[this.#property] ?? NONE;
  }

  accepts(bot) {
    return !this.active || this.valueOf(bot) === this.#chosen;
  }
}

/**
 * The dropdown of a facet, with how many bots have each value.
 */
export class FacetSelect {

  #facet;

  #select;

  #texts;

  /**
   * The values that bots have.
   */
  #names = [];

  #counts = new Map();

  #options = new Map();

  /**
   * @param facet The facet that it filters by.
   * @param select The empty dropdown.
   * @param texts The text for `all` values, the text for `none`, and `name`, which turns a value into its text.
   */
  constructor(facet, select, texts) {
    this.#facet = facet;
    this.#select = select;
    this.#texts = texts;
    select.append(create('option', {value: ''}, texts.all));
    select.addEventListener('change', () => facet.choose(select.value));
    // Either may open the dropdown.
    select.addEventListener('pointerdown', () => this.#showOptions());
    select.addEventListener('keydown', () => this.#showOptions());
  }

  /**
   * Shows the values that bots have now.
   *
   * @param names The values of every online bot.
   * @param counts How many bots have each value, among those that the other filters let through.
   * @param live Whether this is an update from the stream, which must not disturb what somebody is about to choose.
   */
  show(names, counts, live) {
    this.#names = names;
    this.#counts = counts;
    // A dropdown that has the focus may be open.
    if (!live || document.activeElement !== this.#select) {
      this.#showOptions();
      this.#select.value = this.#facet.chosen;
    }
  }

  #showOptions() {
    const offered = new Set(this.#names);
    if (this.#facet.active) {
      offered.add(this.#facet.chosen);
    }
    const options = [...offered].sort((a, b) => this.#compare(a, b)).map(name => this.#option(name));
    arrange(this.#select, [this.#select.options[0], ...options]);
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
      option = create('option', {value: name});
      this.#options.set(name, option);
    }
    setText(option, `${this.#text(name)} (${this.#counts.get(name) ?? 0})`);
    return option;
  }
}

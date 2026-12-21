import {Choices} from './choices.js';

/**
 * How far back a page can look, by the hours that the server takes for it.
 */
const SPANS = [{name: '24', title: '24 hours'}, {name: '168', title: '7 days'}];

/**
 * Chooses between the last day and the last week.
 */
export class SpanChoice {

  #choices;

  #chosen = SPANS[0].name;

  /**
   * @param parent The element for the buttons.
   * @param chosen Called after somebody chose another one.
   */
  constructor(parent, chosen) {
    this.#choices = new Choices(parent, SPANS, name => {
      this.hours = name;
      chosen();
    });
    this.hours = this.#chosen;
  }

  /**
   * The hours as a text, or the first choice if there is no such span.
   */
  get hours() {
    return this.#chosen;
  }

  set hours(hours) {
    this.#chosen = SPANS.find(({name}) => name === hours)?.name ?? SPANS[0].name;
    this.#choices.show(this.#chosen);
  }

  /**
   * What belongs in the address, which is undefined for the first choice.
   */
  get asked() {
    return this.#chosen === SPANS[0].name ? undefined : this.#chosen;
  }
}

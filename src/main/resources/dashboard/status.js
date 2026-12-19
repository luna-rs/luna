import {setText} from './dom.js';
import {clock} from './format.js';

/**
 * How old the last update may be before the page warns about it.
 */
const LATE_MILLIS = 5000;

/**
 * Shows when a page was last updated, and what is wrong with its stream.
 */
export class UpdateStatus {

  #warning;

  #lastUpdate;

  /**
   * When the page was shown, in epoch milliseconds.
   */
  #shown;

  /**
   * When the last update arrived, in epoch milliseconds.
   */
  #updated;

  /**
   * What is wrong with the stream, or an empty string.
   */
  #problem = '';

  #timer;

  /**
   * Tells what happens to a page's stream, for {@link LiveStream}.
   */
  listener = {
    opened: () => this.#report(''),
    lost: () => this.#report('Connection lost. Reconnecting.'),
    refused: () => this.#report('The server refused the live stream. Too many dashboards may be open.'),
  };

  /**
   * @param warning The element for what is wrong.
   * @param lastUpdate The element for the time of the last update.
   */
  constructor(warning, lastUpdate) {
    this.#warning = warning;
    this.#lastUpdate = lastUpdate;
  }

  /**
   * Starts following the time, when the page is shown.
   */
  start() {
    this.#shown = Date.now();
    this.#report('');
    this.#timer = setInterval(() => this.#show(), 500);
  }

  stop() {
    clearInterval(this.#timer);
  }

  /**
   * Notes that an update arrived.
   */
  updated() {
    this.#updated = Date.now();
    this.#report('');
  }

  #report(problem) {
    this.#problem = problem;
    this.#show();
  }

  #show() {
    const now = Date.now();
    const late = now - Math.max(this.#updated ?? 0, this.#shown) > LATE_MILLIS;
    if (this.#updated === undefined) {
      setText(this.#lastUpdate, 'Waiting for the first update');
    } else {
      const age = late ? ` (${Math.floor((now - this.#updated) / 1000)} s ago)` : '';
      setText(this.#lastUpdate, `Last update ${clock(this.#updated)}${age}`);
    }
    setText(this.#warning, `${this.#problem} ${late ? 'No update for more than 5 seconds.' : ''}`.trim());
  }
}

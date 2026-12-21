import {readAddress, writeAddress} from './address.js';
import {create, keepPlace, setText} from './dom.js';
import {clock} from './format.js';
import {loadIcons} from './icons.js';
import {whoIsSignedIn} from './session.js';
import {HintTip} from './tip.js';

/**
 * How long to wait for an answer.
 */
const ANSWER_MILLIS = 15000;

/**
 * Asks a route for its JSON.
 *
 * @returns {Promise<{answer?: object, problem?: string, status?: number, signedOut?: boolean}>} The answer, or what went
 *     wrong.
 */
export async function ask(address) {
  try {
    const response = await fetch(address, {signal: AbortSignal.timeout(ANSWER_MILLIS)});
    if (response.ok) {
      return {answer: await response.json()};
    }
    if (response.status === 401) {
      return {signedOut: await whoIsSignedIn() === null, problem: 'The session has ended.'};
    }
    const {status} = response;
    return {status, problem: status === 404 ? 'The server knows nothing about that.' : status === 503 ? 'The game is not answering.' : `The server answered ${status}.`};
  } catch {
    return {problem: 'The server did not answer.'};
  }
}

/**
 * A page that asks a route when it is opened, and again and again while it is shown. The address holds what somebody
 * chose on it.
 */
export class InsightPage {

  #page;

  #name;

  #seconds;

  #signedOut;

  #updated;

  #warning;

  #timer;

  /**
   * Counts what was asked, so that an answer to an older question is dropped.
   */
  #asked = 0;

  #tip;

  /**
   * The last answer, or undefined before the first.
   */
  answer;

  /**
   * @param name The name of the view, which is also the id of its element.
   * @param seconds How long to wait before asking again.
   * @param signedOut Called when the session has ended.
   */
  constructor(name, seconds, signedOut) {
    this.#name = name;
    this.#seconds = seconds;
    this.#signedOut = signedOut;
    this.#page = document.getElementById(name);
    this.#warning = create('p', {className: 'warning', role: 'status'});
    this.#updated = create('p', {className: 'last-update'});
    this.#page.querySelector('.toolbar').append(create('div', {className: 'status'}, this.#warning, this.#updated));
    const tip = create('p', {id: `${name}-tip`, className: 'hint-tip', role: 'tooltip', hidden: true});
    this.#page.append(tip);
    this.#tip = new HintTip(this.#page, tip);
  }

  /**
   * Finds an element of the page.
   */
  find(selector) {
    return this.#page.querySelector(selector);
  }

  /**
   * The address to ask.
   */
  get route() {
    throw new Error('A page needs a route.');
  }

  /**
   * What somebody chose, as texts by name. What is undefined is what the page starts with.
   */
  get state() {
    return {};
  }

  set state(state) {
  }

  /**
   * Shows the {@link answer}.
   */
  render() {
  }

  /**
   * @param asked What the address asks for. If that is nothing, all stays as it was.
   */
  show(asked) {
    if (asked.size > 0) {
      this.state = Object.fromEntries(asked);
    }
    const opening = this.#page.hidden;
    this.#page.hidden = false;
    this.refresh();
    if (opening) {
      this.load();
      loadIcons(true).then(again => again && this.refresh());
    }
  }

  hide() {
    this.#asked++;
    clearTimeout(this.#timer);
    this.#page.hidden = true;
  }

  /**
   * Shows the page again after somebody chose something, and puts that into the address.
   */
  refresh() {
    if (this.#page.hidden) {
      return;
    }
    if (this.answer !== undefined) {
      keepPlace(() => this.render());
      this.#tip.refresh();
    }
    const address = writeAddress(this.#name, this.state);
    if (address !== location.hash && readAddress(location.hash).view === this.#name) {
      history.replaceState(history.state, '', address);
    }
  }

  /**
   * Asks the server now, and again later.
   */
  async load() {
    clearTimeout(this.#timer);
    const asked = ++this.#asked;
    if (this.answer === undefined) {
      setText(this.#updated, 'Waiting for the first answer');
    }
    const {answer, problem, signedOut} = await ask(this.route);
    if (asked !== this.#asked) {
      return;
    }
    if (signedOut) {
      this.#signedOut();
      return;
    }
    setText(this.#warning, problem ?? '');
    if (answer !== undefined) {
      this.answer = answer;
      setText(this.#updated, `Last update ${clock(answer.time)}`);
      this.refresh();
    }
    this.#timer = setTimeout(() => this.load(), this.#seconds * 1000);
  }
}

import {isSignedIn} from './session.js';

/**
 * How long to wait before opening a stream that the browser gave up on.
 */
const RETRY_MILLIS = 5000;

/**
 * How long a stream may be silent before it is opened again. A connection can die without the browser noticing, for
 * example while a laptop sleeps.
 */
const SILENT_MILLIS = 15000;

/**
 * Follows the live fleet. The browser opens a lost stream again by itself, and this opens the ones that it gives up on
 * and the ones that went silent.
 */
export class FleetStream {

  #listener;

  #source = null;

  #reopening;

  /**
   * @param listener Has these methods: `opened()`, `fleet(fleet)` for each event, `lost()` when the connection breaks,
   *     `refused()` when the server turns the stream down although somebody is signed in, and `signedOut()` when the
   *     session has ended, after which the stream is closed.
   */
  constructor(listener) {
    this.#listener = listener;
  }

  open() {
    this.close();
    const source = new EventSource('/api/stream');
    source.addEventListener('open', () => this.#listener.opened());
    source.addEventListener('fleet', event => {
      this.#reopenIn(SILENT_MILLIS);
      this.#listener.fleet(JSON.parse(event.data));
    });
    source.addEventListener('error', () => this.#failed(source));
    this.#source = source;
    this.#reopenIn(SILENT_MILLIS);
  }

  close() {
    clearTimeout(this.#reopening);
    this.#source?.close();
    this.#source = null;
  }

  #reopenIn(millis) {
    clearTimeout(this.#reopening);
    this.#reopening = setTimeout(() => this.open(), millis);
  }

  /**
   * An error event does not say what happened, so this asks the server whether the session is still there.
   */
  async #failed(source) {
    this.#listener.lost();
    const signedIn = await isSignedIn();
    if (source !== this.#source || source.readyState === EventSource.OPEN) {
      return;
    }
    if (signedIn === false) {
      this.close();
      this.#listener.signedOut();
    } else if (source.readyState === EventSource.CLOSED) {
      if (signedIn) {
        this.#listener.refused();
      }
      this.#reopenIn(RETRY_MILLIS);
    }
  }
}

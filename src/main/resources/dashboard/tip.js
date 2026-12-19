import {addressOf, create, label, setText} from './dom.js';
import {swatch} from './marks.js';

/**
 * Names the bots under the pointer on a map. A click opens the bot, or keeps the names there to choose from if several
 * bots stand on the tile.
 */
export class BotTip {

  #element;

  #canvas;

  #list = create('ul');

  #pinned = false;

  /**
   * What is shown, to leave it alone while nothing changes.
   */
  #shown = '';

  /**
   * @param element The element to name them with, which stands in the same frame as the map.
   * @param canvas The map, which gets the keyboard focus back.
   */
  constructor(element, canvas) {
    this.#element = element;
    this.#canvas = canvas;
    element.append(this.#list);
    element.addEventListener('keydown', event => {
      if (event.key === 'Escape') {
        this.close();
        this.#canvas.focus();
      }
    });
  }

  hover(bots, point) {
    if (this.#pinned) {
      return;
    }
    this.#element.hidden = bots.length === 0;
    if (bots.length > 0) {
      this.#show(bots, point);
    }
  }

  click(bots, point) {
    this.close();
    if (bots.length === 1) {
      location.hash = addressOf(bots[0].username);
    } else if (bots.length > 1) {
      this.#pinned = true;
      this.#element.hidden = false;
      this.#element.classList.add('pinned');
      this.#show(bots, point);
      this.#list.querySelector('a').focus({preventScroll: true});
    }
  }

  close() {
    this.#pinned = false;
    this.#element.hidden = true;
    this.#element.classList.remove('pinned');
  }

  #show(bots, {x, y}) {
    const shown = JSON.stringify(bots.map(bot => [bot.username, bot.activity]));
    if (shown !== this.#shown) {
      this.#shown = shown;
      this.#list.replaceChildren(...bots.map(bot => create('li', {},
          swatch(bot.activity),
          create('a', {href: addressOf(bot.username)}, bot.username),
          create('span', {className: 'soft'}, bot.activity ? label(bot.activity) : 'No activity'))));
    }
    // It goes to the other side of the pointer where it would leave the map.
    const {offsetWidth: width, offsetHeight: height, offsetParent: frame} = this.#element;
    const left = x + 14 + width > frame.clientWidth ? x - 14 - width : x + 14;
    const top = y + 14 + height > frame.clientHeight ? y - 14 - height : y + 14;
    this.#element.style.left = `${Math.max(0, left)}px`;
    this.#element.style.top = `${Math.max(0, top)}px`;
  }
}

/**
 * Says more about the element under the pointer or with the keyboard focus, for every element with a `data-hint`.
 */
export class HintTip {

  #element;

  #pointed = null;

  #focused = null;

  /**
   * @param parent The element with every hint in it.
   * @param element The element to say it with.
   */
  constructor(parent, element) {
    this.#element = element;
    parent.addEventListener('pointerover', event => this.#point(event.target.closest('[data-hint]')));
    parent.addEventListener('pointerleave', () => this.#point(null));
    parent.addEventListener('focusin', ({target}) =>
        this.#focus(target.matches('[data-hint]:focus-visible') ? target : null));
    parent.addEventListener('focusout', () => this.#focus(null));
    parent.addEventListener('keydown', event => {
      if (event.key === 'Escape') {
        this.#focus(null);
      }
    });
    // Scrolling moves things away from under the pointer, and moves what has the focus.
    parent.addEventListener('scroll', () => {
      this.#pointed = null;
      this.refresh();
    }, {capture: true, passive: true});
  }

  /**
   * Follows a change of the hint, or of where its element is.
   */
  refresh() {
    const target = this.#pointed ?? this.#focused;
    const hint = target?.isConnected ? target.dataset.hint : '';
    this.#element.hidden = hint === '';
    if (hint !== '') {
      setText(this.#element, hint);
      this.#place(target);
    }
  }

  #point(target) {
    if (target !== this.#pointed) {
      this.#pointed = target;
      this.refresh();
    }
  }

  #focus(target) {
    if (target !== this.#focused) {
      this.#focused?.removeAttribute('aria-describedby');
      target?.setAttribute('aria-describedby', this.#element.id);
      this.#focused = target;
      this.refresh();
    }
  }

  /**
   * Puts the tip above the middle of an element, or below it where the window has no room above.
   */
  #place(target) {
    const {left, top, bottom, width} = target.getBoundingClientRect();
    const {offsetWidth, offsetHeight, style} = this.#element;
    const widest = document.documentElement.clientWidth - offsetWidth - 8;
    style.left = `${Math.max(8, Math.min(widest, left + (width - offsetWidth) / 2))}px`;
    style.top = `${top - offsetHeight - 6 < 0 ? bottom + 6 : top - offsetHeight - 6}px`;
  }
}

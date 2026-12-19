import {create} from './dom.js';

/**
 * The server's list of what it takes to ask for icons. It is undefined until the server has answered, and null if it
 * refused.
 */
let listing;

/**
 * The answer that is on its way, if any.
 */
let asking;

/**
 * Asks the server for its list, if it is still missing.
 *
 * @param again Whether to ask again after the server refused, which it does once the session has ended.
 * @returns {Promise<boolean>} Whether icons that were shown before have to be shown again.
 */
export async function loadIcons(again) {
  if (listing || listing === null && !again) {
    return false;
  }
  asking ??= askForList().finally(() => asking = undefined);
  return asking;
}

/**
 * @returns {Promise<boolean>} Whether the server answered.
 */
async function askForList() {
  try {
    const response = await fetch('/api/icons');
    listing = response.ok ? await response.json() : null;
    return true;
  } catch {
    return false;
  }
}

/**
 * The picture of an item, drawn by the server from the game cache.
 */
export class ItemIcon {

  element = create('img', {className: 'icon', width: 32, height: 32, alt: ''});

  #address;

  constructor() {
    this.element.addEventListener('error', () => this.#showMissing(true));
  }

  /**
   * Shows an item. Without a picture of it, the element gets the class `missing` and something else should name it.
   *
   * @param item Its `id` and `amount`, since some items look different in larger stacks, or undefined for nothing.
   * @param name What the picture stands for, if nothing beside it says so.
   */
  show(item, name = '') {
    const address = item && listing ? addressOf(item) : undefined;
    this.element.hidden = address === undefined;
    this.element.alt = name;
    if (address === this.#address && address !== undefined) {
      return;
    }
    this.#address = address;
    this.#showMissing(item !== undefined && listing === null);
    if (address === undefined) {
      this.element.removeAttribute('src');
    } else {
      this.element.src = address;
    }
  }

  #showMissing(missing) {
    this.element.classList.toggle('missing', missing);
  }
}

function addressOf({id, amount}) {
  const stack = listing.stacks[id]?.findLast(stack => stack.amount <= amount);
  return `/api/icons/${stack?.item ?? id}-${listing.version}.png`;
}

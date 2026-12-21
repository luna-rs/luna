import {create} from './dom.js';

/**
 * The names of the skills by their id, which is also their order on the sheet of icons.
 */
export const SKILLS = [
  'Attack', 'Defence', 'Strength', 'Hitpoints', 'Ranged', 'Prayer', 'Magic',
  'Cooking', 'Woodcutting', 'Fletching', 'Fishing', 'Firemaking', 'Crafting', 'Smithing',
  'Mining', 'Herblore', 'Agility', 'Thieving', 'Slayer', 'Farming', 'Runecrafting',
];

/**
 * The skills whose icons are nearly black, so that they need a light outline on the dark pages.
 */
const DARK = ['Agility', 'Thieving'];

/**
 * The server's list of what it takes to ask for icons. It is undefined until the server has answered, and null if it
 * refused.
 */
let listing;

/**
 * The address of the sheet with the icons of the skills, or undefined while it is not there.
 */
let sheet;

/**
 * The answer that is on its way, if any.
 */
let asking;

/**
 * Asks the server for its list and the sheet with the skills, if they are still missing.
 *
 * @param again Whether to ask again after the server refused, which it does once the session has ended.
 * @returns {Promise<boolean>} Whether icons that were shown before have to be shown again.
 */
export async function loadIcons(again) {
  if (listing && sheet || listing !== undefined && !again) {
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
  } catch {
    return false;
  }
  if (listing?.skills) {
    const address = `/api/icons/${listing.skills.file}`;
    sheet = await loads(address) ? address : undefined;
  }
  return true;
}

/**
 * Finds out whether there is an image at an address.
 */
function loads(address) {
  return new Promise(done => {
    const image = create('img');
    image.addEventListener('load', () => done(true));
    image.addEventListener('error', () => done(false));
    image.src = address;
  });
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
    const address = item && listing ? addressOfItem(item) : undefined;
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

function addressOfItem({id, amount}) {
  const stack = listing.stacks[id]?.findLast(stack => stack.amount <= amount);
  return `/api/icons/${stack?.item ?? id}-${listing.version}.png`;
}

/**
 * The picture of a boss, drawn by the server from the game cache.
 */
export class BossIcon {

  /**
   * Whether the picture that was asked for last is not there.
   */
  #failed = false;

  element = create('img', {className: 'boss-icon', width: 128, height: 128, alt: '', hidden: true});

  constructor() {
    this.element.addEventListener('error', () => {
      this.#failed = true;
      this.element.hidden = true;
    });
  }

  /**
   * Shows a boss. Without a picture of it there is nothing, so something else should name it.
   *
   * @param name The name of the boss in the game.
   */
  show(name) {
    const npcs = listing?.npcs;
    // The game is not consistent about capital letters.
    const id = Object.entries(npcs?.bosses ?? {}).find(([boss]) => boss.toLowerCase() === name.toLowerCase())?.[1];
    if (id === undefined) {
      this.element.hidden = true;
      return;
    }
    const address = `/api/icons/npc-${id}-${npcs.version}.png`;
    if (this.element.getAttribute('src') !== address) {
      this.#failed = false;
      this.element.src = address;
    }
    this.element.hidden = this.#failed;
  }
}

/**
 * The icon of a skill from the game's skills tab.
 */
export class SkillIcon {

  element = create('span', {className: 'skill-icon', hidden: true});

  /**
   * Shows a skill. Without a picture of it, the element gets the class `missing` and something else should name it.
   *
   * @param skill The skill's name, or undefined for nothing.
   * @param text What the picture stands for, if nothing beside it says so.
   */
  show(skill, text = '') {
    const place = SKILLS.indexOf(skill);
    const drawn = sheet !== undefined && place >= 0;
    const {element} = this;
    element.hidden = skill === undefined;
    element.classList.toggle('missing', !drawn);
    element.classList.toggle('dark', DARK.includes(skill));
    element.role = text === '' ? 'presentation' : 'img';
    element.ariaLabel = text === '' ? null : text;
    element.style.backgroundImage = drawn ? `url("${sheet}")` : '';
    element.style.backgroundPositionX = drawn ? `${-place * listing.skills.size}px` : '';
  }
}

import {LiveList, create, label, setText} from './dom.js';
import {compact, number, stackAmount} from './format.js';
import {ItemIcon} from './icons.js';

const INVENTORY_SLOTS = 28;

/**
 * The equipment slots as the game's equipment tab lays them out, in rows of three. An undefined one is a gap.
 */
const EQUIPMENT_SLOTS = [
  undefined, 'HEAD', undefined,
  'CAPE', 'AMULET', 'AMMUNITION',
  'WEAPON', 'CHEST', 'SHIELD',
  undefined, 'LEGS', undefined,
  'HANDS', 'BOOTS', 'RING',
];

/**
 * What to call an equipment slot whose name is too long for it.
 */
const PLACES = {AMMUNITION: 'Ammo'};

/**
 * Everything the bot owns: its inventory, its equipment and its bank.
 */
export class ItemsPanel {

  #wealth;

  #inventory;

  #equipment;

  #bank;

  #bankSize;

  #tabs;

  #tip;

  constructor(elements) {
    this.#wealth = new Value(elements.getElementById('wealth'));
    this.#inventory = new Container(elements, 'inventory');
    this.#equipment = new Container(elements, 'equipment');
    this.#bank = new Value(elements.getElementById('bank-value'));
    this.#bankSize = elements.getElementById('bank-size');
    this.#tabs = new LiveList(elements.getElementById('bank'), tab => tab.number, () => new BankTab());
    this.#tip = new SlotTip(elements.getElementById('bot-panels'), elements.getElementById('slot-tip'));
  }

  show({items: {wealth, inventory, equipment, bank}}) {
    this.#wealth.show(wealth);
    const carried = new Map(inventory.items.map(item => [item.slot, item]));
    this.#inventory.show(Array.from({length: INVENTORY_SLOTS}, (_, slot) => carried.get(slot) ?? {}), inventory.value);
    this.#equipment.show(
        EQUIPMENT_SLOTS.map(place => ({place, hidden: place === undefined, ...equipment.items[place]})),
        equipment.value);
    this.#showBank(bank);
    this.#tip.refresh();
  }

  /**
   * Shows the tabs below each other, after what is in none of them, as the bank's first tab does in the game.
   */
  #showBank({tabs, entries, value}) {
    this.#bank.show(value);
    setText(this.#bankSize, `${number(entries.length)} ${entries.length === 1 ? 'slot' : 'slots'}`);
    const groups = [0, ...tabs.map((_, index) => index + 1)].map(tab => ({
      number: tab,
      title: tabs.length === 0 ? '' : tab === 0 ? 'In no tab' : `Tab ${tab}`,
      entries: entries.filter(entry => entry.tab === tab),
    }));
    this.#tabs.show(groups.filter(group => group.entries.length > 0));
  }
}

/**
 * Coins, with the exact number on hover.
 */
class Value {

  #element;

  constructor(element) {
    this.#element = element;
  }

  show(value) {
    setText(this.#element, compact(value));
    this.#element.title = `${number(value)} coins`;
  }
}

/**
 * A grid of slots with the value of everything in them.
 */
class Container {

  #value;

  #slots;

  /**
   * @param name The id of the grid, and with `-value` that of its value.
   */
  constructor(elements, name) {
    this.#value = new Value(elements.getElementById(`${name}-value`));
    this.#slots = slotList(elements.getElementById(name));
  }

  show(items, value) {
    this.#value.show(value);
    this.#slots.show(items);
  }
}

class BankTab {

  #title = create('h4');

  #grid = create('ul', {className: 'slots'});

  #slots = slotList(this.#grid);

  element = create('section', {}, this.#title, this.#grid);

  update({title, entries}) {
    this.#title.hidden = title === '';
    setText(this.#title, title);
    this.#slots.show(entries);
  }
}

function slotList(grid) {
  return new LiveList(grid, (item, index) => item.slot ?? `empty ${index}`, () => new Slot());
}

/**
 * One slot and what is in it. An item shows as its icon and is named when the pointer is on it, or by its text if there
 * is no icon.
 */
class Slot {

  #icon = new ItemIcon();

  #name = create('span', {className: 'name'});

  #amount = create('span');

  element = create('li', {}, this.#icon.element, this.#name, this.#amount);

  /**
   * @param item An item, a bank entry or an empty object. `place` names an equipment slot, and `hidden` leaves a gap.
   */
  update(item) {
    const kind = item.kind ?? (item.id === undefined ? 'EMPTY' : 'ITEM');
    const {name, hint} = TEXTS[kind](item);
    const place = item.place === undefined ? '' : PLACES[item.place] ?? label(item.place);
    this.element.className = kind.toLowerCase();
    this.element.classList.toggle('gap', item.hidden === true);
    if (this.element.dataset.hint !== hint) {
      this.element.dataset.hint = hint;
    }
    this.#icon.show(item.id === undefined ? undefined : item, name);
    setText(this.#name, name || place);
    // As in the game, a single item has no number.
    const amount = item.amount > 1 ? stackAmount(item.amount) : '';
    setText(this.#amount, amount);
    this.#amount.className = `amount ${SIZES[amount.at(-1)] ?? ''}`;
  }
}

/**
 * The CSS classes of shortened amounts by their last letter.
 */
const SIZES = {K: 'thousands', M: 'millions'};

/**
 * What a slot is called and what it says about itself, by what is in it.
 */
const TEXTS = {
  ITEM: ({id, name, noted, amount, price, value}) => {
    const fullName = noted ? `${name} (noted)` : name;
    return {
      name: fullName,
      hint: `${fullName}\n${number(amount)} × ${number(price)} = ${number(value)} coins\nid ${id}`,
    };
  },
  PLACEHOLDER: ({id, name}) => ({name, hint: `${name}\nPlaceholder\nid ${id}`}),
  FILLER: () => ({name: '', hint: 'Bank filler'}),
  EMPTY: () => ({name: '', hint: ''}),
};

/**
 * Says what is in the slot under the pointer.
 */
class SlotTip {

  #element;

  #slot = null;

  /**
   * @param panels The element with every slot in it.
   * @param element The element to say it with.
   */
  constructor(panels, element) {
    this.#element = element;
    panels.addEventListener('pointerover', event => this.#point(event.target.closest('[data-hint]')));
    panels.addEventListener('pointerleave', () => this.#point(null));
    // Scrolling moves the slot away from under the pointer.
    panels.addEventListener('scroll', () => this.#point(null), {capture: true, passive: true});
  }

  /**
   * Follows a change of what is in the slot.
   */
  refresh() {
    const hint = this.#slot?.isConnected ? this.#slot.dataset.hint : '';
    this.#element.hidden = hint === '';
    if (hint !== '') {
      setText(this.#element, hint);
      this.#place();
    }
  }

  #point(slot) {
    if (slot !== this.#slot) {
      this.#slot = slot;
      this.refresh();
    }
  }

  /**
   * Puts the tip above the middle of the slot, or below it where the window has no room above.
   */
  #place() {
    const {left, top, bottom, width} = this.#slot.getBoundingClientRect();
    const {offsetWidth, offsetHeight, style} = this.#element;
    const widest = document.documentElement.clientWidth - offsetWidth - 8;
    style.left = `${Math.max(8, Math.min(widest, left + (width - offsetWidth) / 2))}px`;
    style.top = `${top - offsetHeight - 6 < 0 ? bottom + 6 : top - offsetHeight - 6}px`;
  }
}

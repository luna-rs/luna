import {LiveList, create, label, setText} from './dom.js';
import {compact, number} from './format.js';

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
 * Everything the bot owns: its inventory, its equipment and its bank.
 */
export class ItemsPanel {

  #wealth;

  #inventory;

  #equipment;

  #bank;

  #bankSize;

  #tabs;

  constructor(elements) {
    this.#wealth = new Value(elements.getElementById('wealth'));
    this.#inventory = new Container(elements, 'inventory');
    this.#equipment = new Container(elements, 'equipment');
    this.#bank = new Value(elements.getElementById('bank-value'));
    this.#bankSize = elements.getElementById('bank-size');
    this.#tabs = new LiveList(elements.getElementById('bank'), tab => tab.number, () => new BankTab());
  }

  show({items: {wealth, inventory, equipment, bank}}) {
    this.#wealth.show(wealth);
    const carried = new Map(inventory.items.map(item => [item.slot, item]));
    this.#inventory.show(Array.from({length: INVENTORY_SLOTS}, (_, slot) => carried.get(slot) ?? {}), inventory.value);
    this.#equipment.show(
        EQUIPMENT_SLOTS.map(place => ({place, hidden: place === undefined, ...equipment.items[place]})),
        equipment.value);
    this.#showBank(bank);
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
 * One slot and what is in it.
 */
class Slot {

  #place = create('span', {className: 'place'});

  #name = create('span', {className: 'name'});

  #amount = create('span', {className: 'amount'});

  #value = create('span', {className: 'value'});

  element = create('li', {}, this.#place, this.#name,
      create('span', {className: 'figures'}, this.#amount, this.#value));

  /**
   * @param item An item, a bank entry or an empty object. `place` names an equipment slot, and `hidden` leaves a gap.
   */
  update(item) {
    const kind = item.kind ?? (item.id === undefined ? 'EMPTY' : 'ITEM');
    const {name, amount, value, hint} = TEXTS[kind](item);
    this.element.className = kind.toLowerCase();
    this.element.classList.toggle('gap', item.hidden === true);
    this.element.title = [item.place && label(item.place), hint].filter(Boolean).join('\n');
    setText(this.#place, item.place === undefined ? '' : label(item.place));
    setText(this.#name, name);
    setText(this.#amount, amount);
    setText(this.#value, value);
  }
}

/**
 * What a slot shows, by what is in it.
 */
const TEXTS = {
  ITEM: ({id, name, noted, amount, price, value}) => {
    const fullName = noted ? `${name} (noted)` : name;
    return {
      name: fullName,
      amount: `×${compact(amount)}`,
      value: compact(value),
      hint: `${fullName}, id ${id}\n${number(amount)} × ${number(price)} = ${number(value)} coins`,
    };
  },
  PLACEHOLDER: ({id, name}) => ({name, amount: 'Placeholder', value: '', hint: `Placeholder for ${name}, id ${id}`}),
  FILLER: () => ({name: 'Filler', amount: '', value: '', hint: 'Bank filler'}),
  EMPTY: () => ({name: '', amount: '', value: '', hint: ''}),
};

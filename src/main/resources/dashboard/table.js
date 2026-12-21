import {addressOf, arrange, compareText, create, label, openOnClick, setText} from './dom.js';
import {compact, minutes, number} from './format.js';
import {markAs} from './marks.js';

/**
 * The table's columns, from left to right. `name` is the CSS class of its cells and `value` reads what the column sorts
 * by, which is undefined for a bot that has none. `text` turns the value into the cell's text, if they differ, and
 * `hint` into the text shown on hover.
 */
const COLUMNS = [
  {name: 'username', title: 'Username', value: bot => bot.username},
  {name: 'combat', title: 'Combat', value: bot => bot.combatLevel},
  {name: 'total', title: 'Total', value: bot => bot.totalLevel},
  {name: 'personality', title: 'Personality', value: bot => bot.personality, text: label, hint: name => name},
  {name: 'activity', title: 'Activity', value: bot => bot.activity, text: label, hint: name => name},
  {name: 'time', title: 'For', value: bot => bot.minutes, text: minutes, hint: () => 'How long it has been at its activity'},
  {name: 'script', title: 'Script', value: bot => bot.script, hint: name => name},
  {
    name: 'aim',
    title: 'Aim',
    value: ({aim}) => aim && `${aim.skill} ${aim.level} \u2192 ${aim.target}`,
    hint: text => text,
  },
  {
    name: 'experience',
    title: 'XP/h',
    value: bot => bot.hourlyExperience,
    text: compact,
    hint: experience => `${number(experience)} XP an hour since its activity began`,
  },
  {name: 'wealth', title: 'Wealth', value: bot => bot.wealth, text: compact, hint: wealth => `${number(wealth)} coins`},
  {name: 'zone', title: 'Zone', value: bot => bot.zone, text: label, hint: name => name},
  {name: 'sub-zone', title: 'Subzone', value: bot => bot.subZone, text: label, hint: name => name},
];

/**
 * The table of bots. A bot keeps its row while it is online, and an update only touches the cells that changed.
 */
export class BotTable {

  #rows = new Map();

  #body;

  #headers;

  #sortedBy = COLUMNS[0];

  #descending = false;

  /**
   * @param table The table element, with an empty head and body.
   * @param sorted Called after somebody chooses another order.
   */
  constructor(table, sorted) {
    this.#headers = COLUMNS.map(column => {
      const button = create('button', {type: 'button'}, column.title);
      button.addEventListener('click', () => {
        this.#sortBy(column);
        sorted();
      });
      return create('th', {className: column.name, scope: 'col', ariaSort: 'none'}, button);
    });
    this.#showOrder();
    table.tHead.append(create('tr', {}, ...this.#headers));
    this.#body = table.tBodies[0];
    openOnClick(this.#body, 'tr');
  }

  /**
   * The name of the column that it is sorted by, after a minus if the order is turned around.
   */
  get order() {
    return (this.#descending ? '-' : '') + this.#sortedBy.name;
  }

  /**
   * Sorts as {@link order} says, or by username if there is no such column.
   */
  set order(order) {
    const column = COLUMNS.find(({name}) => name === order.replace(/^-/, ''));
    this.#sortedBy = column ?? COLUMNS[0];
    this.#descending = column !== undefined && order.startsWith('-');
    this.#showOrder();
  }

  /**
   * Shows these bots and no others, in the chosen order.
   *
   * @param bots What to show, each with its row of the fleet as `bot`.
   * @param online Every online bot by username. Their rows are kept.
   */
  show(bots, online) {
    const sorted = bots.map(({bot}) => bot).sort((a, b) => this.#compare(a, b));
    arrange(this.#body, sorted.map(bot => {
      let row = this.#rows.get(bot.username);
      if (!row) {
        row = new Row();
        this.#rows.set(bot.username, row);
      }
      row.update(bot);
      return row.element;
    }));
    for (const username of this.#rows.keys()) {
      if (!online.has(username)) {
        this.#rows.delete(username);
      }
    }
  }

  /**
   * Sorts by a column, or turns the order around if it is the chosen one.
   */
  #sortBy(column) {
    this.#descending = column === this.#sortedBy && !this.#descending;
    this.#sortedBy = column;
    this.#showOrder();
  }

  /**
   * Marks the title of the chosen column.
   */
  #showOrder() {
    this.#headers.forEach((header, index) => {
      const order = this.#descending ? 'descending' : 'ascending';
      header.ariaSort = COLUMNS[index] === this.#sortedBy ? order : 'none';
    });
  }

  /**
   * Compares by the chosen column and then by username. Bots without a value come last in both directions.
   */
  #compare(a, b) {
    const left = this.#sortedBy.value(a);
    const right = this.#sortedBy.value(b);
    let order = (left === undefined) - (right === undefined);
    if (order === 0 && left !== undefined) {
      order = typeof left === 'number' ? left - right : compareText(left, right);
      order = this.#descending ? -order : order;
    }
    return order || compareText(a.username, b.username);
  }
}

/**
 * The row of one bot.
 */
class Row {

  #cells = COLUMNS.map(column => new Cell(column));

  element = create('tr', {}, ...this.#cells.map(cell => cell.element));

  update(bot) {
    this.#cells.forEach(cell => cell.update(bot));
  }
}

/**
 * One value of a row. It keeps the same text node, so that text selected in it can stay selected.
 */
class Cell {

  #column;

  #text = document.createTextNode('');

  #link;

  /**
   * Tells a developer account that runs automation from the server's bots.
   */
  #badge;

  /**
   * The mark of an activity.
   */
  #mark;

  #value;

  constructor(column) {
    this.#column = column;
    if (column.name === 'username') {
      // The link stands beside the name, because browsers do not let text in a link be selected with the mouse.
      this.#link = create('a');
      this.#badge = create('span', {className: 'badge', title: 'A developer account running automation'});
      this.element = create('th', {className: column.name, scope: 'row'}, this.#link, this.#badge, this.#text);
    } else if (column.name === 'activity') {
      this.#mark = create('span', {hidden: true});
      this.element = create('td', {className: column.name}, this.#mark, this.#text);
    } else {
      this.element = create('td', {className: column.name}, this.#text);
    }
  }

  update(bot) {
    if (this.#badge) {
      setText(this.#badge, bot.automation ? 'Dev' : '');
    }
    const value = this.#column.value(bot);
    if (value === this.#value) {
      return;
    }
    this.#value = value;
    const {text = String, hint} = this.#column;
    this.#text.data = value === undefined ? '' : text(value, bot);
    if (hint) {
      this.element.title = value === undefined ? '' : hint(value);
    }
    if (this.#mark) {
      this.#mark.hidden = value === undefined;
      markAs(this.#mark, value);
    }
    if (this.#link) {
      this.#link.href = addressOf(value);
      this.#link.ariaLabel = `Open ${value}`;
    }
  }
}

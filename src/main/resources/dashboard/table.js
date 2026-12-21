import {addressOf, arrange, compareText, create, label, openOnClick} from './dom.js';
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
  {name: 'script', title: 'Script', value: bot => bot.script, hint: name => name},
  {name: 'zone', title: 'Zone', value: bot => bot.zone, text: label, hint: name => name},
  {name: 'sub-zone', title: 'Subzone', value: bot => bot.subZone, text: label, hint: name => name},
  {
    name: 'position',
    title: 'Position',
    value: ({position: {x, y, plane}}) => (x * 0x10000 + y) * 4 + plane,
    text: (value, {position: {x, y, plane}}) => `${x}, ${y}, ${plane}`,
  },
  {
    name: 'account',
    title: 'Account',
    value: bot => bot.automation ? 'Automation' : undefined,
    hint: () => 'A developer account running automation',
  },
];

/**
 * The table of bots. A bot keeps its row while it is online, and an update only touches the cells that changed.
 */
export class BotTable {

  #rows = new Map();

  /**
   * The username of the bot in each row element.
   */
  #usernames = new WeakMap();

  #highlighted = new Set();

  /**
   * The row under the `pointer` and the one with the keyboard `focus`, while there are any.
   */
  #current = {};

  #pointed;

  #body;

  #headers;

  #sortedBy = COLUMNS[0];

  #descending = false;

  /**
   * @param table The table element, with an empty head and body.
   * @param sorted Called after somebody chooses another order.
   * @param pointed Called with the username in the row under the pointer or with the keyboard focus, or undefined.
   */
  constructor(table, sorted, pointed) {
    this.#headers = COLUMNS.map(column => {
      const button = create('button', {type: 'button'}, column.title);
      button.addEventListener('click', () => {
        this.#sortBy(column);
        sorted();
      });
      return create('th', {className: column.name, scope: 'col', ariaSort: 'none'}, button);
    });
    this.#headers[0].ariaSort = 'ascending';
    table.tHead.append(create('tr', {}, ...this.#headers));
    this.#body = table.tBodies[0];
    openOnClick(this.#body, 'tr');
    this.#pointed = pointed;
    this.#body.addEventListener('pointerover', event => this.#point('pointer', event.target));
    this.#body.addEventListener('pointerleave', () => this.#point('pointer'));
    this.#body.addEventListener('focusin', event => this.#point('focus', event.target));
    this.#body.addEventListener('focusout', () => this.#point('focus'));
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
        this.#usernames.set(row.element, bot.username);
      }
      row.update(bot);
      return row.element;
    }));
    for (const username of this.#rows.keys()) {
      if (!online.has(username)) {
        this.#rows.delete(username);
      }
    }
    for (const [by, row] of Object.entries(this.#current)) {
      // Not every browser reports that a row lost the focus because it was taken out.
      if (row && !row.isConnected) {
        this.#point(by);
      }
    }
  }

  /**
   * Marks the rows of these bots, without scrolling to them.
   *
   * @param usernames A set of usernames.
   */
  highlight(usernames) {
    for (const username of this.#highlighted.union(usernames)) {
      this.#rows.get(username)?.element.classList.toggle('pointed', usernames.has(username));
    }
    this.#highlighted = usernames;
  }

  /**
   * Notes the row that an element is in, or none, and reports its bot. The pointer counts more than the focus.
   */
  #point(by, element) {
    this.#current[by] = element?.closest('tr');
    this.#pointed(this.#usernames.get(this.#current.pointer ?? this.#current.focus));
  }

  /**
   * Sorts by a column, or turns the order around if it is the chosen one.
   */
  #sortBy(column) {
    this.#descending = column === this.#sortedBy && !this.#descending;
    this.#sortedBy = column;
    this.#headers.forEach((header, index) => {
      const order = this.#descending ? 'descending' : 'ascending';
      header.ariaSort = COLUMNS[index] === column ? order : 'none';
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
   * The mark of an activity.
   */
  #mark;

  #value;

  constructor(column) {
    this.#column = column;
    if (column.name === 'username') {
      // The link stands beside the name, because browsers do not let text in a link be selected with the mouse.
      this.#link = create('a');
      this.element = create('th', {className: column.name, scope: 'row'}, this.#link, this.#text);
    } else if (column.name === 'activity') {
      this.#mark = create('span', {hidden: true});
      this.element = create('td', {className: column.name}, this.#mark, this.#text);
    } else if (column.name === 'account') {
      this.element = create('td', {className: column.name}, create('span', {className: 'badge'}, this.#text));
    } else {
      this.element = create('td', {className: column.name}, this.#text);
    }
  }

  update(bot) {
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

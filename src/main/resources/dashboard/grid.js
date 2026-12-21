import {addressOf, arrange, create, setText} from './dom.js';

/**
 * A plain table. A row keeps its elements while its key is there.
 */
export class Grid {

  #body = create('tbody');

  #keyOf;

  #columns;

  #none;

  #rows = new Map();

  /**
   * @param parent The element for the table.
   * @param keyOf Reads what tells an entry apart from the others.
   * @param columns The columns from left to right. Each has a `title` and either a `text`, which writes the entry, or a
   *     `make`, which makes something with an `element` and a method `update(entry)`. `number` puts it on the right,
   *     `wide` lets its text take more than one line, and `hint` says more about the entry.
   * @param none What to say while there are no entries.
   */
  constructor(parent, keyOf, columns, none) {
    this.#keyOf = keyOf;
    this.#columns = columns;
    this.#none = create('p', {className: 'soft', hidden: true}, none);
    const head = create('tr', {}, ...columns.map(column =>
        create('th', {scope: 'col', className: classOf(column)}, column.title)));
    parent.append(create('div', {className: 'grid-frame'},
        create('table', {className: 'grid'}, create('thead', {}, head), this.#body)), this.#none);
  }

  show(entries) {
    const rows = new Map();
    entries.forEach((entry, index) => {
      const key = String(this.#keyOf(entry, index));
      const row = this.#rows.get(key) ?? this.#make();
      row.update(entry);
      rows.set(key, row);
    });
    this.#rows = rows;
    arrange(this.#body, [...rows.values()].map(row => row.element));
    this.#none.hidden = entries.length > 0;
    this.#body.closest('.grid-frame').hidden = entries.length === 0;
  }

  #make() {
    const cells = this.#columns.map(column => {
      const cell = create('td', {className: classOf(column)});
      const part = column.make?.();
      if (part) {
        cell.append(part.element);
      }
      return {column, cell, part};
    });
    return {
      element: create('tr', {}, ...cells.map(({cell}) => cell)),
      update(entry) {
        for (const {column: {text, hint}, cell, part} of cells) {
          if (part) {
            part.update(entry);
          } else {
            setText(cell, text(entry) ?? '');
          }
          if (hint) {
            cell.dataset.hint = hint(entry) ?? '';
          }
        }
      },
    };
  }
}

function classOf({number, wide}) {
  return [number && 'number', wide && 'wide'].filter(Boolean).join(' ');
}

/**
 * Makes a column with links to bots.
 *
 * @param title The title of the column.
 * @param nameOf Reads the username, or undefined for somebody without a page.
 * @param otherwise What to write for those.
 */
export function botColumn(title, nameOf, otherwise = '') {
  return {title, make: () => {
    const element = create('span');
    const link = create('a');
    return {
      element,
      update(entry) {
        const name = nameOf(entry);
        if (name === undefined) {
          setText(element, otherwise);
          return;
        }
        setText(link, name);
        link.href = addressOf(name);
        if (link.parentElement !== element) {
          element.replaceChildren(link);
        }
      },
    };
  }};
}

/**
 * Shows how many there are of each kind as bars that stand side by side, each with its number and what it stands for.
 */
export class Bars {

  #parent;

  #bars = [];

  constructor(parent) {
    this.#parent = parent;
    parent.classList.add('bars');
  }

  /**
   * @param bars What to show, always the same number of bars. Each has a `name`, a `count` and a `hint`.
   */
  show(bars) {
    while (this.#bars.length < bars.length) {
      const count = create('span', {className: 'count'});
      const bar = create('span', {className: 'bar'});
      const name = create('span', {className: 'name'});
      const element = create('li', {tabIndex: 0}, create('span', {className: 'room'}, count, bar), name);
      this.#bars.push({element, count, bar, name});
      this.#parent.append(element);
    }
    const most = Math.max(1, ...bars.map(({count}) => count));
    bars.forEach(({name, count, hint}, index) => {
      const parts = this.#bars[index];
      setText(parts.count, count === 0 ? '' : String(count));
      setText(parts.name, name);
      parts.bar.style.height = `${100 * count / most}%`;
      parts.element.dataset.hint = hint;
    });
  }
}

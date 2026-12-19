/**
 * Creates an element. Strings among its children become text, never markup.
 */
export function create(tag, properties = {}, ...children) {
  const element = Object.assign(document.createElement(tag), properties);
  element.append(...children);
  return element;
}

/**
 * Sets an element's text, unless it has that text already.
 */
export function setText(element, text) {
  if (element.textContent !== text) {
    element.textContent = text;
  }
}

/**
 * Makes the given elements the children of a parent, in that order. Only what has to move is moved.
 */
export function arrange(parent, elements) {
  const places = new Map(elements.map((element, place) => [element, place]));
  for (const child of [...parent.children]) {
    if (!places.has(child)) {
      child.remove();
    }
  }
  const staying = longestRise([...parent.children].map(child => places.get(child)));
  let next = null;
  for (let place = elements.length - 1; place >= 0; place--) {
    if (!staying.has(place)) {
      parent.insertBefore(elements[place], next);
    }
    next = elements[place];
  }
}

/**
 * Finds the most numbers that can stay where they are in a list that has to rise once the others are moved.
 */
function longestRise(numbers) {
  // ends[n] is the index of the smallest number that ends a rise of n + 1 numbers.
  const ends = [];
  const before = [];
  numbers.forEach((number, index) => {
    let low = 0;
    let high = ends.length;
    while (low < high) {
      const middle = (low + high) >> 1;
      if (numbers[ends[middle]] < number) {
        low = middle + 1;
      } else {
        high = middle;
      }
    }
    before[index] = ends[low - 1];
    ends[low] = index;
  });
  const rise = new Set();
  for (let index = ends.at(-1); index !== undefined; index = before[index]) {
    rise.add(numbers[index]);
  }
  return rise;
}

/**
 * A list of entries on the page. An entry keeps its element while its key is in the list, so an update only touches
 * what changed.
 */
export class LiveList {

  #parent;

  #keyOf;

  #make;

  #rows = new Map();

  /**
   * @param parent The element that holds the list and nothing else.
   * @param keyOf Reads what tells an entry apart from the others. It gets the entry and its index.
   * @param make Makes an empty row, which has an `element` and a method `update(entry, time)`.
   */
  constructor(parent, keyOf, make) {
    this.#parent = parent;
    this.#keyOf = keyOf;
    this.#make = make;
  }

  /**
   * Shows these entries and no others, in this order.
   *
   * @param time When the entries were true, in epoch milliseconds, for rows that show how long ago something was.
   */
  show(entries, time) {
    const rows = new Map();
    entries.forEach((entry, index) => {
      let key = String(this.#keyOf(entry, index));
      while (rows.has(key)) {
        // The same line can be there twice.
        key += '+';
      }
      const row = this.#rows.get(key) ?? this.#make();
      row.update(entry, time);
      rows.set(key, row);
    });
    this.#rows = rows;
    arrange(this.#parent, [...rows.values()].map(row => row.element));
  }
}

/**
 * Shows entries as list items that hold a few texts each, and before them a picture if there is one.
 *
 * @param parent The list element.
 * @param keyOf As for {@link LiveList}.
 * @param texts What each entry shows, from left to right. The name of a text is also its CSS class, and its function
 *     gets the entry and the time, and returns undefined for nothing.
 * @param picture Makes the picture of an entry, which has an `element` and a method `show(entry)`. Without it there are
 *     only texts.
 */
export function textList(parent, keyOf, texts, picture) {
  return new LiveList(parent, keyOf, () => {
    const lead = picture?.();
    const parts = Object.entries(texts).map(([name, read]) => ({read, element: create('span', {className: name})}));
    return {
      element: create('li', {}, ...lead ? [lead.element] : [], ...parts.map(part => part.element)),
      update(entry, time) {
        lead?.show(entry);
        parts.forEach(({read, element}) => setText(element, read(entry, time) ?? ''));
      },
    };
  });
}

/**
 * Shows lines of text as list items.
 */
export function lineList(parent) {
  return textList(parent, (line, index) => index, {text: line => line});
}

/**
 * Shows numbers as list items with a bar. Each entry has a `name`, a `value`, the `maximum` that fills the bar, and the
 * `text` that stands for the value.
 */
export function meterList(parent) {
  return new LiveList(parent, meter => meter.name, () => {
    const name = create('span', {className: 'name'});
    const bar = create('progress');
    const text = create('span', {className: 'value'});
    return {
      element: create('li', {}, name, bar, text),
      update(meter) {
        setText(name, meter.name);
        setText(text, meter.text);
        bar.ariaLabel = meter.name;
        bar.max = Math.max(1, meter.maximum);
        bar.value = Math.max(0, meter.value);
      },
    };
  });
}

/**
 * Runs an update and then puts the text selection and the keyboard focus back where they were. Browsers drop both when
 * an element moves, and the selection when its text changes.
 */
export function keepPlace(update) {
  const selection = getSelection();
  const {anchorNode, anchorOffset, focusNode, focusOffset, isCollapsed} = selection;
  const focused = document.activeElement;
  update();
  const changed = selection.anchorNode !== anchorNode || selection.anchorOffset !== anchorOffset
      || selection.focusNode !== focusNode || selection.focusOffset !== focusOffset;
  if (!isCollapsed && changed && anchorNode.isConnected && focusNode.isConnected) {
    selection.setBaseAndExtent(anchorNode, Math.min(anchorOffset, lengthOf(anchorNode)),
        focusNode, Math.min(focusOffset, lengthOf(focusNode)));
  }
  if (focused !== document.activeElement && focused?.isConnected) {
    focused.focus({preventScroll: true});
  }
}

function lengthOf(node) {
  return node.nodeType === Node.TEXT_NODE ? node.length : node.childNodes.length;
}

/**
 * Writes the address of a bot's page.
 */
export function addressOf(username) {
  return `#/bot/${encodeURIComponent(username)}`;
}

/**
 * Opens the page of the bot whose entry was clicked in a list. Each entry holds a link as well, for the keyboard and
 * for new tabs.
 *
 * @param list The element with the entries.
 * @param selector Finds the entry around what was clicked.
 */
export function openOnClick(list, selector) {
  list.addEventListener('click', event => {
    if (event.detail > 0 && !getSelection().isCollapsed) {
      // The mouse was let go after selecting text.
      event.preventDefault();
      return;
    }
    const link = event.target.closest(selector)?.querySelector('a');
    if (link && !event.target.closest('a')) {
      location.hash = link.hash;
    }
  });
}

/**
 * The words that are not simply capitalized in a label.
 */
const WORDS = {AND: 'and', OF: 'of', NE: 'NE', NW: 'NW', SE: 'SE', SW: 'SW', PKER: 'PKer', PKING: 'PKing'};

const labels = new Map();

/**
 * Makes one of the server's names readable: VARROCK_SW_MINE becomes Varrock SW Mine.
 */
export function label(name) {
  let text = labels.get(name);
  if (text === undefined) {
    text = name.split('_').map(word => WORDS[word] ?? word.charAt(0) + word.slice(1).toLowerCase()).join(' ');
    labels.set(name, text);
  }
  return text;
}

/**
 * Compares two texts for sorting, with the numbers in them compared by value.
 */
export const compareText = new Intl.Collator('en', {numeric: true}).compare;

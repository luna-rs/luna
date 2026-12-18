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

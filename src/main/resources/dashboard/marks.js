import {create} from './dom.js';

/**
 * How each of the server's BotActivity values is marked. There are more activities than colors that can be told apart
 * on a map, so related ones share a color and differ in shape. Every color has a contrast of at least 3 to the panels,
 * and people who are color blind can tell any two of them apart.
 */
export const MARKS = {
  TRAINING_SKILLS: {color: '#338ced', shape: 'circle'},
  PROFIT_SKILLS: {color: '#338ced', shape: 'diamond'},
  TRAINING_COMBAT: {color: '#e24d8b', shape: 'circle'},
  PROFIT_COMBAT: {color: '#e24d8b', shape: 'diamond'},
  MERCHANTING: {color: '#f2a600', shape: 'circle'},
  GENERAL_PROFIT: {color: '#f2a600', shape: 'diamond'},
  GENERAL_ACTIVITIES: {color: '#00e0d0', shape: 'circle'},
  GENERAL_PRODUCTION: {color: '#00e0d0', shape: 'diamond'},
  PKING: {color: '#7a45c9', shape: 'circle'},
  MINIGAMES: {color: '#7a45c9', shape: 'diamond'},
  SOCIALIZING: {color: '#547237', shape: 'circle'},
};

/**
 * How the errands are marked that bots run between their activities, by how their names start: FOOD_SHOP and FOOD_MARKET
 * are ways to get food, and TOOL_MAKE is one to get a tool.
 */
export const ERRANDS = {
  FOOD: {color: '#ffec9e', shape: 'circle'},
  TOOL: {color: '#ffec9e', shape: 'diamond'},
};

/**
 * The mark of every other activity.
 */
const OTHER = {color: '#a8a8a8', shape: 'diamond'};

/**
 * The mark of a bot without an activity.
 */
const NONE = {color: '#a8a8a8', shape: 'circle'};

/**
 * Finds the mark of an activity, which is undefined for a bot without one.
 */
function markOf(activity) {
  if (activity === undefined) {
    return NONE;
  }
  if (Object.hasOwn(MARKS, activity)) {
    return MARKS[activity];
  }
  const [errand] = activity.split('_');
  return Object.hasOwn(ERRANDS, errand) ? ERRANDS[errand] : OTHER;
}

/**
 * Finds the color of an activity, and whether black or white text is easier to read on it.
 *
 * @returns {{color: string, ink: string}}
 */
export function colorsOf(activity) {
  const {color} = markOf(activity);
  const [red, green, blue] = [1, 3, 5].map(at => (parseInt(color.slice(at, at + 2), 16) / 255) ** 2.2);
  const light = 0.2126 * red + 0.7152 * green + 0.0722 * blue;
  return {color, ink: light > 0.18 ? '#000000' : '#ffffff'};
}

/**
 * Draws the mark of an activity on a canvas.
 *
 * @param context Where to draw it.
 * @param x The middle of the mark.
 * @param y The middle of the mark.
 * @param radius The size of the mark, in pixels.
 * @param activity The activity, or undefined for a bot without one.
 */
export function drawMark(context, x, y, radius, activity) {
  const {color, shape} = markOf(activity);
  context.beginPath();
  if (shape === 'circle') {
    context.arc(x, y, radius, 0, 2 * Math.PI);
  } else {
    const reach = radius * 1.3;
    context.moveTo(x, y - reach);
    context.lineTo(x + reach, y);
    context.lineTo(x, y + reach);
    context.lineTo(x - reach, y);
    context.closePath();
  }
  // Two rings keep it apart from any ground and from the marks it overlaps.
  context.lineWidth = 4;
  context.strokeStyle = '#0b0b0b';
  context.stroke();
  context.lineWidth = 2;
  context.strokeStyle = '#ffffff';
  context.stroke();
  context.fillStyle = color;
  context.fill();
}

/**
 * Makes the mark of an activity for use in text.
 */
export function swatch(activity) {
  const element = create('span');
  markAs(element, activity);
  return element;
}

/**
 * Turns an element into the mark of an activity.
 */
export function markAs(element, activity) {
  const {color, shape} = markOf(activity);
  element.className = `swatch ${shape}`;
  element.style.backgroundColor = color;
}

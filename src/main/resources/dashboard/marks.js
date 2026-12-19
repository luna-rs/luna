import {create, label} from './dom.js';

/**
 * How each of the server's BotActivity values is marked. There are more activities than colors that can be told apart
 * on a map, so related ones share a color and differ in shape.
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
  PKING: {color: '#5b2a86', shape: 'circle'},
  MINIGAMES: {color: '#5b2a86', shape: 'diamond'},
  SOCIALIZING: {color: '#006c10', shape: 'circle'},
};

/**
 * What is in the legend after the activities: the bots with one that is not listed, such as FOOD_MARKET, and those
 * without one.
 */
const OTHER = '+';
const NONE = '-';

export const LEGEND = [
  ...Object.entries(MARKS).map(([name, mark]) => ({name, title: label(name), ...mark})),
  {name: OTHER, title: 'Other', color: '#a8a8a8', shape: 'diamond'},
  {name: NONE, title: 'No activity', color: '#a8a8a8', shape: 'circle'},
];

const entries = new Map(LEGEND.map(entry => [entry.name, entry]));

/**
 * Finds the name of the legend's entry for an activity, which is undefined for a bot without one.
 */
export function legendNameOf(activity) {
  if (activity === undefined) {
    return NONE;
  }
  return entries.has(activity) ? activity : OTHER;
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
  const {color, shape} = entries.get(legendNameOf(activity));
  element.className = `swatch ${shape}`;
  element.style.backgroundColor = color;
}

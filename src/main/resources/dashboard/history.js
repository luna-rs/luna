import {TimeChart} from './chart.js';
import {label, setText} from './dom.js';
import {compact, number} from './format.js';
import {InsightPage} from './insight.js';
import {colorsOf} from './marks.js';
import {SpanChoice} from './spans.js';

const REFRESH_SECONDS = 60;

const HOUR_SECONDS = 3600;

/**
 * The layers of the activities, from the lowest up. Activities that share a color share a layer, and the readout names
 * them one by one.
 */
export const LAYERS = [
  {name: 'Skills', activities: ['TRAINING_SKILLS', 'PROFIT_SKILLS']},
  {name: 'Combat', activities: ['TRAINING_COMBAT', 'PROFIT_COMBAT']},
  {name: 'Trading and profit', activities: ['MERCHANTING', 'GENERAL_PROFIT']},
  {name: 'General', activities: ['GENERAL_ACTIVITIES', 'GENERAL_PRODUCTION']},
  {name: 'PKing and minigames', activities: ['PKING', 'MINIGAMES']},
  {name: 'Socializing', activities: ['SOCIALIZING']},
];

/**
 * The layer of every other activity, such as the errands for food and tools.
 */
const ERRANDS = {name: 'Errands', color: '#ffec9e'};

/**
 * The layer of the bots that are online without an activity.
 */
const BETWEEN = {name: 'Between activities', color: '#a8a8a8'};

/**
 * Sorts the activities of one step into the layers.
 *
 * @param step A step of the history.
 * @returns {number[]} The bots of each of {@link LAYERS}, then those on errands, then those without an activity.
 */
export function layersOf({bots, activities}) {
  const known = LAYERS.map(layer => layer.activities.reduce((sum, name) => sum + (activities[name] ?? 0), 0));
  const all = Object.values(activities).reduce((sum, count) => sum + count, 0);
  const errands = all - known.reduce((sum, count) => sum + count, 0);
  return [...known, errands, Math.max(0, bots - all)].map(count => Math.round(10 * count) / 10);
}

/**
 * How the bots fared in the last day or week.
 */
export class HistoryPage extends InsightPage {

  #span = new SpanChoice(this.find('#history-spans'), () => {
    this.refresh();
    this.load();
  });

  #bots = new TimeChart(this.find('#history-bots'));

  #activities = new TimeChart(this.find('#history-activities'));

  #experience = new TimeChart(this.find('#history-experience'));

  #deaths = new TimeChart(this.find('#history-deaths'));

  #social = new TimeChart(this.find('#history-social'));

  constructor(signedOut) {
    super('history', REFRESH_SECONDS, signedOut);
  }

  get route() {
    return `/api/history?hours=${this.#span.hours}`;
  }

  get state() {
    return {hours: this.#span.asked};
  }

  set state({hours}) {
    if (hours !== this.#span.hours) {
      this.#span.hours = hours;
      this.load();
    }
  }

  render() {
    const {from, seconds, places, starts, steps} = this.answer;
    const byPlace = new Map(steps.map(step => [step.step, step]));
    const all = Array.from({length: places}, (_, place) => byPlace.get(place));
    const valuesOf = read => all.map(step => step === undefined ? null : read(step));
    const common = {from, seconds, places, starts};
    setText(this.find('#history-summary'), starts.length === 0 ? 'No server start'
        : `${number(starts.length)} server ${starts.length === 1 ? 'start' : 'starts'}`);

    this.#bots.show({
      ...common,
      name: 'Bots online',
      series: [
        {name: 'Wanted', color: '#9aa2b2', dashed: true, values: valuesOf(({target}) => target || null)},
        {name: 'Online', color: '#338ced', values: valuesOf(({bots}) => bots),
          more: place => all[place]?.players > 0 ? [`and ${all[place].players} real players`] : []},
      ],
      text: value => number(Math.round(value)),
    });

    const layers = [...LAYERS.map(({name, activities}) => ({name, color: colorsOf(activities[0]).color, activities})),
      ERRANDS, BETWEEN];
    this.#activities.show({
      ...common,
      name: 'Activities',
      stacked: true,
      series: layers.map(({name, color, activities = []}, layer) => ({
        name,
        color,
        values: valuesOf(step => layersOf(step)[layer]),
        more: place => activities.length < 2 ? []
            : activities.filter(activity => all[place]?.activities[activity] > 0)
                .map(activity => `${label(activity)} ${number(Math.round(all[place].activities[activity]))}`),
      })),
      text: value => number(Math.round(value)),
    });

    this.#experience.show({
      ...common,
      name: 'Experience an hour',
      series: [{name: 'XP an hour', color: '#338ced', values: valuesOf(({hourlyExperience}) => hourlyExperience)}],
      text: number,
      scale: compact,
    });

    const hourly = (count, step) => count * HOUR_SECONDS / step.seconds;
    this.#deaths.show({
      ...common,
      name: 'Deaths and kills an hour',
      series: [
        {name: 'Deaths', color: '#e24d8b', values: valuesOf(step => hourly(step.deaths, step))},
        {name: 'Kills of players and bots', color: '#f2a600', values: valuesOf(step => hourly(step.kills, step)),
          more: place => all[place]?.bosses > 0 ? [`and ${number(all[place].bosses)} boss kills`] : []},
      ],
      text: value => number(Math.round(value)),
    });

    // Without a single tie, nobody has counted them.
    const counted = read => valuesOf(step => step.ties > 0 ? read(step) : null);
    this.#social.show({
      ...common,
      name: 'Ties between people',
      series: [
        {name: 'Likings', color: '#338ced', values: counted(({ties, grudges}) => ties - grudges)},
        {name: 'Grudges', color: '#e2574c', values: counted(({grudges}) => grudges)},
        {name: 'Friendships', color: '#3fb68b', values: counted(({friendships}) => friendships)},
      ],
      text: value => number(Math.round(value)),
    });
  }
}

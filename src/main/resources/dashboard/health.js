import {BANDS, bandOf} from './atlas.js';
import {Choices} from './choices.js';
import {writeAddress} from './address.js';
import {create, label, setText} from './dom.js';
import {duration, number} from './format.js';
import {Grid, botColumn} from './grid.js';
import {InsightPage} from './insight.js';

const REFRESH_SECONDS = 15;

/**
 * How close the map is when a link leads to a tile, in pixels for each.
 */
const TILE_PIXELS = 6;

/**
 * What goes wrong with the bots: those that stand still, scripts that start over and over, trips that fail and trouble.
 */
export class HealthPage extends InsightPage {

  #waiting = false;

  #kinds;

  #standing = new Grid(this.find('#standing'), ({bot}) => bot, [
    botColumn('Bot', ({bot}) => bot),
    {title: 'For', number: true, text: ({since}) => duration(this.answer.time - since)},
    {title: 'Activity', text: ({activity}) => activity && label(activity)},
    {title: 'Script', text: ({script}) => script},
    {title: 'Place', make: () => new PlaceLink()},
  ], 'Every bot is doing something.');

  #loops = new Grid(this.find('#loops'), ({bot, script}) => `${bot} ${script}`, [
    botColumn('Bot', ({bot}) => bot),
    {title: 'Script', text: ({script}) => script},
    {title: 'Starts in 10 minutes', number: true, text: ({starts}) => number(starts)},
  ], 'No script starts over and over.');

  #trips = new Grid(this.find('#failed-trips'), ({position}) => `${position.x >> 6} ${position.y >> 6}`, [
    {title: 'Destination', make: () => new PlaceLink()},
    {title: 'Failed', number: true, text: ({day}) => number(day)},
    {title: 'Last hour', number: true, text: ({hour}) => number(hour)},
    botColumn('Last by', ({bot}) => bot),
    {title: 'Reason of the last', wide: true, text: ({text}) => text},
  ], 'No trip has failed.');

  #scripts = new Grid(this.find('#script-trouble'), ({script}) => script, [
    {title: 'Script', text: ({script}) => script},
    {title: 'Lines', number: true, text: ({day}) => number(day)},
    {title: 'Last hour', number: true, text: ({hour}) => number(hour)},
    {
      title: 'Per hour it ran',
      number: true,
      text: ({day, hours}) => hours < 0.05 ? '' : (day / hours).toFixed(1),
      hint: ({hours, starts}) => `Bots ran it for ${number(hours)} hours and started it ${number(starts)} times`,
    },
    botColumn('Last by', ({bot}) => bot),
    {title: 'Last line', wide: true, text: ({text}) => text},
  ], 'No bot reported trouble.');

  constructor(signedOut) {
    super('health', REFRESH_SECONDS, signedOut);
    this.#kinds = new Choices(this.find('#standing-kinds'),
        [{name: 'stuck', title: 'Unexpected'}, {name: 'waiting', title: 'Waiting for others'}], kind => {
          this.#waiting = kind === 'waiting';
          this.refresh();
        });
  }

  get route() {
    return '/api/bot-health';
  }

  get state() {
    return {standing: this.#waiting ? 'waiting' : undefined};
  }

  set state({standing}) {
    this.#waiting = standing === 'waiting';
  }

  render() {
    const {time, since, bots, missedLines, standing, standingInAll, waitingInAll, loops, trips, scripts} = this.answer;
    setText(this.find('#health-summary'), `${number(standingInAll)} of ${number(bots)} bots stand still`);
    setText(this.find('#health-since'), `Counts are for the last ${duration(Math.min(time - since, 86_400_000))}.`
        + (missedLines > 0 ? ` ${number(missedLines)} log lines were gone before they could be read.` : ''));
    this.#kinds.show(this.#waiting ? 'waiting' : 'stuck',
        new Map([['stuck', standingInAll], ['waiting', waitingInAll]]));
    this.#standing.show(standing.filter(({waiting}) => waiting === this.#waiting));
    this.#loops.show(loops);
    this.#trips.show(trips);
    this.#scripts.show(scripts);
  }
}

/**
 * A place as a link to the map.
 */
class PlaceLink {

  element = create('a');

  update({zone, position}) {
    const {x, y, plane} = position;
    const band = bandOf(position);
    setText(this.element, zone === undefined ? `${x}, ${y}` : `${label(zone)} (${x}, ${y})`);
    this.element.href = writeAddress('map', {
      band: band === BANDS[0].name ? undefined : band,
      plane: plane === 0 ? undefined : String(plane),
      at: `${x},${y},${TILE_PIXELS}`,
    });
  }
}

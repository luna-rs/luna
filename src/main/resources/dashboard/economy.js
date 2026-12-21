import {Spark, TimeChart, momentOf} from './chart.js';
import {LiveList, addressOf, create, setText} from './dom.js';
import {ago, compact, number} from './format.js';
import {Bars, Grid} from './grid.js';
import {ItemIcon} from './icons.js';
import {InsightPage} from './insight.js';
import {SpanChoice} from './spans.js';

const REFRESH_SECONDS = 60;

const HOUR_SECONDS = 3600;

const HOUR_MILLIS = HOUR_SECONDS * 1000;

/**
 * Puts samples that were taken about once an hour into the hours of a chart. An hour with none is null.
 *
 * @param samples The samples, each with its `time`, with the oldest first.
 * @param until The end of the last hour, in epoch milliseconds.
 * @param places How many hours there are.
 * @param valueOf Reads the value of a sample.
 */
export function hourly(samples, until, places, valueOf) {
  const values = Array(places).fill(null);
  for (const sample of samples) {
    const place = places - 1 - Math.floor((until - 1 - sample.time) / HOUR_MILLIS);
    if (place >= 0 && place < places) {
      values[place] = valueOf(sample);
    }
  }
  return values;
}

/**
 * Prices, trades and wealth.
 */
export class EconomyPage extends InsightPage {

  #span = new SpanChoice(this.find('#economy-spans'), () => {
    this.refresh();
    this.load();
  });

  #risen = this.#movers('#risen', 'No price rose.');

  #fallen = this.#movers('#fallen', 'No price fell.');

  #traded = new Grid(this.find('#traded'), ({id}) => id, [
    {title: 'Item', make: () => new ItemName()},
    {title: 'Trades', number: true, text: ({trades}) => number(trades)},
    {title: 'Amount', number: true, text: ({amount}) => compact(amount)},
    {title: 'Worth', number: true, text: ({value}) => compact(value), hint: ({value}) => `${number(value)} coins`},
  ], 'No bot has traded.');

  #latest = new LiveList(this.find('#latest-trades'), ({time, trader}) => `${time} ${trader}`, () => new Trade());

  #coins = new TimeChart(this.find('#coins-chart'));

  #spread = new Bars(this.find('#wealth-bars'));

  constructor(signedOut) {
    super('economy', REFRESH_SECONDS, signedOut);
  }

  get route() {
    return `/api/economy?hours=${this.#span.hours}`;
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

  #movers(selector, none) {
    return new Grid(this.find(selector), ({id}) => id, [
      {title: 'Item', make: () => new ItemName()},
      {title: 'Price', number: true, text: ({price}) => compact(price),
        hint: ({before, price}) => `From ${number(before)} to ${number(price)} coins`},
      {title: 'Change', number: true, text: ({before, price}) => changeOf(before, price)},
      {title: 'Course', make: () => {
        const spark = new Spark();
        return {element: spark.element, update: ({points, before}) => {
          const {time, pricesSince} = this.answer;
          spark.show(points, before, pricesSince, time);
        }};
      }},
    ], none);
  }

  render() {
    const {time, hours: places, pricesSince, risen, fallen, trades, traded, latest, coins, spread} = this.answer;
    setText(this.find('#economy-summary'), `${number(trades)} ${trades === 1 ? 'trade' : 'trades'}`);
    setText(this.find('#prices-since'), pricesSince === undefined ? 'No prices were recorded yet.'
        : `Prices since ${momentOf(pricesSince)}. Items below 20 coins are left out.`);
    this.#risen.show(risen);
    this.#fallen.show(fallen);
    this.#traded.show(traded);
    this.#latest.show(latest, time);

    const until = Math.floor(time / HOUR_MILLIS) * HOUR_MILLIS + HOUR_MILLIS;
    this.#coins.show({
      name: 'Coins in the world',
      from: until - places * HOUR_MILLIS,
      seconds: HOUR_SECONDS,
      places,
      series: [
        {name: 'Everything bots own', color: '#f2a600', values: hourly(coins, until, places, ({wealth}) => wealth)},
        {name: 'Coins', color: '#338ced', values: hourly(coins, until, places, sample => sample.coins)},
      ],
      text: number,
      scale: compact,
    });

    setText(this.find('#wealth-facts'), `All ${number(spread.bots)} bots own ${compact(spread.total)}. The one in the `
        + `middle has ${compact(spread.median)}, and the richest tenth holds ${Math.round(100 * spread.richestShare)}%.`);
    this.#spread.show(spread.bands.map(({from, bots}, index) => {
      const next = spread.bands[index + 1]?.from;
      const range = next === undefined ? `${compact(from)} or more` : `${compact(from)} to ${compact(next)}`;
      return {name: next === undefined ? `${short(from)}+` : short(from), count: bots,
        hint: `Worth ${range}\n${number(bots)} ${bots === 1 ? 'bot' : 'bots'}`};
    }));
  }
}

function short(value) {
  return value >= 1000 && value < 1_000_000 ? `${value / 1000}K` : value >= 1_000_000 ? `${value / 1_000_000}M` : String(value);
}

/**
 * Writes by how much a price changed: +12%, or ×3.4 once it is more than twice as high.
 */
export function changeOf(before, price) {
  if (price > 2 * before) {
    return `\u00d7${(price / before).toFixed(1)}`;
  }
  const change = 100 * (price - before) / before;
  const text = Math.abs(change) < 10 ? Math.abs(change).toFixed(1) : String(Math.round(Math.abs(change)));
  return `${change < 0 ? '\u2212' : '+'}${text}%`;
}

/**
 * An item with its icon.
 */
class ItemName {

  #icon = new ItemIcon();

  #name = create('span');

  element = create('span', {className: 'item-name'}, this.#icon.element, this.#name);

  update({id, name, amount = 1}) {
    this.#icon.show({id, amount});
    setText(this.#name, name);
  }
}

/**
 * One trade: who gave what to whom.
 */
class Trade {

  #time = create('span', {className: 'time'});

  #text = create('span', {className: 'text'});

  element = create('li', {}, this.#time, this.#text);

  #filled = false;

  update({time, trader, partner, gave, got}, now) {
    setText(this.#time, ago(now - time));
    if (!this.#filled) {
      this.#filled = true;
      this.#text.append(create('a', {href: addressOf(trader)}, trader), ` gave ${listOf(gave)} to `,
          partner === undefined ? 'a player' : create('a', {href: addressOf(partner)}, partner), ` for ${listOf(got)}`);
    }
  }
}

function listOf(items) {
  return items.length === 0 ? 'nothing' : items.map(({name, amount}) =>
      amount === 1 ? name : `${compact(amount)} ${name}`).join(', ');
}

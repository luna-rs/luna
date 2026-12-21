import {addressOfItem} from './address.js';
import {Spark, TimeChart, momentOf} from './chart.js';
import {LiveList, addressOf, create, setText} from './dom.js';
import {ago, compact, number} from './format.js';
import {Bars, Grid} from './grid.js';
import {ItemIcon} from './icons.js';
import {InsightPage, ask} from './insight.js';
import {SpanChoice} from './spans.js';

const REFRESH_SECONDS = 60;

const HOUR_SECONDS = 3600;

const HOUR_MILLIS = HOUR_SECONDS * 1000;

const COINS = 995;

/**
 * How many items a search shows.
 */
const MOST_FOUND = 50;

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
 * Finds items whose names have every word of a search. Those that start with it come first, and otherwise the order stays.
 */
export function search(items, text) {
  const wanted = text.trim().toLowerCase();
  const words = wanted.split(/\s+/);
  const found = items.filter(({name}) => words.every(word => name.toLowerCase().includes(word)));
  const starts = ({name}) => name.toLowerCase().startsWith(wanted);
  return [...found.filter(starts), ...found.filter(item => !starts(item))];
}

/**
 * Prices, trades and wealth.
 */
export class EconomyPage extends InsightPage {

  #span = new SpanChoice(this.find('#economy-spans'), () => {
    this.#items = undefined;
    this.refresh();
    this.load();
  });

  #risen = this.#movers('#risen', 'No price rose.');

  #fallen = this.#movers('#fallen', 'No price fell.');

  #traded = new Grid(this.find('#traded'), ({id}) => id, [
    {title: 'Item', make: () => new ItemName()},
    {title: 'Price', number: true, text: ({price}) => price === undefined ? '' : compact(price),
      hint: ({price}) => price === undefined ? undefined : `${number(price)} coins`},
    {title: 'Change', make: () => new Change()},
    {title: 'Trades', number: true, text: ({trades}) => number(trades)},
    {title: 'Quantity', number: true, text: ({amount}) => compact(amount), hint: ({amount}) => number(amount)},
    {title: 'Worth', number: true, text: ({value}) => compact(value), hint: ({value}) => `${number(value)} coins`},
  ], 'No such item was found.');

  #search = this.find('#item-search');

  /**
   * Every item with a price, or undefined until somebody searches.
   */
  #items;

  /**
   * Why the items could not be loaded, or undefined.
   */
  #problem;

  #latest = new LiveList(this.find('#latest-trades'), ({time, trader}) => `${time} ${trader}`, () => new Trade());

  #coins = new TimeChart(this.find('#coins-chart'));

  #spread = new Bars(this.find('#wealth-bars'));

  constructor(signedOut) {
    super('economy', REFRESH_SECONDS, signedOut);
    this.#search.addEventListener('input', () => {
      this.refresh();
      if (this.#items === undefined) {
        this.#loadItems();
      }
    });
  }

  get route() {
    return `/api/economy?hours=${this.#span.hours}`;
  }

  get state() {
    return {hours: this.#span.asked, search: this.#search.value.trim()};
  }

  set state({hours, search = ''}) {
    if (search !== this.#search.value.trim()) {
      this.#search.value = search;
    }
    if (hours !== this.#span.hours) {
      this.#span.hours = hours;
      this.load();
    }
  }

  /**
   * Also asks for the items again while somebody searches.
   */
  async load() {
    if (this.#search.value.trim() === '') {
      this.#items = undefined;
    } else {
      this.#loadItems();
    }
    await super.load();
  }

  async #loadItems() {
    const {hours} = this.#span;
    const {answer, problem} = await ask(`/api/economy/items?hours=${hours}`);
    // An answer about another time says nothing about this one.
    if (hours === this.#span.hours) {
      this.#items = answer?.items;
      this.#problem = problem;
      this.refresh();
    }
  }

  /**
   * Shows what is traded the most, or what somebody searches for.
   */
  #showItems(traded) {
    const text = this.#search.value.trim();
    if (text === '') {
      this.#traded.show(traded);
      setText(this.find('#items-note'), traded.length === 0 ? 'No bot has traded in this time.'
          : 'The most traded. Click an item for its price over time.');
    } else if (this.#items !== undefined) {
      const found = search(this.#items, text);
      this.#traded.show(found.slice(0, MOST_FOUND));
      setText(this.find('#items-note'), `${number(found.length)} ${found.length === 1 ? 'item' : 'items'} found`
          + `${found.length > MOST_FOUND ? `, of which ${MOST_FOUND} are shown` : ''}.`);
    } else {
      this.#traded.show([]);
      setText(this.find('#items-note'), this.#problem ?? 'Searching.');
    }
  }

  #movers(selector, none) {
    return new Grid(this.find(selector), ({id}) => id, [
      {title: 'Item', make: () => new ItemName()},
      {title: 'Price', number: true, text: ({price}) => compact(price),
        hint: ({before, price}) => `From ${number(before)} to ${number(price)} coins`},
      {title: 'Change', make: () => new Change()},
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
    this.#showItems(traded);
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
 * By how much a price changed, with an arrow in the direction it went.
 */
export class Change {

  element = create('span', {className: 'change'});

  /**
   * @param entry Its `price` now and what it was `before`. Without one of them there is nothing to show.
   */
  update({price, before}) {
    const known = price !== undefined && before !== undefined;
    const way = !known || price === before ? 'same' : price > before ? 'up' : 'down';
    this.element.className = `change ${way}`;
    setText(this.element, !known ? '' : way === 'same' ? '0%' : changeOf(before, price));
  }
}

/**
 * An item with its icon, which leads to its own page.
 */
class ItemName {

  #icon = new ItemIcon();

  #name = create('a');

  element = create('span', {className: 'item-name'}, this.#icon.element, this.#name);

  update({id, name, amount = 1}) {
    this.#icon.show({id, amount});
    setText(this.#name, name);
    this.#name.href = addressOfItem(id);
  }
}

/**
 * One trade: who gave what to whom.
 */
export class Trade {

  #time = create('span', {className: 'time'});

  #text = create('span', {className: 'text'});

  element = create('li', {}, this.#time, this.#text);

  #filled = false;

  update({time, trader, partner, gave, got}, now) {
    setText(this.#time, ago(now - time));
    if (!this.#filled) {
      this.#filled = true;
      this.#text.append(create('a', {href: addressOf(trader)}, trader), ' gave ', ...listOf(gave), ' to ',
          partner === undefined ? 'a player' : create('a', {href: addressOf(partner)}, partner), ' for ', ...listOf(got));
    }
  }
}

/**
 * Names the items of one side of a trade. All but coins are links.
 */
function listOf(items) {
  return items.length === 0 ? ['nothing'] : items.flatMap(({id, name, amount}, index) => [
    index > 0 ? ', ' : '', amount === 1 ? '' : `${compact(amount)} `,
    id === COINS ? name : create('a', {href: addressOfItem(id)}, name)]);
}

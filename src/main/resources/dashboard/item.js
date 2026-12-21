import {TimeChart, momentOf} from './chart.js';
import {LiveList, create, setText} from './dom.js';
import {Change, Trade} from './economy.js';
import {compact, number} from './format.js';
import {ItemIcon} from './icons.js';
import {InsightPage} from './insight.js';
import {SpanChoice} from './spans.js';

const REFRESH_SECONDS = 60;

const HOUR_MILLIS = 3_600_000;

/**
 * How the charts divide each span: the minutes that a price stands for, and the hours of a bar of trades. Both divide the
 * span evenly.
 */
const STEPS = {24: {price: 10, volume: 1}, 168: {price: 60, volume: 6}};

/**
 * Finds the price at each step of a chart. It stays the same until the next change, and steps before the first known
 * price are null.
 *
 * @param points Each new price with its `time`, with the oldest first.
 * @param before The price before the first of them.
 * @param since From when on prices are known.
 * @param from When the first step begins, in epoch milliseconds.
 * @param step How long each step takes.
 * @param places How many steps there are.
 */
export function pricesOver(points, before, since, from, step, places) {
  let next = 0;
  let price = before;
  return Array.from({length: places}, (_, place) => {
    const until = from + (place + 1) * step;
    while (next < points.length && points[next].time < until) {
      price = points[next++].price;
    }
    return until <= since ? null : price;
  });
}

/**
 * Sums up the hours of trades in longer steps.
 *
 * @param volume The hours with any trades, each with the `time` it began, and `trades`, `amount`, `sold` and `coins`.
 * @returns {{trades: number, amount: number, sold: number, coins: number}[]} One sum for each step.
 */
export function volumeOver(volume, from, step, places) {
  const sums = Array.from({length: places}, () => ({trades: 0, amount: 0, sold: 0, coins: 0}));
  for (const hour of volume) {
    const sum = sums[Math.floor((hour.time - from) / step)];
    if (sum) {
      Object.keys(sum).forEach(name => sum[name] += hour[name]);
    }
  }
  return sums;
}

/**
 * What one item costs, how its price moves and how much of it is traded.
 */
export class ItemPage extends InsightPage {

  #id = '';

  #span = new SpanChoice(this.find('#item-spans'), () => {
    this.refresh();
    this.load();
  });

  #icon = new ItemIcon();

  #body = this.find('#item-body');

  #prices = new TimeChart(this.find('#item-prices'));

  #volume = new TimeChart(this.find('#item-volume'));

  #latest = new LiveList(this.find('#item-trades'), ({time, trader}) => `${time} ${trader}`, () => new Trade());

  /**
   * The changes since an hour, a day and a week ago.
   */
  #changes = ['hour', 'day', 'week'].map(name => {
    const change = new Change();
    const from = create('span', {className: 'soft'});
    this.find(`#item-${name}`).append(change.element, from);
    return {change, from, read: answer => answer[`${name}Ago`]};
  });

  constructor(signedOut) {
    super('item', REFRESH_SECONDS, signedOut);
    this.find('#item-icon').append(this.#icon.element);
  }

  get route() {
    return `/api/economy/items/${encodeURIComponent(this.#id)}?hours=${this.#span.hours}`;
  }

  get state() {
    return {id: this.#id, hours: this.#span.asked};
  }

  set state({id = '', hours}) {
    const changed = id !== this.#id;
    if (!changed && (hours === undefined ? this.#span.asked === undefined : hours === this.#span.hours)) {
      return;
    }
    if (changed) {
      this.#id = id;
      this.answer = undefined;
      this.#body.hidden = true;
      this.#icon.show(undefined);
      setText(this.find('#item-name'), 'Item');
    }
    this.#span.hours = hours;
    this.load();
  }

  render() {
    const {answer} = this;
    const {time, hours, id, name, price, before, low, high, pricesSince, points, trades, amount, value, volume, latest} =
        answer;
    this.#body.hidden = false;
    this.#icon.show({id, amount: 1});
    setText(this.find('#item-name'), name);
    setText(this.find('#item-price'), `${number(price)} gp`);
    setText(this.find('#item-trend'), `${trendOf(price, before)} over ${hours === 24 ? '24 hours' : '7 days'}`);
    for (const {change, from, read} of this.#changes) {
      const past = read(answer);
      change.update({price, before: past});
      setText(from, past === undefined ? 'Not known yet' : `from ${number(past)}`);
    }
    const span = hours === 24 ? '24 hours' : '7 days';
    setText(this.find('#item-range'), `${number(low)} to ${number(high)}`);
    setText(this.find('#item-range-note'), `in ${span}`);
    setText(this.find('#item-traded'), number(amount));
    setText(this.find('#item-traded-note'), `in ${number(trades)} ${trades === 1 ? 'trade' : 'trades'}, worth ${compact(value)}`);
    const sold = volume.reduce((sum, hour) => sum + hour.sold, 0);
    const coins = volume.reduce((sum, hour) => sum + hour.coins, 0);
    setText(this.find('#item-paid'), sold === 0 ? 'None sold' : `${number(Math.round(coins / sold))} gp`);
    setText(this.find('#item-paid-note'), sold === 0 ? 'for coins alone' : `each, for ${number(sold)} sold for coins alone`);

    const steps = STEPS[hours];
    const priceStep = steps.price * 60_000;
    const volumeStep = steps.volume * HOUR_MILLIS;
    // Both charts end with the hour that has begun, and have one more bar than the span, which starts within an hour.
    const until = (Math.floor(time / HOUR_MILLIS) + 1) * HOUR_MILLIS;
    const from = until - hours * HOUR_MILLIS - volumeStep;
    const pricePlaces = (until - from) / priceStep;
    // Nothing is known about the steps after the one that is running.
    const known = Math.floor((time - from) / priceStep) + 1;
    const guide = pricesOver(points, before, pricesSince, from, priceStep, pricePlaces)
        .map((price, place) => place < known ? price : null);
    const paid = Array(pricePlaces).fill(null);
    for (const {time, sold, coins} of volume) {
      const place = Math.floor((time + HOUR_MILLIS / 2 - from) / priceStep);
      if (sold > 0 && place >= 0 && place < pricePlaces) {
        paid[Math.min(place, known - 1)] = Math.round(coins / sold);
      }
    }
    this.#prices.show({
      name: `Price of ${name}`,
      from,
      seconds: priceStep / 1000,
      places: pricePlaces,
      series: [
        {name: 'Paid on average in an hour', color: '#f2a600', dotted: true, values: paid},
        {name: 'Guide price', color: '#338ced', values: guide},
      ],
      fitted: true,
      text: value => `${number(value)} gp`,
      scale: value => value < 100_000 ? number(value) : compact(value),
    });
    setText(this.find('#item-prices-note'), `Guide prices are known since ${momentOf(pricesSince)}.`);

    const volumePlaces = (until - from) / volumeStep;
    const sums = volumeOver(volume, from, volumeStep, volumePlaces);
    this.#volume.show({
      name: `Traded quantity of ${name}`,
      from,
      seconds: volumeStep / 1000,
      places: volumePlaces,
      series: [{
        name: 'Quantity',
        color: '#338ced',
        values: sums.map(({amount}, place) => from + place * volumeStep > time ? null : amount),
        more: place => [`in ${number(sums[place].trades)} ${sums[place].trades === 1 ? 'trade' : 'trades'}`],
      }],
      bars: true,
      text: number,
      scale: compact,
    });
    setText(this.find('#item-volume-note'), `Each bar is ${steps.volume === 1 ? 'an hour' : `${steps.volume} hours`}. `
        + 'Only trades with a bot are recorded, and purchases in shops do not count.');

    this.#latest.show(latest, time);
    this.find('#item-no-trades').hidden = latest.length > 0;
  }
}

/**
 * Says in a word where a price is going. Changes below one percent are none.
 */
export function trendOf(price, before) {
  const change = (price - before) / before;
  return Math.abs(change) < 0.01 ? 'Steady' : change > 0 ? 'Rising' : 'Falling';
}

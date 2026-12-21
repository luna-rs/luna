import {create, setText, textList} from './dom.js';
import {duration, memory, number} from './format.js';
import {Trend} from './trend.js';

/**
 * How long a tick of the game may take. When one takes longer, everything in the game waits for it.
 */
const TICK_MILLIS = 600;

/**
 * The share of a limit from which on a value is close to it.
 */
const CLOSE = 0.9;

const HOUR_SECONDS = 3600;

const MINUTE_SECONDS = 60;

/**
 * How the server and its world are doing: how busy it is now and was in the last hour, and the numbers of the world. No
 * filter applies to it.
 */
export class Overview {

  #cpu = new Gauge();

  #memory = new Gauge();

  #tick = new Gauge();

  #world;

  /**
   * When the load that the gauges show was measured, or undefined if it never was. Null before the first update.
   */
  #measured = null;

  /**
   * @param parent The element that gets the gauges, before what it holds.
   * @param world The list element for the numbers of the world.
   */
  constructor(parent, world) {
    parent.prepend(this.#cpu.element, this.#memory.element, this.#tick.element);
    this.#world = textList(world, fact => fact.name, {name: fact => fact.name, value: fact => fact.value});
  }

  /**
   * @param fleet The last update.
   */
  show({time, server}) {
    const {onlineSince, players, bots, botTarget, botAccounts, botExperience, playerExperience, load} = server;
    this.#world.show([
      {name: 'Players online', value: number(players)},
      {name: 'Bots online', value: number(bots) + (botTarget > 0 ? ` of ${number(botTarget)}` : '')},
      {name: 'Player XP rate', value: `${number(playerExperience)}\u00d7`},
      {name: 'Bot XP rate', value: `${number(botExperience)}\u00d7`},
      {name: 'Uptime', value: duration(time - onlineSince)},
      {name: 'Bot accounts', value: number(botAccounts)},
    ]);
    // Several updates repeat the same measurement.
    if (load.time !== this.#measured) {
      this.#measured = load.time;
      this.#showLoad(load);
    }
  }

  #showLoad(load) {
    const {cores, container, memoryLimit, heap, heapLimit, slowestTick} = load;
    const cpuNow = load.cpu.at(-1);
    this.#cpu.show(load, {
      name: 'CPU',
      values: load.cpu,
      limit: cores,
      text: index => load.cpu[index].toFixed(2),
      scale: top => top === 1 ? '1 core' : `${number(top)} cores`,
      limitText: cores === 1 ? '1 core' : `${number(cores)} cores`,
      note: `${share(cpuNow, cores)} used`,
      strained: cpuNow >= CLOSE * cores,
    });
    const memoryNow = load.memory.at(-1);
    this.#memory.show(load, {
      name: container ? 'Memory' : 'Java heap',
      values: load.memory,
      limit: memoryLimit,
      // The space that is left is what counts here.
      whole: true,
      scale: memory,
      text: index => memory(load.memory[index]),
      limitText: memory(memoryLimit),
      note: `${share(memoryNow, memoryLimit)} used`
          + (container ? `, Java heap ${memory(heap)} of ${memory(heapLimit)}` : ''),
      // The heap alone fills up and is emptied all the time.
      strained: container && memoryNow >= CLOSE * memoryLimit,
    });
    this.#tick.show(load, {
      name: 'Game tick',
      values: load.tick,
      peaks: slowestTick,
      scale: top => `${number(top)} ms`,
      more: index => `slowest ${number(slowestTick[index])} ms`,
      limit: TICK_MILLIS,
      text: index => `${number(load.tick[index])} ms`,
      limitText: `${TICK_MILLIS} ms`,
      note: `Slowest in the last hour ${number(Math.max(...slowestTick))} ms`,
      strained: Math.max(...slowestTick.slice(-MINUTE_SECONDS / load.seconds)) > TICK_MILLIS,
    });
  }
}

/**
 * One value with its limit, a note, and its last hour.
 */
class Gauge {

  #name = create('span');

  #value = create('span', {className: 'value'});

  #limit = create('span', {className: 'soft'});

  #note = create('p', {className: 'gauge-note'});

  #trend = new Trend();

  element = create('section', {className: 'panel gauge'},
      create('h3', {}, this.#name, create('span', {className: 'figure'}, 'Last hour')),
      create('p', {}, this.#value, ' ', this.#limit), this.#trend.element, this.#note);

  /**
   * @param load When and how often the values were measured.
   * @param name What the value is.
   * @param values Its measurements, with the oldest first, and null where there is none.
   * @param limit The most that it should be.
   * @param trend What else {@link Trend} needs to draw them: `scale`, and `peaks`, `whole` and `more` if there are any.
   * @param text Writes the measurement with an index.
   * @param limitText Stands for the limit.
   * @param note What else to say about the last measurement.
   * @param strained Whether the value is too close to its limit.
   */
  show({time, seconds}, {name, values, limit, text, limitText, note, strained, ...trend}) {
    const measured = values.length > 0;
    const last = values.length - 1;
    setText(this.#name, name);
    setText(this.#value, measured && values[last] !== null ? text(last) : '\u2013');
    setText(this.#limit, `of ${limitText}`);
    setText(this.#note, measured ? note : `Measured every ${seconds} seconds`);
    this.element.classList.toggle('strained', measured && strained);
    this.#trend.show({
      ...trend,
      name,
      values,
      limit,
      places: HOUR_SECONDS / seconds,
      text,
      timeOf: index => time - (last - index) * seconds * 1000,
    });
  }
}

function share(value, limit) {
  return `${Math.round(100 * value / limit)}%`;
}

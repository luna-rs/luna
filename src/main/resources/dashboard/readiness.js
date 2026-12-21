import {addressOf, create, setText} from './dom.js';
import {number} from './format.js';
import {ask} from './insight.js';

/**
 * How many bots have the levels for each boss, and which level keeps the others away. It asks the server each time the
 * page is opened.
 */
export class BossReadiness {

  #list;

  #note;

  #trips = [];

  /**
   * The trips that have a card now.
   */
  #shown = [];

  #fighters = 0;

  constructor(list, note) {
    this.#list = list;
    this.#note = note;
  }

  async load() {
    const {answer, problem} = await ask('/api/boss-readiness');
    if (answer === undefined) {
      setText(this.#note, `${problem} Open the page again to retry.`);
      return;
    }
    const {bots, skillers, trips} = answer;
    setText(this.#note, `Levels only, of ${number(bots - skillers)} bots that fight. `
        + `${number(skillers)} more are skillers and never go. Gear, food and other supplies come on top.`);
    this.#trips = trips;
    this.#fighters = bots - skillers;
    this.show();
  }

  /**
   * @param accepts Tells by the name of a boss whether to show it. Without it, the last choice stays.
   */
  show(accepts = this.#accepts) {
    this.#accepts = accepts;
    const trips = this.#trips.filter(({boss}) => accepts(boss));
    // The page calls this with every update, and new cards would take the focus and the selection away.
    if (trips.length !== this.#shown.length || trips.some((trip, index) => trip !== this.#shown[index])) {
      this.#shown = trips;
      this.#list.replaceChildren(...trips.map(trip => cardOf(trip, this.#fighters)));
    }
  }

  /**
   * Counts the bots that have the levels for a boss, in a group if bots go in groups. Undefined if bots do not go there or
   * nothing is known yet.
   */
  readyFor(accepts) {
    const ready = this.#trips.filter(({boss}) => accepts(boss)).map(trip => trip.ready);
    return ready.length === 0 ? undefined : Math.max(...ready);
  }

  #accepts = () => true;
}

function cardOf({boss, group, ready, floors, closest}, fighters) {
  const worst = floors.reduce((a, b) => b.met < a.met ? b : a);
  return create('li', {className: 'panel'},
      create('h3', {}, create('span', {}, boss), create('span', {className: 'soft'}, group ? 'in a group' : 'alone'),
          create('span', {className: 'figure'}, `${number(ready)} ready`)),
      create('ul', {className: 'meters floors'}, ...floors.map(({stat, level, met, missing}) => {
        const hint = `${number(met)} of ${number(fighters)} bots have ${stat} ${level}\n`
            + `${number(missing)} ${missing === 1 ? 'bot lacks' : 'bots lack'} nothing else`;
        const element = create('li', {title: hint}, create('span', {className: 'name'}, `${stat} ${level}`),
            create('progress', {max: Math.max(1, fighters), value: met, ariaLabel: `${stat} ${level}`}),
            create('span', {className: 'value'}, number(met)));
        return element;
      })),
      create('p', {className: 'soft'}, ready === fighters ? 'Every bot is ready.'
          : floors.every(({met}) => met === 0) ? 'No bot has any of these levels.'
              : `Fewest bots have ${worst.stat} ${worst.level}.`),
      ...closest.length === 0 ? [] : [create('p', {}, 'Closest: ', ...closest.flatMap(({bot, levels}, index) => [
        ...index > 0 ? [', '] : [], create('a', {href: addressOf(bot)}, bot),
        ` (${number(levels)} ${levels === 1 ? 'level' : 'levels'})`]))]);
}

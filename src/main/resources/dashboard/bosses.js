import {LiveList, addressOf, create, setText} from './dom.js';
import {number} from './format.js';

/**
 * How often bots have killed each boss, with the best killers of each. Bots that are offline count as well.
 */
export class BossBoard {

  #bosses;

  #none;

  /**
   * @param list The list element for the bosses.
   * @param none What is shown while there are none.
   */
  constructor(list, none) {
    this.#bosses = new LiveList(list, ({boss}) => boss.name, () => new Boss());
    this.#none = none;
  }

  /**
   * @param bosses The bosses of the fleet, in the order to show them in.
   * @param online Every online bot by username. Only they have a page.
   */
  show(bosses, online) {
    this.#none.hidden = bosses.length > 0;
    this.#bosses.show(bosses.map(boss => ({boss, online})));
  }
}

/**
 * One boss and its best killers.
 */
class Boss {

  #name = create('span');

  #kills = create('span', {className: 'figure'});

  #bots = create('p', {className: 'soft'});

  #best = create('ol', {className: 'rows'});

  #killers = new LiveList(this.#best, ({bot}) => bot, () => new Killer());

  element = create('li', {className: 'panel'}, create('h3', {}, this.#name, this.#kills), this.#best, this.#bots);

  update({boss: {name, kills, bots, best}, online}) {
    setText(this.#name, name);
    setText(this.#kills, `${number(kills)} ${kills === 1 ? 'kill' : 'kills'}`);
    this.#killers.show(best.map((killer, index) => ({...killer, rank: index + 1, online: online.has(killer.bot)})));
    const others = bots - best.length;
    setText(this.#bots, others > 0 ? `and ${number(others)} more ${others === 1 ? 'bot' : 'bots'}` : '');
  }
}

/**
 * One of the best killers. The name is a link while the bot is online, because there is no page about it otherwise.
 */
class Killer {

  #rank = create('span', {className: 'rank'});

  #name = create('span', {className: 'name'});

  #link = create('a');

  #offline = create('span', {className: 'badge'}, 'Offline');

  #kills = create('span', {className: 'kills'});

  element = create('li', {}, this.#rank, this.#name, this.#offline, this.#kills);

  update({bot, kills, rank, online}) {
    setText(this.#rank, String(rank));
    if (online) {
      setText(this.#link, bot);
      this.#link.href = addressOf(bot);
      if (this.#link.parentElement !== this.#name) {
        this.#name.replaceChildren(this.#link);
      }
    } else {
      setText(this.#name, bot);
      if (this.#link.parentElement === this.#name) {
        this.#name.replaceChildren(bot);
      }
    }
    this.#offline.hidden = online;
    setText(this.#kills, number(kills));
  }
}

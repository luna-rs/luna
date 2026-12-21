import {Choices} from './choices.js';
import {LiveList, addressOf, create, label, setText} from './dom.js';
import {ago, compact, number} from './format.js';
import {Bars, Grid} from './grid.js';
import {SkillIcon} from './icons.js';
import {InsightPage} from './insight.js';
import {BANDS, byPersonality, combatBands, leaders, levelBands, totalOf} from './people.js';

const REFRESH_SECONDS = 60;

const MOST_LEADERS = 20;

/**
 * What bots can be ranked by besides a skill.
 */
const BOARDS = [
  {name: 'total', title: 'Total level', value: totalOf},
  {name: 'combat', title: 'Combat level', value: bot => bot.combatLevel},
  {name: 'wealth', title: 'Wealth', value: bot => bot.wealth, text: compact},
];

/**
 * Every bot of the world, those that are offline included: their levels, who leads, and how personalities differ.
 */
export class PopulationPage extends InsightPage {

  #personality = '';

  #presence = 'all';

  #board = 'total';

  #presences;

  #select = this.find('#population-personality');

  #boardSelect = this.find('#leader-board');

  #summary = this.find('#population-summary');

  #heatmap = this.find('#levels-heatmap');

  /**
   * The cells of the heatmap by skill, made with the first answer.
   */
  #cells;

  #combat = new Bars(this.find('#combat-bars'));

  #leaders = new LiveList(this.find('#leaders'), ({bot}) => bot.username, () => new Leader());

  #personalities = new Grid(this.find('#personalities'), ({personality}) => personality, [
    {title: 'Personality', make: () => new Chooser(personality => this.#choosePersonality(personality))},
    {title: 'Bots', number: true, text: ({bots}) => number(bots)},
    {title: 'Online', number: true, text: ({online}) => number(online)},
    {title: 'Average combat', number: true, text: ({combat}) => combat.toFixed(1)},
    {title: 'Average total', number: true, text: ({total}) => number(Math.round(total))},
    {title: 'Median wealth', number: true, text: ({wealth}) => compact(wealth)},
  ], 'There are no bots.');

  constructor(signedOut) {
    super('population', REFRESH_SECONDS, signedOut);
    this.#presences = new Choices(this.find('#population-presence'),
        [{name: 'all', title: 'All bots'}, {name: 'online', title: 'Online'}, {name: 'offline', title: 'Offline'}],
        presence => {
          this.#presence = presence;
          this.refresh();
        });
    this.#select.addEventListener('change', () => {
      this.#personality = this.#select.value;
      this.refresh();
    });
    this.#boardSelect.addEventListener('change', () => this.#chooseBoard(this.#boardSelect.value));
  }

  get route() {
    return '/api/population';
  }

  get state() {
    return {
      personality: this.#personality,
      bots: this.#presence === 'all' ? undefined : this.#presence,
      board: this.#board === 'total' ? undefined : this.#board,
    };
  }

  set state({personality = '', bots = 'all', board = 'total'}) {
    this.#personality = personality;
    this.#presence = ['online', 'offline'].includes(bots) ? bots : 'all';
    this.#board = board;
  }

  #choosePersonality(personality) {
    this.#personality = personality === this.#personality ? '' : personality;
    this.refresh();
  }

  #chooseBoard(board) {
    this.#board = board;
    this.refresh();
  }

  render() {
    const {bots, skills, time} = this.answer;
    if (this.#cells === undefined) {
      this.#makeSkills(skills);
    }
    const present = bots.filter(({online}) => this.#presence === 'all' || online === (this.#presence === 'online'));
    const personalities = byPersonality(present);
    this.#showOptions(bots);
    const shown = present.filter(({personality}) => this.#personality === '' || personality === this.#personality);
    const online = bots.filter(bot => bot.online).length;
    this.#presences.show(this.#presence, new Map([['all', bots.length], ['online', online],
      ['offline', bots.length - online]]));
    setText(this.#summary, shown.length === bots.length ? `${number(bots.length)} bots`
        : `${number(shown.length)} of ${number(bots.length)} bots`);
    this.#showLevels(shown);
    this.#combat.show(combatBands(shown).map(({from, until, count}) => ({
      name: `${from}\u2013${until}`,
      count,
      hint: `Combat level ${from} to ${until}\n${botsOf(count, shown)}`,
    })));
    const board = BOARDS.find(({name}) => name === this.#board)
        ?? {name: this.#board, value: ({levels}) => levels[skills.indexOf(this.#board)] ?? 0};
    this.#boardSelect.value = board.name;
    this.#leaders.show(leaders(shown, board.value, MOST_LEADERS).map(leader =>
        ({...leader, text: (board.text ?? number)(leader.value)})), time);
    this.#personalities.show(personalities.map(group => ({...group, chosen: group.personality === this.#personality})));
  }

  #showOptions(bots) {
    const names = new Set(bots.map(({personality}) => personality));
    if (this.#personality !== '') {
      names.add(this.#personality);
    }
    // More of them turn up while the server is still reading the saves.
    if (this.#select.options.length !== names.size + 1 || [...this.#select.options].slice(1).some(({value}) => !names.has(value))) {
      this.#select.replaceChildren(this.#select.options[0],
          ...[...names].sort().map(name => create('option', {value: name}, label(name))));
    }
    this.#select.value = this.#personality;
  }

  #makeSkills(skills) {
    this.#boardSelect.append(...BOARDS.map(({name, title}) => create('option', {value: name}, title)),
        ...skills.map(name => create('option', {value: name}, name)));
    if (!BOARDS.some(({name}) => name === this.#board) && !skills.includes(this.#board)) {
      this.#board = 'total';
    }
    this.#heatmap.append(create('thead', {}, create('tr', {}, create('th', {scope: 'col'}, 'Level'),
        ...BANDS.map(({from, until}) => create('th', {scope: 'col'}, `${from}\u2013${until}`)))));
    this.#cells = skills.map(skill => {
      const icon = new SkillIcon();
      const button = create('button', {type: 'button', title: `Rank bots by ${skill}`}, icon.element, skill);
      button.addEventListener('click', () => this.#chooseBoard(skill));
      const cells = BANDS.map(() => create('td'));
      const row = create('tr', {}, create('th', {scope: 'row'}, button), ...cells);
      return {skill, icon, row, cells};
    });
    this.#heatmap.append(create('tbody', {}, ...this.#cells.map(({row}) => row)));
  }

  /**
   * Shows how many bots are in each band of each skill. The color follows the square root of the share, because most bots
   * are in the lowest bands and the others would all look empty.
   */
  #showLevels(bots) {
    this.#cells.forEach(({skill, icon, row, cells}, place) => {
      icon.show(skill);
      row.classList.toggle('chosen', this.#board === skill);
      levelBands(bots, place).forEach((count, band) => {
        const cell = cells[band];
        const {from, until} = BANDS[band];
        setText(cell, count === 0 ? '' : number(count));
        cell.style.setProperty('--share', `${Math.round(75 * Math.sqrt(count / Math.max(1, bots.length)))}%`);
        cell.dataset.hint = `${skill} ${from} to ${until}\n${botsOf(count, bots)}`;
      });
    });
  }
}

function botsOf(count, bots) {
  const share = bots.length === 0 ? 0 : 100 * count / bots.length;
  return `${number(count)} ${count === 1 ? 'bot' : 'bots'}, ${share.toFixed(1)}%`;
}

/**
 * The name of a personality, which filters by it.
 */
class Chooser {

  #name;

  element = create('button', {type: 'button', className: 'plain'});

  constructor(choose) {
    this.element.addEventListener('click', () => choose(this.#name));
  }

  update({personality, chosen}) {
    this.#name = personality;
    setText(this.element, label(personality));
    this.element.ariaPressed = String(chosen);
  }
}

/**
 * One of the best bots.
 */
class Leader {

  #rank = create('span', {className: 'rank'});

  #link = create('a', {className: 'name'});

  #offline = create('span', {className: 'soft'});

  #value = create('span', {className: 'kills'});

  element = create('li', {}, this.#rank, this.#link, this.#offline, this.#value);

  update({bot: {username, online, seen}, rank, text}, time) {
    setText(this.#rank, String(rank));
    setText(this.#link, username);
    this.#link.href = addressOf(username);
    setText(this.#offline, online ? '' : seen === undefined ? 'offline' : `seen ${ago(time - seen)}`);
    setText(this.#value, text);
  }
}

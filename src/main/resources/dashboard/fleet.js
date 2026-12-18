import {keepPlace, label, setText} from './dom.js';
import {Facet} from './facet.js';
import {FleetStream} from './stream.js';
import {BotTable} from './table.js';

/**
 * How old the last update may be before the page warns about it.
 */
const LATE_MILLIS = 5000;

/**
 * The server's BotActivity values. They are always listed, so that one no bot is doing shows up with a 0. Bots also have
 * activities outside of these, such as FOOD_MARKET, which are listed while a bot is doing them.
 */
const ACTIVITIES = [
  'TRAINING_SKILLS', 'TRAINING_COMBAT', 'PROFIT_SKILLS', 'PROFIT_COMBAT', 'GENERAL_PROFIT', 'PKING', 'MERCHANTING',
  'SOCIALIZING', 'MINIGAMES', 'GENERAL_ACTIVITIES', 'GENERAL_PRODUCTION',
];

const page = document.getElementById('fleet');
const bots = document.getElementById('bots');
const search = document.getElementById('search');
const clearFilters = document.getElementById('clear-filters');
const summary = document.getElementById('summary');
const noBots = document.getElementById('no-bots');
const warning = document.getElementById('warning');
const lastUpdate = document.getElementById('last-update');

/**
 * The page with every online bot. It is live while it is shown.
 */
export class FleetPage {

  #table = new BotTable(bots.querySelector('table'), () => this.#render());

  #facets = [
    this.#facet('activity', {all: 'All activities', none: 'No activity', name: label}, ACTIVITIES),
    this.#facet('zone', {all: 'All zones', none: 'No zone', name: label}),
    this.#facet('script', {all: 'All scripts', none: 'No script', name: String}),
  ];

  #stream;

  /**
   * When the page was shown, in epoch milliseconds.
   */
  #shown;

  /**
   * When the last update arrived, in epoch milliseconds.
   */
  #updated;

  /**
   * What is wrong with the stream, or an empty string.
   */
  #problem = '';

  #clock;

  #scroll = {left: 0, top: 0};

  /**
   * @param signedOut Called when the session has ended.
   */
  constructor(signedOut) {
    this.#stream = new FleetStream({
      opened: () => this.#report(''),
      fleet: fleet => this.#update(fleet),
      lost: () => this.#report('Connection lost. Reconnecting.'),
      refused: () => this.#report('The server refused the live stream. Too many dashboards may be open.'),
      signedOut,
    });
    search.addEventListener('input', () => this.#render());
    clearFilters.addEventListener('click', () => {
      search.value = '';
      this.#facets.forEach(facet => facet.clear());
      this.#render();
    });
  }

  show() {
    if (!page.hidden) {
      return;
    }
    page.hidden = false;
    bots.scrollTo(this.#scroll);
    this.#shown = Date.now();
    this.#report('');
    this.#clock = setInterval(() => this.#showAge(), 500);
    this.#stream.open();
  }

  hide() {
    if (page.hidden) {
      return;
    }
    this.#stream.close();
    clearInterval(this.#clock);
    this.#scroll = {left: bots.scrollLeft, top: bots.scrollTop};
    page.hidden = true;
  }

  #facet(property, texts, always) {
    return new Facet(property, {texts, always, changed: () => this.#render()});
  }

  #update(fleet) {
    keepPlace(() => {
      this.#table.update(fleet.bots);
      this.#fill(true);
    });
    this.#updated = Date.now();
    this.#report('');
  }

  #render() {
    keepPlace(() => this.#fill(false));
  }

  /**
   * Shows the bots that the filters let through, and the counts.
   *
   * @param live Whether this follows an update from the stream.
   */
  #fill(live) {
    const words = search.value.toLowerCase().split(/\s+/).filter(word => word !== '');
    const rows = this.#table.rows;
    const shown = [];
    const counts = this.#facets.map(() => new Map());
    for (const row of rows) {
      if (!words.every(word => row.searchText.includes(word))) {
        continue;
      }
      const refusing = this.#facets.filter(facet => !facet.accepts(row.bot));
      if (refusing.length === 0) {
        shown.push(row);
      }
      // A facet also counts what only its own filter hides, so that its list still offers the other values.
      this.#facets.forEach((facet, index) => {
        if (refusing.every(other => other === facet)) {
          const value = facet.valueOf(row.bot);
          counts[index].set(value, (counts[index].get(value) ?? 0) + 1);
        }
      });
    }
    this.#table.show(shown);
    this.#facets.forEach((facet, index) =>
        facet.show(rows.map(row => facet.valueOf(row.bot)), counts[index], live));
    const filtered = words.length > 0 || this.#facets.some(facet => facet.active);
    clearFilters.disabled = !filtered;
    setText(summary, `${rows.length} online${filtered ? `, ${shown.length} shown` : ''}`);
    setText(noBots, rows.length === 0 ? 'No bots are online.' : 'No online bot matches the filters.');
    noBots.hidden = shown.length > 0;
  }

  #report(problem) {
    this.#problem = problem;
    this.#showAge();
  }

  #showAge() {
    const now = Date.now();
    const late = now - Math.max(this.#updated ?? 0, this.#shown) > LATE_MILLIS;
    if (this.#updated === undefined) {
      setText(lastUpdate, 'Waiting for the first update');
    } else {
      const time = new Date(this.#updated).toLocaleTimeString();
      const age = late ? ` (${Math.floor((now - this.#updated) / 1000)} s ago)` : '';
      setText(lastUpdate, `Last update ${time}${age}`);
    }
    setText(warning, `${this.#problem} ${late ? 'No update for more than 5 seconds.' : ''}`.trim());
  }
}

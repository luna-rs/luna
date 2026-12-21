import {readAddress, writeAddress} from './address.js';
import {atlas, bandOf} from './atlas.js';
import {ActivityBar} from './bar.js';
import {BossBoard} from './bosses.js';
import {keepPlace, label, setText} from './dom.js';
import {Facet, FacetSelect} from './facet.js';
import {Feed} from './feed.js';
import {loadIcons} from './icons.js';
import {BotMap} from './map.js';
import {Overview} from './overview.js';
import {BossReadiness} from './readiness.js';
import {UpdateStatus} from './status.js';
import {LiveStream} from './stream.js';
import {BotTable} from './table.js';

const page = document.getElementById('fleet');
const toolbar = page.querySelector('.toolbar');
const table = document.querySelector('#bots table');
const search = document.getElementById('search');
const clearFilters = document.getElementById('clear-filters');
const summary = document.getElementById('summary');
const noBots = document.getElementById('no-bots');

/**
 * The elements that scroll. The table only does so by itself in a narrow window.
 */
const SCROLLERS = [page, document.getElementById('bots')];

/**
 * The ways to look at the fleet, and the parts of the page that each shows.
 */
const VIEWS = {
  home: ['filters', 'overview', 'feed', 'activities', 'list'],
  map: ['filters', 'activities', 'map'],
  bosses: ['bosses'],
};

/**
 * The page with the server's overview and every online bot in a feed and a table, with the map of the bots, and with the
 * bosses that they killed. One stream feeds all of them, and one set of filters whatever is about single bots. It is live
 * while it is shown.
 *
 * The address holds the filters, the order of the table and the place on the map, so that a link or a reload brings them
 * back.
 */
export class FleetPage {

  /**
   * Every online bot by username.
   */
  #online = new Map();

  /**
   * The last update, or undefined before the first.
   */
  #fleet;

  #view = 'home';

  /**
   * Whether the next update is the first since the page was opened, so that its changes are not what just happened.
   */
  #opened = true;

  /**
   * Where the {@link SCROLLERS} were in each view when somebody left it.
   */
  #scrolls = {};

  #activity = new Facet('activity', () => this.#render());

  #zone = new Facet('zone', () => this.#render());

  #script = new Facet('script', () => this.#render());

  #facets = [this.#activity, this.#zone, this.#script];

  #bar = new ActivityBar(this.#activity, document.getElementById('activity-bar'),
      document.getElementById('activity-counts'));

  #zones = new FacetSelect(this.#zone, document.getElementById('zone'),
      {all: 'All zones', none: 'No zone', name: label});

  #scripts = new FacetSelect(this.#script, document.getElementById('script'),
      {all: 'All scripts', none: 'No script', name: String});

  #overview = new Overview(document.getElementById('overview'), document.getElementById('world'));

  #map = new BotMap(() => this.#remember());

  #table = new BotTable(table, () => this.#render());

  #feed = new Feed(document.getElementById('feed-entries'), document.getElementById('feed-kinds'),
      () => this.#render());

  #bosses = new BossBoard(document.getElementById('boss-list'), document.getElementById('no-bosses'));

  #readiness = new BossReadiness(document.getElementById('boss-readiness'), document.getElementById('readiness-note'));

  #status = new UpdateStatus(document.getElementById('warning'), document.getElementById('last-update'));

  #stream;

  /**
   * @param signedOut Called when the session has ended.
   */
  constructor(signedOut) {
    this.#stream = new LiveStream('/api/stream', {fleet: fleet => this.#update(fleet)},
        {...this.#status.listener, signedOut});
    search.addEventListener('input', () => this.#render());
    clearFilters.addEventListener('click', () => {
      search.value = '';
      this.#facets.forEach(facet => facet.set(''));
      this.#render();
    });
    // The titles of the table stay right below the toolbar, which grows when its parts take another line.
    new ResizeObserver(() => page.style.setProperty('--toolbar', `${toolbar.offsetHeight}px`)).observe(toolbar);
  }

  /**
   * @param view The name of one of {@link VIEWS}.
   * @param asked What the address asks for. If that is nothing, all stays as it was.
   */
  show(view, asked) {
    const opening = page.hidden;
    if (opening) {
      atlas.refresh();
    } else {
      if (view === this.#view) {
        this.#recall(asked);
        this.#render();
        return;
      }
      this.#leave();
    }
    this.#view = view;
    page.dataset.view = view;
    if (view === 'bosses') {
      this.#readiness.load();
    }
    for (const part of new Set(Object.values(VIEWS).flat())) {
      document.getElementById(part).hidden = !this.#shows(part);
    }
    page.hidden = false;
    this.#recall(asked);
    this.#render();
    SCROLLERS.forEach((scroller, index) => scroller.scrollTo(this.#scrolls[view]?.[index] ?? {left: 0, top: 0}));
    if (opening) {
      this.#opened = true;
      this.#status.start();
      this.#stream.open();
      this.#showIcons(true);
    }
  }

  hide() {
    if (page.hidden) {
      return;
    }
    this.#stream.close();
    this.#status.stop();
    this.#leave();
    page.hidden = true;
  }

  #leave() {
    this.#scrolls[this.#view] = SCROLLERS.map(({scrollLeft: left, scrollTop: top}) => ({left, top}));
    this.#map.leave();
  }

  #shows(part) {
    return VIEWS[this.#view].includes(part);
  }

  #update(fleet) {
    const online = new Map();
    for (const bot of fleet.bots) {
      const state = this.#online.get(bot.username) ?? new OnlineBot();
      state.update(bot);
      online.set(bot.username, state);
    }
    this.#online = online;
    this.#fleet = fleet;
    this.#feed.take(fleet, online);
    keepPlace(() => this.#fill(!this.#opened));
    this.#opened = false;
    this.#status.updated();
    this.#showIcons(false);
  }

  #render() {
    keepPlace(() => this.#fill(false));
    this.#remember();
  }

  /**
   * Takes over what the address asks for.
   */
  #recall(asked) {
    if (asked.size === 0 || !this.#shows('filters')) {
      return;
    }
    search.value = asked.get('search') ?? '';
    this.#facets.forEach(facet => facet.set(asked.get(facet.property) ?? ''));
    if (this.#shows('list')) {
      this.#table.order = asked.get('sort') ?? '';
    }
    if (this.#shows('map')) {
      this.#map.state = Object.fromEntries(asked);
    }
  }

  /**
   * Puts what the page shows into the address, in place of what was there.
   */
  #remember() {
    if (page.hidden) {
      return;
    }
    const state = {};
    if (this.#shows('filters')) {
      state.search = search.value.trim();
      this.#facets.forEach(facet => state[facet.property] = facet.chosen);
    }
    if (this.#shows('list') && this.#table.order !== 'username') {
      state.sort = this.#table.order;
    }
    if (this.#shows('map')) {
      Object.assign(state, this.#map.state);
    }
    const address = writeAddress(this.#view, state);
    // The address changes a moment before the page does, and then it is not for this view.
    if (address !== location.hash && readAddress(location.hash).view === this.#view) {
      history.replaceState(history.state, '', address);
    }
  }

  /**
   * Adds the icons to the feed, once it is known how to ask for them.
   *
   * @param again As for {@link loadIcons}.
   */
  async #showIcons(again) {
    if (await loadIcons(again)) {
      this.#render();
    }
  }

  /**
   * Shows the bots that the filters let through, and the counts.
   *
   * @param live Whether this follows on from the last update of the stream.
   */
  #fill(live) {
    const words = search.value.toLowerCase().split(/\s+/).filter(word => word !== '');
    const found = ({searchText}) => words.every(word => searchText.includes(word));
    const filtered = words.length > 0 || this.#facets.some(facet => facet.active);
    const online = [...this.#online.values()];
    const shown = [];
    const counts = new Map(this.#facets.map(facet => [facet, new Map()]));
    for (const state of online) {
      if (!found(state)) {
        continue;
      }
      const refusing = this.#facets.filter(facet => !facet.accepts(state.bot));
      if (refusing.length === 0) {
        shown.push(state);
      }
      // A facet also counts what only its own filter hides, so that it still offers the other values.
      for (const [facet, count] of counts) {
        if (refusing.every(other => other === facet)) {
          const value = facet.valueOf(state.bot);
          count.set(value, (count.get(value) ?? 0) + 1);
        }
      }
    }
    if (this.#shows('overview') && this.#fleet) {
      this.#overview.show(this.#fleet);
    }
    if (this.#shows('list')) {
      this.#table.show(shown, this.#online);
    }
    if (this.#shows('map')) {
      this.#map.show(shown, online);
    }
    if (this.#shows('feed')) {
      const accepts = subject => found(subject) && this.#facets.every(facet => facet.accepts(subject.bot));
      this.#feed.show(accepts, filtered, live);
    }
    if (this.#shows('bosses')) {
      this.#bosses.show(this.#fleet?.bosses ?? [], this.#online);
    }
    this.#bar.show(counts.get(this.#activity));
    this.#zones.show(online.map(({bot}) => this.#zone.valueOf(bot)), counts.get(this.#zone), live);
    this.#scripts.show(online.map(({bot}) => this.#script.valueOf(bot)), counts.get(this.#script), live);
    clearFilters.disabled = !filtered;
    setText(summary, `${online.length} online${filtered && this.#shows('filters') ? `, ${shown.length} shown` : ''}`);
    setText(noBots, online.length === 0 ? 'No bots are online.' : 'No online bot matches the filters.');
    noBots.hidden = shown.length > 0;
  }
}

/**
 * What the page knows about one online bot.
 */
class OnlineBot {

  /**
   * The bot's row in the last fleet.
   */
  bot;

  /**
   * What the search box looks through, in lower case: the server's names as well as their labels.
   */
  searchText;

  /**
   * The part of the world it is in, which is the name of a band.
   */
  band;

  update(bot) {
    const before = this.bot;
    this.bot = bot;
    this.band = bandOf(bot.position);
    if (!before || ['activity', 'script', 'zone', 'subZone'].some(name => before[name] !== bot[name])) {
      const names = [bot.activity, bot.zone, bot.subZone].filter(name => name !== undefined);
      this.searchText = [bot.username, bot.script ?? '', ...names, ...names.map(label)].join('\n').toLowerCase();
    }
  }
}

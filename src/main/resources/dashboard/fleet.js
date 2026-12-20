import {atlas, bandOf} from './atlas.js';
import {ActivityBar} from './bar.js';
import {BossBoard} from './bosses.js';
import {BotCards} from './cards.js';
import {Choices} from './choices.js';
import {keepPlace, label, setText} from './dom.js';
import {Facet, FacetSelect} from './facet.js';
import {Feed} from './feed.js';
import {loadIcons} from './icons.js';
import {BotMap} from './map.js';
import {UpdateStatus} from './status.js';
import {LiveStream} from './stream.js';
import {BotTable} from './table.js';

const page = document.getElementById('fleet');
const cards = document.getElementById('cards');
const table = document.getElementById('bots');
const search = document.getElementById('search');
const clearFilters = document.getElementById('clear-filters');
const summary = document.getElementById('summary');
const noBots = document.getElementById('no-bots');

/**
 * The ways to look at the fleet: the parts of the page that each shows, and the element that scrolls.
 */
const VIEWS = {
  home: {parts: ['filters', 'activities', 'map', 'feed', 'list', 'cards', 'grouping'], scroller: page},
  table: {parts: ['filters', 'activities', 'list', 'bots'], scroller: table},
  map: {parts: ['filters', 'activities', 'map'], scroller: page},
  bosses: {parts: ['bosses'], scroller: page},
};

const GROUPINGS = [{name: 'activity', title: 'By activity'}, {name: 'zone', title: 'By zone'}];

/**
 * The page with every online bot, as cards with a map and a feed, as a table, or as a large map, and with the bosses that
 * bots killed. One stream feeds all of them, and one set of filters all but the bosses. It is live while it is shown.
 */
export class FleetPage {

  /**
   * Every online bot by username.
   */
  #online = new Map();

  /**
   * The bosses of the last update.
   */
  #killed = [];

  #view = 'home';

  /**
   * Whether the next update is the first since the page was opened, so that its changes are not what just happened.
   */
  #opened = true;

  /**
   * Where each view was scrolled to when somebody left it.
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

  #map = new BotMap(usernames => this.#cards.highlight(usernames));

  #cards = new BotCards(cards, username => this.#map.highlight(username));

  #groupings = new Choices(document.getElementById('grouping'), GROUPINGS, grouping => {
    this.#cards.grouping = grouping;
    this.#render();
  });

  #feed = new Feed(document.getElementById('feed-entries'), document.getElementById('feed-kinds'),
      () => this.#render());

  #table = new BotTable(table.querySelector('table'), () => this.#render());

  #bosses = new BossBoard(document.getElementById('boss-list'), document.getElementById('no-bosses'));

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
      this.#facets.forEach(facet => facet.clear());
      this.#render();
    });
  }

  /**
   * @param view The name of one of {@link VIEWS}.
   */
  show(view) {
    const opening = page.hidden;
    if (opening) {
      atlas.refresh();
    } else {
      if (view === this.#view) {
        return;
      }
      this.#leave();
    }
    this.#view = view;
    page.dataset.view = view;
    for (const part of new Set(Object.values(VIEWS).flatMap(({parts}) => parts))) {
      document.getElementById(part).hidden = !VIEWS[view].parts.includes(part);
    }
    page.hidden = false;
    this.#map.wheel = view === 'map';
    this.#render();
    VIEWS[view].scroller.scrollTo(this.#scrolls[view] ?? {left: 0, top: 0});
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
    const {scrollLeft: left, scrollTop: top} = VIEWS[this.#view].scroller;
    this.#scrolls[this.#view] = {left, top};
    this.#map.leave();
  }

  #shows(part) {
    return VIEWS[this.#view].parts.includes(part);
  }

  #update(fleet) {
    const online = new Map();
    for (const bot of fleet.bots) {
      const state = this.#online.get(bot.username) ?? new OnlineBot();
      state.update(bot);
      online.set(bot.username, state);
    }
    this.#online = online;
    this.#killed = fleet.bosses;
    this.#feed.take(fleet, online);
    keepPlace(() => this.#fill(!this.#opened));
    this.#opened = false;
    this.#status.updated();
    this.#showIcons(false);
  }

  #render() {
    keepPlace(() => this.#fill(false));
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
    if (this.#shows('cards')) {
      // They come first, because they measure where cards are before anything moves.
      this.#cards.show(shown, this.#online, live);
      this.#groupings.show(this.#cards.grouping);
    }
    if (this.#shows('bots')) {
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
      this.#bosses.show(this.#killed, this.#online);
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

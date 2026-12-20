import {Choices} from './choices.js';
import {LiveList, addressOf, create, label, setText} from './dom.js';
import {clock, number} from './format.js';
import {ItemIcon, SkillIcon} from './icons.js';
import {swatch} from './marks.js';

/**
 * The most entries that are shown. As many are kept of each kind, so that a busy one does not push out the others.
 */
const MOST_ENTRIES = 100;

/**
 * The most ticks between two updates that still follow on from each other. After a lost connection or a sleeping laptop
 * there are more.
 */
const MOST_TICKS = 10;

/**
 * The longest that so many ticks can take, in milliseconds. After a restart of the server ticks count from 0 again.
 */
const LONGEST_GAP = 30_000;

/**
 * The most logins or logouts in one update that each get an entry.
 */
const MOST_ARRIVALS = 10;

const BONES = {id: 526, amount: 1};

/**
 * What the feed can be narrowed down to.
 */
const KINDS = [
  {name: '', title: 'All'},
  {name: 'ONLINE', title: 'Online'},
  {name: 'ACTIVITY', title: 'Activities'},
  {name: 'LEVEL', title: 'Levels'},
  {name: 'DEATH', title: 'Deaths'},
  {name: 'KILL', title: 'Kills'},
  {name: 'BOSS', title: 'Bosses'},
  {name: 'DROP', title: 'Drops'},
];

/**
 * What to say about each of the server's BotNewsKind values, and the picture that goes with it.
 */
const NEWS = {
  LEVEL: ({skill, level, gained}) => ({
    picture: {skill},
    text: gained === 1 ? `reached ${level} ${skill}` : `${gained} levels in ${skill}, now ${level}`,
  }),
  DEATH: ({killer, byPlayer}) => ({
    picture: {item: BONES},
    text: killer === undefined ? 'died' : byPlayer ? `was killed by ${killer}` : `died to ${killer}`,
  }),
  KILL: ({victim}) => ({picture: {skill: 'Attack'}, text: `killed ${victim}`}),
  BOSS: ({boss, kills}) => ({
    picture: {skill: 'Slayer'},
    text: kills === 1 ? `killed ${boss} for the first time` : `killed ${boss}, ${number(kills)} times now`,
  }),
  DROP: ({item, name, amount}) => ({
    picture: {item: {id: item, amount}},
    text: `got ${amount === 1 ? name : `${number(amount)} \u00d7 ${name}`}`,
  }),
};

/**
 * What just happened, with the newest first. Logins, logouts and changes of activity come from comparing two updates,
 * and everything else from the server's news.
 */
export class Feed {

  #list;

  #kinds;

  #changed;

  /**
   * The only kind that is shown, or an empty string for all.
   */
  #kind = '';

  /**
   * What happened, with the newest first. Each entry has a `key`, a `kind`, its `time`, a `text` and a `picture`. Those
   * about one bot have its `username` and its state at that time as the `subject` of the filters, and those about
   * levels what they say as `news`.
   */
  #entries = [];

  #nextKey = 0;

  /**
   * The highest number of the news that was taken.
   */
  #seen = 0;

  /**
   * The bots of the last update by username, each with the last `activity` it was known to have.
   */
  #known;

  /**
   * The tick and time of the last update.
   */
  #last;

  /**
   * Whether there is something new to show.
   */
  #stale = true;

  /**
   * @param list The list element for the entries.
   * @param kinds The element for the buttons that choose a kind.
   * @param changed Called after somebody chose a kind.
   */
  constructor(list, kinds, changed) {
    this.#list = new LiveList(list, entry => entry.key, () => new Line());
    this.#changed = changed;
    this.#kinds = new Choices(kinds, KINDS, kind => {
      this.#kind = kind;
      this.#changed();
    });
  }

  /**
   * Finds out what happened since the last update.
   *
   * @param fleet The new fleet.
   * @param online Every online bot by username, each with its row of that fleet as `bot` and its `searchText`.
   */
  take({tick, time, news}, online) {
    for (const item of news) {
      if (item.number > this.#seen) {
        this.#seen = item.number;
        this.#takeNews(item, online);
      }
    }
    const follows = this.#last !== undefined && tick > this.#last.tick && tick - this.#last.tick <= MOST_TICKS
        && time - this.#last.time < LONGEST_GAP;
    if (follows) {
      this.#compare(online, time);
    }
    this.#known = new Map([...online].map(([username, state]) =>
        [username, {state, activity: state.bot.activity ?? this.#known?.get(username)?.activity}]));
    this.#last = {tick, time};
  }

  /**
   * Shows the entries that the filters let through.
   *
   * @param accepts Tells whether the filters let a subject through.
   * @param filtered Whether any filter is set. Entries about many bots only show without one.
   * @param live Whether this is an update from the stream, after which there may be nothing new.
   */
  show(accepts, filtered, live) {
    if (live && !this.#stale) {
      return;
    }
    this.#stale = false;
    this.#kinds.show(this.#kind);
    this.#list.show(this.#entries
        .filter(({kind}) => this.#kind === '' || kind === this.#kind)
        .filter(({subject}) => subject ? accepts(subject) : !filtered)
        .slice(0, MOST_ENTRIES));
  }

  #takeNews(news, online) {
    const {kind, bot: username, time} = news;
    if (!Object.hasOwn(NEWS, kind)) {
      return;
    }
    const state = online.get(username) ?? this.#known?.get(username)?.state;
    let entry = {kind, time, username, subject: subjectOf(username, state), news, ...NEWS[kind](news)};
    if (kind === 'LEVEL') {
      const index = this.#entries.findIndex(other =>
          other.kind === kind && other.username === username && other.news.skill === news.skill);
      if (index >= 0) {
        const [{key, news: before}] = this.#entries.splice(index, 1);
        const joined = {...news, gained: before.gained + news.gained};
        entry = {...entry, key, news: joined, ...NEWS[kind](joined)};
      }
    }
    this.#add(entry);
  }

  /**
   * Adds what the server does not report: who came, who left and who does something else.
   */
  #compare(online, time) {
    const came = [...online.keys()].filter(username => !this.#known.has(username));
    const left = [...this.#known.keys()].filter(username => !online.has(username));
    this.#addArrivals(left, 'left', username => this.#known.get(username).state, time);
    this.#addArrivals(came, 'came online', username => online.get(username), time);
    for (const [username, state] of online) {
      const {activity} = state.bot;
      const known = this.#known.get(username);
      if (known !== undefined && activity !== undefined && activity !== known.activity) {
        this.#add({kind: 'ACTIVITY', time, username, subject: subjectOf(username, state), picture: {activity},
          text: `now ${label(activity)}`});
      }
    }
  }

  #addArrivals(usernames, text, stateOf, time) {
    if (usernames.length > MOST_ARRIVALS) {
      this.#add({kind: 'ONLINE', time, picture: {}, text: `${usernames.length} bots ${text}`});
      return;
    }
    for (const username of usernames) {
      const state = stateOf(username);
      this.#add({kind: 'ONLINE', time, username, subject: subjectOf(username, state),
        picture: {activity: state.bot.activity}, text});
    }
  }

  #add(entry) {
    this.#stale = true;
    this.#entries.unshift({key: this.#nextKey++, ...entry});
    const oldest = this.#entries.filter(({kind}) => kind === entry.kind)[MOST_ENTRIES];
    if (oldest) {
      this.#entries.splice(this.#entries.indexOf(oldest), 1);
    }
  }
}

/**
 * Keeps what the filters look at as it is now. A bot that was never seen has only its name.
 */
function subjectOf(username, state) {
  return state ? {bot: state.bot, searchText: state.searchText}
      : {bot: {username}, searchText: username.toLowerCase()};
}

/**
 * One line of the feed.
 */
class Line {

  #time = create('span', {className: 'time'});

  #picture = create('span', {className: 'picture'});

  #skill = new SkillIcon();

  #item = new ItemIcon();

  #link = create('a');

  #text = document.createTextNode('');

  element = create('li', {}, this.#time, this.#picture, create('span', {className: 'text'}, this.#link, this.#text));

  update({time, username, picture, text}) {
    setText(this.#time, clock(time));
    this.#link.hidden = username === undefined;
    if (username !== undefined) {
      setText(this.#link, username);
      this.#link.href = addressOf(username);
    }
    // The name is a link of its own, so the space belongs to what follows.
    setText(this.#text, username === undefined ? text : ` ${text}`);
    if (picture.skill) {
      this.#skill.show(picture.skill);
      this.#showPicture(this.#skill.element);
    } else if (picture.item) {
      this.#item.show(picture.item);
      this.#showPicture(this.#item.element);
    } else if (username !== undefined) {
      this.#picture.replaceChildren(swatch(picture.activity));
    }
  }

  #showPicture(element) {
    if (element.parentElement !== this.#picture) {
      this.#picture.replaceChildren(element);
    }
  }
}

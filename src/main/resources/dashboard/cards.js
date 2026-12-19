import {activityText} from './bar.js';
import {addressOf, arrange, compareText, create, label, openOnClick, setText} from './dom.js';
import {NONE} from './facet.js';
import {markAs, swatch} from './marks.js';

/**
 * What the cards can be grouped by: the group of a bot, and the title of a group.
 */
const GROUPINGS = {
  activity: {groupOf: bot => bot.activity ?? NONE, title: activityText},
  zone: {groupOf: bot => bot.zone ?? NONE, title: name => name === NONE ? 'No zone' : label(name)},
};

/**
 * The most cards that slide to their new group in one update. With more, nobody could follow them.
 */
const MOST_SLIDES = 20;

const SLIDE_MILLIS = 500;

const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');

/**
 * A card for each bot, in groups. A bot keeps its card while it is online, also when it moves to another group.
 */
export class BotCards {

  #parent;

  #cards = new Map();

  /**
   * The card of an element.
   */
  #owners = new WeakMap();

  #groups = new Map();

  /**
   * The names of the groups, from top to bottom.
   */
  #order = [];

  #grouping = 'activity';

  #highlighted = new Set();

  /**
   * @param parent The element for the groups.
   * @param pointed Called with the username on the card under the pointer or with the keyboard focus, or undefined.
   */
  constructor(parent, pointed) {
    this.#parent = parent;
    openOnClick(parent, '.card');
    const usernameOf = element => this.#owners.get(element.closest('.card'))?.bot.username;
    // The pointer counts more than the keyboard focus while it is on a card.
    const usernames = {};
    const report = (by, username) => {
      usernames[by] = username;
      pointed(usernames.pointer ?? usernames.focus);
    };
    parent.addEventListener('pointerover', event => report('pointer', usernameOf(event.target)));
    parent.addEventListener('pointerleave', () => report('pointer', undefined));
    parent.addEventListener('focusin', event => report('focus', usernameOf(event.target)));
    parent.addEventListener('focusout', () => report('focus', undefined));
  }

  /**
   * What the cards are grouped by, which is the name of one of {@link GROUPINGS}. A change shows with the next
   * {@link show}.
   */
  get grouping() {
    return this.#grouping;
  }

  set grouping(name) {
    this.#grouping = name;
    this.#groups.clear();
    this.#order = [];
  }

  /**
   * Shows the cards of these bots and no others.
   *
   * @param bots What to show, each with its row of the fleet as `bot`.
   * @param online Every online bot by username. Their cards are kept.
   * @param live Whether this is an update from the stream. It must not disturb what somebody is about to click, and
   *     cards that change their group slide there.
   */
  show(bots, online, live) {
    const {groupOf} = GROUPINGS[this.#grouping];
    const shown = bots.map(({bot}) => ({bot, card: this.#card(bot.username), group: groupOf(bot)}));
    const slides = live ? this.#startSlides(shown) : [];

    for (const {bot, card, group} of shown) {
      card.update(bot);
      card.group = group;
    }
    const visible = new Set(shown.map(({card}) => card));
    for (const [username, card] of this.#cards) {
      if (!visible.has(card)) {
        // It does not slide when a filter brings it back.
        card.group = undefined;
      }
      if (!online.has(username)) {
        this.#cards.delete(username);
      }
    }
    this.#showGroups(Map.groupBy(visible, card => card.group), live);
    slides.forEach(slide => slide());
  }

  /**
   * Marks the cards of these bots, without scrolling to them.
   *
   * @param usernames A set of usernames.
   */
  highlight(usernames) {
    for (const username of this.#highlighted.union(usernames)) {
      this.#cards.get(username)?.element.classList.toggle('pointed', usernames.has(username));
    }
    this.#highlighted = usernames;
  }

  #card(username) {
    let card = this.#cards.get(username);
    if (!card) {
      card = new Card(username);
      this.#cards.set(username, card);
      this.#owners.set(card.element, card);
    }
    return card;
  }

  #showGroups(members, live) {
    // Updates move no group while the pointer or the keyboard is in the cards.
    const held = live && this.#parent.matches(':hover, :has(:focus-visible)');
    const sizeOf = name => members.get(name)?.length ?? 0;
    const {title} = GROUPINGS[this.#grouping];
    this.#order = [...new Set([...held ? this.#order : [], ...members.keys()])];
    if (!held) {
      this.#order.sort((a, b) => sizeOf(b) - sizeOf(a) || compareText(title(a), title(b)));
    }
    arrange(this.#parent, this.#order.map(name => {
      let group = this.#groups.get(name);
      if (!group) {
        group = new Group(title(name), this.#grouping === 'activity' ? swatch(name === NONE ? undefined : name) : '');
        this.#groups.set(name, group);
      }
      group.show(members.get(name) ?? []);
      return group.element;
    }));
  }

  /**
   * Notes where the cards are that are about to change their group.
   *
   * @returns {(() => void)[]} What lets each of them slide from there, to call when they are in their new places.
   */
  #startSlides(shown) {
    const moving = shown.filter(({card, group}) => card.group !== undefined && card.group !== group);
    if (moving.length > MOST_SLIDES || reducedMotion.matches) {
      return [];
    }
    return moving.map(({card}) => {
      const from = card.element.getBoundingClientRect();
      return () => card.slideFrom(from);
    });
  }
}

/**
 * The cards of one activity or zone.
 */
class Group {

  #count = create('span', {className: 'number'});

  #list = create('ul');

  element;

  constructor(title, mark) {
    this.element = create('section', {className: 'group'},
        create('h3', {}, mark, create('span', {className: 'name'}, title), this.#count), this.#list);
  }

  show(cards) {
    setText(this.#count, String(cards.length));
    cards.sort((a, b) => compareText(a.bot.username, b.bot.username));
    arrange(this.#list, cards.map(card => card.element));
  }
}

/**
 * The card of one bot.
 */
class Card {

  #mark = create('span');

  #levels = document.createTextNode('');

  #badge = create('span', {className: 'badge', title: 'A developer account running automation'});

  #who = document.createTextNode('');

  #script = create('p', {className: 'script'});

  element;

  /**
   * The bot as it was last shown.
   */
  bot;

  /**
   * The group that the card is in, or undefined while it is in none.
   */
  group;

  constructor(username) {
    // The link stands beside the name, because browsers do not let text in a link be selected with the mouse.
    const link = create('a', {href: addressOf(username), ariaLabel: `Open ${username}`});
    this.element = create('li', {className: 'card'},
        create('p', {className: 'title'}, this.#mark, create('span', {className: 'name'}, username), this.#badge, link),
        create('p', {}, this.#levels), create('p', {}, this.#who), this.#script);
  }

  update(bot) {
    const before = this.bot;
    this.bot = bot;
    if (before === undefined || before.activity !== bot.activity) {
      markAs(this.#mark, bot.activity);
      this.#mark.title = activityText(bot.activity ?? NONE);
    }
    const place = bot.subZone ?? bot.zone;
    setText(this.#levels, `Combat ${bot.combatLevel} \u00b7 Total ${bot.totalLevel}`);
    setText(this.#who, [label(bot.personality), place && label(place)].filter(Boolean).join(' \u00b7 '));
    setText(this.#script, bot.script ?? '');
    setText(this.#badge, bot.automation ? 'Automation' : '');
  }

  /**
   * Lets the card slide to where it is now, and lights it up.
   *
   * @param from Where it was, as a rectangle on the screen.
   */
  slideFrom(from) {
    const to = this.element.getBoundingClientRect();
    this.element.classList.add('sliding');
    const slide = this.element.animate([
      {transform: `translate(${from.x - to.x}px, ${from.y - to.y}px)`, backgroundColor: 'var(--lit)'},
      {transform: 'none', backgroundColor: 'var(--lit)', offset: 0.6},
      {transform: 'none'},
    ], {duration: 2 * SLIDE_MILLIS, easing: 'ease-out'});
    slide.addEventListener('finish', () => this.element.classList.remove('sliding'));
  }
}

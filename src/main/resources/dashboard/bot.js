import {ChatPanel, DoingPanel, GoalsPanel, WantsPanel} from './behavior.js';
import {momentOf} from './chart.js';
import {keepPlace, label, setText, textList} from './dom.js';
import {clock} from './format.js';
import {loadIcons} from './icons.js';
import {ask} from './insight.js';
import {ItemsPanel} from './items.js';
import {JournalPanel} from './journal.js';
import {LogPanel} from './log.js';
import {PlacePanel} from './place.js';
import {StatsPanel} from './stats.js';
import {UpdateStatus} from './status.js';
import {LiveStream} from './stream.js';
import {HintTip} from './tip.js';

const page = document.getElementById('bot');
const template = document.getElementById('bot-view');
const title = document.title;

/**
 * The page with everything about one bot. It is live while it is shown.
 */
export class BotPage {

  #signedOut;

  #username;

  #view;

  /**
   * @param signedOut Called when the session has ended.
   */
  constructor(signedOut) {
    this.#signedOut = signedOut;
  }

  /**
   * Shows a bot in place of the one that was shown before.
   */
  show(username) {
    if (username === this.#username) {
      return;
    }
    this.hide();
    this.#username = username;
    const elements = template.content.cloneNode(true);
    this.#view = new BotView(username, elements, this.#signedOut);
    page.replaceChildren(elements);
    page.hidden = false;
    document.title = `${username} | ${title}`;
    this.#view.open();
  }

  hide() {
    if (this.#username === undefined) {
      return;
    }
    this.#view.close();
    this.#username = undefined;
    page.hidden = true;
    page.replaceChildren();
    document.title = title;
  }
}

/**
 * What the page shows about one bot. Another bot gets a new one, so nothing of this bot is left.
 */
class BotView {

  #facts;

  /**
   * The parts of the page. Each has a method `show(detail)`, and these if it needs them: `showFleet(fleet)` for the
   * bots around, which comes after `show` for the same tick but may come first when the page opens, `loggedOut()` and
   * `reconnected()` when what comes next does not follow on from what was shown, and `close()` when somebody leaves the
   * page.
   */
  #panels;

  #tip;

  #content;

  #offline;

  #message;

  #status;

  #stream;

  /**
   * Everything about the bot when it was last seen online.
   */
  #detail;

  #username;

  /**
   * Whether the server is still to be asked for the save, which is done once it says that the bot is offline.
   */
  #needsSave = true;

  /**
   * Whether there is no save either.
   */
  #unknown = false;

  /**
   * @param username The bot's exact username.
   * @param elements A copy of the page's template.
   * @param signedOut Called when the session has ended.
   */
  constructor(username, elements, signedOut) {
    this.#username = username;
    elements.getElementById('bot-username').textContent = username;
    this.#facts = textList(elements.getElementById('bot-facts'), fact => fact.name,
        {name: fact => fact.name, value: fact => fact.value});
    this.#panels = [DoingPanel, GoalsPanel, WantsPanel, ItemsPanel, PlacePanel, StatsPanel,
      LogPanel, ChatPanel, JournalPanel]
        .map(Panel => new Panel(elements));
    this.#content = elements.getElementById('bot-panels');
    this.#tip = new HintTip(this.#content, elements.getElementById('slot-tip'));
    this.#offline = elements.getElementById('bot-offline');
    this.#message = elements.getElementById('bot-message');
    this.#status =
        new UpdateStatus(elements.getElementById('bot-warning'), elements.getElementById('bot-last-update'));
    const {listener} = this.#status;
    const opened = () => {
      listener.opened();
      this.#tell('reconnected');
    };
    this.#stream = new LiveStream(`/api/stream?watch=${encodeURIComponent(username)}`, {
      bot: detail => this.#update(detail),
      fleet: fleet => this.#tell('showFleet', fleet),
      offline: () => this.#showOffline(),
    }, {...listener, opened, signedOut});
  }

  open() {
    this.#status.start();
    this.#stream.open();
    this.#showIcons(true);
  }

  close() {
    this.#stream.close();
    this.#status.stop();
    this.#tell('close');
  }

  /**
   * Calls a method on every panel that has it.
   */
  #tell(method, ...values) {
    this.#panels.forEach(panel => panel[method]?.(...values));
  }

  #update(detail) {
    this.#detail = detail;
    this.#showDetail();
    this.#content.hidden = false;
    this.#showOnline(true, '');
    this.#showIcons(false);
  }

  #showDetail() {
    keepPlace(() => {
      this.#facts.show(factsOf(this.#detail.bot));
      this.#tell('show', this.#detail);
    });
    this.#tip.refresh();
  }

  /**
   * Adds the icons to what is shown, once it is known how to ask for them.
   *
   * @param again As for {@link loadIcons}.
   */
  async #showIcons(again) {
    if (await loadIcons(again) && this.#detail) {
      this.#showDetail();
    }
  }

  /**
   * Keeps what was last known about a bot that logged out.
   */
  #showOffline() {
    this.#tell('loggedOut');
    if (this.#detail === undefined) {
      this.#showOnline(false, this.#unknown ? 'There is no bot of this name.' : 'This bot is not online.');
      this.#showSaved();
    } else if (this.#detail.savedAt === undefined) {
      this.#showOnline(false, `The bot logged out. This is how it was at ${clock(this.#detail.time)}.`);
    } else {
      const since = this.#detail.savedAt === 0 ? '' : ` since ${momentOf(this.#detail.savedAt)}`;
      this.#showOnline(false, `This bot is offline${since}. This is what its save says.`);
    }
  }

  /**
   * Shows what the save of the bot says, unless the bot logs in before that arrives.
   */
  async #showSaved() {
    if (!this.#needsSave) {
      return;
    }
    this.#needsSave = false;
    const {answer, status} = await ask(`/api/bots/${encodeURIComponent(this.#username)}`);
    if (this.#detail !== undefined) {
      return;
    }
    this.#unknown = status === 404;
    if (answer?.savedAt === undefined) {
      // Unless there is no such bot, the next update asks again.
      this.#needsSave = !this.#unknown;
      return;
    }
    this.#detail = answer;
    this.#showDetail();
    this.#content.hidden = false;
    this.#showOffline();
    this.#showIcons(false);
  }

  #showOnline(online, message) {
    this.#offline.hidden = online;
    this.#content.classList.toggle('stale', !online);
    setText(this.#message, message);
    this.#status.updated();
  }
}

function factsOf({combatLevel, totalLevel, personality, zone, subZone, position: {x, y, plane}, automation}) {
  return [
    {name: 'Combat', value: String(combatLevel)},
    {name: 'Total', value: String(totalLevel)},
    {name: 'Personality', value: label(personality)},
    {name: 'Zone', value: zone && label(zone)},
    {name: 'Subzone', value: subZone && label(subZone)},
    {name: 'Position', value: `${x}, ${y}, ${plane}`},
    {name: 'Account', value: automation ? 'Automation' : undefined},
  ].filter(fact => fact.value !== undefined);
}

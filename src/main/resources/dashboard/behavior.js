import {label, lineList, meterList, setText, textList} from './dom.js';
import {clock, duration, number} from './format.js';
import {ItemIcon} from './icons.js';
import {markAs} from './marks.js';

/**
 * What the bot is doing now: its activity, its scripts and its production.
 */
export class DoingPanel {

  #mark;

  #activity;

  #elapsed;

  #scripts;

  #production;

  constructor(elements) {
    this.#mark = elements.getElementById('doing-mark');
    this.#activity = elements.getElementById('doing-activity');
    this.#elapsed = elements.getElementById('doing-elapsed');
    // A script keeps its place from the bottom of the stack when another one is put on top.
    this.#scripts = textList(elements.getElementById('doing-scripts'), script => `${script.height} ${script.name}`, {
      name: script => script.name,
      state: script => label(script.status),
      since: ({started}, time) => started === undefined ? '' : `started ${duration(time - started)} ago`,
    });
    this.#production = lineList(elements.getElementById('doing-production'));
  }

  show({time, doing: {activity, scripts, production}}) {
    const skill = activity?.skill === undefined ? '' : `: ${activity.skill}`;
    markAs(this.#mark, activity?.name);
    setText(this.#activity, activity === undefined ? 'Between activities' : `${label(activity.name)}${skill}`);
    setText(this.#elapsed, activity === undefined ? '' : `for ${duration(activity.elapsedMillis)}`);
    this.#scripts.show(scripts.map((script, depth) => ({...script, height: scripts.length - depth})), time);
    this.#production.show(production);
  }
}

/**
 * What the account is for, by the kind of its ambition.
 */
const AMBITIONS = {
  SKILL: ({skill, target}) => `${target} ${skill}`,
  COMBAT: ({target}) => `Combat level ${target}`,
  TOTAL: ({target}) => `Total level ${target}`,
  BUILD: () => 'Finish its PK build',
};

/**
 * What the bot is working toward: its ambition and its aim.
 */
export class GoalsPanel {

  #ambition;

  #ambitionLevel;

  #aim;

  #aimLevel;

  #reason;

  #progress;

  #percentage;

  constructor(elements) {
    this.#ambition = elements.getElementById('ambition');
    this.#ambitionLevel = elements.getElementById('ambition-level');
    this.#aim = elements.getElementById('aim');
    this.#aimLevel = elements.getElementById('aim-level');
    this.#reason = elements.getElementById('aim-reason');
    this.#progress = elements.getElementById('aim-progress');
    this.#percentage = elements.getElementById('aim-percentage');
  }

  show({goals: {ambition, aim}}) {
    setText(this.#ambition, ambition === undefined ? 'None' : AMBITIONS[ambition.kind](ambition));
    setText(this.#ambitionLevel, ambition?.level === undefined ? '' : `now ${ambition.level}`);
    setText(this.#aim, aim === undefined ? 'None' : `${aim.target} ${aim.skill}`);
    setText(this.#aimLevel, aim === undefined ? '' : `now ${aim.level}`);
    setText(this.#reason, aim?.reason === undefined ? '' : `Reason: ${aim.reason}`);
    this.#progress.parentElement.hidden = aim === undefined;
    this.#progress.value = aim?.progress ?? 0;
    setText(this.#percentage, `${Math.floor(100 * (aim?.progress ?? 0))}%`);
  }
}

/**
 * What the bot is trying to get, by the kind of want, and the notable items it got.
 */
export class WantsPanel {

  #lists;

  #acquisitions;

  constructor(elements) {
    const name = want => want.name;
    const left = (want, time) => `${duration(want.expires - time)} left`;
    const kept = {name, amount: want => number(want.target)};
    const stock = {
      name,
      amount: ({minimum, target}) => minimum === target ? number(target) : `${number(minimum)} to ${number(target)}`,
    };
    const list = (kind, texts) => textList(elements.getElementById(`wants-${kind}`),
        want => `${want.id} ${want.skill ?? ''}`, texts, wantedIcon);
    this.#lists = {
      explicit: list('explicit', kept),
      temporary: list('temporary', kept),
      activity: list('activity', {...stock, left}),
      toolUpgrades: list('tool-upgrades', {name, left, note: upgradeNote}),
      supplies: list('supplies', {...stock, left, note: want => `For ${want.skill}`}),
    };
    this.#acquisitions = textList(elements.getElementById('acquisitions'), got => `${got.time} ${got.id}`, {
      time: got => clock(got.time),
      name: got => got.amount === 1 ? got.name : `${number(got.amount)} × ${got.name}`,
      note: got => got.source,
    }, () => new ItemIcon());
  }

  show({time, wants, recent}) {
    for (const [kind, list] of Object.entries(this.#lists)) {
      list.show(wants[kind], time);
    }
    this.#acquisitions.show(recent.acquisitions.toReversed());
  }
}

/**
 * Makes the icon of a wanted item, which shows as many as the bot wants.
 */
function wantedIcon() {
  const icon = new ItemIcon();
  return {element: icon.element, show: ({id, target}) => icon.show({id, amount: target})};
}

/**
 * Tells which other tools end the search, and what the bot uses until then.
 */
function upgradeNote({name, satisfying, fallback}) {
  const others = satisfying.filter(tool => tool !== name);
  return [
    others.length === 0 ? '' : `Or ${others.join(', ')}.`,
    fallback === undefined ? 'Has none now.' : `Uses ${fallback} now.`,
  ].join(' ').trim();
}

/**
 * What the bot remembers and feels.
 */
export class MindPanel {

  #emotions;

  #memory;

  constructor(elements) {
    this.#emotions = meterList(elements.getElementById('emotions'));
    this.#memory = lineList(elements.getElementById('memory'));
  }

  show({mind: {emotions, memory}}) {
    this.#emotions.show(Object.entries(emotions).map(([name, score]) =>
        ({name: label(name), value: score, maximum: 1, text: score.toFixed(2)})));
    this.#memory.show(memory);
  }
}

/**
 * How the bot sent a message, by the message's channel.
 */
const CHANNELS = {CHAT: 'Public', PM: 'Private', GENERIC: 'Notice'};

/**
 * What the bot did and said lately, with the newest first.
 */
export class RecentPanel {

  #log;

  #chat;

  constructor(elements) {
    const key = line => `${line.time} ${line.text}`;
    const time = line => clock(line.time);
    const text = line => line.text;
    this.#log = textList(elements.getElementById('log'), key, {time, text});
    this.#chat = textList(elements.getElementById('chat'), key, {
      time,
      channel: ({channel, recipient}) => `${CHANNELS[channel]}${recipient === undefined ? '' : ` to ${recipient}`}`,
      text,
    });
  }

  show({recent: {log, chat}}) {
    this.#log.show(log.toReversed());
    this.#chat.show(chat.toReversed());
  }
}

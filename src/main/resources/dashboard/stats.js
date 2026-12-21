import {LiveList, create, meterList, setText} from './dom.js';
import {number} from './format.js';
import {SKILLS, SkillIcon} from './icons.js';

/**
 * The skills as the game's skills tab lays them out, in rows of three.
 */
const TAB = [
  'Attack', 'Hitpoints', 'Mining',
  'Strength', 'Agility', 'Smithing',
  'Defence', 'Herblore', 'Fishing',
  'Ranged', 'Thieving', 'Cooking',
  'Prayer', 'Crafting', 'Firemaking',
  'Magic', 'Fletching', 'Woodcutting',
  'Runecrafting', 'Slayer', 'Farming',
].map(name => SKILLS.indexOf(name));

const HIGHEST_LEVEL = 99;

/**
 * The XP that each level takes, by level.
 */
const EXPERIENCE = [0, 0];

for (let level = 1, points = 0; level < HIGHEST_LEVEL; level++) {
  points += Math.floor(level + 300 * 2 ** (level / 7));
  EXPERIENCE.push(Math.floor(points / 4));
}

/**
 * How long a cell stays lit after its skill gained XP, in milliseconds.
 */
const LIT_MILLIS = 1100;

/**
 * The bot's condition and skills.
 */
export class StatsPanel {

  #levels;

  #condition;

  #poison;

  #skills;

  /**
   * Whether the next stats follow on from the ones that are shown, so that a difference is something the bot just did.
   */
  #following = false;

  constructor(elements) {
    this.#levels = elements.getElementById('levels');
    this.#condition = meterList(elements.getElementById('condition'));
    this.#poison = elements.getElementById('poison');
    this.#skills = new LiveList(elements.getElementById('skills'), skill => skill.name, () => new SkillCell());
  }

  show({bot, stats, goals}) {
    setText(this.#levels, `Combat ${stats.combatLevel}, total ${number(bot.totalLevel)}`);
    this.#condition.show([
      points('Hitpoints', stats.hitpoints, stats.maximumHitpoints),
      points('Prayer', stats.prayerPoints, stats.maximumPrayerPoints),
      percentage('Run energy', stats.runEnergy),
      percentage('Special energy', stats.specialEnergy),
    ]);
    setText(this.#poison, !stats.poisoned ? '' : stats.poisonDamage === 0 ? 'Poisoned' : `Poisoned, ${stats.poisonDamage} damage left`);
    this.#poison.classList.toggle('poisoned', stats.poisoned);
    this.#showSkills(stats.skills, goals);
    this.#following = true;
  }

  /**
   * The bot logged out, so what it does next is not seen from its start.
   */
  loggedOut() {
    this.#following = false;
  }

  /**
   * The stream was opened again, and updates may be missing.
   */
  reconnected() {
    this.#following = false;
  }

  /**
   * @param skills Every skill in the order of their ids.
   * @param goals The bot's ambition and aim, which name a skill each.
   */
  #showSkills(skills, {ambition, aim}) {
    this.#skills.show(TAB.filter(id => id < skills.length).map(id => ({
      ...skills[id],
      aim: aim?.skill === skills[id].name ? aim : undefined,
      ambition: ambition?.kind === 'SKILL' && ambition.skill === skills[id].name ? ambition : undefined,
      following: this.#following,
    })));
  }
}

function points(name, value, maximum) {
  return {name, value, maximum, text: `${value} / ${maximum}`};
}

function percentage(name, value) {
  return {name, value, maximum: 100, text: `${value}%`};
}

/**
 * A skill with its levels and its progress to the next one. It lights up when the skill gains XP.
 */
class SkillCell {

  #icon = new SkillIcon();

  #name = create('span', {className: 'name'});

  #level = create('span', {className: 'level'});

  #gain = create('span', {className: 'gain'});

  #progress = create('progress', {max: 1});

  #lit;

  #experience;

  element = create('li', {tabIndex: 0}, this.#icon.element, this.#name, this.#level, this.#progress, this.#gain);

  update({name, level, currentLevel, experience, aim, ambition, following}) {
    const next = EXPERIENCE[level + 1];
    this.#icon.show(name, name);
    setText(this.#name, name);
    setText(this.#level, `${currentLevel}/${level}`);
    this.#level.className = `level ${currentLevel > level ? 'boosted' : currentLevel < level ? 'drained' : ''}`;
    this.#progress.ariaLabel = `${name} to the next level`;
    this.#progress.value = next === undefined ? 1 : (experience - EXPERIENCE[level]) / (next - EXPERIENCE[level]);
    this.element.classList.toggle('aim', aim !== undefined);
    this.element.classList.toggle('ambition', ambition !== undefined);
    const hint = [
      name,
      `${number(experience)} XP`,
      next === undefined ? 'Highest level' : `${number(next - experience)} XP to level ${level + 1}`,
      aim && `Aim: level ${aim.target}${aim.reason === undefined ? '' : ` (${aim.reason})`}`,
      ambition && `\u2605 Ambition: level ${ambition.target}`,
    ].filter(Boolean).join('\n');
    if (this.element.dataset.hint !== hint) {
      this.element.dataset.hint = hint;
    }
    if (following && experience > this.#experience) {
      this.#light(experience - this.#experience);
    }
    this.#experience = experience;
  }

  #light(gained) {
    this.#lit?.cancel();
    setText(this.#gain, `+${number(gained)}`);
    this.#lit = this.element.animate([{backgroundColor: 'var(--lit)'}, {}], {duration: LIT_MILLIS, easing: 'ease-in'});
    this.#lit.addEventListener('finish', () => setText(this.#gain, ''));
  }
}

import {LiveList, create, meterList, setText} from './dom.js';
import {number} from './format.js';

/**
 * The bot's condition and skills.
 */
export class StatsPanel {

  #combat;

  #condition;

  #poison;

  #skills;

  constructor(elements) {
    this.#combat = elements.getElementById('combat-level');
    this.#condition = meterList(elements.getElementById('condition'));
    this.#poison = elements.getElementById('poison');
    this.#skills = new LiveList(elements.getElementById('skills'), skill => skill.name, () => new SkillRow());
  }

  show({stats}) {
    setText(this.#combat, `Combat level ${stats.combatLevel}`);
    this.#condition.show([
      points('Hitpoints', stats.hitpoints, stats.maximumHitpoints),
      points('Prayer', stats.prayerPoints, stats.maximumPrayerPoints),
      percentage('Run energy', stats.runEnergy),
      percentage('Special energy', stats.specialEnergy),
    ]);
    setText(this.#poison, stats.poisoned ? `Poisoned, ${stats.poisonDamage} damage left` : 'Not poisoned');
    this.#poison.classList.toggle('poisoned', stats.poisoned);
    this.#skills.show(stats.skills);
  }
}

function points(name, value, maximum) {
  return {name, value, maximum, text: `${value} / ${maximum}`};
}

function percentage(name, value) {
  return {name, value, maximum: 100, text: `${value}%`};
}

class SkillRow {

  #name = create('th', {scope: 'row'});

  #level = create('td');

  #current = create('td');

  #experience = create('td');

  element = create('tr', {}, this.#name, this.#level, this.#current, this.#experience);

  update({name, level, currentLevel, experience}) {
    setText(this.#name, name);
    setText(this.#level, String(level));
    setText(this.#current, String(currentLevel));
    this.#current.className = currentLevel > level ? 'boosted' : currentLevel < level ? 'drained' : '';
    setText(this.#experience, number(experience));
  }
}

import {create, setText} from './dom.js';
import {clock, duration, number} from './format.js';
import {KINDS, StepLog} from './steps.js';

/**
 * The bot's decision log: as steps and trips, as the steps that went wrong, or line by line. The newest is at the top.
 */
export class LogPanel {

  #log = new StepLog();

  #views;

  #view = 'steps';

  /**
   * How often the log had started over when it was last shown.
   */
  #run = 0;

  #entries;

  #entryList;

  #raw;

  #rawList;

  #troubles;

  #noTrouble;

  constructor(elements) {
    this.#entries = elements.getElementById('log-entries');
    this.#entryList = new NewestFirst(this.#entries, () => new EntryRow());
    this.#raw = elements.getElementById('log');
    this.#rawList = new NewestFirst(this.#raw, () => new LineRow());
    this.#troubles = elements.getElementById('log-troubles');
    this.#noTrouble = elements.getElementById('log-no-trouble');
    this.#views = [...elements.querySelectorAll('#log-views button')];
    for (const button of this.#views) {
      button.addEventListener('click', () => this.#choose(button.value));
    }
  }

  show({doing: {activity, scripts}, recent: {log}}) {
    this.#log.add(log, activity?.name, scripts[0]?.name);
    if (this.#run !== this.#log.run) {
      this.#run = this.#log.run;
      this.#entryList.clear();
      this.#rawList.clear();
    }
    this.#showView();
  }

  #choose(view) {
    this.#view = view;
    for (const button of this.#views) {
      button.ariaPressed = String(button.value === view);
    }
    this.#showView();
  }

  /**
   * Brings the chosen view up to date. The other one waits until it is chosen.
   */
  #showView() {
    const raw = this.#view === 'raw';
    const onlyTrouble = this.#view === 'trouble';
    setText(this.#troubles, number(this.#log.troubles));
    this.#raw.hidden = !raw;
    this.#entries.hidden = raw;
    this.#entries.classList.toggle('only-trouble', onlyTrouble);
    this.#noTrouble.hidden = !onlyTrouble || this.#log.troubles > 0;
    if (raw) {
      this.#rawList.show(this.#log.lines);
    } else {
      this.#entryList.show(this.#log.entries);
    }
  }
}

/**
 * A list that grows at the top. Its entries have an `id` that rises from each to the next. Only the newest of them and
 * the oldest one change, which shows in their `version`, so an update does not get slower with the length of the list.
 */
class NewestFirst {

  #parent;

  #make;

  /**
   * The rows, oldest first, each with the `id` and the `version` of what it shows.
   */
  #rows = [];

  /**
   * @param parent The element that holds the list and nothing else.
   * @param make Makes an empty row, which has an `element` and a method `update(entry, before)` that also gets the
   *     entry before.
   */
  constructor(parent, make) {
    this.#parent = parent;
    this.#make = make;
  }

  clear() {
    this.#rows = [];
    this.#parent.replaceChildren();
  }

  /**
   * @param entries All entries, oldest first.
   */
  show(entries) {
    const oldest = entries[0]?.id ?? Infinity;
    while (this.#rows.length > 0 && this.#rows[0].id < oldest) {
      this.#rows.shift().row.element.remove();
    }
    if (this.#rows.length > 0 && this.#rows[0].version !== entries[0].version) {
      this.#update(this.#rows[0], entries[0]);
    }
    let same = Math.min(this.#rows.length, entries.length);
    while (same > 0 && (this.#rows[same - 1].id !== entries[same - 1].id
        || this.#rows[same - 1].version !== entries[same - 1].version)) {
      same--;
    }
    const changed = new Map(this.#rows.splice(same).map(shown => [shown.id, shown]));
    const wanted = entries.slice(same).map((entry, index) => {
      const shown = changed.get(entry.id) ?? {row: this.#make()};
      changed.delete(entry.id);
      this.#update(shown, entry, entries[same + index - 1]);
      return shown;
    });
    changed.forEach(({row}) => row.element.remove());
    let below = this.#rows.at(-1)?.row.element ?? null;
    for (const {row: {element}} of wanted) {
      if (element.parentElement !== this.#parent || element.nextElementSibling !== below) {
        this.#parent.insertBefore(element, below);
      }
      below = element;
    }
    this.#rows.push(...wanted);
  }

  #update(shown, entry, before) {
    shown.id = entry.id;
    shown.version = entry.version;
    shown.row.update(entry, before);
  }
}

/**
 * One line of the log as the bot wrote it.
 */
class LineRow {

  #time = create('span', {className: 'time'});

  #text = create('span', {className: 'text'});

  element = create('li', {}, this.#time, this.#text);

  update({id, time, text}, before) {
    setText(this.#time, clock(time));
    setText(this.#text, text);
    if (before !== undefined && id > before.id + 1) {
      this.element.append(create('span', {className: 'note'}, missed(id - before.id - 1)));
    }
  }
}

/**
 * A step, trips or a gap. It opens to its lines.
 */
class EntryRow {

  #time = create('span', {className: 'time'});

  #icon = create('span', {className: 'emoji', ariaHidden: 'true'});

  #word = create('span', {className: 'word'});

  #title = create('span', {className: 'title'});

  #note = create('span', {className: 'note'});

  #block = create('span', {className: 'block'});

  #lines = create('ol', {className: 'rows'});

  #summary = create('summary', {},
      this.#time, create('span', {className: 'what'}, this.#icon, this.#word), this.#title, this.#note, this.#block);

  #details = create('details', {}, this.#summary, this.#lines);

  element = create('li', {}, this.#details);

  #entry;

  #shownLines = [];

  constructor() {
    this.#details.addEventListener('toggle', () => this.#showLines());
    this.#summary.addEventListener('click', event => {
      // The end of selecting a part of the text is a click too. The keyboard makes clicks without a count.
      if (event.detail > 0 && !getSelection().isCollapsed && getSelection().containsNode(this.#summary, true)) {
        event.preventDefault();
      }
    });
  }

  update(entry) {
    this.#entry = entry;
    this.element.className = entry.kind === 'trouble' ? 'trouble' : entry.type;
    if (entry.type === 'gap') {
      this.element.replaceChildren(missed(entry.missed));
      return;
    }
    const {icon, word} = entry.type === 'trip' ? {icon: '🔁', word: 'Trips'} : KINDS[entry.kind];
    setText(this.#time, clock(entry.from));
    setText(this.#icon, icon);
    setText(this.#word, word);
    setText(this.#title, entry.title);
    setText(this.#note, noteOf(entry));
    this.#showBlock(entry.type === 'trip' ? entry.block : []);
    this.#showLines();
  }

  #showBlock(steps) {
    const names = steps.map(({kind}) => `${KINDS[kind].icon} ${KINDS[kind].word.toLowerCase()}`).join(' → ');
    setText(this.#block, names);
  }

  /**
   * Shows the lines while the entry is open. They only change at both ends.
   */
  #showLines() {
    if (!this.#details.open) {
      this.#shownLines = [];
      this.#lines.replaceChildren();
      return;
    }
    const lines = this.#entry.lines;
    const oldest = lines[0].id;
    const newest = lines.at(-1).id;
    this.#shownLines = this.#shownLines.filter(({id, element}) => {
      const stays = id >= oldest && id <= newest;
      if (!stays) {
        element.remove();
      }
      return stays;
    });
    const last = this.#shownLines.at(-1)?.id ?? -1;
    for (const line of lines.filter(line => line.id > last)) {
      const row = new LineRow();
      row.update(line);
      this.#shownLines.push({id: line.id, element: row.element});
      this.#lines.append(row.element);
    }
  }
}

function missed(lines) {
  return lines === 1 ? '1 line was missed' : `${number(lines)} lines were missed`;
}

/**
 * Says how long or how often something went on, beside what the step itself knows.
 */
function noteOf(entry) {
  const forgotten = entry.forgotten === 0 ? '' : `${number(entry.forgotten)} older lines are no longer kept`;
  if (entry.type === 'trip') {
    return [
      `${number(entry.times)} trips`,
      `about ${duration(Math.round(entry.average / 1000) * 1000)} each`,
      entry.ended && entry.next !== 0 ? 'the last one unfinished' : '',
      forgotten,
    ].filter(Boolean).join(', ');
  }
  const took = entry.to - entry.from;
  return [entry.note, took < 1000 ? '' : `for ${duration(took)}`, forgotten].filter(Boolean).join(', ');
}

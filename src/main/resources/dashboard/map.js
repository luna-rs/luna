import {create, label, setText} from './dom.js';
import {UpdateStatus} from './status.js';
import {LiveStream} from './stream.js';
import {MapView} from './view.js';

/**
 * How each of the server's BotActivity values is marked. There are more activities than colors that can be told apart
 * on a map, so related ones share a color and differ in shape.
 */
const MARKS = {
  TRAINING_SKILLS: {color: '#338ced', shape: 'circle'},
  PROFIT_SKILLS: {color: '#338ced', shape: 'diamond'},
  TRAINING_COMBAT: {color: '#e24d8b', shape: 'circle'},
  PROFIT_COMBAT: {color: '#e24d8b', shape: 'diamond'},
  MERCHANTING: {color: '#f2a600', shape: 'circle'},
  GENERAL_PROFIT: {color: '#f2a600', shape: 'diamond'},
  GENERAL_ACTIVITIES: {color: '#00e0d0', shape: 'circle'},
  GENERAL_PRODUCTION: {color: '#00e0d0', shape: 'diamond'},
  PKING: {color: '#5b2a86', shape: 'circle'},
  MINIGAMES: {color: '#5b2a86', shape: 'diamond'},
  SOCIALIZING: {color: '#006c10', shape: 'circle'},
};

/**
 * What is in the legend after the activities: the bots with one that is not listed, such as FOOD_MARKET, and those
 * without one.
 */
const OTHER = '+';
const NONE = '-';

const LEGEND = [
  ...Object.entries(MARKS).map(([name, mark]) => ({name, title: label(name), ...mark})),
  {name: OTHER, title: 'Other', color: '#a8a8a8', shape: 'diamond'},
  {name: NONE, title: 'No activity', color: '#a8a8a8', shape: 'circle'},
];

/**
 * The parts of the world that have a map of their own. The server has images of those in its DashboardMapBand. Their
 * `bounds` are for when the images are missing. Instances are copies of other places, made while somebody is in them, so
 * they have no image and their map covers the bots that are there.
 */
const BANDS = [
  {
    name: 'SURFACE',
    title: 'Surface',
    holds: ({x, y}) => x < 6400 && y < 4096,
    bounds: {minX: 2048, minY: 2560, maxX: 3839, maxY: 4031},
  },
  {
    name: 'SPECIAL',
    title: 'Special areas',
    holds: ({x, y}) => x < 6400 && y >= 4096 && y < 6400,
    bounds: {minX: 1728, minY: 4352, maxX: 3199, maxY: 5503},
  },
  {
    name: 'DUNGEONS',
    title: 'Dungeons',
    holds: ({x, y}) => x < 6400 && y >= 6400,
    bounds: {minX: 2304, minY: 9088, maxX: 3711, maxY: 10367},
  },
  {name: 'INSTANCES', title: 'Instances', holds: ({x}) => x >= 6400},
];

const PLANES = [0, 1, 2, 3].map(plane => ({name: plane, title: `Plane ${plane}`}));

/**
 * How much of the ground floor shows under the other planes.
 */
const GROUND_OPACITY = 0.35;

const page = document.getElementById('map');
const summary = document.getElementById('map-summary');
const note = document.getElementById('map-note');

/**
 * The page with every online bot on the world map. It is live while it is shown.
 */
export class MapPage {

  #view = new MapView(document.getElementById('map-canvas'), {
    hovered: (markers, point) => this.#tip.hover(markers.map(marker => marker.bot), point),
    clicked: (markers, point) => this.#tip.click(markers.map(marker => marker.bot), point),
    moved: () => this.#tip.close(),
  });

  #tip = new Tip(document.getElementById('map-tip'));

  #bands = new Choices(document.getElementById('map-bands'), BANDS, band => this.#showBand(band));

  #planes = new Choices(document.getElementById('map-planes'), PLANES, plane => {
    this.#plane = plane;
    this.#tip.close();
    this.#render();
  });

  #legend = new Choices(document.getElementById('map-legend'), LEGEND, activity => {
    this.#activity = activity === this.#activity ? undefined : activity;
    this.#render();
  }, entry => [swatch(entry)]);

  #status = new UpdateStatus(document.getElementById('map-warning'), document.getElementById('map-last-update'));

  #stream;

  #band = BANDS[0].name;

  #plane = 0;

  /**
   * The only activity that is shown, or undefined for all of them.
   */
  #activity;

  #bots = [];

  /**
   * The server's list of images, or undefined until it has answered.
   */
  #listing;

  /**
   * Whether to ask the server for its list with the next update.
   */
  #listingDue = true;

  /**
   * The images that were asked for, by file name. One that failed stays here until the map is opened again.
   */
  #images = new Map();

  /**
   * Where the map was when somebody left a band, by the band's name.
   */
  #places = new Map();

  /**
   * @param signedOut Called when the session has ended.
   */
  constructor(signedOut) {
    this.#stream = new LiveStream('/api/stream', {fleet: fleet => this.#update(fleet)},
        {...this.#status.listener, signedOut});
    document.getElementById('map-zoom-in').addEventListener('click', () => this.#view.zoom(1.5));
    document.getElementById('map-zoom-out').addEventListener('click', () => this.#view.zoom(1 / 1.5));
    document.getElementById('map-fit').addEventListener('click', () => this.#view.fit());
  }

  show() {
    if (!page.hidden) {
      return;
    }
    page.hidden = false;
    this.#listingDue = true;
    for (const [file, image] of this.#images) {
      if (image.complete && image.naturalWidth === 0) {
        this.#images.delete(file);
      }
    }
    this.#render();
    this.#status.start();
    this.#stream.open();
  }

  hide() {
    if (page.hidden) {
      return;
    }
    this.#stream.close();
    this.#status.stop();
    this.#view.leave();
    this.#tip.close();
    page.hidden = true;
  }

  async #loadListing() {
    this.#listingDue = false;
    try {
      const response = await fetch('/api/map');
      if (response.ok) {
        this.#listing = (await response.json()).images;
        this.#render();
        return;
      }
    } catch {
      // The server did not answer.
    }
    this.#listingDue = true;
  }

  #update(fleet) {
    if (this.#listingDue) {
      this.#loadListing();
    }
    this.#bots = fleet.bots.map(bot => {
      const {x, y, plane} = bot.position;
      const activity = legendNameOf(bot.activity);
      return {
        bot,
        x,
        y,
        plane,
        activity,
        band: BANDS.find(band => band.holds(bot.position)).name,
        draw: DRAW.get(activity),
      };
    });
    this.#status.updated();
    this.#render();
  }

  #showBand(band) {
    if (band === this.#band) {
      return;
    }
    this.#places.set(this.#band, this.#view.place);
    this.#band = band;
    this.#plane = 0;
    this.#tip.close();
    this.#render(true);
  }

  /**
   * Shows the chosen band, plane and activity. Each group of counts leaves out its own choice and obeys the others.
   *
   * @param moving Whether to go to where the map was in this band.
   */
  #render(moving = false) {
    const wanted = this.#bots.filter(bot => this.#activity === undefined || bot.activity === this.#activity);
    const inBand = wanted.filter(bot => bot.band === this.#band);
    const markers = inBand.filter(bot => bot.plane === this.#plane);
    const here = this.#bots.filter(bot => bot.band === this.#band && bot.plane === this.#plane);
    this.#bands.show(countBy(wanted, 'band'), this.#band);
    this.#planes.show(countBy(inBand, 'plane'), this.#plane);
    this.#legend.show(countBy(here, 'activity'), this.#activity);
    this.#bands.hide('INSTANCES', this.#band !== 'INSTANCES' && !this.#bots.some(bot => bot.band === 'INSTANCES'));
    setText(summary, `${this.#bots.length} online, ${markers.length} shown`);

    const images = this.#listing?.filter(image => image.band === this.#band) ?? [];
    note.hidden = this.#listing === undefined || this.#listing.length > 0;
    const scene = {
      bounds: images[0] ?? BANDS.find(band => band.name === this.#band).bounds ?? boundsAround(inBand),
      images: [...new Set([0, this.#plane])]
          .map(plane => ({...this.#imageOf(images, plane), opacity: plane === this.#plane ? 1 : GROUND_OPACITY}))
          .filter(({image}) => image?.naturalWidth > 0),
      markers,
    };
    if (moving) {
      this.#view.go(scene, this.#places.get(this.#band));
    } else {
      this.#view.update(scene);
    }
  }

  /**
   * Finds the image of a plane, and starts to load it the first time.
   */
  #imageOf(images, plane) {
    const bounds = images.find(image => image.plane === plane);
    if (!bounds) {
      return {};
    }
    let image = this.#images.get(bounds.file);
    if (!image) {
      image = create('img', {src: `/api/map/${encodeURIComponent(bounds.file)}`});
      image.addEventListener('load', () => this.#render());
      image.addEventListener('error', () => {
        // New images have other names, so the list may be out of date.
        this.#listingDue = true;
      });
      this.#images.set(bounds.file, image);
    }
    return {image, bounds};
  }
}

/**
 * A row of buttons of which one is chosen, each with how many bots it stands for.
 */
class Choices {

  #buttons = new Map();

  /**
   * @param parent The element for the buttons. They become list items if it is a list.
   * @param choices What to choose from. Each has a `name` and a `title`.
   * @param chosen Called with the name of the button that was clicked.
   * @param extras Makes what stands before the title of a choice.
   */
  constructor(parent, choices, chosen, extras = () => []) {
    for (const choice of choices) {
      const count = create('span', {className: 'number'});
      const button = create('button', {type: 'button'}, ...extras(choice),
          create('span', {className: 'name'}, choice.title), count);
      button.addEventListener('click', () => chosen(choice.name));
      this.#buttons.set(choice.name, {button, count});
      parent.append(parent instanceof HTMLUListElement ? create('li', {}, button) : button);
    }
  }

  show(counts, chosen) {
    for (const [name, {button, count}] of this.#buttons) {
      const bots = counts.get(name) ?? 0;
      setText(count, String(bots));
      button.classList.toggle('zero', bots === 0);
      button.ariaPressed = name === chosen;
    }
  }

  hide(name, hidden) {
    this.#buttons.get(name).button.hidden = hidden;
  }
}

/**
 * Names the bots under the pointer. A click opens the bot, or keeps the names there to choose from if several bots
 * stand on the tile.
 */
class Tip {

  #element;

  #list = create('ul');

  #pinned = false;

  constructor(element) {
    this.#element = element;
    element.append(this.#list);
    element.addEventListener('keydown', event => {
      if (event.key === 'Escape') {
        this.close();
        document.getElementById('map-canvas').focus();
      }
    });
  }

  hover(bots, point) {
    if (this.#pinned) {
      return;
    }
    this.#element.hidden = bots.length === 0;
    if (bots.length > 0) {
      this.#show(bots, point);
    }
  }

  click(bots, point) {
    this.close();
    if (bots.length === 1) {
      location.hash = addressOf(bots[0]);
    } else if (bots.length > 1) {
      this.#pinned = true;
      this.#element.hidden = false;
      this.#element.classList.add('pinned');
      this.#show(bots, point);
      this.#list.querySelector('a').focus({preventScroll: true});
    }
  }

  close() {
    this.#pinned = false;
    this.#element.hidden = true;
    this.#element.classList.remove('pinned');
  }

  #show(bots, {x, y}) {
    this.#list.replaceChildren(...bots.map(bot => create('li', {},
        swatch(LEGEND.find(entry => entry.name === legendNameOf(bot.activity))),
        create('a', {href: addressOf(bot)}, bot.username),
        create('span', {className: 'soft'}, bot.activity ? label(bot.activity) : 'No activity'))));
    // It goes to the other side of the pointer where it would leave the map.
    const {offsetWidth: width, offsetHeight: height, offsetParent: frame} = this.#element;
    const left = x + 14 + width > frame.clientWidth ? x - 14 - width : x + 14;
    const top = y + 14 + height > frame.clientHeight ? y - 14 - height : y + 14;
    this.#element.style.left = `${Math.max(0, left)}px`;
    this.#element.style.top = `${Math.max(0, top)}px`;
  }
}

/**
 * A function for each entry of the legend that draws its marker on a canvas.
 */
const DRAW = new Map(LEGEND.map(({name, color, shape}) => [name, (context, x, y, radius) => {
  context.beginPath();
  if (shape === 'circle') {
    context.arc(x, y, radius, 0, 2 * Math.PI);
  } else {
    const reach = radius * 1.3;
    context.moveTo(x, y - reach);
    context.lineTo(x + reach, y);
    context.lineTo(x, y + reach);
    context.lineTo(x - reach, y);
    context.closePath();
  }
  // Two rings keep it apart from any ground and from the markers it overlaps.
  context.lineWidth = 4;
  context.strokeStyle = '#0b0b0b';
  context.stroke();
  context.lineWidth = 2;
  context.strokeStyle = '#ffffff';
  context.stroke();
  context.fillStyle = color;
  context.fill();
}]));

/**
 * Makes the marker of a legend entry for use in text.
 */
function swatch({color, shape}) {
  const element = create('span', {className: `swatch ${shape}`});
  element.style.backgroundColor = color;
  return element;
}

function legendNameOf(activity) {
  if (activity === undefined) {
    return NONE;
  }
  return Object.hasOwn(MARKS, activity) ? activity : OTHER;
}

function addressOf(bot) {
  return `#/bot/${encodeURIComponent(bot.username)}`;
}

function countBy(bots, property) {
  const counts = new Map();
  for (const bot of bots) {
    counts.set(bot[property], (counts.get(bot[property]) ?? 0) + 1);
  }
  return counts;
}

/**
 * The bounds of the bots' tiles with some space around them.
 */
function boundsAround(bots) {
  if (bots.length === 0) {
    return {minX: 6400, minY: 0, maxX: 6527, maxY: 127};
  }
  const xs = bots.map(bot => bot.x);
  const ys = bots.map(bot => bot.y);
  return {
    minX: Math.min(...xs) - 64,
    minY: Math.min(...ys) - 64,
    maxX: Math.max(...xs) + 64,
    maxY: Math.max(...ys) + 64,
  };
}

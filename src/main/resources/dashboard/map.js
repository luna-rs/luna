import {BANDS, atlas} from './atlas.js';
import {Choices} from './choices.js';
import {drawMark} from './marks.js';
import {BotTip} from './tip.js';
import {MapView} from './view.js';

const PLANES = [0, 1, 2, 3].map(plane => ({name: plane, title: `Plane ${plane}`}));

const canvas = document.getElementById('map-canvas');
const note = document.getElementById('map-note');

/**
 * The world map with the bots on it, one band and plane at a time.
 */
export class BotMap {

  #view = new MapView(canvas, {
    hovered: (markers, point) => {
      this.#tip.hover(markers.map(marker => marker.bot), point);
      this.#point(markers.map(marker => marker.bot.username));
    },
    clicked: (markers, point) => this.#tip.click(markers.map(marker => marker.bot), point),
    moved: () => this.#tip.close(),
  });

  #tip = new BotTip(document.getElementById('map-tip'), canvas);

  #bands = new Choices(document.getElementById('map-bands'), BANDS, band => this.#showBand(band));

  #planes = new Choices(document.getElementById('map-planes'), PLANES, plane => {
    this.#plane = plane;
    this.#tip.close();
    this.#render();
  });

  #band = BANDS[0].name;

  #plane = 0;

  #bots = [];

  /**
   * Whether any online bot is in an instance, shown or not.
   */
  #instances = false;

  /**
   * The username of the bot whose marker stands out, or undefined.
   */
  #highlighted;

  /**
   * The usernames under the pointer.
   */
  #pointed = [];

  #pointing;

  /**
   * Where the map was when somebody left a band, by the band's name.
   */
  #places = new Map();

  #redraw = () => this.#render();

  /**
   * @param pointing Called with the usernames of the bots under the pointer, as a set, whenever they change.
   */
  constructor(pointing) {
    this.#pointing = pointing;
    document.getElementById('map-zoom-in').addEventListener('click', () => this.#view.zoom(1.5));
    document.getElementById('map-zoom-out').addEventListener('click', () => this.#view.zoom(1 / 1.5));
    document.getElementById('map-fit').addEventListener('click', () => this.#view.fit());
  }

  /**
   * Whether the mouse wheel zooms the map, rather than scroll the page.
   */
  set wheel(zooms) {
    this.#view.wheel = zooms;
  }

  /**
   * Shows bots, each with its row of the fleet as `bot` and its `band`. From then on until {@link leave}, the map also
   * shows the images that arrive.
   *
   * @param bots The bots that the filters let through.
   * @param online Every online bot.
   */
  show(bots, online) {
    atlas.follow(this.#redraw);
    atlas.load();
    this.#bots = bots;
    this.#instances = online.some(bot => bot.band === 'INSTANCES');
    this.#render();
  }

  /**
   * Makes the marker of a bot stand out, if it is on the shown band and plane.
   *
   * @param username The bot's username, or undefined for none.
   */
  highlight(username) {
    if (username !== this.#highlighted) {
      this.#highlighted = username;
      this.#render();
    }
  }

  /**
   * Forgets the pointer and needs no more images, for when the map is hidden.
   */
  leave() {
    atlas.unfollow(this.#redraw);
    this.#view.leave();
    this.#tip.close();
    this.#point([]);
  }

  #point(usernames) {
    if (usernames.join('\n') !== this.#pointed.join('\n')) {
      this.#pointed = usernames;
      this.#pointing(new Set(usernames));
    }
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
   * Shows the chosen band and plane.
   *
   * @param moving Whether to go to where the map was in this band.
   */
  #render(moving = false) {
    const inBand = this.#bots.filter(({band}) => band === this.#band);
    this.#bands.show(this.#band, countBy(this.#bots, ({band}) => band));
    this.#planes.show(this.#plane, countBy(inBand, ({bot}) => bot.position.plane));
    this.#bands.hide('INSTANCES', this.#band !== 'INSTANCES' && !this.#instances);
    note.hidden = !atlas.empty;

    const markers = inBand.filter(({bot}) => bot.position.plane === this.#plane).map(({bot}) => this.#marker(bot));
    // The one that stands out is drawn over the others.
    markers.sort((a, b) => (a.bot.username === this.#highlighted) - (b.bot.username === this.#highlighted));
    const scene = {
      bounds: atlas.boundsOf(this.#band, inBand.map(({bot}) => bot.position)),
      images: atlas.layers(this.#band, this.#plane),
      markers,
    };
    if (moving) {
      this.#view.go(scene, this.#places.get(this.#band));
    } else {
      this.#view.update(scene);
    }
  }

  #marker(bot) {
    const {position: {x, y}, username, activity} = bot;
    const draw = username !== this.#highlighted ? drawMark : (context, left, top, radius, ...mark) => {
      context.beginPath();
      context.arc(left, top, 3 * radius, 0, 2 * Math.PI);
      context.fillStyle = 'rgb(255 255 255 / 35%)';
      context.fill();
      context.lineWidth = 2;
      context.strokeStyle = '#ffffff';
      context.stroke();
      drawMark(context, left, top, 1.5 * radius, ...mark);
    };
    return {bot, x, y, draw: (context, left, top, radius) => draw(context, left, top, radius, activity)};
  }
}

function countBy(bots, valueOf) {
  const counts = new Map();
  for (const bot of bots) {
    counts.set(valueOf(bot), (counts.get(valueOf(bot)) ?? 0) + 1);
  }
  return counts;
}

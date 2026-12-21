import {BANDS, atlas} from './atlas.js';
import {Choices} from './choices.js';
import {drawMark} from './marks.js';
import {BotTip} from './tip.js';
import {MAXIMUM_ZOOM, MapView} from './view.js';

const PLANES = [0, 1, 2, 3].map(plane => ({name: plane, title: `Plane ${plane}`}));

/**
 * How long the map has to rest before {@link BotMap} reports that it moved, in milliseconds. Browsers limit how often a
 * page may change its address.
 */
const REST_MILLIS = 400;

const canvas = document.getElementById('map-canvas');
const note = document.getElementById('map-note');

/**
 * The world map with the bots on it, one band and plane at a time.
 */
export class BotMap {

  #view = new MapView(canvas, {
    hovered: (markers, point) => this.#tip.hover(markers.map(marker => marker.bot), point),
    clicked: (markers, point) => this.#tip.click(markers.map(marker => marker.bot), point),
    moved: () => {
      this.#tip.close();
      this.#report();
    },
  });

  #tip = new BotTip(document.getElementById('map-tip'), canvas);

  #bands = new Choices(document.getElementById('map-bands'), BANDS, band => this.#showBand(band));

  #planes = new Choices(document.getElementById('map-planes'), PLANES, plane => {
    this.#plane = plane;
    this.#tip.close();
    this.#render();
    this.#report();
  });

  #band = BANDS[0].name;

  #plane = 0;

  #bots = [];

  /**
   * Whether any online bot is in an instance, shown or not.
   */
  #instances = false;

  /**
   * Where the map was when somebody left a band, by the band's name.
   */
  #places = new Map();

  #redraw = () => this.#render();

  #moved;

  #resting;

  /**
   * @param moved Called after somebody moved the map or chose another part of the world, once it rests.
   */
  constructor(moved) {
    this.#moved = moved;
    document.getElementById('map-zoom-in').addEventListener('click', () => this.#view.zoom(1.5));
    document.getElementById('map-zoom-out').addEventListener('click', () => this.#view.zoom(1 / 1.5));
    document.getElementById('map-fit').addEventListener('click', () => this.#view.fit());
  }

  /**
   * What the map shows, as short texts: the `band`, the `plane`, and as `at` the tile in the middle and the zoom. Each is
   * undefined while it is what the map starts with.
   */
  get state() {
    const {x, y, zoom} = this.#view.place ?? {};
    return {
      band: this.#band === BANDS[0].name ? undefined : this.#band,
      plane: this.#plane === 0 ? undefined : String(this.#plane),
      at: zoom === undefined ? undefined : [x.toFixed(1), y.toFixed(1), zoom.toFixed(3)].join(),
    };
  }

  /**
   * Goes to a {@link state}. What makes no sense is left out.
   */
  set state({band, plane, at}) {
    this.#band = BANDS.find(({name}) => name === band)?.name ?? BANDS[0].name;
    this.#plane = PLANES.find(({name}) => String(name) === plane)?.name ?? 0;
    const [x, y, zoom] = (at ?? '').split(',').map(Number);
    this.#places.set(this.#band, x >= 0 && y >= 0 && zoom > 0 && Number.isFinite(x + y + zoom)
        ? {x, y, zoom: Math.min(MAXIMUM_ZOOM, zoom)} : undefined);
    this.#tip.close();
    this.#render(true);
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
   * Forgets the pointer and needs no more images, for when the map is hidden.
   */
  leave() {
    atlas.unfollow(this.#redraw);
    clearTimeout(this.#resting);
    this.#view.leave();
    this.#tip.close();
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
    this.#report();
  }

  #report() {
    clearTimeout(this.#resting);
    this.#resting = setTimeout(this.#moved, REST_MILLIS);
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

    const markers = inBand.filter(({bot}) => bot.position.plane === this.#plane).map(({bot}) => markerOf(bot));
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
}

function markerOf(bot) {
  const {position: {x, y}, activity} = bot;
  return {bot, x, y, draw: (context, left, top, radius) => drawMark(context, left, top, radius, activity)};
}

function countBy(bots, valueOf) {
  const counts = new Map();
  for (const bot of bots) {
    counts.set(valueOf(bot), (counts.get(valueOf(bot)) ?? 0) + 1);
  }
  return counts;
}

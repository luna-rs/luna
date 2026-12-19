import {create} from './dom.js';

/**
 * The parts of the world that have a map of their own. The server has images of those in its DashboardMapBand. Their
 * `bounds` are for when the images are missing. Instances are copies of other places, made while somebody is in them,
 * so they have no image and their map covers the bots that are there.
 */
export const BANDS = [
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

/**
 * How much of the ground floor shows under the other planes.
 */
const GROUND_OPACITY = 0.35;

/**
 * How many tiles there are around the bots on a map without an image.
 */
const MARGIN = 64;

/**
 * Finds the name of the band that a tile is in.
 */
export function bandOf(position) {
  return BANDS.find(band => band.holds(position)).name;
}

/**
 * The images of the world, which every map on the dashboard shares, because they take a lot of memory once decoded.
 */
class Atlas {

  /**
   * The server's list of images, or undefined until it has answered.
   */
  #listing;

  /**
   * Whether the next {@link load} asks the server for its list.
   */
  #listingDue = true;

  /**
   * The images that were asked for, by file name. One that failed stays here until {@link refresh}.
   */
  #images = new Map();

  #followers = new Set();

  /**
   * Whether the server said that it has no images.
   */
  get empty() {
    return this.#listing?.length === 0;
  }

  /**
   * Calls a function whenever there is more to show, until {@link unfollow}.
   */
  follow(changed) {
    this.#followers.add(changed);
  }

  unfollow(changed) {
    this.#followers.delete(changed);
  }

  /**
   * Gives everything that is missing another chance, for when somebody opens a map.
   */
  refresh() {
    this.#listingDue = true;
    for (const [file, image] of this.#images) {
      if (image.complete && image.naturalWidth === 0) {
        this.#images.delete(file);
      }
    }
  }

  /**
   * Asks the server which images it has, if that is not known. Maps call this with each update, so that they get their
   * images as soon as the server answers again.
   */
  async load() {
    if (!this.#listingDue) {
      return;
    }
    this.#listingDue = false;
    try {
      const response = await fetch('/api/map');
      if (response.ok) {
        this.#listing = (await response.json()).images;
        this.#changed();
        return;
      }
    } catch {
      // The server did not answer.
    }
    this.#listingDue = true;
  }

  /**
   * Finds the tiles that a band covers.
   *
   * @param band The band's name.
   * @param positions The tiles of the bots there, which tell where an instance is.
   */
  boundsOf(band, positions) {
    return this.#imagesOf(band)[0] ?? BANDS.find(({name}) => name === band).bounds ?? boundsAround(positions);
  }

  /**
   * Finds what to draw of a band and plane, as the `images` of a scene of {@link MapView}: the plane, and the ground
   * floor under it. An image that is not there yet is left out and starts to load.
   */
  layers(band, plane) {
    const images = this.#imagesOf(band);
    return [...new Set([0, plane])]
        .map(shown => images.find(image => image.plane === shown))
        .filter(bounds => bounds !== undefined)
        .map(bounds => ({bounds, image: this.#load(bounds.file), opacity: bounds.plane === plane ? 1 : GROUND_OPACITY}))
        .filter(({image}) => image.naturalWidth > 0);
  }

  #imagesOf(band) {
    return this.#listing?.filter(image => image.band === band) ?? [];
  }

  #load(file) {
    let image = this.#images.get(file);
    if (!image) {
      image = create('img', {src: `/api/map/${encodeURIComponent(file)}`});
      image.addEventListener('load', () => this.#changed());
      image.addEventListener('error', () => {
        // New images have other names, so the list may be out of date.
        this.#listingDue = true;
      });
      this.#images.set(file, image);
    }
    return image;
  }

  #changed() {
    this.#followers.forEach(changed => changed());
  }
}

export const atlas = new Atlas();

function boundsAround(positions) {
  if (positions.length === 0) {
    return {minX: 6400, minY: 0, maxX: 6527, maxY: 127};
  }
  const xs = positions.map(({x}) => x);
  const ys = positions.map(({y}) => y);
  return {
    minX: Math.min(...xs) - MARGIN,
    minY: Math.min(...ys) - MARGIN,
    maxX: Math.max(...xs) + MARGIN,
    maxY: Math.max(...ys) + MARGIN,
  };
}

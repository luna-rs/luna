/**
 * The most pixels a tile can take on each side.
 */
export const MAXIMUM_ZOOM = 32;

/**
 * How far from a marker the pointer still counts as on it, in pixels.
 */
const REACH = 12;

/**
 * How far the pointer may move between pressing and letting go for it to be a click, in pixels.
 */
const CLICK_SLACK = 4;

/**
 * How many tiles lie between the lines of the grid, which is the size of a region.
 */
const GRID = 64;

/**
 * A map on a canvas that can be dragged and zoomed. Positions are tiles, with north up, and a tile's middle is half a
 * tile from its position. Where there is no image, it shows a grid.
 */
export class MapView {

  #canvas;

  #context;

  #listener;

  #width = 0;

  #height = 0;

  /**
   * The position in the middle of the canvas, and the pixels along the side of a tile.
   */
  #place;

  /**
   * Whether the map shows everything because nobody moved it, so that it goes on doing so in another size.
   */
  #fitted = true;

  #scene = {bounds: undefined, images: [], markers: []};

  /**
   * Where the pointer is on the canvas, or undefined while it is elsewhere.
   */
  #pointer;

  /**
   * Where the map or a marker on it was grabbed, while it is.
   */
  #grabbed;

  #frame;

  #sizes = new ResizeObserver(() => this.#resize());

  /**
   * Whether the mouse wheel zooms. A map on a page that scrolls has to leave it alone.
   */
  wheel = true;

  /**
   * @param canvas The canvas, whose size its styles set.
   * @param listener Has these methods: `hovered(markers, point)` with the markers under the pointer, which may be none,
   *     `clicked(markers, point)`, and `moved()` when somebody moves the map. A map whose markers can be dragged also has
   *     `grabbed(marker)`, which returns what to tell about it: `pull(x, y)` with each position it is dragged to, and
   *     `drop()` when it is let go. If it returns undefined, the map is dragged instead.
   */
  constructor(canvas, listener) {
    this.#canvas = canvas;
    this.#context = canvas.getContext('2d');
    this.#listener = listener;
    this.#sizes.observe(canvas);
    canvas.addEventListener('wheel', event => this.#wheel(event), {passive: false});
    canvas.addEventListener('pointerdown', event => this.#press(event));
    canvas.addEventListener('pointermove', event => this.#move(event));
    canvas.addEventListener('pointerup', event => this.#release(event));
    canvas.addEventListener('pointercancel', () => this.#letGo());
    canvas.addEventListener('pointerleave', () => this.leave());
    canvas.addEventListener('keydown', event => this.#key(event));
  }

  /**
   * Where the map is, for putting it back there later: the position in the middle and the pixels along the side of a
   * tile. Undefined while it shows everything.
   */
  get place() {
    return this.#fitted ? undefined : this.#place;
  }

  /**
   * The pixels along the side of a tile, or 0 before the map was drawn.
   */
  get zoomed() {
    return this.#place?.zoom ?? 0;
  }

  /**
   * Shows a part of the world.
   *
   * @param scene What to show. Its `bounds` are the tiles from `minX, minY` to `maxX, maxY` that the map stays on. Its
   *     `images` are drawn over each other, and each has an `image` that has loaded, its `bounds` and its `opacity`. Its
   *     `markers` each have the `x` and `y` of their tile and a function `draw(context, x, y, radius)`. A function
   *     `under(context, pointOf)`, if there is one, draws below the markers, and `pointOf(x, y)` tells it where the
   *     middle of a tile is on the canvas. With `plain` there is no grid.
   * @param place Where to go, as {@link place} gave it, or undefined to see everything.
   */
  go(scene, place) {
    this.#scene = scene;
    this.#place = place;
    this.#fitted = place === undefined;
    this.redraw();
  }

  /**
   * Puts a tile in the middle, without reporting that the map moved.
   *
   * @param x The tile, which may be a fraction on the way from one to the next.
   * @param y The tile.
   * @param zoom The pixels along the side of a tile.
   */
  center(x, y, zoom) {
    this.#place = {x: x + 0.5, y: y + 0.5, zoom};
    this.#fitted = false;
    if (this.#grabbed) {
      // Somebody who starts to drag goes on from here.
      this.#grabbed.place = this.#place;
    }
    this.redraw();
  }

  /**
   * Ends everything that would go on after the canvas is gone.
   */
  close() {
    this.#sizes.disconnect();
    cancelAnimationFrame(this.#frame);
  }

  /**
   * Changes what is shown without moving the map.
   *
   * @param scene As for {@link go}.
   */
  update(scene) {
    this.#scene = scene;
    this.redraw();
  }

  /**
   * Shows everything.
   */
  fit() {
    this.#place = undefined;
    this.#fitted = true;
    this.#moved();
  }

  /**
   * Zooms in on the middle, or out of it with a factor below 1.
   */
  zoom(factor) {
    this.#zoomAt(factor, {x: this.#width / 2, y: this.#height / 2});
  }

  /**
   * Forgets the pointer, for when the map is hidden from under it.
   */
  leave() {
    this.#pointer = undefined;
    this.#letGo();
  }

  redraw() {
    this.#frame ??= requestAnimationFrame(() => {
      this.#frame = undefined;
      this.#draw();
    });
  }

  #resize() {
    this.#width = this.#canvas.clientWidth;
    this.#height = this.#canvas.clientHeight;
    if (this.#fitted) {
      this.#place = undefined;
    }
    this.#draw();
  }

  /**
   * Gives the canvas a pixel for each one on the screen. That also changes without a resize, when the window moves to
   * a monitor with another scale. Setting the size clears the canvas, so this is part of drawing it.
   */
  #fitPixels() {
    const width = Math.round(this.#width * devicePixelRatio);
    const height = Math.round(this.#height * devicePixelRatio);
    if (this.#canvas.width !== width || this.#canvas.height !== height) {
      this.#canvas.width = width;
      this.#canvas.height = height;
    }
  }

  #draw() {
    const {bounds, images, markers, under, plain} = this.#scene;
    if (!bounds || this.#width === 0 || this.#height === 0) {
      return;
    }
    this.#place ??= this.#everything(bounds);
    this.#fitPixels();
    const context = this.#context;
    context.setTransform(devicePixelRatio, 0, 0, devicePixelRatio, 0, 0);
    context.clearRect(0, 0, this.#width, this.#height);
    if (!plain) {
      this.#drawGrid();
    }
    const {zoom} = this.#place;
    for (const {image, bounds: {minX, minY, maxX, maxY}, opacity} of images) {
      const {x, y} = this.#pointOf(minX, maxY + 1);
      const width = (maxX - minX + 1) * zoom;
      context.globalAlpha = opacity;
      // Tiles stay sharp once they are larger than in the image.
      context.imageSmoothingEnabled = width * devicePixelRatio < image.naturalWidth;
      context.imageSmoothingQuality = 'high';
      context.drawImage(image, x, y, width, (maxY - minY + 1) * zoom);
    }
    context.globalAlpha = 1;
    if (under) {
      context.save();
      under(context, (x, y) => this.#pointOf(x + 0.5, y + 0.5));
      context.restore();
    }
    const radius = this.#radius;
    for (const marker of markers) {
      const {x, y} = this.#pointOf(marker.x + 0.5, marker.y + 0.5);
      if (x > -radius && y > -radius && x < this.#width + radius && y < this.#height + radius) {
        marker.draw(context, x, y, radius);
      }
    }
    this.#hover();
  }

  #drawGrid() {
    const context = this.#context;
    const first = this.#tileAt({x: 0, y: this.#height});
    const last = this.#tileAt({x: this.#width, y: 0});
    let step = GRID;
    while (step * this.#place.zoom < 24) {
      step *= 2;
    }
    context.beginPath();
    for (let x = Math.ceil(first.x / step) * step; x <= last.x; x += step) {
      const left = Math.round(this.#pointOf(x, 0).x) + 0.5;
      context.moveTo(left, 0);
      context.lineTo(left, this.#height);
    }
    for (let y = Math.ceil(first.y / step) * step; y <= last.y; y += step) {
      const top = Math.round(this.#pointOf(0, y).y) + 0.5;
      context.moveTo(0, top);
      context.lineTo(this.#width, top);
    }
    context.strokeStyle = '#303030';
    context.lineWidth = 1;
    context.stroke();
  }

  get #radius() {
    return Math.min(9, Math.max(5, this.#place.zoom * 0.45));
  }

  #everything({minX, minY, maxX, maxY}) {
    const width = maxX - minX + 1;
    const height = maxY - minY + 1;
    return {
      x: minX + width / 2,
      y: minY + height / 2,
      zoom: Math.min(MAXIMUM_ZOOM, 0.97 * Math.min(this.#width / width, this.#height / height)),
    };
  }

  #pointOf(x, y) {
    const place = this.#place;
    return {x: this.#width / 2 + (x - place.x) * place.zoom, y: this.#height / 2 - (y - place.y) * place.zoom};
  }

  #tileAt(point) {
    const {x, y, zoom} = this.#place;
    return {x: x + (point.x - this.#width / 2) / zoom, y: y - (point.y - this.#height / 2) / zoom};
  }

  /**
   * Zooms while the tile at a point stays where it is.
   */
  #zoomAt(factor, point) {
    if (!this.#place) {
      return;
    }
    const least = this.#everything(this.#scene.bounds).zoom / 2;
    const zoom = Math.min(MAXIMUM_ZOOM, Math.max(least, this.#place.zoom * factor));
    const tile = this.#tileAt(point);
    this.#goTo(tile.x - (point.x - this.#width / 2) / zoom, tile.y + (point.y - this.#height / 2) / zoom, zoom);
  }

  #goTo(x, y, zoom) {
    const {minX, minY, maxX, maxY} = this.#scene.bounds;
    this.#place = {x: Math.min(maxX + 1, Math.max(minX, x)), y: Math.min(maxY + 1, Math.max(minY, y)), zoom};
    this.#fitted = false;
    this.#moved();
  }

  #moved() {
    this.#listener.moved();
    this.redraw();
  }

  #wheel(event) {
    if (!this.wheel) {
      return;
    }
    event.preventDefault();
    const delta = event.deltaMode === WheelEvent.DOM_DELTA_PIXEL ? event.deltaY : event.deltaY * 33;
    this.#zoomAt(2 ** (Math.max(-200, Math.min(200, -delta)) / 200), {x: event.offsetX, y: event.offsetY});
  }

  #press(event) {
    if (this.#grabbed || event.button !== 0 || !this.#place) {
      return;
    }
    const point = {x: event.offsetX, y: event.offsetY};
    this.#canvas.setPointerCapture(event.pointerId);
    const [marker] = this.#markersAt(point);
    const tile = this.#tileAt(point);
    this.#grabbed = {
      id: event.pointerId,
      point,
      place: this.#place,
      dragged: false,
      // The marker keeps its distance to the pointer, so that it does not jump.
      offset: marker && {x: marker.x - tile.x, y: marker.y - tile.y},
      hold: marker && this.#listener.grabbed?.(marker),
    };
  }

  #move(event) {
    const grabbed = this.#grabbed;
    if (grabbed && grabbed.id !== event.pointerId) {
      return;
    }
    this.#pointer = {x: event.offsetX, y: event.offsetY};
    if (!grabbed) {
      this.#hover();
      return;
    }
    const right = this.#pointer.x - grabbed.point.x;
    const down = this.#pointer.y - grabbed.point.y;
    if (!grabbed.dragged && Math.hypot(right, down) <= CLICK_SLACK) {
      return;
    }
    grabbed.dragged = true;
    this.#canvas.classList.add('dragged');
    if (grabbed.hold) {
      if (!this.#place) {
        // The next frame decides where the map is.
        return;
      }
      const tile = this.#tileAt(this.#pointer);
      grabbed.hold.pull(tile.x + grabbed.offset.x, tile.y + grabbed.offset.y);
      return;
    }
    const {x, y, zoom} = grabbed.place;
    this.#goTo(x - right / zoom, y + down / zoom, zoom);
  }

  #release(event) {
    const grabbed = this.#grabbed;
    if (grabbed?.id !== event.pointerId) {
      return;
    }
    this.#letGo();
    if (!grabbed.dragged) {
      this.#listener.clicked(this.#markersAt(grabbed.point), grabbed.point);
    }
  }

  #letGo() {
    const hold = this.#grabbed?.hold;
    this.#grabbed = undefined;
    hold?.drop();
    this.#canvas.classList.remove('dragged');
    this.redraw();
  }

  #key(event) {
    if (event.ctrlKey || event.altKey || event.metaKey || !this.#place) {
      return;
    }
    const {x, y, zoom} = this.#place;
    const step = 80 / zoom;
    const actions = {
      ArrowLeft: () => this.#goTo(x - step, y, zoom),
      ArrowRight: () => this.#goTo(x + step, y, zoom),
      ArrowUp: () => this.#goTo(x, y + step, zoom),
      ArrowDown: () => this.#goTo(x, y - step, zoom),
      '+': () => this.zoom(1.5),
      '=': () => this.zoom(1.5),
      '-': () => this.zoom(1 / 1.5),
      0: () => this.fit(),
    };
    if (Object.hasOwn(actions, event.key)) {
      event.preventDefault();
      actions[event.key]();
    }
  }

  /**
   * Reports what is under the pointer, which also changes when a marker moves.
   */
  #hover() {
    const point = this.#pointer;
    const markers = point && this.#place && !this.#grabbed ? this.#markersAt(point) : [];
    this.#canvas.classList.toggle('over', markers.length > 0);
    this.#listener.hovered(markers, point);
  }

  /**
   * Finds the marker nearest to a point, and every other one on the same tile. A marker may be between two tiles.
   */
  #markersAt(point) {
    let nearest;
    let least = REACH;
    for (const marker of this.#scene.markers) {
      const {x, y} = this.#pointOf(marker.x + 0.5, marker.y + 0.5);
      const distance = Math.hypot(x - point.x, y - point.y);
      if (distance <= least) {
        nearest = marker;
        least = distance;
      }
    }
    const tile = ({x, y}) => `${Math.round(x)} ${Math.round(y)}`;
    return nearest ? this.#scene.markers.filter(marker => tile(marker) === tile(nearest)) : [];
  }
}

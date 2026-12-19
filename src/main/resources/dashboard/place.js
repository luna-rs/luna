import {atlas, bandOf} from './atlas.js';
import {label, setText} from './dom.js';
import {drawMark} from './marks.js';
import {isWalked, routeIn} from './route.js';
import {BotTip} from './tip.js';
import {MapView} from './view.js';

/**
 * The pixels along the side of a tile while the map follows the bot. The images have two pixels for a tile, so it would
 * look blocky much closer.
 */
const FOLLOW_ZOOM = 8;

/**
 * How long the bot's marker takes to its next tile, in milliseconds, which is the time between two updates.
 */
const STEP_MILLIS = 1200;

/**
 * The most tiles that a bot can have walked between two updates. Anything farther was a teleport.
 */
const LONGEST_STEP = 8;

/**
 * How many places the bot's trail has.
 */
const TRAIL_LENGTH = 60;

/**
 * Neither is a color of the ground, whose walls are white, and the route is dashed as well.
 */
const TRAIL_COLOR = '#ff6ad5';
const ROUTE_COLOR = '#ffe14d';

const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');

/**
 * Where the bot is: a map that follows it, with its trail, the route it planned and the bots around it.
 */
export class PlacePanel {

  #title;

  #position;

  #follow;

  #note;

  #view;

  #tip;

  /**
   * The last thing that was shown, to leave it alone when it is shown again.
   */
  #detail;

  /**
   * The bot's row in the fleet when it was last seen, or undefined before the first time.
   */
  #bot;

  /**
   * The step that the bot's marker is on: the tiles it goes `from` and `to`, and when it `started`.
   */
  #step;

  /**
   * Where the bot was, with the oldest first. Each place has its tile, `plane` and `band`, and `broken` if the bot did
   * not walk there from the one before.
   */
  #trail = [];

  /**
   * The trip that the bot is on, as {@link routeIn} gives it, and the tile where the page first saw the bot on it. That
   * tile is undefined if the bot was on its way before.
   */
  #route;

  #routeStart;

  /**
   * The markers of the other bots on this band and plane.
   */
  #neighbors = [];

  #following = true;

  /**
   * What the map was last centered on, while it follows the bot.
   */
  #center;

  #zoom = FOLLOW_ZOOM;

  /**
   * Whether the next place does not follow on from the last one, because updates are missing in between.
   */
  #interrupted = true;

  #frame;

  #redraw = () => this.#show();

  constructor(elements) {
    const canvas = elements.getElementById('bot-map');
    this.#title = elements.getElementById('place');
    this.#position = elements.getElementById('place-position');
    this.#follow = elements.getElementById('bot-map-follow');
    this.#note = elements.getElementById('bot-map-note');
    this.#tip = new BotTip(elements.getElementById('bot-map-tip'), canvas);
    this.#view = new MapView(canvas, {
      hovered: (markers, point) => this.#tip.hover(markers.map(marker => marker.bot), point),
      clicked: (markers, point) => this.#tip.click(markers.map(marker => marker.bot), point),
      moved: () => this.#moved(),
    });
    this.#view.wheel = false;
    this.#follow.addEventListener('click', () => this.#setFollowing(!this.#following));
    elements.getElementById('bot-map-zoom-in').addEventListener('click', () => this.#view.zoom(1.5));
    elements.getElementById('bot-map-zoom-out').addEventListener('click', () => this.#view.zoom(1 / 1.5));
    atlas.follow(this.#redraw);
    atlas.refresh();
  }

  show(detail) {
    if (detail === this.#detail) {
      return;
    }
    this.#detail = detail;
    atlas.load();
    const {bot, recent: {log}} = detail;
    setText(this.#title, bot.subZone ?? bot.zone ? label(bot.subZone ?? bot.zone) : 'Outside every zone');
    setText(this.#position, `${bot.position.x}, ${bot.position.y}, ${bot.position.plane}`);
    this.#goTo(bot);
    this.#plan(log);
    this.#interrupted = false;
    this.#show();
  }

  /**
   * Shows the other bots. Where this one is comes with {@link show}, just before.
   */
  showFleet({bots}) {
    if (this.#interrupted) {
      return;
    }
    const {username, position: {plane}} = this.#bot;
    const band = bandOf(this.#bot.position);
    this.#neighbors = bots
        .filter(bot => bot.username !== username && bot.position.plane === plane && bandOf(bot.position) === band)
        .map(bot => ({
          bot,
          x: bot.position.x,
          y: bot.position.y,
          draw: (context, x, y, radius) => drawMark(context, x, y, 0.7 * radius, bot.activity),
        }));
    this.#show();
  }

  /**
   * Stops where the bot was last seen. Its next session has nothing to do with this one's trip.
   */
  loggedOut() {
    this.reconnected();
    this.#route = undefined;
  }

  /**
   * The stream was opened again, and updates may be missing.
   */
  reconnected() {
    this.#interrupted = true;
  }

  close() {
    cancelAnimationFrame(this.#frame);
    atlas.unfollow(this.#redraw);
    this.#view.close();
  }

  /**
   * Moves the bot to where it is now.
   */
  #goTo(bot) {
    const {x, y, plane} = bot.position;
    const band = bandOf(bot.position);
    const last = this.#trail.at(-1);
    const elsewhere = last === undefined || band !== last.band || plane !== last.plane;
    const broken = elsewhere || this.#interrupted
        || Math.max(Math.abs(x - last.x), Math.abs(y - last.y)) > LONGEST_STEP;
    const from = broken || reducedMotion.matches ? {x, y} : this.#place(performance.now());
    this.#bot = bot;
    this.#step = {from, to: {x, y}, started: performance.now()};
    if (broken || x !== last.x || y !== last.y) {
      this.#trail.push({x, y, plane, band, broken});
      this.#trail.splice(0, this.#trail.length - TRAIL_LENGTH);
    }
    if (elsewhere) {
      // Whatever somebody was looking at is not on this map.
      this.#neighbors = [];
      this.#tip.close();
      this.#view.center(x, y, this.#zoom);
    }
  }

  /**
   * Where the bot's marker is at a moment, which is between two tiles while it walks.
   */
  #place(now) {
    const {from, to, started} = this.#step;
    const way = Math.min(1, (now - started) / STEP_MILLIS);
    return {x: from.x + way * (to.x - from.x), y: from.y + way * (to.y - from.y)};
  }

  #plan(log) {
    const route = routeIn(log, this.#route);
    if (route !== this.#route) {
      this.#route = route;
      // On a plan with one leg the bot cannot be past it. Otherwise it is only known to be at the start of a new one.
      const atStart = !this.#interrupted || route?.legs.length === 1;
      this.#routeStart = atStart ? this.#bot.position : undefined;
    }
  }

  #setFollowing(following) {
    this.#following = following;
    this.#zoom = FOLLOW_ZOOM;
    this.#show();
  }

  /**
   * Stops following when somebody moves the map, but not when they only zoom.
   */
  #moved() {
    this.#tip.close();
    const place = this.#view.place;
    const centered = place !== undefined && this.#center !== undefined
        && Math.hypot(place.x - this.#center.x - 0.5, place.y - this.#center.y - 0.5) < 0.001;
    if (this.#following && centered) {
      this.#zoom = place.zoom;
    } else {
      this.#following = false;
    }
    this.#show();
  }

  /**
   * Draws the map, and again with every frame until the bot's marker has arrived.
   */
  #show() {
    if (this.#bot === undefined) {
      return;
    }
    cancelAnimationFrame(this.#frame);
    const now = performance.now();
    const place = this.#place(now);
    const {plane} = this.#bot.position;
    const band = bandOf(this.#bot.position);
    this.#follow.ariaPressed = this.#following;
    this.#note.hidden = !atlas.empty;
    this.#view.update({
      bounds: atlas.boundsOf(band, [this.#bot.position]),
      images: atlas.layers(band, plane),
      markers: [...this.#neighbors, {
        ...place,
        bot: this.#bot,
        draw: (context, x, y, radius) => drawMark(context, x, y, 1.2 * radius, this.#bot.activity),
      }],
      under: (context, pointOf) => {
        this.#drawRoute(context, pointOf, {plane, band});
        this.#drawTrail(context, pointOf, {plane, band}, place);
      },
    });
    if (this.#following) {
      this.#center = place;
      this.#view.center(place.x, place.y, this.#zoom);
    }
    if (now - this.#step.started < STEP_MILLIS && (place.x !== this.#step.to.x || place.y !== this.#step.to.y)) {
      this.#frame = requestAnimationFrame(this.#redraw);
    }
  }

  /**
   * Draws the way the bot came, which fades with age. Its last part ends at the marker.
   */
  #drawTrail(context, pointOf, {plane, band}, place) {
    for (let index = 1; index < this.#trail.length; index++) {
      const before = this.#trail[index - 1];
      const {x, y, broken, ...at} = this.#trail[index];
      if (!broken && at.plane === plane && at.band === band) {
        const end = index === this.#trail.length - 1 ? place : {x, y};
        const age = this.#trail.length - index;
        strokeLine(context, [pointOf(before.x, before.y), pointOf(end.x, end.y)],
            {color: TRAIL_COLOR, width: 2.5, opacity: 0.9 * (1 - age / (TRAIL_LENGTH + 1))});
      }
    }
  }

  /**
   * Draws the planned route as a dashed line to a flag. A trip by ladder or teleport has gaps.
   */
  #drawRoute(context, pointOf, {plane, band}) {
    if (this.#route === undefined) {
      return;
    }
    const isHere = tile => tile.plane === plane && bandOf(tile) === band;
    const stops = [...this.#routeStart ? [this.#routeStart] : [], ...this.#route.legs];
    for (let index = 1; index < stops.length; index++) {
      const [from, to] = [stops[index - 1], stops[index]];
      if (isHere(from) && isHere(to) && isWalked(from, to)) {
        strokeLine(context, [pointOf(from.x, from.y), pointOf(to.x, to.y)],
            {color: ROUTE_COLOR, width: 2.5, opacity: 1, dash: [7, 6]});
      }
    }
    const end = stops.at(-1);
    if (isHere(end)) {
      drawFlag(context, pointOf(end.x, end.y));
    }
  }
}

/**
 * Draws a line with a dark edge, which keeps it visible on any ground.
 */
function strokeLine(context, [from, to], {color, width, opacity, dash = []}) {
  context.globalAlpha = opacity;
  context.lineCap = 'round';
  context.setLineDash(dash);
  for (const [style, extra] of [['#0b0b0b', 2], [color, 0]]) {
    context.beginPath();
    context.moveTo(from.x, from.y);
    context.lineTo(to.x, to.y);
    context.strokeStyle = style;
    context.lineWidth = width + extra;
    context.stroke();
  }
  context.setLineDash([]);
  context.globalAlpha = 1;
}

/**
 * Draws a flag whose pole stands on a point.
 */
function drawFlag(context, {x, y}) {
  context.beginPath();
  context.moveTo(x, y);
  context.lineTo(x, y - 20);
  context.lineTo(x + 13, y - 15);
  context.lineTo(x, y - 10);
  context.lineJoin = 'round';
  for (const [style, width] of [['#0b0b0b', 5], [ROUTE_COLOR, 2]]) {
    context.strokeStyle = style;
    context.lineWidth = width;
    context.stroke();
  }
  context.fillStyle = ROUTE_COLOR;
  context.fill();
}

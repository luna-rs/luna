/**
 * How the bot's log starts a line about a trip.
 */
const TRIP = 'WebWalk: ';

/**
 * How it starts the lines that can end a trip. A script that is paused or stopped on the way says nothing about its trip.
 */
const ENDINGS = [TRIP, 'Pausing script ', 'Terminating script '];

/**
 * The plan of a trip in a line about it, as the server's WebWalkPlan.toString() writes it.
 */
const PLAN = /WebWalkPlan\(cost=.*, legs=(.*)\)$/;

/**
 * Whether a bot can walk a leg from tile to tile, by the server's EdgeType. On the others it jumps.
 */
const WALKED = {
  WALK: true,
  DOOR: true,
  GATE: true,
  CURTAIN: true,
  CROSSING: true,
  LADDER: false,
  STAIR: false,
  TRAPDOOR: false,
  ENTRANCE: false,
  SHIP: false,
  TELEPORT: false,
  FAIRY_RING: false,
};

/**
 * The most tiles between the two sides of a crossing that a bot walks through, such as a toll gate. Others lead to
 * another part of the world.
 */
const LONGEST_CROSSING = 8;

/**
 * Finds the trip that a bot is on. A line with a plan starts one, and any other line about a trip ends it, as does one
 * about a script that ends.
 *
 * @param log The lines of the bot's log, with the oldest first. The server leaves out old ones, so a long trip may have
 *     lost its line.
 * @param before What this returned for the log before, or undefined.
 * @returns {{line: {time: number, text: string}, legs: {type: string, x: number, y: number, plane: number}[]}|undefined}
 *     The line with the plan, and the type of each leg with the tile it ends on. Undefined while the bot is on no trip
 *     that is known of.
 */
export function routeIn(log, before) {
  const line = log.findLast(({text}) => ENDINGS.some(start => text.startsWith(start)));
  if (line === undefined || line.time === before?.line.time && line.text === before.line.text) {
    return before;
  }
  const legs = legsIn(line.text);
  return legs.length > 0 ? {line, legs} : undefined;
}

/**
 * Tells whether a bot walks from a tile to the end of the next leg, rather than jump there.
 */
export function isWalked(from, {type, x, y}) {
  const tiles = Math.max(Math.abs(x - from.x), Math.abs(y - from.y));
  return (WALKED[type] ?? false) && (type !== 'CROSSING' || tiles <= LONGEST_CROSSING);
}

/**
 * Reads the legs of a plan such as `WebWalkPlan(cost=45.0, legs=WALK(2611,3324,0) > DOOR(2610,3324,0))`. There are none
 * in a line without a plan.
 */
function legsIn(text) {
  const legs = PLAN.exec(text)?.[1] ?? '';
  return [...legs.matchAll(/([A-Z_]+)\((\d+),(\d+),(\d+)\)/g)].map(([, type, x, y, plane]) =>
      ({type, x: Number(x), y: Number(y), plane: Number(plane)}));
}

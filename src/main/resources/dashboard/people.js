/**
 * How many levels a column of the heatmap covers.
 */
export const BAND = 10;

/**
 * The bands of levels, by their first level: 1 to 9, 10 to 19 and so on up to 90 to 99.
 */
export const BANDS = Array.from({length: 10}, (_, band) => ({
  from: Math.max(1, band * BAND),
  until: band * BAND + BAND - 1,
}));

const HIGHEST_COMBAT = 126;

/**
 * Counts the bots in each band of levels.
 *
 * @param bots The bots, each with its `levels`.
 * @param skill The place of the skill in them.
 * @returns {number[]} One number for each of {@link BANDS}.
 */
export function levelBands(bots, skill) {
  const counts = BANDS.map(() => 0);
  bots.forEach(({levels}) => counts[Math.floor(levels[skill] / BAND)]++);
  return counts;
}

/**
 * Counts the bots by their combat level, ten levels at a time.
 *
 * @returns {{from: number, until: number, count: number}[]}
 */
export function combatBands(bots) {
  const bands = [];
  for (let from = 0; from <= HIGHEST_COMBAT; from += BAND) {
    bands.push({from: Math.max(3, from), until: Math.min(HIGHEST_COMBAT, from + BAND - 1), count: 0});
  }
  bots.forEach(({combatLevel}) => bands[Math.floor(combatLevel / BAND)].count++);
  return bands;
}

/**
 * Adds up the levels of a bot.
 */
export function totalOf({levels}) {
  return levels.reduce((sum, level) => sum + level, 0);
}

/**
 * Finds the bots with the highest value. Equal ones are in the order of their names and share a rank.
 *
 * @param bots The bots.
 * @param valueOf Reads the value.
 * @param most How many to find.
 * @returns {{bot: object, value: number, rank: number}[]}
 */
export function leaders(bots, valueOf, most) {
  const sorted = bots.map(bot => ({bot, value: valueOf(bot)}))
      .sort((a, b) => b.value - a.value || (a.bot.username < b.bot.username ? -1 : 1)).slice(0, most);
  sorted.forEach((entry, index) => {
    const before = sorted[index - 1];
    entry.rank = before?.value === entry.value ? before.rank : index + 1;
  });
  return sorted;
}

/**
 * Sums up the bots of each personality, starting with the most common one.
 *
 * @returns {{personality: string, bots: number, online: number, combat: number, total: number, wealth: number}[]} The
 *     levels are averages, and the wealth is that of the bot in the middle.
 */
export function byPersonality(bots) {
  const groups = Map.groupBy(bots, ({personality}) => personality);
  return [...groups].map(([personality, group]) => ({
    personality,
    bots: group.length,
    online: group.filter(({online}) => online).length,
    combat: average(group.map(({combatLevel}) => combatLevel)),
    total: average(group.map(totalOf)),
    wealth: median(group.map(({wealth}) => wealth)),
  })).sort((a, b) => b.bots - a.bots || (a.personality < b.personality ? -1 : 1));
}

function average(values) {
  return values.reduce((sum, value) => sum + value, 0) / values.length;
}

export function median(values) {
  return values.toSorted((a, b) => a - b)[Math.floor(values.length / 2)];
}

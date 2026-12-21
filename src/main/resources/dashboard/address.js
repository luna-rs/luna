/**
 * The views and the path of each in the part of the address after the `#`. Any other path is the home page.
 */
const PATHS = {
  home: '/',
  map: '/map',
  bosses: '/bosses',
  population: '/population',
  social: '/social',
  history: '/history',
  health: '/health',
  economy: '/economy',
  item: '/item',
};

/**
 * Finds out what an address leads to: `#/bot/<username>` to one `bot`, and any other to a `view`, with what it
 * `asked` to show there. `#/map?zone=VARROCK` is the map with the zone `VARROCK`.
 *
 * @returns {{bot: string}|{view: string, asked: URLSearchParams}}
 */
export function readAddress(hash) {
  const bot = botIn(hash);
  if (bot !== undefined) {
    return {bot};
  }
  const [, path, query] = /^#?([^?]*)\??(.*)$/s.exec(hash);
  const view = Object.keys(PATHS).find(name => PATHS[name] === path) ?? 'home';
  return {view, asked: new URLSearchParams(query)};
}

/**
 * Writes the address of a view.
 *
 * @param view The name of the view.
 * @param state What it shows, as texts by name. What is undefined or empty is left out.
 */
export function writeAddress(view, state) {
  const query = new URLSearchParams(Object.entries(state).filter(([, value]) => value !== undefined && value !== ''));
  // Commas may stand as they are, which is easier to read.
  const text = String(query).replaceAll('%2C', ',');
  return `#${PATHS[view]}${text === '' ? '' : `?${text}`}`;
}

/**
 * Writes the address of the page about one item.
 */
export function addressOfItem(id) {
  return writeAddress('item', {id: String(id)});
}

function botIn(hash) {
  const name = /^#\/bot\/(.+)$/.exec(hash)?.[1];
  try {
    return name && decodeURIComponent(name);
  } catch {
    // Somebody typed a percent sign that escapes nothing.
    return undefined;
  }
}

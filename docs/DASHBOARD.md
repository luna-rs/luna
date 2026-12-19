# Bot dashboard

A small web server inside the game server, for admins who want to see what the bots are doing. It only reads: nothing
on it changes the game. It is off by default.

## Turn it on

Pick a token of at least 32 characters and pass it in the environment, so it never ends up in git:

```bash
export LUNA_DASHBOARD_TOKEN=$(openssl rand -hex 32 | tr -d '\r')
LUNA_DASHBOARD_ENABLED=true ./gradlew run
```

Open http://127.0.0.1:43596 once the server logs `Bot dashboard ready` and sign in with the token, or with the game
account of an [administrator or developer](#signing-in).

| Setting in `data/luna.jsonc` | Variable | Default |
| --- | --- | --- |
| `dashboard.enabled` | `LUNA_DASHBOARD_ENABLED` | `false` |
| `dashboard.bind_address` | `LUNA_DASHBOARD_BIND_ADDRESS` | `127.0.0.1` |
| `dashboard.port` | `LUNA_DASHBOARD_PORT` | `43596` |
| `dashboard.token` | `LUNA_DASHBOARD_TOKEN` | empty |
| `dashboard.token_login` | `LUNA_DASHBOARD_TOKEN_LOGIN` | `true` |

The server refuses to start when the dashboard is enabled with a missing or short token, or with the port of another
listener. With `token_login` set to `false` the token signs nobody in and may be left out, and the server refuses to
start if accounts cannot sign in either.

The dashboard speaks plain HTTP. Before you bind it to anything but loopback, put a TLS proxy or a private network in
front of it. Behind a proxy that sends `X-Forwarded-Proto: https`, the session cookie is marked `Secure`.

In a container, set `LUNA_DASHBOARD_BIND_ADDRESS=0.0.0.0` and publish the port, since loopback is only reachable from
inside it.

## The fleet page

The first page lists every online bot and follows them live. Nothing on it changes the game.

* Click a column's title to sort by it, and again to turn the order around. Bots without a value come last.
* Search for parts of a username, activity, script, zone or subzone. Every word has to match.
* Filter by activity, zone and script with the dropdowns, or by clicking a count on the left. Each list counts what the
  search and the other two filters let through, and bots without a value count as `No activity`, `No zone` or
  `No script`. An activity that no bot is doing is listed with a 0.
* The marks before the activities are those of the [map](#the-map).
* Click a row to open the bot at `#/bot/<username>`, or its arrow with the middle mouse button for a new tab.
* The time of the last update is in the top right corner, with a warning once it is more than 5 seconds old. A lost
  connection comes back by itself.

## The map

`#/map`, or `Map` in the header, shows every online bot on the world map and follows them live.

* Drag the map to move it and turn the wheel to zoom. With the keyboard, the arrow keys move it, `+` and `-` zoom and
  `0` shows everything.
* Choose a part of the world and a plane at the top, each with how many bots are there. `Special areas` are places such
  as Zanaris and the minigames, and `Dungeons` is everything underground. `Instances` appears while a bot is in a copy
  of a place that was made for it, such as the Fight Cave. There is no image of those.
* A marker's color and shape say what the bot is doing. Click an activity in the legend to see only the bots doing it.
* Point at a marker for the bot's name and activity, and click it to open the bot. When several bots stand on the tile,
  the click lists them to choose from.
* On the upper planes the ground floor shows through where they are empty.

The images are drawn ahead of time, because that takes several hundred megabytes of memory and about ten seconds that a
running server should not spend on it. The Docker image comes with them. Anywhere else, draw them once:

```bash
./gradlew renderDashboardMap
```

It writes 4 MB to `data/dashboard/map`. The server does not need a restart, only open the map again. Without the images
it is a plain grid, and everything else on it works. Draw them again after switching to another cache.

## The bot page

`#/bot/<username>` shows one bot and follows it live: what it is doing, its goals, what it is trying to get, its items,
stats and mind, and its latest decisions and messages, with the newest first.

* Items show as they look in the game, also as bank notes and in larger stacks. Point at one for its name, its exact
  amount and what it is worth.
* A stack's amount is written as in the game: in full up to 99999, then rounded down to 100K and from ten million on to
  10M. Values are shortened too. Hover over a total for the exact number.
* A script shows its status and how long ago it last started or resumed, with the top of the stack first.
* Placeholders in the bank are faded with a dashed border, and fillers are hatched. The bank is listed as its first tab shows it in
  the game: what is in no tab, then each tab.
* When the bot logs out, the page says so and keeps showing how it was. It goes on by itself when the bot is back.

The name in the address has to be exact, as the fleet page links it.

Every tab that shows the fleet, the map or a bot keeps a connection open, and browsers allow six to one server over
plain HTTP. With six open in one browser, the next tab has to wait until one of them is closed, and so does signing out.

The icons come from the game cache alone. It has no pictures of items, so the server draws one from the item's 3D model
when a browser first asks for it, like the client does. That takes less than a millisecond, and browsers keep the icon
for good. Nothing has to be set up for it. An item whose icon is missing shows its name.

The page is plain HTML, CSS and JavaScript modules, without a build step. The server only sends files that end in `html`,
`js`, `css`, `json`, `svg`, `png` or `ico`, and its policy blocks inline scripts and styles.

## Signing in

* A browser sends `{"username": "<name>", "password": "<password>"}` or `{"token": "<token>"}` to `POST /api/login` and
  gets a session cookie that lasts 12 hours. `POST /api/logout` ends the session, and so does a server restart.
* A script can send `Authorization: Bearer <token>` with every request instead.
* After five failures an address has to wait, first one second and then twice as long each time, up to a minute. Until
  then it gets status 429 with a `Retry-After` header. So does an account, from whatever address somebody tries it.
  Behind a proxy everybody shares the proxy's address, so they share the wait too. Open sessions keep working.
* Somebody who keeps failing on purpose can keep an account waiting, even for the right password. Leave the token on as
  the other way in unless only trusted people can reach the dashboard.

### With a game account

An account can sign in if its **save** has the rights `ADMINISTRATOR` or `DEVELOPER`, it is not banned and it is not a
bot's. Everybody else gets the same answer, `Invalid credentials.`, and the server log only says which address failed.

* `game.developer_usernames`, beta mode and the whitelist do not count by themselves. But the game writes the rights that
  a player has into the save, so **an account that was created in beta mode (`game.runtime_mode` `DEVELOPMENT`) is saved as
  a developer** and can sign in, as can one of the `developer_usernames` after playing once. On a world that others can
  join in beta mode, keep them from reaching the dashboard.
* Rights that change in the game count once the account is saved, which happens when it logs out and every
  `game.autosave_minutes`. Somebody who loses them or is banned stays signed in until their session ends.
* With `game.password_strength` set to `NONE` the game accepts any password, so no account can sign in.

## Routes

Answers are JSON with camelCase names. An error is `{"error": "<what went wrong>"}`.

| Route | Sign in | Answer |
| --- | --- | --- |
| `GET /api/health` | No | `{"ok": true}` |
| `GET /api/login` | No | Which ways to sign in are turned on: `account` and `token`, each `true` or `false` |
| `POST /api/login` | No | The same as `/api/me`, and the session cookie |
| `POST /api/logout` | No | `{"ok": true}` |
| `GET /api/me` | Yes | `signedInWith` (`account`, `token` or `bearer`), the account's `username`, and for a session `expires` in epoch milliseconds |
| `GET /api/bots` | Yes | Every online bot, see below. 503 when the game does not answer within two seconds |
| `GET /api/bots/{username}` | Yes | Everything about one bot, see below. 404 when no bot of exactly that name is online, 503 as above |
| `GET /api/stream` | Yes | The fleet, live, as Server Sent Events. With `?watch=<username>` one bot as well |
| `GET /api/icons` | Yes | How to ask for the icons of items, see below |
| `GET /api/icons/{id}-{version}.png` | Yes | The icon of an item, 32 pixels on each side. 404 for an item or a version that does not exist |
| `GET /api/map` | Yes | The images of the world map, see below |
| `GET /api/map/{file}` | Yes | One of those images, a PNG. Its name changes with its content, so browsers keep it for good |

Every other path is a page from `src/main/resources/dashboard`.

### The fleet

`GET /api/bots` answers with every online bot at one moment. It is at most two game ticks (1.2 seconds) old.

```json
{
  "tick": 1042,
  "time": 1797612479645,
  "bots": [
    {
      "username": "brad_nomad",
      "combatLevel": 3,
      "totalLevel": 30,
      "personality": "NO_LIFE",
      "activity": "TRAINING_SKILLS",
      "script": "MineBotScript",
      "zone": "VARROCK",
      "subZone": "VARROCK_SW_MINE",
      "position": {"x": 3182, "y": 3376, "plane": 0},
      "automation": false
    }
  ],
  "activities": {"TRAINING_SKILLS": 1},
  "zones": {"VARROCK": 1},
  "scripts": {"MineBotScript": 1}
}
```

Times are in epoch milliseconds. `activity`, `script`, `zone` and `subZone` are left out while a bot has none. The last
three objects count the bots in each activity, zone and script. `automation` marks a connected developer account that
runs a script, rather than a server bot. The KDoc of `BotFleetSnapshot` describes every field.

### One bot

`GET /api/bots/{username}` answers with everything the dashboard knows about one bot. Its parts are:

| Property | What it holds |
| --- | --- |
| `tick`, `time` | When it was true |
| `bot` | The bot's row in the fleet |
| `doing` | Its `activity`, its `scripts` from the top of the stack, and its `production` lines |
| `wants` | What it is trying to get: `explicit`, `temporary`, `activity`, `toolUpgrades` and `supplies` |
| `goals` | Its `ambition` and its `aim` |
| `items` | Its `inventory`, `equipment` and `bank` with their values, and its `wealth` |
| `stats` | Its `skills`, hitpoints, prayer, energy and poison |
| `mind` | Its `memory` lines and the scores of its `emotions` |
| `recent` | Its decision `log`, the `chat` it sent and its notable `acquisitions`, each with the oldest first |

The KDoc of `BotDetailSnapshot` shows the whole JSON, and that of the classes beside it describes every field. A field
without a value is left out, as in the fleet. A script has a `status` and a `started` time but not its saved state,
because asking a script for that can change what the bot does. Chat that a bot receives is not recorded.

### The item icons

`GET /api/icons` answers with the version that belongs in the name of every icon, and the items that look different in
larger stacks.

```json
{
  "version": "35129547",
  "stacks": {
    "995": [{"amount": 2, "item": 996}, {"amount": 10000, "item": 1004}]
  }
}
```

A stack of 10,000 coins, which are item 995, therefore has the icon `1004-35129547.png`. The example leaves out the
other items and the steps between 2 and 10,000 coins. The version changes with the item definitions in the cache, and with the
way icons are drawn (`DRAWING` in `ItemIconRenderer`).

### The map images

`GET /api/map` answers with the images that `renderDashboardMap` drew. The list is empty if it never ran.

```json
{
  "images": [
    {
      "file": "surface-0-1c291ca3.png",
      "band": "SURFACE",
      "plane": 0,
      "minX": 2048,
      "minY": 2560,
      "maxX": 3839,
      "maxY": 4031,
      "scale": 2
    }
  ]
}
```

There is one for each `plane` with any ground in each `band`: `SURFACE`, `SPECIAL` and `DUNGEONS`. The other numbers are
the first and last tiles on it and the pixels along the side of a tile. North is up, so tile `x, y` starts
`(x - minX) * scale` pixels from the left and `(maxY - y) * scale` from the top. What the cache leaves empty is
transparent.

### The live stream

```js
const stream = new EventSource('/api/stream?watch=brad_nomad');
stream.addEventListener('fleet', event => showFleet(JSON.parse(event.data)));
stream.addEventListener('bot', event => showBot(JSON.parse(event.data)));
stream.addEventListener('offline', () => showOffline());
```

* A `fleet` event holds the same JSON as `GET /api/bots`. One is sent when the stream opens, then one every two ticks.
* With `?watch=<username>`, a `bot` event with the JSON of `GET /api/bots/{username}` comes just as often. While no bot
  of that name is online, an `offline` event with `{"username": "<username>"}` comes in its place, so a page learns
  within two ticks that a bot logged out or came back.
* A bot is only read while somebody watches it or asks for it, and all streams that watch the same one share the work.
* A browser that is still receiving an event skips the ones that come meanwhile. The `bot` event is sent before the
  `fleet` event, so the larger one never crowds it out.
* A comment every 15 seconds keeps proxies from closing the stream. A lost stream reconnects after three seconds.
* The stream ends when its session does. At most eight streams can be open, and the next one gets status 503.
* `EventSource` reconnects after a lost stream, but gives up on a 401 or 503. Its `error` event has no status, so ask
  `GET /api/me` whether to sign in again.

The server only reads the bots while a stream is open or a request asks for them.

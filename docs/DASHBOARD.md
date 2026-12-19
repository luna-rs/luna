# Bot dashboard

A small web server inside the game server, for admins who want to see what the bots are doing. It only reads: nothing
on it changes the game. It is off by default.

## Turn it on

Pick a token of at least 32 characters and pass it in the environment, so it never ends up in git:

```bash
export LUNA_DASHBOARD_TOKEN=$(openssl rand -hex 32 | tr -d '\r')
LUNA_DASHBOARD_ENABLED=true ./gradlew run
```

Open http://127.0.0.1:43596 once the server logs `Bot dashboard ready` and sign in with the token.

| Setting in `data/luna.jsonc` | Variable | Default |
| --- | --- | --- |
| `dashboard.enabled` | `LUNA_DASHBOARD_ENABLED` | `false` |
| `dashboard.bind_address` | `LUNA_DASHBOARD_BIND_ADDRESS` | `127.0.0.1` |
| `dashboard.port` | `LUNA_DASHBOARD_PORT` | `43596` |
| `dashboard.token` | `LUNA_DASHBOARD_TOKEN` | empty |

The server refuses to start when the dashboard is enabled with a missing or short token, or with the port of another
listener.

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
* Click a row to open the bot at `#/bot/<username>`, or its arrow with the middle mouse button for a new tab.
* The time of the last update is in the top right corner, with a warning once it is more than 5 seconds old. A lost
  connection comes back by itself.

## The bot page

`#/bot/<username>` shows one bot and follows it live: what it is doing, its goals, what it is trying to get, its items,
stats and mind, and its latest decisions and messages, with the newest first.

* Amounts and values are shortened with K and M. Hover over a slot or a total for the exact numbers.
* A script shows its status and how long ago it last started or resumed, with the top of the stack first.
* Placeholders in the bank have a dashed border and fillers are hatched. The bank is listed as its first tab shows it in
  the game: what is in no tab, then each tab.
* When the bot logs out, the page says so and keeps showing how it was. It goes on by itself when the bot is back.

The name in the address has to be exact, as the fleet page links it.

Every tab that shows the fleet or a bot keeps a connection open, and browsers allow six to one server over plain HTTP. With six
open in one browser, the next tab has to wait until one of them is closed, and so does signing out.

The page is plain HTML, CSS and JavaScript modules, without a build step. The server only sends files that end in `html`,
`js`, `css`, `json`, `svg`, `png` or `ico`, and its policy blocks inline scripts and styles.

## Signing in

* A browser sends the token to `POST /api/login` as `{"token": "<token>"}` and gets a session cookie that lasts 12
  hours. `POST /api/logout` ends the session, and so does a server restart.
* A script can send `Authorization: Bearer <token>` with every request instead.
* After five wrong tokens an address has to wait, first one second and then twice as long each time, up to a minute.
  Until then it gets status 429 with a `Retry-After` header. Behind a proxy everybody shares the proxy's address, so
  they share the wait too. Open sessions keep working.

## Routes

Answers are JSON with camelCase names. An error is `{"error": "<what went wrong>"}`.

| Route | Sign in | Answer |
| --- | --- | --- |
| `GET /api/health` | No | `{"ok": true}` |
| `POST /api/login` | No | The same as `/api/me`, and the session cookie |
| `POST /api/logout` | No | `{"ok": true}` |
| `GET /api/me` | Yes | `signedInWith` (`token` or `bearer`), and for a session `expires` in epoch milliseconds |
| `GET /api/bots` | Yes | Every online bot, see below. 503 when the game does not answer within two seconds |
| `GET /api/bots/{username}` | Yes | Everything about one bot, see below. 404 when no bot of exactly that name is online, 503 as above |
| `GET /api/stream` | Yes | The fleet, live, as Server Sent Events. With `?watch=<username>` one bot as well |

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

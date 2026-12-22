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

## The home page

The first page shows how the server and its world are doing, what just happened, and a table of every online bot. It
follows them live, and nothing on it changes the game.

* The **[overview](#the-overview)** at the top is about the whole server. The filters do not apply to it.
* The **bar** above the table is split by how many bots are in each activity. An activity's color and shape are the same
  everywhere on the dashboard. Errands for food are light yellow circles and those for tools light yellow diamonds. The
  legend below the bar also lists the activities that no bot is doing, with a 0. Click either to see only that activity,
  and again to see all.
* Search for parts of a username, activity, script, zone or subzone. Every word has to match. Zones and scripts have a
  dropdown each, with counts.
* The filters apply to the feed, the bar and the table, also to the [map](#the-map), and stay when you switch to it. The
  bar and the dropdowns count what the search and the other filters let through, and bots without a value count as
  `No activity`, `No zone` or `No script`.
* The **table** has a row for each bot. Click a column's title to sort by it, and again to turn the order
  around. Bots without a value come last. The filters and the titles stay in view while the page scrolls. In a window
  that is too narrow for all columns, the table scrolls by itself below its titles, and the filters scroll away.
* `For` is how long a bot has been at its activity, `Aim` the level it is going for, and `XP/h` how fast it has gained
  experience since the activity began, in all skills together. `Wealth` is what everything it owns is worth, up to a minute
  ago. A developer account that runs automation has a badge beside its name.
* Click a row to open the bot at `#/bot/<username>`, or its arrow with the middle mouse button for a new tab.
* The address holds the search, the filters, the order of the table and the place on the map, such as
  `#/map?zone=VARROCK`. A bookmark, a link or a reload brings them back.
* The time of the last update is in the top right corner, with a warning once it is more than 5 seconds old. A lost
  connection comes back by itself.

### The overview

Three tiles show what the server uses now and how that went in the last hour. The number above each chart is what its
upper edge stands for. CPU and tick times that stay below half of their limit are drawn on a smaller scale, so that
their changes can be seen. Once they come closer, the chart reaches up to the limit, a dashed line. The memory chart
always does. Point at a chart, or go there with the Tab key and use the arrow keys, for a single value and its time.

* **CPU** is how many processor cores the server kept busy on average. The limit is that of its container, or all cores of
  the machine if it has none.
* **Memory** is what the container uses, without the files that the kernel only caches. It is the number that
  `kubectl top pod` shows, and the container is killed when it goes above the limit. The part of it that is the Java heap
  is below the chart, with what the garbage collector has yet to free. Outside of a container the tile shows the
  **Java heap** alone.
* **Game tick** is how long the game worked on a tick on average. A tick starts every 600 ms, so one that takes longer
  makes everything in the game late. The gray line is the slowest tick of each measurement, and below the chart is the
  slowest one of the last hour.
* A tile turns yellow when CPU or memory reach 90% of the limit, or when a tick of the last minute took longer than
  600 ms.
* The server measures every 15 seconds, also while nobody looks. A restart begins a new hour.

**World** shows how many real players are online, how many bots are and how many the server wants, how many times the
normal experience players and bots gain, how long the server has been accepting logins, and how many bots there are with
those that are offline. The wanted number is `bots.base_online_count`, unless somebody set another one in the game or
`vary_population` in `data/game/bots/hours.jsonc` lets it follow the time of day. Bots that were brought in for an event
do not count here, so the number at the top of the page can be higher.

### The live feed

Logins, logouts and changes of activity come from comparing two updates, so they are only known while the page is open.
Nothing of that kind is reported for the first update, or when more than 10 ticks passed since the last one. More than
10 logins or logouts in one update are one line.

Level ups, deaths, kills of players and bosses, and rare drops come from the [server](#the-fleet), which remembers the
last ones. They are there with their own time when the page is opened, and after a lost connection. A busy kind does not
push out the others. Level ups of the same bot and skill are one entry.

The feed shows the newest 100 entries, and the buttons above it narrow it down to one kind. The filters of the page look
at what the bot was doing, and where, when it happened.

### The map

`#/map`, or `Map` in the header, shows where the bots are. The filters are those of the home page.

* Drag the map to move it and turn the wheel to zoom. With the keyboard, the arrow keys move it, `+` and `-` zoom and
  `0` shows everything.
* Choose a part of the world and a plane at the top, each with how many bots are there. `Special areas` are places such
  as Zanaris and the minigames, and `Dungeons` is everything underground. `Instances` appears while a bot is in a copy
  of a place that was made for it, such as the Fight Cave. There is no image of those.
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

### The bosses

`#/bosses`, or `Bosses` in the header, shows every boss that bots go to again and again with its picture, and any other
that one of them has killed. Click a boss to see only what is about it, and again to see all. The filters of the other
pages do not apply here.

**Groups right now** follows the bots that are after a boss, live:

* `Gathering` is a party that waits at a bank for others, with how many it needs, who called it together, who has packed
  and when it gives up. `On the way` is a party that has set off. `Fighting` are all bots in the lair of the boss, since a
  party breaks up when it arrives. `Getting ready` are bots without a party that are not there, for example because they get
  supplies.
* Each bot has its hitpoints and the monster it is attacking, and a boss that is being attacked has its health.
* At the Barrows and in the Fight Cave every bot fights alone, so it is a group of its own there.

**Boss kills** says how often bots killed each boss, with the five best killers of each. The boss that was killed most often
comes first.

* Bots that are offline count as well. Their kills are read from the saves once the server is up, so in a large world
  they may be missing for a few seconds after a start.
* A kill belongs to the bot that did the most damage, as the loot does. Only the bot that woke a Barrows brother can
  fight it.
* Which monsters are bosses is in `data/game/def/npcs/bosses.jsonc`. Quest bosses are among them. Nazastarool dies three
  times in one fight, and each of those counts. Kolodion of the Mage Arena and Delrith, who is banished, do not count.
* Bots that were brought in for an event are left out, because they are never saved.
* Kills from before the server counted them are unknown, except that a bot which remembers its first kill of a boss has
  at least that one.

**Who is ready** says for each boss that bots go to, alone or in a group, how many of them have each level it takes. Point
at a level to see how many bots lack nothing but that one. The closest bots are those that need the fewest levels more in
all. Only levels count here. A bot also needs gear, food and other supplies before it goes. The numbers are the rules of
`BossReadiness`, and are asked for when the page is opened.

## The pages about the whole world

These pages also know the bots that are offline. Their saves are read once after a start, and a bot is updated when it logs
out. Each page asks for its numbers when it is opened and again every now and then, so nothing of this is in the live
stream. What somebody chooses on a page is in its address.

### Population

`#/population` shows how many bots are in each band of levels, for each skill. A lighter cell holds more bots, by the
square root of their share, so that the few with high levels stay visible. Choose a skill to rank bots by it. Beside it are
the leaders, below it the combat levels, and a table that compares the personalities. All of it follows the choice of a
personality and of online or offline bots.

The wealth of a bot that is offline is from when it logged out, or from the start of the server.

### Social

`#/social` draws who knows whom. Everybody that a bot feels something about is a circle, and the more of the people shown
feel something about them, the larger it is. A red line is a grudge and a blue one a liking, wider and stronger with the
feeling, and an arrow points at whom it is about. Filled circles are online. A square is somebody who is no bot, such as a
real player.

All ties at once are too many to read, so each view answers one question, and a line above the graph says what it shows:

* `Most resented`, the first one, has the eight people with the most grudges against them and everybody who bears those.
  `Best liked` is the same for likings.
* `Mutual` has the pairs who feel the same about each other, which are feuds and friends.
* `Circles` has the circles of friends: groups of three or more bots who have more friendships with each other than with
  others. Two bots are friends when both like each other by 0.2 or more. Nobody assigns the circles.
* `Online now` has the ties between people who are online.
* `Everybody` has all of them. This view, `Mutual` and `Online now` can be narrowed down to grudges or likings, and every
  view to ties of some strength.
* Click somebody, or search for them, to see them alone with the people they have a tie with and the ties between those. The
  list on the right then says what they feel and what others feel about them. Click another one to go on from there, or
  `Back to all`. `Show in the social graph` in the journal of a bot leads here as well.
* Drag somebody to pull them out of the crowd. Those they have a tie with follow, others make room, and everybody bounces
  back once you let go. Drag the space between people to move the graph.
* Groups without a tie between them lie beside each other.
* Drag, zoom and use the keyboard as on the [map](#the-map). Zoom in to see all names.
* Without somebody chosen, the right side ranks who is best known, resented and liked, and the pairs who feel the same
  about each other, and compares the personalities.
* The strengths fade with the time a bot is online, as in its memory. A bot that knows nobody is only counted.

### History

`#/history` shows the last 24 hours or 7 days: bots online against the wanted number, what they did, the experience all of
them gained in an hour, deaths and kills, and the likings, grudges and friendships between people. A dashed vertical line is a start of the server, which every deploy causes.
Point at a chart or use the arrow keys for the values of one time, or open the table below it.

The server writes one line a minute, also while nobody looks, to `data/dashboard/history`. It keeps 7 days, which take
about 5 MB, and goes on after a restart. A gap means that it was not running. Experience of a bot between its last minute
and its logout is not counted.

### Health

`#/health` shows what goes wrong:

* **Standing still** are bots that have not moved, gained experience, or gained or lost an item for 5 minutes. Those that
  trade or socialize wait for others and have a list of their own.
* **Scripts in a loop** were started 10 times or more by one bot within 10 minutes. A script that carries on after an
  interruption was not started again.
* **Failed trips** are those that a bot gave up after its last attempt, by region of the destination. The link leads to the
  map.
* **Trouble by script** counts the lines of the decision logs that the [bot page](#the-decision-log) marks as trouble, by
  the script that ran, also for each hour that bots ran it.

The counts are for the last 24 hours and begin again with a restart. The server reads the logs every 6 seconds. A bot that
writes more than 100 lines in that time loses some, and the page says how many.

### Economy

`#/economy` shows the last 24 hours or 7 days: which prices rose and fell the most, what is traded the most, the last
trades, how many coins there are, and how wealth is spread over the bots.

Search for any item with a price by parts of its name, or click one anywhere on the page. **The page of an item**,
`#/item?id=453`, shows:

* its guide price now, and by how much that changed in the last hour, day and week as far as prices are known,
* the guide price over time, with a dot for what was paid on average in each hour. Only trades of nothing but this item for
  nothing but coins count for that,
* how many of it changed hands, in all and over time, and the last trades with it.

Prices are written every 10 minutes, which is how often the game changes them, and trades as they happen, to the same folder
as the history and for the same 7 days. Items that cost less than 20 coins are left out of the movers, because one coin more
is a leap for them. Only trades with a bot are recorded, a real player in one of them is not named, and what is bought in
shops does not count.

## The bot page

`#/bot/<username>` shows one bot and follows it live: what it is doing, its goals, what it is trying to get, its items,
where it is and its stats, its decisions and messages with the newest first, and a journal of what it remembers. What it
is doing, why and where comes before what it owns and wants.

* The **map** follows the bot. The pink line is the way it came, which fades with age and has gaps where the bot
  teleported. The smaller markers are the other bots around, with their names as on the [map](#the-map). Drag the map to
  look around, which stops following, and click `Follow` to go back to the bot. The mouse wheel scrolls the page.
* The yellow dashed line to a flag is the trip the bot planned. It is straight from one point of the plan to the next,
  so it is not the exact path, and it has gaps where the bot does not walk, such as ladders, ships and teleports. The
  page reads it from the bot's decision log, where the server writes it (`WebWalkPlan.toString()`). When the page is
  opened in the middle of a trip, the part up to the next point may be missing, or the whole trip if its line has left
  the log. The line goes away when the bot arrives or fails, or when its script is paused or stopped.
* The **skills** are in the order of the game's skills tab, each with the level now, the real level and the progress to
  the next one. A cell lights up when the skill gains XP. The bot's aim is outlined, and a skill it wants to reach in
  the long run has a star. Point at a skill, or go there with the Tab key, for its exact XP.
* Items show as they look in the game, also as bank notes and in larger stacks. Point at one for its name, its exact
  amount and what it is worth.
* A stack's amount is written as in the game: in full up to 99999, then rounded down to 100K and from ten million on to
  10M. Values are shortened too. Hover over a total for the exact number.
* A script shows its status and how long ago it last started or resumed, with the top of the stack first.
* Placeholders in the bank are faded with a dashed border, and fillers are hatched. The bank is listed as its first tab shows it in
  the game: what is in no tab, then each tab.
* When the bot logs out, the page says so and keeps showing how it was. It goes on by itself when the bot is back.
* The page of a bot that is offline shows what its save says: its items, skills, goals and memory. What it wants, how it
  feels, its decisions and its messages are not in there.

The name in the address has to be exact, as the home page links it.

### The decision log

* `Steps` sorts the lines into steps such as travel, bank and work, each with an icon and a word. Steps that repeat right
  after each other become one entry: how many trips there were, how long one takes from its start to the start of the
  next, and what it is made of. Click an entry for its lines.
* Trouble is never folded away. `Trouble` shows nothing else, with the number of lines about it on the button.
* `Raw` is every line as the bot wrote it.
* The server only keeps the last 100 lines of a bot, which is under three minutes for most. The page collects up to 2,000
  while it is open. It says how many lines it missed, for example after a lost connection, and starts over when the bot
  logs in again.
* The rules are patterns in `steps.js` for texts that come from hundreds of scripts. A line that no rule knows belongs to
  the step before it, so a new wording never hides a line.

### The journal

* The diary is a ribbon of the sessions the bot remembers, oldest first, with the one it is in at the end. A block has the
  color and mark of its activity. It rises above the line when the session went well for the bot and falls below it when
  it went badly. Its width grows with the square root of the minutes. Point at a block, or reach it with the keyboard, for
  its numbers.
* The bars of the mood are how likely the bot is to feel each emotion, and the arrow on them is which way the last day has
  moved that.
* People are ordered by how strongly the bot feels about them. A name is a link while a bot of that name is online. Others,
  such as real players, are text. How long ago something happened with them counts **the time the bot was online**, because
  that is how it remembers people. All other ages are real time.
* A part that the bot remembers nothing for is left out.
* The bosses it killed are counted for all its life. The numbers beside other monsters are only what it still remembers.
* `Show as text` is what `View memory` of the developer item shows.

Every tab that shows the fleet, the map or a bot keeps a connection open, and browsers allow six to one server over
plain HTTP. With six open in one browser, the next tab has to wait until one of them is closed, and so does signing out.

The icons come from the game cache alone. It has no pictures of items, so the server draws one from the item's 3D model
when a browser first asks for it, like the client does. That takes less than a millisecond, and browsers keep the icon
for good. Nothing has to be set up for it. The icons of the skills are in the cache as they are, and come as one image.
An item or skill whose icon is missing shows its name.

The page is plain HTML, CSS and JavaScript modules, without a build step. The server only sends files that end in `html`,
`js`, `css`, `json`, `svg`, `png` or `ico`, and its policy blocks inline scripts and styles.

Modules that work without a page have tests in `src/test/js`. They need Node 22.7 or newer and nothing else:

```bash
node --test "src/test/js/*.test.js"
```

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
| `GET /api/bots/{username}` | Yes | Everything about one bot, see below. 404 when there is no bot of exactly that name, 503 as above |
| `GET /api/population` | Yes | Every bot with its levels, wealth and personality, offline ones included |
| `GET /api/social` | Yes | The `people` that bots feel something about, and the `ties` between them by their places in that list |
| `GET /api/boss-readiness` | Yes | How many bots have the levels for each boss |
| `GET /api/history` | Yes | The last 24 hours in steps of 5 minutes, or with `?hours=168` the last 7 days in steps of 30 |
| `GET /api/bot-health` | Yes | What goes wrong with the bots. `/api/health` only says that the listener runs |
| `GET /api/economy` | Yes | Prices, trades and wealth of the last 24 hours, or of 7 days with `?hours=168` |
| `GET /api/economy/items` | Yes | Every item with its price and trades, for the same times |
| `GET /api/economy/items/{id}` | Yes | The prices and trades of one item, for the same times. 404 when no price of it is known |
| `GET /api/stream` | Yes | The fleet, live, as Server Sent Events. With `?watch=<username>` one bot as well |
| `GET /api/icons` | Yes | How to ask for the icons of items, bosses and skills, see below |
| `GET /api/icons/{id}-{version}.png` | Yes | The icon of an item, 32 pixels on each side. 404 for an item or a version that does not exist |
| `GET /api/icons/npc-{id}-{version}.png` | Yes | The picture of an NPC, 128 pixels on each side. 404 as for items |
| `GET /api/icons/skills-{version}.png` | Yes | The icons of all skills beside each other, see below. 404 for another version |
| `GET /api/map` | Yes | The images of the world map, see below |
| `GET /api/map/{file}` | Yes | One of those images, a PNG. Its name changes with its content, so browsers keep it for good |

Every other path is a page from `src/main/resources/dashboard`. The KDoc of `PopulationSnapshot`, `SocialSnapshot`,
`BossReadinessSnapshot`, `HistorySnapshot`, `HealthSnapshot`, `EconomySnapshot` and `MarketItemSnapshot` shows the JSON of those routes.

### The fleet

`GET /api/bots` answers with every online bot at one moment. It is at most two game ticks (1.2 seconds) old.

```json
{
  "tick": 1042,
  "time": 1797612479645,
  "server": {
    "onlineSince": 1797609860000,
    "players": 2,
    "bots": 487,
    "botTarget": 500,
    "botAccounts": 1349,
    "botExperience": 13.0,
    "playerExperience": 5.0,
    "load": {
      "time": 1797612470000,
      "seconds": 15,
      "cores": 4,
      "container": true,
      "memoryLimit": 6144,
      "heap": 3012,
      "heapLimit": 4608,
      "cpu": [0.52, 0.49],
      "memory": [5021, 5048],
      "tick": [50, 51],
      "slowestTick": [74, 81]
    }
  },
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
      "automation": false,
      "minutes": 12,
      "aim": {"skill": "Mining", "level": 14, "target": 15},
      "hourlyExperience": 5400,
      "wealth": 28900
    }
  ],
  "activities": {"TRAINING_SKILLS": 1},
  "zones": {"VARROCK": 1},
  "scripts": {"MineBotScript": 1},
  "news": [
    {
      "number": 1797612000417,
      "time": 1797612470200,
      "kind": "LEVEL",
      "bot": "brad_nomad",
      "skill": "Mining",
      "level": 15,
      "gained": 1
    }
  ],
  "bosses": [
    {
      "name": "Giant Mole",
      "kills": 14,
      "bots": 2,
      "best": [{"bot": "brad_nomad", "kills": 9}, {"bot": "zoe_kid", "kills": 5}]
    }
  ],
  "bossGroups": [
    {
      "boss": "Giant Mole",
      "phase": "RECRUITING",
      "zone": "FALADOR_EAST_BANK",
      "size": 4,
      "until": 1797612960000,
      "members": [
        {"bot": "brad_nomad", "combatLevel": 71, "health": 66, "totalHealth": 66, "host": true, "ready": true}
      ],
      "targets": []
    }
  ]
}
```

Times are in epoch milliseconds. `activity`, `script`, `zone` and `subZone` are left out while a bot has none.
`activities`, `zones` and `scripts` count the bots in each. `automation` marks a connected developer account that runs a
script, rather than a server bot. `minutes` is how long the bot has been at its activity, and `hourlyExperience` how fast
it has gained experience since then. Both are left out between activities, the second also during the first minute, and
`aim` while the bot has none. `wealth` is up to a minute old. The KDoc of `BotFleetSnapshot` describes every field.

`server` is what the [overview](#the-overview) shows. `botTarget` is 0 while the server logs no bots in. The lists in
`load` have one number for each measurement of the last hour, `seconds` apart and with the oldest first, and `time` is
when the last one was made: the busy cores, the memory in MiB, and the milliseconds that ticks took on average and at
most. Those two are `null` where no tick ended. `container` is `false` when `memory` is only the Java heap. The KDoc of
`ServerSnapshot` and `ServerLoad` describes every field.

`bosses` has the `kills` of each boss by all bots together, offline ones included, how many `bots` have killed it, and the
five `best` of them.

`bossGroups` has the bots that are after a boss now. Its `phase` is `FIGHTING`, `TRAVELLING`, `RECRUITING` or `PREPARING`,
and `size` and `until` are left out without a party. A member has a `target` while it attacks something, and `targets` are the
bosses under attack with their `health` and `totalHealth`. The KDoc of `BossGroupSnapshot` describes every field.

`news` holds the last 50 things that happened to server bots and at least the last 10 of each kind, with the oldest
first. Every answer repeats them, so leave out the numbers you have seen. Numbers only go up, also after a restart of
the server. The other fields depend on the `kind`:

| Kind | Fields |
| --- | --- |
| `LEVEL` | `skill`, the new `level`, and how many levels it `gained` at once |
| `DEATH` | `killer`, and whether it died `byPlayer`, which may be a bot as well. A death without a killer is not reported |
| `KILL` | `victim`, a player or bot. Kills of ordinary monsters are not reported |
| `BOSS` | `boss`, its name, and how many `kills` of it the bot has by now |
| `DROP` | `item` with its `name` and `amount`, for the drops that bots themselves count as rare |

Nothing is recorded about players, except that they killed a bot or were killed by one.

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
| `mind` | The scores of its `emotions`, and what it remembers: its `diary`, `outlook`, `people`, `monsters`, `places`, `self` and `hours`, and all of it again as the lines of the developer item in `memory` |
| `recent` | Its decision `log`, the `chat` it sent and its notable `acquisitions`, each with the oldest first |

A bot that is offline has `savedAt`, the time it logged out, which is also its `time`. Its `tick` is 0, and `wants`, `recent`
and the `emotions` are empty.

The KDoc of `BotDetailSnapshot` shows the whole JSON, and that of the classes beside it describes every field. A field
without a value is left out, as in the fleet. A script has a `status` and a `started` time but not its saved state,
because asking a script for that can change what the bot does. Chat that a bot receives is not recorded.

The lines of the `log` have an `id` that goes up by one with every line, so a reader can tell new lines from the ones it
has, and knows when it missed some. It starts again at 1 when the bot logs in.

In `mind`, at most 32 sessions, 20 people, 20 kinds of monsters, 20 bosses and 12 places are sent, and `peopleKnown`,
`monstersKnown`, `bossesKnown` (in `self`) and `placesKnown` tell how many there are. `playedSinceMillis` of a person is in the bot's time online, unlike every other
time.

### The icons

`GET /api/icons` answers with the version that belongs in the name of every item's icon, the items that look different
in larger stacks, and the image with the skills.

```json
{
  "version": "35129547",
  "stacks": {
    "995": [{"amount": 2, "item": 996}, {"amount": 10000, "item": 1004}]
  },
  "skills": {"file": "skills-d87719a5.png", "size": 25},
  "npcs": {"version": "5c1b7e02", "bosses": {"Giant Mole": 3340}}
}
```

A stack of 10,000 coins, which are item 995, therefore has the icon `1004-35129547.png`. The example leaves out the
other items and the steps between 2 and 10,000 coins. The version changes with the item definitions in the cache, and with the
way icons are drawn (`DRAWING` in `ItemIconRenderer`).

The skills are beside each other in the order of their ids, starting with Attack, each in a square of `size` pixels. The
version of that image is a checksum of its pixels. `skills` is left out if the cache has no such sprites.

The bosses are drawn from their 3D models as well. The Giant Mole has the picture `npc-3340-5c1b7e02.png` here. The Barrows
brothers are pink and see-through, because their models are.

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
* With `?watch=<username>`, a `bot` event with the JSON of `GET /api/bots/{username}` comes just as often, only without
  the lines in `mind.memory`. With them, a bot with a full bank and a full memory would take more than the 64 KB after
  which a connection counts as busy. While no bot of that name is online, an `offline` event with
  `{"username": "<username>"}` comes in its place, so a page learns within two ticks that a bot logged out or came back.
* A bot is only read while somebody watches it or asks for it, and all streams that watch the same one share the work.
* A browser that is still receiving an event skips the ones that come meanwhile. The `bot` event is sent before the
  `fleet` event, so the larger one never crowds it out.
* A comment every 15 seconds keeps proxies from closing the stream. A lost stream reconnects after three seconds.
* The stream ends when its session does. At most eight streams can be open, and the next one gets status 503.
* `EventSource` reconnects after a lost stream, but gives up on a 401 or 503. Its `error` event has no status, so ask
  `GET /api/me` whether to sign in again.

The server only reads the bots while a stream is open or a request asks for them. Its own load is measured all the time.

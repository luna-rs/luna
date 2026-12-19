# Developing Luna

This guide is for people who want to change the server. To just run a world, see
[Getting started](GETTING_STARTED.md).

- [Set up](#set-up)
- [Everyday commands](#everyday-commands)
- [Project layout](#project-layout)
- [Your first change](#your-first-change)
- [Testing in game](#testing-in-game)
- [Automated tests](#automated-tests)
- [Things that will trip you up](#things-that-will-trip-you-up)
- [Working on the client](#working-on-the-client)
- [Sending your change](#sending-your-change)

## Set up

```bash
git clone https://github.com/cbartram/luna.git
cd luna
./gradlew run
```

There is nothing to install besides Git and some version of Java. The build pins JDK 21 in
`gradle/gradle-daemon-jvm.properties`, so Gradle uses a JDK 21 from your machine or downloads one, whatever
`JAVA_HOME` points at. The `run` and `test` tasks install the revision 377 game cache into `data/game/cache` when it
is missing.

### IntelliJ IDEA

1. Choose **File > Open** and pick the `luna` folder. IntelliJ imports the Gradle build by itself.
2. Recent versions of IntelliJ read the pinned JDK from `gradle/gradle-daemon-jvm.properties`. If the import asks for
   a Gradle JVM, or fails with `Unresolved reference: ceilDiv`, open **Settings > Build, Execution, Deployment >
   Build Tools > Gradle** and set **Gradle JVM** to a JDK 21.
3. Start the server from the Gradle tool window: **Tasks > application > run**. Use **Debug** on the same task to
   stop at breakpoints.

You can also run the `io.luna.Luna` main class directly, with the repository root as the working directory so the
server finds `data/`. Run `./gradlew installCache` once first, because a direct run skips Gradle.

## Everyday commands

| Command | What it does |
| --- | --- |
| `./gradlew run` | Compiles and starts the server on `127.0.0.1:43594` |
| `./gradlew test` | Runs the whole test suite, about six minutes |
| `./gradlew test --tests "*PlayerTradeCashAndBuyingTest"` | Runs one test class |
| `./gradlew classes` | Checks that Java and Kotlin compile, without starting anything |
| `./gradlew installCache` | Installs the game cache. `run` and `test` do this for you, so their first run needs a network connection or `-PcacheZip=path/to/cache.zip` |
| `./gradlew rsakeygen` | Writes a new RSA key pair to `build/rsakeygen` |
| `./gradlew renderWebWalkMap -Pplane=0 -Pscale=3` | Draws the bots' walking graph over the world map as a PNG |
| `./gradlew renderDashboardMap` | Draws the world map of the [bot dashboard](DASHBOARD.md) into `data/dashboard/map` |
| `./gradlew installDist` | Builds a runnable distribution in `build/install/luna` |
| `docker build -t luna:dev .` | Builds the Docker image from your checkout |

A change to any setting does not need a rebuild. Edit `data/luna.jsonc`, or set a `LUNA_` environment variable for
one run, and restart:

```bash
LUNA_BOTS_BASE_ONLINE_COUNT=20 LUNA_GAME_PORT=43600 ./gradlew run
```

A small bot count makes the server start faster and keeps the log readable while you work.

## Project layout

| Path | What lives there |
| --- | --- |
| `src/main/java/io/luna/` | The Java engine: game loop, world, entities, networking, persistence, cache decoding |
| `src/main/kotlin/api/api/` | Kotlin DSLs and helpers that content scripts are written with |
| `src/main/kotlin/engine/engine/` | Core systems written as scripts: banking, trading, combat, spawns |
| `src/main/kotlin/game/game/` | Content: skills, quests, minigames, NPCs, objects, commands, and bot scripts |
| `src/test/` | JUnit tests, in Java and Kotlin |
| `data/luna.jsonc` | Every server setting, with comments |
| `data/game/` | Definitions, spawns, bot data, and the saves your world writes |
| `data/net/` | RSA keys, packet sizes, and the IP ban list |
| `docker/`, `Dockerfile`, `compose.yaml` | The Docker image |
| `gradle/cache.gradle.kts` | The task that installs the game cache |

The repeated folder in `src/main/kotlin/game/game/` is intentional. The first `game` is a Gradle source root and the
second starts the Kotlin package.

The server starts in `io.luna.Luna`. It reads `data/luna.jsonc`, opens the cache, loads every Kotlin plugin, starts
the game loop, and then opens the port. The game loop runs one tick every 600 ms.

## Your first change

Content is written as **plugins**: a folder with an `info.plugin.kts` file that describes it, and any number of
`.kts` scripts that register handlers when the server starts. This one adds a command.

Create the folder `src/main/kotlin/game/game/content/hello/` and put two files in it.

`info.plugin.kts`

```kotlin
package game.content.hello

import api.plugin.dsl.plugin

plugin {
    name = "Hello"
    description = "Adds the hello command."
    authors += "Your name"
}
```

`hello.kts`

```kotlin
package game.content.hello

import api.predef.cmd

cmd("hello") {
    plr.sendMessage("Hello from my first plugin!")
}
```

Restart the server with `./gradlew run`, log in, and type `::hello`. Scripts are compiled with the server, so every
change needs a restart.

From here, the fastest way to learn is to find the plugin closest to what you want to build and read it. The
upstream wiki explains the pieces: [Writing plugins](https://github.com/luna-rs/luna/wiki/Writing-Plugins),
[Events](https://github.com/luna-rs/luna/wiki/Events), [Plugin API](https://github.com/luna-rs/luna/wiki/Plugin-API),
and [How bots work](https://github.com/luna-rs/luna/wiki/Bots).

## Testing in game

Start the [client](https://github.com/cbartram/luna-client) with `./gradlew run` and log in with any new username.
In development mode your account has developer rights.

| Command | What it does |
| --- | --- |
| `::commands` | Lists every command your account can use |
| `::item <id or name> [amount]` | Gives you an item, such as `::item rune scimitar` or `::item coins 10k` |
| `::master` | Sets every skill to 99 |
| `::set_skill` | Opens an interface to set one skill |
| `::setlevel <skill> <level>` | Sets one skill, such as `::setlevel woodcutting 34` or `::setlevel wc 34` |
| `::bank` | Opens your bank anywhere |
| `::tele <town>` | Teleports you to a town, such as `::tele varrock` |
| `::move <x> <y> [z]` | Moves you to a coordinate |
| `::goto <zone>` | Moves you to a named zone, such as `::goto air altar` |
| `::mypos` | Shows your coordinates |
| `::npc <id>` | Spawns an NPC |
| `::findbot` | Tours the places where bots are, moving you to the next one every few seconds |
| `::saveall` | Saves every player and bot now |
| `::shutdown` | Saves everyone and stops the server |

In development mode each bot writes a log of its decisions to `data/game/bots/logs/`, which is the first place to
look when a bot does something odd.

Stop the server with `::shutdown` when you care about what happened in the world. **Ctrl+C** is fine for throwaway
runs, but on Windows a server started through Gradle ends at once, without the final save.

## Automated tests

```bash
./gradlew test
./gradlew test --tests "*PlayerTradeCashAndBuyingTest"
```

The HTML report is written to `build/reports/tests/test/index.html`, and the raw results to
`build/test-results/test/`. Some tests decode world data and need the game cache, which the `test` task installs.
Continuous integration runs the same `./gradlew test` on every pull request.

When you add a test class, run it alone as well as in the full suite. Tests share one JVM, so a class that relies on
data another class loaded passes in the suite and fails alone.

## Things that will trip you up

- **A script and a class cannot share a name.** Every `.kts` file compiles to a class named after the file, so
  `enchantedGem.kts` beside `object EnchantedGem` fails with `Redeclaration`. Name scripts after what they do, such
  as `activateEnchantedGem.kts`.
- **Every script in the source tree is compiled.** A scratch `.kts` file left over from another branch breaks the
  build with unresolved references, even when Git ignores it.
- **Looking up an item by name only finds tradeable items.** Use the item id for anything untradeable, or the server
  stops while loading plugins.
- **Unknown keys in `data/luna.jsonc` are ignored without a warning.** If a setting seems to do nothing, check its
  spelling against the settings classes that `io.luna.LunaSettings` holds.
- **A test written as `= runBlocking { ... }` can be skipped silently.** JUnit ignores test methods that return a
  value. Write `= runBlocking<Unit> { ... }`.
- **Only one server can use a checkout.** A second server started from the same folder stops with
  `Another Luna server or IP migration is using this world directory`. Use a second clone to run two.

## Working on the client

The client is a separate repository, [luna-client](https://github.com/cbartram/luna-client). It also starts with
`./gradlew run`, and its README covers the desktop and browser builds. Clone it next to this repository so both are
at hand:

```text
your-folder/
  luna/
  luna-client/
```

## Sending your change

Read [CONTRIBUTING.md](../CONTRIBUTING.md) before you open a pull request. In short: open an issue first for
anything that is not trivial, keep each commit to one change, and add tests where you can.

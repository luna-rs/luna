<!-- PROJECT LOGO -->
<br />
<div align="center">
  <a href="https://github.com/cbartram/luna">
    <img src="data/resources/logo.png" alt="Luna logo" width="128" height="128">
  </a>

<h3 align="center">Luna</h3>

  <p align="center">
    A RuneScape #377 server where autonomous bots train, trade, and fight alongside you.
    <br />
    <a href="#quick-start"><strong>Quick start</strong></a>
    ·
    <a href="docs/GETTING_STARTED.md">Getting started</a>
    ·
    <a href="docs/DEVELOPMENT.md">Development</a>
    ·
    <a href="docker/README.md">Docker</a>
    ·
    <a href="https://github.com/cbartram/luna-client">Client</a>
  </p>
</div>

[![CI](https://github.com/cbartram/luna/actions/workflows/ci.yml/badge.svg?branch=master)](https://github.com/cbartram/luna/actions/workflows/ci.yml)
[![Java 21](https://img.shields.io/badge/java-21-orange.svg)](https://adoptium.net/)
[![GitHub license](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE.txt)
[![Discord chat](https://img.shields.io/discord/1235328604506685551)](https://discord.gg/bqkGY7cmVX)

---

Luna is a high performance RuneScape server for the #377 protocol. It combines classic 2006 style gameplay
with **autonomous player bots** that train, trade, fight, and progress alongside you.

<img src="./data/resources/marketplace.gif" width="543" height="392" alt="Players gathering in the marketplace">

This repository is a fork of [luna-rs/luna](https://github.com/luna-rs/luna) by lare96. It adds a published Docker
image, settings through environment variables, and a setup that takes one command.

# Quick start

You need a server and a client. Each one starts with a single command, and neither needs any files downloaded by
hand or any settings changed.

| I want to | Start here | I need |
| --- | --- | --- |
| Just play | [Play Luna 2006](#play-luna-2006), the world hosted by the upstream project | Nothing |
| Host my own world | [Start a server with Docker](#option-a-docker) | Docker |
| Change the game | [Start a server from source](#option-b-from-source) | Git and Java |

## 1. Start a server

### Option A: Docker

```bash
docker run -d --name luna -p 127.0.0.1:43594:43594 -v luna-data:/var/lib/luna --stop-timeout 90 ghcr.io/cbartram/luna:latest
docker logs -f luna
```

This pulls the image built from `master` and keeps saves on the `luna-data` volume. If you have cloned the
repository, `docker compose up -d` does the same. The port is published on your own machine only, because a new
world gives every account developer rights. See [docker/README.md](docker/README.md) for settings and upgrades.

### Option B: From source

```bash
git clone https://github.com/cbartram/luna.git
cd luna
./gradlew run
```

That is the whole setup. The first run downloads JDK 21 if you do not have it, downloads the game cache into
`data/game/cache`, compiles the server (about five minutes the first time), and starts your world. You only need Git
and any Java 11 or newer to launch Gradle.

Either way, the server is ready when it logs `Luna is now online on port 43594`.

## 2. Connect a client

```bash
git clone https://github.com/cbartram/luna-client.git
cd luna-client
./gradlew run
```

The client opens and connects to `127.0.0.1:43594`. Type any username of up to 12 characters and any password to
create an account. A new world runs in development mode, where every new account has developer rights, so try
`::commands`, `::item 995 100000`, or `::master`.

## 3. Make it yours

| To | Do this |
| --- | --- |
| Change the bot population | Set `bots.base_online_count` in `data/luna.jsonc`, or the environment variable `LUNA_BOTS_BASE_ONLINE_COUNT` |
| Change any other setting | Edit `data/luna.jsonc`. Every setting is described there and has a `LUNA_` environment variable |
| Let friends connect | Follow [Play with friends](docs/GETTING_STARTED.md#play-with-friends) |
| Write your first plugin | Follow [Your first change](docs/DEVELOPMENT.md#your-first-change) |

On Windows, `./gradlew` works in PowerShell and Git Bash. In the classic Command Prompt, type `gradlew` instead.

# Documentation

| Guide | What it covers |
| --- | --- |
| [Getting started](docs/GETTING_STARTED.md) | Every way to run the server and client, common settings, playing with friends, and troubleshooting |
| [Development](docs/DEVELOPMENT.md) | IDE setup, everyday commands, project layout, your first plugin, and tests |
| [Bot dashboard](docs/DASHBOARD.md) | Turning on the web page that shows what the bots are doing, signing in, and its routes |
| [Docker](docker/README.md) | The image, its data volume, settings, and upgrades |
| [Contributing](CONTRIBUTING.md) | How to propose and submit a change |
| [Upstream wiki](https://github.com/luna-rs/luna/wiki) | Plugins, events, bots, and security in depth |
| [Luna client](https://github.com/cbartram/luna-client) | The desktop and browser client |

# Meet the bots

- **Real progression**: Bots train skills, acquire gear, build wealth, and progress from level 3 to 126.
- **Dynamic behavior**: Bots make their own decisions based on their personalities, goals, resources, and experiences.
- **Player like activities**: Bots skill, PvM, PK, trade, socialize, loot, and scam each other!

# Benchmarks

In the November 23, 2026 benchmark, Luna kept **1,500 autonomous bots** online for an hour while
they fought, trained skills, and traded. All **6,001 world ticks** finished within the 600 ms
processing budget. Tick processing averaged 109.17 ms, and 99% of ticks finished in 191.12 ms
or less.

- [View benchmark reports](data/benchmarks)
- [Run your own benchmarks](data/tools/benchmark)

# Play Luna 2006

<p align="center">
<a href="https://luna2006.rs/"><img src="data/resources/play-luna-2006.png" alt="Play Luna 2006" width="320" height="88" border="0"></a>
</p>

**Luna 2006** is a free to play, actively hosted 2006 era experience run by the upstream project. Come see the
gameplay for yourself!

- 5x experience for players, 1x experience for bots
- Standard economy, no item spawns
- No character or economy wipes or resets

# Support the upstream project

- [Join the Discord](https://discord.gg/PyMpDMqp4j)

[![ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/P4E72AFFM3)

# Thanks
- lare96 and the [Luna](https://github.com/luna-rs/luna) development team
- blakeman8192
- Graham
- [Apollo](https://github.com/apollo-rsps/apollo) development team
- [Lost City RS](https://github.com/LostCityRS/Content/tree/377-wip) development team
- [RS Mod](https://github.com/rsmod/rsmod) development team, whose routefinder our pathfinding is based on
- All [developers](https://github.com/orgs/luna-rs/people), [contributors](https://github.com/luna-rs/luna/graphs/contributors) and supporters of the project

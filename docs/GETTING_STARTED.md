# Getting started with Luna

This guide takes you from nothing to walking around your own world. You need two things: a **server** (this
repository) and a **client** ([luna-client](https://github.com/cbartram/luna-client)). Each one starts with a single
command.

If you only want to play, skip all of this and visit [Luna 2006](https://luna2006.rs/), the world hosted by the
upstream project.

- [What you need](#what-you-need)
- [Start the server](#start-the-server)
- [Start the client](#start-the-client)
- [Your first login](#your-first-login)
- [Common settings](#common-settings)
- [Play with friends](#play-with-friends)
- [Where your data lives](#where-your-data-lives)
- [Troubleshooting](#troubleshooting)

## What you need

| To run | You need |
| --- | --- |
| The server in Docker | [Docker Desktop](https://www.docker.com/products/docker-desktop/) or Docker Engine |
| The server from source | Git, and any Java 11 or newer |
| The client | Git, and any Java 11 or newer |

The projects are built with JDK 21, but you do not have to install that version yourself. Gradle only needs some Java
to launch, then it finds JDK 21 on your machine or downloads it. If you have no Java at all, install one first:

| System | Command |
| --- | --- |
| Windows | `winget install EclipseAdoptium.Temurin.21.JDK` |
| macOS | `brew install --cask temurin@21` |
| Ubuntu | `sudo apt install openjdk-21-jdk` |

Any other JDK from [Adoptium](https://adoptium.net/) works as well. Compiling the server takes a few gigabytes of
memory, so a machine with 8 GB or more is recommended for running from source.

## Start the server

### With Docker

```bash
docker run -d --name luna -p 127.0.0.1:43594:43594 -v luna-data:/var/lib/luna --stop-timeout 90 ghcr.io/cbartram/luna:latest
docker logs -f luna
```

The image holds the compiled server and the game cache, so there is nothing to build. Saves, logs, and keys live on
the `luna-data` volume and survive upgrades. Stop the server with `docker stop luna`, which saves every player and
bot first, and start it again with `docker start luna`.

The `127.0.0.1` in the command publishes the port on your own machine only. Keep it that way until you have read
[Play with friends](#play-with-friends), because a new world gives every account developer rights.

From a clone of this repository, `docker compose up -d` does the same thing, and `docker compose up -d --build`
builds the image from your checkout instead of pulling it. Everything else about the image is in
[docker/README.md](../docker/README.md).

### From source

```bash
git clone https://github.com/cbartram/luna.git
cd luna
./gradlew run
```

The first run does four things for you:

1. Downloads JDK 21 if your machine does not have one.
2. Downloads the revision 377 game cache into `data/game/cache` and checks its SHA-256.
3. Compiles the server. This takes about five minutes the first time and far less afterwards.
4. Starts your world on `127.0.0.1:43594`.

The server is ready when it logs `Luna is now online on port 43594`.

To stop it, log in and type `::shutdown`, then choose **Now**. Luna saves every player and bot and exits.
**Ctrl+C** in the terminal also stops it, but on Windows a server started through Gradle ends at once, without that
final save. Players are still saved when they log out and by the hourly autosave.

On Windows, `./gradlew` works in PowerShell and Git Bash. In the classic Command Prompt, type `gradlew run`.

## Start the client

```bash
git clone https://github.com/cbartram/luna-client.git
cd luna-client
./gradlew run
```

The first run downloads the same game cache, builds the client, and opens it. It connects to `127.0.0.1:43594`, which
is where both the Docker and the source server listen, so there is nothing to configure.

The client repository also builds a browser version. See the
[client README](https://github.com/cbartram/luna-client#browser-client).

## Your first login

Type any username of up to 12 letters, digits, or spaces, and any password, on the login screen. An account that
does not exist yet is created on the spot, and you arrive in Lumbridge.

A new world runs in development mode, where every new account has developer rights. Type commands into the chat
box:

| Command | What it does |
| --- | --- |
| `::commands` | Lists every command your account can use |
| `::item 995 100000` | Gives you an item by id, here 100,000 coins |
| `::master` | Sets every skill to 99 |
| `::bank` | Opens your bank anywhere |
| `::tele varrock` | Teleports you to a town by name |
| `::move 3222 3219` | Moves you to a coordinate |
| `::players` | Shows how many players and bots are online |
| `::findbot` | Tours the places where bots are, moving you to the next one every few seconds |
| `::shutdown` | Saves everyone and stops the server |

## Common settings

Every setting lives in `data/luna.jsonc`, with a comment that explains it. Each one can also be set with an
environment variable, which wins over the file. The variable is `LUNA_` followed by the setting's path in upper case,
joined by underscores.

| Setting | Environment variable | Default | What it does |
| --- | --- | --- | --- |
| `bots.base_online_count` | `LUNA_BOTS_BASE_ONLINE_COUNT` | `500` | How many bots the world aims to keep online. Use `0` for none |
| `bots.experience_multiplier` | `LUNA_BOTS_EXPERIENCE_MULTIPLIER` | `13.0` | Experience rate for bots. `1.0` is the normal rate |
| `game.experience_multiplier` | `LUNA_GAME_EXPERIENCE_MULTIPLIER` | `5.0` | Experience rate for players |
| `game.port` | `LUNA_GAME_PORT` | `43594` | The port the client connects to |
| `game.bind_address` | `LUNA_GAME_BIND_ADDRESS` | `127.0.0.1` | Who can reach the server. `0.0.0.0` accepts other machines |
| `game.runtime_mode` | `LUNA_GAME_RUNTIME_MODE` | `DEVELOPMENT` | `DEVELOPMENT` gives every new account developer rights. `PRODUCTION` does not |
| `game.developer_usernames` | `LUNA_GAME_DEVELOPER_USERNAMES` | upstream developers | Accounts that always get developer rights |
| `game.autosave_minutes` | `LUNA_GAME_AUTOSAVE_MINUTES` | `60` | Minutes between automatic saves |

For a server run from source, edit the file and restart. To change a setting for one run instead:

```bash
# macOS, Linux, Git Bash
LUNA_BOTS_BASE_ONLINE_COUNT=50 ./gradlew run
```

```powershell
# PowerShell
$env:LUNA_BOTS_BASE_ONLINE_COUNT = "50"; ./gradlew run
```

For Docker, pass variables with `-e`, or list them under `environment` in `compose.yaml`:

```bash
docker run -d --name luna -p 127.0.0.1:43594:43594 -v luna-data:/var/lib/luna --stop-timeout 90 \
  -e LUNA_BOTS_BASE_ONLINE_COUNT=50 ghcr.io/cbartram/luna:latest
```

Bots are the main cost of a world. If your machine struggles, lower the bot count first.

## Play with friends

A new world is set up for one person on one machine. Before you invite anyone, change four things, in this order.

1. **Lock down accounts.** Set `game.runtime_mode` to `PRODUCTION`, so new accounts are ordinary players, and replace
   `game.developer_usernames` with your own account names. Developers can spawn items and shut the server down, so
   do this before the server is reachable. With Docker, pass `-e LUNA_GAME_RUNTIME_MODE=PRODUCTION` and
   `-e LUNA_GAME_DEVELOPER_USERNAMES=yourname`. Choose the mode before anyone sets a bank PIN, because the PIN key
   file is tied to the mode and Luna will not start if it changes afterwards.
2. **Make the server reachable.** From source, set `game.bind_address` to `0.0.0.0`. With Docker, publish the port
   on every interface by writing `-p 43594:43594` in place of `-p 127.0.0.1:43594:43594`. Then open TCP port 43594
   on your firewall or router.
3. **Generate your own login keys.** The keys in this repository are public, so anyone can read them. Run
   `./gradlew rsakeygen`, copy `build/rsakeygen/rsapriv.json` into the server's `data/net/rsa/` folder, and put the
   `modulus` and `exponent` from `rsapub.json` into the client's `client.properties` as `rsaModulus` and
   `rsaExponent`.
4. **Give your friends a client.** In `luna-client`, set `connectHost` in `client.properties` to your address, then
   run `./gradlew jar`. Send them `build/libs/luna-dev.jar`. It holds the settings and the game cache, and starts
   with `java -jar luna-dev.jar` on any machine with Java 21.

The upstream wiki covers each of these in depth: [Security](https://github.com/luna-rs/luna/wiki/Security) and
[Server settings](https://github.com/luna-rs/luna/wiki/Server-Configuration).

## Where your data lives

| What | Where |
| --- | --- |
| Player saves | `data/game/saved_players/` |
| Bot saves | `data/game/bots/saved_bots/` |
| Server logs | `data/logs/` |
| Bank PIN and IP hashing keys | `.config/luna-security/` in your home folder |
| Everything, when using Docker | The volume mounted at `/var/lib/luna` |
| The client's game cache | `luna/cache/` in your home folder |
| The client's settings | `client.properties` beside the client |

Back up the saves together with the security keys. Bank PINs and IP bans cannot be read without them.

## Troubleshooting

| What you see | What to do |
| --- | --- |
| `JAVA_HOME is not set and no 'java' command could be found` | No Java is installed. Use one of the commands under [What you need](#what-you-need) |
| `Unresolved reference: ceilDiv` in the server, or `Dependency requires at least JVM runtime version 21` in the client | Something is running Gradle on an older JDK. In IntelliJ, open Settings, Build Tools, Gradle and set the Gradle JVM to 21 |
| The cache download fails, or you are offline | Download a revision 377 cache yourself, for example from the [client releases](https://github.com/luna-rs/luna-client/releases), and pass it once with `./gradlew run -PcacheZip=path/to/cache.zip` |
| `Another Luna server or IP migration is using this world directory` | A server is already running from this folder. Stop it first, or use that one |
| The server stops at startup because the port is taken | Another program uses 43594. Set `game.port` to a free port and set `connectPort` in the client's `client.properties` to match |
| The client cannot connect | Check that the server logged `Luna is now online`, and that `connectHost` and `connectPort` in `client.properties` point at it. With Docker, check that the container publishes the port: `docker ps` |
| Login fails right after you changed keys | The client's `rsaModulus` and `rsaExponent` must come from the same pair as the server's `rsapriv.json` |
| The server is slow or runs out of memory | Lower `bots.base_online_count`. The benchmarks ran 1,500 bots in a 6 GB heap |
| Areas such as Prifddinas are empty or black in the client, or walls stand where the server lets you walk | The server and the client have different caches. Update both repositories, delete `data/game/cache` in `luna`, and start both again. The download only happens when that folder is empty |
| You want a different cache | Delete `data/game/cache`, then run once with `-PcacheZip=path/to/cache.zip`. Use the same cache for the client |

Still stuck? Ask in the upstream project's [Discord](https://discord.gg/bqkGY7cmVX).

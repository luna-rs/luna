# Running Luna in Docker

The image compiles the server, downloads the revision 377 cache, draws the bot dashboard's map from it, and runs Luna as
an unprivileged user. Everything the server writes, such as saves, bot state, logs and security keys, lives on one volume
mounted at `/var/lib/luna`.

## Quick start

```bash
docker run -d --name luna -p 127.0.0.1:43594:43594 -v luna-data:/var/lib/luna --stop-timeout 90 ghcr.io/cbartram/luna:latest
docker logs -f luna
```

This pulls the image that CI publishes from `master`, so there is nothing to clone or build. The server is ready when
it logs `Luna is now online on port 43594`. The first start takes a minute or two, because the server loads the cache
and every plugin, then generates the bots' web walking graph.

From a clone of the repository, Compose runs the same image with the settings in `compose.yaml`:

```bash
docker compose up -d
docker compose logs -f luna
```

## Building the image yourself

To run the code in your checkout instead of the published image:

```bash
docker compose up -d --build
```

Without Compose:

```bash
docker build -t luna .
docker run -d --name luna -p 127.0.0.1:43594:43594 -v luna-data:/var/lib/luna --stop-timeout 90 luna
```

The build needs no JDK on the host. The examples below use the name `luna` for the image. With the published image,
write `ghcr.io/cbartram/luna:latest` in its place.

A Compose build is named `ghcr.io/cbartram/luna:latest` on your machine, and Compose keeps using it. Run
`docker compose pull` to go back to the published image.

## Connecting and stopping

Connect with the [Luna client](https://github.com/cbartram/luna-client). Its default `connectHost` of `127.0.0.1`
works for a container on the same machine, so `./gradlew run` in the client is all it takes.

The examples and `compose.yaml` publish the game port on `127.0.0.1`, so only your own machine can connect. A new
world runs in development mode, where every new account has developer rights, including the right to shut the server
down. Before you let other machines in, set `LUNA_GAME_RUNTIME_MODE` to `PRODUCTION` and
`LUNA_GAME_DEVELOPER_USERNAMES` to your own account names, then publish the port on every interface with
`-p 43594:43594`, or `"43594:43594"` in `compose.yaml`. Players then set `connectHost` in the client's
`client.properties` to the Docker host.

Stop the server with `docker compose stop` or `docker stop`. Luna saves every player and bot before it exits, which can
take longer than Docker's default of 10 seconds, so give it time (`stop_grace_period` in `compose.yaml`, or
`--stop-timeout`). The server runs as uid 1000, so if you bind mount a host folder instead of using a named volume,
that user has to be able to write to it.

## How the data folder is kept up to date

Luna reads its game definitions from `data/` and writes its saves to the same folder, so the volume holds both. At
every start, before Luna runs, the entrypoint:

1. Copies every file under `data/` in the image onto the volume, so definitions always match the code in the image.
2. Deletes files that an earlier image shipped and this one does not, the same way `git pull` would. The list of
   shipped files is kept in `/var/lib/luna/.luna-image-files`.
3. Copies every file mounted under `/etc/luna` to the same path under `data/`, as described in the next section.
4. Leaves everything else alone: player and bot saves, the economy, clans, logs, and the bank PIN and IP hashing keys
   in `/var/lib/luna/.config/luna-security`.

`data/net/blacklisted_addresses.txt` is the exception to step 1. Luna writes IP bans to it, so the image only provides
it when it does not exist yet.

This means an edit to a shipped file on the volume, such as `data/luna.jsonc`, lasts only until the next start. Change
settings with environment variables or mount your own file under `/etc/luna` instead, as described below.

To upgrade, pull or build the new image and recreate the container: `docker compose pull` followed by
`docker compose up -d`, or `docker compose up -d --build` for your own build. Back up the whole volume, not just the
saves: bank PINs and IP bans cannot be read without the keys in `.config/luna-security`.

## Settings

Luna reads an environment variable for every setting in `data/luna.jsonc`, and the variable takes precedence over the
file. Its name is `LUNA_` followed by the setting's path in upper case, joined by underscores, so `game.runtime_mode`
is `LUNA_GAME_RUNTIME_MODE` and `bots.base_online_count` is `LUNA_BOTS_BASE_ONLINE_COUNT`. Booleans take `true` or
`false`, enum names are not case sensitive, and lists take a comma separated value or a JSON array. An empty variable
is ignored, so an empty list is written `[]`. For example:

```yaml
environment:
  LUNA_GAME_RUNTIME_MODE: PRODUCTION
  LUNA_GAME_DEVELOPER_USERNAMES: "alice,bob"
  LUNA_BOTS_BASE_ONLINE_COUNT: "100"
```

Settings you don't name keep the values in the file, including ones added by later versions. At startup Luna logs the
names of the variables it applied, without their values. It warns about a variable that starts with a section name,
such as `LUNA_GAME_` or `LUNA_BOTS_`, but matches no setting, which usually means a typo. To read the settings and their descriptions:

```bash
docker run --rm --entrypoint cat luna /opt/luna/data/luna.jsonc
```

The image sets `LUNA_GAME_BIND_ADDRESS` and `LUNA_GAME_WEBSOCKET_BIND_ADDRESS` to `0.0.0.0`, because a container is only
reachable through its network interface.

`JAVA_OPTS` sets the JVM options. The default, `-XX:MaxRAMPercentage=75 -XX:+UseG1GC -XX:MaxGCPauseMillis=20
-XX:InitiatingHeapOccupancyPercent=35`, sizes the heap to 75% of the container's memory limit. Give the container a
memory limit, or set `-Xmx` directly. The [benchmarks](../data/benchmarks) ran 1,500 bots with a 6 GiB heap.

## Replacing shipped files

Files mounted under `/etc/luna` are copied to the same path under `data/` at every start, after the image's files, so
`/etc/luna/luna.jsonc` replaces `data/luna.jsonc` and `/etc/luna/game/world/npc_spawns.jsonc` replaces the NPC spawns.
Environment variables still take precedence over a replaced `luna.jsonc`. To manage the whole settings file yourself:

```yaml
volumes:
  - luna-data:/var/lib/luna
  - ./luna.jsonc:/etc/luna/luna.jsonc:ro
```

A replaced `luna.jsonc` has to keep up with settings that new versions add, which environment variables avoid. When
you stop mounting a file the image ships, the next start restores the image's version. A copied file the image does
not ship stays on the volume until you delete it.

Mount files under `/etc/luna` rather than inside `/var/lib/luna/data`. A mount inside the volume makes the container
runtime create its folders as root, which the server cannot write to, so the container would stop at its first start.
The entrypoint never writes or deletes a file that is mounted inside `data/` anyway.

## RSA keys

The image ships the repository's development key pair, which matches the default client. Anyone can read that private
key, so a public server needs its own pair. Generate one with `./gradlew rsakeygen`, mount the private key, and build
your client with the public key:

```yaml
volumes:
  - luna-data:/var/lib/luna
  - ./rsapriv.json:/etc/luna/net/rsa/rsapriv.json:ro
```

## Players behind a proxy

Luna accepts `connection_limit` connections (2 by default) from each source address. When something in front of the
server replaces the player's address with its own, such as a Kubernetes proxy or a load balancer that does not keep
client addresses, every player shares that proxy's address. Raise the limit in that case, for example with
`LUNA_GAME_CONNECTION_LIMIT=50`, and keep in mind that an IP ban would then block the proxy.

## Browser client

The optional WebSocket listener for the browser client is off by default. Enable it with environment variables, set
`allowed_origins` to your website, and publish port 43595:

```yaml
ports:
  - "43594:43594"
  - "43595:43595"
environment:
  LUNA_GAME_WEBSOCKET_ENABLED: "true"
  LUNA_GAME_WEBSOCKET_ALLOWED_ORIGINS: "https://play.example.com"
```

The listener does not handle TLS, so a public HTTPS site needs a proxy in front of it. See the
`io.luna.net.websocket` package documentation for the other settings.

## Building with another cache

The image has the cache that CI tests against: the revision 377 one with newer map areas added. Use the same one for the
client. To use another one, pass its URL and SHA-256:

```bash
docker build -t luna --build-arg LUNA_CACHE_URL=https://example.com/cache.zip --build-arg LUNA_CACHE_SHA256=<hash> .
```

## Running another command

Arguments to the container replace the server command, and run after the data folder is prepared. For example, to
open a shell on the volume while the server is stopped:

```bash
docker compose run --rm luna bash
```

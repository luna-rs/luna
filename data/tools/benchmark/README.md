# Run a Luna benchmark

Use this tool to see how Luna handles a chosen number of in-game bots and socket players. It starts a temporary world on your machine, runs the workload, saves a report, and shuts the world down.

## 1. Get ready

Install **Java 21** and **Python 3.11 or newer** on the machine running the benchmark. Use a revision 377 cache that matches the checkout. You can point the benchmark at a ZIP or a folder containing `main_file_cache.dat` and `main_file_cache.idx0` through `main_file_cache.idx4`.

## 2. Copy and edit the settings

Run these commands from the root of your Luna checkout.

```sh
cp data/tools/benchmark/benchmark.example.json data/tools/benchmark/benchmark.json
```

On Windows, use `Copy-Item` in place of `cp`. Open `data/tools/benchmark/benchmark.json` and set `cache` to your cache path. The default points to `data/game/cache` in the checkout. Relative paths are resolved from the folder containing the settings file.

| Setting | What to put in it |
| --- | --- |
| `players` | Number of temporary players connecting through real sockets. Start with 10. Use 0 for an in-game-bot-only run. |
| `world_bots` | Number of ordinary Luna bots. The workload begins after the configured minimum is online. |
| `minimum_bots` | Lowest acceptable bot count during the measurement. Leave it at `null` to require the target, or allow a small range for normal bot logouts. |
| `measurement_seconds` | Time at the requested load. Use 60 for one minute or 3600 for an hour. The range is 30 seconds to 24 hours. |
| `fault_players` | Number of players to drop and reconnect after measuring load. Use 0 to skip this. For 500 players, 50 leaves 450 playing through the test. |
| `transport` | Use `websocket`, `tcp`, or `mixed`. |
| `heap` | JVM heap limit for the disposable server. Use a value such as `4g` or `6g` and leave machine memory available for the OS and clients. |
| `walk_graph` | Optional path to a generated navigation graph for this cache. Leave it at `null` to let Luna prepare its navigation data. |
| `seed_run` | Optional path to a finished benchmark folder in this checkout's `build/network-bot`. Reuses its temporary bot saves and their matching market ledger. |
| `warmup_timeout_seconds` | Time allowed for the minimum bot population to join. Increase it if you are starting a large population on a slower machine. |

To repeat the larger WebSocket workload for an hour, set `players` to 500, `world_bots` to 1250, `measurement_seconds` to 3600, `fault_players` to 50, and `heap` to `6g`.

## 3. Run it

```sh
python3 data/tools/benchmark/run.py --check
python3 data/tools/benchmark/run.py
```

On Windows, use `python` if that is how you invoke Python 3. The first command checks your settings. The second builds Luna through the Gradle wrapper and starts the benchmark. Use `--skip-build` to repeat a run from the same compiled checkout or `--offline` to build from an existing Gradle cache. Keep the terminal session alive for a long cloud run, for example in `tmux`.

## 4. Read your results

Open the `capacity.json` file in the printed `build/network-bot/run-…` folder.

- **Population** shows the smallest and largest observed populations. Check these before comparing two runs.
- **Tick work** shows how long Luna took to do its work each tick. A p95 of 400 ms means 95% of measured ticks took 400 ms or less. `tick_work_over_600ms` counts ticks that exceeded Luna's 600 ms budget. The report tracks tick work, population, activity, and connection recovery separately.
- **Connection recovery** shows how many silent clients the server timed out, how many rejoined and resumed movement, and how many of the continuous clients kept playing through the faults.
- **CPU and memory** show server JVM usage. A CPU reading of 200% of one core represents about two cores. Heap use and direct buffers are sampled separately.

The run folder also contains the server log, individual client CSVs, and disposable data. Long runs generate larger logs. The socket clients send walking traffic to listeners bound to loopback. The runner compiles temporary tick-timing and bot-warmup instrumentation inside the run folder.

## What was `scripts/performance`?

It was the historical benchmark that compared pinned Luna revisions with 800 in-process wandering bots. The reports and the historical runner serve different jobs. The public historical reports remain under `data/benchmarks`. The private Beta checkout keeps the historical runner in `data/tools/benchmark/historical`.

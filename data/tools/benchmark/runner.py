import csv
import json
import math
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import tempfile
import time
from zipfile import ZipFile


TOOL = Path(__file__).resolve().parent
ROOT = TOOL.parents[2]
OUTPUT = ROOT / "build/network-bot"
CLASSPATH_FILE = ROOT / "build/network-bot-classpath.txt"
JSONC = re.compile(r'("(?:\\.|[^"\\])*")|//[^\r\n]*|/\*.*?\*/', re.DOTALL)
LOOPBACK = "127.0.0.1"
CACHE_STORES = ("main_file_cache.dat", *(f"main_file_cache.idx{index}" for index in range(5)))


def isolated_ports():
    with socket.socket() as tcp, socket.socket() as web:
        for listener in (tcp, web):
            for _ in range(50):
                try:
                    listener.bind((LOOPBACK, 49152 + secrets.randbelow(16384)))
                    break
                except OSError:
                    continue
            else:
                raise RuntimeError("Could not reserve a loopback benchmark port.")
        return tcp.getsockname()[1], web.getsockname()[1]


def install_cache(cache, destination):
    destination.mkdir(parents=True)
    if cache.is_dir():
        for name in CACHE_STORES:
            shutil.copyfile(cache / name, destination / name)
        return

    with ZipFile(cache) as archive:
        members = {}
        for member in archive.infolist():
            name = Path(member.filename).name
            if not member.is_dir() and name in CACHE_STORES:
                if name in members:
                    raise ValueError(f"The cache ZIP contains more than one {name}.")
                members[name] = member
        for name in CACHE_STORES:
            if name not in members:
                raise ValueError(f"The cache ZIP is missing {name}.")
            with archive.open(members[name]) as source, (destination / name).open("xb") as target:
                shutil.copyfileobj(source, target)


def prepare(directory, cache, tcp, web, bots, walk_graph, runtime_mode):
    config = json.loads(JSONC.sub(lambda match: match[1] or "",
                                  (ROOT / "data/luna.jsonc").read_text(encoding="utf-8-sig")))
    tracked = subprocess.check_output(["git", "ls-files", "-z", "--", "data"], cwd=ROOT)
    for raw in filter(None, tracked.decode().split("\0")):
        relative = Path(raw)
        if relative.parts[1] in ("luna.jsonc", "tools", "benchmarks") or any(
            part in relative.parts for part in ("saved_players", "saved_bots", "rsa", "cache", "logs")
        ):
            continue
        source = ROOT / relative
        if not source.is_file() or source.is_symlink():
            raise ValueError(f"Expected a regular tracked file at {relative}.")
        target = directory / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, target)

    install_cache(cache, directory / "data/game/cache")
    if walk_graph:
        graph_target = directory / "data/game/bots/webwalk/walk_graph.jsonc"
        graph_target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(walk_graph, graph_target)
    for name in ("game/saved_players", "game/bots/saved_bots", "game/bots/logs", "logs"):
        (directory / "data" / name).mkdir(parents=True, exist_ok=True)

    config["game"].update(bind_address=LOOPBACK, port=tcp, runtime_mode=runtime_mode,
                          developer_usernames=[], serializer="JsonGameSerializer",
                          connection_limit=30, autosave_minutes=0,
                          starting_position={"x": 3193, "y": 3429})
    config["game"]["websocket"].update(enabled=True, bind_address=LOOPBACK, port=web, path="/game",
                                       allowed_origins=["http://127.0.0.1"], trusted_proxy_addresses=[])
    config["economy"]["sql_item_market"] = False
    config["bots"]["base_online_count"] = bots
    config["database"] = {"host": LOOPBACK, "port": 1, "username": "unused", "password": "unused"}
    (directory / "data/luna.jsonc").write_text(json.dumps(config, indent=2), encoding="utf-8")
    (directory / ".network-bot-fixture").touch()


def java_command(tool, directory, name, args):
    # Native Windows command lines are short relative to the absolute Gradle dependency paths.
    argfile = directory / f"{name}.args"
    argfile.write_text("\n".join('"' + str(arg).replace("\\", "/").replace('"', '\\"') + '"' for arg in args),
                       encoding="utf-8")
    return [tool, f"@{argfile}"]


def wait_ready(server, log):
    deadline = time.monotonic() + 900
    with log.open(encoding="utf-8", errors="replace") as output:
        while server.poll() is None and time.monotonic() < deadline:
            if any(line.strip() == "NETWORK_BOT_READY" for line in output):
                return
            time.sleep(0.2)
    raise RuntimeError(f"Disposable server did not become ready. See {log}.")


def provision_accounts(java, directory, classpath, env, tcp, web, count):
    credential = directory / ".network-bot-account"
    credential.write_text("Nb42" + secrets.token_hex(7), encoding="ascii")
    command = java_command(java, directory, "seed-account", [
        "-cp", classpath, "NetworkBot", tcp, web, 1, 0, "tcp"
    ])
    with (directory / "provision.log").open("w", encoding="utf-8") as results:
        subprocess.run(command, cwd=directory, env=env, stdout=results, stderr=subprocess.STDOUT,
                       timeout=35, check=True)
    accounts = directory / "data/game/saved_players"
    seed = accounts / "network0.json"
    deadline = time.monotonic() + 15
    while not seed.is_file():
        if time.monotonic() > deadline:
            raise RuntimeError("The fixture account did not complete its normal logout save.")
        time.sleep(.2)
    for index in range(1, count):
        shutil.copyfile(seed, accounts / f"network{index}.json")
    # The seed save is written before the logout service releases its account reservation.
    time.sleep(2)


def percentiles(values):
    if not values:
        return None
    ordered = sorted(values)
    return {
        name: round(ordered[math.ceil(len(ordered) * quantile) - 1], 1)
        for name, quantile in (("p50", .50), ("p95", .95), ("p99", .99), ("max", 1.00))
    }


def clock_ms():
    return time.time_ns() // 1_000_000


def telemetry(log, prefix):
    with log.open(encoding="utf-8", errors="replace") as source:
        for line in source:
            if line.startswith(prefix + ",") and line.endswith("\n"):
                yield tuple(map(int, line.strip().split(",")[1:]))


def wait_population(log, players, bots, timeout, processes):
    deadline = time.monotonic() + timeout
    last = None
    while time.monotonic() < deadline:
        if any(process.poll() is not None for process in processes):
            raise RuntimeError(f"A fixture process exited while waiting for {players} players.")
        last = latest_tick(log)
        if last and clock_ms() - last[0] < 3000 and last[2] == players and last[3] >= bots:
            return last
        time.sleep(0.4)
    raise RuntimeError(f"Population did not reach {players} socket players and at least {bots} bots; last tick was {last}.")


def latest_tick(log):
    with log.open("rb") as source:
        size = source.seek(0, os.SEEK_END)
        source.seek(max(0, size - 131072))
        lines = source.read().split(b"\n")[1:-1]
    for line in reversed(lines):
        if line.startswith(b"NETWORK_BOT_TICK,"):
            return tuple(map(int, line.strip().split(b",")[1:]))
    return None


def client_rows(path):
    with path.open(encoding="utf-8", newline="") as source:
        yield from csv.DictReader(source)


def summarize_server(log, begin, end):
    ticks = [row for row in telemetry(log, "NETWORK_BOT_TICK") if begin <= row[0] <= end]
    resources = [row for row in telemetry(log, "NETWORK_BOT_RESOURCE") if begin <= row[0] <= end]
    if len(ticks) < 2 or len(resources) < 2:
        raise RuntimeError("Insufficient server telemetry")
    cpu = [(right[1] - left[1]) / ((right[0] - left[0]) * 1_000_000) * 100
           for left, right in zip(resources, resources[1:]) if right[0] > left[0]]
    mib = 1024 * 1024
    return {
        "seconds": round((end - begin) / 1000, 2),
        "socket_players_min": min(tick[2] for tick in ticks),
        "socket_players_peak": max(tick[2] for tick in ticks),
        "world_bots_min": min(tick[3] for tick in ticks),
        "world_bots_peak": max(tick[3] for tick in ticks),
        "ticks": len(ticks),
        "tick_work_ms": percentiles([tick[4] / 1_000_000 for tick in ticks]),
        "tick_work_over_600ms": sum(tick[4] > 600_000_000 for tick in ticks),
        "tick_gap_ms": percentiles([tick[1] / 1_000_000 for tick in ticks[1:]]),
        "tick_gaps_over_900ms": sum(tick[1] > 900_000_000 for tick in ticks[1:]),
        "tick_sequence_breaks": sum(right[5] != left[5] + 1 for left, right in zip(ticks, ticks[1:])),
        "server_cpu_median_percent_of_one_core": round(percentiles(cpu)["p50"], 1),
        "server_cpu_peak_percent_of_one_core": round(max(cpu), 1),
        "heap_mib": percentiles([row[2] / mib for row in resources]),
        "heap_last_mib": round(resources[-1][2] / mib, 1),
        "direct_buffers_last_mib": round(resources[-1][4] / mib, 1),
        "jvm_threads_last": resources[-1][5],
        "gc_events": resources[-1][6] - resources[0][6],
        "gc_collection_ms": resources[-1][7] - resources[0][7],
    }


def run(args):
    import capacity

    java = shutil.which("java")
    javac = shutil.which("javac")
    if not java or not javac:
        raise RuntimeError("Put the Java 21 JDK on PATH.")
    OUTPUT.mkdir(parents=True, exist_ok=True)
    directory = Path(tempfile.mkdtemp(prefix="run-", dir=OUTPUT))
    print(f"NetworkBot results: {directory}", flush=True)
    tcp, web = isolated_ports()
    prepare(directory, args.cache, tcp, web, args.world_bots, args.walk_graph, args.runtime_mode)
    if args.seed_run:
        prior_fixture = args.seed_run
        seed_bots = prior_fixture / "data/game/bots/saved_bots"
        if not prior_fixture.is_relative_to(OUTPUT.resolve()) or not (prior_fixture / ".network-bot-fixture").is_file():
            raise ValueError("Use saved bots from a prior disposable NetworkBot run.")
        prior_log = (prior_fixture / "server.log").read_text(encoding="utf-8", errors="replace")
        if "Mass save complete" not in prior_log or "The application will now exit." not in prior_log:
            raise ValueError("The seed fixture must have finished its shutdown save.")
        logged_in = set(re.findall(r"^INFO: ([a-z0-9 _]+) has logged in\.$", prior_log, re.MULTILINE))
        copies = [save for save in seed_bots.glob("*.json") if save.stem in logged_in]
        if not copies:
            raise ValueError("No successfully loaded bot saves in the seed fixture.")
        for save in copies:
            shutil.copyfile(save, directory / "data/game/bots/saved_bots" / save.name)
        market = directory / "data/game/market"
        market.mkdir(parents=True, exist_ok=True)
        for name in ("item-market.json", "item-market.json.wal"):
            store = prior_fixture / "data/game/market" / name
            if store.is_file():
                shutil.copyfile(store, market / name)
    runtime = os.pathsep.join(CLASSPATH_FILE.read_text(encoding="utf-8").splitlines())
    classes = directory / "classes"
    classes.mkdir()
    env = {name: value for name, value in os.environ.items()
           if not name.upper().startswith("LUNA_")
           and name.upper() not in {"INVOCATION_ID", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"}}
    game_service = (ROOT / "src/main/java/io/luna/game/GameService.java").read_text(encoding="utf-8")
    entry = "protected void runOneIteration() {\n        process();\n    }"
    if game_service.count(entry) != 1:
        raise RuntimeError("The tick entry point changed. Review the fixture instrumentation.")
    overlay = directory / "GameService.java"
    overlay.write_text(game_service.replace(entry, """protected void runOneIteration() {
        long tickStarted = System.nanoTime();
        process();
        io.luna.NetworkBotMetrics.tick(world, tickStarted, System.nanoTime() - tickStarted);
    }"""), encoding="utf-8")
    overlays = [overlay]
    if args.world_bots:
        schedule = (ROOT / "src/main/java/io/luna/game/model/mob/bot/schedule/BotScheduleService.java"
                    ).read_text(encoding="utf-8")
        for name, original, warmup in (("MAX_NEW_LOGINS_PER_PASS", 15, 120),
                                       ("MAX_LOGINS_PER_PASS", 120, 400),
                                       ("LOGIN_BATCH_SIZE", 3, 12)):
            declaration = f"private static final int {name} = {original};"
            if schedule.count(declaration) != 1:
                raise RuntimeError(f"Review the fixture-only bot warmup overlay for {name}.")
            schedule = schedule.replace(declaration, f"private static final int {name} = {warmup};")
        schedule_overlay = directory / "BotScheduleService.java"
        schedule_overlay.write_text(schedule, encoding="utf-8")
        overlays.append(schedule_overlay)
    subprocess.run(java_command(javac, directory, "compile", [
        "--release", "21", "-proc:none", "-cp", runtime, "-d", classes, *overlays, *sorted(TOOL.glob("*.java"))
    ]), cwd=directory, env=env, check=True)

    classpath = os.pathsep.join((str(classes), runtime))
    log = directory / "server.log"
    # Keep the fixture's managed security keys inside the disposable world.
    fixture_home = directory / "home"
    fixture_home.mkdir()
    with log.open("w", encoding="utf-8") as server_log:
        server = subprocess.Popen(java_command(java, directory, "server", [
            f"-Xmx{args.heap}", f"-Duser.home={fixture_home}", "-cp", classpath, "io.luna.NetworkBotServer"
        ]), cwd=directory, env=env, stdout=server_log, stderr=subprocess.STDOUT)
        try:
            wait_ready(server, log)
            if args.players:
                count = max(args.players, len(capacity.WALK_ROUTES))
                provision_accounts(java, directory, classpath, env, tcp, web, count)
            ready = wait_population(log, 0, args.minimum_bots, args.warmup_timeout_seconds, [server])
            print(f"Warmup reached {ready[3]} in-world bots.", flush=True)
            return capacity.exercise(java, directory, classpath, env, tcp, web, server, log, args)
        finally:
            (directory / ".network-bot-account").unlink(missing_ok=True)
            (directory / ".network-bot-stop").touch()
            try:
                server.wait(timeout=60)
            except subprocess.TimeoutExpired:
                server.terminate()
                try:
                    server.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    server.kill()
                    server.wait()
                raise RuntimeError("The disposable server exceeded its shutdown deadline.")

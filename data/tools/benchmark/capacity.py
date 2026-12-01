"""Runs a sustained 500-player workload and connection recovery on the owned local world."""

import collections
import json
import re
import subprocess
import time

from runner import client_rows, clock_ms, java_command, latest_tick, summarize_server, telemetry, wait_population


PLAYERS = 500
FAULT_GROUP = 50
CONTINUOUS = PLAYERS - FAULT_GROUP

# Starting tiles and first steps from the retained response-aware revision 377 replay.
WALK_ROUTES = (
    (3182, 3426, 3181, 3426), (3275, 3162, 3276, 3162),
    (2527, 3075, 2528, 3075), (3210, 3192, 3210, 3193), (2967, 3369, 2966, 3369),
    (3211, 3405, 3211, 3406), (2723, 3464, 2722, 3464), (2660, 3285, 2660, 3284),
    (3225, 3212, 3225, 3213), (2942, 3366, 2941, 3366), (3069, 3264, 3069, 3263),
    (2973, 3392, 2972, 3392), (3104, 3265, 3104, 3264),
    (2688, 3313, 2688, 3312), (2571, 3087, 2572, 3087), (2528, 3069, 2529, 3069),
    (2653, 3328, 2653, 3327), (2754, 3509, 2753, 3509),
)


def stage_accounts(directory, routes, count):
    saves = directory / "data/game/saved_players"
    route_map = [routes[index % len(routes)] for index in range(count)]
    for index, route in enumerate(route_map):
        save = saves / f"network{index}.json"
        data = json.loads(save.read_text(encoding="utf-8"))
        data["position"] = {"x": route[0], "y": route[1], "z": 0}
        save.write_text(json.dumps(data), encoding="utf-8")
    (directory / ".network-bot-routes.json").write_text(json.dumps(route_map), encoding="ascii")


def summarize_clients(paths, start, end):
    # A bit per account keeps an hour-long CSV from having to fit in memory.
    walkers = [0] * ((end - start) // 30_000)
    events = collections.Counter()
    for path in paths:
        for row in client_rows(path):
            stamp = row.get("epoch_ms")
            if not stamp or not stamp.isdigit() or not start <= int(stamp) < end:
                continue
            event = row["event"]
            events[event] += 1
            if event == "walk":
                bucket = (int(stamp) - start) // 30_000
                if bucket < len(walkers):
                    walkers[bucket] |= 1 << int(row["client"].removeprefix("network"))
    return [mask.bit_count() for mask in walkers], dict(events)


def exercise(java, directory, classpath, env, tcp, web, server, log, args):
    players = args.players
    fault_count = args.fault_players
    continuous_count = players - fault_count
    processes = []
    paths = {}
    report = {
        "target_players": players, "target_bots": args.world_bots, "minimum_bots": args.minimum_bots,
        "transport": args.transport, "runtime_mode": args.runtime_mode,
        "full_load_target_seconds": args.seconds, "fault_players": fault_count,
        "passed": False,
    }

    def write_report():
        temporary = directory / "capacity.json.tmp"
        temporary.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        temporary.replace(directory / "capacity.json")

    def launch(label, first, count, seconds, stop=None, stall=False):
        path = directory / f"{label}.csv"
        command = java_command(java, directory, label, [
            "-cp", classpath, "NetworkBot", tcp, web, count, seconds, args.transport, first,
            "stall" if stall else "play", *([stop] if stop else [])
        ])
        with path.open("w", encoding="utf-8") as results, \
                (directory / f"{label}-errors.log").open("w", encoding="utf-8") as errors:
            process = subprocess.Popen(command, cwd=directory, env=env, stdout=results, stderr=errors)
        paths[label] = path
        processes.append(process)
        return process

    def population(count, *clients, timeout=75):
        return wait_population(log, count, args.minimum_bots, timeout, [server, *clients])

    def hold(seconds, *clients, progress=False):
        started = time.monotonic()
        deadline = started + seconds
        next_notice = started + 60
        while time.monotonic() < deadline:
            if any(process.poll() is not None for process in (server, *clients)):
                raise RuntimeError("An active server or client process exited during the workload.")
            now = time.monotonic()
            if progress and now >= next_notice:
                tick = latest_tick(log)
                if tick is not None:
                    print(f"{int(now - started)} / {seconds}s measured, {tick[3]} bots and {tick[2]} players.",
                          flush=True)
                next_notice += 60
            time.sleep(min(1, max(0, deadline - now)))

    def finish(process, label, count, timeout=90):
        if process.wait(timeout=timeout) != 0:
            raise RuntimeError(f"{label} exited with errors")
        completed = {row["client"] for row in client_rows(paths[label]) if row["event"] == "completed"}
        if len(completed) != count:
            raise RuntimeError(f"Only {len(completed)}/{count} {label} clients completed")

    def verify_group(label):
        joined, walked, errors = set(), set(), 0
        for row in client_rows(paths[label]):
            if row["event"] == "login":
                joined.add(row["client"])
            elif row["event"] == "walk":
                walked.add(row["client"])
            elif row["event"] == "error":
                errors += 1
        if (len(joined), len(walked), errors) != (fault_count, fault_count, 0):
            raise RuntimeError(f"{label}: {len(joined)} authenticated, {len(walked)} walked, {errors} errors.")

    try:
        stable = []
        stable_labels = []
        first_wave = None
        stable_stop = directory / ".benchmark-stop-clients"
        if players:
            accounts = max(players, len(WALK_ROUTES))
            stage_accounts(directory, WALK_ROUTES, accounts)
            canary = launch("walking-canary", 0, len(WALK_ROUTES), 10)
            canary.wait(timeout=72)
            probes = list(client_rows(paths["walking-canary"]))
            walkers = {row["client"] for row in probes if row["event"] == "completed"} & {
                row["client"] for row in probes if row["event"] == "walk"
            }
            routes = [route for index, route in enumerate(WALK_ROUTES) if f"network{index}" in walkers]
            if len(routes) < min(players, 12):
                raise RuntimeError(f"Only {len(routes)} walking routes passed their canary.")
            population(0)
            hold(4)
            stage_accounts(directory, routes, accounts)
            report["verified_route_count"] = len(routes)
            print(f"Checking {args.world_bots} bots before the socket workload.", flush=True)
            begin = clock_ms()
            hold(30)
            report["bots_only"] = summarize_server(log, begin, clock_ms())

            for first in range(0, continuous_count, 150):
                label = f"stable-{len(stable) + 1}"
                stable_labels.append(label)
                stable.append(launch(label, first, min(150, continuous_count - first), args.seconds + 300, stable_stop))
            population(continuous_count, *stable, timeout=95)
            if fault_count:
                first_wave = launch("fault-cohort-initial", continuous_count, fault_count, args.seconds + 120)
                population(players, *stable, first_wave)
            hold(10, *stable, *([first_wave] if first_wave else []))

        steady_start = clock_ms()
        report["measurement_started_ms"] = steady_start
        write_report()
        print(f"Measuring {players} socket players and at least {args.minimum_bots} world bots for {args.seconds}s.",
              flush=True)
        hold(args.seconds, *stable, *([first_wave] if first_wave else []), progress=True)
        steady_end = clock_ms()
        report["full_load"] = summarize_server(log, steady_start, steady_end)
        full = report["full_load"]
        if players:
            labels = stable_labels + (["fault-cohort-initial"] if first_wave else [])
            # The hold uses a monotonic clock. Use the planned length so a wall-clock
            # rounding difference cannot drop the last complete activity bucket.
            sample_end = steady_start + args.seconds * 1000
            walkers, events = summarize_clients([paths[label] for label in labels], steady_start, sample_end)
            report["full_load_walkers_per_30s"] = walkers
            report["full_load_gameplay_events"] = events
        report["tick_budget_passed"] = full["tick_work_over_600ms"] == 0 and full["tick_sequence_breaks"] == 0
        report["population_passed"] = full["socket_players_min"] == players and full["world_bots_min"] >= args.minimum_bots
        report["activity_passed"] = not players or (
            len(report["full_load_walkers_per_30s"]) == args.seconds // 30
            and all(count == players for count in report["full_load_walkers_per_30s"])
        )
        write_report()

        if first_wave:
            print(f"Dropping {fault_count} clients while {continuous_count} keep playing.", flush=True)
            abrupt = clock_ms()
            first_wave.kill()
            first_wave.wait(timeout=10)
            population(continuous_count, *stable)
            hold(6, *stable)
            verify_group("fault-cohort-initial")
            report["abrupt_disconnects"] = fault_count

            silent = launch("fault-cohort-idle", continuous_count, fault_count, 17, stall=True)
            population(players, *stable, silent)
            finish(silent, "fault-cohort-idle", fault_count)
            population(continuous_count, *stable)
            hold(6, *stable)
            verify_group("fault-cohort-idle")
            idle_events = list(client_rows(paths["fault-cohort-idle"]))
            with log.open(encoding="utf-8", errors="replace") as source:
                read_timeouts = {
                    match[1] for line in source
                    if (match := re.search(r"\(account (network\d+)\), no incoming data received before the read timeout", line))
                }
            expected = {f"network{index}" for index in range(continuous_count, players)}
            if read_timeouts != expected or sum(row["event"] == "peer_closed" for row in idle_events) != fault_count:
                raise RuntimeError(f"Expected {fault_count} idle timeouts from the fault cohort, saw {len(read_timeouts)}.")
            report["server_confirmed_idle_timeouts"] = fault_count
            all_idle = max(int(row["epoch_ms"]) for row in idle_events if row["event"] == "stall")
            first_closed = min(int(row["epoch_ms"]) for row in idle_events if row["event"] == "peer_closed")

            rejoined = launch("rejoined-cohort", continuous_count, fault_count, 22)
            population(players, *stable, rejoined)
            finish(rejoined, "rejoined-cohort", fault_count)
            verify_group("rejoined-cohort")
            population(continuous_count, *stable)
            report["rejoined_and_played"] = fault_count
            report["fault_window"] = summarize_server(log, abrupt, clock_ms())
            report["continuous_clients_active_while_all_fault_clients_idle"] = len({
                row["client"] for label in stable_labels for row in client_rows(paths[label])
                if row["event"] == "walk" and (row.get("epoch_ms") or "").isdigit()
                and all_idle <= int(row["epoch_ms"]) <= first_closed
            })

        if stable:
            stable_stop.touch()
            for index, (process, label) in enumerate(zip(stable, stable_labels)):
                finish(process, label, min(150, continuous_count - index * 150))
            population(0)
            report["continuous_clients_completed"] = continuous_count
            recovery_start = clock_ms()
            hold(45)
            report["after_all_socket_players_left"] = summarize_server(log, recovery_start, clock_ms())
        report["connection_recovery_passed"] = None if not fault_count else (
            report["continuous_clients_active_while_all_fault_clients_idle"] == continuous_count
            and report["after_all_socket_players_left"]["socket_players_peak"] == 0
        )
        report["passed"] = all(report[key] for key in ("tick_budget_passed", "population_passed", "activity_passed")) \
            and report["connection_recovery_passed"] is not False
        write_report()
        print(f"Finished. Open {directory / 'capacity.json'} for results.", flush=True)
        return report["passed"]
    except BaseException as failure:
        report["failure"] = str(failure) or type(failure).__name__
        report["errors_by_cohort"] = {
            label: dict(collections.Counter(row.get("detail") or "Unknown error" for row in client_rows(path)
                                             if row.get("event") == "error"))
            for label, path in paths.items() if path.exists()
        }
        report["peak_socket_players_observed"] = max((row[2] for row in telemetry(log, "NETWORK_BOT_TICK")), default=0)
        write_report()
        raise
    finally:
        for process in processes:
            if process.poll() is None:
                process.kill()
                process.wait(timeout=10)

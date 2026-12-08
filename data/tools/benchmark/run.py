#!/usr/bin/env python3
"""Run a disposable Luna world benchmark using an editable JSON configuration."""

import argparse
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from types import SimpleNamespace
from zipfile import BadZipFile

from runner import CACHE_STORES, CLASSPATH_FILE, ROOT, TOOL, run


DEFAULTS = {
    "cache": "../../game/cache",
    "players": 10,
    "world_bots": 25,
    "minimum_bots": None,
    "measurement_seconds": 60,
    "fault_players": 0,
    "transport": "websocket",
    "runtime_mode": "PRODUCTION",
    "heap": "4g",
    "walk_graph": None,
    "seed_run": None,
    "warmup_timeout_seconds": 1200,
}


def load_config(path):
    path = path.resolve()
    raw = json.loads(path.read_text(encoding="utf-8-sig"))
    if not isinstance(raw, dict):
        raise ValueError("The benchmark config must be a JSON object.")
    unknown = raw.keys() - DEFAULTS.keys()
    if unknown:
        raise ValueError(f"Unknown settings: {', '.join(sorted(unknown))}.")
    values = DEFAULTS | raw
    if values["minimum_bots"] is None:
        values["minimum_bots"] = values["world_bots"]
    for name, minimum, maximum in (
        ("players", 0, 500), ("world_bots", 0, 1850), ("minimum_bots", 0, 1850),
        ("fault_players", 0, 499), ("measurement_seconds", 30, 86400),
        ("warmup_timeout_seconds", 30, 7200),
    ):
        value = values[name]
        if type(value) is not int or not minimum <= value <= maximum:
            raise ValueError(f"{name} must be a whole number from {minimum} through {maximum}.")
    if values["players"] + values["world_bots"] >= 2000:
        raise ValueError("Players and world bots together must total fewer than 2,000.")
    if values["minimum_bots"] > values["world_bots"]:
        raise ValueError("minimum_bots must be at or below world_bots.")
    if values["fault_players"] and values["fault_players"] >= values["players"]:
        raise ValueError("Set fault_players below players so some clients can remain online.")
    if values["transport"] not in ("tcp", "websocket", "mixed"):
        raise ValueError("Choose tcp, websocket, or mixed for transport.")
    if values["runtime_mode"] not in ("PRODUCTION", "DEVELOPMENT"):
        raise ValueError("Choose PRODUCTION or DEVELOPMENT for runtime_mode.")
    if not isinstance(values["heap"], str) or not re.fullmatch(r"[1-9][0-9]*[mMgG]", values["heap"]):
        raise ValueError("heap must be a Java memory size such as 4g or 2048m.")
    for name in ("cache", "walk_graph", "seed_run"):
        value = values[name]
        if value is None and name != "cache":
            continue
        if not isinstance(value, str) or not value.strip():
            raise ValueError(f"{name} must be a filesystem path.")
        values[name] = (path.parent / Path(value).expanduser()).resolve()
    cache = values["cache"]
    if cache.is_dir():
        missing = [name for name in CACHE_STORES if not (cache / name).is_file()]
        if missing:
            raise ValueError(f"Cache folder {cache} is missing {', '.join(missing)}.")
    elif not cache.is_file() or cache.suffix.lower() != ".zip":
        raise ValueError(f"Set cache to a revision 377 cache folder or ZIP. Current path: {cache}")
    if values["walk_graph"] and not values["walk_graph"].is_file():
        raise ValueError(f"Navigation graph does not exist: {values['walk_graph']}")
    values["seconds"] = values.pop("measurement_seconds")
    return SimpleNamespace(**values)


def main():
    if len(sys.argv) > 1 and sys.argv[1] == "historical":
        script = TOOL / "historical/run.py"
        if not script.is_file():
            print("This checkout includes the current-world benchmark. The pinned historical runner is in private Beta.",
                  file=sys.stderr)
            return 2
        return subprocess.run([sys.executable, script, *sys.argv[2:]], cwd=ROOT).returncode

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=TOOL / "benchmark.json",
                        help="JSON configuration file (default: data/tools/benchmark/benchmark.json)")
    parser.add_argument("--check", action="store_true", help="Validate the configuration without building or starting Luna")
    parser.add_argument("--skip-build", action="store_true", help="Reuse the Gradle classpath from a previous build")
    parser.add_argument("--offline", action="store_true", help="Build using dependencies already cached by Gradle")
    args = parser.parse_args()
    try:
        settings = load_config(args.config)
        if args.check:
            print(f"Ready to run {settings.world_bots} bots and {settings.players} players for {settings.seconds} seconds.")
            return 0
        if not args.skip_build:
            wrapper = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
            build = [str(wrapper), "--no-configure-on-demand", "-I", str(TOOL / "classpath.init.gradle"),
                     "networkBotClasspath"]
            if args.offline:
                build.append("--offline")
            subprocess.run(build, cwd=ROOT, check=True)
        if not CLASSPATH_FILE.is_file():
            raise ValueError("Build the benchmark first by running without --skip-build.")
        return 0 if run(settings) else 1
    except (ValueError, OSError, RuntimeError, BadZipFile, subprocess.SubprocessError) as failure:
        print(f"Benchmark could not finish: {failure}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())

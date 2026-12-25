#!/usr/bin/env python3
"""Plays the same matches on two server jars in turn and prints the medians side by side.

    ./gradlew :server:buildServerJar :api:loadFiles
    python3 scripts/compare_load.py --load services/api/build/load --before old/openrac-server.jar \
        --after services/server/build/libs/openrac-server-1.0.0.jar players=24 line=2,22,15

Several scenarios are separated by "and": players=2 and players=8 and players=24. The two jars take
turns, so that whatever else the machine does hits both.
"""

import argparse
import json
import statistics
import subprocess
import sys
import tempfile
from pathlib import Path

# Name, how to find it in a run's results, and how many decimals it needs.
ROWS = [
    ("server CPU, % of a core", lambda r: r["cpu"], 1),
    ("server memory, MB", lambda r: r["memory"], 0),
    ("up per player, datagrams/s", lambda r: r["up"]["datagrams"], 1),
    ("up per player, kbit/s", lambda r: r["up"]["udp"], 1),
    ("down per player, datagrams/s", lambda r: r["down"]["datagrams"], 1),
    ("down per player, kbit/s", lambda r: r["down"]["udp"], 1),
    ("movement that arrived, %", lambda r: share(r["ticks"]), 3),
    ("movement delay p50, ms", lambda r: r["ticks"]["p50"], 1),
    ("movement delay p95, ms", lambda r: r["ticks"]["p95"], 1),
    ("movement delay p99, ms", lambda r: r["ticks"]["p99"], 1),
    ("far players: movement that arrived, %", lambda r: share(r["farTicks"]), 3),
    ("far players: movement delay p95, ms", lambda r: r["farTicks"]["p95"] if r["farTicks"]["expected"] else None, 1),
    ("bad line: movement that arrived, %", lambda r: share(r["badTicks"]), 3),
    ("bad line: movement delay p99, ms", lambda r: r["badTicks"]["p99"] if r["badTicks"]["expected"] else None, 1),
    ("events that arrived, %", lambda r: share(r["events"]), 3),
    ("event delay p50, ms", lambda r: r["events"]["p50"], 1),
    ("event delay p99, ms", lambda r: r["events"]["p99"], 1),
    ("samples that came again, 1/s", lambda r: r["repeats"], 1),
    ("movement over TCP, 1/s", lambda r: r["fallbacks"], 2),
    ("lost connections", lambda r: r["disconnects"], 0),
    ("the players' own lateness p99, ms", lambda r: r["late"], 1),
]


def share(tally):
    """The percentage that arrived, or None when nothing was sent."""
    return 100 * tally["arrived"] / tally["expected"] if tally["expected"] else None


LATE = 5  # Milliseconds. Players later than that had too little of the machine to judge a server.
TRIES = 4


def play_fairly(args, jar, scenario):
    """A run whose players kept their time. One that did not is thrown away and played again."""
    for _ in range(TRIES):
        result = play(args, jar, scenario)

        if not result or result["late"] <= LATE:
            return result

        print(f"Threw a run on {jar} away: its players were {result['late']:.0f} ms late.", file=sys.stderr)

    return None


def play(args, jar, scenario):
    """One run in a process of its own. Returns its results, or None when it broke."""
    with tempfile.TemporaryDirectory(prefix="load-", dir="/tmp") as folder:
        output = Path(folder) / "result.json"
        command = [args.java, "-cp", f"{args.load}/*:{args.load}/classes", "-Djava.io.tmpdir=" + folder,
                   "com.openrac.server.net.MovementLoad", f"jar={jar}", f"output={output}", *scenario]
        run = subprocess.run(command, capture_output=True, text=True)

        if run.returncode:
            print(f"A run on {jar} broke:\n{run.stderr[-2000:]}", file=sys.stderr)
            return None

        return json.loads(output.read_text())


def describe(results, find, digits):
    """The median and the spread of one number over all runs."""
    values = [find(result) for result in results]

    if not values or None in values:
        return None, "none"

    median = statistics.median(values)

    return median, f"{median:.{digits}f} ({min(values):.{digits}f} to {max(values):.{digits}f})"


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--load", required=True, type=Path, help="what :api:loadFiles collected")
    parser.add_argument("--before", required=True, type=Path)
    parser.add_argument("--after", type=Path, help="leave it out to measure one jar")
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--java", default="java")
    parser.add_argument("--json", type=Path, help="where every single run goes")
    parser.add_argument("--after-options", default="", help="what only the newer jar can play, such as compact=true")
    parser.add_argument("scenario", nargs="+")
    args = parser.parse_args()

    scenarios = [part.split() for part in " ".join(args.scenario).split(" and ")]
    jars = [jar for jar in (args.before, args.after) if jar]
    kept = []

    for scenario in scenarios:
        results = [[] for _ in jars]

        for _ in range(args.runs):
            for index, jar in enumerate(jars):
                result = play_fairly(args, jar, scenario + (args.after_options.split() if index else []))

                if result:
                    results[index].append(result)
                    kept.append({"jar": str(jar), **result})

        print(f"\n### `{' '.join(scenario)}`, {args.runs} runs each\n")
        print("| | before | after | change |\n|---|---:|---:|---:|" if args.after else "| | |\n|---|---:|")

        for name, find, digits in ROWS:
            before, text = describe(results[0], find, digits)

            if before is None:
                continue

            if not args.after:
                print(f"| {name} | {text} |")
                continue

            after, other = describe(results[1], find, digits)
            change = f"{100 * (after - before) / before:+.0f} %" if before and after is not None else ""
            print(f"| {name} | {text} | {other} | {change} |")

        sys.stdout.flush()

    if args.json:
        args.json.write_text(json.dumps(kept, indent=2) + "\n")


if __name__ == "__main__":
    main()

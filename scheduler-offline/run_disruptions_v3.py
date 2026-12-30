"""Paired Monte Carlo stress tests of reserve-10. Only synthetic inputs, no running service."""
import argparse
from collections import defaultdict
from bisect import bisect_right
from concurrent.futures import ProcessPoolExecutor
import csv
import json
from math import ceil
from pathlib import Path

from disruptions_v3 import HERE, HORIZON, Plan, draw, empty_events, load_record, validate_levels

TARGET = HERE.parent / "backend/target"


def scenarios(plan, settings, seed, trial):
    """Each isolated shock is the exact corresponding part of the joint draw."""
    common, extra = draw(plan, settings["reference"], seed, trial)
    for cause, values in common.items():
        yield cause, dict(empty_events(), **{cause: values}), False
    yield "combined", common, False
    yield "combined-all-zones", dict(common, elevator=common["elevator"] | extra), False
    yield "combined-advance", common, True
    for level in ("mild", "severe"):
        yield level, draw(plan, settings[level], seed, trial)[0], False


def observe(plan, name, trial, events, advance=False):
    result = plan.simulate(events, advance=advance)
    # Per-person wait excludes extra elevator delay (already in travel), includes in-service pauses.
    return (name, trial, result["finish"], result["late_visits"], result["wait"],
            len(events["late"]), len(events["overrun"]), len(events["elevator"]),
            sum(events["elevator"].values()),
            "|".join(f"{s}@{down // 60}-{up // 60}" for s, down, up in events["outages"]))


def simulate_chunk(plan, settings, seed, trials):
    return [observe(plan, name, trial, events, advance) for trial in trials
            for name, events, advance in scenarios(plan, settings, seed, trial)]


def percentile(ordered, p):
    """Empirical inverse CDF. Input must be sorted and nonempty."""
    return ordered[(p * len(ordered) - 1) // 100]


def summarize(name, records, baseline):
    n = len(records)
    finishes = sorted(row[2] for row in records)
    quantiles = [percentile(finishes, p) for p in (50, 90, 95, 99)]
    q95 = quantiles[2]
    on_time = sum(t <= HORIZON for t in finishes)
    return [name, n, on_time, round(100 * on_time / n, 3), round(sum(finishes) / (n * 60), 2),
            *(round(q / 60, 2) for q in quantiles), round(finishes[-1] / 60, 2),
            ceil(max(0, q95 - baseline) / 60), ceil(max(0, q95 - HORIZON) / 60),
            round(sum(row[3] for row in records) / n, 3),
            round(sum(row[4] for row in records) / (6000 * n), 2),
            round(sum(row[8] for row in records) / (6000 * n), 2)]


def write_table(path, header, rows):
    with path.open("w", newline="", encoding="utf-8-sig") as f:
        writer = csv.writer(f)
        writer.writerow(header)
        writer.writerows(rows)


def run(plan, settings, seed, trials, workers, output):
    validate_levels(settings)
    if set(settings) != {"mild", "reference", "severe"} or trials < 1 or workers < 1:
        raise ValueError("expected three levels, positive trials and workers")
    baseline = plan.base["finish"]
    replay = plan.execute(empty_events())
    if {tid: (s, e) for tid, s, e in replay} != plan.original:
        raise ValueError("unperturbed replay did not match every original interval")
    print(f"reserve-10 {plan.fingerprint} finish={baseline / 60:g} min, "
          f"floor changes={len(plan.floors)}, other transfers={len(plan.uncertain)}", flush=True)
    controls = [observe(plan, "baseline", 0, empty_events())]
    for station in ("41", "71", "801"):
        outage = [(station, 82 * 60, 97 * 60)]
        controls.append(observe(plan, "pause-" + station, 0, dict(empty_events(), outages=outage)))
    if workers == 1:
        records = simulate_chunk(plan, settings, seed, range(1, trials + 1))
    else:
        size = ceil(trials / workers)
        with ProcessPoolExecutor(max_workers=workers) as pool:
            jobs = [pool.submit(simulate_chunk, plan, settings, seed,
                                range(start, min(start + size, trials + 1)))
                    for start in range(1, trials + 1, size)]
            records = [r for job in jobs for r in job.result()]

    grouped = defaultdict(list)
    for row in controls + records:
        grouped[row[0]].append(row)
    summary = [summarize(k, data, baseline) for k, data in grouped.items()]
    output.mkdir(parents=True, exist_ok=True)
    write_table(output / "trials.csv",
                ["case", "trial", "finishSec", "lateVisits", "queueAndPausePersonSec",
                 "lateArrivals", "overruns", "elevatorWaits", "elevatorPersonSec", "outagesMinutes"],
                controls + records)
    write_table(output / "summary.csv",
                ["情境", "模擬場數", "四小時內完成場數", "四小時內完成率(%)", "平均完工(分)", "P50(分)",
                 "P90(分)", "P95(分)", "P99(分)", "最慢完工(分)", "P95相較原排程需留(分)",
                 "P95超出四小時(分)", "平均逾時人數", "每人平均排隊和停站(分)", "每人平均額外候梯(分)"],
                summary)
    finishes = [sorted(r[2] for r in data) for data in grouped.values()]
    max_extra = ceil(max(0, max(times[-1] for times in finishes) - HORIZON) / 60)
    write_table(output / "coverage.csv", ["延長(分)", "場次總長(分)", *grouped.keys()],
                [[extra, 240 + extra,
                  *(round(bisect_right(times, HORIZON + 60 * extra) * 100 / len(times), 3)
                    for times in finishes)] for extra in range(max_extra + 1)])
    meta = dict(schedule=plan.fingerprint, baseline=plan.base, seed=seed, trialsPerScenario=trials,
                knownFloorChanges=len(plan.floors), otherTransfers=len(plan.uncertain), settings=settings)
    (output / "run.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    for row in summary:
        print(*row)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=TARGET / "v3-batch.jsonl")
    parser.add_argument("--config", type=Path, default=HERE / "disruptions_v3.json")
    parser.add_argument("--output", type=Path, default=TARGET / "v3-disruptions")
    parser.add_argument("--seed", type=int, default=20261230)
    parser.add_argument("--trials", type=int, default=5000)
    parser.add_argument("--workers", type=int, default=1)
    args = parser.parse_args()
    run(Plan(load_record(args.source)), json.loads(args.config.read_text(encoding="utf-8-sig")),
        args.seed, args.trials, args.workers, args.output)

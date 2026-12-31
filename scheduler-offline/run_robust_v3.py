"""Compare static bookings, online rerouting and successive capacity changes on paired A2 draws."""
import argparse
from concurrent.futures import ProcessPoolExecutor
import json
from math import sqrt
from pathlib import Path

from disruptions_v3 import HERE, HORIZON, empty_events, load_record
from robust_v3 import Clinic, Dispatch, StaticPlan
from run_disruptions_v3 import TARGET, percentile, write_table

CASES = ("original", "buffer", "dynamic", "both")
FIELDS = ["case", "seed", "trial", "finishSec", "lateVisits", "waitPersonSec", "extraLiftSec",
          "reroutedVisits", "reassignedTasks", "pausedStation"]


def policy(clinic, case):
    if case in ("original", "buffer"):
        return StaticPlan(clinic, buffered=case == "buffer")
    if case == "dynamic":
        return Dispatch(clinic, weight=0, front=0, reserve=False, critical=0)
    if case == "both":
        return Dispatch(clinic)
    protect = case.startswith("protect-")
    plus, *minus = case.removeprefix("protect-").split("-")
    if any(s not in clinic.plan.stations for s in plus.split("+") + minus):
        raise ValueError("expected station changes, e.g. 41+181-141-141")
    return Dispatch(clinic, plus.split("+"), reductions=minus, protect_long=protect)


def observe(clinic, scheduler, sample):
    rows, events = scheduler.execute(sample)
    metrics = clinic.audit.check(scheduler.capacity, events, rows)
    # A changed visit has a different successor at least once. Rows are in start order.
    changed = set()
    last = {}
    switched = 0
    steps = clinic.plan.steps
    for task, station, start, end in rows:
        vid = clinic.owner[task]
        if vid in last and steps[last[vid]][-1] != task:
            changed.add(vid)
        last[vid] = task
        switched += steps[task][0] != station
    return (metrics["finish"], metrics["late_visits"], metrics["wait"],
            sum(events["elevator"].values()), len(changed), switched)


def simulate(clinic, config, cases, seed, trials):
    schedulers = [(name, policy(clinic, name)) for name in cases]
    results = []
    for trial in trials:
        sample = clinic.sample(config, seed, trial)
        for name, scheduler in schedulers:
            results.append((name, seed, trial, *observe(clinic, scheduler, sample), sample["outages"][0][0]))
    return results


def wilson(successes, count):
    """Two-sided 95% Wilson interval for independent trials of one fixed configuration."""
    z = 1.95996398454
    p = successes / count
    scale = 1 + z*z / count
    center = (p + z*z / (2*count)) / scale
    radius = z * sqrt(p*(1-p)/count + z*z/(4*count**2)) / scale
    return max(0, center - radius), min(1, center + radius)


def summary(name, slots, seed, base, records):
    n = len(records)
    times = sorted(r[3] for r in records)
    success = sum(t <= HORIZON for t in times)
    percentages = [round(100 * x, 3) for x in (success / n, *wilson(success, n))]
    return [name, slots, seed, n, success, *percentages, base[0] / 60,
            round(sum(times) / (60*n), 2), percentile(times, 95) / 60, percentile(times, 99) / 60,
            round(sum(r[4] for r in records)/n, 3), round(sum(r[5] for r in records)/(6000*n), 2),
            round(sum(r[6] for r in records)/(6000*n), 2), round(sum(r[7] for r in records)/n, 2),
            round(sum(r[8] for r in records)/n, 2)]


def run(clinic, cases, seeds, trials, workers, output):
    if (min(workers, trials) < 1 or not cases or len(cases) != len(set(cases))
            or not seeds or len(seeds) != len(set(seeds))):
        raise ValueError("expected positive sizes, distinct cases and distinct seeds")
    config = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
    output.mkdir(parents=True, exist_ok=True)
    baselines = {}
    margins = []
    for case in cases:
        schedule = policy(clinic, case)
        values = observe(clinic, schedule, empty_events())
        baselines[case] = (sum(schedule.capacity.values()), values)
        rows, _ = schedule.execute(empty_events())
        for s, cap in schedule.capacity.items():
            ends = [e for _, station, _, e in rows if station == s]
            margins.append((case, s, cap, len(ends), max(ends)/60 if ends else "",
                            (HORIZON - max(ends))/60 if ends else ""))
    write_table(output / "station-slack.csv", ["情境", "站碼", "容量", "項數", "無干擾最後完工(分)", "至收班餘裕(分)"],
                margins)
    chunk = max(1, min(250, (trials + workers - 1)//workers))
    args = [(clinic, config, cases, seed, range(i, min(i+chunk, trials+1)))
            for seed in seeds for i in range(1, trials+1, chunk)]
    if workers == 1:
        records = [r for job in args for r in simulate(*job)]
    else:
        with ProcessPoolExecutor(max_workers=workers) as pool:
            jobs = [pool.submit(simulate, *a) for a in args]
            records = []
            for job in jobs:
                records.extend(job.result())
                if len(records) % (len(cases)*1000) == 0:
                    print(f"Verified {len(records)} replays", flush=True)
    write_table(output / "trials.csv", FIELDS, records)
    results = []
    for name in cases:
        slots, base = baselines[name]
        selected = [r for r in records if r[0] == name]
        for seed in seeds:
            subset = [r for r in selected if r[1] == seed]
            if [r[2] for r in subset] != list(range(1, trials + 1)):
                raise ValueError("incomplete or duplicate trials")
            results.append(summary(name, slots, seed, base, subset))
        if len(seeds) > 1:
            results.append(summary(name, slots, "合計", base, selected))
        print(*results[-1], flush=True)
    write_table(output / "summary.csv",
                ["情境", "總名額", "種子", "場數", "全員準時場數", "準時率(%)", "95%區間下界(%)", "95%區間上界(%)",
                 "無干擾完工(分)", "平均完工(分)", "P95(分)", "P99(分)", "平均逾時人數", "每人平均等待含停站(分)",
                 "每人平均額外候梯(分)", "平均改順序人數", "平均換站項數"], results)
    meta = dict(source=clinic.plan.fingerprint, scenarios=cases, middle=config, seeds=seeds, trials=trials)
    (output / "run.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=TARGET / "v3-batch.jsonl")
    parser.add_argument("--output", type=Path, default=TARGET / "v3-robust")
    parser.add_argument("--trials", type=int, default=5000)
    parser.add_argument("--workers", type=int, default=1)
    parser.add_argument("--seeds", nargs="+", type=int, default=[20261230, 71209])
    parser.add_argument("--cases", nargs="+", default=[*CASES, "41", "41+181"])
    args = parser.parse_args()
    run(Clinic(load_record(args.source)), args.cases, args.seeds, args.trials, args.workers, args.output)

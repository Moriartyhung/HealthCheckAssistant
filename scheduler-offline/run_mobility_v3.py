"""Paired, audited walking-time sensitivity and add-only capacity studies for A2."""
import argparse
from concurrent.futures import ProcessPoolExecutor
from itertools import product
import json
from pathlib import Path

from disruptions_v3 import HERE, HORIZON, load_record
from mobility_v3 import BASE, CROSS, MIX, SAME, Scenario, cohort
from run_disruptions_v3 import TARGET, percentile, write_table
from run_robust_v3 import wilson

TRIAL = ["case", "seed", "trial", "finishSec", "waitPersonSec", "lateNormal", "late125",
         "late150", "petSpeedGroup", "petFinishSec", "usedStations", "extraLiftSec"]
HEADER = ["情境", "純檢查", "預約排序", "同區(分)", "跨區(分)", "步行時間", "新增站碼", "名額", "種子",
          "場數", "全員準時場數", "準時率(%)", "95%區間下界(%)", "95%區間上界(%)", "P95(分)", "P99(分)",
          "平均每人等待含停站(分)", "平均逾時人數", "PET受檢者逾時場數", "標準組個人逾時率(%)",
          "1.25倍組個人逾時率(%)", "1.5倍組個人逾時率(%)", "最少使用站數", "平均每人額外候梯(分)"]


def simulate(scenario, cfg, seed, trials):
    return [scenario.observe(scenario.clinic.sample(cfg, seed, i), seed, i) for i in trials]


def summary(scenario, seed, rows):
    n = len(rows)
    if not n or [r[0] for r in rows] != list(range(1, n+1)):
        raise ValueError("missing or duplicate trials")
    if any((r[1] > HORIZON) != bool(sum(r[3:6])) or r[7] > r[1] for r in rows):
        raise ValueError("inconsistent completion counts")
    times = sorted(r[1] for r in rows)
    k = sum(t <= HORIZON for t in times)
    rates = [round(100*p, 4) for p in (k/n, *wilson(k, n))]
    late = [sum(r[i] for r in rows) for i in (3, 4, 5)]
    sizes = MIX if scenario.mixed else (100, 0, 0)
    share = [round(100*miss/(n*size), 4) if size else "" for miss, size in zip(late, sizes)]
    c = scenario.clinic
    return [scenario.name, c.exams, c.roster, scenario.same, scenario.cross,
            "混合" if scenario.mixed else "標準", "+".join(scenario.extra), 62+len(scenario.slots),
            seed, n, k, *rates, percentile(times, 95)/60, percentile(times, 99)/60,
            round(sum(r[2] for r in rows)/(6000*n), 2), round(sum(late)/n, 4),
            sum(r[7] > HORIZON for r in rows), *share, min(r[8] for r in rows),
            round(sum(r[9] for r in rows)/(6000*n), 2)]


def scenarios(record, cases, same, cross, modes):
    clinics = {}
    for case in cases:
        amount, *extra = case.split("+")
        load = int(amount)
        if load not in BASE:
            raise ValueError("expected 632, 700, 750 or 800 pure examinations")
        if load not in clinics:
            clinics[load] = cohort(record, load)
        for a, b, mode in product(same, cross, modes):
            if mode not in ("normal", "mixed"):
                raise ValueError("invalid mobility mode")
            yield Scenario(clinics[load], a, b, mode == "mixed", extra)


def run(record, cases, same, cross, modes, trials, workers, seed, output):
    cfg = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
    if min(workers, trials) < 1:
        raise ValueError("trials and workers must be positive")
    options = list(scenarios(record, cases, same, cross, modes))
    names = [s.name for s in options]
    if not options or len(names) != len(set(names)):
        raise ValueError("expected distinct cases")
    output.mkdir(parents=True, exist_ok=True)
    batch = min(200, (trials+workers-1)//workers) if len(options) < workers else min(trials, 200)
    results, records = [], []
    with ProcessPoolExecutor(max_workers=workers) as pool:
        jobs = [[pool.submit(simulate, opt, cfg, seed, range(i, min(i+batch, trials+1)))
                 for i in range(1, trials+1, batch)] for opt in options]
        for opt, futures in zip(options, jobs):
            rows = [r for f in futures for r in f.result()]
            if len(rows) != trials:
                raise ValueError("incomplete run")
            records.extend((opt.name, seed, *r) for r in rows)
            result = summary(opt, seed, rows)
            results.append(result)
            if len(options) < 20 or len(results) % 12 == 0:
                print(opt.name, result[10:17], flush=True)
    write_table(output / "summary.csv", HEADER, results)
    write_table(output / "trials.csv", TRIAL, records)
    meta = dict(source=options[0].clinic.source, reference=cfg, mix=MIX, seed=seed, trials=trials, scenarios=names)
    (output / "run.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=TARGET / "v3-batch.jsonl")
    parser.add_argument("--output", type=Path, default=TARGET / "v3-mobility")
    parser.add_argument("--cases", nargs="+", default=list(map(str, BASE)), help="load with optional extra stations, e.g. 700+121")
    parser.add_argument("--same", nargs="+", type=int, default=SAME)
    parser.add_argument("--cross", nargs="+", type=int, default=CROSS)
    parser.add_argument("--modes", nargs="+", default=["normal", "mixed"])
    parser.add_argument("--seed", type=int, default=63941)
    parser.add_argument("--trials", type=int, default=500)
    parser.add_argument("--workers", type=int, default=1)
    args = parser.parse_args()
    run(load_record(args.source), args.cases, args.same, args.cross, args.modes,
        args.trials, args.workers, args.seed, args.output)

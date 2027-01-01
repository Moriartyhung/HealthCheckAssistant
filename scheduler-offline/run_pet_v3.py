"""Paired PET timing, appointment, and capacity trials at 2/10 minutes."""
import argparse
from concurrent.futures import ProcessPoolExecutor
from hashlib import sha256
import json
from pathlib import Path
import sys

from disruptions_v3 import HERE, HORIZON, load_record
from mobility_v3 import BASE, cohort
from pet_v3 import EARLY, SPLIT, Study
from run_disruptions_v3 import TARGET, percentile, write_table
from run_robust_v3 import wilson

FIELDS = ["case", "seed", "trial", "otherFinishSec", "petFinishSec", "totalOpenSec",
          "waitPersonSec", "usedStations", "changedNonPet", "petGroup"]
HEADER = ["方案", "純檢查", "預約規則", "新增站碼", "名額", "PET提前分或分場", "種子", "場數",
          "全員於各自場次截止前完成場數", "全員準時率(%)", "95%下界(%)", "95%上界(%)",
          "其餘99人準時率(%)", "PET於場次截止前完成率(%)", "PET預約後240分內完成率(%)",
          "全場從首個預約起240分內完成率(%)", "99人P95(分)", "PET自預約起P95(分)",
          "總開場時間中位數(分)", "總開場時間P95(分)", "每人平均等待(分)", "平均調整批次人數(不含PET)", "最少使用站數"]


def simulate(study, cfg, seed, trials):
    return [study.observe(cfg, seed, i) for i in trials]


def checkpoint(study, cfg, seed, trials, path):
    """Reuse only completed batches. The parent keys the directory by inputs and code."""
    if path.exists():
        rows = json.loads(path.read_bytes())
        if [r[0] for r in rows] == list(trials) and all(len(r) == 8 for r in rows):
            return rows
    rows = simulate(study, cfg, seed, trials)
    temp = path.with_suffix(".tmp")
    temp.write_text(json.dumps(rows), encoding="utf-8")
    temp.replace(path)
    return rows


def summary(study, seed, rows):
    n = len(rows)
    if not n or [r[0] for r in rows] != list(range(1, n+1)):
        raise ValueError("missing or repeated trials")
    split = study.early == SPLIT
    advance = 0 if split else study.early * 60
    for _, other, pet, total, *_ in rows:
        if total != (other + pet if split else max(other, pet) + advance):
            raise ValueError("inconsistent clock")
    rate = lambda count: round(100*count/n, 4)
    success = sum(max(r[1], r[2]) <= HORIZON for r in rows)
    lo, hi = wilson(success, n)
    other = sorted(r[1] for r in rows)
    pet = sorted(r[2] for r in rows)
    total = sorted(r[3] for r in rows)
    strict = "" if split else rate(sum(t <= HORIZON for t in total))
    extra = "+".join(study.extra)
    case = f"{study.reference.exams}:{study.rule}:{extra or 'base'}:{study.early}"
    return [case, study.reference.exams, study.rule, extra, 62+len(study.slots), study.early,
            seed, n, success, rate(success), round(100*lo, 4), round(100*hi, 4),
            rate(sum(t <= HORIZON for t in other)), rate(sum(t <= HORIZON for t in pet)),
            rate(sum(t+advance <= HORIZON for t in pet)), strict, percentile(other, 95)/60,
            (percentile(pet, 95)+advance)/60, percentile(total, 50)/60, percentile(total, 95)/60,
            round(sum(r[4] for r in rows)/(6000*n), 2), round(sum(r[6] for r in rows)/n, 2),
            min(r[5] for r in rows)]


def studies(record, cases, starts):
    clinics = {}
    for case in cases:
        load, rule, slots = case.split(":")
        load = int(load)
        if load not in BASE:
            raise ValueError("unsupported load")
        if load not in clinics:
            clinics[load] = cohort(record, load)
        extra = () if slots == "base" else slots.split("+")
        for start in starts:
            yield Study(clinics[load], start if start == SPLIT else int(start), rule, extra)


def run(record, cases, starts, trials, workers, seed, output):
    if min(trials, workers) < 1 or not cases or not starts or len(set(cases)) != len(cases) or len(set(starts)) != len(starts):
        raise ValueError("expected positive sizes, distinct cases and start times")
    cfg = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
    output.mkdir(parents=True, exist_ok=True)
    options = list(studies(record, cases, starts))
    import ortools
    modules = ("run_pet_v3", "pet_v3", "robust_v3", "scale_v3", "mobility_v3", "disruptions_v3",
               "check_pet_v3", "check_robust_v3", "run_scale_v3", "load_cases_v3", "catalog_cases_v3")
    meta = dict(source=options[0].reference.source, reference=cfg, cases=cases, starts=starts,
                trials=trials, seed=seed, runtime=sys.version, ortools=ortools.__version__,
                model=sha256(b"".join((HERE / (m + ".py")).read_bytes() for m in modules)).hexdigest())
    cache = output / "batches" / sha256(json.dumps(meta).encode()).hexdigest()[:20]
    cache.mkdir(parents=True, exist_ok=True)
    (cache / "run.json").write_text(json.dumps(meta, indent=2), encoding="utf-8")
    batch = min(250, (trials+workers-1)//workers) if len(options) < workers else min(250, trials)
    results, records = [], []
    with ProcessPoolExecutor(max_workers=workers) as pool:
        jobs = [[pool.submit(checkpoint, opt, cfg, seed, range(i, min(i+batch, trials+1)),
                             cache / f"{idx}-{i}-{min(i+batch, trials+1)}.json")
                 for i in range(1, trials+1, batch)] for idx, opt in enumerate(options)]
        for opt, futures in zip(options, jobs):
            rows = [r for f in futures for r in f.result()]
            if len(rows) != trials:
                raise ValueError("truncated run")
            result = summary(opt, seed, rows)
            results.append(result)
            records.extend((result[0], seed, *r) for r in rows)
            if len(options) < 25 or len(results) % 10 == 0:
                print(result[0], result[9:16], flush=True)
    write_table(output / "summary.csv", HEADER, results)
    write_table(output / "trials.csv", FIELDS, records)
    (output / "run.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=TARGET / "v3-batch.jsonl")
    parser.add_argument("--output", type=Path, default=TARGET / "v3-pet")
    parser.add_argument("--cases", nargs="+", required=True, help="load:rule:extra, e.g. 700:open-mix3:121")
    parser.add_argument("--starts", nargs="+", default=[*map(str, EARLY), SPLIT], choices=[*map(str, EARLY), SPLIT])
    parser.add_argument("--seed", type=int, default=37291)
    parser.add_argument("--trials", type=int, default=500)
    parser.add_argument("--workers", type=int, default=1)
    args = parser.parse_args()
    run(load_record(args.source), args.cases, args.starts, args.trials, args.workers, args.seed, args.output)

"""Recover an audited per-visit timeline from one local A2 Monte Carlo run."""
import argparse
import csv
import json
from pathlib import Path

from disruptions_v3 import load_record
from hc23.catalog import load_catalog
from robust_v3 import Clinic
from run_robust_v3 import TARGET, policy, write_table


def export(clinic, folder, case=None, seed=None, trial=1):
    run = json.loads((folder / "run.json").read_bytes())
    if run["source"] != clinic.plan.fingerprint:
        raise ValueError("different input schedule")
    case = case or run["scenarios"][0]
    seed = run["seeds"][0] if seed is None else seed
    if case not in run["scenarios"] or seed not in run["seeds"] or not 1 <= trial <= run["trials"]:
        raise ValueError("case, seed or trial not in this run")
    with (folder / "trials.csv").open(encoding="utf-8-sig") as f:
        stored = next(r for r in csv.DictReader(f) if r["case"] == case
                      and int(r["seed"]) == seed and int(r["trial"]) == trial)
    schedule = policy(clinic, case)
    rows, events = schedule.execute(clinic.sample(run["middle"], seed, trial))
    metrics = clinic.audit.check(schedule.capacity, events, rows)
    if (metrics["finish"] != int(stored["finishSec"]) or metrics["wait"] != int(stored["waitPersonSec"])
            or metrics["late_visits"] != int(stored["lateVisits"])):
        raise ValueError("replay does not match stored result")
    station_names = {s.code: s.exam_name for s in load_catalog()}
    original = {}
    for vid, (_, route) in clinic.plan.audit.routes.items():
        for i, (task, station, *_) in enumerate(route, 1):
            original[task] = (i, station)
    prior = {}
    data = []
    for task, station, start, end in sorted(rows, key=lambda row: (clinic.owner[row[0]], row[2])):
        v = clinic.owner[task]
        arrival = clinic.plan.arrivals[v] + events["late"].get(v, 0)
        i, origin, last = prior.get(v, (1, "10", arrival))
        group = clinic.group[task]
        dest = clinic.place[group]
        move = clinic.moves[origin, dest]
        extra = events["elevator"].get(task, 0)
        overrun = events["overrun"].get(task, 0)
        pause = end - start - clinic.duration[group] - overrun
        data.append([v, clinic.plan.arrivals[v]/60, arrival/60, *original[task], i, station,
                     station_names[station], start/60, end/60, move/60, extra/60,
                     (start-last-move-extra)/60, overrun/60, pause/60])
        prior[v] = (i + 1, dest, end)
    path = folder / f"schedule-{case}-{seed}-{trial}.csv"
    write_table(path, ["模擬編號", "預約到場(分)", "實際到場(分)", "原順序", "原站碼", "實際順序", "實際站碼",
                       "項目", "開始(分)", "結束(分)", "基礎移動(分)", "額外候梯(分)", "排隊(分)",
                       "檢查超時(分)", "進行中停站(分)"], data)
    return path


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=TARGET / "v3-batch.jsonl")
    parser.add_argument("--folder", type=Path, default=TARGET / "v3-robust-protect")
    parser.add_argument("--case")
    parser.add_argument("--seed", type=int)
    parser.add_argument("--trial", type=int, default=1)
    args = parser.parse_args()
    print(export(Clinic(load_record(args.source)), args.folder, args.case, args.seed, args.trial))

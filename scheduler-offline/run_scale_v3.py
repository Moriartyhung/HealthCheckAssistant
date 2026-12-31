"""Run paired, audited A2 simulations for expanded synthetic packages."""
import argparse
from concurrent.futures import ProcessPoolExecutor
import json
from pathlib import Path

from disruptions_v3 import HERE, HORIZON, empty_events, load_record
from run_disruptions_v3 import TARGET, percentile, write_table
from run_robust_v3 import wilson
from scale_v3 import ScaleClinic

COMMON = ("42", "51", "61", "71", "91", "111", "131")
PROFILES = {"62": (), "69": COMMON, "70a": COMMON + ("81",), "70b": COMMON + ("121",),
            "71": COMMON + ("81", "121"), "72": COMMON + ("81", "121", "402")}
HEADER = ["方案", "純檢查", "含服務總項數", "候選筆數", "報到排序", "名額", "相對62新增站碼", "種子",
          "場數", "全員準時場數", "準時率(%)", "95%區間下界(%)", "95%區間上界(%)", "無干擾完工(分)",
          "平均完工(分)", "P95(分)", "P99(分)", "平均逾時人數", "每人平均等待含停站(分)", "每場最少使用站數"]


def additions(profile):
    base, *more = profile.split("+")
    if base not in PROFILES or any(not s.isdigit() for s in more):
        raise ValueError(f"unknown capacity profile {profile}")
    return PROFILES[base] + tuple(more)


def observe(clinic, policy, events):
    rows, actual = policy.execute(events)
    m = clinic.audit.check(policy.capacity, actual, rows)
    return m["finish"], m["late_visits"], m["wait"], len({s for _, s, _, _ in rows})


def simulate(clinic, extra, config, seed, trials):
    policy = clinic.policy(extra)
    records = []
    for trial in trials:
        sample = clinic.sample(config, seed, trial)
        records.append((trial, *observe(clinic, policy, sample), sample["outages"][0][0]))
    return records


def summary(case, clinic, extra, seed, baseline, records):
    n = len(records)
    if [r[0] for r in records] != list(range(1, n+1)) or not n:
        raise ValueError("incomplete or duplicate trials")
    times = sorted(r[1] for r in records)
    successes = sum(t <= HORIZON for t in times)
    rates = [round(100*p, 3) for p in (successes/n, *wilson(successes, n))]
    return [case, clinic.exams, len(clinic.keys), clinic.candidate_count, clinic.roster, 62+len(extra),
            "+".join(extra), seed, n, successes, *rates, baseline/60, round(sum(times)/(60*n), 2),
            percentile(times, 95)/60, percentile(times, 99)/60, round(sum(r[2] for r in records)/n, 3),
            round(sum(r[3] for r in records)/(6000*n), 2), min(r[4] for r in records)]


def run(record, cases, seed, trials, workers, output):
    if min(workers, trials) < 1 or not cases or len(set(cases)) != len(cases):
        raise ValueError("expected distinct cases and positive trials and workers")
    config = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]
    output.mkdir(parents=True, exist_ok=True)
    chunk = min(200, (trials + workers - 1)//workers)
    jobs, clinics = {}, {}
    appointments, slots, results, all_records = [], [], [], []
    with ProcessPoolExecutor(max_workers=workers) as pool:
        for case in cases:
            count, roster, profile = case.split(":")
            if (count, roster) not in clinics:
                clinics[count, roster] = ScaleClinic(record, int(count), roster)
            clinic = clinics[count, roster]
            extra = additions(profile)
            policy = clinic.policy(extra)
            baseline = observe(clinic, policy, empty_events())[0]
            appointments.extend((case, v, t, clinic.priority[v]) for v, t in clinic.plan.arrivals.items())
            slots.extend((case, s, policy.capacity[s]) for s in clinic.plan.stations)
            jobs[case] = (clinic, extra, baseline, [
                pool.submit(simulate, clinic, extra, config, seed, range(i, min(i+chunk, trials+1)))
                for i in range(1, trials+1, chunk)])
        for case, (clinic, extra, baseline, futures) in jobs.items():
            records = [r for job in futures for r in job.result()]
            if len(records) != trials:
                raise ValueError("missing trials")
            all_records.extend((case, seed, *r) for r in records)
            results.append(summary(case, clinic, extra, seed, baseline, records))
            print(*results[-1], flush=True)
    write_table(output / "summary.csv", HEADER, results)
    write_table(output / "trials.csv", ["case", "seed", "trial", "finishSec", "lateVisits", "waitPersonSec",
                                        "usedStations", "pausedStation"], all_records)
    write_table(output / "appointments.csv", ["case", "visitId", "releaseSec", "minimumVisitSec"], appointments)
    write_table(output / "slots.csv", ["case", "station", "capacity"], slots)
    meta = dict(source=clinic.source, cases=cases, reference=config, seed=seed, trials=trials)
    (output / "run.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=TARGET / "v3-batch.jsonl")
    parser.add_argument("--output", type=Path, default=TARGET / "v3-scale")
    parser.add_argument("--seed", type=int, default=314159)
    parser.add_argument("--trials", type=int, default=10000)
    parser.add_argument("--workers", type=int, default=1)
    parser.add_argument("--cases", nargs="+", required=True, help="EXAMS:ROSTER:PROFILE, e.g. 750:mix3:72")
    args = parser.parse_args()
    run(load_record(args.source), args.cases, args.seed, args.trials, args.workers, args.output)

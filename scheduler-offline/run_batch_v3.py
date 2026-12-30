"""Compare synthetic appointment waves without changing the four-hour deadline or dropping candidates."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import re
from time import perf_counter

from hc_sched.v02 import canonical
from batch_hint_v3 import align_to_checkout, propose
from catalog_cases_v3 import FIRST, LAST, LOCATION_IDS, make_request
from hc23.bounds import analytic_bounds
from hc23.catalog import load_catalog
from load_cases_v3 import HORIZON, packages
from load_hint_v3 import LoadHint
from run_catalog_v3 import verify
from strategy_v23 import MAX_BYTES, solve

DEFAULT = Path(__file__).with_name("batch_scenarios_v3.json")
TARGET = DEFAULT.parents[1] / "backend/target"


def demand(stations, case):
    """Optional synthetic groups are anonymous lists of exam codes, without the two desks."""
    if "groups" not in case:
        return packages(stations, case["exams"] + 201)
    valid = {s.exam_code for s in stations} - {FIRST, LAST}
    groups = case["groups"]
    if not isinstance(groups, list) or not groups:
        raise ValueError("groups must be a nonempty list")
    for group in groups:
        if (not isinstance(group, list) or not group or any(not isinstance(k, str) or k not in valid for k in group)
                or len(set(group)) != len(group)):
            raise ValueError("each group must contain distinct known middle task codes only")
    return [[FIRST, *g, LAST] for g in groups]


def prepare(stations, profiles, case, wall):
    fields = {"name", "exams", "profile", "roster", "batchMinutes", "crossSec", "sameSec",
              "travel", "groups", "seed", "align"}
    if case.keys() - fields or type(case.get("align", False)) is not bool:
        raise ValueError("unknown case field or invalid align flag")
    groups = demand(stations, case)
    if "exams" in case:
        codes = {s.exam_code for s in stations if s.kind == "EXAM"}
        if sum(k in codes for g in groups for k in g) != case["exams"]:
            raise ValueError("incorrect number of examinations")
    batch = case["batchMinutes"]
    if type(batch) is not int or not 0 <= batch <= 240:
        raise ValueError("batchMinutes must be between 0 and 240")
    capacities = profiles[case["profile"]]
    roster = profiles[case.get("roster", case["profile"])]
    for caps in (capacities, roster):
        if (caps.keys() - {s.code for s in stations}
                or any(type(c) is not int or not 1 <= c <= len(groups) for c in caps.values())):
            raise ValueError("unknown station or capacity outside cohort size")
    travel = {(a, b): case["sameSec"] if a == b else case["crossSec"] for a in LOCATION_IDS for b in LOCATION_IDS}
    supplied = set()
    for a, b, seconds in case.get("travel", []):
        if (a, b) not in travel or (a, b) in supplied:
            raise ValueError("unknown or duplicate travel direction")
        supplied.add((a, b))
        travel[a, b] = seconds
    if any(type(t) is not int or t < 0 for t in travel.values()):
        raise ValueError("travel must be in nonnegative whole seconds")

    # Propose appointments before CP-SAT. Only arrivals are committed, never a task time or lane.
    paths = propose(stations, groups, roster, travel, seed=case.get("seed", 0))
    if case.get("align", False):
        align_to_checkout(paths, stations, roster, travel)
    first = next(s for s in stations if s.exam_code == FIRST)
    lead = first.duration_sec + travel["HC_10F", first.location]
    period = batch * 60
    arrivals = [(path[0][1] - lead) // period * period if period else 0 for path in paths]
    req = make_request(case["name"], stations, groups, horizon=HORIZON, wall=wall,
                       capacities=capacities, arrivals=arrivals, cross_sec=case["crossSec"],
                       same_sec=case["sameSec"], travel_overrides=travel)
    p = req["input"]["payload"]
    # With the target equal to arrival, total tardiness is time on site, including walking.
    builder = LoadHint(p)
    hint = builder.rows(dict(enumerate(paths))) if roster == capacities else None
    # When the lower bound already rules out four hours, ask CP-SAT to verify that bound
    # using its existing makespan cut. Otherwise optimize total time on site.
    if hint or analytic_bounds(builder.inst)["makespanAnalytic"] <= HORIZON:
        req["policy"].update(strategy="MIN_TOTAL_TARDINESS",
                             visitDueSec={v["visitId"]: v["releaseSec"] for v in p["visits"]})
    req.pop("requestHash")
    req["requestHash"] = canonical.H(req)
    return req, hint


def measure(p, rows):
    exams = {e["examDefId"] for e in p["exams"] if e["kind"] == "EXAM"}
    selected = [t for t in p["tasks"] if t["selectionDecision"] == "SELECTED"]
    arrivals = {v["visitId"]: v["initialObservation"] for v in p["visits"]}
    metrics = dict(visits=len(arrivals), exams=sum(t["examDefId"] in exams for t in selected),
                   selected=len(selected), candidates=len(p["candidates"]),
                   slots=sum(w["capacity"] for w in p["capacityWindows"]),
                   arrivalWaves=dict(sorted(Counter(v["atSec"] for v in arrivals.values()).items())))
    if not rows:
        return metrics
    edges = {(e["fromLocationId"], e["toLocationId"]): e["selectedSec"] for e in p["travelEdges"]}
    routes = defaultdict(list)
    for row in rows:
        routes[row["visitId"]].append(row)
    pre, post, travel, stay = [], [], [], []
    for vid, obs in arrivals.items():
        prev, loc = obs["atSec"], obs["locationId"]
        waits, moves = [], []
        for row in sorted(routes[vid], key=lambda row: row["startSec"]):
            moves.append(edges[loc, row["locationId"]])
            waits.append(row["startSec"] - prev - moves[-1])
            prev, loc = row["endSec"], row["locationId"]
        if not waits or min(waits) < 0 or prev > HORIZON:
            raise ValueError("missing visit, insufficient travel time or late finish")
        pre.append(waits[0])
        post.append(sum(waits[1:]))
        travel.append(sum(moves))
        stay.append(prev - obs["atSec"])
    waits = sorted(a + b for a, b in zip(pre, post, strict=True))
    metrics.update(usedStations=len({r["checkpointId"] for r in rows}), endSec=max(r["endSec"] for r in rows),
                   preWaitSec=sum(pre), postWaitSec=sum(post), p95WaitSec=waits[(95 * len(waits) - 1) // 100],
                   maxWaitSec=max(waits), travelSec=sum(travel), staySec=sum(stay))
    return metrics


def input_tokens(node):
    """Match the V3 Java replay's JSON token budget, including both container delimiters."""
    if isinstance(node, dict):
        return 2 + len(node) + sum(map(input_tokens, node.values()))
    if isinstance(node, list):
        return 2 + sum(map(input_tokens, node))
    return 1


def run(stations, profiles, case, wall):
    name = case["name"]
    t0 = perf_counter()
    req, hint = prepare(stations, profiles, case, wall)
    tokens = input_tokens(req)
    if tokens > 180_000:
        raise ValueError(f"{name}: {tokens} tokens exceed Java V3 replay budget of 180000")
    raw = canonical.canonical_bytes(dict(request=req, assignments=hint) if hint else req)
    if len(raw) > MAX_BYTES and hint:
        raw = canonical.canonical_bytes(req)
        hint = None  # the model input is unchanged
    if len(raw) > MAX_BYTES:
        raise ValueError(f"{name}: offline input exceeds {MAX_BYTES} bytes")
    reply = solve(raw)
    if "code" in reply:
        raise ValueError(f"{name}: {reply['code']}")
    result = reply["result"]
    status = result["resultStatus"]
    rows = result["assignments"]
    if status in ("UNKNOWN", "INFEASIBLE"):
        if rows or result["pythonCheck"]["status"] != "NOT_RUN":
            raise ValueError(f"{name}: invalid empty result")
    else:
        verify(name, req, reply)
    metrics = measure(req["input"]["payload"], rows)
    if rows and "groups" not in case and metrics["usedStations"] != len(stations):
        raise ValueError(f"{name}: not all catalogue stations used")
    if rows and metrics["staySec"] != int(result["solver"]["objectiveValue"]):
        raise ValueError(f"{name}: time on site does not match solver")
    metrics.update(hintUsed=bool(hint), wireBytes=len(raw), elapsedSec=round(perf_counter() - t0, 3))
    print(name, status, json.dumps({k: v for k, v in metrics.items() if k != "arrivalWaves"}), flush=True)
    return dict(case=name, request=req, response=reply, metrics=metrics)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=DEFAULT)
    parser.add_argument("--wall", type=int, default=16)
    parser.add_argument("--only", nargs="+", help="Run just the named scenarios")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.output is None:
        args.output = TARGET / ("v3-selected.jsonl" if args.only else "v3-batch.jsonl")
    data = json.loads(args.config.read_text(encoding="utf-8-sig"))
    names = [case["name"] for case in data["cases"]]
    if (not names or len(names) != len(set(names))
            or any(not re.fullmatch("[a-z0-9-]{1,40}", name) for name in names)):
        raise ValueError("expected unique scenario names")
    if args.only and set(args.only) - set(names):
        parser.error("unknown case name")
    stations = load_catalog()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    tmp = args.output.with_name(args.output.name + ".partial")
    with tmp.open("w", encoding="utf-8") as out:
        for case in data["cases"]:
            if args.only and case["name"] not in args.only:
                continue
            record = run(stations, data["profiles"], case, args.wall)
            out.write(json.dumps(record, separators=(",", ":")) + "\n")
            out.flush()
    tmp.replace(args.output)


if __name__ == "__main__":
    main()

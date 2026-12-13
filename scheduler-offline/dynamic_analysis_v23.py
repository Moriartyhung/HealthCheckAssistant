"""V2.3 dynamic analysis: dynamic_analysis.py with the V2.3 replan (dynamic_replan_v23.py)."""
from collections import defaultdict
from decimal import Decimal, ROUND_HALF_UP
import json
from pathlib import Path
import sys

if __name__ == "__main__":
    sys.path.insert(0, str(Path(__file__).resolve().parent))

import dynamic_contract
from dynamic_contract import MAX_BYTES, envelopes, read_problem
from dynamic_replan_v23 import MAX_WORKERS, solve

dynamic_contract.MAX_WORKERS = MAX_WORKERS

VERSION = "hc-scheduler-dynamic-analysis/0.1"


def metrics(problem, assignments):
    by_visit = defaultdict(list)
    for row in assignments:
        by_visit[row["visitId"]].append(row)
    waits, ends = [], {}
    for visit_id, route in by_visit.items():
        route.sort(key=lambda row: row["orderNo"])
        if route[0]["lockKind"] == "ACTUAL":
            ongoing = route.pop(0)
            end = ongoing["endSec"]
            loc = problem.offerings[ongoing["offeringId"]]["locationId"]
        else:
            observation = problem.visit_observations[visit_id]
            end, loc = observation["availableAtSec"], observation["locationId"]
        wait = 0
        for row in route:
            next_loc = problem.offerings[row["offeringId"]]["locationId"]
            travel = problem.edges[(loc, next_loc, problem.visits[visit_id]["mobilityProfile"])]
            wait += row["startSec"] - end - travel
            end, loc = row["endSec"], next_loc
        waits.append(wait)
        ends[visit_id] = end
    total = sum(waits)
    average = (Decimal(total) / len(waits)).quantize(Decimal("0.001"), rounding=ROUND_HALF_UP)
    max_wait = max(waits)
    finish = max(ends.values())
    late = [max(0, end - problem.due[visit]) for visit, end in ends.items()] if ends.keys() <= problem.due.keys() else None
    tardiness = sum(late) if late is not None else None
    values = {"MIN_TOTAL_WAITING_TIME": total, "MIN_MAKESPAN": finish,
              "MIN_MAX_WAITING_TIME": max_wait, "MIN_TOTAL_TARDINESS": tardiness}
    return {
        "visitCount": len(waits), "totalWaitingSec": total, "averageWaitingSec": str(average),
        "maxWaitingSec": max_wait, "completionAtSec": finish, "makespanSec": finish,
        "totalTardinessSec": tardiness, "tardyVisits": sum(value > 0 for value in late) if late is not None else None,
        "objectiveScore": values[problem.strategy],
    }


def analyze(raw):
    proposal = solve(raw)
    stats = metrics(read_problem(envelopes(raw)), proposal["assignments"]) if proposal["outcome"] == "CANDIDATE_READY" else None
    return {"contractVersion": VERSION, "proposal": proposal, "metrics": stats}


if __name__ == "__main__":
    result = analyze(sys.stdin.buffer.read(MAX_BYTES + 1))
    print(json.dumps(result, separators=(",", ":"), ensure_ascii=True, allow_nan=False))

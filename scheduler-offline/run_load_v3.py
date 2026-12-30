"""Run the five offline A2 probes. Persist complete exchanges in backend/target for independent replay."""
import json
from pathlib import Path
from time import perf_counter

from hc_sched.v02 import canonical

from hc23.bounds import analytic_bounds
from hc23.catalog import load_catalog
from load_cases_v3 import BLOOD, HORIZON, cases
from load_hint_v3 import LoadHint
from run_catalog_v3 import verify
from strategy_v23 import solve

OUTPUT = Path(__file__).resolve().parents[1] / "backend/target/v3-load.jsonl"
INFEASIBLE = {BLOOD, "balanced-833"}


def run(name, req):
    start = perf_counter()
    p = req["input"]["payload"]
    hint = LoadHint(p)
    bounds = analytic_bounds(hint.inst)
    rows = hint.best_hint() if bounds["makespanAnalytic"] <= HORIZON else None
    raw = canonical.canonical_bytes(dict(request=req, assignments=rows) if rows else req)
    prep = perf_counter() - start
    response = solve(raw)
    if "code" in response:
        raise ValueError(f"{name}: request rejected: {response['code']}")
    result = response["result"]
    solver = result["solver"]
    status = result["resultStatus"]
    assigned = result["assignments"]
    used = {a["checkpointId"] for a in assigned}
    target = int(name.rsplit("-", 1)[1])
    if name in INFEASIBLE:
        if (status != "INFEASIBLE" or solver["terminationReason"] != "PROVEN_INFEASIBLE"
                or result["pythonCheck"]["status"] != "NOT_RUN" or assigned):
            raise ValueError(f"{name}: expected proven infeasibility, got {status}")
    else:
        verify(name, req, response)
        if (len(assigned) != target or len(used) != 43 or len(result["omissions"]) != 100
                or max(a["endSec"] for a in assigned) > HORIZON):
            raise ValueError(f"{name}: incomplete coverage or late schedule")
    metrics = dict(visits=len(p["visits"]), selected=target, candidates=len(p["candidates"]),
                   requestBytes=len(canonical.canonical_bytes(req)), wireBytes=len(raw),
                   deskBoundSec=bounds.get("deskBound"), analyticBoundSec=bounds["makespanAnalytic"],
                   hintEndSec=max((r["endSec"] for r in rows), default=None) if rows else None,
                   prepSec=round(prep, 3), elapsedSec=round(perf_counter() - start, 3))
    print(name, status, f"assigned={len(assigned)} used={len(used)} endSec={solver['objectiveValue']}",
          f"bound={solver['bestBound']} solveSec={solver['diagnostics']['wallTimeSec']}",
          json.dumps(metrics), flush=True)
    return dict(case=name, request=req, response=response, metrics=metrics)


def main():
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    records = [run(name, req) for name, req in cases(load_catalog())]
    OUTPUT.write_text("".join(json.dumps(r, separators=(",", ":")) + "\n" for r in records), encoding="utf-8")
    print(f"Replay {len(records)} exchanges in Java: {OUTPUT.name}")


if __name__ == "__main__":
    main()

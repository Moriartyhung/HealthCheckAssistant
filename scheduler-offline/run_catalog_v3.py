"""Solve the V3 catalogue probes and write complete synthetic exchanges for Java replay."""
from __future__ import annotations

from collections import Counter
import json
from pathlib import Path

from hc_sched.v02 import canonical

from catalog_cases_v3 import SCALES, SHORT, cases
from hc23.catalog import demo_summary, load_catalog
from strategy_v23 import solve

OUTPUT = Path(__file__).resolve().parents[1] / "backend/target/v3-catalog.jsonl"


def verify(name, request, response):
    """Separate rejected inputs, no solution, and failed validation. Never accept a partial plan."""
    if "code" in response:
        code = response["code"]
        stage = "solver" if code == "SOLVER_FAILED" else "input"
        raise ValueError(f"{name}: {stage} rejected: {code}")
    p = request["input"]["payload"]
    result = response["result"]
    status = result["resultStatus"]
    rows = result["assignments"]
    if status == "INPUT_INVALID":
        raise ValueError(f"{name}: input rejected: {status}")
    if name == SHORT:
        if (status != "INFEASIBLE" or rows or result["pythonCheck"]["status"] != "NOT_RUN"
                or result["solver"]["terminationReason"] != "PROVEN_INFEASIBLE"):
            raise ValueError(f"{name}: expected proven infeasibility without assignments, got {status}")
        return
    if status == "CHECK_FAILED" or result["pythonCheck"]["status"] == "FAILED":
        raise ValueError(f"{name}: Python check failed")
    if status not in ("OPTIMAL", "FEASIBLE"):
        raise ValueError(f"{name}: solver returned {status}")
    if result["pythonCheck"]["status"] != "PASSED":
        raise ValueError(f"{name}: Python check failed")
    expected = Counter(t["taskId"] for t in p["tasks"] if t["selectionDecision"] == "SELECTED")
    if Counter(row["taskId"] for row in rows) != expected:
        raise ValueError(f"{name}: missing, extra or duplicate assignment")
    if name.startswith("station-") and [r["checkpointId"] for r in rows] != [name.removeprefix("station-")]:
        raise ValueError(f"{name}: wrong checkpoint")
    if name in SCALES:
        used = {r["checkpointId"] for r in rows}
        if len(used) != 43 or used != {s["checkpointId"] for s in p["stations"]}:
            raise ValueError(f"{name}: expected all 43 stations in the same schedule")


def main():
    stations = load_catalog()
    print("V2.3 demo:", demo_summary())
    print(f"V3 catalogue: {len(stations)} stations, {len({s.exam_code for s in stations})} classes")
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    records = []
    for name, request in cases(stations):
        raw = canonical.canonical_bytes(request)
        reply = solve(raw)
        verify(name, request, reply)
        result = reply["result"]
        if not name.startswith("station-"):
            used = len({r["checkpointId"] for r in result["assignments"]})
            p = request["input"]["payload"]
            print(name, result["resultStatus"], f"assigned={len(result['assignments'])}/{len(p['tasks'])}",
                  f"candidates={len(p['candidates'])}", f"used={used}", f"requestBytes={len(raw)}",
                  f"makespanSec={result['solver']['objectiveValue']}", f"bound={result['solver']['bestBound']}",
                  f"solverSec={result['solver']['diagnostics']['wallTimeSec']}", flush=True)
        records.append(json.dumps(dict(case=name, request=request, response=reply), separators=(",", ":")))
    OUTPUT.write_text("\n".join(records) + "\n", encoding="utf-8")
    print(f"{len(records) - 1} schedules including {len(stations)} single-station probes, "
          f"1 infeasibility control. Java replay file: {OUTPUT.name}")


if __name__ == "__main__":
    main()

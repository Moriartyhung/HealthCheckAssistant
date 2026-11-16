"""合成 v0.2 輸入建構工具（只供測試）。

以共用 fixture F01/normal.json 為模板，替換站點、offering、容量、Visit、Task、移動、限制與目標，
再依 28 §3.2 重新物化 candidate（精確交集）與 effectiveOfferWindows，最後重算 snapshotHash／inputHash。
所有 ID 都是隔離的合成十進位字串；不是共用 golden fixture。
"""
from __future__ import annotations

import copy
import json
from typing import Any

from hc_sched.v02 import canonical
from shared_fixtures import ROOT

TEMPLATE = json.loads((ROOT / "F01/normal.json").read_text(encoding="utf-8"))
SRC = copy.deepcopy(TEMPLATE["payload"]["stations"][0]["source"])
DEMAND_SRC = copy.deepcopy(TEMPLATE["payload"]["visits"][0]["demandSource"])
SID, RID, RUN = "9007199254740993", "2", "900"


def _src(ref: str) -> dict:
    return {**copy.deepcopy(SRC), "reference": ref}


def make_input(*, locations, stations, exams, offerings, capacity, visits, tasks, travel,
               constraints=(), soft=(), components=(("MAKESPAN", 1),), wall_time=10, workers=1, seed=1,
               horizon=None, det_time=None, scenario_id=None):
    """
    locations: ["10", "11"]
    stations:  {"6": "10"}                         checkpoint -> location
    exams:     {"5": "NORMAL"} 或 {"5": ("FIRST",)} flowRole
    offerings: {"8": ("5", "6", 105)}               offering -> (exam, checkpoint, durationSec)
    capacity:  {"6": [(0, 3600, 1)]}                checkpoint -> [(start, end, capacity)]
    visits:    [dict(visitId, subjectRef, init, at, release, due, mobility="WALK")]
    tasks:     [dict(taskId, visitId, exam, occ, required=True, decision="SELECTED", earliest=None, latest=None)]
    travel:    {("10", "11"): 45, ...}              mobility WALK
    constraints: [(cid, from, to, fromAnchor, toAnchor, minLag, maxLag)]
    soft:      [(pid, [taskIds], targetSec)]
    components: [(componentId, weight)]
    horizon:   None＝沿用模板 3600；否則同步改 session.endsAt（startsAt + horizon 秒）
    det_time:  solverLimits.maxDeterministicTime（十進位字串或 None）
    """
    env = copy.deepcopy(TEMPLATE)
    p = env["payload"]
    if horizon is not None:
        set_horizon(env, horizon)
    if scenario_id is not None:
        p["scenarioId"] = scenario_id
    p["locations"] = [{"locationId": l, "rulesetId": RID} for l in locations]
    p["stations"] = [{"checkpointId": c, "rulesetId": RID, "locationId": l, "source": _src(f"SYN-STATION-{c}")}
                     for c, l in stations.items()]
    p["exams"] = [{"examDefId": e, "rulesetId": RID, "examCode": f"SYN-EXAM-{e}", "kind": "EXAM",
                   "flowRole": role, "fastingMode": "NONE", "minFastSec": None} for e, role in exams.items()]
    p["offerings"] = [{"offeringId": o, "rulesetId": RID, "examDefId": e, "checkpointId": c, "durationSec": d,
                       "resourceDemand": 1, "sourceMinutes": None, "source": _src(f"SYN-OFFERING-{o}")}
                      for o, (e, c, d) in offerings.items()]
    cw, wid = [], 60
    for c, rows in capacity.items():
        for s, e, cap in rows:
            cw.append({"sessionId": SID, "rulesetId": RID, "cpWindowId": str(wid), "calRev": "1", "checkpointId": c,
                       "startSec": s, "endSec": e, "capacity": cap, "source": _src(f"SYN-CAPACITY-{wid}")})
            wid += 1
    p["capacityWindows"] = cw
    p["visits"] = [{"sessionId": SID, "rulesetId": RID, "visitId": v["visitId"], "subjectRef": v["subjectRef"],
                    "occurrenceNo": "1", "status": "PLANNED", "flowMode": "ADVANCED",
                    "mobilityProfile": v.get("mobility", "WALK"), "rowVersion": "1",
                    "releaseSec": v.get("release", 0), "dueSec": v.get("due", 3600),
                    "initialObservation": {"locationId": v["init"], "atSec": v.get("at", 0),
                                           "source": _src("SYN-OBSERVATION")},
                    "demandSource": copy.deepcopy(DEMAND_SRC)} for v in visits]
    p["tasks"] = [{"sessionId": SID, "rulesetId": RID, "taskId": t["taskId"], "visitId": t["visitId"],
                   "examDefId": t["exam"], "occurrenceNo": str(t.get("occ", 1)), "variantCode": "GENERAL",
                   "required": t.get("required", True), "selectionDecision": t.get("decision", "SELECTED"),
                   "selectionEvidenceRef": t.get("evidence"), "status": "PENDING", "sourceKind": "LIVE",
                   "rowVersion": "1", "earliestStartSec": t.get("earliest"), "latestEndSec": t.get("latest"),
                   "completedSec": None} for t in tasks]
    p["travelEdges"] = [{"travelId": str(100 + i), "fromLocationId": a, "toLocationId": b, "mobilityProfile": "WALK",
                         "selectedSec": sec, "minSec": sec, "maxSec": sec, "source": _src(f"SYN-TRAVEL-{i}")}
                        for i, ((a, b), sec) in enumerate(sorted(travel.items()))]
    p["constraints"] = [{"constraintId": c, "type": "PRECEDENCE", "strength": "HARD", "fromTaskId": a,
                         "toTaskId": b, "fromAnchor": fa, "toAnchor": ta, "minLagSec": mn, "maxLagSec": mx,
                         "source": _src(f"SYN-HARD-{c}")} for c, a, b, fa, ta, mn, mx in constraints]
    p["softPreferences"] = [{"preferenceId": pid, "type": "END_BY", "taskIds": list(ids), "targetSec": tgt,
                             "source": _src(f"SYN-SOFT-{pid}")} for pid, ids, tgt in soft]
    p["objective"]["components"] = [{"componentId": c, "unit": "SECOND", "weight": str(w)} for c, w in components]
    p["run"]["solverLimits"] = {"wallTimeSec": wall_time, "numWorkers": workers, "randomSeed": seed,
                                "maxDeterministicTime": det_time}
    materialize(env)
    return rehash(env)


def set_horizon(env: dict, horizon: int) -> None:
    """horizonSec 必須等於 session.endsAt − startsAt 的精確秒數（validate HORIZON_MISMATCH）。"""
    from datetime import datetime, timedelta
    p = env["payload"]
    start = datetime.fromisoformat(p["session"]["startsAt"])
    p["time"]["horizonSec"] = horizon
    p["session"]["endsAt"] = (start + timedelta(seconds=horizon)).isoformat(timespec="microseconds")


def materialize(env: dict) -> None:
    """effectiveOfferWindows = station 容量時段合併；candidate = 每個 (offering, window) 的精確交集。"""
    p = env["payload"]
    H = p["time"]["horizonSec"]
    eff = []
    for o in p["offerings"]:
        rows = sorted((w for w in p["capacityWindows"] if w["checkpointId"] == o["checkpointId"]),
                      key=lambda w: w["startSec"])
        merged: list[list] = []
        for w in rows:
            if merged and merged[-1][1] == w["startSec"]:
                merged[-1][1] = w["endSec"]
                merged[-1][2].append(w["cpWindowId"])
            else:
                merged.append([w["startSec"], w["endSec"], [w["cpWindowId"]]])
        for n, (s, e, refs) in enumerate(merged, start=1):
            eff.append({"offeringId": o["offeringId"], "windowNo": str(n), "startSec": s, "endSec": e,
                        "sourceWindowRefs": refs})
    p["effectiveOfferWindows"] = eff
    visits = {v["visitId"]: v for v in p["visits"]}
    stations = {s["checkpointId"]: s["locationId"] for s in p["stations"]}
    cands, cid = [], 1000
    for t in p["tasks"]:
        if t["selectionDecision"] != "SELECTED":
            continue
        v = visits[t["visitId"]]
        for o in p["offerings"]:
            if o["examDefId"] != t["examDefId"]:
                continue
            for w in eff:
                if w["offeringId"] != o["offeringId"]:
                    continue
                lo = max([0, w["startSec"]] + [x for x in (v["releaseSec"], t["earliestStartSec"]) if x is not None])
                hi = min([H, w["endSec"]] + [x for x in (v["dueSec"], t["latestEndSec"]) if x is not None])
                if lo > hi or o["durationSec"] > hi - lo:
                    continue
                cands.append({"sessionId": SID, "rulesetId": RID, "candidateId": str(cid), "runId": RUN,
                              "taskId": t["taskId"], "visitId": t["visitId"], "examDefId": t["examDefId"],
                              "offeringId": o["offeringId"], "checkpointId": o["checkpointId"],
                              "locationId": stations[o["checkpointId"]], "windowNo": w["windowNo"],
                              "earliestSec": lo, "latestEndSec": hi, "durationSec": o["durationSec"],
                              "resourceDemand": o["resourceDemand"]})
                cid += 1
    p["candidates"] = cands


def rehash(env: dict) -> dict:
    env["snapshotHash"] = canonical.snapshot_hash(env["payload"])
    env["inputHash"] = canonical.input_hash(env)
    return env


def to_bytes(env: dict) -> bytes:
    return json.dumps(env, ensure_ascii=False).encode("utf-8")


def all_pairs(locs, sec_fn) -> dict:
    return {(a, b): sec_fn(a, b) for a in locs for b in locs}

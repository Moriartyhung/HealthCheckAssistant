"""實驗性重新排程的 1～3 人合成情境（SYNTHETIC，只供測試）。

base：REG(FIRST,101) → HW(102)、BP(102)、ECG(201 或 102 的較慢備援) → CONSULT(LAST,101)；BP END → ECG START（HARD）。
baseline：v0.2 hint.greedy_schedule（已由 v0.2 獨立 checker 驗證可行、決定性）。
事件由這裡直接改寫 base（模擬 Java 依事件重建容量時段與 candidate），overlay 只描述執行狀態。
"""
from __future__ import annotations

import copy

from builders import materialize, rehash, to_bytes, make_input
from hc_sched.v02.hint import greedy_schedule
from hc_sched.v02.validate import validate_json
from synth_v02 import travel_sec

H = 3600
LOCS = ["101", "102", "201"]
REG, HW, BP, ECG, CONSULT = "1", "2", "3", "6", "12"
EXAMS = {REG: "FIRST", HW: "NORMAL", BP: "NORMAL", ECG: "NORMAL", CONSULT: "LAST"}
OFFERINGS = {"501": (REG, "601", 180), "502": (HW, "602", 120), "503": (BP, "603", 120),
             "506": (ECG, "606", 300), "516": (ECG, "616", 420), "512": (CONSULT, "612", 300)}
STATIONS = {"601": "101", "602": "102", "603": "102", "606": "201", "616": "102", "612": "101"}
WEIGHTS = {"timeShiftPerSec": "1", "stationChange": "600", "movedTask": "300"}


def task_id(i: int, exam: str) -> str:
    return str(10000 + 100 * i + int(exam))


def base(n: int = 2, *, chain: bool = False, due: int = H) -> dict:
    visits, tasks, cons, soft, comps = [], [], [], [], [("MAKESPAN", 1)]
    cid = 70000
    for i in range(n):
        vid = str(2000 + i)
        visits.append(dict(visitId=vid, subjectRef=f"SYN-RESCHED-{i + 1}", init="101", at=i * 120,
                           release=i * 120, due=due))
        ids = {e: task_id(i, e) for e in EXAMS}
        tasks += [dict(taskId=ids[e], visitId=vid, exam=e) for e in EXAMS]
        pairs = [(REG, e) for e in (HW, BP, ECG, CONSULT)] + [(e, CONSULT) for e in (HW, BP, ECG)] + [(BP, ECG)]
        if chain:
            pairs.append((HW, BP))
        for a, b in pairs:
            cons.append((str(cid), ids[a], ids[b], "END", "START", 0, None))
            cid += 1
        soft.append((str(80000 + i), [ids[CONSULT]], i * 120 + 1500))
        comps.append((f"END_BY:{80000 + i}", 1))
    return make_input(locations=LOCS, stations=STATIONS, exams=EXAMS, offerings=OFFERINGS,
                      capacity={cp: [(0, H, 1)] for cp in STATIONS}, visits=visits, tasks=tasks,
                      travel={(a, b): travel_sec(a, b) for a in LOCS for b in LOCS}, constraints=cons,
                      soft=soft, components=comps, scenario_id="SYN-RESCHED")


def env_of(d: dict):
    return validate_json(to_bytes(d)).envelope


def baseline_plan(base_dict: dict) -> dict[str, dict]:
    """taskId -> {checkpointId, locationId, offeringId, startSec, endSec}（v0.2 貪婪排程，決定性）。"""
    sched = greedy_schedule(env_of(base_dict))
    assert not sched.unplaced
    return {tid: {"checkpointId": c.checkpoint_id, "locationId": c.location_id, "offeringId": c.offering_id,
                  "startSec": sched.start[tid], "endSec": sched.end(tid)} for tid, c in sched.chosen.items()}


# ---------------------------------------------------------------- 事件：改寫 base（模擬 Java 重建事實）

def _rebuild(d: dict) -> dict:
    materialize(d)
    return rehash(d)


def close_station(d: dict, cp: str, start: int, end: int = H) -> dict:
    d = copy.deepcopy(d)
    rows = []
    for w in d["payload"]["capacityWindows"]:
        if w["checkpointId"] != cp or w["endSec"] <= start or w["startSec"] >= end:
            rows.append(w)
            continue
        if w["startSec"] < start:
            rows.append({**w, "endSec": start})
        if w["endSec"] > end:
            rows.append({**w, "cpWindowId": str(int(w["cpWindowId"]) + 500), "startSec": end})
    d["payload"]["capacityWindows"] = rows
    return _rebuild(d)


def set_capacity(d: dict, cp: str, start: int, end: int, capacity: int) -> dict:
    d = copy.deepcopy(d)
    rows = []
    for w in d["payload"]["capacityWindows"]:
        if w["checkpointId"] != cp or w["endSec"] <= start or w["startSec"] >= end:
            rows.append(w)
            continue
        if w["startSec"] < start:
            rows.append({**w, "endSec": start})
        rows.append({**w, "cpWindowId": str(int(w["cpWindowId"]) + 600), "startSec": max(start, w["startSec"]),
                     "endSec": min(end, w["endSec"]), "capacity": capacity})
        if w["endSec"] > end:
            rows.append({**w, "cpWindowId": str(int(w["cpWindowId"]) + 700), "startSec": end})
    d["payload"]["capacityWindows"] = sorted(rows, key=lambda w: (w["checkpointId"], w["startSec"]))
    return _rebuild(d)


def extend_offering(d: dict, offering: str, duration: int) -> dict:
    d = copy.deepcopy(d)
    for o in d["payload"]["offerings"]:
        if o["offeringId"] == offering:
            o["durationSec"] = duration
    return _rebuild(d)


# ---------------------------------------------------------------- overlay

def overlay(base_dict: dict, plan: dict[str, dict], t: int, *, extend_in_progress: dict[str, int] | None = None,
            positions: dict[str, tuple[str, int]] | None = None, locks: dict[str, int] | None = None,
            cancel: tuple[str, ...] = (), weights: dict[str, str] | None = None) -> dict:
    """依 baseline 在 currentTime t 的進度產生執行狀態；locks: taskId -> 鎖定開始時間（沿用 baseline 站點）。"""
    env = env_of(base_dict)
    states, pos = [], {}
    by_visit: dict[str, list[str]] = {}
    for tk in env.payload.selected_tasks():
        by_visit.setdefault(tk.visit_id, []).append(tk.task_id)
    for tid, a in sorted(plan.items()):
        if tid in cancel:
            states.append({"taskId": tid, "state": "CANCELLED"})
        elif a["endSec"] <= t:
            states.append({"taskId": tid, "state": "COMPLETED",
                           "actual": {"offeringId": a["offeringId"], "startSec": a["startSec"], "endSec": a["endSec"]}})
        elif a["startSec"] <= t:
            end = (extend_in_progress or {}).get(tid, a["endSec"])
            states.append({"taskId": tid, "state": "IN_PROGRESS",
                           "inProgress": {"offeringId": a["offeringId"], "startSec": a["startSec"], "expectedEndSec": end}})
        elif locks and tid in locks:
            c = lock_candidate(env, tid, a["checkpointId"], locks[tid])
            states.append({"taskId": tid, "state": "LOCKED",
                           "lock": {"candidateId": c.candidate_id, "startSec": locks[tid],
                                    "endSec": locks[tid] + c.duration_sec}})
        else:
            states.append({"taskId": tid, "state": "PENDING"})
    st = {s["taskId"]: s for s in states}
    visits = {v.visit_id: v for v in env.payload.visits}
    for vid, tids in by_visit.items():
        if not any(st[x]["state"] in ("PENDING", "LOCKED") for x in tids):
            continue
        done = [x for x in tids if st[x]["state"] in ("COMPLETED", "IN_PROGRESS")]
        if done:
            last = max(done, key=lambda x: _end(st[x]))
            pos[vid] = (plan[last]["locationId"], max(t, _end(st[last])))
        else:
            v = visits[vid]
            pos[vid] = (v.initial_observation.location_id, max(t, v.initial_observation.at_sec))
    pos.update(positions or {})
    return {"experimentalContract": "hc-reschedule/0.1-experimental", "dataClass": "SYNTHETIC",
            "baseInputHash": base_dict["inputHash"], "currentTimeSec": t, "taskStates": states,
            "positions": [{"visitId": v, "locationId": l, "atSec": s} for v, (l, s) in sorted(pos.items())],
            "baselinePlan": [{"taskId": tid, "checkpointId": a["checkpointId"], "startSec": a["startSec"]}
                             for tid, a in sorted(plan.items()) if st[tid]["state"] == "PENDING"],
            "stabilityWeights": dict(weights or WEIGHTS)}


def _end(s: dict) -> int:
    return s["actual"]["endSec"] if s["state"] == "COMPLETED" else s["inProgress"]["expectedEndSec"]


def lock_candidate(env, tid: str, cp: str, start: int):
    for c in env.payload.candidates_of(tid):
        if c.checkpoint_id == cp and c.earliest_sec <= start and start + c.duration_sec <= c.latest_end_sec:
            return c
    raise AssertionError("沒有可容納鎖定區間的 candidate")


def sequential_runner(base_dict: dict, ov: dict, plan: dict[str, dict]):
    """離線測試用 runner（不呼叫 CP-SAT）：每位受檢者依 baseline 順序，從目前位置逐項往後推，
    PENDING 沿用 baseline 站點（不可用時改用第一個可行 candidate）、LOCKED 用鎖定值。
    只適用沒有跨人容量競爭的小情境；結果一律回報 FEASIBLE、無 objective／bound，由 checker 判定。"""
    from hc_sched.v02.solve import SolverRun
    env = env_of(base_dict)
    travel = {e.key: e.selected_sec for e in env.payload.travel_edges}
    states = {s["taskId"]: s for s in ov["taskStates"]}
    pos = {p["visitId"]: (p["locationId"], p["atSec"]) for p in ov["positions"]}
    t = ov["currentTimeSec"]

    def run(cp, bm):
        table: dict[int, int] = {}
        by_visit: dict[str, list] = {}
        for tid, tv in bm.tasks.items():
            by_visit.setdefault(tv.task.visit_id, []).append((plan[tid]["startSec"], tid, tv))
        for vid, items in by_visit.items():
            loc, cur = pos[vid]
            for _, tid, tv in sorted(items):
                st = states[tid]
                if st["state"] == "LOCKED":
                    c = tv.candidates[st["lock"]["candidateId"]]
                    start = st["lock"]["startSec"]
                else:
                    opts = sorted(tv.candidates.values(), key=lambda c: (c.checkpoint_id != plan[tid]["checkpointId"],
                                                                         int(c.candidate_id)))
                    c, start = None, None
                    for cand in opts:
                        s0 = max(cur + travel[(loc, cand.location_id, "WALK")], t, cand.earliest_sec)
                        if s0 + cand.duration_sec <= cand.latest_end_sec:
                            c, start = cand, s0
                            break
                    if c is None:
                        return SolverRun("UNKNOWN", None, None, None, 0.0, None)
                table[id(tv.start)], table[id(tv.end)] = start, start + c.duration_sec
                for cid, x in tv.presence.items():
                    table[id(x)] = int(cid == c.candidate_id)
                loc, cur = c.location_id, start + c.duration_sec
        return SolverRun("FEASIBLE", lambda v: table[id(v)], None, None, 0.0, None)
    return run

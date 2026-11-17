"""實驗性重新排程的獨立 checker：只讀 base envelope、overlay 與 result，不讀任何模型變數。

違規代碼（實驗性）
  RESULT_BINDING_MISMATCH   契約、base／overlay hash、currentTime、發布旗標
  HISTORY_TAMPERED          COMPLETED 的保留紀錄被改動、遺漏或被重新指派
  IN_PROGRESS_CHANGED       IN_PROGRESS 的保留紀錄被改動、遺漏或被重新指派
  LOCK_VIOLATED             LOCKED 未依鎖定的 candidate 與時間
  CANCELLED_ASSIGNED        CANCELLED 被排入
  ASSIGNMENT_COVERAGE／OMISSION_MISMATCH
  SCHEDULED_IN_PAST         PENDING 的開始早於 currentTime
  ASSIGNMENT_WINDOW／RESULT_BINDING_MISMATCH（candidate 綁定）
  ASSIGNMENT_ORDER／VISIT_OVERLAP／INITIAL_TRAVEL_INSUFFICIENT／ADJACENT_TRAVEL_INSUFFICIENT（自目前位置起算）
  STATION_CAPACITY_EXCEEDED  含進行中任務剩餘占用
  HARD_PRECEDENCE           以「已發生事實＋新排程」整體判定；只有與 CANCELLED 相關的限制可移除，且須列在 droppedConstraints
  DROPPED_CONSTRAINT_MISMATCH
  OBJECTIVE_MISMATCH／STABILITY_MISMATCH
"""
from __future__ import annotations

from collections import defaultdict
from dataclasses import dataclass, field
from decimal import Decimal
from typing import Any

from hc_sched.v02.checker import GAP_FORMULA, gap_string

from .contract import EXPERIMENTAL_CONTRACT, FIXED_STATES, RESULT_CONTRACT, Overlay

STABILITY_IDS = ("STABILITY:TIME_SHIFT", "STABILITY:STATION_CHANGE", "STABILITY:MOVED_TASKS")
_WEIGHT = {"STABILITY:TIME_SHIFT": "timeShiftPerSec", "STABILITY:STATION_CHANGE": "stationChange",
           "STABILITY:MOVED_TASKS": "movedTask"}


@dataclass
class Report:
    violations: list[dict[str, str]] = field(default_factory=list)

    def add(self, code: str, detail: str) -> None:
        self.violations.append({"code": code, "detail": detail})

    @property
    def passed(self) -> bool:
        return not self.violations

    def codes(self) -> list[str]:
        return [v["code"] for v in self.violations]


def fixed_facts(env, ov: Overlay) -> dict[str, dict[str, Any]]:
    offs = {o.offering_id: o for o in env.payload.offerings}
    loc = {s.checkpoint_id: s.location_id for s in env.payload.stations}
    out = {}
    for s in ov.in_state(*FIXED_STATES):
        o = offs[s.offering_id]
        out[s.task_id] = {"taskId": s.task_id, "state": s.state, "offeringId": s.offering_id,
                          "checkpointId": o.checkpoint_id, "locationId": loc[o.checkpoint_id],
                          "startSec": s.start_sec, "endSec": s.end_sec, "demand": o.resource_demand}
    return out


def stability(ov: Overlay, asg: dict[str, dict]) -> dict[str, Any]:
    per = []
    for tid, (cp, start) in sorted(ov.baseline.items()):
        a = asg.get(tid)
        if a is None:
            continue
        shift = abs(a["startSec"] - start)
        changed = a["checkpointId"] != cp
        per.append({"taskId": tid, "state": ov.states[tid].state, "baselineStartSec": start,
                    "newStartSec": a["startSec"], "shiftSec": shift, "baselineCheckpointId": cp,
                    "newCheckpointId": a["checkpointId"], "stationChanged": changed,
                    "moved": shift > 0 or changed})
    return {"timeShiftSec": sum(x["shiftSec"] for x in per), "stationChanges": sum(x["stationChanged"] for x in per),
            "movedTasks": sum(x["moved"] for x in per), "perTask": per}


def recompute(env, ov: Overlay, asg: dict[str, dict]) -> list[tuple[str, int, int, int]]:
    """(componentId, value, weight, weightedValue)；asg 含新指派與保留的已發生任務（都要有 endSec）。"""
    p = env.payload
    prefs = {sp.preference_id: sp for sp in p.soft_preferences}
    out = []
    for oc in p.objective.components:
        if oc.component_id == "MAKESPAN":
            v = max((a["endSec"] for a in asg.values()), default=0)
        else:
            sp = prefs[oc.component_id[len("END_BY:"):]]
            v = sum(max(0, asg[t]["endSec"] - sp.target_sec) for t in sp.task_ids if t in asg)
        out.append((oc.component_id, v, oc.weight, v * oc.weight))
    st = stability(ov, {t: a for t, a in asg.items() if ov.states.get(t) and ov.states[t].state == "PENDING"})
    for cid, v in zip(STABILITY_IDS, (st["timeShiftSec"], st["stationChanges"], st["movedTasks"])):
        w = ov.weights[_WEIGHT[cid]]
        out.append((cid, v, w, v * w))
    return out


def check(env, ov: Overlay, r: dict[str, Any]) -> Report:
    rep = Report()
    p = env.payload
    t = ov.current_time
    if (r.get("experimentalContract") != RESULT_CONTRACT or r.get("inputContract") != EXPERIMENTAL_CONTRACT
            or r.get("baseInputHash") != env.input_hash or r.get("overlayHash") != ov.overlay_hash
            or r.get("currentTimeSec") != t or r.get("publishStatus") != "NOT_PUBLISHED"
            or r.get("isOfficialSchedule") is not False or r.get("dataClass") != "SYNTHETIC"):
        rep.add("RESULT_BINDING_MISMATCH", "實驗契約、base／overlay hash、currentTime 或發布旗標不符")
    if r.get("resultStatus") not in ("OPTIMAL", "FEASIBLE"):
        if r.get("assignments") or r.get("preserved"):
            rep.add("RESULT_BINDING_MISMATCH", "不可接受的狀態不得附排程")
        return rep

    # ---- 已發生事實原樣保留 ----
    facts = fixed_facts(env, ov)
    preserved = {x.get("taskId"): x for x in r.get("preserved", [])}
    keys = ("taskId", "state", "offeringId", "checkpointId", "locationId", "startSec", "endSec")
    for tid, f in facts.items():
        code = "HISTORY_TAMPERED" if f["state"] == "COMPLETED" else "IN_PROGRESS_CHANGED"
        got = preserved.get(tid)
        if got is None or any(got.get(k) != f[k] for k in keys) or set(got) != set(keys):
            rep.add(code, f"task {tid} 的已發生紀錄必須原樣保留")
    for tid in preserved:
        if tid not in facts:
            rep.add("HISTORY_TAMPERED", f"task {tid} 不是已發生任務，不得列為保留")

    # ---- 涵蓋與 omission ----
    tasks = {x.task_id: x for x in p.tasks}
    asg_list = r.get("assignments", [])
    by_task: dict[str, list[dict]] = defaultdict(list)
    for a in asg_list:
        by_task[a.get("taskId")].append(a)
    om = defaultdict(list)
    for o in r.get("omissions", []):
        om[o.get("taskId")].append(o)
    for tid, task in tasks.items():
        got, oms = by_task.get(tid, []), om.get(tid, [])
        st = ov.states.get(tid)
        if not task.selected:
            if got or len(oms) != 1 or oms[0].get("reason") != f"OPTIONAL_{task.selection_decision}":
                rep.add("OMISSION_MISMATCH", f"未選 task {tid} 必須恰一筆 OPTIONAL_{task.selection_decision}")
        elif st.state == "CANCELLED":
            if got:
                rep.add("CANCELLED_ASSIGNED", f"已取消的 task {tid} 被排入")
            if len(oms) != 1 or oms[0].get("reason") != "CANCELLED":
                rep.add("OMISSION_MISMATCH", f"已取消的 task {tid} 必須恰一筆 CANCELLED omission")
        elif st.state in FIXED_STATES:
            if got:
                rep.add("HISTORY_TAMPERED" if st.state == "COMPLETED" else "IN_PROGRESS_CHANGED",
                        f"已發生的 task {tid} 不得重新指派")
            if oms:
                rep.add("OMISSION_MISMATCH", f"已發生的 task {tid} 不得列為 omission")
        else:
            if len(got) != 1 or oms:
                rep.add("ASSIGNMENT_COVERAGE", f"{st.state} task {tid} 必須恰一筆 assignment")
    for tid in set(by_task) | set(om):
        if tid not in tasks:
            rep.add("ASSIGNMENT_COVERAGE", "指向未知 task")

    # ---- 綁定、鎖定、時窗、不得排在過去 ----
    cands = {c.candidate_id: c for c in p.candidates}
    visits = {v.visit_id: v for v in p.visits}
    good: list[tuple[dict, Any]] = []
    for a in asg_list:
        c, task = cands.get(a.get("candidateId")), tasks.get(a.get("taskId"))
        st = ov.states.get(a.get("taskId"))
        if c is None or task is None or st is None or c.task_id != task.task_id:
            rep.add("RESULT_BINDING_MISMATCH", "assignment 的 candidate／task 不符")
            continue
        for k, v in (("visitId", c.visit_id), ("offeringId", c.offering_id), ("checkpointId", c.checkpoint_id),
                     ("locationId", c.location_id), ("state", st.state)):
            if a.get(k) != v:
                rep.add("RESULT_BINDING_MISMATCH", f"assignment.{k} 與 candidate／狀態不符")
        s0, e0 = a.get("startSec"), a.get("endSec")
        if type(s0) is not int or type(e0) is not int:
            rep.add("ASSIGNMENT_WINDOW", "startSec／endSec 必須是整數")
            continue
        if st.state == "LOCKED" and (c.candidate_id != st.candidate_id or s0 != st.start_sec or e0 != st.end_sec):
            rep.add("LOCK_VIOLATED", f"鎖定的 task {task.task_id} 被改動")
        if st.state == "PENDING" and s0 < t:
            rep.add("SCHEDULED_IN_PAST", f"task {task.task_id} 排在 currentTime 之前")
        v = visits[task.visit_id]
        lo = max([0, c.earliest_sec] + [x for x in (v.release_sec, task.earliest_start_sec) if x is not None])
        hi = min([p.time.horizon_sec, c.latest_end_sec] + [x for x in (v.due_sec, task.latest_end_sec) if x is not None])
        if not (e0 - s0 == c.duration_sec and s0 >= lo and e0 <= hi):
            rep.add("ASSIGNMENT_WINDOW", f"task {task.task_id} 的時間不在合法時窗或時長不符")
        good.append((a, c))

    # ---- 自目前位置起算的路徑 ----
    travel = {e.key: e.selected_sec for e in p.travel_edges}
    routes: dict[str, list] = defaultdict(list)
    for a, c in good:
        routes[c.visit_id].append((a, c))
    for vid, route in routes.items():
        pos = ov.positions.get(vid)
        if pos is None:
            rep.add("INITIAL_TRAVEL_INSUFFICIENT", f"visit {vid} 沒有目前位置")
            continue
        route.sort(key=lambda x: (x[0]["startSec"], x[0]["endSec"]))
        prev_end, prev_loc, mob = pos.at_sec, pos.location_id, visits[vid].mobility_profile
        for i, (a, c) in enumerate(route):
            if a.get("orderNo") != str(i + 1):
                rep.add("ASSIGNMENT_ORDER", f"visit {vid} 的 orderNo 不連續或與時間順序不一致")
            if i and a["startSec"] < prev_end:
                rep.add("VISIT_OVERLAP", f"visit {vid} 的 task 時間重疊")
            need = travel.get((prev_loc, c.location_id, mob))
            if need is None or a["startSec"] - prev_end < need:
                rep.add("INITIAL_TRAVEL_INSUFFICIENT" if i == 0 else "ADJACENT_TRAVEL_INSUFFICIENT",
                        f"visit {vid} 第 {i + 1} 項移動時間不足")
            prev_end, prev_loc = a["endSec"], c.location_id

    # ---- 容量（含進行中任務剩餘占用）----
    caps = defaultdict(list)
    for w in p.capacity_windows:
        caps[w.checkpoint_id].append(w)
    loads: dict[str, dict[int, int]] = defaultdict(lambda: defaultdict(int))
    for a, c in good:
        loads[c.checkpoint_id][a["startSec"]] += c.resource_demand
        loads[c.checkpoint_id][a["endSec"]] -= c.resource_demand
    for f in facts.values():
        if f["state"] == "IN_PROGRESS" and f["endSec"] > t:
            loads[f["checkpointId"]][t] += f["demand"]
            loads[f["checkpointId"]][f["endSec"]] -= f["demand"]
    for cp_id, ev in loads.items():
        changes: dict[int, int] = {}
        for w in sorted(caps.get(cp_id, []), key=lambda x: x.start_sec):
            changes.setdefault(w.end_sec, 0)
            changes[w.start_sec] = w.capacity
        load = cap = 0
        for point in sorted(set(ev) | set(changes)):
            load += ev.get(point, 0)
            cap = changes.get(point, cap)
            if load > cap:
                rep.add("STATION_CAPACITY_EXCEEDED", f"station {cp_id} 在第 {point} 秒超過容量")
                break

    # ---- HARD：已發生事實＋新排程整體判定 ----
    whole = {**{a["taskId"]: a for a, _ in good}, **facts}
    cancelled = {x.task_id for x in ov.in_state("CANCELLED")}
    expect_dropped = sorted(k.constraint_id for k in p.constraints if {k.from_task_id, k.to_task_id} & cancelled)
    if sorted(d.get("constraintId") for d in r.get("droppedConstraints", [])) != expect_dropped:
        rep.add("DROPPED_CONSTRAINT_MISMATCH", "只能移除與 CANCELLED 相關的限制，且必須全部列出")
    for k in p.constraints:
        if k.constraint_id in expect_dropped:
            continue
        fa, tb = whole.get(k.from_task_id), whole.get(k.to_task_id)
        if fa is None or tb is None:
            rep.add("HARD_PRECEDENCE", f"限制 {k.constraint_id} 的 task 沒有時間")
            continue
        lag = tb["startSec" if k.to_anchor == "START" else "endSec"] - fa["startSec" if k.from_anchor == "START" else "endSec"]
        if lag < k.min_lag_sec or (k.max_lag_sec is not None and lag > k.max_lag_sec):
            rep.add("HARD_PRECEDENCE", f"限制 {k.constraint_id} 的間隔 {lag} 秒不符")

    # ---- 目標與穩定性重算 ----
    sv = r.get("solver", {})
    expected = recompute(env, ov, whole)
    got = {c.get("componentId"): c for c in sv.get("components", [])}
    total = 0
    if set(got) != {e[0] for e in expected} or len(got) != len(sv.get("components", [])):
        rep.add("OBJECTIVE_MISMATCH", "目標分量集合不符")
    else:
        for cid, v, w, wv in expected:
            g = got[cid]
            if (g.get("value"), g.get("weight"), g.get("weightedValue")) != (str(v), str(w), str(wv)):
                rep.add("OBJECTIVE_MISMATCH", f"分量 {cid} 重算不符")
            total += wv
        if sv.get("objectiveValue") != str(total):
            rep.add("OBJECTIVE_MISMATCH", "objectiveValue 與重算不符")
    if sv.get("gapFormula") != GAP_FORMULA:
        rep.add("OBJECTIVE_MISMATCH", "gapFormula 不支援")
    bound = sv.get("bestBound")
    if bound is not None:
        b = Decimal(bound)
        if b > total or (sv.get("solveStatus") == "OPTIMAL" and b != total):
            rep.add("OBJECTIVE_MISMATCH", "bestBound 與 objective 的關係不合法")
        if sv.get("relativeGap") != gap_string(Decimal(total), b):
            rep.add("OBJECTIVE_MISMATCH", "relativeGap 與公式重算不符")
    st = stability(ov, {tid: a for tid, a in whole.items() if tid in ov.states and ov.states[tid].state == "PENDING"})
    if r.get("stability") != st:
        rep.add("STABILITY_MISMATCH", "穩定性指標與重算不符")
    return rep

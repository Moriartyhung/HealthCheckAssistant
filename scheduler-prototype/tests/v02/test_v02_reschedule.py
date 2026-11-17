"""實驗性動態重新排程 hc-reschedule/0.1-experimental（SYNTHETIC，1～3 人）。

離線：overlay 驗證、已知事實檢查、離線 runner 產生的結果經獨立 checker，以及竄改歷史／鎖定被拒。
CP-SAT：真正重新求解（已完成不動、進行中保留資源、鎖定不動、站點關閉改道、HARD 成立、穩定性計算、無解）。
"""
import copy

import pytest

import fake_cp
import resched_scenarios as R
from builders import to_bytes
from hc_sched.v02.solve import SolverRun
from hc_sched.v02_reschedule import checker as rc
from hc_sched.v02_reschedule.contract import parse_overlay
from hc_sched.v02_reschedule.solve import reschedule


def _no_ortools():
    raise ImportError("no ortools")


def _offline(b, ov, plan, **kw):
    return reschedule(to_bytes(b), ov, cp_loader=lambda: fake_cp, runner=R.sequential_runner(b, ov, plan), **kw)


def _status(b, ov):
    return reschedule(to_bytes(b), ov, cp_loader=_no_ortools).result


def _codes(r):
    return {i["code"] for i in r["issues"]}


@pytest.fixture()
def one():
    b = R.base(1)
    return b, R.baseline_plan(b)


@pytest.fixture()
def two():
    b = R.base(2)
    return b, R.baseline_plan(b)


# ---------------------------------------------------------------- 契約與既有 v0.2 不受影響

def test_base_stays_a_plain_v02_input(two):
    b, _ = two
    from hc_sched.v02.validate import validate_json
    rep = validate_json(to_bytes(b))
    assert rep.status.name == "VALID"
    assert b["payload"]["executionMode"] == "INITIAL_PENDING_ONLY" and b["payload"]["locks"] == []


def test_v02_parser_still_rejects_non_empty_locks(two):
    """實驗性狀態不得塞進 v0.2 wire：locks 非空仍被 v0.2 拒絕。"""
    b, _ = two
    from hc_sched.v02.validate import validate_json
    bad = copy.deepcopy(b)
    bad["payload"]["locks"] = [{"taskId": "10001"}]
    assert validate_json(to_bytes(bad)).status.name != "VALID"


def test_result_is_experimental_and_unpublished(one):
    b, plan = one
    r = _offline(b, R.overlay(b, plan, 700), plan).result
    assert r["experimentalContract"] == "hc-reschedule-result/0.1-experimental"
    assert r["publishStatus"] == "NOT_PUBLISHED" and r["isOfficialSchedule"] is False
    assert "contractVersion" not in r                      # 不冒充 v0.2 result


# ---------------------------------------------------------------- overlay 驗證（資料不足即拒絕）

@pytest.mark.parametrize("mutate,status,code", [
    (lambda o: o.update(extra=1), "INPUT_INVALID", "UNKNOWN_FIELD"),
    (lambda o: o.pop("positions"), "DATA_INCOMPLETE", "MISSING_FACT"),
    (lambda o: o["taskStates"].pop(), "DATA_INCOMPLETE", "TASK_STATE_MISSING"),
    (lambda o: o["taskStates"][0].update(state="DONE"), "INPUT_INVALID", "ENUM_INVALID"),
    (lambda o: o.update(dataClass="REAL"), "UNSUPPORTED", "SYNTHETIC_ONLY"),
    (lambda o: o.update(baseInputHash="0" * 64), "INPUT_INVALID", "BASE_BINDING_MISMATCH"),
    (lambda o: o["positions"].clear(), "DATA_INCOMPLETE", "POSITION_MISSING"),
    (lambda o: o["positions"][0].update(atSec=10), "INPUT_INVALID", "POSITION_STALE"),
    (lambda o: o["taskStates"][0]["actual"].update(endSec=900), "INPUT_INVALID", "COMPLETED_IN_FUTURE"),
    (lambda o: o["taskStates"][0]["actual"].update(offeringId="512"), "INPUT_INVALID", "OFFERING_MISMATCH"),
    (lambda o: o["stabilityWeights"].update(movedTask="-1"), "INPUT_INVALID", "DECIMAL_FORMAT_INVALID"),
])
def test_overlay_rejections(one, mutate, status, code):
    b, plan = one
    ov = R.overlay(b, plan, 700)
    mutate(ov)
    r = _status(b, ov)
    assert r["resultStatus"] == status and code in _codes(r)
    assert r["assignments"] == [] and r["solver"]["solveStatus"] == "NOT_RUN"


def test_lock_in_past_and_outside_candidate_rejected(one):
    b, plan = one
    ov = R.overlay(b, plan, 700, locks={"10012": 1000})
    lock = next(s for s in ov["taskStates"] if s["state"] == "LOCKED")
    lock["lock"].update(startSec=600, endSec=900)
    assert "LOCK_IN_PAST" in _codes(_status(b, ov))
    lock["lock"].update(startSec=1000, endSec=1100)
    assert "LOCK_OUTSIDE_CANDIDATE" in _codes(_status(b, ov))


def test_in_progress_position_must_follow_task(one):
    b, plan = one
    ov = R.overlay(b, plan, 700)                          # 10006 進行中到 900
    ov["positions"][0].update(locationId="101", atSec=900)
    assert "POSITION_CONFLICTS_HISTORY" in _codes(_status(b, ov))


# ---------------------------------------------------------------- 已知事實違反 HARD（不求解）

def test_completed_successor_with_pending_predecessor_is_infeasible(one):
    """ECG 已完成但必須先做的 BP 仍未執行 → 事實本身違反 HARD。"""
    b, plan = one
    ov = R.overlay(b, plan, 700)
    for s in ov["taskStates"]:
        if s["taskId"] == R.task_id(0, R.BP):
            s.clear()
            s.update(taskId=R.task_id(0, R.BP), state="PENDING")
    r = _status(b, ov)
    assert r["resultStatus"] == "INFEASIBLE" and "HARD_PREDECESSOR_NOT_DONE" in _codes(r)


def test_in_progress_on_closed_station_is_rejected_not_cut(one):
    b, plan = one
    closed = R.close_station(b, "616", 700)                # 10006 正在 616 進行中
    ov = R.overlay(closed, plan, 700)
    r = _status(closed, ov)
    assert r["resultStatus"] == "INFEASIBLE" and "FIXED_LOAD_EXCEEDS_CAPACITY" in _codes(r)


def test_cancelled_breaking_precedence_chain_is_unsupported():
    b = R.base(1, chain=True)                              # HW → BP → ECG，沒有 HW → ECG
    plan = R.baseline_plan(b)
    ov = R.overlay(b, plan, 200, cancel=(R.task_id(0, R.BP),))
    r = _status(b, ov)
    assert r["resultStatus"] == "UNSUPPORTED" and "CANCELLED_BREAKS_PRECEDENCE_CHAIN" in _codes(r)


# ---------------------------------------------------------------- 獨立 checker（離線 runner 產生的結果）

@pytest.mark.parametrize("t", [0, 200, 400, 700, 1000])
def test_offline_result_passes_checker(one, t):
    b, plan = one
    o = _offline(b, R.overlay(b, plan, t), plan)
    r = o.result
    assert r["resultStatus"] == "FEASIBLE" and r["pythonCheck"]["status"] == "PASSED", o.diagnostics
    assert r["solver"]["bestBound"] is None                # 離線 runner 不宣稱最佳化品質


def _valid(b, plan, t, **kw):
    ov = R.overlay(b, plan, t, **kw)
    o = _offline(b, ov, plan)
    assert o.result["pythonCheck"]["status"] == "PASSED", o.diagnostics
    return R.env_of(b), parse_overlay(ov)[0], o.result


def _tamper_codes(env, ov, r, fn):
    r = copy.deepcopy(r)
    fn(r)
    return set(rc.check(env, ov, r).codes())


def test_checker_rejects_tampered_history(one):
    b, plan = one
    env, ov, r = _valid(b, plan, 700)
    assert "HISTORY_TAMPERED" in _tamper_codes(env, ov, r, lambda x: x["preserved"][0].update(startSec=1))
    assert "HISTORY_TAMPERED" in _tamper_codes(env, ov, r, lambda x: x["preserved"].pop(0))
    assert "IN_PROGRESS_CHANGED" in _tamper_codes(
        env, ov, r, lambda x: next(p for p in x["preserved"] if p["state"] == "IN_PROGRESS").update(endSec=800))


def test_checker_rejects_moved_lock(one):
    b, plan = one
    env, ov, r = _valid(b, plan, 700, locks={R.task_id(0, R.CONSULT): 1200})
    assert next(a for a in r["assignments"] if a["state"] == "LOCKED")["startSec"] == 1200

    def move(x):
        a = next(a for a in x["assignments"] if a["state"] == "LOCKED")
        a["startSec"] += 60
        a["endSec"] += 60
    assert "LOCK_VIOLATED" in _tamper_codes(env, ov, r, move)


def test_checker_rejects_past_and_cancelled_assignments(one):
    b, plan = one
    env, ov, r = _valid(b, plan, 200)

    def past(x):
        a = next(a for a in x["assignments"] if a["state"] == "PENDING")
        d = a["endSec"] - a["startSec"]
        a["startSec"], a["endSec"] = 100, 100 + d
    assert "SCHEDULED_IN_PAST" in _tamper_codes(env, ov, r, past)
    env2, ov2, r2 = _valid(b, plan, 200, cancel=(R.task_id(0, R.HW),))
    assert any(o["reason"] == "CANCELLED" for o in r2["omissions"]) and r2["droppedConstraints"]

    def assign_cancelled(x):
        x["assignments"].append({**x["assignments"][0], "taskId": R.task_id(0, R.HW)})
    assert "CANCELLED_ASSIGNED" in _tamper_codes(env2, ov2, r2, assign_cancelled)


def test_stability_metrics_computed_exactly(one):
    b, plan = one
    env, ov, r = _valid(b, plan, 200)                      # 位置在 200，baseline HW 240 需移動 60 → 260
    per = {x["taskId"]: x for x in r["stability"]["perTask"]}
    for tid, x in per.items():
        a = next(a for a in r["assignments"] if a["taskId"] == tid)
        assert x["shiftSec"] == abs(a["startSec"] - plan[tid]["startSec"])
        assert x["stationChanged"] == (a["checkpointId"] != plan[tid]["checkpointId"])
    assert r["stability"]["timeShiftSec"] == sum(x["shiftSec"] for x in per.values())
    comps = {c["componentId"]: c for c in r["solver"]["components"]}
    assert comps["STABILITY:TIME_SHIFT"]["value"] == str(r["stability"]["timeShiftSec"])


def test_tamper_hook_end_to_end_check_failed(one):
    b, plan = one
    ov = R.overlay(b, plan, 700)
    o = _offline(b, ov, plan, tamper=lambda x: x["preserved"][0].update(endSec=170))
    assert o.result["resultStatus"] == "CHECK_FAILED" and o.result["assignments"] == []
    assert "HISTORY_TAMPERED" in o.result["pythonCheck"]["violations"]


# ---------------------------------------------------------------- 真正 CP-SAT

def _solve(b, ov):
    pytest.importorskip("ortools")
    o = reschedule(to_bytes(b), ov)
    return o.result, o.diagnostics


def _ok(r, diags):
    assert r["resultStatus"] in ("OPTIMAL", "FEASIBLE"), (r["resultStatus"], r["issues"], diags)
    assert r["pythonCheck"]["status"] == "PASSED", diags
    return {a["taskId"]: a for a in r["assignments"]}


def test_cpsat_completed_preserved_and_pending_not_in_past(two):
    b, plan = two
    ov = R.overlay(b, plan, 700)
    r, d = _solve(b, ov)
    asg = _ok(r, d)
    assert r["resultStatus"] == "OPTIMAL"
    done = {s["taskId"] for s in ov["taskStates"] if s["state"] in ("COMPLETED", "IN_PROGRESS")}
    assert {p["taskId"] for p in r["preserved"]} == done and not (done & set(asg))
    for p in r["preserved"]:
        assert (p["startSec"], p["endSec"]) == (plan[p["taskId"]]["startSec"], plan[p["taskId"]]["endSec"])
    assert all(a["startSec"] >= 700 for a in asg.values())


def test_cpsat_in_progress_keeps_resource():
    """受檢者 1 的 ECG 在 606 進行中到 1260（延長到 1500）；受檢者 2 的 ECG 若用 606 不得重疊。"""
    b = R.base(2)
    plan = R.baseline_plan(b)
    ecg0, ecg1 = R.task_id(0, R.ECG), R.task_id(1, R.ECG)
    plan[ecg0] = {**plan[ecg0], "checkpointId": "606", "locationId": "201", "offeringId": "506"}
    t = plan[ecg0]["startSec"] + 10
    ov = R.overlay(b, plan, t, extend_in_progress={ecg0: plan[ecg0]["startSec"] + 600})
    r, d = _solve(b, ov)
    asg = _ok(r, d)
    other = asg.get(ecg1)
    if other is not None and other["checkpointId"] == "606":
        assert other["startSec"] >= plan[ecg0]["startSec"] + 600


def test_cpsat_lock_unchanged(two):
    b, plan = two
    hw1 = R.task_id(1, R.HW)
    ov = R.overlay(b, plan, 300, locks={hw1: 1200})
    r, d = _solve(b, ov)
    asg = _ok(r, d)
    assert asg[hw1]["state"] == "LOCKED" and asg[hw1]["startSec"] == 1200 and asg[hw1]["checkpointId"] == "602"


def test_cpsat_station_closure_moves_to_legal_candidate(two):
    b, plan = two
    ecg1 = R.task_id(1, R.ECG)
    assert plan[ecg1]["checkpointId"] == "606"
    closed = R.close_station(b, "606", 700)
    r, d = _solve(closed, R.overlay(closed, plan, 700))
    asg = _ok(r, d)
    assert asg[ecg1]["checkpointId"] == "616"
    assert r["stability"]["stationChanges"] >= 1


def test_cpsat_hard_rules_hold_after_disruption(two):
    b, plan = two
    disrupted = R.extend_offering(R.close_station(b, "603", 500, 1200), "502", 240)
    r, d = _solve(disrupted, R.overlay(disrupted, plan, 400))
    asg = _ok(r, d)
    whole = {**asg, **{p["taskId"]: p for p in r["preserved"]}}
    for i in (0, 1):
        bp, ecg = whole[R.task_id(i, R.BP)], whole[R.task_id(i, R.ECG)]
        assert ecg["startSec"] >= bp["endSec"]                                   # BP → ECG
        reg, last = whole[R.task_id(i, R.REG)], whole[R.task_id(i, R.CONSULT)]
        assert all(reg["endSec"] <= x["startSec"] <= last["startSec"] for k, x in whole.items()
                   if k.startswith(str(10000 + 100 * i)) and k not in (reg["taskId"], last["taskId"]))
    for a in asg.values():
        if a["checkpointId"] == "603":
            assert not (a["startSec"] < 1200 and a["endSec"] > 500)              # 關閉時段沒有人


def test_cpsat_late_arrival_starts_after_arrival():
    b = R.base(1)
    plan = R.baseline_plan(b)
    ov = R.overlay(b, plan, 0, positions={"2000": ("101", 900)})
    ov["taskStates"] = [{"taskId": tid, "state": "PENDING"} for tid in sorted(plan)]
    ov["baselinePlan"] = [{"taskId": tid, "checkpointId": a["checkpointId"], "startSec": a["startSec"]}
                          for tid, a in sorted(plan.items())]
    r, d = _solve(b, ov)
    asg = _ok(r, d)
    assert min(a["startSec"] for a in asg.values()) >= 900


def test_cpsat_stability_prefers_unchanged_plan(two):
    """沒有異常時，穩定性權重下最優解不應改動仍可執行的 baseline 任務。"""
    b, plan = two
    r, d = _solve(b, R.overlay(b, plan, 700))
    _ok(r, d)
    assert r["resultStatus"] == "OPTIMAL"
    assert r["stability"]["stationChanges"] == 0


def test_cpsat_infeasible_when_all_ecg_closed(two):
    """兩個 ECG 站都在 1000 關閉；受檢者 2 的 ECG 在 700 之後已來不及在 1000 前完成 → CP-SAT 證明無解。"""
    b, plan = two
    closed = R.close_station(R.close_station(b, "606", 1000), "616", 1000)
    ov = R.overlay(closed, plan, 700)
    assert any(s["taskId"] == R.task_id(1, R.ECG) and s["state"] == "PENDING" for s in ov["taskStates"])
    r, d = _solve(closed, ov)
    assert r["resultStatus"] == "INFEASIBLE" and r["assignments"] == [] and r["preserved"] == []
    assert r["solver"]["solveStatus"] == "INFEASIBLE" and r["solver"]["terminationReason"] == "PROVEN_INFEASIBLE"


def test_cpsat_cancelled_task_not_scheduled(two):
    b, plan = two
    bp1 = R.task_id(1, R.BP)
    r, d = _solve(b, R.overlay(b, plan, 300, cancel=(bp1,)))
    asg = _ok(r, d)
    assert bp1 not in asg and {"taskId": bp1, "reason": "CANCELLED"} in r["omissions"]
    assert {x["constraintId"] for x in r["droppedConstraints"]}


def test_cpsat_checker_rejects_tampered_real_result(two):
    b, plan = two
    pytest.importorskip("ortools")
    ov = R.overlay(b, plan, 700, locks={R.task_id(1, R.CONSULT): 1800})
    o = reschedule(to_bytes(b), ov, tamper=lambda x: x["preserved"][0].update(startSec=x["preserved"][0]["startSec"] + 1))
    assert o.result["resultStatus"] == "CHECK_FAILED" and "HISTORY_TAMPERED" in o.result["pythonCheck"]["violations"]
    o = reschedule(to_bytes(b), ov, tamper=lambda x: next(a for a in x["assignments"] if a["state"] == "LOCKED")
                   .update(startSec=1860, endSec=2160))
    assert o.result["resultStatus"] == "CHECK_FAILED" and "LOCK_VIOLATED" in o.result["pythonCheck"]["violations"]


def test_cli_round_trip(one):
    import io
    import json
    from hc_sched.v02_reschedule.cli import run
    b, plan = one
    req = json.dumps({"base": b, "overlay": R.overlay(b, plan, 700)}).encode("utf-8")
    out, err = io.BytesIO(), io.StringIO()
    assert run(io.BytesIO(req), out, err) == 0
    r = json.loads(out.getvalue())
    assert r["experimentalContract"] == "hc-reschedule-result/0.1-experimental"
    assert r["resultStatus"] in ("OPTIMAL", "FEASIBLE", "SOLVER_UNAVAILABLE")
    assert run(io.BytesIO(b"{}"), io.BytesIO(), io.StringIO()) == 2

"""v0.2 合成排程產生器與真正 CP-SAT 小規模／負面測試（SYNTHETIC）。

離線部分（不需 OR-Tools）：產生器合法、可重現、只排 SELECTED、標示 SYNTHETIC、有向移動、GCD 單位。
CP-SAT 部分（需 OR-Tools）：5 人 × 3 情境真正求解並經獨立 checker；可重現性；GCD 與原始秒一致；
故意超載／移動不足／HARD 衝突的不可行證明；竄改真正解後 checker 必須抓到。
20／50 人只在 scripts/v02_benchmark.py 執行（時間較長），這裡只放一個 slow 標記的 20 人案例。
"""
import copy
import json

import pytest

import synth_v02 as S
from builders import to_bytes
from hc_sched.v02.model import choose_scale
from hc_sched.v02.validate import validate_json
from result_schema import errors as schema_errors

SIZES = [5, 20, 50]
SEEDS = [1, 2, 3]


def _env(n, seed, **kw):
    return S.generate(S.Params(n, seed, **kw))[0]


# ---------------------------------------------------------------- 產生器（離線）

@pytest.mark.parametrize("n", SIZES)
@pytest.mark.parametrize("seed", SEEDS)
def test_generator_valid_input(n, seed):
    env, summary = S.generate(S.Params(n, seed))
    rep = validate_json(to_bytes(env))
    assert rep.status.name == "VALID", [(i.code, i.path) for i in rep.issues][:5]
    assert summary["subjects"] == n == len(env["payload"]["visits"])


def test_generator_is_reproducible():
    assert to_bytes(_env(20, 2)) == to_bytes(_env(20, 2))
    assert _env(20, 2)["inputHash"] != _env(20, 3)["inputHash"]


@pytest.mark.parametrize("n", SIZES)
def test_generator_is_synthetic_only(n):
    env = _env(n, 1)
    p = env["payload"]
    assert p["dataClass"] == "SYNTHETIC" and p["scenarioId"].startswith("SYN-BENCH-")
    assert all(v["subjectRef"].startswith("SYN-SUBJECT-") for v in p["visits"])
    text = json.dumps(p, ensure_ascii=False)
    sources = text.count('"approvalStatus"')
    assert sources > 0 and text.count('"approvalStatus": "SYNTHETIC_TEST_ONLY"') == sources


@pytest.mark.parametrize("seed", SEEDS)
def test_only_selected_exams_are_scheduled(seed):
    p = _env(50, seed)["payload"]
    selected = {t["taskId"] for t in p["tasks"] if t["selectionDecision"] == "SELECTED"}
    assert {c["taskId"] for c in p["candidates"]} == selected
    unselected = [t for t in p["tasks"] if t["selectionDecision"] != "SELECTED"]
    assert unselected and all(not t["required"] for t in unselected)
    assert {t["selectionDecision"] for t in unselected} == {"EXCLUDED", "UNDECIDED"}
    per_visit = {}
    for t in p["tasks"]:
        if t["taskId"] in selected:
            per_visit.setdefault(t["visitId"], set()).add(t["examDefId"])
    assert all({S.REG, S.CONSULT} <= ex for ex in per_visit.values())
    sizes = [len(ex) for ex in per_visit.values()]
    assert len(S.EXAMS) < 28 and sum(sizes) / len(sizes) < len(S.EXAMS) - 2      # 不是全套，也不是每人全選
    assert len({frozenset(ex) for ex in per_visit.values()}) > 1


def test_explicit_capacity_duration_windows_travel_and_hard_rules():
    p = _env(20, 1)["payload"]
    assert {c["checkpointId"] for c in p["candidates"]} <= {w["checkpointId"] for w in p["capacityWindows"]}
    ecg = sorted((w["startSec"], w["endSec"], w["capacity"]) for w in p["capacityWindows"] if w["checkpointId"] == "606")
    assert ecg == [(0, 3600, 2), (3600, 21600, 1)]
    assert [(w["startSec"], w["endSec"]) for w in p["effectiveOfferWindows"] if w["offeringId"] == "510"] == \
        [(0, 7200), (7800, 21600)]
    edges = {(e["fromLocationId"], e["toLocationId"]): e["selectedSec"] for e in p["travelEdges"]}
    assert len(edges) == len(S.LOCATIONS) ** 2
    assert edges[("101", "301")] == 540 and edges[("301", "101")] == 420          # 有向、不對稱
    assert all(c["strength"] == "HARD" and c["type"] == "PRECEDENCE" for c in p["constraints"])
    assert any(c["maxLagSec"] == S.URINE_MAX_LAG for c in p["constraints"])
    assert all(o["durationSec"] > 0 for o in p["offerings"])


def test_gcd_unit_detected_and_defeated_by_odd_second():
    env = validate_json(to_bytes(_env(20, 1))).envelope
    assert choose_scale(env).unit == 60 and choose_scale(env, "none").unit == 1
    odd = validate_json(to_bytes(_env(20, 1, odd_second=True))).envelope
    assert choose_scale(odd).unit == 1


@pytest.mark.parametrize("name", ["overload", "overload_ok", "travel_too_short", "travel_exact",
                                  "hard_cycle", "hard_max_lag_impossible"])
def test_negative_scenarios_are_valid_inputs(name):
    rep = validate_json(to_bytes(getattr(S, name)()))
    assert rep.status.name == "VALID", [(i.code, i.path) for i in rep.issues]


def test_fifty_subjects_build_with_fake_cp():
    import fake_cp
    from hc_sched.v02.model import build_model
    from hc_sched.v02.objective import build_objective
    env = validate_json(to_bytes(_env(50, 1))).envelope
    bm = build_model(env, fake_cp, choose_scale(env))
    build_objective(bm)
    assert bm.model.calls["circuit"] == 50
    assert bm.stats["capacityPlaceholders"] > 0


# ---------------------------------------------------------------- 真正 CP-SAT

def _solve(env, **kw):
    pytest.importorskip("ortools")
    from hc_sched.v02.solve import solve_bytes
    data = to_bytes(env)
    o = solve_bytes(data, **kw)
    assert o.exit_code == 0 and schema_errors(o.result) == []
    return data, o.result, o


def _accepted(data, r):
    from hc_sched.v02.checker import check_result
    assert r["resultStatus"] in ("OPTIMAL", "FEASIBLE"), r["resultStatus"]
    assert r["pythonCheck"]["status"] == "PASSED"
    assert check_result(validate_json(data).envelope, r).violations == []
    if r["resultStatus"] == "FEASIBLE":                       # 限制停止 ≠ 最優
        assert r["solver"]["terminationReason"] == "UNSPECIFIED"
    else:
        assert r["solver"]["bestBound"] == r["solver"]["objectiveValue"]


def _makespan(r):
    return max(a["endSec"] for a in r["assignments"])


@pytest.mark.parametrize("seed", SEEDS)
def test_five_subjects_real_cp_sat(seed):
    env, summary = S.generate(S.Params(5, seed, det_time="5", wall_time=30))
    data, r, _ = _solve(env)
    _accepted(data, r)
    assert len(r["assignments"]) == summary["selectedTasks"]
    assert len(r["omissions"]) == summary["unselectedTasks"]
    assert _makespan(r) >= summary["trivialMakespanLowerBound"]


def test_five_subjects_reproducible():
    env = _env(5, 1, det_time="5", wall_time=30)
    _, a, _ = _solve(env)
    _, b, _ = _solve(env)
    assert a["solver"]["objectiveValue"] == b["solver"]["objectiveValue"]
    assert a["assignments"] == b["assignments"]


def test_five_subjects_gcd_vs_seconds():
    env = _env(5, 1, det_time="5", wall_time=30)
    data, g, og = _solve(env, scale_mode="gcd")
    _, n, on = _solve(env, scale_mode="none")
    _accepted(data, g)
    _accepted(data, n)
    unit = {o: next(d["stats"]["scaleUnitSec"] for d in x.diagnostics if d.get("code") == "MODEL_BUILT")
            for o, x in (("gcd", og), ("none", on))}
    assert unit == {"gcd": 60, "none": 1}
    if g["resultStatus"] == n["resultStatus"] == "OPTIMAL":
        assert g["solver"]["objectiveValue"] == n["solver"]["objectiveValue"]


@pytest.mark.parametrize("name,status", [
    ("overload", "INFEASIBLE"), ("overload_ok", "OPTIMAL"),
    ("travel_too_short", "INFEASIBLE"), ("travel_exact", "OPTIMAL"),
    ("hard_cycle", "INFEASIBLE"), ("hard_max_lag_impossible", "INFEASIBLE"),
])
def test_negative_real_cp_sat(name, status):
    data, r, _ = _solve(getattr(S, name)())
    assert r["resultStatus"] == status
    if status == "INFEASIBLE":
        assert r["solver"]["solveStatus"] == "INFEASIBLE"
        assert r["solver"]["terminationReason"] == "PROVEN_INFEASIBLE" and r["assignments"] == []
    else:
        _accepted(data, r)
    if name == "travel_exact":
        assert _makespan(r) == S.TRAVEL_TIGHT_MIN
    if name == "overload_ok":
        assert _makespan(r) == S.XRAY_CLOSE


# ---------------------------------------------------------------- 竄改真正解 → checker 必須抓到

CAP1 = {"607", "608", "609", "611", "616", "620"}


@pytest.fixture(scope="module")
def solved5():
    env = _env(5, 1, det_time="5", wall_time=30)
    data, r, _ = _solve(env)
    _accepted(data, r)
    return validate_json(data).envelope, r


def _exam(env, a):
    return next(t.exam_def_id for t in env.payload.tasks if t.task_id == a["taskId"])


def _codes(env, r):
    from hc_sched.v02.checker import check_result
    return set(check_result(env, r).codes())


def test_tamper_overload(solved5):
    env, r = solved5
    r = copy.deepcopy(r)
    by_cp = {}
    for a in r["assignments"]:
        by_cp.setdefault(a["checkpointId"], []).append(a)
    cp = next(c for c in sorted(CAP1) if len(by_cp.get(c, [])) >= 2)
    a, b = by_cp[cp][:2]
    d = b["endSec"] - b["startSec"]
    b["startSec"], b["endSec"] = a["startSec"], a["startSec"] + d
    assert "STATION_CAPACITY_EXCEEDED" in _codes(env, r)


def test_tamper_travel_insufficient(solved5):
    env, r = solved5
    r = copy.deepcopy(r)
    seq = sorted(r["assignments"], key=lambda a: (a["visitId"], int(a["orderNo"])))
    pair = next((x, y) for x, y in zip(seq, seq[1:])
                if x["visitId"] == y["visitId"] and S.travel_sec(x["locationId"], y["locationId"]) > 0)
    x, y = pair
    d = y["endSec"] - y["startSec"]
    y["startSec"] = x["endSec"]
    y["endSec"] = y["startSec"] + d
    assert "ADJACENT_TRAVEL_INSUFFICIENT" in _codes(env, r)


def test_tamper_hard_precedence(solved5):
    env, r = solved5
    r = copy.deepcopy(r)
    reg = next(a for a in r["assignments"] if _exam(env, a) == S.REG)
    last = next(a for a in r["assignments"] if _exam(env, a) == S.CONSULT and a["visitId"] == reg["visitId"])
    d = last["endSec"] - last["startSec"]
    last["startSec"] = reg["startSec"]
    last["endSec"] = reg["startSec"] + d
    assert "HARD_PRECEDENCE" in _codes(env, r)


def test_tamper_end_to_end_check_failed():
    def overlap(res):
        a = sorted(res["assignments"], key=lambda x: (x["visitId"], int(x["orderNo"])))
        a[1]["startSec"] = a[0]["startSec"]
        a[1]["endSec"] = a[0]["startSec"] + 60
    _, r, o = _solve(_env(5, 2, det_time="5", wall_time=30), tamper=overlap)
    assert r["resultStatus"] == "CHECK_FAILED" and r["assignments"] == []
    assert r["acceptanceStatus"] == "REJECTED"
    assert any(d.get("stage") == "checker" for d in o.diagnostics)


@pytest.mark.slow
def test_twenty_subjects_real_cp_sat():
    env, summary = S.generate(S.Params(20, 1, det_time="10", wall_time=120))
    data, r, _ = _solve(env)
    _accepted(data, r)
    assert len(r["assignments"]) == summary["selectedTasks"]

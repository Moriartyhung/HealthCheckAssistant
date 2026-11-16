"""不需要 OR-Tools 的 v0.2 求解流程測試：checker、結果組裝、狀態映射與 CLI 協定。

這裡用 fake_cp 與替身 runner 驗證接線；任何「求解成功」的證據都只來自 test_v02_cpsat.py。
"""
import copy
import io
import json

import pytest

import fake_cp
from builders import rehash, to_bytes
from hc_sched.v02 import canonical
from hc_sched.v02.checker import check_result, gap_string
from hc_sched.v02.cli import run as cli_run
from hc_sched.v02.solve import SolverRun, decimal_text, solve_bytes
from hc_sched.v02.validate import validate_json
from result_schema import errors as schema_errors
from shared_fixtures import ROOT

F01 = (ROOT / "F01/normal.json").read_bytes()
HAND = json.loads((ROOT / "F01/result-feasible.json").read_bytes())
ENV = validate_json(F01).envelope


def _no_ortools():
    raise ImportError("No module named 'ortools'")


# 28 §5 F01 的手工最佳解：40@cand100 [0,105)、41@cand102 [105,210)；GCD=15 → 模型單位 0..7、7..14
F01_VALUES = {"s[40]": 0, "e[40]": 7, "s[41]": 7, "e[41]": 14,
              "x[40@100]": 1, "x[40@101]": 0, "x[41@102]": 1, "x[41@103]": 0}


def fake_runner(status="OPTIMAL", values=F01_VALUES, obj=18.0, bound=18.0):
    def run(cp, bm):
        has = status in ("OPTIMAL", "FEASIBLE")
        return SolverRun(status, (lambda v: values[v.name]) if has else None,
                         obj if has else None, bound if has else None, 0.0123, 0.0042)
    return run


def solve_fake(data=F01, **kw):
    return solve_bytes(data, cp_loader=lambda: fake_cp, **kw)


# ---------------------------------------------------------------- 獨立 checker

def test_checker_accepts_java_hand_authored_f01_result():
    assert check_result(ENV, HAND).violations == []


@pytest.mark.parametrize("mutate,code", [
    (lambda r: r.update(inputHash="0" * 64), "RESULT_BINDING_MISMATCH"),
    (lambda r: r["run"].update(baseRevisionHash="0" * 64), "BASE_REVISION_HASH_MISMATCH"),
    (lambda r: r["run"].update(baseStateRev="8"), "RESULT_BINDING_MISMATCH"),
    (lambda r: r["solver"]["diagnostics"]["limits"].update(wallTimeSec=11), "RESULT_BINDING_MISMATCH"),
    (lambda r: r["assignments"].pop(), "ASSIGNMENT_COVERAGE"),
    (lambda r: r["omissions"].clear(), "OMISSION_MISMATCH"),
    (lambda r: r["omissions"][0].update(reason="OPTIONAL_EXCLUDED"), "OMISSION_MISMATCH"),
    (lambda r: r["assignments"][0].update(checkpointId="7"), "RESULT_BINDING_MISMATCH"),
    (lambda r: r["assignments"][1].update(startSec=100, endSec=205), "VISIT_OVERLAP"),
    (lambda r: r["assignments"][1].update(startSec=140, endSec=245), "ADJACENT_TRAVEL_INSUFFICIENT"),
    (lambda r: r["assignments"][1].update(endSec=266), "ASSIGNMENT_WINDOW"),
    (lambda r: r["assignments"][1].update(orderNo="3"), "ASSIGNMENT_ORDER"),
    (lambda r: r["solver"].update(objectiveValue="434"), "OBJECTIVE_MISMATCH"),
    (lambda r: r["solver"]["components"][1].update(value="84"), "OBJECTIVE_MISMATCH"),
    (lambda r: r["solver"].update(bestBound="400"), "OBJECTIVE_MISMATCH"),          # 有 bound 卻沒 gap
    (lambda r: r["solver"].update(bestBound="436", relativeGap="0"), "OBJECTIVE_MISMATCH"),
    (lambda r: r["solver"].update(terminationReason="TIME_LIMIT"), "RESULT_NOT_ACCEPTED"),
    (lambda r: r.update(resultStatus="UNKNOWN"), "RESULT_NOT_ACCEPTED"),
    (lambda r: r.update(isOfficialSchedule=True), "RESULT_NOT_ACCEPTED"),
])
def test_checker_rejections(mutate, code):
    r = copy.deepcopy(HAND)
    mutate(r)
    assert code in check_result(ENV, r).codes()


def test_checker_gap_formula():
    r = copy.deepcopy(HAND)
    r["solver"].update(bestBound="400", relativeGap=gap_string(__import__("decimal").Decimal(435),
                                                                 __import__("decimal").Decimal(400)))
    assert r["solver"]["relativeGap"] == "0.080459770115"
    assert check_result(ENV, r).violations == []


# ---------------------------------------------------------------- 狀態映射（不需 CP-SAT）

def test_solver_unavailable_is_schema_valid_result():
    o = solve_bytes(F01, cp_loader=_no_ortools)
    assert o.exit_code == 0 and o.result["resultStatus"] == "SOLVER_UNAVAILABLE"
    assert o.result["solver"]["solveStatus"] == "NOT_RUN" and o.result["solver"]["terminationReason"] == "NOT_STARTED"
    assert schema_errors(o.result) == []


@pytest.mark.parametrize("fixture,status", [
    ("F12/ruleset-draft.json", "DATA_INCOMPLETE"),
    ("F04/candidate-narrower-than-intersection.json", "INPUT_INVALID"),
    ("F30/known-hard-window-empty.json", "INFEASIBLE"),
])
def test_validation_statuses_do_not_call_solver(fixture, status):
    def boom():
        raise AssertionError("驗證未通過時不得載入求解器")
    o = solve_bytes((ROOT / fixture).read_bytes(), cp_loader=boom)
    assert o.result["resultStatus"] == status
    assert o.result["solver"]["solveStatus"] == "NOT_RUN" and o.result["assignments"] == []
    assert schema_errors(o.result) == []


def test_unbindable_input_produces_no_result():
    o = solve_bytes(b'{"a":1,"a":2}')
    assert o.result is None and o.exit_code == 2


def test_fake_pipeline_f01_optimal():
    o = solve_fake(runner=fake_runner())
    r = o.result
    assert r["resultStatus"] == "OPTIMAL" and r["pythonCheck"]["status"] == "PASSED"
    assert r["solver"]["objectiveValue"] == "270" and r["solver"]["bestBound"] == "270"
    assert r["solver"]["relativeGap"] == "0.000000000000"
    assert r["solver"]["terminationReason"] == "PROVEN_OPTIMAL"
    assert [(a["taskId"], a["candidateId"], a["startSec"], a["endSec"], a["orderNo"]) for a in r["assignments"]] == [
        ("40", "100", 0, 105, "1"), ("41", "102", 105, 210, "2")]
    assert r["omissions"] == [{"taskId": "42", "reason": "OPTIONAL_UNDECIDED"}]
    assert r["solver"]["diagnostics"]["wallTimeSec"] == "0.0123"
    assert schema_errors(r) == []


def test_unknown_is_not_time_limit():
    o = solve_fake(runner=fake_runner("UNKNOWN"))
    r = o.result
    assert r["resultStatus"] == "UNKNOWN" and r["solver"]["terminationReason"] == "UNSPECIFIED"
    assert r["assignments"] == [] and r["solver"]["objectiveValue"] is None
    assert schema_errors(r) == []


def test_model_invalid_status():
    o = solve_fake(runner=fake_runner("MODEL_INVALID"))
    assert o.result["resultStatus"] == "MODEL_INVALID"
    assert o.result["solver"]["terminationReason"] == "MODEL_REJECTED"


def test_check_failed_never_returns_acceptable_schedule():
    def overlap(r):
        r["assignments"][1]["startSec"] = 100
        r["assignments"][1]["endSec"] = 205
    o = solve_fake(runner=fake_runner(), tamper=overlap)
    r = o.result
    assert r["resultStatus"] == "CHECK_FAILED" and r["assignments"] == []
    assert r["solver"]["solveStatus"] == "OPTIMAL"                 # 保留原始 solver 狀態供診斷
    assert r["pythonCheck"]["status"] == "FAILED" and r["acceptanceStatus"] == "REJECTED"
    assert any(d.get("code") == "VISIT_OVERLAP" for d in o.diagnostics)
    assert schema_errors(r) == []


def test_solver_objective_disagreement_is_check_failed():
    o = solve_fake(runner=fake_runner(obj=19.0, bound=18.0))      # OPTIMAL 卻與重算不符
    assert o.result["resultStatus"] == "CHECK_FAILED"


def test_feasible_solver_objective_slack_keeps_valid_schedule():
    """CP-SAT presolve 放鬆 max 等式時，FEASIBLE 回報值可能高於指派的真實目標（實測 34727 vs 34726）。"""
    o = solve_fake(runner=fake_runner("FEASIBLE", obj=19.0, bound=17.0))
    r = o.result
    assert r["resultStatus"] == "FEASIBLE" and r["pythonCheck"]["status"] == "PASSED"
    assert r["solver"]["objectiveValue"] == "270" and r["solver"]["bestBound"] == "255"
    slack = next(d for d in o.diagnostics if d.get("code") == "SOLVER_OBJECTIVE_SLACK")
    assert slack["solverObjective"] == "285" and slack["recomputed"] == "270"
    assert slack["componentEvidence"] == {"evaluated": False, "mismatches": []}   # 替身無法對運算式取值
    assert schema_errors(r) == []


def test_feasible_solver_objective_below_recompute_is_check_failed():
    o = solve_fake(runner=fake_runner("FEASIBLE", obj=17.0, bound=16.0))
    assert o.result["resultStatus"] == "CHECK_FAILED" and o.result["assignments"] == []
    assert any(d.get("code") == "SOLVER_OBJECTIVE_DIFFERS" for d in o.diagnostics)


def test_first_last_unexpanded_rejected_before_solving():
    env = json.loads(F01)
    next(e for e in env["payload"]["exams"] if e["examDefId"] == "5")["flowRole"] = "FIRST"
    env["payload"]["constraints"].clear()
    o = solve_bytes(to_bytes(rehash(env)), cp_loader=_no_ortools)
    assert o.result["resultStatus"] == "INPUT_INVALID"
    assert any(d.get("code") == "FIRST_LAST_UNEXPANDED" for d in o.diagnostics)


@pytest.mark.parametrize("mutate,code", [
    (lambda p: p["visits"][0].update(status="CHECKED_IN"), "VISIT_STATUS_UNSUPPORTED"),
    (lambda p: p["exams"][0].update(fastingMode="REQUIRED", minFastSec=3600), "FASTING_RULE_UNSUPPORTED"),
])
def test_precheck_rejects_unsupported_capabilities(mutate, code):
    env = json.loads(F01)
    mutate(env["payload"])
    o = solve_bytes(to_bytes(rehash(env)), cp_loader=_no_ortools)
    assert o.result["resultStatus"] == "INPUT_INVALID"
    assert any(d.get("code") == code and d.get("contractCode") == "UNSUPPORTED_CAPABILITY" for d in o.diagnostics)


def test_decimal_text_no_scientific_notation():
    assert decimal_text(1e-05) == "0.00001"
    assert decimal_text(270.0) == "270"
    assert decimal_text(None) is None


def test_result_hashes_echo_and_base_revision():
    r = solve_fake(runner=fake_runner()).result
    inp = json.loads(F01)
    for k in ("contractVersion", "hashProfile", "correlationId", "snapshotId", "snapshotHash", "inputHash"):
        assert r[k] == inp[k]
    assert r["run"]["baseRevisionHash"] == canonical.base_revision_hash(inp["payload"]["revisionVector"])
    assert r["solver"]["diagnostics"]["limits"] == inp["payload"]["run"]["solverLimits"]


# ---------------------------------------------------------------- CLI 協定

def _cli(data: bytes, *args):
    out, err = io.BytesIO(), io.StringIO()
    code = cli_run(list(args), io.BytesIO(data), out, err)
    return code, out.getvalue(), err.getvalue()


def test_cli_stdout_is_only_result_json(monkeypatch):
    monkeypatch.setattr("hc_sched.v02.solve.load_cp_model", _no_ortools)
    import hc_sched.v02.solve as solve_mod
    monkeypatch.setattr(solve_mod.solve_bytes, "__kwdefaults__",
                        {**solve_mod.solve_bytes.__kwdefaults__, "cp_loader": _no_ortools})
    code, out, err = _cli(F01)
    assert code == 0
    r = json.loads(out.decode("utf-8"))                # stdout 整份就是一個 JSON
    assert r["resultStatus"] == "SOLVER_UNAVAILABLE"
    assert all(json.loads(line) for line in err.splitlines())
    assert not out.endswith(b"\n")


def test_cli_unbindable_input_exit_2_and_empty_stdout():
    code, out, err = _cli(b"not json")
    assert code == 2 and out == b""
    assert "RESULT_NOT_PRODUCED" in err


def test_cli_internal_error_exit_1(monkeypatch):
    import hc_sched.v02.cli as cli_mod

    def boom(*a, **k):
        raise RuntimeError("boom")
    monkeypatch.setattr(cli_mod, "solve_bytes", boom)
    code, out, err = _cli(F01)
    assert code == 1 and out == b"" and "INTERNAL_ERROR" in err


def test_cli_synthetic_evidence_file(tmp_path, monkeypatch):
    import hc_sched.v02.solve as solve_mod
    monkeypatch.setattr(solve_mod.solve_bytes, "__kwdefaults__",
                        {**solve_mod.solve_bytes.__kwdefaults__, "cp_loader": _no_ortools})
    raw = (ROOT / "F03/optional-selected-verified.json").read_bytes()
    assert json.loads(_cli(raw)[1])["resultStatus"] == "DATA_INCOMPLETE"
    ev = tmp_path / "ev.json"
    ev.write_text(json.dumps({"42": "SYN-SELECTION-42"}), encoding="utf-8")
    assert json.loads(_cli(raw, "--synthetic-selection-evidence", str(ev))[1])["resultStatus"] == "SOLVER_UNAVAILABLE"


# ---------------------------------------------------------------- 測試情境本身合法（離線）

import scenarios  # noqa: E402


@pytest.mark.parametrize("name", sorted(scenarios.ALL))
def test_synthetic_scenarios_are_valid_inputs(name):
    env, _ = scenarios.ALL[name]()
    rep = validate_json(to_bytes(env))
    assert rep.status.name == "VALID", [(i.code, i.path) for i in rep.issues]


@pytest.mark.parametrize("name", sorted(scenarios.ALL))
def test_synthetic_scenarios_build_with_fake_cp(name):
    from hc_sched.v02.model import build_model, choose_scale
    from hc_sched.v02.objective import build_objective
    env = validate_json(to_bytes(scenarios.ALL[name]()[0])).envelope
    bm = build_model(env, fake_cp, choose_scale(env))
    build_objective(bm)
    assert bm.model.calls["circuit"] == len({t.visit_id for t in env.payload.selected_tasks()})
    assert bm.model.calls["exactly_one"] == len(env.payload.selected_tasks())

"""真正以 OR-Tools CP-SAT 求解的 v0.2 測試（未安裝 OR-Tools 時整檔 skip）。

這些是唯一的「求解成功」證據：結果都來自 CpSolver.solve，不是重播或替身。
每個解都經過 schema、Hash 回聲與獨立 checker；預期最佳值的推導寫在 scenarios.py。
"""
import json
import os
import subprocess
import sys
from pathlib import Path

import pytest

pytest.importorskip("ortools")

import scenarios  # noqa: E402
from builders import to_bytes  # noqa: E402
from hc_sched.v02 import canonical  # noqa: E402
from hc_sched.v02.checker import check_result  # noqa: E402
from hc_sched.v02.solve import SolverRun, run_cp_sat, solve_bytes  # noqa: E402
from hc_sched.v02.validate import validate_json  # noqa: E402
from result_schema import errors as schema_errors  # noqa: E402
from shared_fixtures import ROOT  # noqa: E402

F01 = (ROOT / "F01/normal.json").read_bytes()


def _solve(data: bytes, **kw):
    o = solve_bytes(data, **kw)
    assert o.exit_code == 0 and o.result is not None
    assert schema_errors(o.result) == [], schema_errors(o.result)
    return o


def _optimal(data: bytes, **kw):
    o = _solve(data, **kw)
    r = o.result
    assert r["resultStatus"] == "OPTIMAL", (r["resultStatus"], o.diagnostics)
    assert r["solver"]["solveStatus"] == "OPTIMAL" and r["solver"]["terminationReason"] == "PROVEN_OPTIMAL"
    assert r["pythonCheck"]["status"] == "PASSED" and r["acceptanceStatus"] == "PENDING_JAVA_VALIDATION"
    assert r["solver"]["bestBound"] == r["solver"]["objectiveValue"]
    # 獨立再驗一次（不經 solve.py）
    assert check_result(validate_json(data).envelope, r).violations == []
    return r


def _by_task(r):
    return {a["taskId"]: a for a in r["assignments"]}


def _makespan(r):
    return max(a["endSec"] for a in r["assignments"])


# ---------------------------------------------------------------- F01 真正求解

def test_f01_real_cp_sat_optimal_270():
    r = _optimal(F01)
    assert r["solver"]["engine"] == "CP-SAT"
    assert r["solver"]["objectiveValue"] == "270"            # MAKESPAN 210 + END_BY 30（42 未選）
    comps = {c["componentId"]: c["value"] for c in r["solver"]["components"]}
    assert comps["MAKESPAN"] == "210"
    a = _by_task(r)
    assert set(a) == {"40", "41"}
    assert {a["40"]["locationId"], a["41"]["locationId"]} == {"10"}
    assert r["omissions"] == [{"taskId": "42", "reason": "OPTIONAL_UNDECIDED"}]
    assert r["publishStatus"] == "NOT_PUBLISHED" and r["isOfficialSchedule"] is False


def test_f01_hashes_echo_on_real_result():
    r = _optimal(F01)
    inp = json.loads(F01)
    for k in ("contractVersion", "hashProfile", "correlationId", "snapshotId", "snapshotHash", "inputHash"):
        assert r[k] == inp[k]
    assert r["run"]["runId"] == inp["payload"]["run"]["runId"]
    assert r["run"]["baseRevisionHash"] == canonical.base_revision_hash(inp["payload"]["revisionVector"])
    assert r["solver"]["diagnostics"]["limits"] == inp["payload"]["run"]["solverLimits"]


def test_f01_gcd_scaling_is_lossless():
    g = _optimal(F01, scale_mode="gcd")
    n = _optimal(F01, scale_mode="none")
    assert g["solver"]["objectiveValue"] == n["solver"]["objectiveValue"] == "270"
    assert g["solver"]["components"] == n["solver"]["components"]


# ---------------------------------------------------------------- 位置、移動、容量、先後

def test_cross_location_candidate_and_initial_travel():
    env, best = scenarios.cross_location()
    a = _by_task(_optimal(to_bytes(env)))["40"]
    assert a["locationId"] == "11" and a["startSec"] == 300 and a["endSec"] == best


def test_directed_travel_uses_direction():
    env, best = scenarios.directed_travel()
    r = _optimal(to_bytes(env))
    a = _by_task(r)
    assert _makespan(r) == best
    assert a["41"]["orderNo"] == "1" and a["40"]["orderNo"] == "2"
    assert a["40"]["startSec"] - a["41"]["endSec"] >= 75


def test_non_triangle_travel_only_adjacent_pairs():
    env, best = scenarios.non_triangle()
    r = _optimal(to_bytes(env))
    assert _makespan(r) == best
    order = [x["taskId"] for x in sorted(r["assignments"], key=lambda x: int(x["orderNo"]))]
    assert order == ["40", "41", "42"]


def test_capacity_segments():
    env, best = scenarios.capacity_segments()
    r = _optimal(to_bytes(env))
    assert _makespan(r) == best
    for t in range(0, best):                                  # 逐秒檢查各時段容量
        used = sum(1 for a in r["assignments"] if a["startSec"] <= t < a["endSec"])
        assert used <= (2 if t < 100 else 1), t

def test_hard_precedence_min_lag():
    env, best = scenarios.precedence_min_lag()
    r = _optimal(to_bytes(env))
    a = _by_task(r)
    assert _makespan(r) == best
    assert 50 <= a["41"]["startSec"] - a["40"]["endSec"] <= 80


def test_hard_precedence_max_lag():
    env, best = scenarios.precedence_max_lag()
    r = _optimal(to_bytes(env))
    a = _by_task(r)
    assert _makespan(r) == best
    assert a["41"]["startSec"] >= 300
    assert 0 <= a["41"]["startSec"] - a["40"]["endSec"] <= 10


def test_first_last_expanded_order():
    env, best = scenarios.first_last()
    r = _optimal(to_bytes(env))
    order = [x["taskId"] for x in sorted(r["assignments"], key=lambda x: int(x["orderNo"]))]
    assert order == ["40", "41", "42"] and _makespan(r) == best


# ---------------------------------------------------------------- 非成功狀態

def test_real_infeasible():
    env, _ = scenarios.infeasible_pair()
    r = _solve(to_bytes(env)).result
    assert r["resultStatus"] == "INFEASIBLE"
    assert r["solver"]["solveStatus"] == "INFEASIBLE" and r["solver"]["terminationReason"] == "PROVEN_INFEASIBLE"
    assert r["assignments"] == [] and r["solver"]["objectiveValue"] is None


def test_unknown_from_real_solver_wrapper_is_not_time_limit():
    def unknown(cp, bm):
        real = run_cp_sat(cp, bm)
        return SolverRun("UNKNOWN", None, None, None, real.wall_time, real.deterministic_time)
    r = _solve(F01, runner=unknown).result
    assert r["resultStatus"] == "UNKNOWN" and r["solver"]["terminationReason"] == "UNSPECIFIED"
    assert r["assignments"] == []


def test_check_failed_on_tampered_real_solution():
    def shift(r):
        a = sorted(r["assignments"], key=lambda x: int(x["orderNo"]))
        a[1]["startSec"] -= 1
        a[1]["endSec"] -= 1
    o = _solve(F01, tamper=shift)
    r = o.result
    assert r["resultStatus"] == "CHECK_FAILED" and r["solver"]["solveStatus"] == "OPTIMAL"
    assert r["assignments"] == [] and r["pythonCheck"]["status"] == "FAILED"
    assert r["acceptanceStatus"] == "REJECTED"
    assert any(d.get("stage") == "checker" for d in o.diagnostics)


# ---------------------------------------------------------------- CLI（真正子程序）

def _src_dir() -> str:
    import hc_sched
    return str(Path(hc_sched.__file__).resolve().parents[1])


def test_cli_subprocess_real_solver():
    env = {**os.environ, "PYTHONPATH": os.pathsep.join([_src_dir(), os.environ.get("PYTHONPATH", "")])}
    p = subprocess.run([sys.executable, "-m", "hc_sched.v02.cli"], input=F01, capture_output=True,
                       env=env, timeout=120)
    assert p.returncode == 0, p.stderr.decode("utf-8", "replace")
    r = json.loads(p.stdout.decode("utf-8"))                  # stdout 只有一份 JSON
    assert r["resultStatus"] == "OPTIMAL" and r["solver"]["objectiveValue"] == "270"
    assert schema_errors(r) == []
    lines = [json.loads(x) for x in p.stderr.decode("utf-8").splitlines() if x.strip()]
    assert any(x.get("code") == "RESULT_WRITTEN" for x in lines)


def test_cli_subprocess_bad_input_exit_2():
    env = {**os.environ, "PYTHONPATH": os.pathsep.join([_src_dir(), os.environ.get("PYTHONPATH", "")])}
    p = subprocess.run([sys.executable, "-m", "hc_sched.v02.cli"], input=b"{", capture_output=True,
                       env=env, timeout=60)
    assert p.returncode == 2 and p.stdout == b""

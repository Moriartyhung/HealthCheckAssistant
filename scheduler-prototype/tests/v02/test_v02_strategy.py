"""貪婪初始排程與 CP-SAT solution hint（SolveStrategy.greedy_hint，預設關閉）。

離線：貪婪排程本身必須通過獨立 checker（以 schedule_runner 把它當成解送進 solve.py）。
CP-SAT：hint 不得改變可證明案例的狀態與最優值；有 hint 時結果不得比 hint 本身差。
"""
import pytest

import fake_cp
import scenarios
import synth_v02 as S
from builders import to_bytes
from hc_sched.v02.hint import greedy_schedule, schedule_runner
from hc_sched.v02.solve import SolveStrategy, solve_bytes
from hc_sched.v02.validate import validate_json
from result_schema import errors as schema_errors

HINT = SolveStrategy(greedy_hint=True)


def _fake(data, **kw):
    return solve_bytes(data, cp_loader=lambda: fake_cp, **kw)


@pytest.mark.parametrize("n", [5, 20, 50])
@pytest.mark.parametrize("seed", [1, 2, 3])
def test_greedy_schedule_passes_independent_checker(n, seed):
    o = _fake(to_bytes(S.generate(S.Params(n, seed))[0]), runner=schedule_runner())
    r = o.result
    assert r["resultStatus"] == "FEASIBLE" and r["pythonCheck"]["status"] == "PASSED", \
        [d for d in o.diagnostics if d.get("stage") == "checker"][:3]
    assert r["solver"]["bestBound"] is None and r["solver"]["relativeGap"] is None     # 不宣稱最佳化品質
    assert schema_errors(r) == []


@pytest.mark.parametrize("name", sorted(scenarios.ALL))
def test_greedy_on_small_scenarios_is_valid_or_partial(name):
    built = scenarios.ALL[name]()[0]
    env = validate_json(to_bytes(built)).envelope
    sched = greedy_schedule(env)
    o = _fake(to_bytes(built), runner=schedule_runner())
    if sched.unplaced:
        assert o.result["resultStatus"] == "UNKNOWN" and o.result["assignments"] == []
    else:                                   # maxLag 不在貪婪中強制，違反時 checker 必須擋下
        assert o.result["resultStatus"] in ("FEASIBLE", "CHECK_FAILED")
        if o.result["resultStatus"] == "FEASIBLE":
            assert o.result["pythonCheck"]["status"] == "PASSED"


def test_greedy_is_deterministic():
    env = validate_json(to_bytes(S.generate(S.Params(20, 2))[0])).envelope
    a, b = greedy_schedule(env), greedy_schedule(env)
    assert a.start == b.start and {k: c.candidate_id for k, c in a.chosen.items()} == \
        {k: c.candidate_id for k, c in b.chosen.items()}


def test_hint_is_complete_and_reported(monkeypatch):
    data = to_bytes(S.generate(S.Params(20, 1))[0])
    captured = {}

    def runner(cp, bm):
        captured["calls"] = dict(bm.model.calls)
        from hc_sched.v02.solve import SolverRun
        return SolverRun("UNKNOWN", None, None, None, 0.0, None)
    o = _fake(data, runner=runner, strategy=HINT)
    d = next(x for x in o.diagnostics if x.get("code") == "GREEDY_HINT")
    assert d["unplacedTasks"] == 0 and d["hintedVariables"] == captured["calls"]["hint"]
    assert d["greedyObjective"] == "26400"
    assert o.result["resultStatus"] == "UNKNOWN"              # hint 本身不產生任何結果


def test_strategy_default_is_off():
    o = _fake(to_bytes(S.generate(S.Params(5, 1))[0]), runner=schedule_runner())
    assert not any(d.get("code") == "GREEDY_HINT" for d in o.diagnostics)
    assert SolveStrategy() == SolveStrategy(greedy_hint=False)


# ---------------------------------------------------------------- 真正 CP-SAT

def _solve(env_dict, strategy=None):
    pytest.importorskip("ortools")
    o = solve_bytes(to_bytes(env_dict), strategy=strategy)
    assert o.exit_code == 0 and schema_errors(o.result) == []
    return o


EQUIV = [(n, f) for n, f in sorted(scenarios.ALL.items())] + \
        [(n, getattr(S, n)) for n in ("overload", "overload_ok", "travel_too_short", "travel_exact",
                                      "hard_cycle", "hard_max_lag_impossible")]


@pytest.mark.parametrize("name,factory", EQUIV, ids=[n for n, _ in EQUIV])
def test_hint_preserves_status_and_optimum(name, factory):
    built = factory()
    env = built[0] if isinstance(built, tuple) else built
    base, hint = _solve(env).result, _solve(env, HINT).result
    assert base["resultStatus"] == hint["resultStatus"] and hint["resultStatus"] in ("OPTIMAL", "INFEASIBLE")
    assert base["solver"]["objectiveValue"] == hint["solver"]["objectiveValue"]


@pytest.mark.parametrize("seed", [1, 2, 3])
def test_hinted_result_never_worse_than_hint(seed):
    env, _ = S.generate(S.Params(5, seed, det_time="5", wall_time=30))
    o = _solve(env, HINT)
    r = o.result
    assert r["resultStatus"] in ("OPTIMAL", "FEASIBLE") and r["pythonCheck"]["status"] == "PASSED"
    greedy = next(d for d in o.diagnostics if d.get("code") == "GREEDY_HINT")["greedyObjective"]
    assert int(r["solver"]["objectiveValue"]) <= int(greedy)
    if seed == 1:
        assert r["resultStatus"] == "OPTIMAL" and r["solver"]["objectiveValue"] == "6660"

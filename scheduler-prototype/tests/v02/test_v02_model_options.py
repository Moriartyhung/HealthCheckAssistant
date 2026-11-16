"""ModelOptions（路徑弧裁剪、路徑下界）的正確性：離線窮舉證明裁剪不會刪掉可行順序；
真正 CP-SAT 比較初版模型與強化模型在可證明最優的案例上得到相同最優值與相同可行性。"""
import itertools
import random

import pytest

import fake_cp
import scenarios
import synth_v02 as S
from builders import make_input, to_bytes
from hc_sched.v02.model import ModelOptions, allowed_arcs, build_model, choose_scale, precedence_order
from hc_sched.v02.objective import build_objective
from hc_sched.v02.validate import validate_json


def _env(constraints, n=4):
    """單一 Visit、n 個同位置 task（examDefId 5..），constraints = [(from, to, fa, ta, minLag)]。"""
    exams = {str(5 + i): "NORMAL" for i in range(n)}
    offs = {str(50 + i): (str(5 + i), str(60 + i), 60) for i in range(n)}
    env = make_input(locations=["10"], stations={str(60 + i): "10" for i in range(n)}, exams=exams,
                     offerings=offs, capacity={str(60 + i): [(0, 3600, 1)] for i in range(n)},
                     visits=[dict(visitId="20", subjectRef="SYN-SUBJECT-20", init="10")],
                     tasks=[dict(taskId=str(40 + i), visitId="20", exam=str(5 + i)) for i in range(n)],
                     travel={("10", "10"): 0},
                     constraints=[(str(70 + k), str(40 + a), str(40 + b), fa, ta, mn, None)
                                  for k, (a, b, fa, ta, mn) in enumerate(constraints)])
    return validate_json(to_bytes(env)).envelope


def _arcs(constraints, n=4):
    env = _env(constraints, n)
    ids = [str(40 + i) for i in range(n)]
    return allowed_arcs(ids, precedence_order(env, set(ids)))


def test_first_last_chain_pruning():
    # 0=FIRST、3=LAST、1 與 2 自由
    firsts, lasts, nexts = _arcs([(0, 1, "END", "START", 0), (0, 2, "END", "START", 0), (1, 3, "END", "START", 0),
                                  (2, 3, "END", "START", 0), (0, 3, "END", "START", 0)])
    assert firsts == {"40"} and lasts == {"43"}
    assert nexts == {("40", "41"), ("40", "42"), ("41", "42"), ("42", "41"), ("41", "43"), ("42", "43")}


@pytest.mark.parametrize("anchors,mn,prunes", [
    (("END", "START"), 0, True), (("START", "START"), 0, True), (("END", "END"), 0, True),
    (("START", "END"), 0, False),            # B.end ≥ A.start 推不出先後（契約不允許負 lag，不另測）
])
def test_only_order_implying_constraints_prune(anchors, mn, prunes):
    firsts, lasts, nexts = _arcs([(0, 1, *anchors, mn)], n=2)
    if prunes:
        assert firsts == {"40"} and lasts == {"41"} and nexts == {("40", "41")}
    else:
        assert firsts == lasts == {"40", "41"} and nexts == {("40", "41"), ("41", "40")}


def test_cycle_disables_pruning():
    firsts, lasts, nexts = _arcs([(0, 1, "END", "START", 0), (1, 0, "END", "START", 0)], n=2)
    assert firsts == lasts == {"40", "41"} and len(nexts) == 2


@pytest.mark.parametrize("seed", range(40))
def test_pruning_never_removes_a_consistent_order(seed):
    """隨機 DAG：每個與 ≺ 一致的排列，其首項、尾項與每組相鄰都必須仍被允許。"""
    rng = random.Random(seed)
    n = 5
    cons = [(a, b, "END", "START", 0) for a in range(n) for b in range(a + 1, n) if rng.random() < 0.3]
    perm = list(range(n))
    rng.shuffle(perm)                                       # 打散 ID 與拓撲順序的對應
    cons = [(perm[a], perm[b], fa, ta, mn) for a, b, fa, ta, mn in cons]
    env = _env(cons, n)
    ids = [str(40 + i) for i in range(n)]
    before = precedence_order(env, set(ids))
    firsts, lasts, nexts = allowed_arcs(ids, before)
    consistent = 0
    for order in itertools.permutations(ids):
        pos = {t: k for k, t in enumerate(order)}
        if all(pos[a] < pos[b] for a in ids for b in before[a]):
            consistent += 1
            assert order[0] in firsts and order[-1] in lasts
            assert all((x, y) in nexts for x, y in zip(order, order[1:]))
    assert consistent >= 1


def _build(env_dict, options):
    env = validate_json(to_bytes(env_dict)).envelope
    bm = build_model(env, fake_cp, choose_scale(env), options)
    build_objective(bm)
    return bm


def test_default_options_are_the_initial_model():
    assert ModelOptions() == ModelOptions.baseline() == ModelOptions(False, False)


def test_baseline_options_reproduce_initial_model_shape():
    env, _ = S.generate(S.Params(20, 1))
    base = _build(env, ModelOptions.baseline())
    full = _build(env, ModelOptions.strengthened())
    assert base.stats["prunedRouteArcs"] == 0 and base.stats["routeLowerBounds"] == 0
    assert full.stats["routeArcs"] + full.stats["prunedRouteArcs"] == base.stats["routeArcs"]
    assert full.stats["prunedRouteArcs"] > 0.3 * base.stats["routeArcs"]
    assert full.stats["routeLowerBounds"] == 20                       # 每人都有 Java 展開的 LAST


# ---------------------------------------------------------------- 真正 CP-SAT：初版與強化模型等價

def _solve(env_dict, options):
    pytest.importorskip("ortools")
    from hc_sched.v02.solve import solve_bytes
    o = solve_bytes(to_bytes(env_dict), model_options=options)
    assert o.exit_code == 0
    return o.result


EQUIV = [(n, f) for n, f in sorted(scenarios.ALL.items())] + \
        [(n, getattr(S, n)) for n in ("overload", "overload_ok", "travel_too_short", "travel_exact",
                                      "hard_cycle", "hard_max_lag_impossible")]


@pytest.mark.parametrize("name,factory", EQUIV, ids=[n for n, _ in EQUIV])
def test_options_preserve_optimum_and_feasibility(name, factory):
    built = factory()
    env = built[0] if isinstance(built, tuple) else built
    base, full = _solve(env, ModelOptions.baseline()), _solve(env, ModelOptions.strengthened())
    assert base["resultStatus"] == full["resultStatus"]
    assert full["resultStatus"] in ("OPTIMAL", "INFEASIBLE")
    assert base["solver"]["objectiveValue"] == full["solver"]["objectiveValue"]


def test_options_preserve_five_subject_optimum():
    env, _ = S.generate(S.Params(5, 1, det_time="5", wall_time=30))
    base, full = _solve(env, ModelOptions.baseline()), _solve(env, ModelOptions.strengthened())
    assert base["resultStatus"] == "OPTIMAL" and base["solver"]["objectiveValue"] == "6660"
    assert full["pythonCheck"]["status"] == "PASSED"
    if full["resultStatus"] == "OPTIMAL":
        assert full["solver"]["objectiveValue"] == "6660"
    else:                                               # 強化模型不得找到比已證明最優更好的解
        assert int(full["solver"]["objectiveValue"]) >= 6660

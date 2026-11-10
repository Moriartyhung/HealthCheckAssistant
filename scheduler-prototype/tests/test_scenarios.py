"""5／20／50 人合成情境（需要 OR-Tools）。100 人效能測試留待下一階段。"""
import pytest

pytest.importorskip("ortools")

from conftest import load_data  # noqa: E402
from hc_sched.checker import check_result  # noqa: E402
from hc_sched.solve import solve  # noqa: E402
from hc_sched.synthetic import DEFAULT_SEED  # noqa: E402


@pytest.mark.parametrize("n", [5, 20, pytest.param(50, marks=pytest.mark.slow)])
def test_scenario_solves_and_passes_checker(n):
    d = load_data(f"synthetic_p{n:03d}_seed{DEFAULT_SEED}.json")
    res = solve(d)
    assert res["status"] in ("OPTIMAL", "FEASIBLE"), res["issues"]
    assert res["checker"]["ok"], res["checker"]["violations"][:5]
    assert check_result(d, res).ok
    assert res["metrics"]["patients"] == n
    # 目標分量必須與獨立重算的數值一致（不可因 FEASIBLE 解的鬆弛變數而高估）
    comp = {c["name"]: c["value"] for c in res["objective"]["components"]}
    for rule, dev in res["checker"]["softDeviationMin"].items():
        assert comp[f"soft:{rule}"] == dev, rule
    assert comp["waiting"] == res["checker"]["totalWaitMin"] + res["checker"]["totalTravelMin"]
    assert comp["makespan"] == res["metrics"]["makespanMin"]
    if res["status"] == "FEASIBLE":
        assert res["solver"]["bestObjectiveBound"] <= res["solver"]["objectiveValue"]
    # 求解時間上限有效（保留建模與擷取的寬限）
    assert res["timing"]["solveSec"] <= d["solver"]["maxTimeSec"] + 5
    print(f"\n[p{n:03d}] {res['status']} solve={res['timing']['solveSec']}s "
          f"obj={res['solver']['objectiveValue']} bound={res['solver']['bestObjectiveBound']} "
          f"makespan={res['metrics']['makespanLocal']}")


def test_incomplete_example_file():
    d = load_data("incomplete_pet_p003.json")
    res = solve(d)
    assert res["status"] == "DATA_INCOMPLETE" and res["schedule"] is None

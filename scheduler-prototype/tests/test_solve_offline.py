"""不需要 OR-Tools 的 solve() 行為。"""
from hc_sched.solve import solve
from helpers import make_input, pt


def _boom():
    raise AssertionError("輸入不完整時不得呼叫求解器")


def _missing():
    raise ImportError("No module named 'ortools'")


def test_data_incomplete_never_calls_solver():
    res = solve(make_input(pt("SYN-P001", "08:00", "PET")), cp_loader=_boom)
    assert res["status"] == "DATA_INCOMPLETE"
    assert res["schedule"] is None and res["isOfficialSchedule"] is False


def test_input_invalid_never_calls_solver():
    d = make_input(pt("SYN-P001", "08:00"))
    d["dataClass"] = "OFFICIAL"
    res = solve(d, cp_loader=_boom)
    assert res["status"] == "INPUT_INVALID" and res["schedule"] is None


def test_solver_unavailable_reported():
    res = solve(make_input(pt("SYN-P001", "08:00")), cp_loader=_missing)
    assert res["status"] == "SOLVER_UNAVAILABLE"
    assert res["schedule"] is None
    assert any(i["code"] == "ORTOOLS_NOT_INSTALLED" for i in res["issues"])

"""需要 OR-Tools 的模型測試；未安裝時整個檔案 skip。"""
import pytest

pytest.importorskip("ortools")

from hc_sched.checker import check_result  # noqa: E402
from hc_sched.solve import solve  # noqa: E402
from helpers import make_input, pt  # noqa: E402

OK = ("OPTIMAL", "FEASIBLE")


def _solve(d):
    res = solve(d)
    if res["status"] in OK:
        assert res["checker"]["ok"], res["checker"]["violations"]
        assert check_result(d, res).ok
    return res


def _tasks(res, pid):
    return next(p for p in res["schedule"]["patients"] if p["patientId"] == pid)["tasks"]


def test_single_patient_first_last_and_arrival():
    res = _solve(make_input(pt("SYN-P001", "09:00", "VISION", "BLOOD_DRAW", "ECG")))
    assert res["status"] == "OPTIMAL"
    ts = _tasks(res, "SYN-P001")
    assert ts[0]["examCode"] == "REGISTRATION" and ts[-1]["examCode"] == "CHECKOUT"
    assert all(t["startMin"] >= 60 for t in ts)
    assert res["isOfficialSchedule"] is False and res["planKind"] == "PROTOTYPE_SYNTHETIC"


def test_choose_exactly_one_of_alternative_stations():
    d = make_input(*(pt(f"SYN-P00{i}", "08:00") for i in range(1, 4)))
    res = _solve(d)
    assert res["status"] == "OPTIMAL"
    regs = [_tasks(res, f"SYN-P00{i}")[0] for i in range(1, 4)]
    assert sorted(r["checkpointCode"] for r in regs) == ["11", "12", "13"]
    assert all(r["startMin"] == 0 for r in regs)


def test_station_capacity_one():
    d = make_input(*(pt(f"SYN-P00{i}", "08:00", "OPHTHALMOLOGY") for i in range(1, 4)))
    res = _solve(d)
    assert res["status"] in OK
    eye = sorted((t["startMin"], t["endMin"]) for i in range(1, 4)
                 for t in _tasks(res, f"SYN-P00{i}") if t["examCode"] == "OPHTHALMOLOGY")
    assert all(a[1] <= b[0] for a, b in zip(eye, eye[1:]))


def test_travel_time_between_locations():
    res = _solve(make_input(pt("SYN-P001", "08:00", "ABDOMINAL_US", "MRI")))
    assert res["status"] in OK
    ts = _tasks(res, "SYN-P001")
    for prev, cur in zip(ts, ts[1:]):
        need = 1 if prev["locationCode"] == cur["locationCode"] else (
            15 if "RADIOLOGY" in (prev["locationCode"], cur["locationCode"]) else 10)
        assert cur["travelBeforeMin"] == need
        assert cur["startMin"] - prev["endMin"] >= need


def test_unknown_mri_variant_not_treated_as_abdomen():
    res = _solve(make_input(pt("SYN-P001", "08:00", "MRI", variants={"MRI": "UNKNOWN"}),
                            pt("SYN-P002", "08:00", "MRI", variants={"MRI": "ABDOMEN"})))
    assert res["status"] in OK
    m1 = next(t for t in _tasks(res, "SYN-P001") if t["examCode"] == "MRI")
    m2 = next(t for t in _tasks(res, "SYN-P002") if t["examCode"] == "MRI")
    assert (m1["variant"], m1["fastingPreferred"]) == ("UNKNOWN", False)
    assert (m2["variant"], m2["fastingPreferred"]) == ("ABDOMEN", True)


def test_soft_preference_is_not_hard():
    # 11:55 到達：10F 項目一定晚於 12:00，仍需產生排程並回報偏離
    res = _solve(make_input(pt("SYN-P001", "11:55", "VISION", "ECG")))
    assert res["status"] == "OPTIMAL"
    assert res["metrics"]["softDeviationMin"]["T05_10F_BEFORE_NOON"] > 0


def test_soft_preference_steers_objective():
    d = make_input(pt("SYN-P001", "09:05", "VISION", "ECG", "XRAY", "BLOOD_DRAW", "ABDOMINAL_US"))
    d["objective"]["weights"]["softRules"]["T10_ABDOMINAL_US_BEFORE_0930"] = 50
    res = _solve(d)
    assert res["status"] == "OPTIMAL"
    us = next(t for t in _tasks(res, "SYN-P001") if t["examCode"] == "ABDOMINAL_US")
    assert us["endLocal"] <= "09:30"
    comp = {c["name"]: c["value"] for c in res["objective"]["components"]}
    assert comp["soft:T10_ABDOMINAL_US_BEFORE_0930"] == res["metrics"]["softDeviationMin"]["T10_ABDOMINAL_US_BEFORE_0930"]


def test_infeasible_session_end():
    res = _solve(make_input(pt("SYN-P001", "16:40", "CORONARY_CT")))
    assert res["status"] == "INFEASIBLE"
    assert res["schedule"] is None and res["checker"] is None
    assert any(i["code"] == "NO_FEASIBLE_SCHEDULE" for i in res["issues"])


def test_infeasible_capacity():
    d = make_input(*(pt(f"SYN-P{i:03d}", "15:00", "CORONARY_CT") for i in range(1, 4)))
    res = _solve(d)
    assert res["status"] == "INFEASIBLE" and res["schedule"] is None


def test_deterministic_with_fixed_seed():
    d = make_input(pt("SYN-P001", "08:00", "VISION", "ECG", "ABDOMINAL_US"),
                   pt("SYN-P002", "08:05", "VISION", "BLOOD_DRAW", "MRI"),
                   pt("SYN-P003", "08:10", "ECG", "XRAY", "ECHO"))
    d["solver"] = {"maxTimeSec": 60.0, "numWorkers": 1, "randomSeed": 42, "maxDeterministicTime": 5.0}
    a, b = solve(d), solve(d)
    assert a["status"] in OK
    assert a["schedule"] == b["schedule"]
    assert a["inputHash"] == b["inputHash"]

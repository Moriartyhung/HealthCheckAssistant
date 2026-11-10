"""checker 不依賴 OR-Tools：用手工排程驗證每一種違規都抓得到。"""
import copy

import pytest

from hc_sched.checker import check_result, check_schedule
from hc_sched.validate import validate_input
from helpers import make_input, pt


def _problem():
    d = make_input(pt("SYN-P001", "08:00", "OPHTHALMOLOGY", "ABDOMINAL_US"),
                   pt("SYN-P002", "08:00", "OPHTHALMOLOGY"))
    r = validate_input(d)
    assert r.ok
    return d, r.problem


def _a(exam, cp, s, e):
    return {"examCode": exam, "checkpointCode": cp, "startMin": s, "endMin": e}


VALID = {"patients": [
    {"patientId": "SYN-P001", "tasks": [
        _a("REGISTRATION", "11", 0, 5), _a("OPHTHALMOLOGY", "51", 6, 16),
        _a("ABDOMINAL_US", "301", 26, 36), _a("CHECKOUT", "141", 46, 51)]},
    {"patientId": "SYN-P002", "tasks": [
        _a("REGISTRATION", "12", 0, 5), _a("OPHTHALMOLOGY", "51", 16, 26), _a("CHECKOUT", "142", 27, 32)]},
]}


def test_valid_hand_schedule_passes():
    _, prob = _problem()
    rep = check_schedule(prob, VALID)
    assert rep.ok, rep.violations
    assert rep.total_travel_min == (1 + 10 + 10) + (1 + 1)
    assert rep.soft_deviation_min["T10_ABDOMINAL_US_BEFORE_0930"] == 0


def _mut(fn):
    s = copy.deepcopy(VALID)
    fn(s)
    return s


def _t(s, p, i):
    return s["patients"][p]["tasks"][i]


@pytest.mark.parametrize("fn,code", [
    (lambda s: _t(s, 1, 1).update(startMin=10, endMin=20), "CAPACITY_EXCEEDED"),
    (lambda s: _t(s, 0, 2).update(startMin=17, endMin=27), "TRAVEL_TOO_SHORT"),
    (lambda s: _t(s, 0, 2).update(startMin=10, endMin=20), "PATIENT_OVERLAP"),
    (lambda s: _t(s, 0, 1).update(checkpointCode="301"), "CHECKPOINT_NOT_ALLOWED"),
    (lambda s: _t(s, 0, 1).update(endMin=15), "DURATION_MISMATCH"),
    (lambda s: s["patients"][0]["tasks"].pop(3), "MISSING_ASSIGNMENT"),
    (lambda s: s["patients"][0]["tasks"].append(_a("VISION", "161", 100, 110)), "UNEXPECTED_ASSIGNMENT"),
    (lambda s: s["patients"][0]["tasks"].append(_a("CHECKOUT", "143", 100, 105)), "DUPLICATE_ASSIGNMENT"),
    (lambda s: _t(s, 1, 2).update(startMin=538, endMin=543), "OUTSIDE_SESSION"),
    (lambda s: _t(s, 0, 0).update(startMin=-5, endMin=0), "BEFORE_ARRIVAL"),
    (lambda s: _t(s, 1, 0).update(startMin=40, endMin=45), "FIRST_NOT_FIRST"),
    (lambda s: _t(s, 1, 2).update(startMin=6, endMin=11), "LAST_NOT_LAST"),
])
def test_checker_detects_violation(fn, code):
    _, prob = _problem()
    rep = check_schedule(prob, _mut(fn))
    assert code in {v["code"] for v in rep.violations}, rep.violations


def test_soft_deviation_reported_not_violation():
    _, prob = _problem()
    s = _mut(lambda s: (_t(s, 0, 2).update(startMin=90, endMin=100), _t(s, 0, 3).update(startMin=110, endMin=115)))
    rep = check_schedule(prob, s)
    assert rep.ok
    assert rep.soft_deviation_min["T10_ABDOMINAL_US_BEFORE_0930"] == 10


def test_check_result_rejects_schedule_on_incomplete_input():
    d = make_input(pt("SYN-P001", "08:00", "PET"))
    fake = {"planKind": "PROTOTYPE_SYNTHETIC", "isOfficialSchedule": False,
            "status": "OPTIMAL", "schedule": VALID}
    codes = {v["code"] for v in check_result(d, fake).violations}
    assert {"STATUS_MISMATCH", "SCHEDULE_ON_INVALID_INPUT"} <= codes


def test_check_result_requires_prototype_marking():
    d, _ = _problem()
    fake = {"planKind": "OFFICIAL", "isOfficialSchedule": True, "status": "INFEASIBLE", "schedule": None,
            "inputHash": validate_input(d).problem.input_hash}
    assert "NOT_MARKED_PROTOTYPE" in {v["code"] for v in check_result(d, fake).violations}

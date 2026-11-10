import pytest

from hc_sched.validate import validate_input
from helpers import checkpoint, make_input, pt


def _codes(d):
    r = validate_input(d)
    return r, r.codes()


def test_valid_input_builds_problem():
    r = validate_input(make_input(pt("SYN-P001", "08:00", "VISION")))
    assert r.ok, [i.to_dict() for i in r.issues]
    assert len(r.problem.tasks) == 3
    reg = next(t for t in r.problem.tasks if t.exam_code == "REGISTRATION")
    assert [c.checkpoint_code for c in reg.candidates] == ["11", "12", "13"]
    # PET 站點缺位置但沒人需要 → 只是 WARNING
    assert "LOCATION_MISSING" in r.codes()


# ---------- DATA_INCOMPLETE ----------

def test_missing_session_end():
    d = make_input(pt("SYN-P001", "08:00"))
    d["session"]["endLocal"] = None
    r, c = _codes(d)
    assert r.status.value == "DATA_INCOMPLETE" and "SESSION_END_MISSING" in c and r.problem is None


def test_pet_location_unknown_blocks_when_demanded():
    r, c = _codes(make_input(pt("SYN-P001", "08:00", "PET")))
    assert r.status.value == "DATA_INCOMPLETE"
    assert {"LOCATION_MISSING", "NO_USABLE_CHECKPOINT"} <= c


def test_capacity_missing_blocks_only_demanded_exam():
    d = make_input(pt("SYN-P001", "08:00", "VISION"))
    checkpoint(d, "51")["capacity"] = None  # 眼科，沒人需要
    assert validate_input(d).ok
    for code in ("161", "162", "163", "164"):
        checkpoint(d, code)["capacity"] = None
    r, c = _codes(d)
    assert r.status.value == "DATA_INCOMPLETE" and "CAPACITY_MISSING" in c


def test_partial_station_data_missing_blocks_not_silently_dropped():
    # 需要的類別中只要有一站缺容量，就回 DATA_INCOMPLETE，不默默排除該站
    d = make_input(pt("SYN-P001", "08:00", "VISION"))
    checkpoint(d, "161")["capacity"] = None
    r, c = _codes(d)
    assert r.status.value == "DATA_INCOMPLETE" and "CAPACITY_MISSING" in c


def test_travel_edge_missing():
    d = make_input(pt("SYN-P001", "08:00", "ABDOMINAL_US"))
    d["travel"]["edges"] = [e for e in d["travel"]["edges"]
                            if not (e["fromLocation"] == "HC_11F" and e["toLocation"] == "HC_10F")]
    r, c = _codes(d)
    assert r.status.value == "DATA_INCOMPLETE" and "TRAVEL_EDGE_MISSING" in c


def test_first_last_not_auto_filled():
    d = make_input({"patientId": "SYN-P001", "arrivalLocal": "08:00", "demands": [{"examCode": "VISION"}]})
    r, c = _codes(d)
    assert r.status.value == "DATA_INCOMPLETE" and "FIRST_LAST_DEMAND_MISSING" in c


def test_objective_weight_missing():
    d = make_input(pt("SYN-P001", "08:00"))
    del d["objective"]["weights"]["softRules"]["T10_ABDOMINAL_US_BEFORE_0930"]
    r, c = _codes(d)
    assert r.status.value == "DATA_INCOMPLETE" and "OBJECTIVE_WEIGHT_MISSING" in c


def test_arrival_missing_and_no_patients():
    d = make_input({"patientId": "SYN-P001", "demands": [{"examCode": "REGISTRATION"}, {"examCode": "CHECKOUT"}]})
    assert "ARRIVAL_MISSING" in validate_input(d).codes()
    assert "PATIENTS_MISSING" in validate_input(make_input()).codes()


# ---------- INPUT_INVALID：重複或衝突 ----------

@pytest.mark.parametrize("mutate,code", [
    (lambda d: d["patients"].append(dict(d["patients"][0])), "DUPLICATE_PATIENT_ID"),
    (lambda d: d["patients"][0]["demands"].insert(1, {"examCode": "VISION"}), "DUPLICATE_DEMAND"),
    (lambda d: d["checkpoints"].append(dict(d["checkpoints"][0])), "DUPLICATE_CHECKPOINT_CODE"),
    (lambda d: d["examDefs"].append(dict(d["examDefs"][0])), "DUPLICATE_EXAM_CODE"),
    (lambda d: d["travel"]["edges"].append({**d["travel"]["edges"][0], "minutes": 99}), "TRAVEL_EDGE_CONFLICT"),
    (lambda d: d.update(dataClass="OFFICIAL"), "NON_SYNTHETIC_DATA_REJECTED"),
    (lambda d: d["patients"][0].update(patientId="A123456789"), "NON_SYNTHETIC_PATIENT_ID"),
    (lambda d: d["patients"][0].update(arrivalLocal="07:30"), "ARRIVAL_OUTSIDE_SESSION"),
    (lambda d: d["patients"][0].update(arrivalLocal="8:00"), "TIME_FORMAT_INVALID"),
    (lambda d: d["patients"][0]["demands"].insert(1, {"examCode": "NOPE"}), "DEMAND_EXAM_UNKNOWN"),
    (lambda d: d["patients"][0]["demands"].insert(1, {"examCode": "MRI", "variant": "HEAD"}), "VARIANT_INVALID"),
    (lambda d: d["softRules"][0].update(strength="HARD"), "SOFT_RULE_STRENGTH_INVALID"),
    (lambda d: d["objective"].update(policy="APPROVED"), "OBJECTIVE_POLICY_NOT_APPROVED"),
    (lambda d: d["session"].update(endLocal="07:00"), "SESSION_WINDOW_INVALID"),
    (lambda d: d["solver"].update(maxTimeSec=0), "SOLVER_TIME_LIMIT_INVALID"),
    (lambda d: d.update(schemaVersion="x"), "SCHEMA_VERSION_UNSUPPORTED"),
    (lambda d: next(e for e in d["examDefs"] if e["examCode"] == "VISION").update(flowRole="FIRST"),
     "MULTIPLE_FIRST_EXAMS"),
])
def test_invalid_inputs(mutate, code):
    d = make_input(pt("SYN-P001", "08:00", "VISION"))
    mutate(d)
    r, c = _codes(d)
    assert r.status.value == "INPUT_INVALID", c
    assert code in c
    assert r.problem is None


def test_duplicate_travel_edge_same_value_is_warning():
    d = make_input(pt("SYN-P001", "08:00"))
    d["travel"]["edges"].append(dict(d["travel"]["edges"][0]))
    r = validate_input(d)
    assert r.ok and "DUPLICATE_TRAVEL_EDGE" in r.codes()


# ---------- MRI variant ----------

@pytest.mark.parametrize("variant,expected", [("UNKNOWN", False), ("GENERAL", False), ("ABDOMEN", True)])
def test_mri_variant_not_inferred(variant, expected):
    r = validate_input(make_input(pt("SYN-P001", "08:00", "MRI", variants={"MRI": variant})))
    mri = next(t for t in r.problem.tasks if t.exam_code == "MRI")
    assert mri.variant == variant
    assert mri.fasting_preferred is expected


def test_mri_default_variant_is_unknown():
    r = validate_input(make_input(pt("SYN-P001", "08:00", "MRI")))
    mri = next(t for t in r.problem.tasks if t.exam_code == "MRI")
    assert mri.variant == "UNKNOWN" and mri.fasting_preferred is False


def test_fasting_rule_kept_but_not_modeled():
    r = validate_input(make_input(pt("SYN-P001", "08:00")))
    assert "SOFT_RULE_NOT_MODELED" in r.codes()
    fasting = next(x for x in r.problem.soft_rules if x.rule_code == "T11_FASTING_PRIORITY")
    assert not fasting.modeled

"""語意驗證（28 §2–§7；29 F02／F03／F06／F08／F09／F12／F16／F18／F19／F23／F25／F29／F30 的結構子案）。

所有變更都會重算 Hash，讓每個測試只觸發目標規則；Hash 本身由 test_v02_canonical 以文件常數驗證。
"""
import pytest

from hc_sched.v02.issues import Category, FailureCode, ValidationStatus
from hc_sched.v02.validate import SyntheticSelectionEvidence, validate_json, validate_object
from v02_helpers import INPUT_PATH, by_id, dumps, example, mutated


def V(fn, evidence=None, **kw):
    ev = None if evidence is None else SyntheticSelectionEvidence(evidence)
    return validate_object(mutated(fn, **kw), selection_evidence=ev)


def cats(rep, code):
    return {i.category for i in rep.issues if i.code == code}


def test_doc_example_valid_and_untrusted():
    rep = validate_json(INPUT_PATH.read_bytes())
    assert rep.status is ValidationStatus.VALID, [i.to_dict() for i in rep.issues]
    env = rep.envelope
    assert env.trusted is False and rep.to_dict()["snapshotTrusted"] is False
    # Task ID 直接沿用 Java 提供的字串；同 exam 三個 occurrence 是三個 task
    assert [t.task_id for t in env.payload.tasks] == ["40", "41", "42"]
    assert [t.occurrence_no for t in env.payload.tasks] == ["1", "2", "3"]
    assert {t.exam_def_id for t in env.payload.tasks} == {"5"}
    t42 = env.payload.tasks[2]
    assert t42.required is False and t42.selection_decision == "UNDECIDED" and not t42.selected
    assert {c.location_id for c in env.payload.candidates_of("40")} == {"10", "11"}


def test_hash_tamper_detected():
    rep = V(lambda p: p["tasks"][0].update(rowVersion="2"), do_rehash=False)
    assert {"SNAPSHOT_HASH_MISMATCH", "INPUT_HASH_MISMATCH"} <= rep.codes()
    rep = V(lambda p: p["run"].update(runId="901"), do_rehash=False)
    assert "INPUT_HASH_MISMATCH" in rep.codes() and "SNAPSHOT_HASH_MISMATCH" not in rep.codes()


@pytest.mark.parametrize("fn,code,failure", [
    (lambda p: p.update(dataClass="OFFICIAL"), "NON_SYNTHETIC_DATA_REJECTED", None),
    (lambda p: p.update(executionMode="FULL_EXECUTION"), "EXECUTION_MODE_UNSUPPORTED", "UNSUPPORTED_CAPABILITY"),
    (lambda p: p.update(locks=[{"taskId": "40"}]), "LOCKS_UNSUPPORTED", "UNSUPPORTED_CAPABILITY"),
    (lambda p: p["run"]["requiredCapabilities"].append("SHARED_RESOURCES"), "CAPABILITY_UNSUPPORTED",
     "UNSUPPORTED_CAPABILITY"),
    (lambda p: p["run"]["requiredCapabilities"].append("SECONDS"), "DUPLICATE_CAPABILITY", None),
    (lambda p: p["tasks"][0].update(status="IN_PROGRESS"), "TASK_STATUS_UNSUPPORTED", "UNSUPPORTED_CAPABILITY"),
    (lambda p: p["tasks"][0].update(status="COMPLETED", completedSec=100), "TASK_STATUS_UNSUPPORTED",
     "UNSUPPORTED_CAPABILITY"),
])
def test_profile_and_capabilities(fn, code, failure):
    rep = V(fn)
    assert rep.status is ValidationStatus.INPUT_INVALID
    assert code in rep.codes()
    if failure:
        assert rep.failure_code is FailureCode(failure)


def test_initial_observations_incomplete():
    rep = V(lambda p: p.update(initialObservationsComplete=False))
    assert rep.status is ValidationStatus.DATA_INCOMPLETE


# ---- 身分、occurrence、subject ----

def test_f02_duplicate_natural_key_and_f09_duplicate_task_id():
    assert "DUPLICATE_NATURAL_KEY" in V(lambda p: p["tasks"][1].update(occurrenceNo="1")).codes()
    rep = V(lambda p: p["tasks"][1].update(taskId="40"))
    assert "DUPLICATE_ID" in rep.codes() and rep.status is ValidationStatus.INPUT_INVALID


def test_f25_multiple_visits_per_subject():
    def fn(p):
        v2 = dict(p["visits"][0], visitId="4", occurrenceNo="2")
        p["visits"].append(v2)
    rep = V(fn)
    assert "MULTIPLE_VISITS_PER_SUBJECT" in rep.codes()
    assert rep.status is ValidationStatus.INPUT_INVALID


# ---- required／selection（F03） ----

def _add_candidates_for_42(p):
    for cid, off, cp, loc in (("104", "8", "6", "10"), ("105", "9", "7", "11")):
        c = dict(p["candidates"][0], candidateId=cid, taskId="42", offeringId=off, checkpointId=cp, locationId=loc)
        p["candidates"].append(c)


def test_f03_required_must_be_selected():
    rep = V(lambda p: p["tasks"][0].update(selectionDecision="EXCLUDED"))
    assert "REQUIRED_NOT_SELECTED" in rep.codes()


def test_f03_optional_selected_needs_evidence():
    def missing(p):
        p["tasks"][2]["selectionDecision"] = "SELECTED"
        _add_candidates_for_42(p)
    rep = V(missing)
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "SELECTION_EVIDENCE_MISSING" in rep.codes()

    def with_ref(p):
        missing(p)
        p["tasks"][2]["selectionEvidenceRef"] = "SYN-SELECTION-EVIDENCE-1"
    # 385adde：wire 上有 ref 但沒有可信 port → UNVERIFIED；注入合成 port 才 VALID
    rep = V(with_ref)
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "SELECTION_EVIDENCE_UNVERIFIED" in rep.codes()
    assert V(with_ref, evidence={"42": "SYN-SELECTION-EVIDENCE-1"}).status is ValidationStatus.VALID
    assert "SELECTION_EVIDENCE_UNVERIFIED" in V(with_ref, evidence={"42": "OTHER"}).codes()


def test_f03_undecided_must_not_have_candidates():
    rep = V(_add_candidates_for_42)
    assert "CANDIDATE_FOR_UNSELECTED_TASK" in rep.codes()


def test_empty_selected_tasks():
    def fn(p):
        for t in p["tasks"]:
            t.update(required=False, selectionDecision="UNDECIDED")
        p["candidates"].clear()
        p["constraints"].clear()
    rep = V(fn)
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "EMPTY_SELECTED_TASKS" in rep.codes()


# ---- 父子、版本（F08／F16） ----

@pytest.mark.parametrize("fn,code", [
    (lambda p: p["tasks"][0].update(sessionId="9007199254740994"), "PARENT_MISMATCH"),
    (lambda p: p["candidates"][0].update(runId="901"), "PARENT_MISMATCH"),
    (lambda p: p["candidates"][0].update(visitId="4"), "PARENT_MISMATCH"),
    (lambda p: p["candidates"][0].update(checkpointId="7"), "PARENT_MISMATCH"),     # station 不屬於 offering
    (lambda p: p["candidates"][0].update(locationId="11"), "PARENT_MISMATCH"),     # location 不屬於 station
    (lambda p: p["candidates"][0].update(durationSec=104), "CANDIDATE_DURATION_MISMATCH"),
    (lambda p: p["candidates"][0].update(taskId="99"), "REFERENCE_UNKNOWN"),
    (lambda p: p["ruleset"].update(rulesetId="3"), "PARENT_MISMATCH"),
    (lambda p: p["revisionVector"].update(stateRev="8"), "REVISION_VECTOR_MISMATCH"),
    (lambda p: p["calendar"].update(calRev="2"), "CALENDAR_REVISION_MISMATCH"),
    (lambda p: p["offerings"][0].update(checkpointId="99"), "REFERENCE_UNKNOWN"),
    (lambda p: p["effectiveOfferWindows"][0].update(sourceWindowRefs=["61"]), "REFERENCE_UNKNOWN"),
    (lambda p: p["run"].update(parentRunId="900"), "PARENT_RUN_SELF"),
])
def test_parents_and_references(fn, code):
    rep = V(fn)
    assert code in rep.codes() and rep.status is ValidationStatus.INPUT_INVALID


# ---- 時間軸 ----

@pytest.mark.parametrize("fn,code", [
    (lambda p: p["time"].update(epochAt="2099-01-02T00:00:01.123456+08:00"), "EPOCH_NOT_SESSION_START"),
    (lambda p: p["time"].update(horizonSec=3599), "HORIZON_MISMATCH"),
    (lambda p: p["time"].update(tickSec=60), "TICK_UNSUPPORTED"),
    (lambda p: p["time"].update(unit="MINUTE"), "TIME_UNIT_UNSUPPORTED"),
    (lambda p: p["session"].update(endsAt="2099-01-02T01:00:00.123457+08:00"), "TIME_PRECISION_UNSUPPORTED"),
    (lambda p: (p["time"].update(epochAt="2099-01-01T23:00:00.123456+07:00"),
                p["session"].update(startsAt="2099-01-01T23:00:00.123456+07:00")), "TIMEZONE_OFFSET_MISMATCH"),
    (lambda p: p["time"].update(timezoneRegion="Mars/Olympus"), "TIMEZONE_REGION_UNKNOWN"),
])
def test_time_axis(fn, code):
    rep = V(fn)
    assert code in rep.codes() and rep.status is ValidationStatus.INPUT_INVALID


# ---- 界線（F30） ----

def _f30(p, cand_100=(30, 200)):
    """29 F30 的界線組合：release20/due240、task40 earliest30/latest220、offering8 有效窗[10,200)。"""
    v = p["visits"][0]
    v.update(releaseSec=20, dueSec=240)
    by_id(p["tasks"], "taskId", "40").update(earliestStartSec=30, latestEndSec=220)
    by_id(p["tasks"], "taskId", "41").update(earliestStartSec=None, latestEndSec=None)
    w8 = next(w for w in p["effectiveOfferWindows"] if w["offeringId"] == "8")
    w8.update(startSec=10, endSec=200)
    for c in p["candidates"]:
        if c["taskId"] == "40":
            c.update(earliestSec=30, latestEndSec=200 if c["offeringId"] == "8" else 220)
        else:
            c.update(earliestSec=20, latestEndSec=200 if c["offeringId"] == "8" else 240)
    by_id(p["candidates"], "candidateId", "100").update(earliestSec=cand_100[0], latestEndSec=cand_100[1])


def test_f30_candidate_equal_to_intersection_is_valid():
    rep = V(_f30)
    assert rep.status is ValidationStatus.VALID, [i.to_dict() for i in rep.issues]


@pytest.mark.parametrize("bounds", [(30, 210), (40, 200), (30, 199), (29, 200)])
def test_f30_candidate_wider_or_narrower_rejected(bounds):
    # 385adde 28 §11.1：不允許擴大，也不允許縮小
    rep = V(lambda p: _f30(p, cand_100=bounds))
    assert rep.status is ValidationStatus.INPUT_INVALID
    assert "CANDIDATE_BOUNDS_INVALID" in rep.contract_codes()


def test_f30_known_empty_intersection_is_infeasible_not_incomplete():
    def fn(p):
        p["visits"][0].update(releaseSec=100, dueSec=100)
        for t in p["tasks"]:
            t.update(earliestStartSec=None, latestEndSec=None)
        p["candidates"].clear()
    rep = V(fn)
    assert rep.status is ValidationStatus.INFEASIBLE_PREPROCESS
    assert cats(rep, "HARD_WINDOW_EMPTY") == {Category.INFEASIBLE}


def test_candidate_with_empty_interval_rejected():
    rep = V(lambda p: (p["visits"][0].update(releaseSec=0, dueSec=100),
                       [c.update(latestEndSec=100) for c in p["candidates"]]))
    assert "CANDIDATE_EMPTY_INTERVAL" in rep.codes()


def test_hidden_feasible_choice_is_candidate_missing():
    # Python 比 Java 嚴格：部分可行 offering／window 沒列 candidate 也回 CANDIDATE_MISSING（DATA_INCOMPLETE）
    rep = V(lambda p: p["candidates"].remove(by_id(p["candidates"], "candidateId", "101")))
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "CANDIDATE_MISSING" in rep.codes()


def test_no_offering_window_is_candidate_missing_not_infeasible():
    rep = V(lambda p: (p["effectiveOfferWindows"].clear(), p["candidates"].clear()))
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "CANDIDATE_MISSING" in rep.codes()


def test_hard_window_empty_needs_every_offering_window_known():
    def short(p):
        by_id(p["tasks"], "taskId", "40").update(latestEndSec=50)
        p["candidates"][:] = [c for c in p["candidates"] if c["taskId"] != "40"]
    rep = V(short)
    assert rep.status is ValidationStatus.INFEASIBLE_PREPROCESS and "HARD_WINDOW_EMPTY" in rep.codes()

    def short_and_window_missing(p):
        short(p)
        p["effectiveOfferWindows"][:] = [w for w in p["effectiveOfferWindows"] if w["offeringId"] != "8"]
        p["candidates"][:] = [c for c in p["candidates"] if c["offeringId"] != "8"]
    rep = V(short_and_window_missing)
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "CANDIDATE_MISSING" in rep.codes()


def test_hard_window_empty_from_visit_task_bounds_alone():
    def fn(p):
        by_id(p["tasks"], "taskId", "40").update(earliestStartSec=3600, latestEndSec=3600)
        p["candidates"][:] = [c for c in p["candidates"] if c["taskId"] != "40"]
    assert V(fn).status is ValidationStatus.INFEASIBLE_PREPROCESS


@pytest.mark.parametrize("fn,code", [
    (lambda p: p["visits"][0].update(releaseSec=3601), "OFFSET_OUT_OF_HORIZON"),
    (lambda p: p["visits"][0].update(releaseSec=200, dueSec=100), "INTERVAL_INVALID"),
    (lambda p: p["tasks"][0].update(earliestStartSec=300, latestEndSec=200), "INTERVAL_INVALID"),
    (lambda p: p["capacityWindows"][0].update(startSec=100, endSec=100), "INTERVAL_INVALID"),
    (lambda p: p["softPreferences"][0].update(targetSec=4000), "OFFSET_OUT_OF_HORIZON"),
])
def test_bound_ranges(fn, code):
    assert code in V(fn).codes()


# ---- 容量與有效時窗（F19／F29） ----

def _split_capacity(p, a_end, b_start):
    w = by_id(p["capacityWindows"], "cpWindowId", "60")
    w2 = dict(w, cpWindowId="62", startSec=b_start, endSec=3600, capacity=1)
    w.update(endSec=a_end, capacity=2)
    p["capacityWindows"].append(w2)
    by_id(p["effectiveOfferWindows"], "offeringId", "8")["sourceWindowRefs"] = ["60", "62"]


def test_f29_adjacent_capacity_segments_do_not_split_window():
    rep = V(lambda p: _split_capacity(p, 100, 100))
    assert rep.status is ValidationStatus.VALID, [i.to_dict() for i in rep.issues]


def test_capacity_gap_closes_effective_window():
    rep = V(lambda p: _split_capacity(p, 100, 200))
    assert "EFFECTIVE_WINDOW_OUTSIDE_CAPACITY" in rep.codes()


def test_capacity_windows_must_not_overlap():
    rep = V(lambda p: _split_capacity(p, 150, 100))
    assert "CAPACITY_WINDOW_OVERLAP" in rep.codes()


def test_adjacent_effective_windows_must_be_merged():
    def fn(p):
        w = by_id(p["effectiveOfferWindows"], "offeringId", "8")
        w["endSec"] = 1800
        p["effectiveOfferWindows"].append(dict(w, windowNo="2", startSec=1800, endSec=3600))
    assert "EFFECTIVE_WINDOW_NOT_MERGED" in V(fn).codes()


def test_source_minutes_must_match_duration():
    assert "DURATION_SOURCE_MISMATCH" in V(lambda p: p["offerings"][0].update(sourceMinutes=2)).codes()

    def ok(p):
        p["offerings"][0].update(sourceMinutes=2, durationSec=120)
        for c in p["candidates"]:
            if c["offeringId"] == "8":
                c["durationSec"] = 120
    assert V(ok).status is ValidationStatus.VALID


# ---- 移動時間（F06／F26 coverage） ----

def _drop_edge(p, frm, to):
    p["travelEdges"] = [e for e in p["travelEdges"] if not (e["fromLocationId"] == frm and e["toLocationId"] == to)]


@pytest.mark.parametrize("frm,to", [("11", "10"), ("10", "10"), ("10", "11")])
def test_f06_missing_directed_edge_is_data_incomplete(frm, to):
    rep = V(lambda p: _drop_edge(p, frm, to))
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "TRAVEL_EDGE_MISSING" in rep.codes()


def test_f06_mobility_must_match():
    rep = V(lambda p: p["visits"][0].update(mobilityProfile="WHEELCHAIR"))
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "TRAVEL_EDGE_MISSING" in rep.codes()


def test_travel_edge_conflict_and_selection_range():
    rep = V(lambda p: p["travelEdges"].append(dict(p["travelEdges"][2], travelId="74", selectedSec=50,
                                                   minSec=50, maxSec=50)))
    assert "TRAVEL_EDGE_CONFLICT" in rep.codes()
    rep = V(lambda p: p["travelEdges"][2].update(selectedSec=60))
    assert "TRAVEL_SELECTION_OUT_OF_RANGE" in rep.codes()


# ---- HARD 限制（F23）、SOFT 與目標 ----

@pytest.mark.parametrize("fn,code,failure", [
    (lambda p: p["constraints"][0].update(type="SAME_DAY"), "CONSTRAINT_UNSUPPORTED", "UNSUPPORTED_CAPABILITY"),
    (lambda p: p["constraints"][0].update(strength="SOFT"), "CONSTRAINT_UNSUPPORTED", "UNSUPPORTED_CAPABILITY"),
    (lambda p: p["constraints"][0].update(maxLagSec=0, minLagSec=10), "LAG_RANGE_INVALID", None),
    (lambda p: p["constraints"][0].update(toTaskId="40"), "CONSTRAINT_SELF_REFERENCE", None),
    (lambda p: p["constraints"][0].update(toTaskId="42"), "CONSTRAINT_ON_UNSELECTED_TASK", None),
    (lambda p: p["softPreferences"][0].update(type="PRIORITY"), "SOFT_PREFERENCE_UNSUPPORTED",
     "UNSUPPORTED_CAPABILITY"),
    (lambda p: p["objective"]["components"].append({"componentId": "TOTAL_FLOW", "unit": "SECOND",
                                                     "weight": "1"}), "OBJECTIVE_COMPONENT_UNSUPPORTED",
     "UNSUPPORTED_CAPABILITY"),
    (lambda p: p["objective"]["components"][1].update(componentId="END_BY:99"), "OBJECTIVE_COMPONENT_UNSUPPORTED",
     "UNSUPPORTED_CAPABILITY"),
    (lambda p: p["objective"]["components"].append(dict(p["objective"]["components"][0])), "DUPLICATE_ID", None),
    (lambda p: p["objective"]["components"][0].update(weight="9999999999999999999"), "OBJECTIVE_OVERFLOW_RISK",
     None),
])
def test_constraints_soft_objective(fn, code, failure):
    rep = V(fn)
    assert code in rep.codes() and rep.status is ValidationStatus.INPUT_INVALID
    if failure:
        assert rep.failure_code is FailureCode(failure)


def test_unweighted_soft_preference_is_warning():
    rep = V(lambda p: p["objective"]["components"].pop(1))
    assert rep.status is ValidationStatus.VALID
    assert cats(rep, "SOFT_PREFERENCE_UNWEIGHTED") == {Category.WARNING}


def test_wire_errors_reported_as_input_invalid():
    rep = validate_json(b'{"a":1,"a":2}')
    assert rep.status is ValidationStatus.INPUT_INVALID and "DUPLICATE_KEY" in rep.codes()
    rep = validate_json(dumps(example()).replace('"tickSec": 1', '"tickSec": true'))
    assert rep.status is ValidationStatus.INPUT_INVALID


def test_report_never_echoes_subject_values():
    rep = V(lambda p: p["visits"].append(dict(p["visits"][0], visitId="4")))
    text = dumps(rep.to_dict())
    assert "SYN-SUBJECT-1" not in text


# ---- 共用 fixture 一致性後的修正（2f38ee9） ----

def test_unverified_optional_selection_without_candidates_is_only_data_incomplete():
    # 對應共用 fixture F03-optional-selected-without-evidence：不得疊加 CANDIDATE_SET_INCOMPLETE
    rep = V(lambda p: p["tasks"][2].update(selectionDecision="SELECTED"))
    assert rep.status is ValidationStatus.DATA_INCOMPLETE
    assert "SELECTION_EVIDENCE_MISSING" in rep.codes()
    assert "CANDIDATE_MISSING" not in rep.codes()


def test_verified_optional_selection_still_requires_candidates():
    rep = V(lambda p: p["tasks"][2].update(selectionDecision="SELECTED", selectionEvidenceRef="SYN-SEL-42"),
            evidence={"42": "SYN-SEL-42"})
    assert rep.status is ValidationStatus.DATA_INCOMPLETE and "CANDIDATE_MISSING" in rep.codes()


def test_contract_codes_mapping():
    rep = V(lambda p: p["tasks"][1].update(occurrenceNo="1"))
    assert "DUPLICATE_TASK_KEY" in rep.contract_codes()
    rep = V(lambda p: p.update(executionMode="FULL_EXECUTION"))
    assert rep.contract_codes() == {"UNSUPPORTED_CAPABILITY"}
    assert rep.to_dict()["issues"][0]["contractCode"] == "UNSUPPORTED_CAPABILITY"


# ---- 第二次跨語言修正（385adde 28 §11） ----

@pytest.mark.parametrize("fn", [
    lambda p: p["ruleset"].update(status="DRAFT"),
    lambda p: p["ruleset"].update(status="approved"),          # 必須精確
    lambda p: p["calendar"].update(status="DRAFT"),
    lambda p: p["calendar"].update(status="UNKNOWN_STATE"),
    lambda p: p["policies"]["travel"].update(approvalStatus="REVOKED"),
    lambda p: p["offerings"][0]["source"].update(approvalStatus="PENDING"),
])
def test_source_unapproved_is_data_incomplete(fn):
    rep = V(fn)
    assert rep.status is ValidationStatus.DATA_INCOMPLETE
    assert "SOURCE_UNAPPROVED" in rep.contract_codes()


def test_approved_label_is_wire_acceptance_not_trust():
    rep = V(lambda p: p["policies"]["travel"].update(approvalStatus="APPROVED"))
    assert rep.status is ValidationStatus.VALID
    assert rep.envelope.trusted is False and rep.to_dict()["snapshotTrusted"] is False


def test_scenario_id_omitted_or_null():
    rep = V(lambda p: p.pop("scenarioId"))
    assert rep.status is ValidationStatus.VALID and rep.envelope.payload.scenario_id is None
    assert V(lambda p: p.update(scenarioId=None)).status is ValidationStatus.VALID
    rep = V(lambda p: p.update(scenarioId="   "))
    assert rep.status is ValidationStatus.INPUT_INVALID and "VALUE_INVALID" in rep.contract_codes()


def test_cross_visit_precedence_rejected_like_java():
    def fn(p):
        v2 = dict(p["visits"][0], visitId="4", subjectRef="SYN-SUBJECT-2")
        p["visits"].append(v2)
        t = by_id(p["tasks"], "taskId", "41")
        t["visitId"] = "4"
        for c in p["candidates"]:
            if c["taskId"] == "41":
                c["visitId"] = "4"
    rep = V(fn)
    assert "CONSTRAINT_CROSS_VISIT" in rep.codes() and "PARENT_MISMATCH" in rep.contract_codes()


@pytest.mark.parametrize("field", ["direction", "aggregation"])
def test_objective_policy_unsupported_capability(field):
    rep = V(lambda p: p["objective"].update({field: "LEXICOGRAPHIC"}))
    assert rep.failure_code is FailureCode.UNSUPPORTED_CAPABILITY


def test_unknown_task_status_is_unsupported_capability():
    rep = V(lambda p: p["tasks"][0].update(status="PAUSED"))
    assert rep.contract_codes() >= {"UNSUPPORTED_CAPABILITY"}

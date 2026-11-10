"""v0.2 Domain（型別層通過後才建立）。

- 所有 ID／revision 保持原字串，不轉整數、不由 Python 產生。
- Task 以 Java 提供的 taskId 為身分；occurrenceNo 獨立保存，同 exam 多次是不同 Task。
- required 與 selectionDecision 分開；Candidate 保留各自的 offering／station／location。
- trusted 永遠為 False：Python 只能驗內容一致，不能宣告 Snapshot 可信。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Mapping

from .timebase import Timestamp, parse_timestamp


@dataclass(frozen=True)
class SourceRef:
    reference: str
    revision: str
    content_hash: str
    generation: str
    approval_status: str      # 僅資料；不構成授權


@dataclass(frozen=True)
class DemandSource(SourceRef):
    catalog_hash: str = ""
    policy_ref: str = ""
    policy_hash: str = ""


@dataclass(frozen=True)
class TimeAxis:
    unit: str
    tick_sec: int
    epoch: Timestamp
    horizon_sec: int
    timezone_region: str


@dataclass(frozen=True)
class Session:
    session_id: str
    ruleset_id: str
    mode: str
    status: str
    starts_at: Timestamp
    ends_at: Timestamp
    row_version: str
    state_rev: str
    active_cal_rev: str


@dataclass(frozen=True)
class Ruleset:
    ruleset_id: str
    version_code: str
    status: str
    row_version: str
    source: SourceRef


@dataclass(frozen=True)
class Calendar:
    session_id: str
    ruleset_id: str
    cal_rev: str
    row_version: str
    status: str
    source: SourceRef


@dataclass(frozen=True)
class Observation:
    location_id: str
    at_sec: int
    source: SourceRef


@dataclass(frozen=True)
class Visit:
    session_id: str
    ruleset_id: str
    visit_id: str
    subject_ref: str
    occurrence_no: str
    status: str
    flow_mode: str
    mobility_profile: str
    row_version: str
    release_sec: int | None     # null = 無比 0 更晚的 Visit 下界
    due_sec: int | None         # null = 無比 horizon 更早的 Visit 上界
    initial_observation: Observation
    demand_source: DemandSource


@dataclass(frozen=True)
class Exam:
    exam_def_id: str
    ruleset_id: str
    exam_code: str
    kind: str
    flow_role: str
    fasting_mode: str
    min_fast_sec: int | None


@dataclass(frozen=True)
class Task:
    session_id: str
    ruleset_id: str
    task_id: str
    visit_id: str
    exam_def_id: str
    occurrence_no: str
    variant_code: str
    required: bool
    selection_decision: str
    selection_evidence_ref: str | None
    status: str
    source_kind: str
    row_version: str
    earliest_start_sec: int | None
    latest_end_sec: int | None
    completed_sec: int | None

    @property
    def selected(self) -> bool:
        return self.selection_decision == "SELECTED"

    @property
    def natural_key(self) -> tuple[str, str, str]:
        return (self.visit_id, self.exam_def_id, self.occurrence_no)


@dataclass(frozen=True)
class Location:
    location_id: str
    ruleset_id: str


@dataclass(frozen=True)
class Station:
    checkpoint_id: str
    ruleset_id: str
    location_id: str
    source: SourceRef


@dataclass(frozen=True)
class Offering:
    offering_id: str
    ruleset_id: str
    exam_def_id: str
    checkpoint_id: str
    duration_sec: int
    resource_demand: int
    source_minutes: int | None
    source: SourceRef


@dataclass(frozen=True)
class CapacityWindow:
    session_id: str
    ruleset_id: str
    cp_window_id: str
    cal_rev: str
    checkpoint_id: str
    start_sec: int
    end_sec: int
    capacity: int
    source: SourceRef


@dataclass(frozen=True)
class EffectiveWindow:
    offering_id: str
    window_no: str
    start_sec: int
    end_sec: int
    source_window_refs: tuple[str, ...]


@dataclass(frozen=True)
class TravelEdge:
    travel_id: str
    from_location_id: str
    to_location_id: str
    mobility_profile: str
    selected_sec: int
    min_sec: int
    max_sec: int
    source: SourceRef

    @property
    def key(self) -> tuple[str, str, str]:
        return (self.from_location_id, self.to_location_id, self.mobility_profile)


@dataclass(frozen=True)
class Constraint:
    constraint_id: str
    type: str
    strength: str
    from_task_id: str
    to_task_id: str
    from_anchor: str
    to_anchor: str
    min_lag_sec: int
    max_lag_sec: int | None
    source: SourceRef


@dataclass(frozen=True)
class SoftPreference:
    preference_id: str
    type: str
    task_ids: tuple[str, ...]
    target_sec: int
    source: SourceRef


@dataclass(frozen=True)
class ObjectiveComponent:
    component_id: str
    unit: str
    weight: int               # wire 為整數字串；保留精確整數


@dataclass(frozen=True)
class Objective:
    policy_ref: str
    direction: str
    aggregation: str
    components: tuple[ObjectiveComponent, ...]


@dataclass(frozen=True)
class SolverLimits:
    wall_time_sec: int
    num_workers: int
    random_seed: int
    max_deterministic_time: str | None   # 十進位字串原樣保留


@dataclass(frozen=True)
class Run:
    session_id: str
    ruleset_id: str
    run_id: str
    parent_run_id: str | None
    required_capabilities: tuple[str, ...]
    solver_limits: SolverLimits


@dataclass(frozen=True)
class Candidate:
    session_id: str
    ruleset_id: str
    candidate_id: str
    run_id: str
    task_id: str
    visit_id: str
    exam_def_id: str
    offering_id: str
    checkpoint_id: str
    location_id: str
    window_no: str
    earliest_sec: int
    latest_end_sec: int
    duration_sec: int
    resource_demand: int


@dataclass(frozen=True)
class Payload:
    data_class: str
    scenario_id: str | None
    captured_at: Timestamp
    time: TimeAxis
    session: Session
    ruleset: Ruleset
    calendar: Calendar
    revision_vector: Mapping[str, str]
    policies: Mapping[str, SourceRef]
    visits: tuple[Visit, ...]
    exams: tuple[Exam, ...]
    tasks: tuple[Task, ...]
    locations: tuple[Location, ...]
    stations: tuple[Station, ...]
    offerings: tuple[Offering, ...]
    capacity_windows: tuple[CapacityWindow, ...]
    effective_windows: tuple[EffectiveWindow, ...]
    travel_edges: tuple[TravelEdge, ...]
    constraints: tuple[Constraint, ...]
    soft_preferences: tuple[SoftPreference, ...]
    objective: Objective
    locks: tuple[Any, ...]
    initial_observations_complete: bool
    execution_mode: str
    run: Run
    candidates: tuple[Candidate, ...]

    def selected_tasks(self) -> list[Task]:
        return [t for t in self.tasks if t.selected]

    def candidates_of(self, task_id: str) -> list[Candidate]:
        return [c for c in self.candidates if c.task_id == task_id]


@dataclass(frozen=True)
class Envelope:
    contract_version: str
    hash_profile: str
    correlation_id: str
    snapshot_id: str
    snapshot_hash: str
    input_hash: str
    payload: Payload
    raw: Mapping[str, Any] = field(repr=False, compare=False, default_factory=dict)
    trusted: bool = False     # 永遠 False；可信性只能由 Java 的非 wire evidence 判定


# --------------------------------------------------------------------------- 建構

def _src(d: Mapping[str, Any]) -> SourceRef:
    return SourceRef(d["reference"], d["revision"], d["contentHash"], d["generation"], d["approvalStatus"])


def _dsrc(d: Mapping[str, Any]) -> DemandSource:
    return DemandSource(d["reference"], d["revision"], d["contentHash"], d["generation"],
                        d["approvalStatus"], d["catalogHash"], d["policyRef"], d["policyHash"])


def build_envelope(obj: Mapping[str, Any]) -> Envelope:
    """前提：wire.check_envelope(obj) 沒有任何問題。"""
    p = obj["payload"]
    t = p["time"]
    s = p["session"]
    rs = p["ruleset"]
    ca = p["calendar"]
    run = p["run"]
    lim = run["solverLimits"]
    payload = Payload(
        data_class=p["dataClass"],
        scenario_id=p.get("scenarioId"),      # 省略與 null 在 domain 皆為 None；Hash 仍依原 JSON 區分
        captured_at=parse_timestamp(p["capturedAt"]),
        time=TimeAxis(t["unit"], t["tickSec"], parse_timestamp(t["epochAt"]), t["horizonSec"], t["timezoneRegion"]),
        session=Session(s["sessionId"], s["rulesetId"], s["mode"], s["status"], parse_timestamp(s["startsAt"]),
                        parse_timestamp(s["endsAt"]), s["rowVersion"], s["stateRev"], s["activeCalRev"]),
        ruleset=Ruleset(rs["rulesetId"], rs["versionCode"], rs["status"], rs["rowVersion"], _src(rs["source"])),
        calendar=Calendar(ca["sessionId"], ca["rulesetId"], ca["calRev"], ca["rowVersion"], ca["status"],
                          _src(ca["source"])),
        revision_vector=dict(p["revisionVector"]),
        policies={k: _src(v) for k, v in p["policies"].items()},
        visits=tuple(Visit(v["sessionId"], v["rulesetId"], v["visitId"], v["subjectRef"], v["occurrenceNo"],
                           v["status"], v["flowMode"], v["mobilityProfile"], v["rowVersion"], v["releaseSec"],
                           v["dueSec"],
                           Observation(v["initialObservation"]["locationId"], v["initialObservation"]["atSec"],
                                       _src(v["initialObservation"]["source"])),
                           _dsrc(v["demandSource"])) for v in p["visits"]),
        exams=tuple(Exam(e["examDefId"], e["rulesetId"], e["examCode"], e["kind"], e["flowRole"],
                         e["fastingMode"], e["minFastSec"]) for e in p["exams"]),
        tasks=tuple(Task(x["sessionId"], x["rulesetId"], x["taskId"], x["visitId"], x["examDefId"],
                         x["occurrenceNo"], x["variantCode"], x["required"], x["selectionDecision"],
                         x["selectionEvidenceRef"], x["status"], x["sourceKind"], x["rowVersion"],
                         x["earliestStartSec"], x["latestEndSec"], x["completedSec"]) for x in p["tasks"]),
        locations=tuple(Location(x["locationId"], x["rulesetId"]) for x in p["locations"]),
        stations=tuple(Station(x["checkpointId"], x["rulesetId"], x["locationId"], _src(x["source"]))
                       for x in p["stations"]),
        offerings=tuple(Offering(x["offeringId"], x["rulesetId"], x["examDefId"], x["checkpointId"],
                                 x["durationSec"], x["resourceDemand"], x["sourceMinutes"], _src(x["source"]))
                        for x in p["offerings"]),
        capacity_windows=tuple(CapacityWindow(x["sessionId"], x["rulesetId"], x["cpWindowId"], x["calRev"],
                                              x["checkpointId"], x["startSec"], x["endSec"], x["capacity"],
                                              _src(x["source"])) for x in p["capacityWindows"]),
        effective_windows=tuple(EffectiveWindow(x["offeringId"], x["windowNo"], x["startSec"], x["endSec"],
                                                tuple(x["sourceWindowRefs"])) for x in p["effectiveOfferWindows"]),
        travel_edges=tuple(TravelEdge(x["travelId"], x["fromLocationId"], x["toLocationId"], x["mobilityProfile"],
                                      x["selectedSec"], x["minSec"], x["maxSec"], _src(x["source"]))
                           for x in p["travelEdges"]),
        constraints=tuple(Constraint(x["constraintId"], x["type"], x["strength"], x["fromTaskId"], x["toTaskId"],
                                     x["fromAnchor"], x["toAnchor"], x["minLagSec"], x["maxLagSec"],
                                     _src(x["source"])) for x in p["constraints"]),
        soft_preferences=tuple(SoftPreference(x["preferenceId"], x["type"], tuple(x["taskIds"]), x["targetSec"],
                                              _src(x["source"])) for x in p["softPreferences"]),
        objective=Objective(p["objective"]["policyRef"], p["objective"]["direction"],
                            p["objective"]["aggregation"],
                            tuple(ObjectiveComponent(c["componentId"], c["unit"], int(c["weight"]))
                                  for c in p["objective"]["components"])),
        locks=tuple(p["locks"]),
        initial_observations_complete=p["initialObservationsComplete"],
        execution_mode=p["executionMode"],
        run=Run(run["sessionId"], run["rulesetId"], run["runId"], run["parentRunId"],
                tuple(run["requiredCapabilities"]),
                SolverLimits(lim["wallTimeSec"], lim["numWorkers"], lim["randomSeed"], lim["maxDeterministicTime"])),
        candidates=tuple(Candidate(c["sessionId"], c["rulesetId"], c["candidateId"], c["runId"], c["taskId"],
                                   c["visitId"], c["examDefId"], c["offeringId"], c["checkpointId"], c["locationId"],
                                   c["windowNo"], c["earliestSec"], c["latestEndSec"], c["durationSec"],
                                   c["resourceDemand"]) for c in p["candidates"]),
    )
    return Envelope(obj["contractVersion"], obj["hashProfile"], obj["correlationId"], obj["snapshotId"],
                    obj["snapshotHash"], obj["inputHash"], payload, raw=obj)

"""v0.2 結構與語意驗證（28 §2–§7；第一階段，不含求解）。

流程：loads_strict → check_envelope（型別層）→ build_envelope → 語意檢查（本檔）。
任何一層有 INPUT_INVALID 即不往下判定可求解；VALID 只代表可以進入下一階段，
不代表 Snapshot 可信、已核定或可發布（Envelope.trusted 永遠 False）。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Iterable

from . import canonical
from .canonical import CanonicalError
from .domain import Envelope, Payload, build_envelope
from .issues import Category, FailureCode, Issue, ValidationStatus, incomplete, infeasible, invalid, warning
from .timebase import TimeError, check_offset_matches_region
from .wire import WireError, check_envelope, loads_strict

KNOWN_CAPABILITIES = (
    "SECONDS", "OCCURRENCE", "CROSS_LOCATION_CANDIDATES", "PRECEDENCE", "CAPACITY_WINDOWS",
    "UNSELECTED_OPTIONAL_EXCLUSION",
)
SUPPORTED_EXECUTION_MODES = ("INITIAL_PENDING_ONLY",)
SUPPORTED_CONSTRAINTS = {("PRECEDENCE", "HARD")}
SUPPORTED_SOFT_TYPES = ("END_BY",)
ACCEPTED_APPROVAL_STATUS = ("APPROVED", "SYNTHETIC_TEST_ONLY")   # 僅 dataClass=SYNTHETIC 的 wire 接受條件
OBJECTIVE_OVERFLOW_LIMIT = 2 ** 62     # 暫定：目標加權總和的保守上限


@dataclass
class ValidationReport:
    issues: list[Issue] = field(default_factory=list)
    envelope: Envelope | None = None
    computed: dict[str, str] = field(default_factory=dict)

    @property
    def status(self) -> ValidationStatus:
        if any(i.category is Category.INPUT_INVALID for i in self.issues):
            return ValidationStatus.INPUT_INVALID
        if any(i.category is Category.DATA_INCOMPLETE for i in self.issues):
            return ValidationStatus.DATA_INCOMPLETE
        if any(i.category is Category.INFEASIBLE for i in self.issues):
            return ValidationStatus.INFEASIBLE_PREPROCESS
        return ValidationStatus.VALID

    @property
    def failure_code(self) -> FailureCode | None:
        for fc in (FailureCode.UNSUPPORTED_CONTRACT, FailureCode.UNSUPPORTED_CAPABILITY):
            if any(i.failure_code is fc for i in self.issues):
                return fc
        return None

    def codes(self) -> set[str]:
        return {i.code for i in self.issues}

    def contract_codes(self, category: Category | None = None) -> set[str]:
        return {i.contract_code for i in self.issues if category is None or i.category is category}

    def to_dict(self) -> dict[str, Any]:
        return {
            "status": self.status.value,
            "failureCode": None if self.failure_code is None else self.failure_code.value,
            "snapshotTrusted": False,
            "computedHashes": dict(self.computed),
            "issues": [i.to_dict() for i in self.issues],
        }


class SyntheticSelectionEvidence:
    """非 wire 的選做核實 port（僅供合成測試）。

    對應 Java SyntheticSelectionEvidence：預設不提供（None）即一律未核實。
    只接受呼叫端明確注入的 taskId → ref 對照；payload 或 manifest 自報的 APPROVED 不構成核實，
    也不會讓 Envelope.trusted 變成 True。
    """

    def __init__(self, verified_refs: dict[str, str]):
        self._refs = dict(verified_refs)

    def verified(self, task_id: str, ref: str) -> bool:
        return self._refs.get(task_id) == ref


def validate_json(data: bytes | str, *, selection_evidence: SyntheticSelectionEvidence | None = None
                  ) -> ValidationReport:
    try:
        obj = loads_strict(data)
    except WireError as exc:
        return ValidationReport([invalid(exc.code, exc.path, str(exc))])
    return validate_object(obj, selection_evidence=selection_evidence)


def validate_object(obj: Any, *, selection_evidence: SyntheticSelectionEvidence | None = None
                    ) -> ValidationReport:
    """28 §11.1 驗證分層：strict parse → schema／profile／time → hash → parent／source／selection／candidate。

    Python 會收集所有問題再依 INPUT_INVALID > DATA_INCOMPLETE > INFEASIBLE 決定狀態；
    共用 fixture 以單一缺陷子案驗 code，不依賴多重錯誤的列舉順序。
    """
    rep = ValidationReport(check_envelope(obj))
    if rep.issues:
        return rep
    env = build_envelope(obj)
    rep.envelope = env
    _Semantic(env, obj, rep, selection_evidence).run()
    return rep


# --------------------------------------------------------------------------- 語意檢查

class _Semantic:
    def __init__(self, env: Envelope, obj: dict, rep: ValidationReport,
                 evidence: "SyntheticSelectionEvidence | None"):
        self.env, self.obj, self.rep = env, obj, rep
        self.evidence = evidence
        self.unestablished_selection: set[int] = set()
        self.p: Payload = env.payload
        self.horizon = self.p.time.horizon_sec

    def add(self, issue: Issue) -> None:
        self.rep.issues.append(issue)

    def run(self) -> None:
        steps = (self.profile, self.time, self.hashes, self.uniqueness, self.parents, self.revisions,
                 self.references, self.sources, self.selection, self.bounds, self.capacity, self.effective_windows,
                 self.travel, self.constraints, self.soft_and_objective, self.candidates)
        for step in steps:
            step()

    # ---- profile／capability ----
    def profile(self) -> None:
        p = self.p
        if p.data_class != "SYNTHETIC":
            self.add(invalid("NON_SYNTHETIC_DATA_REJECTED", "$.payload.dataClass",
                             "Python 原型只接受 SYNTHETIC；不處理正式資料"))
        if p.execution_mode not in SUPPORTED_EXECUTION_MODES:
            self.add(invalid("EXECUTION_MODE_UNSUPPORTED", "$.payload.executionMode",
                             "本版只支援 INITIAL_PENDING_ONLY", FailureCode.UNSUPPORTED_CAPABILITY))
        if p.locks:
            self.add(invalid("LOCKS_UNSUPPORTED", "$.payload.locks",
                             "INITIAL_PENDING_ONLY 不接受非空 locks", FailureCode.UNSUPPORTED_CAPABILITY))
        if p.initial_observations_complete is not True:
            self.add(incomplete("INITIAL_OBSERVATIONS_INCOMPLETE", "$.payload.initialObservationsComplete",
                                "初始觀察未完整，不能走 INITIAL_PENDING_ONLY"))
        seen: set[str] = set()
        for i, cap in enumerate(p.run.required_capabilities):
            path = f"$.payload.run.requiredCapabilities[{i}]"
            if cap in seen:
                self.add(invalid("DUPLICATE_CAPABILITY", path, "capability 重複"))
            seen.add(cap)
            if cap not in KNOWN_CAPABILITIES:
                self.add(invalid("CAPABILITY_UNSUPPORTED", path, "未知或不支援的 capability",
                                 FailureCode.UNSUPPORTED_CAPABILITY))
        for i, t in enumerate(p.tasks):
            path = f"$.payload.tasks[{i}]"
            if t.status != "PENDING":
                self.add(invalid("TASK_STATUS_UNSUPPORTED", f"{path}.status",
                                 "INITIAL_PENDING_ONLY 只接受 PENDING；不得當作可重排",
                                 FailureCode.UNSUPPORTED_CAPABILITY))
            if t.completed_sec is not None:
                self.add(invalid("COMPLETED_SEC_NOT_ALLOWED", f"{path}.completedSec",
                                 "PENDING task 不得帶完成時間"))

    # ---- 三層 Hash ----
    def hashes(self) -> None:
        payload = self.obj["payload"]
        try:
            snap = canonical.snapshot_hash(payload)
            env_for_input = dict(self.obj)
            env_for_input["snapshotHash"] = self.env.snapshot_hash
            inp = canonical.input_hash(env_for_input)
            base = canonical.base_revision_hash(payload["revisionVector"])
        except CanonicalError as exc:
            self.add(invalid(exc.code, "$", str(exc)))
            return
        self.rep.computed = {"snapshotHash": snap, "inputHash": inp, "baseRevisionHash": base}
        if snap != self.env.snapshot_hash:
            self.add(invalid("SNAPSHOT_HASH_MISMATCH", "$.snapshotHash", "snapshotHash 與 facts 重算值不符"))
        if inp != self.env.input_hash:
            self.add(invalid("INPUT_HASH_MISMATCH", "$.inputHash", "inputHash 與完整輸入重算值不符"))

    # ---- 時間軸 ----
    def time(self) -> None:
        t, s = self.p.time, self.p.session
        if t.unit != "SECOND":
            self.add(invalid("TIME_UNIT_UNSUPPORTED", "$.payload.time.unit", "只支援 SECOND"))
        if t.tick_sec != 1:
            self.add(invalid("TICK_UNSUPPORTED", "$.payload.time.tickSec", "只支援 tickSec=1"))
        if t.epoch.instant_us != s.starts_at.instant_us:
            self.add(invalid("EPOCH_NOT_SESSION_START", "$.payload.time.epochAt",
                             "epochAt 必須與 session.startsAt 為同一 Instant"))
        for path, ts in (("$.payload.time.epochAt", t.epoch), ("$.payload.session.startsAt", s.starts_at),
                         ("$.payload.session.endsAt", s.ends_at)):
            try:
                check_offset_matches_region(t.timezone_region, ts)
            except TimeError as exc:
                self.add(invalid(exc.code, path, str(exc)))
        try:
            span = s.starts_at.seconds_until(s.ends_at)
        except TimeError as exc:
            self.add(invalid(exc.code, "$.payload.session.endsAt", str(exc)))
            return
        if span <= 0:
            self.add(invalid("SESSION_WINDOW_INVALID", "$.payload.session", "endsAt 必須晚於 startsAt"))
        elif span != t.horizon_sec:
            self.add(invalid("HORIZON_MISMATCH", "$.payload.time.horizonSec",
                             "horizonSec 必須等於 endsAt − startsAt 的精確秒數"))

    # ---- 唯一性 ----
    def uniqueness(self) -> None:
        p = self.p

        def uniq(items: Iterable, key, path: str, code: str = "DUPLICATE_ID") -> None:
            seen: set = set()
            for i, x in enumerate(items):
                k = key(x)
                if k in seen:
                    self.add(invalid(code, f"{path}[{i}]", "識別重複"))
                seen.add(k)

        uniq(p.visits, lambda v: v.visit_id, "$.payload.visits")
        uniq(p.exams, lambda e: e.exam_def_id, "$.payload.exams")
        uniq(p.tasks, lambda t: t.task_id, "$.payload.tasks")
        uniq(p.tasks, lambda t: t.natural_key, "$.payload.tasks", "DUPLICATE_NATURAL_KEY")
        uniq(p.locations, lambda x: x.location_id, "$.payload.locations")
        uniq(p.stations, lambda x: x.checkpoint_id, "$.payload.stations")
        uniq(p.offerings, lambda x: x.offering_id, "$.payload.offerings")
        uniq(p.capacity_windows, lambda x: x.cp_window_id, "$.payload.capacityWindows")
        uniq(p.effective_windows, lambda x: (x.offering_id, x.window_no), "$.payload.effectiveOfferWindows")
        uniq(p.travel_edges, lambda x: x.travel_id, "$.payload.travelEdges")
        uniq(p.travel_edges, lambda x: x.key, "$.payload.travelEdges", "TRAVEL_EDGE_CONFLICT")
        uniq(p.constraints, lambda x: x.constraint_id, "$.payload.constraints")
        uniq(p.soft_preferences, lambda x: x.preference_id, "$.payload.softPreferences")
        uniq(p.candidates, lambda x: x.candidate_id, "$.payload.candidates")
        uniq(p.candidates, lambda x: (x.task_id, x.offering_id, x.window_no), "$.payload.candidates",
             "DUPLICATE_CANDIDATE")
        uniq(p.objective.components, lambda x: x.component_id, "$.payload.objective.components")
        # 28 §3.3：初版每 run 每 subjectRef 最多一個 Visit（不論 task 是否選中）
        uniq(p.visits, lambda v: v.subject_ref, "$.payload.visits", "MULTIPLE_VISITS_PER_SUBJECT")

    # ---- session／ruleset／run 父子一致 ----
    def parents(self) -> None:
        p = self.p
        sid, rid = p.session.session_id, p.session.ruleset_id
        if p.ruleset.ruleset_id != rid:
            self.add(invalid("PARENT_MISMATCH", "$.payload.ruleset.rulesetId", "ruleset 與 session 不符"))
        rows: list[tuple[str, Any]] = [("$.payload.calendar", p.calendar), ("$.payload.run", p.run)]
        rows += [(f"$.payload.visits[{i}]", x) for i, x in enumerate(p.visits)]
        rows += [(f"$.payload.tasks[{i}]", x) for i, x in enumerate(p.tasks)]
        rows += [(f"$.payload.capacityWindows[{i}]", x) for i, x in enumerate(p.capacity_windows)]
        rows += [(f"$.payload.candidates[{i}]", x) for i, x in enumerate(p.candidates)]
        for path, x in rows:
            if x.session_id != sid:
                self.add(invalid("PARENT_MISMATCH", f"{path}.sessionId", "sessionId 與 session 不符"))
            if x.ruleset_id != rid:
                self.add(invalid("PARENT_MISMATCH", f"{path}.rulesetId", "rulesetId 與 session 不符"))
        for name, items in (("exams", p.exams), ("locations", p.locations), ("stations", p.stations),
                            ("offerings", p.offerings)):
            for i, x in enumerate(items):
                if x.ruleset_id != rid:
                    self.add(invalid("PARENT_MISMATCH", f"$.payload.{name}[{i}].rulesetId", "rulesetId 不符"))
        for i, c in enumerate(p.candidates):
            if c.run_id != p.run.run_id:
                self.add(invalid("PARENT_MISMATCH", f"$.payload.candidates[{i}].runId", "candidate 不屬於本 run"))
        if p.run.parent_run_id is not None and p.run.parent_run_id == p.run.run_id:
            self.add(invalid("PARENT_RUN_SELF", "$.payload.run.parentRunId", "parentRunId 不能等於 runId"))
        if p.calendar.cal_rev != p.session.active_cal_rev:
            self.add(invalid("CALENDAR_REVISION_MISMATCH", "$.payload.calendar.calRev",
                             "calendar.calRev 必須等於 session.activeCalRev"))
        for i, w in enumerate(p.capacity_windows):
            if w.cal_rev != p.calendar.cal_rev:
                self.add(invalid("CALENDAR_REVISION_MISMATCH", f"$.payload.capacityWindows[{i}].calRev",
                                 "capacity window 不屬於 active calendar"))

    def revisions(self) -> None:
        p, rv = self.p, self.p.revision_vector
        expected = {
            "sessionRowVersion": p.session.row_version,
            "stateRev": p.session.state_rev,
            "rulesetRowVersion": p.ruleset.row_version,
            "calendarRev": p.calendar.cal_rev,
            "calendarRowVersion": p.calendar.row_version,
        }
        for k, v in expected.items():
            if rv.get(k) != v:
                self.add(invalid("REVISION_VECTOR_MISMATCH", f"$.payload.revisionVector.{k}",
                                 "revisionVector 與對應實體版本不一致"))

    # ---- 來源狀態（28 §11.1）：只是合成 wire 的接受條件，不是可信核定 ----
    def sources(self) -> None:
        p = self.p
        if p.ruleset.status != "APPROVED":
            self.add(incomplete("SOURCE_UNAPPROVED", "$.payload.ruleset.status", "Ruleset.status 必須精確為 APPROVED"))
        if p.calendar.status != "PUBLISHED":
            self.add(incomplete("SOURCE_UNAPPROVED", "$.payload.calendar.status",
                                "Calendar.status 必須精確為 PUBLISHED"))

        def walk(node: Any, path: str) -> None:
            if isinstance(node, dict):
                if "approvalStatus" in node and node["approvalStatus"] not in ACCEPTED_APPROVAL_STATUS:
                    self.add(incomplete("SOURCE_UNAPPROVED", f"{path}.approvalStatus",
                                        "approvalStatus 只接受 APPROVED 或 SYNTHETIC_TEST_ONLY"))
                for k, x in node.items():
                    walk(x, f"{path}.{k}")
            elif isinstance(node, list):
                for i, x in enumerate(node):
                    walk(x, f"{path}[{i}]")
        walk(self.obj["payload"], "$.payload")

    # ---- 參照完整性 ----
    def references(self) -> None:
        p = self.p
        visits = {v.visit_id for v in p.visits}
        exams = {e.exam_def_id for e in p.exams}
        locs = {x.location_id for x in p.locations}
        stations = {s.checkpoint_id: s for s in p.stations}
        cpw = {w.cp_window_id: w for w in p.capacity_windows}
        offerings = {o.offering_id: o for o in p.offerings}
        for i, v in enumerate(p.visits):
            if v.initial_observation.location_id not in locs:
                self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.visits[{i}].initialObservation.locationId",
                                 "未定義的 location"))
        for i, t in enumerate(p.tasks):
            if t.visit_id not in visits:
                self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.tasks[{i}].visitId", "未定義的 visit"))
            if t.exam_def_id not in exams:
                self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.tasks[{i}].examDefId", "未定義的 exam"))
        for i, s in enumerate(p.stations):
            if s.location_id not in locs:
                self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.stations[{i}].locationId", "未定義的 location"))
        for i, o in enumerate(p.offerings):
            if o.exam_def_id not in exams:
                self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.offerings[{i}].examDefId", "未定義的 exam"))
            if o.checkpoint_id not in stations:
                self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.offerings[{i}].checkpointId", "未定義的 station"))
            if o.source_minutes is not None and o.duration_sec != o.source_minutes * 60:
                self.add(invalid("DURATION_SOURCE_MISMATCH", f"$.payload.offerings[{i}].durationSec",
                                 "sourceMinutes 存在時 durationSec 必須精確等於 sourceMinutes×60"))
        for i, w in enumerate(p.capacity_windows):
            if w.checkpoint_id not in stations:
                self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.capacityWindows[{i}].checkpointId",
                                 "未定義的 station"))
        for i, w in enumerate(p.effective_windows):
            o = offerings.get(w.offering_id)
            if o is None:
                self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.effectiveOfferWindows[{i}].offeringId",
                                 "未定義的 offering"))
                continue
            if not w.source_window_refs:
                self.add(incomplete("EFFECTIVE_WINDOW_SOURCE_MISSING",
                                    f"$.payload.effectiveOfferWindows[{i}].sourceWindowRefs", "缺少來源 window"))
            for j, ref in enumerate(w.source_window_refs):
                src = cpw.get(ref)
                if src is None or src.checkpoint_id != o.checkpoint_id:
                    self.add(invalid("REFERENCE_UNKNOWN",
                                     f"$.payload.effectiveOfferWindows[{i}].sourceWindowRefs[{j}]",
                                     "來源 capacity window 不存在或不屬於該 offering 的 station"))
        for i, e in enumerate(p.travel_edges):
            for k, lid in (("fromLocationId", e.from_location_id), ("toLocationId", e.to_location_id)):
                if lid not in locs:
                    self.add(invalid("REFERENCE_UNKNOWN", f"$.payload.travelEdges[{i}].{k}", "未定義的 location"))

    # ---- required／selection ----
    def selection(self) -> None:
        p = self.p
        port = self.evidence
        for i, t in enumerate(p.tasks):
            path = f"$.payload.tasks[{i}]"
            n_cand = len(p.candidates_of(t.task_id))
            if t.required and t.selection_decision != "SELECTED":
                self.add(invalid("REQUIRED_NOT_SELECTED", f"{path}.selectionDecision",
                                 "required=true 必須為 SELECTED"))
            if not t.required and t.selected:
                if t.selection_evidence_ref is None:
                    self.unestablished_selection.add(i)
                    self.add(incomplete("SELECTION_EVIDENCE_MISSING", f"{path}.selectionEvidenceRef",
                                        "選做項目 SELECTED 必須有 selectionEvidenceRef"))
                elif port is None or not port.verified(t.task_id, t.selection_evidence_ref):
                    # wire 上有 ref 不代表可信；必須由非 wire 的可信 port 核實（預設不可用）
                    self.unestablished_selection.add(i)
                    self.add(incomplete("SELECTION_EVIDENCE_UNVERIFIED", f"{path}.selectionEvidenceRef",
                                        "selectionEvidenceRef 未經可信來源核實"))
            if not t.selected and n_cand:
                self.add(invalid("CANDIDATE_FOR_UNSELECTED_TASK", f"{path}",
                                 "UNDECIDED／EXCLUDED 的 task 不得有 candidate"))
        if not p.selected_tasks():
            self.add(incomplete("EMPTY_SELECTED_TASKS", "$.payload.tasks", "沒有任何選中的 task"))

    # ---- 時間界線（28 §3.2） ----
    def bounds(self) -> None:
        p, hz = self.p, self.horizon

        def rng(v: int | None, path: str) -> None:
            if v is not None and not 0 <= v <= hz:
                self.add(invalid("OFFSET_OUT_OF_HORIZON", path, "必須在 0..horizonSec"))

        for i, v in enumerate(p.visits):
            path = f"$.payload.visits[{i}]"
            rng(v.release_sec, f"{path}.releaseSec")
            rng(v.due_sec, f"{path}.dueSec")
            rng(v.initial_observation.at_sec, f"{path}.initialObservation.atSec")
            if v.release_sec is not None and v.due_sec is not None and v.release_sec > v.due_sec:
                self.add(invalid("INTERVAL_INVALID", path, "releaseSec 不可大於 dueSec"))
        for i, t in enumerate(p.tasks):
            path = f"$.payload.tasks[{i}]"
            rng(t.earliest_start_sec, f"{path}.earliestStartSec")
            rng(t.latest_end_sec, f"{path}.latestEndSec")
            if (t.earliest_start_sec is not None and t.latest_end_sec is not None
                    and t.earliest_start_sec > t.latest_end_sec):
                self.add(invalid("INTERVAL_INVALID", path, "earliestStartSec 不可大於 latestEndSec"))
        for name, items, s_attr, e_attr in (
                ("capacityWindows", p.capacity_windows, "start_sec", "end_sec"),
                ("effectiveOfferWindows", p.effective_windows, "start_sec", "end_sec"),
                ("candidates", p.candidates, "earliest_sec", "latest_end_sec")):
            for i, x in enumerate(items):
                s, e = getattr(x, s_attr), getattr(x, e_attr)
                path = f"$.payload.{name}[{i}]"
                rng(s, path)
                rng(e, path)
                if s >= e:
                    self.add(invalid("INTERVAL_INVALID", path, "開始必須小於結束（半開區間、正長度）"))
        for i, sp in enumerate(p.soft_preferences):
            rng(sp.target_sec, f"$.payload.softPreferences[{i}].targetSec")

    # ---- 容量時段 ----
    def capacity(self) -> None:
        by_station: dict[str, list] = {}
        for i, w in enumerate(self.p.capacity_windows):
            by_station.setdefault(w.checkpoint_id, []).append((w.start_sec, w.end_sec, i))
        for station, ws in by_station.items():
            ws.sort()
            for (s1, e1, _), (s2, e2, j) in zip(ws, ws[1:]):
                if s2 < e1:
                    self.add(invalid("CAPACITY_WINDOW_OVERLAP", f"$.payload.capacityWindows[{j}]",
                                     "同站 capacity window 不可重疊（相鄰合法）"))

    def effective_windows(self) -> None:
        p = self.p
        offerings = {o.offering_id: o for o in p.offerings}
        cap_by_station: dict[str, list[tuple[int, int]]] = {}
        for w in p.capacity_windows:
            cap_by_station.setdefault(w.checkpoint_id, []).append((w.start_sec, w.end_sec))
        by_offering: dict[str, list] = {}
        for i, w in enumerate(p.effective_windows):
            by_offering.setdefault(w.offering_id, []).append((w.start_sec, w.end_sec, i))
            o = offerings.get(w.offering_id)
            if o is not None and not _covered(w.start_sec, w.end_sec, cap_by_station.get(o.checkpoint_id, [])):
                self.add(invalid("EFFECTIVE_WINDOW_OUTSIDE_CAPACITY", f"$.payload.effectiveOfferWindows[{i}]",
                                 "有效時窗必須完整落在該 station 的 capacity window 內，不可跨 gap"))
        for off, ws in by_offering.items():
            ws.sort()
            for (s1, e1, _), (s2, e2, j) in zip(ws, ws[1:]):
                if s2 < e1:
                    self.add(invalid("EFFECTIVE_WINDOW_OVERLAP", f"$.payload.effectiveOfferWindows[{j}]",
                                     "同 offering 的有效時窗不可重疊"))
                elif s2 == e1:
                    self.add(invalid("EFFECTIVE_WINDOW_NOT_MERGED", f"$.payload.effectiveOfferWindows[{j}]",
                                     "同 offering 相鄰且無 gap 的有效時窗必須先合併"))

    # ---- 移動時間（28 §4.1） ----
    def travel(self) -> None:
        p = self.p
        for i, e in enumerate(p.travel_edges):
            if not e.min_sec <= e.selected_sec <= e.max_sec:
                self.add(invalid("TRAVEL_SELECTION_OUT_OF_RANGE", f"$.payload.travelEdges[{i}]",
                                 "selectedSec 必須在 minSec..maxSec 內"))
        edges = {e.key for e in p.travel_edges}
        missing: set[tuple[str, str, str]] = set()
        for v in p.visits:
            m = v.mobility_profile
            sel = [t for t in p.tasks if t.visit_id == v.visit_id and t.selected]
            locs_of = {t.task_id: {c.location_id for c in p.candidates_of(t.task_id)} for t in sel}
            init = v.initial_observation.location_id
            for t in sel:
                for loc in locs_of[t.task_id]:
                    if (init, loc, m) not in edges:
                        missing.add((init, loc, m))
            for a in sel:
                for b in sel:
                    if a.task_id == b.task_id:
                        continue
                    for la in locs_of[a.task_id]:
                        for lb in locs_of[b.task_id]:
                            if (la, lb, m) not in edges:
                                missing.add((la, lb, m))
        for a, b, m in sorted(missing):
            self.add(incomplete("TRAVEL_EDGE_MISSING", "$.payload.travelEdges",
                                f"缺少有向移動邊 {a}→{b}（mobility {m}）；不推反向、不補 0"))

    # ---- HARD 限制 ----
    def constraints(self) -> None:
        tasks = {t.task_id: t for t in self.p.tasks}
        for i, c in enumerate(self.p.constraints):
            path = f"$.payload.constraints[{i}]"
            if (c.type, c.strength) not in SUPPORTED_CONSTRAINTS:
                self.add(invalid("CONSTRAINT_UNSUPPORTED", path, "不支援的 HARD 限制類型；不得忽略後繼續",
                                 FailureCode.UNSUPPORTED_CAPABILITY))
                continue
            for k, tid in (("fromTaskId", c.from_task_id), ("toTaskId", c.to_task_id)):
                t = tasks.get(tid)
                if t is None:
                    self.add(invalid("REFERENCE_UNKNOWN", f"{path}.{k}", "未定義的 task"))
                elif not t.selected:
                    self.add(invalid("CONSTRAINT_ON_UNSELECTED_TASK", f"{path}.{k}",
                                     "HARD 限制引用未選中的 task；語意未定義"))
            a, b = tasks.get(c.from_task_id), tasks.get(c.to_task_id)
            if a is not None and b is not None and a.visit_id != b.visit_id:
                self.add(invalid("CONSTRAINT_CROSS_VISIT", path, "PRECEDENCE 的兩個 task 必須屬於同一 Visit"))
            if c.from_task_id == c.to_task_id:
                self.add(invalid("CONSTRAINT_SELF_REFERENCE", path, "from 與 to 不可為同一 task"))
            if c.max_lag_sec is not None and c.max_lag_sec < c.min_lag_sec:
                self.add(invalid("LAG_RANGE_INVALID", path, "maxLagSec 不可小於 minLagSec"))

    # ---- SOFT 與目標 ----
    def soft_and_objective(self) -> None:
        p = self.p
        tasks = {t.task_id: t for t in p.tasks}
        prefs = {sp.preference_id for sp in p.soft_preferences}
        for i, sp in enumerate(p.soft_preferences):
            path = f"$.payload.softPreferences[{i}]"
            if sp.type not in SUPPORTED_SOFT_TYPES:
                self.add(invalid("SOFT_PREFERENCE_UNSUPPORTED", f"{path}.type", "不支援的 SOFT 類型",
                                 FailureCode.UNSUPPORTED_CAPABILITY))
            if not sp.task_ids:
                self.add(invalid("SOFT_PREFERENCE_EMPTY", f"{path}.taskIds", "taskIds 不可為空"))
            for j, tid in enumerate(sp.task_ids):
                if tid not in tasks:
                    self.add(invalid("REFERENCE_UNKNOWN", f"{path}.taskIds[{j}]", "未定義的 task"))
        if p.objective.direction != "MINIMIZE" or p.objective.aggregation != "WEIGHTED_SUM":
            self.add(invalid("OBJECTIVE_POLICY_UNSUPPORTED", "$.payload.objective",
                             "本版只支援 MINIMIZE + WEIGHTED_SUM", FailureCode.UNSUPPORTED_CAPABILITY))
        weight_sum = 0
        used_prefs: set[str] = set()
        for i, comp in enumerate(p.objective.components):
            path = f"$.payload.objective.components[{i}]"
            cid = comp.component_id
            weight_sum += comp.weight
            if cid == "MAKESPAN":
                continue
            if cid.startswith("END_BY:") and cid[len("END_BY:"):] in prefs:
                used_prefs.add(cid[len("END_BY:"):])
                continue
            self.add(invalid("OBJECTIVE_COMPONENT_UNSUPPORTED", f"{path}.componentId",
                             "未知或未定義的目標分量", FailureCode.UNSUPPORTED_CAPABILITY))
        for sp in p.soft_preferences:
            if sp.preference_id not in used_prefs:
                self.add(warning("SOFT_PREFERENCE_UNWEIGHTED", "$.payload.objective.components",
                                 "SOFT 偏好沒有對應目標分量；零權重是否可忽略尚待核定"))
        terms = max(1, len(p.selected_tasks()))
        if weight_sum * self.horizon * terms > OBJECTIVE_OVERFLOW_LIMIT:
            self.add(invalid("OBJECTIVE_OVERFLOW_RISK", "$.payload.objective",
                             "權重×時間×task 數超過整數安全上限"))

    # ---- candidate 一致性與完整性（28 §3.2、§4） ----
    def candidates(self) -> None:
        p, hz = self.p, self.horizon
        tasks = {t.task_id: t for t in p.tasks}
        visits = {v.visit_id: v for v in p.visits}
        offerings = {o.offering_id: o for o in p.offerings}
        stations = {s.checkpoint_id: s for s in p.stations}
        windows = {(w.offering_id, w.window_no): w for w in p.effective_windows}
        for i, c in enumerate(p.candidates):
            path = f"$.payload.candidates[{i}]"
            t, o = tasks.get(c.task_id), offerings.get(c.offering_id)
            w = windows.get((c.offering_id, c.window_no))
            if t is None or o is None or w is None:
                self.add(invalid("REFERENCE_UNKNOWN", path, "candidate 的 task／offering／window 不存在"))
                continue
            v = visits.get(t.visit_id)
            st = stations.get(o.checkpoint_id)
            if c.visit_id != t.visit_id:
                self.add(invalid("PARENT_MISMATCH", f"{path}.visitId", "candidate.visitId 與 task 不符"))
            if c.exam_def_id != t.exam_def_id or o.exam_def_id != t.exam_def_id:
                self.add(invalid("PARENT_MISMATCH", f"{path}.examDefId", "candidate／offering 與 task 的 exam 不符"))
            if c.checkpoint_id != o.checkpoint_id:
                self.add(invalid("PARENT_MISMATCH", f"{path}.checkpointId", "checkpoint 不屬於該 offering"))
            if st is not None and c.location_id != st.location_id:
                self.add(invalid("PARENT_MISMATCH", f"{path}.locationId", "location 不屬於該 station"))
            if c.duration_sec != o.duration_sec:
                self.add(invalid("CANDIDATE_DURATION_MISMATCH", f"{path}.durationSec", "必須等於 offering.durationSec"))
            if c.resource_demand != o.resource_demand:
                self.add(invalid("CANDIDATE_DEMAND_MISMATCH", f"{path}.resourceDemand",
                                 "必須等於 offering.resourceDemand"))
            if v is None:
                continue
            lo, hi = _source_bounds(v, t, w, hz)
            # 28 §11.1：candidate 必須精確等於不含 candidate 自身的交集；擴大或縮小都拒絕
            if c.earliest_sec != lo or c.latest_end_sec != hi:
                self.add(invalid("CANDIDATE_BOUNDS_NOT_INTERSECTION", path,
                                 "candidate 界線必須精確等於 Visit／Task／horizon／有效時窗的交集"))
            elif lo > hi or c.duration_sec > hi - lo:
                self.add(invalid("CANDIDATE_EMPTY_INTERVAL", path,
                                 "交集放不下 durationSec 的 candidate 不應產生"))
        # 選中 task 的 candidate 缺漏分類（28 §11.1；與 Java SchedulerCandidateAvailability 同一充分條件）
        by_exam: dict[str, list] = {}
        for o in p.offerings:
            by_exam.setdefault(o.exam_def_id, []).append(o)
        for idx, t in enumerate(p.tasks):
            if not t.selected or idx in self.unestablished_selection:
                # 選做 SELECTED 尚未成立（缺 ref 或未經可信 port 核實）時，候選集合無從判斷
                continue
            v = visits.get(t.visit_id)
            if v is None:
                continue
            path = f"$.payload.tasks[{idx}]"
            have = {(c.offering_id, c.window_no) for c in p.candidates_of(t.task_id)}
            lo0, hi0 = _visit_task_bounds(v, t, hz)
            fits: list[tuple[str, str]] = []
            offers = by_exam.get(t.exam_def_id, [])
            complete = bool(offers)
            for o in offers:
                ws = [w for w in p.effective_windows if w.offering_id == o.offering_id]
                if not ws:
                    complete = False          # 缺有效窗／排除證據：不得推定此 offering 無解
                for w in ws:
                    lo, hi = max(lo0, w.start_sec), min(hi0, w.end_sec)
                    if lo <= hi and o.duration_sec <= hi - lo:
                        fits.append((o.offering_id, w.window_no))
            if not have:
                if lo0 >= hi0 or (complete and not fits):
                    self.add(infeasible("HARD_WINDOW_EMPTY", path,
                                        "明列的 HARD 界線已證明沒有任何候選可容納 duration；前處理無解（solver 未執行）"))
                else:
                    self.add(incomplete("CANDIDATE_MISSING", path,
                                        "選中 task 缺 candidate，且不能由明列事實證明無解"))
            elif any(k not in have for k in fits):
                # Python 比 Java 嚴格：Java 只檢查 task 至少有一個 candidate
                self.add(incomplete("CANDIDATE_MISSING", path,
                                    "仍有可容納 duration 的 offering／window 沒有 candidate"))


def _visit_task_bounds(v, t, horizon: int) -> tuple[int, int]:
    lo = max(0, *(x for x in (v.release_sec, t.earliest_start_sec) if x is not None))
    hi = min(horizon, *(x for x in (v.due_sec, t.latest_end_sec) if x is not None))
    return lo, hi


def _source_bounds(v, t, w, horizon: int) -> tuple[int, int]:
    """28 §3.2：不含 candidate 自身的 L／U。"""
    lo = max(0, w.start_sec, *(x for x in (v.release_sec, t.earliest_start_sec) if x is not None))
    hi = min(horizon, w.end_sec, *(x for x in (v.due_sec, t.latest_end_sec) if x is not None))
    return lo, hi


def _covered(start: int, end: int, windows: list[tuple[int, int]]) -> bool:
    """[start,end) 是否被相鄰或重疊的 windows 連續覆蓋（不可跨 gap）。"""
    cur = start
    for s, e in sorted(windows):
        if s > cur:
            break
        if e > cur:
            cur = e
        if cur >= end:
            return True
    return cur >= end

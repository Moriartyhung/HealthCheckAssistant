"""求解前的輸入驗證。

- INPUT_INVALID：格式錯誤、重複或互相衝突的資料，或本原型不支援的輸入。
- DATA_INCOMPLETE：缺少求解必要的資料（結束時間、容量、位置、移動時間、首末需求、權重…）。
  有任何 DATA_INCOMPLETE 時不呼叫求解器，也不以預設值補齊。
- WARNING：不阻擋求解，但需要人看見（例如未建模的空腹偏好）。

站點層級缺件（時間、容量、位置）只在該類檢查被某位受檢者需要時才阻擋，
其餘列為 WARNING，避免「不相關的缺件」擋住整個情境。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from .domain import (
    DATA_CLASS_SYNTHETIC, EXAM_KINDS, FLOW_ROLES, OBJECTIVE_POLICY_PROTOTYPE,
    SCHEMA_VERSION_INPUT, SOFT_RULE_KINDS, SYNTHETIC_ID_PREFIX, VARIANTS,
    Checkpoint, Demand, ExamDef, Issue, IssueCategory, ObjectiveWeights, Patient,
    Problem, ResultStatus, Session, SoftRule, SolverParams, Task, Travel,
    canonical_hash, is_hhmm, parse_hhmm, task_id_of,
)

INV = IssueCategory.INPUT_INVALID
INC = IssueCategory.DATA_INCOMPLETE
WARN = IssueCategory.WARNING


@dataclass
class ValidationReport:
    issues: list[Issue] = field(default_factory=list)
    problem: Problem | None = None

    @property
    def status(self) -> ResultStatus | None:
        """None 表示可以求解。"""
        if any(i.category is INV for i in self.issues):
            return ResultStatus.INPUT_INVALID
        if any(i.category is INC for i in self.issues):
            return ResultStatus.DATA_INCOMPLETE
        return None

    @property
    def ok(self) -> bool:
        return self.status is None

    def add(self, code: str, cat: IssueCategory, path: str, msg: str) -> None:
        self.issues.append(Issue(code, cat, path, msg))

    def codes(self) -> set[str]:
        return {i.code for i in self.issues}


def _is_int(v: Any) -> bool:
    return isinstance(v, int) and not isinstance(v, bool)


def _list(raw: dict, key: str, rep: ValidationReport) -> list:
    v = raw.get(key)
    if v is None:
        return []
    if not isinstance(v, list):
        rep.add("TYPE_INVALID", INV, key, f"{key} 必須是陣列")
        return []
    return v


def validate_input(raw: Any) -> ValidationReport:
    rep = ValidationReport()
    if not isinstance(raw, dict):
        rep.add("TYPE_INVALID", INV, "$", "輸入必須是 JSON 物件")
        return rep

    # ---- 版本與資料類別 ----
    if raw.get("schemaVersion") != SCHEMA_VERSION_INPUT:
        rep.add("SCHEMA_VERSION_UNSUPPORTED", INV, "schemaVersion",
                f"只支援 {SCHEMA_VERSION_INPUT}，實際 {raw.get('schemaVersion')!r}")
    if raw.get("dataClass") != DATA_CLASS_SYNTHETIC:
        rep.add("NON_SYNTHETIC_DATA_REJECTED", INV, "dataClass",
                "本原型只接受 dataClass=SYNTHETIC；不得輸入真實病患或正式營運資料")
    scenario_id = raw.get("scenarioId") or "UNNAMED"

    # ---- 場次 ----
    session = _validate_session(raw.get("session"), rep)

    # ---- 檢查定義 ----
    exam_defs: dict[str, ExamDef] = {}
    for i, e in enumerate(_list(raw, "examDefs", rep)):
        path = f"examDefs[{i}]"
        if not isinstance(e, dict) or not isinstance(e.get("examCode"), str) or not e["examCode"]:
            rep.add("EXAM_CODE_MISSING", INV, path, "examCode 必填")
            continue
        code = e["examCode"]
        if code in exam_defs:
            rep.add("DUPLICATE_EXAM_CODE", INV, path, f"examCode 重複：{code}")
            continue
        kind = e.get("kind", "EXAM")
        role = e.get("flowRole", "NORMAL")
        if kind not in EXAM_KINDS:
            rep.add("EXAM_KIND_INVALID", INV, f"{path}.kind", f"不支援的 kind：{kind!r}")
        if role not in FLOW_ROLES:
            rep.add("FLOW_ROLE_INVALID", INV, f"{path}.flowRole", f"不支援的 flowRole：{role!r}")
            continue
        fv = e.get("fastingVariant")
        if fv is not None and fv not in VARIANTS:
            rep.add("VARIANT_INVALID", INV, f"{path}.fastingVariant", f"不支援的 variant：{fv!r}")
        exam_defs[code] = ExamDef(code, str(e.get("name", code)), kind, role,
                                  bool(e.get("fastingPreferred", False)), fv)
    firsts = [c for c, d in exam_defs.items() if d.flow_role == "FIRST"]
    lasts = [c for c, d in exam_defs.items() if d.flow_role == "LAST"]
    if not firsts:
        rep.add("FIRST_EXAM_UNDEFINED", INC, "examDefs", "缺少 flowRole=FIRST（櫃檯）定義")
    if not lasts:
        rep.add("LAST_EXAM_UNDEFINED", INC, "examDefs", "缺少 flowRole=LAST（後櫃檯）定義")
    if len(firsts) > 1:
        rep.add("MULTIPLE_FIRST_EXAMS", INV, "examDefs", f"FIRST 只能一類：{firsts}")
    if len(lasts) > 1:
        rep.add("MULTIPLE_LAST_EXAMS", INV, "examDefs", f"LAST 只能一類：{lasts}")

    # ---- 受檢者與需求（先讀，才能判斷哪些站點缺件會阻擋） ----
    patients, demanded = _validate_patients(raw, rep, exam_defs, session, firsts, lasts)

    # ---- 站點 ----
    checkpoints: dict[str, Checkpoint] = {}
    cps_by_exam: dict[str, list[Checkpoint]] = {}
    seen_cp: set[str] = set()
    for i, c in enumerate(_list(raw, "checkpoints", rep)):
        path = f"checkpoints[{i}]"
        if not isinstance(c, dict) or not isinstance(c.get("checkpointCode"), str) or not c["checkpointCode"]:
            rep.add("CHECKPOINT_CODE_MISSING", INV, path, "checkpointCode 必填")
            continue
        code = c["checkpointCode"]
        if code in seen_cp:
            rep.add("DUPLICATE_CHECKPOINT_CODE", INV, path, f"checkpointCode 重複：{code}")
            continue
        seen_cp.add(code)
        exam = c.get("examCode")
        if exam not in exam_defs:
            rep.add("CHECKPOINT_EXAM_UNKNOWN", INV, f"{path}.examCode", f"未定義的 examCode：{exam!r}")
            continue
        needed = exam in demanded
        miss_cat = INC if needed else WARN
        dur, cap, loc = c.get("durationMin"), c.get("capacity"), c.get("locationCode")
        bad = False
        if dur is None:
            rep.add("DURATION_MISSING", miss_cat, f"{path}.durationMin", f"站點 {code} 缺少預估分鐘")
            bad = True
        elif not _is_int(dur) or dur <= 0:
            rep.add("DURATION_INVALID", INV, f"{path}.durationMin", f"站點 {code} 分鐘必須是正整數")
            bad = True
        if cap is None:
            rep.add("CAPACITY_MISSING", miss_cat, f"{path}.capacity",
                    f"站點 {code} 缺少容量；不得以 1 代替未知容量")
            bad = True
        elif not _is_int(cap) or cap < 1:
            rep.add("CAPACITY_INVALID", INV, f"{path}.capacity", f"站點 {code} 容量必須是 ≥1 整數")
            bad = True
        if loc is None:
            rep.add("LOCATION_MISSING", miss_cat, f"{path}.locationCode",
                    f"站點 {code} 位置未知（例如 PET），無法計算移動時間")
            bad = True
        elif not isinstance(loc, str) or not loc:
            rep.add("LOCATION_INVALID", INV, f"{path}.locationCode", "locationCode 必須是字串")
            bad = True
        if bad:
            cps_by_exam.setdefault(exam, [])  # 記錄存在但不可用
            continue
        cp = Checkpoint(code, str(c.get("name", code)), exam, dur, cap, loc, c.get("sourceLine"))
        checkpoints[code] = cp
        cps_by_exam.setdefault(exam, []).append(cp)

    for exam in sorted(demanded):
        if exam not in exam_defs:
            continue
        usable = cps_by_exam.get(exam, [])
        if not usable:
            rep.add("NO_USABLE_CHECKPOINT", INC, "checkpoints",
                    f"受檢者需要 {exam}，但沒有資料完整的候選站點")
            continue
        locs = {c.location_code for c in usable}
        if len(locs) > 1:
            rep.add("EXAM_LOCATION_NOT_UNIQUE", INV, "checkpoints",
                    f"{exam} 的候選站點位於不同位置 {sorted(locs)}；本原型尚不支援")

    # ---- 移動時間 ----
    travel = _validate_travel(raw.get("travel"), rep)

    # ---- 軟性規則 ----
    soft_rules = _validate_soft_rules(raw, rep, exam_defs)

    # ---- 目標函數 ----
    objective = _validate_objective(raw.get("objective"), rep, soft_rules)

    # ---- 求解參數 ----
    solver = _validate_solver(raw.get("solver"), rep)

    if rep.status is not None or session is None or travel is None or objective is None:
        return rep

    # ---- 建立 task 並檢查需要的移動邊 ----
    tasks: list[Task] = []
    for p in patients:
        for d in p.demands:
            ed = exam_defs[d.exam_code]
            cands = tuple(sorted(cps_by_exam[d.exam_code], key=lambda c: c.checkpoint_code))
            fasting = ed.fasting_preferred and (ed.fasting_variant is None or ed.fasting_variant == d.variant)
            tasks.append(Task(task_id_of(p.patient_id, d.exam_code), p.patient_id, d.exam_code,
                              d.variant, ed.flow_role, cands[0].location_code, cands, fasting))
    missing_edges: set[tuple[str, str]] = set()
    for p in patients:
        locs = sorted({t.location_code for t in tasks if t.patient_id == p.patient_id})
        for a in locs:
            for b in locs:
                if a != b and (a, b) not in travel.edges:
                    missing_edges.add((a, b))
    for a, b in sorted(missing_edges):
        rep.add("TRAVEL_EDGE_MISSING", INC, "travel.edges",
                f"缺少 {a} → {b} 的有向移動時間；不自動推對稱或零秒")
    for p in patients:
        arr = session.offset_of(p.arrival_local)
        need = sum(t.min_duration for t in tasks if t.patient_id == p.patient_id)
        if arr + need > session.horizon_min:
            rep.add("PATIENT_TIME_INSUFFICIENT", WARN, f"patients[{p.patient_id}]",
                    f"{p.patient_id} 到達後剩餘時間少於檢查總時間，預期無解")
    if rep.status is not None:
        return rep

    rep.problem = Problem(
        scenario_id=str(scenario_id),
        input_hash=canonical_hash(raw),
        session=session,
        exam_defs=exam_defs,
        checkpoints=checkpoints,
        travel=travel,
        soft_rules=soft_rules,
        patients=tuple(patients),
        tasks=tuple(tasks),
        objective=objective,
        solver=solver,
    )
    return rep


def _validate_session(s: Any, rep: ValidationReport) -> Session | None:
    if not isinstance(s, dict):
        rep.add("SESSION_MISSING", INC, "session", "缺少場次資料")
        return None
    ok = True
    for key, code in (("startLocal", "SESSION_START_MISSING"), ("endLocal", "SESSION_END_MISSING")):
        v = s.get(key)
        if v is None:
            rep.add(code, INC, f"session.{key}", f"缺少 {key}；不得以 16:00／17:00 等值自行補上")
            ok = False
        elif not is_hhmm(v):
            rep.add("TIME_FORMAT_INVALID", INV, f"session.{key}", f"時間格式必須為 HH:MM：{v!r}")
            ok = False
    if not s.get("timezone"):
        rep.add("SESSION_TIMEZONE_MISSING", INC, "session.timezone", "缺少時區")
        ok = False
    if not ok:
        return None
    if parse_hhmm(s["endLocal"]) <= parse_hhmm(s["startLocal"]):
        rep.add("SESSION_WINDOW_INVALID", INV, "session", "endLocal 必須晚於 startLocal")
        return None
    return Session(str(s.get("sessionId", "SYN-SESSION")), s.get("date"), s["timezone"],
                   s["startLocal"], s["endLocal"])


def _validate_patients(raw, rep, exam_defs, session, firsts, lasts):
    patients: list[Patient] = []
    demanded: set[str] = set()
    seen: set[str] = set()
    plist = _list(raw, "patients", rep)
    if not plist:
        rep.add("PATIENTS_MISSING", INC, "patients", "沒有受檢者需求")
    for i, p in enumerate(plist):
        path = f"patients[{i}]"
        if not isinstance(p, dict) or not isinstance(p.get("patientId"), str) or not p["patientId"]:
            rep.add("PATIENT_ID_MISSING", INV, path, "patientId 必填")
            continue
        pid = p["patientId"]
        if not pid.startswith(SYNTHETIC_ID_PREFIX):
            rep.add("NON_SYNTHETIC_PATIENT_ID", INV, f"{path}.patientId",
                    f"合成受檢者 ID 必須以 {SYNTHETIC_ID_PREFIX} 開頭：{pid!r}")
            continue
        if pid in seen:
            rep.add("DUPLICATE_PATIENT_ID", INV, f"{path}.patientId", f"patientId 重複：{pid}")
            continue
        seen.add(pid)
        arr = p.get("arrivalLocal")
        arr_ok = True
        if arr is None:
            rep.add("ARRIVAL_MISSING", INC, f"{path}.arrivalLocal", f"{pid} 缺少到達時間")
            arr_ok = False
        elif not is_hhmm(arr):
            rep.add("TIME_FORMAT_INVALID", INV, f"{path}.arrivalLocal", f"時間格式必須為 HH:MM：{arr!r}")
            arr_ok = False
        elif session is not None:
            off = session.offset_of(arr)
            if off < 0 or off >= session.horizon_min:
                rep.add("ARRIVAL_OUTSIDE_SESSION", INV, f"{path}.arrivalLocal",
                        f"{pid} 到達時間 {arr} 不在場次 {session.start_local}–{session.end_local} 內")
                arr_ok = False
        dlist = p.get("demands")
        if not isinstance(dlist, list) or not dlist:
            rep.add("DEMANDS_MISSING", INC, f"{path}.demands", f"{pid} 沒有檢查需求")
            continue
        demands: list[Demand] = []
        codes: set[str] = set()
        bad = False
        for j, d in enumerate(dlist):
            dpath = f"{path}.demands[{j}]"
            code = d.get("examCode") if isinstance(d, dict) else None
            if code not in exam_defs:
                rep.add("DEMAND_EXAM_UNKNOWN", INV, dpath, f"未定義的 examCode：{code!r}")
                bad = True
                continue
            if code in codes:
                rep.add("DUPLICATE_DEMAND", INV, dpath, f"{pid} 重複需求 {code}（本原型每類只支援一次）")
                bad = True
                continue
            variant = d.get("variant", "UNKNOWN")
            if variant not in VARIANTS:
                rep.add("VARIANT_INVALID", INV, f"{dpath}.variant", f"不支援的 variant：{variant!r}")
                bad = True
                continue
            if d.get("required", True) is not True:
                rep.add("OPTIONAL_DEMAND_UNSUPPORTED", INV, f"{dpath}.required",
                        "本原型只排 required=true 的需求")
                bad = True
                continue
            codes.add(code)
            demands.append(Demand(code, variant))
        for role_codes, label in ((firsts, "FIRST"), (lasts, "LAST")):
            if len(role_codes) == 1 and role_codes[0] not in codes and not bad:
                rep.add("FIRST_LAST_DEMAND_MISSING", INC, f"{path}.demands",
                        f"{pid} 缺少 {label} 需求 {role_codes[0]}；首末補齊政策未核定，不自動補")
                bad = True
        demanded.update(codes)
        if not bad and arr_ok:
            patients.append(Patient(pid, arr, tuple(demands)))
    return patients, demanded


def _validate_travel(t: Any, rep: ValidationReport) -> Travel | None:
    if not isinstance(t, dict):
        rep.add("TRAVEL_MISSING", INC, "travel", "缺少移動時間資料")
        return None
    same = t.get("sameLocationMin")
    ok = True
    if same is None:
        rep.add("TRAVEL_SAME_LOCATION_MISSING", INC, "travel.sameLocationMin", "缺少同位置移動時間")
        ok = False
    elif not _is_int(same) or same < 0:
        rep.add("TRAVEL_MINUTES_INVALID", INV, "travel.sameLocationMin", "必須是 ≥0 整數")
        ok = False
    edges: dict[tuple[str, str], int] = {}
    elist = t.get("edges", [])
    if not isinstance(elist, list):
        rep.add("TYPE_INVALID", INV, "travel.edges", "edges 必須是陣列")
        return None
    for i, e in enumerate(elist):
        path = f"travel.edges[{i}]"
        if not isinstance(e, dict):
            rep.add("TYPE_INVALID", INV, path, "edge 必須是物件")
            ok = False
            continue
        a, b, m = e.get("fromLocation"), e.get("toLocation"), e.get("minutes")
        if not isinstance(a, str) or not isinstance(b, str) or not a or not b:
            rep.add("TRAVEL_LOCATION_MISSING", INV, path, "fromLocation／toLocation 必填（HINT 不可當 EDGE）")
            ok = False
            continue
        if a == b:
            rep.add("TRAVEL_SELF_EDGE", INV, path, "同位置請用 sameLocationMin")
            ok = False
            continue
        if not _is_int(m) or m < 0:
            rep.add("TRAVEL_MINUTES_INVALID", INV, path, "minutes 必須是 ≥0 整數")
            ok = False
            continue
        if (a, b) in edges:
            if edges[(a, b)] != m:
                rep.add("TRAVEL_EDGE_CONFLICT", INV, path, f"{a}→{b} 有衝突的分鐘數 {edges[(a, b)]} 與 {m}")
                ok = False
            else:
                rep.add("DUPLICATE_TRAVEL_EDGE", WARN, path, f"{a}→{b} 重複但數值相同")
            continue
        edges[(a, b)] = m
    if not ok:
        return None
    return Travel(same, edges)


def _validate_soft_rules(raw, rep, exam_defs) -> tuple[SoftRule, ...]:
    rules: list[SoftRule] = []
    seen: set[str] = set()
    for i, r in enumerate(_list(raw, "softRules", rep)):
        path = f"softRules[{i}]"
        if not isinstance(r, dict) or not r.get("ruleCode"):
            rep.add("SOFT_RULE_CODE_MISSING", INV, path, "ruleCode 必填")
            continue
        code = r["ruleCode"]
        if code in seen:
            rep.add("DUPLICATE_SOFT_RULE", INV, path, f"ruleCode 重複：{code}")
            continue
        seen.add(code)
        if r.get("strength", "SOFT") != "SOFT":
            rep.add("SOFT_RULE_STRENGTH_INVALID", INV, f"{path}.strength",
                    "老師的建議只能是 SOFT，不得升級為 HARD")
            continue
        kind = r.get("kind")
        if kind not in SOFT_RULE_KINDS:
            rep.add("SOFT_RULE_KIND_INVALID", INV, f"{path}.kind", f"不支援的 kind：{kind!r}")
            continue
        exams = tuple(r.get("examCodes") or ())
        unknown = [e for e in exams if e not in exam_defs]
        if unknown:
            rep.add("SOFT_RULE_EXAM_UNKNOWN", INV, f"{path}.examCodes", f"未定義的 examCode：{unknown}")
            continue
        lt, loc = r.get("localTime"), r.get("locationCode")
        if kind == "LOCAL_END_PREF":
            if not is_hhmm(lt):
                rep.add("SOFT_RULE_TIME_INVALID", INV, f"{path}.localTime", "LOCAL_END_PREF 需要 HH:MM")
                continue
            if not exams and not loc:
                rep.add("SOFT_RULE_SCOPE_MISSING", INV, path, "需指定 examCodes 或 locationCode")
                continue
        else:
            rep.add("SOFT_RULE_NOT_MODELED", WARN, path,
                    f"{code}（{kind}）只保留資料，第一階段不放入目標函數；不推測實際進食時間")
        rules.append(SoftRule(code, kind, lt, loc, exams))
    return tuple(rules)


def _validate_objective(o: Any, rep: ValidationReport, rules: tuple[SoftRule, ...]) -> ObjectiveWeights | None:
    if not isinstance(o, dict):
        rep.add("OBJECTIVE_MISSING", INC, "objective", "缺少目標函數設定")
        return None
    if o.get("policy") != OBJECTIVE_POLICY_PROTOTYPE:
        rep.add("OBJECTIVE_POLICY_NOT_APPROVED", INV, "objective.policy",
                f"目前只允許 {OBJECTIVE_POLICY_PROTOTYPE}；沒有正式核定的最佳化政策")
        return None
    w = o.get("weights") or {}
    if not isinstance(w, dict):
        rep.add("TYPE_INVALID", INV, "objective.weights", "weights 必須是物件")
        return None
    vals: dict[str, int] = {}
    ok = True
    for key, default in (("makespan", 1), ("totalFlow", 0), ("waiting", 1)):
        v = w.get(key, default)
        if not _is_int(v) or v < 0:
            rep.add("OBJECTIVE_WEIGHT_INVALID", INV, f"objective.weights.{key}", "權重必須是 ≥0 整數")
            ok = False
        vals[key] = v
    sw = w.get("softRules") or {}
    if not isinstance(sw, dict):
        rep.add("TYPE_INVALID", INV, "objective.weights.softRules", "softRules 必須是物件")
        return None
    soft: dict[str, int] = {}
    for r in rules:
        if not r.modeled:
            continue
        if r.rule_code not in sw:
            rep.add("OBJECTIVE_WEIGHT_MISSING", INC, f"objective.weights.softRules.{r.rule_code}",
                    f"軟性規則 {r.rule_code} 沒有權重；不自行預設")
            ok = False
            continue
        v = sw[r.rule_code]
        if not _is_int(v) or v < 0:
            rep.add("OBJECTIVE_WEIGHT_INVALID", INV, f"objective.weights.softRules.{r.rule_code}",
                    "權重必須是 ≥0 整數")
            ok = False
            continue
        soft[r.rule_code] = v
    known = {r.rule_code for r in rules if r.modeled}
    for k in sw:
        if k not in known:
            rep.add("OBJECTIVE_WEIGHT_UNUSED", WARN, f"objective.weights.softRules.{k}", f"{k} 沒有對應的已建模規則")
    if not ok:
        return None
    return ObjectiveWeights(vals["makespan"], vals["totalFlow"], vals["waiting"], soft)


def _validate_solver(s: Any, rep: ValidationReport) -> SolverParams:
    if s is None:
        return SolverParams()
    if not isinstance(s, dict):
        rep.add("TYPE_INVALID", INV, "solver", "solver 必須是物件")
        return SolverParams()
    t = s.get("maxTimeSec", 10.0)
    n = s.get("numWorkers", 8)
    seed = s.get("randomSeed", 0)
    det = s.get("maxDeterministicTime")
    if not isinstance(t, (int, float)) or isinstance(t, bool) or t <= 0 or t > 600:
        rep.add("SOLVER_TIME_LIMIT_INVALID", INV, "solver.maxTimeSec", "必須是 0 < x ≤ 600 秒")
        t = 10.0
    if not _is_int(n) or n < 1:
        rep.add("SOLVER_WORKERS_INVALID", INV, "solver.numWorkers", "必須是 ≥1 整數")
        n = 1
    if not _is_int(seed) or seed < 0:
        rep.add("SOLVER_SEED_INVALID", INV, "solver.randomSeed", "必須是 ≥0 整數")
        seed = 0
    if det is not None and (not isinstance(det, (int, float)) or isinstance(det, bool) or det <= 0):
        rep.add("SOLVER_DET_TIME_INVALID", INV, "solver.maxDeterministicTime", "必須是正數")
        det = None
    return SolverParams(float(t), n, seed, None if det is None else float(det))

"""實驗性動態重新排程契約 hc-reschedule/0.1-experimental（SYNTHETIC；不是 v0.2 正式契約）。

輸入是兩份文件：
  base     一份**未修改**、可通過 v0.2 驗證的 input（executionMode=INITIAL_PENDING_ONLY、locks=[]），
           描述 currentTime 當下「已套用事件後」的事實：容量時段、offering 時長、有效時窗、candidate
           都由呼叫端（未來是 Java）提供；Python 不自行推導事件。
  overlay  本檔定義的實驗性執行狀態，綁定 base.inputHash：

  {
    "experimentalContract": "hc-reschedule/0.1-experimental",
    "dataClass": "SYNTHETIC",
    "baseInputHash": "<base.inputHash>",
    "currentTimeSec": 1200,
    "taskStates": [
      {"taskId": "10000", "state": "COMPLETED",   "actual":     {"offeringId": "501", "startSec": 0, "endSec": 180}},
      {"taskId": "10001", "state": "IN_PROGRESS", "inProgress": {"offeringId": "502", "startSec": 1100, "expectedEndSec": 1300}},
      {"taskId": "10002", "state": "LOCKED",      "lock":       {"candidateId": "1003", "startSec": 1500, "endSec": 1800}},
      {"taskId": "10003", "state": "PENDING"},
      {"taskId": "10004", "state": "CANCELLED"}
    ],
    "positions": [{"visitId": "2000", "locationId": "102", "atSec": 1300}],
    "baselinePlan": [{"taskId": "10003", "checkpointId": "605", "startSec": 1400}],
    "stabilityWeights": {"timeShiftPerSec": "1", "stationChange": "600", "movedTask": "300"}
  }

欄位名稱沿用 28 §6 後續 execution profile 草案（actualInterval／manualLock／inProgress），但 wire 形狀尚未核定。
本模組只做嚴格結構驗證與一致性檢查；任何缺件一律 DATA_INCOMPLETE，矛盾一律 INPUT_INVALID，
已知事實本身違反 HARD 規則則為 INFEASIBLE（不求解），不靜默修正或剔除。
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any, Mapping

from hc_sched.v02 import canonical

EXPERIMENTAL_CONTRACT = "hc-reschedule/0.1-experimental"
RESULT_CONTRACT = "hc-reschedule-result/0.1-experimental"
STATES = ("COMPLETED", "IN_PROGRESS", "LOCKED", "PENDING", "CANCELLED")
FIXED_STATES = ("COMPLETED", "IN_PROGRESS")           # 已發生的事實
DEFAULT_WEIGHTS = {"timeShiftPerSec": 1, "stationChange": 600, "movedTask": 300}

_ID = re.compile(r"^[1-9][0-9]{0,18}$")
_HEX = re.compile(r"^[0-9a-f]{64}$")
_DEC = re.compile(r"^(0|[1-9][0-9]{0,17})$")


@dataclass
class Issue:
    category: str            # INPUT_INVALID／DATA_INCOMPLETE／INFEASIBLE／UNSUPPORTED
    code: str
    path: str
    message: str = ""

    def to_dict(self) -> dict[str, str]:
        return {"category": self.category, "code": self.code, "path": self.path, "message": self.message}


@dataclass(frozen=True)
class TaskState:
    task_id: str
    state: str
    offering_id: str | None = None        # COMPLETED／IN_PROGRESS
    candidate_id: str | None = None       # LOCKED
    start_sec: int | None = None
    end_sec: int | None = None            # COMPLETED: actual end；IN_PROGRESS: expectedEnd；LOCKED: lock end


@dataclass(frozen=True)
class Position:
    visit_id: str
    location_id: str
    at_sec: int


@dataclass
class Overlay:
    base_input_hash: str
    current_time: int
    states: dict[str, TaskState]
    positions: dict[str, Position]
    baseline: dict[str, tuple[str, int]]                  # taskId -> (checkpointId, startSec)
    weights: dict[str, int]
    raw: Mapping[str, Any] = field(default_factory=dict)

    @property
    def overlay_hash(self) -> str:
        return canonical.sha256_hex(canonical.canonical_bytes(self.raw))

    def in_state(self, *states: str) -> list[TaskState]:
        return [s for s in self.states.values() if s.state in states]


def _int(v: Any) -> bool:
    return type(v) is int and 0 <= v <= 2 ** 53


def parse_overlay(obj: Any) -> tuple[Overlay | None, list[Issue]]:
    """只做結構與型別；與 base 的一致性在 check_consistency。"""
    iss: list[Issue] = []

    def bad(cat, code, path, msg=""):
        iss.append(Issue(cat, code, path, msg))

    def keys(d, path, required, optional=()):
        if not isinstance(d, dict):
            bad("INPUT_INVALID", "TYPE_INVALID", path, "必須是物件")
            return False
        for k in d:
            if k not in required and k not in optional:
                bad("INPUT_INVALID", "UNKNOWN_FIELD", f"{path}.{k}", "實驗契約不允許未知欄位")
        for k in required:
            if k not in d or d[k] is None:
                bad("DATA_INCOMPLETE", "MISSING_FACT", f"{path}.{k}")
        return all(k in d and d[k] is not None for k in required)

    top = ("experimentalContract", "dataClass", "baseInputHash", "currentTimeSec", "taskStates", "positions",
           "baselinePlan", "stabilityWeights")
    if not keys(obj, "$", top):
        return None, iss
    if obj["experimentalContract"] != EXPERIMENTAL_CONTRACT:
        bad("UNSUPPORTED", "UNSUPPORTED_CONTRACT", "$.experimentalContract")
    if obj["dataClass"] != "SYNTHETIC":
        bad("UNSUPPORTED", "SYNTHETIC_ONLY", "$.dataClass", "實驗原型只接受 SYNTHETIC")
    if not (isinstance(obj["baseInputHash"], str) and _HEX.match(obj["baseInputHash"])):
        bad("INPUT_INVALID", "HASH_FORMAT_INVALID", "$.baseInputHash")
    if not _int(obj["currentTimeSec"]):
        bad("INPUT_INVALID", "TYPE_INVALID", "$.currentTimeSec", "必須是非負整數秒")

    states: dict[str, TaskState] = {}
    if not isinstance(obj["taskStates"], list):
        bad("INPUT_INVALID", "TYPE_INVALID", "$.taskStates")
    else:
        for i, s in enumerate(obj["taskStates"]):
            p = f"$.taskStates[{i}]"
            if not isinstance(s, dict) or "state" not in s:
                keys(s, p, ("taskId", "state"))
                continue
            st = s["state"]
            detail = {"COMPLETED": "actual", "IN_PROGRESS": "inProgress", "LOCKED": "lock"}.get(st)
            if st not in STATES:
                bad("INPUT_INVALID", "ENUM_INVALID", f"{p}.state")
                continue
            if not keys(s, p, ("taskId", "state") + ((detail,) if detail else ())):
                continue
            tid = s["taskId"]
            if not (isinstance(tid, str) and _ID.match(tid)):
                bad("INPUT_INVALID", "ID_FORMAT_INVALID", f"{p}.taskId")
                continue
            if tid in states:
                bad("INPUT_INVALID", "DUPLICATE_TASK_STATE", f"{p}.taskId")
                continue
            if detail is None:
                states[tid] = TaskState(tid, st)
                continue
            d = s[detail]
            if st == "COMPLETED":
                req, idk, endk = ("offeringId", "startSec", "endSec"), "offeringId", "endSec"
            elif st == "IN_PROGRESS":
                req, idk, endk = ("offeringId", "startSec", "expectedEndSec"), "offeringId", "expectedEndSec"
            else:
                req, idk, endk = ("candidateId", "startSec", "endSec"), "candidateId", "endSec"
            if not keys(d, f"{p}.{detail}", req):
                continue
            if not (isinstance(d[idk], str) and _ID.match(d[idk])):
                bad("INPUT_INVALID", "ID_FORMAT_INVALID", f"{p}.{detail}.{idk}")
                continue
            if not (_int(d["startSec"]) and _int(d[endk])):
                bad("INPUT_INVALID", "TYPE_INVALID", f"{p}.{detail}", "時間必須是非負整數秒")
                continue
            if d[endk] <= d["startSec"]:
                bad("INPUT_INVALID", "INTERVAL_INVALID", f"{p}.{detail}", "結束必須晚於開始")
                continue
            states[tid] = TaskState(tid, st, d[idk] if st != "LOCKED" else None,
                                    d[idk] if st == "LOCKED" else None, d["startSec"], d[endk])

    positions: dict[str, Position] = {}
    if isinstance(obj["positions"], list):
        for i, x in enumerate(obj["positions"]):
            p = f"$.positions[{i}]"
            if not keys(x, p, ("visitId", "locationId", "atSec")):
                continue
            if not (isinstance(x["visitId"], str) and _ID.match(x["visitId"]) and isinstance(x["locationId"], str)
                    and _ID.match(x["locationId"]) and _int(x["atSec"])):
                bad("INPUT_INVALID", "TYPE_INVALID", p)
                continue
            if x["visitId"] in positions:
                bad("INPUT_INVALID", "DUPLICATE_POSITION", f"{p}.visitId")
                continue
            positions[x["visitId"]] = Position(x["visitId"], x["locationId"], x["atSec"])
    else:
        bad("INPUT_INVALID", "TYPE_INVALID", "$.positions")

    baseline: dict[str, tuple[str, int]] = {}
    if isinstance(obj["baselinePlan"], list):
        for i, x in enumerate(obj["baselinePlan"]):
            p = f"$.baselinePlan[{i}]"
            if not keys(x, p, ("taskId", "checkpointId", "startSec")):
                continue
            if not (isinstance(x["taskId"], str) and _ID.match(x["taskId"]) and isinstance(x["checkpointId"], str)
                    and _ID.match(x["checkpointId"]) and _int(x["startSec"])):
                bad("INPUT_INVALID", "TYPE_INVALID", p)
                continue
            if x["taskId"] in baseline:
                bad("INPUT_INVALID", "DUPLICATE_BASELINE", f"{p}.taskId")
                continue
            baseline[x["taskId"]] = (x["checkpointId"], x["startSec"])
    else:
        bad("INPUT_INVALID", "TYPE_INVALID", "$.baselinePlan")

    weights: dict[str, int] = {}
    if keys(obj["stabilityWeights"], "$.stabilityWeights", tuple(DEFAULT_WEIGHTS)):
        for k in DEFAULT_WEIGHTS:
            v = obj["stabilityWeights"][k]
            if not (isinstance(v, str) and _DEC.match(v)):
                bad("INPUT_INVALID", "DECIMAL_FORMAT_INVALID", f"$.stabilityWeights.{k}", "必須是非負整數字串")
            else:
                weights[k] = int(v)

    if iss:
        return None, iss
    return Overlay(obj["baseInputHash"], obj["currentTimeSec"], states, positions, baseline, weights, obj), iss


def check_consistency(env, ov: Overlay) -> list[Issue]:
    """overlay 與 base 的一致性。回傳的 INFEASIBLE 只代表「已知事實本身違反 HARD」，不呼叫求解器。"""
    p = env.payload
    iss: list[Issue] = []
    add = lambda cat, code, path, msg="": iss.append(Issue(cat, code, path, msg))  # noqa: E731
    t = ov.current_time
    if ov.base_input_hash != env.input_hash:
        add("INPUT_INVALID", "BASE_BINDING_MISMATCH", "$.baseInputHash", "overlay 必須綁定同一份 base input")
    if t > p.time.horizon_sec:
        add("INPUT_INVALID", "OFFSET_OUT_OF_HORIZON", "$.currentTimeSec")
    tasks = {x.task_id: x for x in p.tasks}
    selected = {x.task_id for x in p.selected_tasks()}
    offerings = {o.offering_id: o for o in p.offerings}
    cands = {c.candidate_id: c for c in p.candidates}
    stations = {s.checkpoint_id: s for s in p.stations}
    locations = {loc.location_id for loc in p.locations}
    visits = {v.visit_id: v for v in p.visits}
    for tid in sorted(set(ov.states) - selected):
        add("INPUT_INVALID", "STATE_FOR_UNSELECTED_TASK", f"$.taskStates[{tid}]", "只有 SELECTED task 有執行狀態")
    for tid in sorted(selected - set(ov.states)):
        add("DATA_INCOMPLETE", "TASK_STATE_MISSING", f"$.taskStates[{tid}]", "每個 SELECTED task 必須明確給狀態")
    for s in ov.states.values():
        if s.task_id not in selected:
            continue
        task = tasks[s.task_id]
        path = f"$.taskStates[{s.task_id}]"
        if s.state in FIXED_STATES:
            o = offerings.get(s.offering_id)
            if o is None or o.exam_def_id != task.exam_def_id:
                add("INPUT_INVALID", "OFFERING_MISMATCH", path, "offering 必須屬於該 task 的檢查")
                continue
        if s.state == "COMPLETED" and s.end_sec > t:
            add("INPUT_INVALID", "COMPLETED_IN_FUTURE", path, "COMPLETED 的結束時間不得晚於 currentTime")
        if s.state == "IN_PROGRESS" and not (s.start_sec <= t < s.end_sec):
            add("INPUT_INVALID", "IN_PROGRESS_NOT_CURRENT", path, "IN_PROGRESS 必須 startSec ≤ currentTime < expectedEndSec")
        if s.state in FIXED_STATES and s.end_sec > p.time.horizon_sec:
            add("INPUT_INVALID", "OFFSET_OUT_OF_HORIZON", path)
        if s.state == "LOCKED":
            c = cands.get(s.candidate_id)
            if c is None or c.task_id != s.task_id:
                add("INPUT_INVALID", "LOCK_CANDIDATE_MISMATCH", path, "鎖定的 candidate 必須屬於該 task")
                continue
            if s.start_sec < t:
                add("INPUT_INVALID", "LOCK_IN_PAST", path, "尚未開始的鎖定不得早於 currentTime；已開始者應為 IN_PROGRESS")
            if s.end_sec - s.start_sec != c.duration_sec or s.start_sec < c.earliest_sec or s.end_sec > c.latest_end_sec:
                add("INPUT_INVALID", "LOCK_OUTSIDE_CANDIDATE", path, "鎖定區間必須是該 candidate 時長並落在其界線內")
    # 每個 Visit：最多一個 IN_PROGRESS；歷史不重疊；目前位置
    by_visit: dict[str, list[TaskState]] = {}
    for s in ov.states.values():
        if s.task_id in selected:
            by_visit.setdefault(tasks[s.task_id].visit_id, []).append(s)
    for vid, sts in sorted(by_visit.items()):
        fixed = sorted((s for s in sts if s.state in FIXED_STATES), key=lambda s: s.start_sec)
        if sum(1 for s in fixed if s.state == "IN_PROGRESS") > 1:
            add("INPUT_INVALID", "MULTIPLE_IN_PROGRESS", f"$.visits[{vid}]")
        for a, b in zip(fixed, fixed[1:]):
            if b.start_sec < a.end_sec:
                add("INPUT_INVALID", "HISTORY_OVERLAP", f"$.visits[{vid}]", "同一受檢者的已發生任務不得重疊")
        future = [s for s in sts if s.state in ("PENDING", "LOCKED")]
        if not future:
            continue
        pos = ov.positions.get(vid)
        if pos is None:
            add("DATA_INCOMPLETE", "POSITION_MISSING", f"$.positions[{vid}]", "有待排或鎖定任務的受檢者必須提供目前位置")
            continue
        if pos.location_id not in locations:
            add("INPUT_INVALID", "UNKNOWN_LOCATION", f"$.positions[{vid}]")
        if pos.at_sec < t:
            add("INPUT_INVALID", "POSITION_STALE", f"$.positions[{vid}]", "目前位置的時間不得早於 currentTime")
        last_fixed = max((s for s in fixed), key=lambda s: s.end_sec, default=None)
        if last_fixed is not None:
            loc = stations[offerings[last_fixed.offering_id].checkpoint_id].location_id
            if pos.at_sec < last_fixed.end_sec or (last_fixed.state == "IN_PROGRESS" and pos.location_id != loc):
                add("INPUT_INVALID", "POSITION_CONFLICTS_HISTORY", f"$.positions[{vid}]",
                    "目前位置必須在最後一項已發生任務結束之後；進行中時必須在該站位置")
        if vid not in visits:
            add("INPUT_INVALID", "UNKNOWN_VISIT", f"$.positions[{vid}]")
    for tid, (cp, _) in ov.baseline.items():
        if tid not in selected or cp not in stations:
            add("INPUT_INVALID", "BASELINE_REFERENCE_INVALID", f"$.baselinePlan[{tid}]")
    return iss

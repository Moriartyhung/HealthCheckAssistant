"""v0.2 嚴格 JSON 解析與 schema 型別檢查（28 §2、§3.2、§5.2）。

解析層（loads_strict）：
  - 嚴格 UTF-8、拒絕 BOM、拒絕 lone surrogate
  - 拒絕重複 key（含 escape 後同名）、NaN／Infinity
  - 數字只接受整數 lexeme：1.0、1e0、-0 一律拒絕
  - payload 大小上限
型別層（check_envelope）：
  - 未知欄位 → INPUT_INVALID；缺必需鍵或不可 null 的欄位為 null → DATA_INCOMPLETE
  - 錯誤型別、格式、範圍 → INPUT_INVALID；bool 不得冒充整數
  - 未知 contractVersion／hashProfile → INPUT_INVALID + UNSUPPORTED_CONTRACT，且不再往下檢查
"""
from __future__ import annotations

import json
import re
from dataclasses import dataclass
from typing import Any

from . import CONTRACT_VERSION, HASH_PROFILE
from .issues import FailureCode, Issue, incomplete, invalid
from .timebase import TimeError, parse_timestamp

MAX_SAFE_INTEGER = 9007199254740991
DEFAULT_MAX_BYTES = 8 * 1024 * 1024        # 暫定本機上限；正式值待雙方協調
MAX_ROWS = 20000                           # 對齊 Java draft1 SchedulingInputValidator.MAX_ROWS
MAX_TEXT = 512                             # 對齊共用 schema（hc-scheduler-0.2/schema/input.schema.json）maxLength
MAX_REGION = 512                           # 同上；實際 region 另由 zoneinfo 驗證

ENVELOPE_KEYS = ("contractVersion", "hashProfile", "correlationId", "snapshotId",
                 "snapshotHash", "inputHash", "payload")


class WireError(ValueError):
    def __init__(self, code: str, message: str, path: str = "$"):
        super().__init__(message)
        self.code = code
        self.path = path


# --------------------------------------------------------------------------- 解析層

def _reject_constant(name: str):
    raise WireError("NON_FINITE_NUMBER", f"不允許 {name}")


def _reject_float(lexeme: str):
    raise WireError("NON_INTEGER_NUMBER", f"本 profile 只允許整數 lexeme，拒絕 {lexeme!r}")


def _int(lexeme: str) -> int:
    if lexeme == "-0":
        raise WireError("NON_INTEGER_NUMBER", "不允許 -0")
    v = int(lexeme)
    if abs(v) > MAX_SAFE_INTEGER:
        raise WireError("INTEGER_OUT_OF_RANGE", "整數超出安全範圍 0..9007199254740991")
    return v


def _pairs(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    out: dict[str, Any] = {}
    for k, v in pairs:
        if k in out:
            raise WireError("DUPLICATE_KEY", "物件含重複 key（含 escape 後同名）")
        out[k] = v
    return out


def _check_surrogates(v: Any, path: str = "$") -> None:
    if isinstance(v, str):
        if any(0xD800 <= ord(c) <= 0xDFFF for c in v):
            raise WireError("LONE_SURROGATE", "字串含 lone surrogate", path)
    elif isinstance(v, list):
        for i, x in enumerate(v):
            _check_surrogates(x, f"{path}[{i}]")
    elif isinstance(v, dict):
        for k, x in v.items():
            _check_surrogates(k, f"{path}.<key>")
            _check_surrogates(x, f"{path}.{k}")


def loads_strict(data: bytes | str, *, max_bytes: int = DEFAULT_MAX_BYTES) -> Any:
    if isinstance(data, bytes):
        if len(data) > max_bytes:
            raise WireError("PAYLOAD_TOO_LARGE", f"超過 {max_bytes} bytes 上限")
        if data.startswith(b"\xef\xbb\xbf"):
            raise WireError("BOM_NOT_ALLOWED", "不允許 UTF-8 BOM")
        try:
            text = data.decode("utf-8", "strict")
        except UnicodeDecodeError as exc:
            raise WireError("INVALID_UTF8", f"不合法的 UTF-8：{exc.reason}") from exc
    elif isinstance(data, str):
        text = data
        if len(text.encode("utf-8", "surrogatepass")) > max_bytes:
            raise WireError("PAYLOAD_TOO_LARGE", f"超過 {max_bytes} bytes 上限")
    else:
        raise WireError("TYPE_INVALID", "輸入必須是 bytes 或 str")
    try:
        obj = json.loads(text, object_pairs_hook=_pairs, parse_constant=_reject_constant,
                         parse_float=_reject_float, parse_int=_int)
    except WireError:
        raise
    except json.JSONDecodeError as exc:
        raise WireError("JSON_SYNTAX", f"JSON 語法錯誤（line {exc.lineno} col {exc.colno}）") from exc
    _check_surrogates(obj)
    return obj


# --------------------------------------------------------------------------- 型別層

_DEC_POS = re.compile(r"^[1-9][0-9]*$")
_DEC_NONNEG = re.compile(r"^(0|[1-9][0-9]*)$")
_DECIMAL = re.compile(r"^(0|[1-9][0-9]*)(\.[0-9]+)?$")
_HASH = re.compile(r"^[0-9a-f]{64}$")


def _is_int(v: Any) -> bool:
    return isinstance(v, int) and not isinstance(v, bool)


# 28 §11.1：固定的 Unicode White_Space 集合（不使用 str.isspace／strip，避免隨 runtime 改變）
WHITE_SPACE = frozenset([*range(0x09, 0x0E), 0x20, 0x85, 0xA0, 0x1680, *range(0x2000, 0x200B),
                         0x2028, 0x2029, 0x202F, 0x205F, 0x3000])


def _text_ok(v: str, limit: int = MAX_TEXT) -> bool:
    """wire-domain 字串：長度以 Unicode scalar 計 1..limit；拒絕 C0／DEL／C1 控制字元與純空白；不 trim、不 normalize。"""
    if not 1 <= len(v) <= limit:          # Python str 長度即 code point 數（lone surrogate 已在解析時拒絕）
        return False
    if any(ord(c) <= 0x1F or 0x7F <= ord(c) <= 0x9F for c in v):
        return False
    return not all(ord(c) in WHITE_SPACE for c in v)


@dataclass(frozen=True)
class F:
    kind: str
    nullable: bool = False
    spec: Any = None        # obj: dict[str, F]；arr: F；enum: tuple；lit: value
    optional: bool = False  # key 可省略（目前只有 payload.scenarioId）


def _scalar(kind: str, v: Any, spec: Any) -> tuple[str, str] | None:
    """回傳 (code, message) 表示錯誤；None 表示通過。"""
    if kind in ("id", "id10", "rev"):
        if not isinstance(v, str):
            return "TYPE_INVALID", "必須是十進位字串（不接受 JSON 數字或布林）"
        pat = _DEC_NONNEG if kind == "rev" else _DEC_POS
        limit = 10 if kind == "id10" else 19
        if not pat.match(v) or len(v) > limit:
            what = "非負" if kind == "rev" else "正"
            return "ID_FORMAT_INVALID", f"必須是{what}十進位字串、無前導零、最多 {limit} 位"
        return None
    if kind == "text":
        if not isinstance(v, str):
            return "TYPE_INVALID", "必須是字串"
        if not _text_ok(v, spec or MAX_TEXT):
            return "TEXT_INVALID", "字串不可空白、不可含控制字元、長度需在上限內"
        return None
    if kind == "hash":
        if not isinstance(v, str):
            return "TYPE_INVALID", "必須是字串"
        if not _HASH.match(v):
            return "HASH_FORMAT_INVALID", "必須是小寫 64 位 hex"
        return None
    if kind in ("int", "posint"):
        if not _is_int(v):
            return "TYPE_INVALID", "必須是 JSON 整數（布林不算整數）"
        if v < (1 if kind == "posint" else 0) or v > MAX_SAFE_INTEGER:
            return "INTEGER_OUT_OF_RANGE", ("必須是正整數" if kind == "posint" else "必須是非負整數")
        return None
    if kind == "bool":
        if not isinstance(v, bool):
            return "TYPE_INVALID", "必須是 JSON 布林"
        return None
    if kind == "enum":
        if not isinstance(v, str):
            return "TYPE_INVALID", "必須是字串"
        if v not in spec:
            return "ENUM_INVALID", f"不支援的值；允許 {list(spec)}"
        return None
    if kind == "lit":
        if v != spec or type(v) is not type(spec):
            return "VALUE_UNSUPPORTED", f"必須為 {spec!r}"
        return None
    if kind == "decint":
        if not isinstance(v, str):
            return "TYPE_INVALID", "必須是十進位整數字串"
        if not _DEC_NONNEG.match(v) or len(v) > 19:
            return "DECIMAL_FORMAT_INVALID", "必須是非負十進位整數字串"
        return None
    if kind == "decimal":
        if not isinstance(v, str):
            return "TYPE_INVALID", "必須是十進位字串"
        if not _DECIMAL.match(v) or len(v) > 40:
            return "DECIMAL_FORMAT_INVALID", "必須是非負十進位字串"
        return None
    if kind == "ts":
        try:
            parse_timestamp(v)
        except TimeError as exc:
            return exc.code, str(exc)
        return None
    if kind == "any":
        return None
    raise AssertionError(f"unknown kind {kind}")


class Checker:
    def __init__(self) -> None:
        self.issues: list[Issue] = []
        self.rows = 0

    def check(self, v: Any, f: F, path: str) -> None:
        if v is None:
            if not f.nullable:
                self.issues.append(incomplete("NULL_NOT_ALLOWED", path, "此欄位不可為 null（未知值不得以 null 送 solver）"))
            return
        if f.kind == "obj":
            if not isinstance(v, dict):
                self.issues.append(invalid("TYPE_INVALID", path, "必須是 JSON 物件"))
                return
            for k in v:
                if k not in f.spec:
                    self.issues.append(invalid("UNKNOWN_FIELD", f"{path}.{k}", "契約未定義的欄位"))
            for k, sub in f.spec.items():
                if k not in v:
                    if not sub.optional:
                        self.issues.append(incomplete("FIELD_MISSING", f"{path}.{k}", "缺少必需鍵"))
                else:
                    self.check(v[k], sub, f"{path}.{k}")
            return
        if f.kind == "arr":
            if not isinstance(v, list):
                self.issues.append(invalid("TYPE_INVALID", path, "必須是 JSON 陣列"))
                return
            self.rows += len(v)
            for i, x in enumerate(v):
                self.check(x, f.spec, f"{path}[{i}]")
            return
        err = _scalar(f.kind, v, f.spec)
        if err:
            self.issues.append(invalid(err[0], path, err[1]))


# ---- schema（依 28 §8 範例與 §2／§3.2 規則） ----

ID, ID10, REV, TEXT, HASH, INT, POS, BOOL = (F("id"), F("id10"), F("rev"), F("text"), F("hash"),
                                             F("int"), F("posint"), F("bool"))
NID, NINT, NTEXT = F("id", True), F("int", True), F("text", True)


def E(*values: str, nullable: bool = False) -> F:
    return F("enum", nullable, tuple(values))


def O(**fields: F) -> F:
    return F("obj", False, fields)


def A(item: F) -> F:
    return F("arr", False, item)


SOURCE = O(reference=TEXT, revision=REV, contentHash=HASH, generation=REV, approvalStatus=TEXT)
DEMAND_SOURCE = O(reference=TEXT, revision=REV, contentHash=HASH, generation=REV, approvalStatus=TEXT,
                  catalogHash=HASH, policyRef=TEXT, policyHash=HASH)

PAYLOAD = O(
    dataClass=TEXT,
    scenarioId=F("text", True, None, True),     # 選填診斷：可省略、可 null；只進 inputHash
    capturedAt=F("ts"),
    time=O(unit=TEXT, tickSec=POS, epochAt=F("ts"), horizonSec=POS, timezoneRegion=F("text", False, MAX_REGION)),
    session=O(sessionId=ID, rulesetId=ID, mode=E("LIVE", "ARCHIVE"),
              status=E("DRAFT", "OPEN", "CLOSED", "ARCHIVED"), startsAt=F("ts"), endsAt=F("ts"),
              rowVersion=REV, stateRev=REV, activeCalRev=REV),
    ruleset=O(rulesetId=ID, versionCode=TEXT, status=TEXT,          # 精確 APPROVED 由語意層判 SOURCE_UNAPPROVED
              rowVersion=REV, source=SOURCE),
    calendar=O(sessionId=ID, rulesetId=ID, calRev=REV, rowVersion=REV,
               status=TEXT, source=SOURCE),                     # 精確 PUBLISHED 由語意層判
    revisionVector=O(sessionRowVersion=REV, stateRev=REV, rulesetRowVersion=REV, calendarRev=REV,
                     calendarRowVersion=REV, scopeGeneration=REV, writerGeneration=REV,
                     observationRevision=REV, lockRevision=REV, policyRevision=REV),
    policies=O(scheduling=SOURCE, objective=SOURCE, travel=SOURCE, alias=SOURCE, selection=SOURCE),
    visits=A(O(sessionId=ID, rulesetId=ID, visitId=ID, subjectRef=TEXT, occurrenceNo=ID10,
               status=E("PLANNED", "CHECKED_IN", "FINISHED", "CANCELLED", "ARCHIVED"),
               flowMode=E("ADVANCED", "LEGACY_COMPAT", "ARCHIVE"), mobilityProfile=TEXT, rowVersion=REV,
               releaseSec=NINT, dueSec=NINT,
               initialObservation=O(locationId=ID, atSec=INT, source=SOURCE),
               demandSource=DEMAND_SOURCE)),
    exams=A(O(examDefId=ID, rulesetId=ID, examCode=TEXT, kind=E("EXAM", "SERVICE"),
              flowRole=E("FIRST", "NORMAL", "LAST"), fastingMode=E("UNKNOWN", "NONE", "REQUIRED"),
              minFastSec=NINT)),
    tasks=A(O(sessionId=ID, rulesetId=ID, taskId=ID, visitId=ID, examDefId=ID, occurrenceNo=ID10,
              variantCode=E("UNKNOWN", "GENERAL", "ABDOMEN"), required=BOOL,
              selectionDecision=E("SELECTED", "EXCLUDED", "UNDECIDED"), selectionEvidenceRef=NTEXT,
              status=TEXT,                                      # 非 PENDING → UNSUPPORTED_CAPABILITY
              sourceKind=E("LIVE", "LEGACY_IMPORT"), rowVersion=REV,
              earliestStartSec=NINT, latestEndSec=NINT, completedSec=NINT)),
    locations=A(O(locationId=ID, rulesetId=ID)),
    stations=A(O(checkpointId=ID, rulesetId=ID, locationId=ID, source=SOURCE)),
    offerings=A(O(offeringId=ID, rulesetId=ID, examDefId=ID, checkpointId=ID, durationSec=POS,
                  resourceDemand=POS, sourceMinutes=F("posint", True), source=SOURCE)),
    capacityWindows=A(O(sessionId=ID, rulesetId=ID, cpWindowId=ID, calRev=REV, checkpointId=ID,
                        startSec=INT, endSec=INT, capacity=POS, source=SOURCE)),
    effectiveOfferWindows=A(O(offeringId=ID, windowNo=ID10, startSec=INT, endSec=INT,
                              sourceWindowRefs=A(ID))),
    travelEdges=A(O(travelId=ID, fromLocationId=ID, toLocationId=ID, mobilityProfile=TEXT,
                    selectedSec=INT, minSec=INT, maxSec=INT, source=SOURCE)),
    constraints=A(O(constraintId=ID, type=TEXT, strength=TEXT, fromTaskId=ID, toTaskId=ID,
                    fromAnchor=E("START", "END"), toAnchor=E("START", "END"), minLagSec=INT,
                    maxLagSec=NINT, source=SOURCE)),
    softPreferences=A(O(preferenceId=ID, type=TEXT, taskIds=A(ID), targetSec=INT, source=SOURCE)),
    objective=O(policyRef=TEXT, direction=TEXT, aggregation=TEXT,
                components=A(O(componentId=TEXT, unit=E("SECOND"), weight=F("decint")))),
    locks=A(F("any")),
    initialObservationsComplete=BOOL,
    executionMode=TEXT,
    run=O(sessionId=ID, rulesetId=ID, runId=ID, parentRunId=NID, requiredCapabilities=A(TEXT),
          solverLimits=O(wallTimeSec=POS, numWorkers=POS, randomSeed=INT,
                         maxDeterministicTime=F("decimal", True))),
    candidates=A(O(sessionId=ID, rulesetId=ID, candidateId=ID, runId=ID, taskId=ID, visitId=ID,
                   examDefId=ID, offeringId=ID, checkpointId=ID, locationId=ID, windowNo=ID10,
                   earliestSec=INT, latestEndSec=INT, durationSec=POS, resourceDemand=POS)),
)


def check_envelope(obj: Any) -> list[Issue]:
    """回傳全部型別層問題；空 list 表示可以建立 domain。"""
    if not isinstance(obj, dict):
        return [invalid("TYPE_INVALID", "$", "輸入必須是 JSON 物件")]
    issues: list[Issue] = []
    cv = obj.get("contractVersion")
    if cv != CONTRACT_VERSION:
        return [invalid("UNSUPPORTED_CONTRACT_VERSION", "$.contractVersion",
                        f"只支援 {CONTRACT_VERSION}，不自動降級", FailureCode.UNSUPPORTED_CONTRACT)]
    if obj.get("hashProfile") != HASH_PROFILE:
        return [invalid("UNSUPPORTED_HASH_PROFILE", "$.hashProfile",
                        f"只支援 {HASH_PROFILE}", FailureCode.UNSUPPORTED_CONTRACT)]
    for k in obj:
        if k not in ENVELOPE_KEYS:
            issues.append(invalid("UNKNOWN_FIELD", f"$.{k}", "envelope 只允許七個 key"))
    missing = False
    for k in ENVELOPE_KEYS:
        if k not in obj:
            issues.append(incomplete("FIELD_MISSING", f"$.{k}", "envelope 必填"))
            missing = True
        elif obj[k] is None:
            issues.append(incomplete("NULL_NOT_ALLOWED", f"$.{k}", "envelope 欄位不可為 null"))
            missing = True
    if missing or issues:
        return issues
    for k in ("correlationId", "snapshotId"):
        err = _scalar("text", obj[k], MAX_TEXT)
        if err:
            issues.append(invalid(err[0], f"$.{k}", err[1]))
    for k in ("snapshotHash", "inputHash"):
        err = _scalar("hash", obj[k], None)
        if err:
            issues.append(invalid(err[0], f"$.{k}", err[1]))
    c = Checker()
    c.check(obj["payload"], PAYLOAD, "$.payload")
    issues.extend(c.issues)
    if c.rows > MAX_ROWS:
        issues.append(invalid("RESOURCE_LIMIT_EXCEEDED", "$.payload", f"陣列列數合計超過 {MAX_ROWS}"))
    return issues

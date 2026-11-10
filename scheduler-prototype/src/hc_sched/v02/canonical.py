"""JCS-SHA256-V1：RFC 8785 canonical JSON 與三層 Hash（28 §5）。

H(x) = 小寫 64 hex SHA-256(RFC 8785 JCS 產生的 UTF-8 bytes(x))，無 BOM、無換行。

本 profile 只允許 null／bool／整數／字串／陣列／物件；數字一律是整數 lexeme
（wire.py 在解析時已拒絕 1.0、1e0、-0、NaN），因此 JCS 的數字序列化只需處理安全整數。
物件鍵依 UTF-16 code unit 排序（不是 Python 的 code point 排序）；不做 Unicode normalization；
lone surrogate 拒絕。
"""
from __future__ import annotations

import hashlib
from typing import Any, Mapping

from . import SNAPSHOT_PROFILE

MAX_SAFE_INTEGER = 9007199254740991

# 28 §5.1：snapshot facts 白名單（保留陣列順序與 null）
SNAPSHOT_FACT_KEYS = (
    "dataClass", "capturedAt", "time", "session", "ruleset", "calendar", "revisionVector",
    "policies", "visits", "exams", "tasks", "locations", "stations", "offerings",
    "capacityWindows", "travelEdges", "constraints", "softPreferences", "locks",
    "initialObservationsComplete",
)
# 明確排除於 snapshot、但由 inputHash 綁定的 payload 欄位
INPUT_ONLY_KEYS = ("scenarioId", "effectiveOfferWindows", "objective", "executionMode", "run", "candidates")
# inputHash 涵蓋的 envelope 欄位（只排除頂層 inputHash 本身）
INPUT_HASH_KEYS = ("contractVersion", "hashProfile", "correlationId", "snapshotId", "snapshotHash", "payload")


class CanonicalError(ValueError):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code


_SHORT_ESCAPES = {0x08: "\\b", 0x09: "\\t", 0x0A: "\\n", 0x0C: "\\f", 0x0D: "\\r",
                  0x22: '\\"', 0x5C: "\\\\"}


def _string(s: str) -> str:
    out = ['"']
    for ch in s:
        cp = ord(ch)
        if 0xD800 <= cp <= 0xDFFF:
            raise CanonicalError("LONE_SURROGATE", "字串含 lone surrogate")
        esc = _SHORT_ESCAPES.get(cp)
        if esc is not None:
            out.append(esc)
        elif cp < 0x20:
            out.append(f"\\u{cp:04x}")
        else:
            out.append(ch)
    out.append('"')
    return "".join(out)


def _utf16_key(k: str) -> bytes:
    # UTF-16BE 位元組的字典序 = UTF-16 code unit 的字典序
    return k.encode("utf-16-be", "strict")


def _emit(v: Any, out: list[str]) -> None:
    if v is None:
        out.append("null")
    elif v is True:
        out.append("true")
    elif v is False:
        out.append("false")
    elif isinstance(v, int):
        if abs(v) > MAX_SAFE_INTEGER:
            raise CanonicalError("INTEGER_OUT_OF_RANGE", "整數超出安全範圍")
        out.append(str(v))
    elif isinstance(v, str):
        out.append(_string(v))
    elif isinstance(v, (list, tuple)):
        out.append("[")
        for i, x in enumerate(v):
            if i:
                out.append(",")
            _emit(x, out)
        out.append("]")
    elif isinstance(v, Mapping):
        for k in v:
            if not isinstance(k, str):
                raise CanonicalError("KEY_NOT_STRING", "物件鍵必須是字串")
            _string(k)  # 先檢查 lone surrogate
        out.append("{")
        for i, k in enumerate(sorted(v, key=_utf16_key)):
            if i:
                out.append(",")
            out.append(_string(k))
            out.append(":")
            _emit(v[k], out)
        out.append("}")
    else:
        # float 等型別不屬於本 profile
        raise CanonicalError("VALUE_TYPE_UNSUPPORTED", f"不支援的 JSON 值型別：{type(v).__name__}")


def canonical_bytes(value: Any) -> bytes:
    out: list[str] = []
    _emit(value, out)
    return "".join(out).encode("utf-8")


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def H(value: Any) -> str:
    return sha256_hex(canonical_bytes(value))


def snapshot_projection(payload: Mapping[str, Any]) -> dict[str, Any]:
    missing = [k for k in SNAPSHOT_FACT_KEYS if k not in payload]
    if missing:
        raise CanonicalError("SNAPSHOT_FACT_MISSING", f"payload 缺少 snapshot facts：{missing}")
    return {"snapshotProfile": SNAPSHOT_PROFILE, "facts": {k: payload[k] for k in SNAPSHOT_FACT_KEYS}}


def snapshot_hash(payload: Mapping[str, Any]) -> str:
    return H(snapshot_projection(payload))


def input_projection(envelope: Mapping[str, Any]) -> dict[str, Any]:
    missing = [k for k in INPUT_HASH_KEYS if k not in envelope]
    if missing:
        raise CanonicalError("ENVELOPE_FIELD_MISSING", f"envelope 缺少：{missing}")
    return {k: envelope[k] for k in INPUT_HASH_KEYS}


def input_hash(envelope: Mapping[str, Any]) -> str:
    """envelope 必須已含正確的 snapshotHash；不使用頂層 inputHash 本身。"""
    return H(input_projection(envelope))


def base_revision_hash(revision_vector: Mapping[str, Any]) -> str:
    return H(revision_vector)


def verify_base_revision_hash(payload: Mapping[str, Any], value: str) -> bool:
    """結果 run.baseRevisionHash 的契約驗算：只對 payload.revisionVector。"""
    return isinstance(value, str) and value == base_revision_hash(payload["revisionVector"])

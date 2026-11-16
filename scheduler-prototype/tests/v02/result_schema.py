"""以共用 schema/result.schema.json 驗證結果（與 Java SchedulerSchema 同一子集：
type／properties／required／additionalProperties／items／minimum／maximum／minLength／maxLength／pattern，
以及 false schema）。只供測試。"""
from __future__ import annotations

import json
import re

from shared_fixtures import ROOT

RESULT_SCHEMA = json.loads((ROOT / "schema/result.schema.json").read_text(encoding="utf-8"))
_TYPES = {"object": dict, "array": list, "string": str, "boolean": bool}


def _is(v, t):
    if t == "null":
        return v is None
    if t == "integer":
        return isinstance(v, int) and not isinstance(v, bool)
    return isinstance(v, _TYPES[t])


def errors(value, schema=RESULT_SCHEMA, path="$"):
    if schema is False:
        return [f"{path}: schema 不允許任何值"]
    if schema is True:
        return []
    t = schema["type"]
    types = t if isinstance(t, list) else [t]
    if not any(_is(value, x) for x in types):
        return [f"{path}: 型別應為 {types}"]
    out = []
    if isinstance(value, dict):
        props = schema.get("properties", {})
        for k in value:
            if k not in props:
                out.append(f"{path}.{k}: 未知欄位")
        for k in schema.get("required", []):
            if k not in value:
                out.append(f"{path}.{k}: 缺必需欄位")
        for k, v in value.items():
            if k in props:
                out += errors(v, props[k], f"{path}.{k}")
    elif isinstance(value, list):
        if len(value) > schema.get("maxItems", 20000):
            out.append(f"{path}: 太多項目")
        for i, v in enumerate(value):
            out += errors(v, schema["items"], f"{path}[{i}]")
    elif isinstance(value, str):
        if not schema.get("minLength", 0) <= len(value) <= schema.get("maxLength", 4096):
            out.append(f"{path}: 長度不符")
        if "pattern" in schema and not re.search(schema["pattern"], value):
            out.append(f"{path}: pattern 不符")
    elif _is(value, "integer"):
        if "minimum" in schema and value < schema["minimum"]:
            out.append(f"{path}: 小於 minimum")
        if "maximum" in schema and value > schema["maximum"]:
            out.append(f"{path}: 大於 maximum")
    return out

"""v0.2 本地測試輔助。

local_data/ 的兩個 JSON 是從 docs/v2/integration/28_scheduler_unified_contract_proposal.md
（d605519f §8／§9）原樣複製的範例，只供 Python 本地單元測試；
不是 Java／Python 共用 golden fixture（共用 fixture 待 Codex 依 29 號文件建立）。
"""
from __future__ import annotations

import copy
import json
from pathlib import Path
from typing import Any, Callable

from hc_sched.v02 import canonical

DATA = Path(__file__).resolve().parent / "local_data"
INPUT_PATH = DATA / "spec28_d605519_example_input.json"
RESULT_PATH = DATA / "spec28_d605519_example_result.json"

# 28 §8／§9 文件內的 Hash（d605519f）
DOC_SNAPSHOT_HASH = "ba2a22d92d440b8abad9a5424f8a3d3023218e3e2add952c4f896eb05ead8eb5"
DOC_INPUT_HASH = "9ba74a1cddecd3fd5c2e8dbc3f189d04294fbd02832de6ad83aa5d2858057737"
DOC_BASE_REVISION_HASH = "8fd56cfb31d9c4c859e640d3ad69ba3756cc63e35a9cc06ebe92c9d731e30b7f"

_CACHE: dict[str, Any] = {}


def example() -> dict[str, Any]:
    if "input" not in _CACHE:
        _CACHE["input"] = json.loads(INPUT_PATH.read_text(encoding="utf-8"))
    return copy.deepcopy(_CACHE["input"])


def example_result() -> dict[str, Any]:
    return json.loads(RESULT_PATH.read_text(encoding="utf-8"))


def rehash(env: dict[str, Any]) -> dict[str, Any]:
    """變更 payload 後重算 Hash，讓測試只針對目標規則（Hash 本身另有文件常數驗證）。"""
    env["snapshotHash"] = canonical.snapshot_hash(env["payload"])
    env["inputHash"] = canonical.input_hash(env)
    return env


def mutated(fn: Callable[[dict[str, Any]], Any], *, do_rehash: bool = True) -> dict[str, Any]:
    env = example()
    fn(env["payload"])
    return rehash(env) if do_rehash else env


def by_id(items: list[dict], key: str, value: str) -> dict:
    return next(x for x in items if x[key] == value)


def dumps(obj: Any) -> str:
    return json.dumps(obj, ensure_ascii=False)

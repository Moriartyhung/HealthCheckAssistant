"""測試用的小型合成輸入建構工具（使用完整 43 站目錄）。"""
from __future__ import annotations

import copy
from typing import Any

from hc_sched.synthetic import generate

_BASE: dict[str, Any] | None = None


def base_input() -> dict[str, Any]:
    global _BASE
    if _BASE is None:
        _BASE = generate(1, seed=1)
    d = copy.deepcopy(_BASE)
    d["scenarioId"] = "SYN-TEST"
    d["solver"] = {"maxTimeSec": 20.0, "numWorkers": 4, "randomSeed": 7}
    return d


def pt(pid: str, arrival: str, *codes: str, variants: dict[str, str] | None = None) -> dict[str, Any]:
    demands = [{"examCode": "REGISTRATION"}]
    for c in codes:
        d: dict[str, Any] = {"examCode": c}
        if variants and c in variants:
            d["variant"] = variants[c]
        demands.append(d)
    demands.append({"examCode": "CHECKOUT"})
    return {"patientId": pid, "arrivalLocal": arrival, "demands": demands}


def make_input(*patients: dict[str, Any]) -> dict[str, Any]:
    d = base_input()
    d["patients"] = list(patients)
    return d


def checkpoint(d: dict[str, Any], code: str) -> dict[str, Any]:
    return next(c for c in d["checkpoints"] if c["checkpointCode"] == code)

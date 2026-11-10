"""固定種子的合成資料產生器。

站點、類別、分鐘、位置來自老師的 checkpoint_utf8.txt（經 catalog.py 驗證）；
以下全部是「合成假設」，不是老師核定的正式營運規則：

  A1 每站容量 = 1
  A2 同位置（同樓層／同區域）移動 = 1 分鐘
  A3 跨位置移動依下表明確指定 10 或 15 分鐘（取老師提示區間上限，雙向各列一筆）
  A4 場次 08:00–17:00，日期為虛構
  A5 受檢者 ID 以 SYN- 開頭，需求與到達時間由固定種子亂數產生
  A6 每人必有櫃檯（首）與後櫃檯（末）需求
  A7 預設不安排 PET（位置未知，會導致 DATA_INCOMPLETE）
  A8 MRI variant 隨機為 UNKNOWN／GENERAL／ABDOMEN，UNKNOWN 不視為腹部
  A9 目標權重為 PROTOTYPE_ONLY
"""
from __future__ import annotations

import json
import random
from pathlib import Path
from typing import Any

from .catalog import (
    LOCATION_10F, LOCATION_11F, LOCATION_7F, LOCATION_8F, LOCATION_RADIOLOGY, SOURCE_REF, Catalog,
    load_catalog,
)
from .domain import DATA_CLASS_SYNTHETIC, OBJECTIVE_POLICY_PROTOTYPE, SCHEMA_VERSION_INPUT

DEFAULT_SEED = 20261110
GENERATOR_VERSION = "synthetic/0.1"

ASSUMPTIONS = [
    {"id": "A1", "text": "每站容量 = 1（合成）"},
    {"id": "A2", "text": "同位置移動 = 1 分鐘（合成）"},
    {"id": "A3", "text": "跨位置移動明確指定 10 或 15 分鐘（合成，取老師提示區間上限）"},
    {"id": "A4", "text": "場次 08:00–17:00，日期虛構（合成）"},
    {"id": "A5", "text": "受檢者、需求、到達時間全部為固定種子合成資料"},
    {"id": "A6", "text": "每人需求明列櫃檯與後櫃檯（首末補齊政策尚未核定）"},
    {"id": "A7", "text": "預設不安排 PET（位置未知）"},
    {"id": "A8", "text": "MRI variant 隨機；UNKNOWN 不視為 ABDOMEN"},
    {"id": "A9", "text": "目標權重 PROTOTYPE_ONLY，非正式政策"},
]

SAME_LOCATION_MIN = 1
# 無向對照，產生時展開成雙向兩筆有向邊（明確列出，不由程式推對稱）。
_PAIR_MINUTES = {
    (LOCATION_10F, LOCATION_11F): 10,
    (LOCATION_10F, LOCATION_7F): 10,
    (LOCATION_10F, LOCATION_8F): 10,
    (LOCATION_11F, LOCATION_7F): 10,
    (LOCATION_11F, LOCATION_8F): 10,
    (LOCATION_7F, LOCATION_8F): 10,
    (LOCATION_10F, LOCATION_RADIOLOGY): 15,
    (LOCATION_11F, LOCATION_RADIOLOGY): 15,
    (LOCATION_7F, LOCATION_RADIOLOGY): 15,
    (LOCATION_8F, LOCATION_RADIOLOGY): 15,
}

# 選做項目的合成機率；HEAVY 為長時間項目，每人最多 MAX_HEAVY 項。
_OPTIONAL_PROB = {
    "ANTHROPOMETRY_BP": 0.95, "VISION": 0.9, "BLOOD_DRAW": 0.9, "ECG": 0.6, "XRAY": 0.5,
    "BREAKFAST": 0.5, "INTERNAL_SURGERY": 0.4, "BONE_DENSITY": 0.25, "ENT": 0.2,
    "OPHTHALMOLOGY": 0.2, "DENTAL": 0.15, "HEARING": 0.2, "BODY_FAT": 0.3,
    "GYNECOLOGY": 0.15, "ARTERIAL_STIFFNESS": 0.15, "BREAST_US": 0.15, "THYROID_US": 0.15,
    "PULMONARY_FUNCTION": 0.2, "ABDOMINAL_US": 0.4,
    "CT": 0.08, "CORONARY_CT": 0.04, "MRI": 0.1, "ECHO": 0.1, "CAROTID_US": 0.08,
    "SEDATED_GI_ENDOSCOPY": 0.03,
}
_HEAVY = {"CORONARY_CT", "MRI", "ECHO", "CAROTID_US", "SEDATED_GI_ENDOSCOPY", "CT"}
MAX_HEAVY = 2
FASTING_RULE_EXAMS = ["BLOOD_DRAW", "ABDOMINAL_US", "MRI", "PET", "CORONARY_CT"]


def travel_edges() -> list[dict[str, Any]]:
    edges = []
    for (a, b), m in _PAIR_MINUTES.items():
        for f, t in ((a, b), (b, a)):
            edges.append({"fromLocation": f, "toLocation": t, "minutes": m, "source": "SYNTHETIC_ASSUMPTION_A3"})
    return sorted(edges, key=lambda e: (e["fromLocation"], e["toLocation"]))


def catalog_section(cat: Catalog, *, capacity: int | None = 1) -> tuple[list[dict], list[dict]]:
    exam_defs = [{
        "examCode": e.exam_code, "name": e.name, "kind": e.kind, "flowRole": e.flow_role,
        "fastingPreferred": e.fasting_preferred, "fastingVariant": e.fasting_variant,
    } for e in cat.exam_defs.values()]
    checkpoints = [{
        "checkpointCode": r.checkpoint_code, "name": r.name, "examCode": r.exam_code,
        "durationMin": r.minutes, "capacity": capacity, "locationCode": r.location_code,
        "sourceLine": r.source_line,
    } for r in cat.rows]
    return exam_defs, checkpoints


def soft_rules() -> list[dict[str, Any]]:
    return [
        {"ruleCode": "T05_10F_BEFORE_NOON", "kind": "LOCAL_END_PREF", "strength": "SOFT",
         "localTime": "12:00", "locationCode": LOCATION_10F, "examCodes": [],
         "source": "老師規則 5：編號 299 以前項目位於 10F，建議中午前完成"},
        {"ruleCode": "T10_ABDOMINAL_US_BEFORE_0930", "kind": "LOCAL_END_PREF", "strength": "SOFT",
         "localTime": "09:30", "locationCode": None, "examCodes": ["ABDOMINAL_US"],
         "source": "老師規則 10：腹部超音波建議 09:30 前完成"},
        {"ruleCode": "T11_FASTING_PRIORITY", "kind": "PRIORITY_PREF", "strength": "SOFT",
         "localTime": None, "locationCode": None, "examCodes": FASTING_RULE_EXAMS,
         "source": "老師規則 11：空腹項目建議優先（MRI 僅限腹部）；第一階段不建模"},
    ]


def default_objective() -> dict[str, Any]:
    return {
        "policy": OBJECTIVE_POLICY_PROTOTYPE,
        "weights": {
            "makespan": 1,
            "totalFlow": 0,
            "waiting": 1,
            "softRules": {"T05_10F_BEFORE_NOON": 2, "T10_ABDOMINAL_US_BEFORE_0930": 5},
        },
    }


def _patient(rng: random.Random, idx: int, arrival_min: int, codes: set[str]) -> dict[str, Any]:
    demands = [{"examCode": "REGISTRATION"}]
    heavy = 0
    for code in sorted(_OPTIONAL_PROB):
        if code not in codes:
            continue
        if rng.random() >= _OPTIONAL_PROB[code]:
            continue
        if code in _HEAVY:
            if heavy >= MAX_HEAVY:
                continue
            heavy += 1
        d: dict[str, Any] = {"examCode": code}
        if code == "MRI":
            d["variant"] = rng.choice(["UNKNOWN", "GENERAL", "ABDOMEN"])
        demands.append(d)
    demands.append({"examCode": "CHECKOUT"})
    h, m = divmod(8 * 60 + arrival_min, 60)
    return {"patientId": f"SYN-P{idx:03d}", "arrivalLocal": f"{h:02d}:{m:02d}", "demands": demands}


def generate(n_patients: int, seed: int = DEFAULT_SEED, *, catalog: Catalog | None = None,
             arrival_spread_min: int | None = None, max_time_sec: float | None = None,
             num_workers: int = 8, include_pet: bool = False) -> dict[str, Any]:
    if n_patients < 1:
        raise ValueError("n_patients 必須 ≥ 1")
    cat = catalog or load_catalog()
    rng = random.Random(seed)
    exam_defs, checkpoints = catalog_section(cat)
    codes = {e["examCode"] for e in exam_defs}
    spread = arrival_spread_min if arrival_spread_min is not None else min(150, 5 * n_patients)
    slots = list(range(0, spread + 1, 5))
    arrivals = sorted(rng.choice(slots) for _ in range(n_patients))
    patients = [_patient(rng, i + 1, a, codes) for i, a in enumerate(arrivals)]
    if include_pet:
        patients[0]["demands"].insert(1, {"examCode": "PET"})
    if max_time_sec is None:
        max_time_sec = 10.0 if n_patients <= 5 else 30.0 if n_patients <= 20 else 60.0
    return {
        "schemaVersion": SCHEMA_VERSION_INPUT,
        "dataClass": DATA_CLASS_SYNTHETIC,
        "scenarioId": f"SYN-P{n_patients:03d}-S{seed}",
        "provenance": {
            "generator": GENERATOR_VERSION,
            "seed": seed,
            "catalogSourceRef": SOURCE_REF,
            "catalogSha256Lf": cat.sha256_lf,
            "assumptions": ASSUMPTIONS,
            "note": "全部為合成資料；不是老師核定的正式營運規則，也不是真實受檢者",
        },
        "session": {"sessionId": f"SYN-SESSION-{seed}", "date": "2099-01-01",
                    "timezone": "Asia/Taipei", "startLocal": "08:00", "endLocal": "17:00"},
        "examDefs": exam_defs,
        "checkpoints": checkpoints,
        "travel": {"sameLocationMin": SAME_LOCATION_MIN, "edges": travel_edges()},
        "softRules": soft_rules(),
        "patients": patients,
        "objective": default_objective(),
        "solver": {"maxTimeSec": max_time_sec, "numWorkers": num_workers, "randomSeed": seed % 100000},
    }


def write_scenario(path: str | Path, data: dict[str, Any]) -> None:
    Path(path).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")

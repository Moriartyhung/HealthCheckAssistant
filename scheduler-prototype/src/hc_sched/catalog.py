"""讀取並驗證老師提供的 checkpoint 定義檔（docs/v2/reference/checkpoint_utf8.txt）。

格式（老師規則 T01）：名稱;編號;預估所需分鐘。空白行為分組，不是資料。
Windows checkout 可能把 LF 轉成 CRLF，因此 hash 以「去除 CR 後」的位元組比對，
並同時回報原始位元組 hash。

類別名稱／內部 EXAM_CODE／位置對照沿用 docs/v2/phase-02c/01-source-manifest.md，
不在此另造正式代碼。容量、移動時間不是本檔內容，這裡不補。
"""
from __future__ import annotations

import hashlib
import os
import re
from dataclasses import dataclass
from pathlib import Path

from .domain import ExamDef

EXPECTED_SHA256_LF = "0460494096178b1e0a3d86339e76ec534e9d78fd79bb854cac4c909fda926683"
EXPECTED_ROWS = 43
EXPECTED_CLASSES = 28
SOURCE_REF = "docs/v2/reference/checkpoint_utf8.txt"
ENV_OVERRIDE = "HC_CHECKPOINT_FILE"

# 類別名稱 -> (EXAM_CODE, KIND, FLOW_ROLE)；來源：phase-02c/01-source-manifest.md §3
CLASS_MAP: dict[str, tuple[str, str, str]] = {
    "櫃檯": ("REGISTRATION", "SERVICE", "FIRST"),
    "骨密度": ("BONE_DENSITY", "EXAM", "NORMAL"),
    "X光": ("XRAY", "EXAM", "NORMAL"),
    "耳鼻喉科": ("ENT", "EXAM", "NORMAL"),
    "眼科": ("OPHTHALMOLOGY", "EXAM", "NORMAL"),
    "牙科": ("DENTAL", "EXAM", "NORMAL"),
    "聽力": ("HEARING", "EXAM", "NORMAL"),
    "體脂肪": ("BODY_FAT", "EXAM", "NORMAL"),
    "婦產科": ("GYNECOLOGY", "EXAM", "NORMAL"),
    "內外科": ("INTERNAL_SURGERY", "EXAM", "NORMAL"),
    "動脈硬化": ("ARTERIAL_STIFFNESS", "EXAM", "NORMAL"),
    "乳超": ("BREAST_US", "EXAM", "NORMAL"),
    "甲超": ("THYROID_US", "EXAM", "NORMAL"),
    "後櫃檯": ("CHECKOUT", "SERVICE", "LAST"),
    "身高體重血壓": ("ANTHROPOMETRY_BP", "EXAM", "NORMAL"),
    "視力": ("VISION", "EXAM", "NORMAL"),
    "抽血": ("BLOOD_DRAW", "EXAM", "NORMAL"),
    "肺功能": ("PULMONARY_FUNCTION", "EXAM", "NORMAL"),
    "心電圖": ("ECG", "EXAM", "NORMAL"),
    "領早餐": ("BREAKFAST", "SERVICE", "NORMAL"),
    "腹部超音波": ("ABDOMINAL_US", "EXAM", "NORMAL"),
    "麻醉腸胃鏡": ("SEDATED_GI_ENDOSCOPY", "EXAM", "NORMAL"),
    "CT": ("CT", "EXAM", "NORMAL"),
    "冠狀動脈CT": ("CORONARY_CT", "EXAM", "NORMAL"),
    "MRI": ("MRI", "EXAM", "NORMAL"),
    "心超": ("ECHO", "EXAM", "NORMAL"),
    "頸動脈超音波": ("CAROTID_US", "EXAM", "NORMAL"),
    "PET": ("PET", "EXAM", "NORMAL"),
}

# T11 空腹建議優先（SOFT）。MRI 只限 ABDOMEN variant；本原型只保留資料，不放入目標函數。
FASTING_PREFERRED: dict[str, str | None] = {
    "BLOOD_DRAW": None,
    "ABDOMINAL_US": None,
    "PET": None,
    "CORONARY_CT": None,
    "MRI": "ABDOMEN",
}

LOCATION_10F = "HC_10F"
LOCATION_11F = "HC_11F"
LOCATION_RADIOLOGY = "RADIOLOGY"
LOCATION_7F = "HC_7F"
LOCATION_8F = "HC_8F"
KNOWN_LOCATIONS = (LOCATION_10F, LOCATION_11F, LOCATION_RADIOLOGY, LOCATION_7F, LOCATION_8F)


def location_of(code: int) -> str | None:
    """老師規則 T05–T09 的位置；PET(801) 位置未知，回 None，不猜樓層。"""
    if code < 299:
        return LOCATION_10F
    if code in (301, 302, 303, 311):
        return LOCATION_11F
    if code in (401, 402, 501):
        return LOCATION_RADIOLOGY
    if code == 601:
        return LOCATION_7F
    if code == 701:
        return LOCATION_8F
    return None


class CatalogError(ValueError):
    def __init__(self, errors: list[str]):
        super().__init__("; ".join(errors))
        self.errors = errors


@dataclass(frozen=True)
class CatalogRow:
    source_line: int          # 原檔實體行號（含空白行位置）
    name: str
    checkpoint_code: str
    minutes: int
    class_name: str
    exam_code: str
    location_code: str | None


@dataclass(frozen=True)
class Catalog:
    rows: tuple[CatalogRow, ...]
    exam_defs: dict[str, ExamDef]
    sha256_raw: str
    sha256_lf: str
    source_path: str

    @property
    def hash_matches(self) -> bool:
        return self.sha256_lf == EXPECTED_SHA256_LF

    def rows_of(self, exam_code: str) -> list[CatalogRow]:
        return [r for r in self.rows if r.exam_code == exam_code]


def default_path() -> Path:
    override = os.environ.get(ENV_OVERRIDE)
    if override:
        return Path(override)
    # src/hc_sched/catalog.py -> 專案根目錄
    return Path(__file__).resolve().parents[3] / "docs" / "v2" / "reference" / "checkpoint_utf8.txt"


def _class_name(name: str) -> str:
    return re.sub(r"\d+$", "", name)


def parse_catalog_bytes(raw: bytes, source_path: str = "<bytes>", *, strict: bool = True,
                        verify_hash: bool = True) -> Catalog:
    errors: list[str] = []
    lf = raw.replace(b"\r\n", b"\n")
    sha_raw = hashlib.sha256(raw).hexdigest()
    sha_lf = hashlib.sha256(lf).hexdigest()
    if verify_hash and sha_lf != EXPECTED_SHA256_LF:
        errors.append(f"SHA256_MISMATCH: 預期 {EXPECTED_SHA256_LF}，實際 {sha_lf}")
    try:
        text = lf.decode("utf-8-sig")
    except UnicodeDecodeError as exc:
        raise CatalogError([f"ENCODING_INVALID: {exc}"]) from exc

    rows: list[CatalogRow] = []
    seen_codes: set[str] = set()
    for line_no, line in enumerate(text.split("\n"), start=1):
        if not line.strip():
            continue
        parts = line.split(";")
        if len(parts) != 3:
            errors.append(f"LINE_{line_no}_FIELD_COUNT: 需要 3 欄，實際 {len(parts)}")
            continue
        name, code_s, min_s = (p.strip() for p in parts)
        if not name:
            errors.append(f"LINE_{line_no}_NAME_EMPTY")
            continue
        if not code_s.isdigit():
            errors.append(f"LINE_{line_no}_CODE_INVALID: {code_s!r}")
            continue
        if not min_s.isdigit() or int(min_s) <= 0:
            errors.append(f"LINE_{line_no}_MINUTES_INVALID: {min_s!r}")
            continue
        if code_s in seen_codes:
            errors.append(f"LINE_{line_no}_DUPLICATE_CODE: {code_s}")
            continue
        seen_codes.add(code_s)
        cls = _class_name(name)
        if cls not in CLASS_MAP:
            errors.append(f"LINE_{line_no}_CLASS_UNKNOWN: {cls!r}")
            continue
        rows.append(CatalogRow(
            source_line=line_no,
            name=name,
            checkpoint_code=code_s,
            minutes=int(min_s),
            class_name=cls,
            exam_code=CLASS_MAP[cls][0],
            location_code=location_of(int(code_s)),
        ))

    if len(rows) != EXPECTED_ROWS:
        errors.append(f"ROW_COUNT: 預期 {EXPECTED_ROWS}，實際 {len(rows)}")
    classes = {r.class_name for r in rows}
    if len(classes) != EXPECTED_CLASSES:
        errors.append(f"CLASS_COUNT: 預期 {EXPECTED_CLASSES}，實際 {len(classes)}")
    for cls in classes:
        durations = {r.minutes for r in rows if r.class_name == cls}
        if len(durations) > 1:
            errors.append(f"CLASS_DURATION_MISMATCH: {cls} {sorted(durations)}")

    if errors and strict:
        raise CatalogError(errors)

    exam_defs: dict[str, ExamDef] = {}
    for cls in sorted(classes, key=lambda c: min(int(r.checkpoint_code) for r in rows if r.class_name == c)):
        code, kind, role = CLASS_MAP[cls]
        exam_defs[code] = ExamDef(
            exam_code=code,
            name=cls,
            kind=kind,
            flow_role=role,
            fasting_preferred=code in FASTING_PREFERRED,
            fasting_variant=FASTING_PREFERRED.get(code),
        )
    return Catalog(rows=tuple(rows), exam_defs=exam_defs, sha256_raw=sha_raw,
                   sha256_lf=sha_lf, source_path=source_path)


def load_catalog(path: str | Path | None = None, *, strict: bool = True) -> Catalog:
    p = Path(path) if path is not None else default_path()
    if not p.is_file():
        raise CatalogError([f"FILE_NOT_FOUND: {p}（可用環境變數 {ENV_OVERRIDE} 指定）"])
    return parse_catalog_bytes(p.read_bytes(), str(p), strict=strict)

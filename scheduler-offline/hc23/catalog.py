"""Read-only V3 input audit. The Phase 02C catalogue is a draft, not a runnable session."""
from __future__ import annotations

from collections import Counter
from dataclasses import dataclass
from hashlib import sha256
import json
from pathlib import Path


_ROOT = Path(__file__).resolve().parents[2]
_MANIFEST = _ROOT / "docs/v2/phase-02c/01-source-manifest.md"
_CHECKPOINTS = _ROOT / "docs/v2/reference/checkpoint_utf8.txt"
_DRAFT = _ROOT / "backend/src/test/resources/v2/teacher-draft.json"
_DEMO = _ROOT / "backend/src/main/resources/scheduler-demo-fixtures/integrated-scale-100.json"


@dataclass(frozen=True)
class Station:
    code: str
    name: str
    exam_code: str
    exam_name: str
    kind: str
    location: str | None
    duration_sec: int


def _table(markdown: str, section: int, width: int, count: int) -> list[list[str]]:
    """Read the fixed, unescaped Phase 02C table, rejecting missing or malformed rows."""
    body = markdown.partition(f"\n## {section}. ")[2].partition("\n## ")[0]
    lines = [line.strip() for line in body.splitlines() if line.strip().startswith("|")]
    rows = [[cell.strip() for cell in line[1:-1].split("|")] for line in lines[2:]]
    if (len(rows) != count or any(not line.endswith("|") for line in lines)
            or any(len(row) != width for row in rows)):
        raise ValueError(f"manifest section {section}: expected {count} rows of {width} columns")
    return rows


def load_catalog(manifest: Path = _MANIFEST, checkpoints: Path = _CHECKPOINTS,
                 draft_file: Path = _DRAFT) -> tuple[Station, ...]:
    """Check the source and manifest against the backend's draft. Keep physical source order."""
    md = manifest.read_text(encoding="utf-8-sig")
    draft = json.loads(draft_file.read_text(encoding="utf-8"))
    for table, count in (("HC_EXAM_DEF", 28), ("HC_LOCATION", 5), ("HC_CHECKPOINT", 43), ("HC_OFFERING", 43)):
        if len(draft[table]) != count:
            raise ValueError(f"draft {table}: expected {count} rows")
    # Git may check out the LF source as CRLF. Preserve its BOM, blank lines and trailing newline.
    raw = checkpoints.read_bytes().replace(b"\r\n", b"\n")
    source = [(i, line) for i, line in enumerate(raw.decode("utf-8-sig").splitlines(), 1) if line]
    if len(source) != 43:
        raise ValueError(f"expected 43 non-empty checkpoint lines, found {len(source)}")

    exams = {code: (name, kind, role) for code, name, kind, role, _ in _table(md, 3, 5, 28)}
    expected = {e["EXAM_CODE"]: (e["EXAM_NAME"], e["KIND"], e["FLOW_ROLE"]) for e in draft["HC_EXAM_DEF"]}
    if len(exams) != 28 or exams != expected:
        raise ValueError("exam code/name/kind/role mismatch between manifest and teacher draft")
    locations = {code: (name, building, floor) for code, name, building, floor in _table(md, 4, 4, 5)}
    if locations != {
        loc["LOCATION_CODE"]: (loc["LOCATION_NAME"], loc["BUILDING_NAME"] or "NULL", loc["FLOOR_LABEL"] or "NULL")
        for loc in draft["HC_LOCATION"]
    }:
        raise ValueError("location definitions differ between manifest and teacher draft")
    exam_ids = {e["EXAM_CODE"]: e["EXAM_DEF_ID"] for e in draft["HC_EXAM_DEF"]}
    offers = {o["CHECKPOINT_CODE"]: o for o in draft["HC_OFFERING"]}
    places = {c["CHECKPOINT_CODE"]: c for c in draft["HC_CHECKPOINT"]}
    rows = _table(md, 5, 7, 43)
    stations = []
    for (line_no, line), row in zip(source, rows, strict=True):
        src_line, code, name, exam, minutes, seconds, place = row
        if src_line != str(line_no) or line != f"{name};{code};{minutes}":
            raise ValueError(f"checkpoint line {line_no}: manifest differs from source")
        if not minutes.isdecimal() or int(minutes) <= 0 or seconds != str(int(minutes) * 60):
            raise ValueError(f"checkpoint {code}: inconsistent minutes and seconds")
        offer = offers.get(code, {})
        station = places.get(code, {})
        if exam not in exams or offer.get("EXAM_CODE") != exam or offer.get("EXAM_DEF_ID") != exam_ids[exam]:
            raise ValueError(f"checkpoint {code}: incorrect exam code {exam}")
        if (station.get("CHECKPOINT_NAME") != name or station["CHECKPOINT_ID"] != offer["CHECKPOINT_ID"]
                or offer["SOURCE_MINUTES"] != int(minutes) or offer["DURATION_SEC"] != int(seconds)):
            raise ValueError(f"checkpoint {code}: draft station or duration mismatch")
        location = None if place == "NULL（PET未知）" else place
        if station["L_LOCATION_CODE"] != location or (location is not None and location not in locations):
            raise ValueError(f"checkpoint {code}: incorrect location {place}")
        exam_name, kind, _ = exams[exam]
        stations.append(Station(code, name, exam, exam_name, kind, location, int(seconds)))
    if len({s.code for s in stations}) != 43 or {s.exam_code for s in stations} != exams.keys():
        raise ValueError("expected 43 distinct stations covering all 28 exam/service codes")
    digest = sha256(raw).hexdigest().upper()
    if digest != draft["HC_RULESET"][0]["SOURCE_HASH"] or digest not in md:
        raise ValueError("checkpoint source digest mismatch")
    return tuple(stations)


def demo_summary(fixture: Path = _DEMO) -> dict[str, int]:
    """Measure the V2.3 synthetic input without treating declined tasks as scheduled work."""
    payload = json.loads(fixture.read_text(encoding="utf-8-sig"))["input"]["payload"]
    if payload["dataClass"] != "SYNTHETIC":
        raise ValueError("expected synthetic demo input")
    visits = {visit["visitId"] for visit in payload["visits"]}
    tasks = payload["tasks"]
    selected = [task for task in tasks if task["selectionDecision"] == "SELECTED"]
    excluded = sum(task["selectionDecision"] == "EXCLUDED" for task in tasks)
    counts = Counter(task["visitId"] for task in selected)
    if len(selected) + excluded != len(tasks) or counts.keys() != visits:
        raise ValueError("invalid task selection or visit coverage")
    if {c["taskId"] for c in payload["candidates"]} != {task["taskId"] for task in selected}:
        raise ValueError("candidate tasks differ from selected tasks")
    return {
        "visits": len(visits), "stations": len(payload["stations"]), "exams": len(payload["exams"]),
        "locations": len(payload["locations"]), "tasks": len(tasks), "selected": len(selected),
        "excluded": excluded, "candidates": len(payload["candidates"]),
        "min_selected": min(counts.values()), "max_selected": max(counts.values()),
    }

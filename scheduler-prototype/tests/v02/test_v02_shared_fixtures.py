"""Java／Python 共用 fixture 一致性測試（Python 端）。

fixture 與 manifest 原樣使用，不修改預期結果；Python 實際結果與 manifest 的 Java 預期逐案比較。
"""
import json

import pytest

from hc_sched.v02 import canonical, wire
from hc_sched.v02.canonical import canonical_bytes
from hc_sched.v02.domain import build_envelope
from hc_sched.v02.timebase import parse_timestamp, restore
from hc_sched.v02.validate import ValidationStatus, validate_json
from hc_sched.v02.wire import loads_strict
from shared_fixtures import ROOT, manifest, raw_sha256_variants, run_case

M = manifest()
CASES = M["cases"]
VALID_CASES = [c for c in CASES if c["expectedStatus"] == "STRUCTURALLY_VALID_DRAFT"]


def _ids(cases):
    return [c["caseId"] for c in cases]


# ---------------------------------------------------------------- manifest 與檔案完整性

def test_manifest_shape():
    assert M["contractVersion"] == "hc-scheduler/0.2-proposal"
    assert M["syntheticOnly"] is True
    assert len(CASES) == 30
    assert len({c["caseId"] for c in CASES}) == 30
    assert all(c["runPython"] is True for c in CASES)
    hp = M["hashProfiles"]
    assert hp["profile"] == "JCS-SHA256-V1"
    assert hp["snapshotProfile"] == canonical.SNAPSHOT_PROFILE
    assert tuple(hp["snapshotFactsKeys"]) == canonical.SNAPSHOT_FACT_KEYS
    assert tuple(M["hashProjectionKeys"]) == canonical.SNAPSHOT_FACT_KEYS
    assert tuple(hp["inputKeys"]) == canonical.INPUT_HASH_KEYS
    assert hp["excludedInputKey"] == "inputHash"
    assert hp["objectKeyOrder"] == "UTF16_CODE_UNITS" and hp["unicodeNormalization"] == "NONE"


@pytest.mark.parametrize("case", CASES, ids=_ids(CASES))
def test_raw_sha256_matches_manifest(case):
    raw = (ROOT / case["inputFile"]).read_bytes()
    variants = raw_sha256_variants(raw)
    # 多行 fixture 的 manifest 值是 CRLF 版本，單行 fixture 是 LF；內容本身相同（見回報的 fixture 問題）
    assert case["rawSha256"] in variants.values()


# ---------------------------------------------------------------- 逐案預期結果

@pytest.mark.parametrize("case", CASES, ids=_ids(CASES))
def test_case_status_and_code(case):
    res = run_case(case)
    assert res.status_match, res.to_dict()
    assert res.code_match, res.to_dict()


@pytest.mark.parametrize("case", VALID_CASES, ids=_ids(VALID_CASES))
def test_valid_cases_hashes_and_time(case):
    raw = (ROOT / case["inputFile"]).read_bytes()
    obj = loads_strict(raw)
    payload = obj["payload"]
    assert canonical.snapshot_hash(payload) == obj["snapshotHash"]
    assert canonical.input_hash(obj) == obj["inputHash"]
    env = build_envelope(obj)
    t, s = env.payload.time, env.payload.session
    assert t.epoch.instant_us == s.starts_at.instant_us
    assert t.epoch.seconds_until(s.ends_at) == t.horizon_sec
    end = parse_timestamp(restore(t.epoch, t.horizon_sec, t.timezone_region))
    assert end.instant_us == s.ends_at.instant_us
    assert env.trusted is False


def test_f13_cross_midnight_offsets():
    env = build_envelope(loads_strict((ROOT / "F13/cross-midnight.json").read_bytes()))
    t = env.payload.time
    assert t.epoch.raw == "2099-01-01T23:59:30+08:00" and t.horizon_sec == 660
    assert restore(t.epoch, 45, t.timezone_region) == "2099-01-02T00:00:15+08:00"
    assert restore(t.epoch, 150, t.timezone_region) == "2099-01-02T00:02:00+08:00"


def test_f15_dst_overlap_distinct_instants():
    env = build_envelope(loads_strict((ROOT / "F15/dst-overlap-distinct-instants.json").read_bytes()))
    t, s = env.payload.time, env.payload.session
    assert t.epoch.seconds_until(s.ends_at) == t.horizon_sec


def test_f02_occurrences_keep_java_ids():
    env = build_envelope(loads_strict((ROOT / "F02/occurrences.json").read_bytes()))
    tasks = env.payload.tasks
    assert len({t.task_id for t in tasks}) == len(tasks)
    assert len({t.natural_key for t in tasks}) == len(tasks)


def test_f04_cross_location_candidates_preserved():
    env = build_envelope(loads_strict((ROOT / "F04/cross-location-candidates.json").read_bytes()))
    for t in env.payload.selected_tasks():
        assert len({c.location_id for c in env.payload.candidates_of(t.task_id)}) >= 2


def test_f03_verified_fixture_uses_wire_ref_only():
    # Java 透過非 wire 的 SyntheticSelectionEvidence 核實；Python 只能檢查 ref 存在，不能核實
    case = next(c for c in CASES if c["caseId"] == "F03-optional-selected-verified")
    obj = loads_strict((ROOT / case["inputFile"]).read_bytes())
    task = next(t for t in obj["payload"]["tasks"] if t["taskId"] == "42")
    assert task["selectionEvidenceRef"] == case["syntheticSelectionEvidence"]["42"]
    assert validate_json((ROOT / case["inputFile"]).read_bytes()).status is ValidationStatus.VALID


# ---------------------------------------------------------------- canonical golden vectors

VECTORS = json.loads((ROOT / "F17/canonical-vectors.json").read_text(encoding="utf-8"))


@pytest.mark.parametrize("vec", VECTORS, ids=[v["id"] for v in VECTORS])
def test_canonical_golden_vectors(vec):
    raw = (ROOT / "F17/canonical-vectors.json").read_bytes()
    value = next(v for v in loads_strict(raw) if v["id"] == vec["id"])["value"]
    out = canonical_bytes(value)
    assert out.hex() == vec["canonicalUtf8Hex"]
    assert canonical.sha256_hex(out) == vec["sha256"]


def test_four_canonical_vectors():
    assert [v["id"] for v in VECTORS] == ["utf16-order", "nfc", "nfd", "escape"]


# ---------------------------------------------------------------- 手工可行結果（Python 尚無 result parser）

def test_f01_result_binding_to_input():
    inp = loads_strict((ROOT / "F01/normal.json").read_bytes())
    res = loads_strict((ROOT / "F01/result-feasible.json").read_bytes())
    for k in ("contractVersion", "correlationId", "snapshotId", "inputHash", "hashProfile", "snapshotHash"):
        assert res[k] == inp[k], k
    assert canonical.verify_base_revision_hash(inp["payload"], res["run"]["baseRevisionHash"])
    assert res["run"]["runId"] == inp["payload"]["run"]["runId"]
    assert res["isOfficialSchedule"] is False and res["publishStatus"] == "NOT_PUBLISHED"
    assert res["resultStatus"] == "FEASIBLE" and res["solver"]["bestBound"] is None   # 不是 OPTIMAL
    cands = {c["candidateId"]: c for c in inp["payload"]["candidates"]}
    for a in res["assignments"]:
        c = cands[a["candidateId"]]
        for k in ("taskId", "visitId", "offeringId", "checkpointId", "locationId", "runId"):
            assert a[k] == c[k], k
        assert a["endSec"] - a["startSec"] == c["durationSec"]
    assert {a["taskId"] for a in res["assignments"]} == {
        t["taskId"] for t in inp["payload"]["tasks"] if t["selectionDecision"] == "SELECTED"}


# ---------------------------------------------------------------- Python schema 與共用 schema 的結構比對

_KIND = {"id": "string", "id10": "string", "rev": "string", "text": "string", "hash": "string",
         "int": "integer", "posint": "integer", "bool": "boolean", "enum": "string", "decint": "string",
         "decimal": "string", "ts": "string"}
# 已知且已列入回報的差異（不是在此修正的項目）
KNOWN_DIFFERENCES = {
    ("payload", "required", "scenarioId"),        # Java schema 非 required
    ("payload.scenarioId", "nullable"),            # Java 不允許 null，Python 允許
}


def _types(js):
    if isinstance(js, bool):
        return {"ANY" if js else "NONE"}
    t = js.get("type")
    return set(t) if isinstance(t, list) else {t}


def _walk(js, f, path, out):
    t = _types(js)
    if "NONE" in t:
        if f.kind != "any":
            out.append((path, "java-forbids"))
        return
    if f.nullable != ("null" in t):
        out.append((path, "nullable"))
    t -= {"null"}
    if f.kind == "obj":
        props = set(js["properties"])
        if props != set(f.spec):
            out.append((path, "properties", tuple(sorted(props ^ set(f.spec)))))
        for k in set(f.spec) - set(js.get("required", [])):
            out.append((path, "required", k))
        if js.get("additionalProperties") is not False:
            out.append((path, "additionalProperties"))
        for k in props & set(f.spec):
            _walk(js["properties"][k], f.spec[k], f"{path}.{k}", out)
    elif f.kind == "arr":
        if t != {"array"}:
            out.append((path, "type"))
        _walk(js["items"], f.spec, f"{path}[]", out)
    elif f.kind in _KIND and t != {_KIND[f.kind]}:
        out.append((path, "type"))


def test_python_schema_matches_shared_input_schema():
    js = json.loads((ROOT / "schema/input.schema.json").read_text(encoding="utf-8"))
    assert set(js["properties"]) == set(wire.ENVELOPE_KEYS)
    assert set(js["required"]) == set(wire.ENVELOPE_KEYS)
    out = []
    _walk(js["properties"]["payload"], wire.PAYLOAD, "payload", out)
    assert set(out) == KNOWN_DIFFERENCES, sorted(set(out) - KNOWN_DIFFERENCES)

"""JCS-SHA256-V1 與三層 Hash（28 §5；29 F17 的 Python 本地子案）。"""
import pytest

from hc_sched.v02 import canonical
from hc_sched.v02.canonical import CanonicalError, canonical_bytes
from hc_sched.v02.wire import loads_strict
from v02_helpers import (DOC_BASE_REVISION_HASH, DOC_INPUT_HASH, DOC_SNAPSHOT_HASH, example,
                         example_result, rehash)


def test_doc_example_hashes():
    env = example()
    assert env["snapshotHash"] == DOC_SNAPSHOT_HASH
    assert env["inputHash"] == DOC_INPUT_HASH
    assert canonical.snapshot_hash(env["payload"]) == DOC_SNAPSHOT_HASH
    assert canonical.input_hash(env) == DOC_INPUT_HASH
    assert canonical.base_revision_hash(env["payload"]["revisionVector"]) == DOC_BASE_REVISION_HASH


def test_doc_result_base_revision_hash():
    res = example_result()
    payload = example()["payload"]
    assert canonical.verify_base_revision_hash(payload, res["run"]["baseRevisionHash"])
    assert not canonical.verify_base_revision_hash(payload, "0" * 64)
    assert res["inputHash"] == DOC_INPUT_HASH and res["snapshotHash"] == DOC_SNAPSHOT_HASH


def test_rfc8785_property_sorting_utf16():
    # RFC 8785 §3.2.3 排序範例
    obj = loads_strict('{"\\u20ac":"Euro Sign","\\r":"Carriage Return","\\ufb33":"Hebrew Letter Dalet With Dagesh",'
                       '"1":"One","\\ud83d\\ude00":"Emoji: Grinning Face","\\u0080":"Control",'
                       '"\\u00f6":"Latin Small Letter O With Diaeresis"}')
    out = canonical_bytes(obj).decode("utf-8")
    order = ["Carriage Return", "One", "Control", "Latin Small", "Euro Sign", "Emoji", "Hebrew"]
    pos = [out.index(x) for x in order]
    assert pos == sorted(pos)


def test_utf16_order_differs_from_codepoint_order():
    obj = {"\U0001F600": 1, "": 2}
    assert canonical_bytes(obj) == '{"\U0001F600":1,"":2}'.encode("utf-8")
    assert sorted(obj) == ["", "\U0001F600"]   # Python code point 順序相反


def test_rfc8785_string_escaping():
    obj = loads_strict('{"string":"\\u20ac$\\u000F\\u000aA\'\\u0042\\u0022\\u005c\\\\\\"\\/","literals":[null,true,false]}')
    assert canonical_bytes(obj) == '{"literals":[null,true,false],"string":"€$\\u000f\\nA\'B\\"\\\\\\\\\\"/"}'.encode("utf-8")


def test_escape_equivalent_strings_same_bytes_and_no_normalization():
    a = loads_strict('"\\u00e9"')
    b = loads_strict('"é"')
    assert canonical_bytes(a) == canonical_bytes(b)
    nfc, nfd = "é", "é"
    assert canonical_bytes(nfc) != canonical_bytes(nfd)


def test_key_reorder_same_array_reorder_different():
    assert canonical.H({"a": 1, "b": [1, 2]}) == canonical.H({"b": [1, 2], "a": 1})
    assert canonical.H({"a": [1, 2]}) != canonical.H({"a": [2, 1]})


@pytest.mark.parametrize("value,code", [
    (1.0, "VALUE_TYPE_UNSUPPORTED"),
    ("\ud800", "LONE_SURROGATE"),
    ({"\udc00": 1}, "LONE_SURROGATE"),
    (2 ** 53, "INTEGER_OUT_OF_RANGE"),
])
def test_canonical_rejects(value, code):
    with pytest.raises(CanonicalError) as exc:
        canonical_bytes(value)
    assert exc.value.code == code


def test_control_char_escape_lowercase():
    assert canonical_bytes("\x0f\x1f\x7f") == b'"\\u000f\\u001f\x7f"'


# ---- 29 §6 F17 變更矩陣 ----

def _hashes(env):
    rehash(env)
    return env["snapshotHash"], env["inputHash"], canonical.base_revision_hash(env["payload"]["revisionVector"])


BASE = None


def _base():
    global BASE
    if BASE is None:
        BASE = _hashes(example())
    return BASE


@pytest.mark.parametrize("mut", [
    lambda e: e["payload"]["run"].update(runId="901"),
    lambda e: e["payload"]["run"]["solverLimits"].update(wallTimeSec=20),
    lambda e: e["payload"]["candidates"][0].update(candidateId="199"),
    lambda e: e["payload"]["objective"]["components"][1].update(weight="3"),
    lambda e: e["payload"]["effectiveOfferWindows"][0].update(endSec=3599),
    lambda e: e["payload"].update(scenarioId="SYN-OTHER"),
    lambda e: e.update(correlationId="SYN-REQUEST-2"),
])
def test_input_only_changes(mut):
    env = example()
    mut(env)
    snap, inp, base = _hashes(env)
    assert snap == _base()[0]
    assert inp != _base()[1]
    assert base == _base()[2]


@pytest.mark.parametrize("mut", [
    lambda e: e["payload"]["tasks"][0].update(rowVersion="2"),
    lambda e: e["payload"]["visits"][0]["demandSource"].update(generation="2"),
    lambda e: e["payload"]["travelEdges"][2].update(selectedSec=46, maxSec=46),
])
def test_fact_changes_change_both(mut):
    env = example()
    mut(env)
    snap, inp, base = _hashes(env)
    assert snap != _base()[0] and inp != _base()[1]
    assert base == _base()[2]          # baseRevisionHash 只隨 revisionVector 變


def test_revision_vector_change_changes_all_three():
    env = example()
    env["payload"]["revisionVector"]["stateRev"] = "8"
    snap, inp, base = _hashes(env)
    assert snap != _base()[0] and inp != _base()[1] and base != _base()[2]


def test_changing_snapshot_hash_changes_input_hash():
    env = example()
    env["snapshotHash"] = "0" * 64
    assert canonical.input_hash(env) != DOC_INPUT_HASH


def test_input_hash_ignores_own_value():
    env = example()
    env["inputHash"] = "f" * 64
    assert canonical.input_hash(env) == DOC_INPUT_HASH

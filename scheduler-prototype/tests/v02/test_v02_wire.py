"""嚴格 JSON 解析與型別層（28 §2、§5.2；29 F17／F22／F28 的 Python 本地子案）。"""
import json

import pytest

from hc_sched.v02.issues import Category, FailureCode
from hc_sched.v02.wire import WireError, check_envelope, loads_strict
from v02_helpers import INPUT_PATH, by_id, example


def codes(issues):
    return {i.code for i in issues}


def test_doc_example_passes_type_layer():
    obj = loads_strict(INPUT_PATH.read_bytes())
    assert check_envelope(obj) == []


@pytest.mark.parametrize("text,code", [
    ('{"a":1,"a":2}', "DUPLICATE_KEY"),
    ('{"a":1,"\\u0061":2}', "DUPLICATE_KEY"),          # escape 後同名
    ('{"a":NaN}', "NON_FINITE_NUMBER"),
    ('{"a":Infinity}', "NON_FINITE_NUMBER"),
    ('{"a":-Infinity}', "NON_FINITE_NUMBER"),
    ('{"a":1.0}', "NON_INTEGER_NUMBER"),
    ('{"a":1e0}', "NON_INTEGER_NUMBER"),
    ('{"a":-0}', "NON_INTEGER_NUMBER"),
    ('{"a":9007199254740992}', "INTEGER_OUT_OF_RANGE"),
    ('{"a":"\\ud800"}', "LONE_SURROGATE"),
    ('{"\\udc00":1}', "LONE_SURROGATE"),
    ('{"a":01}', "JSON_SYNTAX"),
    ('{"a":1,}', "JSON_SYNTAX"),
])
def test_strict_parse_rejections(text, code):
    with pytest.raises(WireError) as exc:
        loads_strict(text.encode("utf-8"))
    assert exc.value.code == code


def test_bom_invalid_utf8_and_size():
    with pytest.raises(WireError) as e1:
        loads_strict(b"\xef\xbb\xbf{}")
    assert e1.value.code == "BOM_NOT_ALLOWED"
    with pytest.raises(WireError) as e2:
        loads_strict(b'{"a":"\xff"}')
    assert e2.value.code == "INVALID_UTF8"
    with pytest.raises(WireError) as e3:
        loads_strict(b"[" + b"0," * 100 + b"0]", max_bytes=50)
    assert e3.value.code == "PAYLOAD_TOO_LARGE"


def test_max_safe_integer_accepted():
    assert loads_strict('{"a":9007199254740991}')["a"] == 9007199254740991


def _check(mut):
    env = example()
    mut(env)
    return check_envelope(env)


def test_unknown_contract_version_stops_with_unsupported_contract():
    issues = _check(lambda e: e.update(contractVersion="hc-scheduler/0.1"))
    assert len(issues) == 1
    assert issues[0].code == "UNSUPPORTED_CONTRACT_VERSION"
    assert issues[0].failure_code is FailureCode.UNSUPPORTED_CONTRACT
    issues = _check(lambda e: e.update(hashProfile="SHA256-SORTKEYS"))
    assert issues[0].failure_code is FailureCode.UNSUPPORTED_CONTRACT


def test_envelope_keys_are_exact():
    assert "UNKNOWN_FIELD" in codes(_check(lambda e: e.update(extra=1)))
    iss = _check(lambda e: e.pop("inputHash"))
    assert {(i.code, i.category) for i in iss} == {("FIELD_MISSING", Category.DATA_INCOMPLETE)}
    iss = _check(lambda e: e.update(snapshotId=None))
    assert {(i.code, i.category) for i in iss} == {("NULL_NOT_ALLOWED", Category.DATA_INCOMPLETE)}
    assert "HASH_FORMAT_INVALID" in codes(_check(lambda e: e.update(inputHash=e["inputHash"].upper())))


def test_unknown_payload_field_is_invalid_and_missing_key_is_incomplete():
    iss = _check(lambda e: e["payload"]["tasks"][0].update(priority=1))
    assert [i.category for i in iss if i.code == "UNKNOWN_FIELD"] == [Category.INPUT_INVALID]
    iss = _check(lambda e: e["payload"]["tasks"][0].pop("latestEndSec"))
    assert {(i.code, i.category) for i in iss} == {("FIELD_MISSING", Category.DATA_INCOMPLETE)}
    iss = _check(lambda e: e["payload"].pop("candidates"))
    assert {(i.code, i.category) for i in iss} == {("FIELD_MISSING", Category.DATA_INCOMPLETE)}


def test_null_semantics():
    # 可 null 的欄位：已確認不適用
    assert _check(lambda e: e["payload"]["visits"][0].update(releaseSec=None, dueSec=None)) == []
    # 不可 null：未知值 → DATA_INCOMPLETE
    iss = _check(lambda e: e["payload"]["tasks"][0].update(variantCode=None))
    assert {(i.code, i.category) for i in iss} == {("NULL_NOT_ALLOWED", Category.DATA_INCOMPLETE)}


@pytest.mark.parametrize("mut,code", [
    (lambda p: p["capacityWindows"][0].update(startSec=True), "TYPE_INVALID"),        # bool 冒充 int
    (lambda p: p["tasks"][0].update(required="false"), "TYPE_INVALID"),               # 字串冒充 bool
    (lambda p: p["tasks"][0].update(required=0), "TYPE_INVALID"),
    (lambda p: p["capacityWindows"][0].update(capacity=0), "INTEGER_OUT_OF_RANGE"),
    (lambda p: p["offerings"][0].update(durationSec=0), "INTEGER_OUT_OF_RANGE"),
    (lambda p: p["travelEdges"][2].update(selectedSec=-1), "INTEGER_OUT_OF_RANGE"),
    (lambda p: p["tasks"][0].update(taskId=40), "TYPE_INVALID"),                      # ID 不是數字
    (lambda p: p["tasks"][0].update(taskId="040"), "ID_FORMAT_INVALID"),
    (lambda p: p["tasks"][0].update(taskId="0"), "ID_FORMAT_INVALID"),
    (lambda p: p["tasks"][0].update(taskId="1" * 20), "ID_FORMAT_INVALID"),
    (lambda p: p["tasks"][0].update(occurrenceNo="1" * 11), "ID_FORMAT_INVALID"),
    (lambda p: p["tasks"][0].update(rowVersion="01"), "ID_FORMAT_INVALID"),
    (lambda p: p["tasks"][0].update(variantCode="HEAD"), "ENUM_INVALID"),
    (lambda p: p["visits"][0].update(subjectRef="SYN\n1"), "TEXT_INVALID"),
    (lambda p: p["visits"][0]["demandSource"].update(policyHash="A" * 64), "HASH_FORMAT_INVALID"),
    (lambda p: p["objective"]["components"][0].update(weight="1.5"), "DECIMAL_FORMAT_INVALID"),
    (lambda p: p["objective"]["components"][0].update(weight=1), "TYPE_INVALID"),
    (lambda p: p["run"]["solverLimits"].update(maxDeterministicTime="NaN"), "DECIMAL_FORMAT_INVALID"),
])
def test_strict_types(mut, code):
    iss = _check(lambda e: mut(e["payload"]))
    assert code in codes(iss)
    assert all(i.category is Category.INPUT_INVALID for i in iss if i.code == code)


def test_large_ids_stay_strings():
    env = example()
    assert env["payload"]["session"]["sessionId"] == "9007199254740993"   # 超過 2^53，仍是合法字串
    env["payload"]["tasks"][0]["taskId"] = "9999999999999999999"           # NUMBER(19) 上限
    assert check_envelope(env) == []


def test_zero_travel_explicit_is_valid():
    env = example()
    edge = by_id(env["payload"]["travelEdges"], "travelId", "70")
    assert edge["selectedSec"] == 0
    assert check_envelope(env) == []


@pytest.mark.parametrize("field,value,code", [
    ("epochAt", "2099-01-02T00:00:00.1234567+08:00", "TIME_PRECISION_UNSUPPORTED"),
    ("epochAt", "2099-01-02T00:00:00.1234560+08:00", "TIME_PRECISION_UNSUPPORTED"),  # 第 7 位是 0 也拒絕
    ("epochAt", "2099-01-02T00:00:00.123456", "TIMESTAMP_INVALID"),                   # 缺 offset
    ("epochAt", "2099-01-02T00:00:00z", "TIMESTAMP_INVALID"),
    ("epochAt", "2099-01-02T00:00:60+08:00", "TIMESTAMP_INVALID"),
    ("epochAt", "2099-02-30T00:00:00+08:00", "TIMESTAMP_INVALID"),
])
def test_timestamp_lexical(field, value, code):
    iss = _check(lambda e: e["payload"]["time"].update({field: value}))
    assert code in codes(iss)


def test_seven_digit_fraction_rejected_in_session_and_captured_at():
    for fn in (lambda p: p["session"].update(endsAt="2099-01-02T01:00:00.1234560+08:00"),
               lambda p: p.update(capturedAt="2099-01-01T15:59:00.0000000Z")):
        assert "TIME_PRECISION_UNSUPPORTED" in codes(_check(lambda e: fn(e["payload"])))


def test_row_limit():
    env = example()
    env["payload"]["locations"] = [{"locationId": str(i), "rulesetId": "2"} for i in range(1, 20002)]
    assert "RESOURCE_LIMIT_EXCEEDED" in codes(check_envelope(env))


def test_raw_text_roundtrip_is_not_required_for_parse():
    # 同一 JSON 不同空白／key 順序可解析成同一物件
    a = loads_strict(INPUT_PATH.read_bytes())
    b = loads_strict(json.dumps(a, sort_keys=True))
    assert a == b


def test_string_length_follows_shared_schema_512():
    assert _check(lambda e: e["payload"]["visits"][0].update(subjectRef="S" * 512)) == []
    assert "TEXT_INVALID" in codes(_check(lambda e: e["payload"]["visits"][0].update(subjectRef="S" * 513)))
    assert _check(lambda e: e.update(correlationId="C" * 512)) == []
    assert "TEXT_INVALID" in codes(_check(lambda e: e.update(correlationId="C" * 513)))



@pytest.mark.parametrize("value,ok", [
    ("\U0001F600" * 512, True),          # 512 個非 BMP scalar（Java UTF-16 為 1024 code units）
    ("\U0001F600" * 513, False),
    ("SYN\u0085X", False),               # C1 控制字元
    ("SYN\u007fX", False),               # DEL
    ("\u3000\u2028 \t", False),          # 純 White_Space（固定集合）
    ("\u200b", True),                    # ZERO WIDTH SPACE 不在 White_Space 集合
    (" SYN ", True),                      # 前後空白保留，不 trim
    ("e\u0301", True),                   # 不 normalize
])
def test_wire_string_rules(value, ok):
    iss = _check(lambda e: e["payload"]["visits"][0].update(subjectRef=value))
    assert (iss == []) is ok, iss

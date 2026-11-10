"""時間基準（28 §3.1；29 F13／F14／F15／F28 的 Python 本地子案）。"""
import pytest

from hc_sched.v02.timebase import (TimeError, TimeScale, check_offset_matches_region, lossless_scale,
                                   parse_timestamp, region_offset_sec, restore)


def test_microsecond_epoch_integer_seconds():
    a = parse_timestamp("2099-01-02T00:00:00.123456+08:00")
    b = parse_timestamp("2099-01-02T01:00:00.123456+08:00")
    assert a.seconds_until(b) == 3600
    assert a.fraction_digits == 6


def test_f14_non_integer_second_difference_rejected():
    a = parse_timestamp("2099-01-02T00:00:00.123456+08:00")
    b = parse_timestamp("2099-01-02T00:01:45.123457+08:00")
    with pytest.raises(TimeError) as exc:
        a.seconds_until(b)
    assert exc.value.code == "TIME_PRECISION_UNSUPPORTED"


@pytest.mark.parametrize("raw", ["2099-01-02T00:00:00.1234567+08:00", "2099-01-02T00:00:00.1234560+08:00",
                                 "2099-01-02T00:00:00.0000000Z"])
def test_f28_more_than_six_digits_rejected_before_parsing(raw):
    with pytest.raises(TimeError) as exc:
        parse_timestamp(raw)
    assert exc.value.code == "TIME_PRECISION_UNSUPPORTED"


@pytest.mark.parametrize("raw", ["2099-01-02 00:00:00+08:00", "2099-01-02T00:00:00", "0000-01-01T00:00:00Z",
                                 "2099-01-02T24:00:00Z", "2099-01-02T00:00:00+08", "2099-01-02T00:00:00.Z"])
def test_invalid_lexical(raw):
    with pytest.raises(TimeError) as exc:
        parse_timestamp(raw)
    assert exc.value.code == "TIMESTAMP_INVALID"


def test_f13_cross_midnight():
    epoch = parse_timestamp("2099-01-01T23:59:30+08:00")
    end = parse_timestamp("2099-01-02T00:10:30+08:00")
    assert epoch.seconds_until(end) == 660
    assert restore(epoch, 45, "Asia/Taipei") == "2099-01-02T00:00:15+08:00"
    assert restore(epoch, 150, "Asia/Taipei") == "2099-01-02T00:02:00+08:00"


def test_restore_keeps_epoch_precision():
    epoch = parse_timestamp("2099-01-02T00:00:00.123456+08:00")
    assert restore(epoch, 105, "Asia/Taipei") == "2099-01-02T00:01:45.123456+08:00"
    assert parse_timestamp(restore(epoch, 105, "Asia/Taipei")).instant_us == epoch.instant_us + 105_000_000


def test_f15_same_instant_z_and_offset():
    a = parse_timestamp("2099-01-01T16:00:00Z")
    b = parse_timestamp("2099-01-02T00:00:00+08:00")
    assert a.instant_us == b.instant_us and a.raw != b.raw
    check_offset_matches_region("Asia/Taipei", b)
    with pytest.raises(TimeError):
        check_offset_matches_region("Asia/Taipei", a)       # Z 不是台北當刻 offset


def test_f15_dst_repeated_hour():
    ny = "America/New_York"
    edt = parse_timestamp("2026-11-01T01:30:00-04:00")
    est = parse_timestamp("2026-11-01T01:30:00-05:00")
    check_offset_matches_region(ny, edt)
    check_offset_matches_region(ny, est)
    assert edt.seconds_until(est) == 3600


@pytest.mark.parametrize("raw", ["2026-03-08T02:30:00-05:00", "2026-03-08T02:30:00-04:00"])
def test_f15_dst_nonexistent_local_time_rejected(raw):
    with pytest.raises(TimeError) as exc:
        check_offset_matches_region("America/New_York", parse_timestamp(raw))
    assert exc.value.code == "TIMEZONE_OFFSET_MISMATCH"


def test_restore_uses_offset_at_that_instant_across_dst():
    epoch = parse_timestamp("2026-11-01T01:00:00-04:00")
    assert restore(epoch, 3600, "America/New_York") == "2026-11-01T01:00:00-05:00"
    assert region_offset_sec("America/New_York", epoch) == -4 * 3600


def test_unknown_region():
    with pytest.raises(TimeError) as exc:
        check_offset_matches_region("Mars/Olympus", parse_timestamp("2099-01-01T00:00:00Z"))
    assert exc.value.code == "TIMEZONE_REGION_UNKNOWN"


def test_lossless_scale_interface():
    assert lossless_scale([300, 600, 180, 0]).unit == 60
    assert lossless_scale([105, 45, 75]).unit == 15
    assert lossless_scale([]).unit == 1
    s = TimeScale(60)
    assert s.to_model(600) == 10 and s.to_wire(10) == 600
    with pytest.raises(TimeError) as exc:
        s.to_model(105)                        # 105 秒不能變成 2 分鐘
    assert exc.value.code == "TIME_SCALE_NOT_LOSSLESS"
    with pytest.raises(ValueError):
        lossless_scale([True])

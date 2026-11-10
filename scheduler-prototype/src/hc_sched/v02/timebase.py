"""v0.2 時間基準：含 offset 的 timestamp、整數秒偏移、無損還原（28 §3.1）。

- wire 格式固定：YYYY-MM-DDTHH:mm:ss[.1–6 位小數](Z|±HH:mm)，年份 0001–9999，秒 00–59。
- 先檢查原始字串再解析；小數超過 6 位（即使第 7 位是 0）一律 TIME_PRECISION_UNSUPPORTED。
  不使用 datetime.fromisoformat，因為 Python 3.11+ 會把超過 6 位的小數靜默截斷。
- 所有運算以整數微秒（Instant）進行，沒有 round／floor／ceil。
- 跨午夜、跨 offset 變化一律用 Instant 差，不做 HH:mm 相減。
"""
from __future__ import annotations

import math
import re
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Iterable

_TS_RE = re.compile(
    r"^(?P<y>\d{4})-(?P<mo>\d{2})-(?P<d>\d{2})T(?P<h>\d{2}):(?P<mi>\d{2}):(?P<s>\d{2})"
    r"(?:\.(?P<frac>\d+))?(?P<tz>Z|[+-]\d{2}:\d{2})$"
)
_US_PER_SEC = 1_000_000
_EPOCH_1970 = datetime(1970, 1, 1, tzinfo=timezone.utc)
MAX_FRACTION_DIGITS = 6


class TimeError(ValueError):
    """code 為 TIMESTAMP_INVALID、TIME_PRECISION_UNSUPPORTED、TIMEZONE_* 等。"""

    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code


@dataclass(frozen=True)
class Timestamp:
    raw: str                 # 原始字串（snapshot 保留，不為 hash 改寫）
    instant_us: int          # 距 1970-01-01T00:00:00Z 的整數微秒
    offset_sec: int          # wire 上宣告的 UTC offset（秒）
    fraction_digits: int     # 原始小數位數（0–6）

    def seconds_until(self, other: "Timestamp") -> int:
        """other − self，必須恰為整數秒，否則 TIME_PRECISION_UNSUPPORTED。"""
        diff = other.instant_us - self.instant_us
        if diff % _US_PER_SEC != 0:
            raise TimeError("TIME_PRECISION_UNSUPPORTED",
                            "兩個時間的差不是整數秒；不得捨入")
        return diff // _US_PER_SEC

    def to_datetime_utc(self) -> datetime:
        return _EPOCH_1970 + timedelta(microseconds=self.instant_us)


def parse_timestamp(raw: object) -> Timestamp:
    if not isinstance(raw, str):
        raise TimeError("TIMESTAMP_INVALID", "timestamp 必須是字串")
    m = _TS_RE.match(raw)
    if not m:
        raise TimeError("TIMESTAMP_INVALID", "timestamp 格式必須為 YYYY-MM-DDTHH:mm:ss[.ffffff](Z|±HH:mm)")
    frac = m.group("frac") or ""
    if len(frac) > MAX_FRACTION_DIGITS:
        raise TimeError("TIME_PRECISION_UNSUPPORTED", "小數秒最多 6 位，超過一律拒絕（不截斷）")
    y, mo, d = int(m.group("y")), int(m.group("mo")), int(m.group("d"))
    h, mi, s = int(m.group("h")), int(m.group("mi")), int(m.group("s"))
    if not 1 <= y <= 9999:
        raise TimeError("TIMESTAMP_INVALID", "年份需為 0001–9999")
    if s > 59:
        raise TimeError("TIMESTAMP_INVALID", "秒需為 00–59（不支援 leap second）")
    tz = m.group("tz")
    if tz == "Z":
        offset = 0
    else:
        oh, om = int(tz[1:3]), int(tz[4:6])
        if oh > 23 or om > 59:
            raise TimeError("TIMESTAMP_INVALID", "offset 超出範圍")
        offset = (oh * 3600 + om * 60) * (1 if tz[0] == "+" else -1)
    micro = int(frac.ljust(MAX_FRACTION_DIGITS, "0")) if frac else 0
    try:
        local = datetime(y, mo, d, h, mi, s, micro, tzinfo=timezone(timedelta(seconds=offset)))
    except ValueError as exc:
        raise TimeError("TIMESTAMP_INVALID", f"日期或時間不存在：{exc}") from exc
    delta = local - _EPOCH_1970
    instant_us = (delta.days * 86400 + delta.seconds) * _US_PER_SEC + delta.microseconds
    return Timestamp(raw, instant_us, offset, len(frac))


def zone(region: str):
    """取得 IANA 時區；Windows 需安裝 tzdata 套件。"""
    from zoneinfo import ZoneInfo, ZoneInfoNotFoundError
    try:
        return ZoneInfo(region)
    except (ZoneInfoNotFoundError, ValueError) as exc:
        raise TimeError("TIMEZONE_REGION_UNKNOWN", f"無法辨識 timezoneRegion：{exc}") from exc


def region_offset_sec(region: str, ts: Timestamp) -> int:
    """該 Instant 在 region 的實際 UTC offset（秒）。"""
    local = ts.to_datetime_utc().astimezone(zone(region))
    off = local.utcoffset()
    assert off is not None
    return int(off.total_seconds())


def check_offset_matches_region(region: str, ts: Timestamp) -> None:
    """wire offset 必須等於 region 在該刻的 offset；可同時擋下不存在或矛盾的當地時間。"""
    actual = region_offset_sec(region, ts)
    if actual != ts.offset_sec:
        raise TimeError("TIMEZONE_OFFSET_MISMATCH",
                        f"offset {ts.offset_sec}s 與 timezoneRegion 在該時刻的 {actual}s 不一致")


def restore(epoch: Timestamp, offset_sec: int, region: str) -> str:
    """把相對秒還原為含 offset 的 timestamp：同一 Instant、原 epoch 小數精度、依該刻 region offset。"""
    if offset_sec < 0:
        raise TimeError("NEGATIVE_OFFSET_UNSUPPORTED", "本 profile 不支援負 offset")
    instant_us = epoch.instant_us + offset_sec * _US_PER_SEC
    utc = _EPOCH_1970 + timedelta(microseconds=instant_us)
    local = utc.astimezone(zone(region))
    off = int(local.utcoffset().total_seconds())
    base = local.strftime("%Y-%m-%dT%H:%M:%S")
    if epoch.fraction_digits:
        frac = f"{local.microsecond:06d}"[: epoch.fraction_digits]
        base += "." + frac
    if off == 0 and epoch.raw.endswith("Z"):
        return base + "Z"
    sign = "+" if off >= 0 else "-"
    h, rem = divmod(abs(off), 3600)
    return f"{base}{sign}{h:02d}:{rem // 60:02d}"


# ---- 無損 GCD 縮放（預留介面；第一階段尚未接入求解模型） ----

@dataclass(frozen=True)
class TimeScale:
    """以 unit 秒為模型單位。只接受可整除的值，保證可逆；unit=1 即不縮放。"""

    unit: int = 1

    def __post_init__(self) -> None:
        if not isinstance(self.unit, int) or isinstance(self.unit, bool) or self.unit < 1:
            raise ValueError("unit 必須是正整數")

    def to_model(self, seconds: int) -> int:
        if seconds % self.unit != 0:
            raise TimeError("TIME_SCALE_NOT_LOSSLESS", f"{seconds} 秒不能被 {self.unit} 整除")
        return seconds // self.unit

    def to_wire(self, units: int) -> int:
        return units * self.unit


def lossless_scale(values: Iterable[int]) -> TimeScale:
    """所有時間量的最大公因數；全為 0 或空時回 unit=1。"""
    g = 0
    for v in values:
        if not isinstance(v, int) or isinstance(v, bool) or v < 0:
            raise ValueError("時間量必須是非負整數")
        g = math.gcd(g, v)
    return TimeScale(g or 1)

"""v0.2 可重現合成排程情境產生器（SYNTHETIC，只供測試與 benchmark）。

所有資料都是虛構的：dataClass=SYNTHETIC、approvalStatus=SYNTHETIC_TEST_ONLY、
subjectRef／reference 一律 SYN- 前綴。不讀任何真實病人、站點或院內資料。
同一組 (n, seed, 參數) 必定產生 byte-identical 的 input（只用 random.Random(seed)）。

合成假設（PROTOTYPE_ONLY，不代表任何醫院）
  樓層   1F 101 報到／診間、102 量測、103 抽血與尿液；2F 201..203；3F 301..303
  移動   WALK、有向：同位置 0；同樓層 60；上樓每層 240＋60；下樓每層 180＋60（上下不對稱）
  檢查   12 種（不是 28 類全套）；每人只排明確 SELECTED 的項目；報到為 FIRST、醫師諮詢為 LAST
  容量   各 station 明確給 capacityWindows；ECG-A 前 1 小時容量 2 之後 1；腹超-A 有休息空窗；
         抽血 600 秒後才開
  HARD   FIRST／LAST 由「Java 展開」為 PRECEDENCE；抽血 END → 腹超 START；
         報到 END → 尿液 START 必須在 maxLag 內
  SOFT   每人一條 END_BY（醫師諮詢結束目標）；目標 = MAKESPAN + Σ END_BY（權重皆 1）
"""
from __future__ import annotations

import random
from dataclasses import dataclass

from builders import make_input

# ---- 站點與位置 ----
LOCATIONS = ["101", "102", "103", "201", "202", "203", "301", "302", "303"]
UP_PER_FLOOR, DOWN_PER_FLOOR, SAME_FLOOR = 240, 180, 60


def travel_sec(a: str, b: str) -> int:
    if a == b:
        return 0
    fa, fb = int(a[0]), int(b[0])
    if fa == fb:
        return SAME_FLOOR
    return SAME_FLOOR + (UP_PER_FLOOR * (fb - fa) if fb > fa else DOWN_PER_FLOOR * (fa - fb))


# examDefId: (代碼, flowRole, 選取機率, [(offeringId, checkpointId, locationId, durationSec)])
EXAMS: dict[str, tuple[str, str, float, list[tuple[str, str, str, int]]]] = {
    "1":  ("REG", "FIRST", 1.0, [("501", "601", "101", 180)]),
    "2":  ("HW", "NORMAL", 0.9, [("502", "602", "102", 120)]),
    "3":  ("BP", "NORMAL", 0.9, [("503", "603", "102", 120)]),
    "4":  ("BLOOD", "NORMAL", 0.9, [("504", "604", "103", 300)]),
    "5":  ("URINE", "NORMAL", 0.8, [("505", "605", "103", 180)]),
    "6":  ("ECG", "NORMAL", 0.6, [("506", "606", "201", 300), ("516", "616", "202", 360)]),
    "7":  ("VISION", "NORMAL", 0.6, [("507", "607", "202", 240)]),
    "8":  ("HEARING", "NORMAL", 0.4, [("508", "608", "203", 300)]),
    "9":  ("XRAY", "NORMAL", 0.6, [("509", "609", "301", 300)]),
    "10": ("US", "NORMAL", 0.4, [("510", "610", "302", 900), ("520", "620", "303", 1080)]),
    "11": ("BMD", "NORMAL", 0.25, [("511", "611", "303", 600)]),
    "12": ("CONSULT", "LAST", 1.0, [("512", "612", "101", 300)]),
}
REG, BLOOD, URINE, US, CONSULT = "1", "4", "5", "10", "12"
URINE_MAX_LAG = 5400


def capacity(horizon: int) -> dict[str, list[tuple[int, int, int]]]:
    cap = {"601": [(0, horizon, 3)], "602": [(0, horizon, 2)], "603": [(0, horizon, 2)],
           "604": [(600, horizon, 2)], "605": [(0, horizon, 2)],
           "606": [(0, 3600, 2), (3600, horizon, 1)], "616": [(0, horizon, 1)],
           "607": [(0, horizon, 1)], "608": [(0, horizon, 1)], "609": [(0, horizon, 1)],
           "610": [(0, 7200, 1), (7800, horizon, 1)], "620": [(0, horizon, 1)],
           "611": [(0, horizon, 1)], "612": [(0, horizon, 2)]}
    return cap


@dataclass(frozen=True)
class Params:
    n: int
    seed: int
    horizon: int = 21600                  # 6 小時
    arrival_gap: int = 120                # 每位受檢者報到間隔
    wall_time: int = 60
    workers: int = 1
    solver_seed: int = 1
    det_time: str | None = None           # maxDeterministicTime（可重現的停止條件）
    unselected_ratio: float = 0.5         # 未選項目以 UNDECIDED／EXCLUDED task 形式出現的比例
    odd_second: bool = False              # True：把一條移動加 1 秒，使 GCD 退化為 1


def generate(prm: Params) -> tuple[dict, dict]:
    """回傳 (input envelope dict, 情境摘要)。"""
    rng = random.Random(prm.seed * 1_000_003 + prm.n)
    stations = {cp: loc for (_, _, _, offs) in EXAMS.values() for (_, cp, loc, _) in offs}
    offerings = {o: (e, cp, d) for e, (_, _, _, offs) in EXAMS.items() for (o, cp, _, d) in offs}
    exams = {e: role for e, (_, role, _, _) in EXAMS.items()}
    travel = {(a, b): travel_sec(a, b) for a in LOCATIONS for b in LOCATIONS}
    if prm.odd_second:
        travel[("102", "103")] += 1

    visits, tasks, constraints, soft, comps = [], [], [], [], [("MAKESPAN", 1)]
    tid, cid, pid = 10000, 70000, 80000
    selected_count = 0
    for i in range(prm.n):
        vid = str(2000 + i)
        release = i * prm.arrival_gap
        visits.append(dict(visitId=vid, subjectRef=f"SYN-SUBJECT-{prm.seed}-{i + 1}", init="101",
                           at=release, release=release, due=prm.horizon))
        chosen: dict[str, str] = {}
        ideal = 0
        for e, (_, role, prob, offs) in EXAMS.items():
            if role != "NORMAL" or rng.random() < prob:
                chosen[e] = str(tid)
                tasks.append(dict(taskId=str(tid), visitId=vid, exam=e))
                ideal += min(d for (_, _, _, d) in offs)
            elif rng.random() < prm.unselected_ratio:     # 明確不排的選做項目
                decision = "EXCLUDED" if rng.random() < 0.5 else "UNDECIDED"
                tasks.append(dict(taskId=str(tid), visitId=vid, exam=e, required=False, decision=decision))
            tid += 1
        selected_count += len(chosen)

        def hard(a, b, fa="END", ta="START", mn=0, mx=None):
            nonlocal cid
            constraints.append((str(cid), chosen[a], chosen[b], fa, ta, mn, mx))
            cid += 1
        for e in chosen:                                   # Java 展開後的 FIRST／LAST
            if e not in (REG, CONSULT):
                hard(REG, e)
                hard(e, CONSULT)
        hard(REG, CONSULT)
        if BLOOD in chosen and US in chosen:
            hard(BLOOD, US)
        if URINE in chosen:
            hard(REG, URINE, mx=URINE_MAX_LAG)
        target = release + ideal + 600
        soft.append((str(pid), [chosen[CONSULT]], min(target, prm.horizon)))
        comps.append((f"END_BY:{pid}", 1))
        pid += 1

    env = make_input(locations=LOCATIONS, stations=stations, exams=exams, offerings=offerings,
                     capacity=capacity(prm.horizon), visits=visits, tasks=tasks, travel=travel,
                     constraints=constraints, soft=soft, components=comps, wall_time=prm.wall_time,
                     workers=prm.workers, seed=prm.solver_seed, horizon=prm.horizon, det_time=prm.det_time,
                     scenario_id=f"SYN-BENCH-N{prm.n}-S{prm.seed}")
    p = env["payload"]
    summary = {
        "scenarioId": p["scenarioId"], "subjects": prm.n, "instanceSeed": prm.seed,
        "selectedTasks": selected_count, "unselectedTasks": len(tasks) - selected_count,
        "candidates": len(p["candidates"]), "hardConstraints": len(constraints),
        "softPreferences": len(soft), "stations": len(stations), "locations": len(LOCATIONS),
        "horizonSec": prm.horizon, "trivialMakespanLowerBound": trivial_makespan_lb(env),
    }
    return env, summary


def trivial_makespan_lb(env: dict) -> int:
    """與求解器無關的下界：max(每人 release + 所選項目最短時長總和, 每 station 類別的負載下界)。"""
    p = env["payload"]
    by_task: dict[str, int] = {}
    for c in p["candidates"]:
        by_task[c["taskId"]] = min(by_task.get(c["taskId"], c["durationSec"]), c["durationSec"])
    rel = {v["visitId"]: v["releaseSec"] for v in p["visits"]}
    per_visit: dict[str, int] = {}
    for t in p["tasks"]:
        if t["taskId"] in by_task:
            per_visit[t["visitId"]] = per_visit.get(t["visitId"], 0) + by_task[t["taskId"]]
    return max(rel[v] + s for v, s in per_visit.items())


# ---------------------------------------------------------------- 負面情境（小型、證據明確）

def _mini(subject_exams: list[list[str]], *, horizon=3600, cap_override=None, due=None, extra_hard=()):
    """少量受檢者、指定項目的小情境；回傳 env。"""
    stations = {cp: loc for (_, _, _, offs) in EXAMS.values() for (_, cp, loc, _) in offs}
    offerings = {o: (e, cp, d) for e, (_, _, _, offs) in EXAMS.items() for (o, cp, _, d) in offs}
    cap = capacity(horizon)
    cap = {k: [(s, min(e, horizon), c) for s, e, c in v if s < horizon] for k, v in cap.items()}
    cap.update(cap_override or {})
    visits, tasks, cons, tid, cid = [], [], [], 10000, 70000
    ids: list[dict[str, str]] = []
    for i, ex in enumerate(subject_exams):
        vid = str(2000 + i)
        visits.append(dict(visitId=vid, subjectRef=f"SYN-NEG-{i + 1}", init="101", at=0, release=0,
                           due=horizon if due is None else due))
        m = {}
        for e in ex:
            m[e] = str(tid)
            tasks.append(dict(taskId=str(tid), visitId=vid, exam=e))
            tid += 1
        for e in m:
            if e not in (REG, CONSULT):
                if REG in m:
                    cons.append((str(cid), m[REG], m[e], "END", "START", 0, None)); cid += 1
                if CONSULT in m:
                    cons.append((str(cid), m[e], m[CONSULT], "END", "START", 0, None)); cid += 1
        if REG in m and CONSULT in m:
            cons.append((str(cid), m[REG], m[CONSULT], "END", "START", 0, None)); cid += 1
        ids.append(m)
    for (vi, a, b, mn, mx) in extra_hard:
        cons.append((str(cid), ids[vi][a], ids[vi][b], "END", "START", mn, mx)); cid += 1
    return make_input(locations=LOCATIONS, stations=stations, exams={e: r for e, (_, r, _, _) in EXAMS.items()},
                      offerings=offerings, capacity=cap, visits=visits, tasks=tasks,
                      travel={(a, b): travel_sec(a, b) for a in LOCATIONS for b in LOCATIONS},
                      constraints=cons, horizon=horizon, scenario_id="SYN-NEGATIVE")


# X 光（301，300 秒，容量 1）只開 [0, XRAY_CLOSE)；從 101 出發的首站移動 540 秒，
# 所以最早 540 開始，窗內最多 (XRAY_CLOSE − 540) / 300 = 4 人。
XRAY_CLOSE = 540 + 4 * 300


def overload():
    """5 人都要 X 光但窗內最多 4 人 → 求解器證明不可行（超載）。"""
    return _mini([["9"]] * 5, cap_override={"609": [(0, XRAY_CLOSE, 1)]})


def overload_ok():
    """同一站點與時窗只有 4 人 → 恰好排滿，可行（對照組）。"""
    return _mini([["9"]] * 4, cap_override={"609": [(0, XRAY_CLOSE, 1)]})


# 報到(101,180) → X 光(301,300) → 諮詢(101,300)
# 最短 = 180 + travel(101→301)=540 + 300 + travel(301→101)=420 + 300 = 1740
TRAVEL_TIGHT_MIN = 180 + travel_sec("101", "301") + 300 + travel_sec("301", "101") + 300


def travel_too_short():
    """due 比「含有向移動的最短路徑」少 1 秒 → 不可行（只看服務時長則可行）。"""
    return _mini([[REG, "9", CONSULT]], due=TRAVEL_TIGHT_MIN - 1)


def travel_exact():
    return _mini([[REG, "9", CONSULT]], due=TRAVEL_TIGHT_MIN)


def hard_cycle():
    """HARD 互斥：HW END → BP START 且 BP END → HW START → 不可行。"""
    return _mini([["2", "3"]], extra_hard=[(0, "2", "3", 0, None), (0, "3", "2", 0, None)])


def hard_max_lag_impossible():
    """抽血 600 秒後才開（站點容量時段），報到 END → 抽血 START 的 maxLag 0，報到最早 0..180 結束 → 不可行。"""
    return _mini([[REG, BLOOD]], extra_hard=[(0, REG, BLOOD, 0, 0)],
                 cap_override={"601": [(0, 400, 3)]})

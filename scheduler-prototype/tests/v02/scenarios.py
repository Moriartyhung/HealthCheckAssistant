"""CP-SAT 測試用的小型合成情境（只供測試；不是共用 golden fixture）。

每個函式回傳 (env dict, 預期值)；預期值是人工推導的最佳 makespan 等，推導寫在註解。
"""
from __future__ import annotations

from builders import all_pairs, make_input

H = 3600


def _visit(vid, init, **kw):
    return dict(visitId=vid, subjectRef=f"SYN-SUBJECT-{vid}", init=init, **kw)


def _task(tid, vid, exam, **kw):
    return dict(taskId=tid, visitId=vid, exam=exam, **kw)


def cross_location():
    """同一檢查兩個 station：本地 10 需 500 秒；跨位置 11 需 60 秒、移動 300 秒。
    本地 → 500；跨位置 → 300 + 60 = 360（最佳，且 start=300 證明首站移動已計入）。"""
    env = make_input(
        locations=["10", "11"], stations={"6": "10", "7": "11"}, exams={"5": "NORMAL"},
        offerings={"8": ("5", "6", 500), "9": ("5", "7", 60)},
        capacity={"6": [(0, H, 1)], "7": [(0, H, 1)]},
        visits=[_visit("20", "10")], tasks=[_task("40", "20", "5")],
        travel=all_pairs(["10", "11"], lambda a, b: 0 if a == b else 300))
    return env, 360


def directed_travel():
    """A 只在 10、B 只在 11；10→11=45、11→10=75；起點 11、各 100 秒。
    A 先：75+100+45+100=320；B 先：0+100+75+100=275（最佳）。對稱移動會得出不同答案。"""
    env = make_input(
        locations=["10", "11"], stations={"6": "10", "7": "11"}, exams={"5": "NORMAL", "15": "NORMAL"},
        offerings={"8": ("5", "6", 100), "9": ("15", "7", 100)},
        capacity={"6": [(0, H, 1)], "7": [(0, H, 1)]},
        visits=[_visit("20", "11")], tasks=[_task("40", "20", "5"), _task("41", "20", "15")],
        travel={("10", "10"): 0, ("11", "11"): 0, ("10", "11"): 45, ("11", "10"): 75})
    return env, 275


def non_triangle():
    """10→11=1、11→12=1，但 10→12=100（違反三角不等式）；三站各 10 秒，起點 10。
    10,11,12 順序：0..10、11..21、22..32 → 32（最佳）。模型不得假設 10→12 ≤ 2。"""
    far = {("10", "12"), ("12", "10")}
    env = make_input(
        locations=["10", "11", "12"], stations={"6": "10", "7": "11", "16": "12"},
        exams={"5": "NORMAL", "15": "NORMAL", "25": "NORMAL"},
        offerings={"8": ("5", "6", 10), "9": ("15", "7", 10), "18": ("25", "16", 10)},
        capacity={"6": [(0, H, 1)], "7": [(0, H, 1)], "16": [(0, H, 1)]},
        visits=[_visit("20", "10")],
        tasks=[_task("40", "20", "5"), _task("41", "20", "15"), _task("42", "20", "25")],
        travel=all_pairs(["10", "11", "12"], lambda a, b: 0 if a == b else (100 if (a, b) in far else 1)))
    return env, 32


def capacity_segments():
    """一個 station：[0,100) 容量 2、[100,3600) 容量 1；4 位受檢者各一項 60 秒。
    [0,100) 最多並行 2 項 60 秒（各占一條 lane）→ 兩項 [0,60)；之後 [60,120) 跨入容量 1 時段，
    再 [120,180) → 180（最佳）。若全時段容量 2 會是 120，全時段容量 1 會是 240。"""
    env = make_input(
        locations=["10"], stations={"6": "10"}, exams={"5": "NORMAL"}, offerings={"8": ("5", "6", 60)},
        capacity={"6": [(0, 100, 2), (100, H, 1)]},
        visits=[_visit(str(20 + i), "10") for i in range(4)],
        tasks=[_task(str(40 + i), str(20 + i), "5") for i in range(4)],
        travel={("10", "10"): 0})
    return env, 180


def _two_task(constraints=(), t41=None, latest=None):
    return make_input(
        locations=["10"], stations={"6": "10", "7": "10"}, exams={"5": "NORMAL", "15": "NORMAL"},
        offerings={"8": ("5", "6", 100), "9": ("15", "7", 100)},
        capacity={"6": [(0, H, 1)], "7": [(0, H, 1)]},
        visits=[_visit("20", "10")],
        tasks=[_task("40", "20", "5", latest=latest), _task("41", "20", "15", latest=latest, **(t41 or {}))],
        travel={("10", "10"): 0}, constraints=constraints)


def precedence_min_lag():
    """41 必須在 40 結束後至少 50、至多 80 秒開始：40 [0,100)、41 [150,250) → 250（最佳）。
    沒有限制時 41 先做也只要 200，所以 250 證明限制生效。"""
    return _two_task([("70", "40", "41", "END", "START", 50, 80)]), 250


def precedence_max_lag():
    """41 earliestStart=300；41.start − 40.end ∈ [0,10] → 40 必須在 [290,300] 結束。最佳 makespan 400。"""
    return _two_task([("70", "40", "41", "END", "START", 0, 10)], t41=dict(earliest=300)), 400


def infeasible_pair():
    """兩項各 100 秒，都必須在 150 前結束，同一受檢者不能重疊 → 求解器證明不可行。"""
    return _two_task(latest=150), None


def first_last():
    """FIRST(5)／NORMAL(15)／LAST(25)；Java 已展開為 PRECEDENCE（END→START，minLag 0）。
    NORMAL 的 offering 最短，若無限制求解器沒有理由維持此順序；預期順序 40,41,42，makespan 300。"""
    env = make_input(
        locations=["10"], stations={"6": "10", "7": "10", "16": "10"},
        exams={"5": "FIRST", "15": "NORMAL", "25": "LAST"},
        offerings={"8": ("5", "6", 100), "9": ("15", "7", 100), "18": ("25", "16", 100)},
        capacity={"6": [(0, H, 1)], "7": [(0, H, 1)], "16": [(0, H, 1)]},
        visits=[_visit("20", "10")],
        tasks=[_task("40", "20", "5"), _task("41", "20", "15"), _task("42", "20", "25")],
        travel={("10", "10"): 0},
        constraints=[("70", "40", "41", "END", "START", 0, None), ("71", "40", "42", "END", "START", 0, None),
                     ("72", "41", "42", "END", "START", 0, None)])
    return env, 300


ALL = {f.__name__: f for f in (cross_location, directed_travel, non_triangle, capacity_segments,
                               precedence_min_lag, precedence_max_lag, infeasible_pair, first_last)}

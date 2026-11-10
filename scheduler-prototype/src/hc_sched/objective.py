"""PROTOTYPE_ONLY 加權目標函數。

這些權重只供原型比較，不是老師或醫院核定的最佳化政策。

分量（全部以分鐘計，minimize Σ weight × value）：
  makespan   全場最後一位受檢者完成時間（距場次開始）
  totalFlow  Σ（受檢者完成 − 到達），即每人總耗時
  waiting    Σ（受檢者完成 − 到達 − 檢查時間），包含移動與排隊等待
             ※ waiting 與 totalFlow 只差一個與排程無關的常數，兩者擇一調整即可
  soft:<rule> LOCAL_END_PREF 規則：Σ max(0, 完成 − 目標時刻)
             例如 T05 10F 項目 12:00 前完成、T10 腹部超音波 09:30 前完成
SOFT 規則只進入目標函數，不會變成 HARD 限制，因此偏離時仍可產生排程並回報偏離量。
PRIORITY_PREF（空腹優先）第一階段只保留資料，不建模。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from .model import BuiltModel


@dataclass
class Component:
    name: str
    weight: int
    expr: Any
    rule_code: str | None = None
    # (taskId, lateness 變數)；只有 soft 分量有
    terms: list[tuple[str, Any]] = field(default_factory=list)


def build_objective(bm: BuiltModel) -> list[Component]:
    m = bm.model
    p = bm.problem
    w = p.objective
    horizon = p.horizon_min
    comps: list[Component] = []

    finishes = [bm.finish[pt.patient_id] for pt in p.patients]
    makespan = m.new_int_var(0, horizon, "makespan")
    m.add_max_equality(makespan, finishes)
    comps.append(Component("makespan", w.makespan, makespan))

    flow = sum(bm.finish[pt.patient_id] - bm.arrival[pt.patient_id] for pt in p.patients)
    comps.append(Component("totalFlow", w.total_flow, flow))
    waiting = sum(bm.finish[pt.patient_id] - bm.arrival[pt.patient_id] - bm.service[pt.patient_id]
                  for pt in p.patients)
    comps.append(Component("waiting", w.waiting, waiting))

    for rule in p.soft_rules:
        if not rule.modeled:
            continue
        target = p.session.offset_of(rule.local_time)
        terms: list[tuple[str, Any]] = []
        for tid, tv in bm.tasks.items():
            if not rule.applies_to(tv.task.exam_code, tv.task.location_code):
                continue
            late = m.new_int_var(0, max(0, horizon - target), f"late[{rule.rule_code}][{tid}]")
            # 用等式定義 late = max(0, end − target)；只用 ≥ 時，FEASIBLE 解的 late 可能大於實際逾時，
            # 造成目標值與 checker 偏離量不一致。
            m.add_max_equality(late, [0, tv.end - target])
            terms.append((tid, late))
        expr = sum(v for _, v in terms) if terms else 0
        comps.append(Component(f"soft:{rule.rule_code}", w.soft_rules[rule.rule_code], expr,
                               rule.rule_code, terms))

    weighted = [c.weight * c.expr for c in comps if c.weight and not isinstance(c.expr, int)]
    if weighted:
        m.minimize(sum(weighted))
    return comps

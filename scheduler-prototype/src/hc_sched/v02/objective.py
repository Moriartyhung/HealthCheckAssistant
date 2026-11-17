"""v0.2 目標函數：MINIMIZE + WEIGHTED_SUM（28 §4；與 Java SchedulerIndependentResultValidator 同一解讀）。

分量（模型單位 = g 秒，回報時乘回 g 得精確秒）
  MAKESPAN      全部已指派 task 的最大 endSec（距 epoch）
  END_BY:<id>   對該偏好列出的 task，若已指派，加總 max(0, endSec − targetSec)

權重是 wire 上的非負整數字串，原樣使用；不支援的分量在 validate 已以 UNSUPPORTED_CAPABILITY 拒絕。
加權總和的上界在建模前檢查，避免 int64 溢位。
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any

from .model import BuiltModel

INT64_SAFE = 2 ** 62


class ObjectiveOverflow(ValueError):
    pass


@dataclass
class ComponentVar:
    component_id: str
    weight: int
    expr: Any                                  # 模型單位
    upper: int                                 # 模型單位的上界（溢位檢查用）
    terms: list[tuple[str, Any]] = field(default_factory=list)


def objective_upper_bound(bm: BuiltModel) -> int:
    """以模型單位估計 Σ weight × 分量上界。"""
    total = 0
    for c in bm.env.payload.objective.components:
        if c.component_id == "MAKESPAN":
            ub = bm.horizon
        else:
            pref = _pref(bm, c.component_id)
            ub = bm.horizon * len(pref.task_ids)
        total += c.weight * ub
    return total


def _pref(bm: BuiltModel, component_id: str):
    pid = component_id[len("END_BY:"):]
    return next(sp for sp in bm.env.payload.soft_preferences if sp.preference_id == pid)


def build_objective(bm: BuiltModel) -> list[ComponentVar]:
    if objective_upper_bound(bm) >= INT64_SAFE:
        raise ObjectiveOverflow("加權目標上界超過 int64 安全範圍")
    m, s, H = bm.model, bm.scale.to_model, bm.horizon
    comps: list[ComponentVar] = []
    for c in bm.env.payload.objective.components:
        if c.component_id == "MAKESPAN":
            mk = m.new_int_var(0, H, "makespan")
            m.add_max_equality(mk, [tv.end for tv in bm.tasks.values()])
            comps.append(ComponentVar(c.component_id, c.weight, mk, H))
            continue
        pref = _pref(bm, c.component_id)
        target = s(pref.target_sec)
        terms: list[tuple[str, Any]] = []
        for tid in pref.task_ids:
            tv = bm.tasks.get(tid)
            if tv is None:                    # 未選 task 沒有指派，貢獻 0
                continue
            late = m.new_int_var(0, max(0, H - target), f"late[{c.component_id}][{tid}]")
            m.add_max_equality(late, [0, tv.end - target])   # 精確等於 max(0, end − target)
            terms.append((tid, late))
        expr = sum(v for _, v in terms) if terms else 0
        comps.append(ComponentVar(c.component_id, c.weight, expr, H * len(pref.task_ids), terms))
    weighted = [c.weight * c.expr for c in comps if c.weight and not isinstance(c.expr, int)]
    if weighted:
        m.minimize(sum(weighted))
    bm.objective_components = comps
    return comps

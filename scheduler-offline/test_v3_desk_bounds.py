"""Shared-desk bound compared with small exact solves and unsupported inputs."""
from dataclasses import replace
import unittest

from hc23.bounds import analytic_bounds
from hc23.instance import Cand, Instance, Prec, TaskInfo, VisitInfo


def visits(middle, *, desks=1, horizon=14400, service=60):
    """Every visitor has a private middle station. Only the desks create contention."""
    tasks, visits_by_id, precs, windows = {}, {}, [], {}
    for i, duration in enumerate(middle):
        vid = str(i)
        ids = [f"{prefix}{i}" for prefix in "abc"]
        visits_by_id[vid] = VisitInfo(vid, 0, "lobby", "walk", None, None, ids)
        for tid, length in zip(ids, (service, duration, service)):
            mid = tid == ids[1]
            location = "room" if mid else "lobby"
            candidates = []
            for lane in range(1 if mid else desks):
                station = tid if mid else f"{tid[0]}{lane}"
                windows[station] = [(0, horizon, 1)]
                candidates.append(Cand(f"{tid}.{lane}", station, station, location, 0, horizon, length, 1, "run"))
            tasks[tid] = TaskInfo(tid, vid, tid[0], candidates)
        for a, b in zip(ids, ids[1:]):
            precs.append(Prec(a, b, "END", "START", 0, None))
    travel = {(a, b, "walk"): 0 for a in ("lobby", "room") for b in ("lobby", "room")}
    return Instance(horizon, visits_by_id, tasks, precs, travel, windows, {})


class DeskBoundTests(unittest.TestCase):
    def test_aggregate_bound_is_tight_for_three_visits(self):
        from ortools.sat.python import cp_model
        from hc23.solve import Options, solve_core
        from strategy import Policy

        # Desk completions sum to at least 360 seconds in either direction.
        # A feasible registration order has middle durations 120, 180, 60.
        for horizon, expected in ((360, "OPTIMAL"), (359, "INFEASIBLE")):
            inst = visits([60, 120, 180], horizon=horizon)
            bounds = analytic_bounds(inst)
            self.assertEqual(300, bounds["personBound"])
            self.assertEqual(360, bounds["deskBound"])
            self.assertEqual(360, bounds["makespanAnalytic"])
            for cut in (False, True):
                with self.subTest(horizon=horizon, cut=cut):
                    opt = Options(wall=5, workers=1, greedy=False, lb_cut=cut)
                    _, run, rows = solve_core(inst, Policy("MIN_MAKESPAN", {}, {}, 0), opt, cp_model)
                    self.assertEqual(expected, run.status)
                    if rows:
                        self.assertEqual(360, max(row["endSec"] for row in rows))

    def test_hundred_visitors_use_three_desks_and_directed_travel(self):
        inst = visits([120] * 100, desks=3, service=300)
        inst.travel["lobby", "room", "walk"] = 11
        inst.travel["room", "lobby", "walk"] = 13
        # 33 full batches of three, followed by one visitor in batch 34.
        desk_sum = 8585 * 60
        expected = (2 * desk_sum + 100 * (120 + 11 + 13)) // 100
        self.assertEqual(expected, analytic_bounds(inst)["deskBound"])

    def test_ceiling_and_partial_desk_coverage(self):
        inst = visits([60, 60, 61], desks=2)
        self.assertEqual(221, analytic_bounds(inst)["deskBound"])
        inst.tasks["c0"].cands.pop()
        self.assertNotIn("deskBound", analytic_bounds(inst))

    def test_skip_nonuniform_durations_and_missing_capacity(self):
        inst = visits([60] * 4, desks=2)
        choices = inst.tasks["a0"].cands
        choices[0] = replace(choices[0], duration=120)
        self.assertNotIn("deskBound", analytic_bounds(inst))
        inst = visits([60] * 4, desks=2)
        del inst.windows["c1"]
        self.assertNotIn("deskBound", analytic_bounds(inst))

    def test_skip_unforced_order_and_initial_travel(self):
        inst = visits([60] * 4)
        inst.precs[0].from_anchor = "START"
        self.assertNotIn("deskBound", analytic_bounds(inst))
        inst = visits([60] * 4)
        # Walking to the very first desk can overlap its queue. Never count it twice.
        inst.travel["lobby", "lobby", "walk"] = 30
        self.assertNotIn("deskBound", analytic_bounds(inst))


if __name__ == "__main__":
    unittest.main()

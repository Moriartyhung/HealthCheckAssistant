"""Regression cases around the per-visit route enumeration budget."""
from dataclasses import replace
import unittest

from hc23.bounds import analytic_bounds, visit_facts, waiting_relaxation
from hc23.greedy import check_rows
from hc23.instance import Cand, Instance, Prec, TaskInfo, VisitInfo, route_extremes


def single_visit(count, *, walking=False):
    horizon = 14400
    ids = [str(i) for i in range(count)]
    visit = VisitInfo("v", 0, "lobby", "walk", None, None, ids)
    tasks = {}
    travel = {}
    for tid in ids:
        cand = Cand(tid, tid, tid, tid, 0, horizon, 120, 1, "run")
        tasks[tid] = TaskInfo(tid, visit.visit_id, tid, [cand])
        travel["lobby", tid, "walk"] = 30 if walking else 0
        for other in ids:
            if tid != other:
                travel[other, tid, "walk"] = 10 if walking else 0
    # One forced order keeps the CP-SAT regression independent of search heuristics.
    precs = [Prec(a, b, "END", "START", 0, None) for a, b in zip(ids, ids[1:])]
    windows = {tid: [(0, horizon, 1)] for tid in ids}
    return Instance(horizon, {"v": visit}, tasks, precs, travel, windows, {})


class VisitBoundTests(unittest.TestCase):
    def test_enumeration_limit_does_not_limit_task_count(self):
        for n in (8, 14, 15, 20):
            with self.subTest(tasks=n):
                inst = single_visit(n)
                self.assertEqual(route_extremes(inst, "v") is None, n > 14)
                bounds = analytic_bounds(inst)
                self.assertEqual(bounds["personBound"], 120 * n)
                self.assertEqual(bounds["makespanAnalytic"], 120 * n)

    def test_directed_travel_and_precedence_are_bounded(self):
        for n in (14, 15):
            with self.subTest(tasks=n):
                inst = single_visit(n, walking=True)
                inst.travel["1", "0", "walk"] = 60  # reverse of the required first leg
                inst.precs[0].min_lag = 20
                facts = visit_facts(inst)["v"]
                travel = 30 + 10 * (n - 1)
                span = 120 * n + travel + 10  # extra gap beyond walking
                if n == 14:
                    self.assertEqual((facts["minSpan"], facts["minTravel"], facts["maxTravel"]),
                                     (span, travel, travel))
                else:
                    self.assertLessEqual(facts["minSpan"], span)
                    self.assertLessEqual(facts["minTravel"], travel)
                    self.assertGreaterEqual(facts["maxTravel"], travel)
                    self.assertGreater(facts["minTravel"], 0)

    def test_relaxation_uses_all_candidate_locations_and_requires_directed_edges(self):
        inst = single_visit(15, walking=True)
        inst.tasks["0"].cands.append(Cand("B", "B", "B", "B", 0, inst.horizon, 120, 1, "run"))
        inst.travel["lobby", "B", "walk"] = 600
        for tid in inst.tasks:
            if tid != "0":
                inst.travel["B", tid, "walk"] = 10
                inst.travel[tid, "B", "walk"] = 10
        facts = visit_facts(inst)["v"]
        self.assertGreaterEqual(facts["maxTravel"], 600 + 14 * 10)
        del inst.travel["B", "1", "walk"]
        with self.assertRaises(KeyError):
            visit_facts(inst)

    def test_longer_alternative_can_fill_a_gap_without_waiting(self):
        inst = single_visit(15)
        first = inst.tasks["0"].cands[0]
        inst.tasks["0"].cands.append(replace(first, candidate_id="alt", offering_id="alt",
                                             checkpoint_id="alt", duration=240))
        inst.windows["alt"] = [(0, inst.horizon, 1)]
        second = inst.tasks["1"].cands[0]
        inst.tasks["1"].cands[0] = replace(second, earliest=240)
        # Taking the four-minute option fills all time before the second task opens.
        status, _, bound = waiting_relaxation(inst, "total", wall=5, workers=1)
        self.assertEqual(status, "OPTIMAL")
        self.assertEqual(bound, 0)

    def test_long_visit_solve_retains_every_task(self):
        from ortools.sat.python import cp_model
        from hc23.solve import Options, solve_core
        from strategy import Policy

        inst = single_visit(20, walking=True)
        policy = Policy("MIN_MAKESPAN", {}, {}, 0)
        opt = Options(wall=5, workers=1, greedy=False)
        model, run, rows = solve_core(inst, policy, opt, cp_model)
        self.assertEqual(run.status, "OPTIMAL")
        self.assertEqual(len(rows), 20)
        self.assertTrue(check_rows(inst, rows))
        self.assertEqual(rows[-1]["endSec"], 20 * 120 + 30 + 19 * 10)
        self.assertLessEqual(model.stats["analyticLowerBoundSec"], rows[-1]["endSec"])
        status, _, bound = waiting_relaxation(inst, "total", wall=5, workers=1)
        self.assertEqual(status, "OPTIMAL")
        self.assertEqual(bound, 0)


if __name__ == "__main__":
    unittest.main()

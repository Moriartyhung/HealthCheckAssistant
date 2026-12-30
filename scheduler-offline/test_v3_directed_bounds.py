"""Directed travel bounds must not impose a direct trip between nonadjacent tasks."""
import unittest

from hc23.bounds import analytic_bounds, heads_tails, waiting_relaxation
from hc23.greedy import check_rows
from hc23.instance import Cand, Instance, Prec, TaskInfo, VisitInfo


def route():
    visit = VisitInfo("v", 0, "A", "walk", None, None, list("ABC"))
    tasks = {t: TaskInfo(t, "v", t, [Cand(t, t, t, t, 0, 55, 10, 1, "run")]) for t in visit.tasks}
    travel = {(a, b, "walk"): 5 if a == b else 10 for a in "ABC" for b in "ABC"}
    travel["A", "C", "walk"] = 120
    # A must precede C but the two need not be consecutive.
    precs = [Prec("A", "C", "END", "START", 0, None)]
    return Instance(55, {"v": visit}, tasks, precs, travel, {t: [(0, 55, 1)] for t in tasks}, {})


class DirectedBoundsTests(unittest.TestCase):
    def test_route_via_b_fits_even_when_direct_a_to_c_does_not(self):
        from ortools.sat.python import cp_model
        from hc23.solve import Options, solve_core
        from strategy import Policy

        inst = route()
        self.assertEqual(55, analytic_bounds(inst)["makespanAnalytic"])
        head, tail, _ = heads_tails(inst)
        self.assertEqual((5, 35, 30), (head["A"], head["C"], tail["A"]))
        self.assertEqual(120, inst.travel_time("v", "A", "C"))
        _, run, rows = solve_core(inst, Policy("MIN_MAKESPAN", {}, {}, 0),
                                  Options(wall=3, workers=1, greedy=False), cp_model)
        self.assertEqual("OPTIMAL", run.status)
        self.assertEqual(["A", "B", "C"], [row["taskId"] for row in rows])
        self.assertTrue(check_rows(inst, rows))
        status, _, bound = waiting_relaxation(inst, "total", wall=3, workers=1)
        self.assertEqual((status, bound), ("OPTIMAL", 0))

    def test_missing_direct_edge_is_still_rejected(self):
        inst = route()
        del inst.travel["A", "C", "walk"]
        with self.assertRaises(KeyError):
            heads_tails(inst)

    def test_nonzero_diagonal_can_only_be_relaxed_by_a_nonempty_cycle(self):
        inst = route()
        inst.travel["A", "A", "walk"] = 75
        inst.travel["A", "C", "other"] = 1
        head, _, _ = heads_tails(inst)
        self.assertEqual(20, head["A"])
        self.assertEqual(50, head["C"])
        self.assertEqual(75, inst.travel_time("v", "A", "A"))


if __name__ == "__main__":
    unittest.main()

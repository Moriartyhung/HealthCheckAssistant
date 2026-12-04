import unittest
from types import SimpleNamespace as Record

from ortools.sat.python import cp_model
from analytics_warm_start import add_dispatch_hint


class WarmStartTest(unittest.TestCase):
    def test_hint_binds_times_candidate_location_and_route(self):
        model = cp_model.CpModel()
        start = model.new_int_var(0, 10, "start")
        end = model.new_int_var(0, 10, "end")
        selected = model.new_bool_var("selected")
        other = model.new_bool_var("other")
        first = model.new_bool_var("first")
        last = model.new_bool_var("last")
        room = model.new_bool_var("room")
        task = Record(start=start, end=end, duration=3, presence={"c": selected, "d": other},
                      location_lits={"r": room})
        built = Record(model=model, tasks={"task": task}, scale=Record(to_model=lambda value: value),
                       route_arcs={"v": [(None, "task", first), ("task", None, last)]})
        rows = [{"taskId": "task", "visitId": "v", "candidateId": "c", "locationId": "r",
                 "startSec": 2, "endSec": 5}]
        model.add(end == start + 3)
        constraints_before = [str(row) for row in model.proto.constraints]
        add_dispatch_hint(built, rows)
        hint = model.proto.solution_hint
        self.assertEqual(dict(zip(hint.vars, hint.values)),
                         {start.index: 2, end.index: 5, selected.index: 1, other.index: 0,
                          first.index: 1, last.index: 1, room.index: 1})
        self.assertEqual(constraints_before, [str(row) for row in model.proto.constraints])
        model.clear_hints()
        with self.assertRaisesRegex(ValueError, "HINT_COVERAGE"):
            add_dispatch_hint(built, [])
        self.assertEqual([], list(model.proto.solution_hint.vars))

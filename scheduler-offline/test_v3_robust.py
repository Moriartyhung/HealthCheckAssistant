"""Dispatch policy checks on a generated reserve-10 roster, without solver sampling."""
import csv
from contextlib import redirect_stdout
from io import StringIO
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from disruptions_v3 import HERE, draw, empty_events
from export_robust_v3 import export
from hc23.catalog import load_catalog
from robust_v3 import Clinic, Dispatch, StaticPlan
from run_batch_v3 import DEFAULT, prepare
from run_robust_v3 import CASES, observe, policy, run, simulate, wilson


class RobustTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        config = json.loads(DEFAULT.read_bytes())
        case = next(row for row in config["cases"] if row["name"] == "reserve-10")
        request, rows = prepare(load_catalog(), config["profiles"], case, 16)
        result = dict(assignments=rows, resultStatus="FEASIBLE", pythonCheck=dict(status="PASSED"))
        cls.clinic = Clinic(dict(case="reserve-10", request=request, response=dict(result=result)))
        cls.config = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]

    def test_existing_samples_and_baseline_reused_exactly(self):
        c = self.clinic
        for trial in (1, 83, 992):
            sample = c.sample(self.config, 71209, trial)
            prior, _ = draw(c.plan, self.config, 71209, trial)
            original = c.plan.simulate(prior)
            rows, events = StaticPlan(c).execute(sample)
            self.assertEqual(prior, events)
            self.assertEqual(original, c.audit.check(c.plan.audit.capacity, events, rows))

    def test_buffer_plan_is_prepared_before_delays(self):
        c = self.clinic
        static = StaticPlan(c, buffered=True)
        dynamic = Dispatch(c)
        # Simultaneous starts need not be emitted in the same order.
        self.assertEqual(sorted(static.execute(empty_events())[0]), sorted(dynamic.execute(empty_events())[0]))
        rows, _ = static.execute(c.sample(self.config, 7, 39))
        self.assertTrue(all(start >= static.plan.original[t][0] for t, _, start, _ in rows))
        self.assertEqual(len(rows), 833)

    def test_no_lookahead_for_events_after_time_100(self):
        c = self.clinic
        d = Dispatch(c, ["41"])
        normal, _ = d.execute(empty_events())
        long_task = next(t for t, s, _, _ in normal if s == "801")
        for change in (dict(outages=[("41", 6000, 6900)]), dict(overrun={long_task: 300})):
            affected, seen = d.execute(dict(empty_events(), **change))
            c.audit.check(d.capacity, seen, affected)
            def prefix(rows):
                return [(t, s, start) for t, s, start, _ in rows if start < 6000]
            self.assertEqual(prefix(normal), prefix(affected))

    def test_replans_on_observed_disruption_and_keeps_all_tasks(self):
        c = self.clinic
        d = Dispatch(c, ["41", "181"])
        self.assertEqual(64, sum(d.capacity.values()))
        self.assertEqual(62, sum(c.plan.audit.capacity.values()))
        original, _ = d.execute(empty_events())
        changes = dict(empty_events(), outages=[("71", 1800, 2700)])
        rows, events = d.execute(changes)
        c.audit.check(d.capacity, events, rows)
        def paths(data):
            return {v: [t for t, *_ in data if c.owner[t] == v] for v in c.middle}
        self.assertNotEqual(paths(original), paths(rows))
        self.assertEqual(set(c.owner), {r[0] for r in rows})
        self.assertEqual(833, len(rows))

    def test_every_policy_sees_the_same_inputs(self):
        c = self.clinic
        cases = (*CASES, "41", "41+181")
        sample = c.sample(self.config, 7, 9)
        saved = json.dumps(sample, sort_keys=True)
        for case in cases:
            observe(c, policy(c, case), sample)
        self.assertEqual(saved, json.dumps(sample, sort_keys=True))
        self.assertEqual(simulate(c, self.config, cases, 7, [9, 10]),
                         simulate(c, self.config, cases, 7, [9]) + simulate(c, self.config, cases, 7, [10]))

    def test_reallocating_slots_preserves_total_and_open_stations(self):
        c = self.clinic
        schedule = policy(c, "41+181-311-402")
        self.assertEqual(62, sum(schedule.capacity.values()))
        self.assertEqual([2, 2, 1, 1], [schedule.capacity[s] for s in ("41", "181", "311", "402")])
        observe(c, schedule, c.sample(self.config, 5, 1))
        for name in ("41-41", "41-71", "41-311-402", "abc"):
            with self.assertRaises(ValueError):
                policy(c, name)

    def test_long_exam_protection_only_targeted_at_repeated_single_lane_work(self):
        c = self.clinic
        d = policy(c, "protect-41+181-311-402")
        self.assertEqual([["311"]], [c.stations[g] for g in d.long_groups])
        self.assertEqual(2, len(d.long_visits))
        self.assertEqual(set(), policy(c, "protect-41+181-402").long_groups)
        self.assertEqual(62, sum(d.capacity.values()))
        for i in range(1, 5):
            observe(c, d, c.sample(self.config, 7, i))

    def test_report_counts_and_intervals(self):
        self.assertLess(wilson(95, 100)[0], 0.95)
        self.assertGreater(wilson(9650, 10000)[0], 0.95)
        with TemporaryDirectory() as temp, redirect_stdout(StringIO()):
            output = Path(temp)
            run(self.clinic, ["both", "41"], [8, 9], 2, 1, output)
            with (output / "summary.csv").open(encoding="utf-8-sig") as stream:
                results = list(csv.reader(stream))[1:]
            self.assertEqual([2, 2, 4] * 2, [int(row[3]) for row in results])
            self.assertEqual([62, 63], [int(row[1]) for row in results[::3]])
            path = export(self.clinic, output, "41", 9, 2)
            with path.open(encoding="utf-8-sig") as stream:
                self.assertEqual(len(list(csv.reader(stream))), 834)
            with self.assertRaises(ValueError):
                export(self.clinic, output, trial=3)
            with self.assertRaises(ValueError):
                run(self.clinic, ["both"], [9, 9], 1, 1, output)


if __name__ == "__main__":
    unittest.main()

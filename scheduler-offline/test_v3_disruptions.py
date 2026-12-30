"""Checks for fixed-route replay and reporting. The fixture is a deterministic A2 proposal."""
import csv
from contextlib import redirect_stdout
from io import StringIO
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from disruptions_v3 import HERE, Plan, draw, empty_events, load_record, validate_levels
from hc23.catalog import load_catalog
from run_batch_v3 import DEFAULT, prepare
from run_disruptions_v3 import percentile, run, scenarios, simulate_chunk, summarize


class DisruptionTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        config = json.loads(DEFAULT.read_bytes())
        original = next(c for c in config["cases"] if c["name"] == "reserve-10")
        req, rows = prepare(load_catalog(), config["profiles"], original, 16)
        # A synthetic valid itinerary independent of CP-SAT wall time, for unit tests only.
        result = dict(assignments=rows, resultStatus="FEASIBLE", pythonCheck=dict(status="PASSED"))
        cls.record = dict(case="reserve-10", request=req, response=dict(result=result))
        cls.plan = Plan(cls.record)
        cls.config = json.loads((HERE / "disruptions_v3.json").read_bytes())

    def test_reproduces_all_appointments_and_capacity(self):
        plan = self.plan
        rows = plan.execute(empty_events())
        self.assertEqual(plan.original, {t: (s, e) for t, s, e in rows})
        self.assertEqual(plan.base, plan.simulate(empty_events()))
        self.assertEqual((100, 632, 833, 62, 43), (len(plan.arrivals), len(plan.exams), len(rows),
                                                   sum(plan.audit.capacity.values()), len(plan.stations)))

    def test_missed_appointment_does_not_block_ready_visitors(self):
        plan = self.plan
        # The PET station has only one task. A delay across closing must be observed.
        first = next(t for t, step in plan.steps.items() if step[0] == "801")
        owner = next(vid for vid, (_, route) in plan.audit.routes.items() if first in {r[0] for r in route})
        events = dict(empty_events(), late={owner: 15000})
        intervals = {t: (s, e) for t, s, e in plan.execute(events)}
        self.assertGreater(intervals[first][0], 15000)
        self.assertEqual(1, plan.simulate(events)["late_visits"])
        self.assertTrue(all(intervals[t][0] >= s for t, (s, _) in plan.original.items()))

    def test_interrupted_exam_and_new_start_on_reopening(self):
        plan = self.plan
        task = next(t for t, step in plan.steps.items() if step[0] == "801")
        start, end = plan.original[task]
        for down, shift in ((start, 900), (start + 60, 0)):
            events = dict(empty_events(), outages=[("801", down, down + 900)], overrun={task: 60})
            observed = {t: (s, e) for t, s, e in plan.execute(events)}
            self.assertEqual((start + shift, end + 960), observed[task])
            plan.simulate(events)

    def test_paired_events_and_unknown_floor_sensitivity(self):
        config = {k: dict(v, elevator=[1, 2, 2]) for k, v in self.config.items()}
        events = {k: e for k, e, _ in scenarios(self.plan, config, 55, 9)}
        main = events["combined"]
        for tag in empty_events():
            self.assertEqual(main[tag], events[tag][tag])
            self.assertEqual(events[tag], dict(empty_events(), **{tag: main[tag]}))
        self.assertEqual(main, events["combined-advance"])
        self.assertEqual(set(main["elevator"]), set(self.plan.floors))
        self.assertEqual(set(events["combined-all-zones"]["elevator"]), self.plan.audit.cross_zone)
        self.assertTrue(all(t == 120 for t in main["elevator"].values()))
        self.assertEqual(main, draw(self.plan, config["reference"], 55, 9)[0])

    def test_chunking_preserves_draws_and_metrics(self):
        def compute(trials):
            return simulate_chunk(self.plan, self.config, 7, trials)

        self.assertEqual(compute([1, 2]), compute([1]) + compute([2]))

    def test_nearest_rank_and_buffer_denominators(self):
        self.assertEqual(95, percentile(list(range(1, 101)), 95))
        records = [("test", 0, finish, 0, 0, 0, 0, 0, 0, "") for finish in [14400] * 18 + [16261, 17000]]
        row = summarize("test", records, 14280)
        self.assertEqual([18, 90.0], row[2:4])
        self.assertEqual([34, 32], row[10:12])

    def test_exports_threshold_table_and_fail_closed_on_wrong_case(self):
        with TemporaryDirectory() as out:
            path = Path(out)
            source = path / "records.jsonl"
            source.write_text(json.dumps(self.record) + "\n", encoding="utf-8")
            self.assertEqual(Plan(load_record(source)).fingerprint, self.plan.fingerprint)
            with source.open("a", encoding="utf-8") as f:
                f.write(json.dumps(self.record) + "\n")
            with self.assertRaisesRegex(ValueError, "duplicate"):
                load_record(source)
            with redirect_stdout(StringIO()):
                run(self.plan, self.config, 7, 2, 1, path)
            with (path / "coverage.csv").open(encoding="utf-8-sig") as f:
                rows = list(csv.DictReader(f))
            rates = [float(r["combined"]) for r in rows]
            self.assertEqual(sorted(rates), rates)
            self.assertEqual(100, rates[-1])
            self.assertEqual("240", rows[0]["場次總長(分)"])

    def test_invalid_rates_and_windows_fail(self):
        for args in (dict(late=[1.01, 1, 2]), dict(overrun=[0.1, 5, 1]),
                     dict(elevator=[0.5, -1, 0]), dict(outages=[2, 30, 5, 5])):
            with self.assertRaises(ValueError):
                validate_levels({"invalid": dict(self.config["reference"], **args)})


if __name__ == "__main__":
    unittest.main()

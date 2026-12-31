"""Checks for the A2 scale study. Generate a verified starting fixture in memory."""
from collections import Counter
import csv
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from disruptions_v3 import HERE
from hc23.catalog import load_catalog
from robust_v3 import Clinic
from run_batch_v3 import DEFAULT, prepare
from run_robust_v3 import policy
from run_scale_v3 import additions, run, summary
from scale_v3 import ScaleClinic


class ScaleTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        config = json.loads(DEFAULT.read_bytes())
        case = next(row for row in config["cases"] if row["name"] == "reserve-10")
        request, rows = prepare(load_catalog(), config["profiles"], case, 16)
        result = dict(assignments=rows, resultStatus="FEASIBLE", pythonCheck=dict(status="PASSED"))
        cls.record = dict(case="reserve-10", request=request, response=dict(result=result))
        cls.cfg = json.loads((HERE / "disruptions_v3.json").read_bytes())["reference"]

    def test_632_reproduces_previous_dispatch_and_samples(self):
        prior = Clinic(self.record)
        control = policy(prior, "protect-41+181-311-402")
        current = ScaleClinic(self.record, 632)
        self.assertEqual(current.policy().capacity, control.capacity)
        for i in (1, 7, 415):
            old = prior.sample(self.cfg, 72, i)
            new = current.sample(self.cfg, 72, i)
            self.assertEqual(new, old)
            self.assertEqual(current.policy().execute(new), control.execute(old))

    def test_increasing_demand_preserves_tasks_and_random_draws(self):
        prev = ScaleClinic(self.record, 632)
        original_keys = set(prev.keys.values())
        for exams, count, roster in [(700, 2124, "mix2"), (750, 2205, "mix3"), (800, 2303, "due175")]:
            curr = ScaleClinic(self.record, exams, roster)
            self.assertEqual(len(curr.keys), exams+201)
            self.assertEqual(curr.candidate_count, count)
            self.assertEqual(Counter(curr.plan.arrivals.values()), {i*600: 10 for i in range(10)})
            self.assertEqual(len(curr.stations), 28)
            self.assertEqual(len(curr.audit.capacity), 43)
            self.assertEqual(len(curr.audit.exams), exams)
            old = prev.sample(self.cfg, 11, 4)
            new = curr.sample(self.cfg, 11, 4)
            self.assertEqual(old["late"], new["late"])
            self.assertEqual(old["outages"], new["outages"])
            index = {key: t for t, key in curr.keys.items()}
            for t, key in prev.keys.items():
                self.assertIn(key, index)
                if key in original_keys:
                    for cause in ("overrun", "elevator"):
                        self.assertEqual(old[cause].get(t), new[cause].get(index[key]))
            prev = curr

    def test_early_sort_only_changes_appointments(self):
        base = ScaleClinic(self.record, 800, "due170")
        shifted = ScaleClinic(self.record, 800, "due170-early6x8")
        self.assertEqual(base.keys, shifted.keys)
        self.assertEqual(base.sample(self.cfg, 35, 2), shifted.sample(self.cfg, 35, 2))
        self.assertNotEqual(base.plan.arrivals, shifted.plan.arrivals)
        self.assertEqual(Counter(base.plan.arrivals.values()), Counter(shifted.plan.arrivals.values()))
        lengths = sorted(base.priority.values())[:6]
        for j, duration in enumerate(lengths):
            self.assertTrue(any(t == (8*j//10)*600 and shifted.priority[v] == duration
                                for v, t in shifted.plan.arrivals.items()))

    def test_deadline_inclusive_and_wait_in_person_minutes(self):
        clinic = ScaleClinic(self.record, 700, "mix2")
        rows = [(1, 14400, 0, 6000, 43, "11"), (2, 14460, 1, 18000, 43, "51")]
        result = summary("700:mix2:70a", clinic, additions("70a"), 3, 13200, rows)
        self.assertEqual(result[5], 70)
        self.assertEqual(result[8:11], [2, 1, 50.0])
        self.assertEqual(result[-5:], [241.0, 241.0, 0.5, 2.0, 43])
        with self.assertRaises(ValueError):
            summary("x", clinic, (), 3, 13200, rows*2)

    def test_results_and_station_capacity_export(self):
        cases = ["800:mix3:72+141+301+161", "800:original:62"]
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            run(self.record, cases, 7, 3, 2, root)

            def table(name):
                with (root / name).open(encoding="utf-8-sig", newline="") as stream:
                    return list(csv.reader(stream))[1:]

            self.assertEqual(len(table("appointments.csv")), 200)
            self.assertEqual(len(table("trials.csv")), 6)
            self.assertEqual([row[5] for row in table("summary.csv")], ["75", "62"])
            self.assertEqual([sum(int(v) for c, s, v in table("slots.csv") if c == case)
                              for case in cases], [75, 62])
            self.assertEqual(json.loads((root / "run.json").read_bytes())["cases"], cases)

    def test_reject_unsupported_inputs(self):
        for exams, name in [(631, "original"), (700, "mix11"), (700, "due170-early7x20"), (700, "unexpected")]:
            with self.assertRaises(ValueError):
                ScaleClinic(self.record, exams, name)
        for name in ("72+", "70", "62+bogus"):
            with self.assertRaises(ValueError):
                additions(name)


if __name__ == "__main__":
    unittest.main()

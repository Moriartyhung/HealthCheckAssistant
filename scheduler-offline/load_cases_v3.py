"""Matched synthetic loads for A2. A selected task includes services unless explicitly counted as EXAM."""
from collections import Counter
from random import Random

from catalog_cases_v3 import FIRST, LAST, make_request

HORIZON = 4 * 3600
LOADS = (632, 650, 700, 833)
BLOOD = "blood-632"


def packages(stations, total, *, all_blood=False, seed=1):
    """Hold the 632-task visit-size distribution and add work without replacing a participant's tasks."""
    lengths = [5] * 32 + [6] * 25 + [7] * 22 + [8] * 21
    if type(total) is not int or total < 632 or (all_blood and total != 632):
        raise ValueError("unexpected load")
    rng = Random(seed)
    rng.shuffle(lengths)
    exams = {x.exam_code: x for x in stations if x.kind == "EXAM" and x.exam_code != "PET"}
    names = list(exams)
    rng.shuffle(names)
    lanes = Counter(x.exam_code for x in stations)
    groups = [["BLOOD_DRAW"] if all_blood else [] for _ in lengths]
    # One long PET and one breakfast. Every other middle task is an examination.
    pet = lengths.index(5)
    groups[pet].append("PET")
    groups[(pet + 1) % 100].append("BREAKFAST")
    selected = Counter(k for group in groups for k in group)

    def add(i):
        group = groups[i]
        code = min((k for k in names if k not in group),
                   key=lambda k: (selected[k] + 1) * exams[k].duration_sec / lanes[k])
        group.append(code)
        selected[code] += 1

    visitors = list(range(100))
    rng.shuffle(visitors)
    # Ensure coverage before allocating the rest by projected work per parallel station.
    for i, code in zip((i for i in visitors if i != pet), names):
        if code not in groups[i]:
            groups[i].append(code)
            selected[code] += 1
    for level in range(1, 7):
        for i in visitors:
            if len(groups[i]) < level <= lengths[i] - 2:
                add(i)
    duration = {s.exam_code: s.duration_sec for s in stations}
    # Keep the long PET package unchanged. Only distinct, non-PET exams may be added.
    spare = {i: len(exams.keys() - set(groups[i])) for i in visitors if i != pet}
    if total > 632 + sum(spare.values()):
        raise ValueError("load exceeds available distinct examinations")
    for _ in range(total - 632):
        index = min((i for i, count in spare.items() if count),
                    key=lambda i: (len(groups[i]), sum(duration[k] for k in groups[i])))
        add(index)
        spare[index] -= 1
    return [[FIRST, *part, LAST] for part in groups]


def cases(stations, wall=20):
    for total in LOADS:
        name = f"balanced-{total}"
        yield name, make_request(name, stations, packages(stations, total), horizon=HORIZON, wall=wall)
    yield BLOOD, make_request(BLOOD, stations, packages(stations, 632, all_blood=True), horizon=HORIZON, wall=wall)

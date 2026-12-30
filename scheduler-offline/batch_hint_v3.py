"""Construct a booking proposal for the synthetic A2 catalogue, without fixing solver decisions."""
from collections import Counter, defaultdict
from heapq import heapify, heappop, heappush
from random import Random

from catalog_cases_v3 import FIRST, LAST


def propose(stations, packages, capacities, travel, seed=0, weight=0.04):
    """List dispatch, favouring busy stations and visitors with long remaining routes."""
    rng = Random(seed)
    locations = {}
    duration = {}
    lanes = defaultdict(list)
    counts = Counter(k for group in packages for k in group)
    for station in stations:
        k = station.exam_code
        locations[k] = station.location or "SYN-PET"
        duration[k] = station.duration_sec
        for lane in range(capacities.get(station.code, 1)):
            heappush(lanes[k], (0, station.code, lane))
    work = {k: counts[k] * duration[k] for k in lanes}
    position = [(0, "HC_10F") for _ in packages]
    middle = [g[1:-1] for g in packages]
    paths = [[] for _ in packages]
    ready = {k: set() for k in lanes}
    ready[FIRST] = set(range(len(packages)))
    for _ in range(sum(counts.values())):
        pressure = {k: (work[k] + sum(t for t, _, _ in slots)) / len(slots) for k, slots in lanes.items()}
        # Bounded jitter diversifies tie breaks. All scores are in seconds, never actual service times.
        priority = {i: max(pressure[k] + 3 * duration[k] + rng.random() * 120 for k in todo)
                    + sum(duration[k] for k in todo) for i, todo in enumerate(middle) if todo}
        best = (float("inf"),)
        for k, visitors in ready.items():
            free = lanes[k][0][0]
            for i in visitors:
                end, origin = position[i]
                start = max(end + travel[origin, locations[k]], free)
                score = start - weight * pressure[k] - 0.003 * priority.get(i, 0) + rng.random() * 60
                best = min(best, (score, start, k, i))
        _, start, k, i = best
        _, station, lane = heappop(lanes[k])
        end = start + duration[k]
        heappush(lanes[k], (end, station, lane))
        position[i] = end, locations[k]
        paths[i].append((k, end, station))
        ready[k].remove(i)
        work[k] -= duration[k]
        if k == FIRST:
            for other in middle[i]:
                ready[other].add(i)
        elif k != LAST:
            middle[i].remove(k)
        if k != LAST and not middle[i]:
            ready[LAST].add(i)

    # Checkout is interchangeable across desks. Pack it in order of readiness.
    desks = [(0, s.code, lane) for s in stations if s.exam_code == LAST
             for lane in range(capacities.get(s.code, 1))]
    heapify(desks)
    arrivals = [(path[-2][1] + travel[locations[path[-2][0]], locations[LAST]], i)
                for i, path in enumerate(paths)]
    for release, i in sorted(arrivals):
        free, station, lane = heappop(desks)
        end = max(free, release) + duration[LAST]
        heappush(desks, (end, station, lane))
        paths[i][-1] = LAST, end, station
    return paths


def align_to_checkout(paths, stations, capacities, travel):
    """Backfill the proposed routes, preserving checkout, station and visit order.

    Process later operations first. A free lane and the visitor's next trip both
    limit how late an operation can finish. This changes the booking proposal
    before arrivals are frozen, never a schedule returned by the solver.
    """
    by_code = {s.code: s for s in stations}
    horizon = max(p[-1][1] for p in paths)
    lanes = {s.code: [-horizon] * capacities.get(s.code, 1) for s in stations}
    operations = sorted(((end, i, j) for i, path in enumerate(paths)
                         for j, (_, end, _) in enumerate(path[:-1])), reverse=True)
    for end, i, j in operations:
        current, upcoming = paths[i][j:j + 2]
        code, _, station = current
        origin, dest = by_code[station], by_code[upcoming[2]]
        move = travel[origin.location or "SYN-PET", dest.location or "SYN-PET"]
        latest = upcoming[1] - dest.duration_sec - move
        free = -heappop(lanes[station])
        new_end = min(free, latest)
        if new_end < end:
            raise ValueError("inconsistent route or capacity in booking proposal")
        heappush(lanes[station], -(new_end - origin.duration_sec))
        paths[i][j] = code, new_end, station

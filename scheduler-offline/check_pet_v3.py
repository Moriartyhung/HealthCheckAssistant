"""Audit A2 pre-opening and separate PET sessions on the main session clock."""
from copy import copy
from functools import lru_cache


@lru_cache(maxsize=8)
def _partitions(source):
    """Retain the original checker constraints apart from the replaced release times."""
    pet, = [choices["801"][0] for choices in source.options.values() if "801" in choices]
    groups = (frozenset(source.visits), source.visits.keys() - {pet}, {pet})
    options, owners = {}, {}
    for task, choices in source.options.items():
        opts = {}
        for station, (v, place, duration, earliest) in choices.items():
            # A separate clinical availability constraint cannot safely be reset.
            if earliest != source.visits[v][0] or owners.setdefault(task, v) != v:
                raise ValueError("expected only appointment-based task releases")
            opts[station] = v, place, duration, 0
        options[task] = opts

    travel = {(a, b, speed): (120 if a == b else 600) + 30*speed
              for a, b, _ in source.travel for speed in range(3)}
    partitions = {}
    for visits in groups:
        audit = copy(source)
        audit.travel = travel
        audit.options = {t: opts for t, opts in options.items() if owners[t] in visits}
        audit.exams = source.exams.intersection(audit.options)
        audit.precedence = []
        for a, b, lag in source.precedence:
            if (a in audit.options) != (b in audit.options):
                raise ValueError("precedence crosses independent sessions")
            if a in audit.options:
                audit.precedence.append((a, b, lag))
        partitions[frozenset(visits)] = audit
    return pet, partitions


def _shift(rows, offset):
    for task, station, start, end in rows:
        if type(start) is not int or type(end) is not int:
            raise ValueError("expected integer service times")
        yield task, station, start+offset, end+offset


def check(clinic, arrivals, speeds, capacity, events, rows):
    """Check all 100 people, the other 99, or the PET visitor alone. All times are seconds.

    The source must be the complete ScaleClinic. The arrival map defines the
    session. Rebooked releases and the 2/10 travel model are checked independently
    of dispatch. Shared draws for other sessions are allowed for late and overrun.
    """
    source = clinic.audit
    pet, partitions = _partitions(source)
    template = partitions.get(frozenset(arrivals))
    if template is None:
        raise ValueError("expected full, non-PET or PET-only session")
    release = arrivals.get(pet, 0)
    if release not in (0, -900, -1800, -2700):
        raise ValueError("invalid PET pre-opening time")
    # Normalize the earliest possible appointment to zero for RobustChecker.
    # Shift the deadline and actual station outages too, never the delay lengths.
    offset = -release
    audit = copy(template)
    audit.horizon = source.horizon + offset
    audit.visits = {}
    for v, t in arrivals.items():
        speed = speeds.get(v)
        if (type(t) is not int or (v != pet and t < 0) or
                type(speed) is not int or not 0 <= speed <= 2):
            raise ValueError("invalid appointment or walking profile")
        audit.visits[v] = t + offset, source.visits[v][1], speed

    actual = events.copy()
    if len(arrivals) != len(source.visits):
        for key, full, selected in (("late", source.visits, audit.visits),
                                    ("overrun", source.exams, audit.exams)):
            if any(k not in full or type(value) is not int or value < 0 for k, value in events[key].items()):
                raise ValueError("invalid delay target or value")
            actual[key] = {k: value for k, value in events[key].items() if k in selected}
    if offset:
        actual["outages"] = []
        for s, start, end in events["outages"]:
            if type(start) is not int or type(end) is not int or start < 0:
                raise ValueError("invalid main-clock outage")
            actual["outages"].append((s, start + offset, end + offset))
        rows = _shift(rows, offset)

    metrics = audit.check(capacity, actual, rows)
    metrics["finish"] -= offset
    return metrics

"""離線測試替身：模擬 ortools.sat.python.cp_model 的建模 API（不求解）。

只用來在沒有 OR-Tools 的環境驗證建模流程、擷取、result 組裝與 checker 的接線；
真正的求解證據一律來自 test_v02_cpsat.py（需要 OR-Tools）。
"""
from __future__ import annotations


class E:
    def __init__(self, name=None):
        self.name = name

    def _b(self, *_):
        return E()
    __add__ = __radd__ = __sub__ = __rsub__ = __mul__ = __rmul__ = _b

    def __neg__(self):
        return E()

    def __le__(self, o):
        return C()
    __ge__ = __lt__ = __gt__ = __le__

    def __eq__(self, o):
        return C()
    __hash__ = object.__hash__

    def Not(self):
        return E()


class C:
    def only_enforce_if(self, *a):
        return self


class CpModel:
    def __init__(self):
        self.calls: dict[str, int] = {}

    def _c(self, k):
        self.calls[k] = self.calls.get(k, 0) + 1

    def new_int_var(self, lb, ub, name):
        assert lb <= ub, (lb, ub, name)
        self._c("int")
        return E(name)

    def new_bool_var(self, name):
        self._c("bool")
        return E(name)

    def new_interval_var(self, a, b, c, name):
        self._c("interval")
        return object()

    def new_optional_interval_var(self, a, b, c, x, name):
        assert isinstance(b, int)
        self._c("optional")
        return object()

    def add(self, c):
        assert isinstance(c, C), c
        self._c("add")
        return c

    def add_exactly_one(self, lits):
        assert lits
        self._c("exactly_one")

    def add_no_overlap(self, ivs):
        self._c("no_overlap")

    def add_cumulative(self, ivs, demands, cap):
        assert len(ivs) == len(demands) and cap >= 1
        self._c("cumulative")

    def add_circuit(self, arcs):
        assert arcs and all(len(a) == 3 for a in arcs)
        self._c("circuit")

    def add_max_equality(self, target, exprs):
        self._c("max")

    def add_abs_equality(self, target, expr):
        self._c("abs")

    def add_hint(self, var, value):
        assert isinstance(value, int)
        self._c("hint")

    def minimize(self, e):
        self._c("minimize")

    def validate(self):
        return ""

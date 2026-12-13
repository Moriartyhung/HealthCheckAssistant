"""V2.3: the V2.2 dynamic contract cases, solved by dynamic_replan_v23 (same outcomes, same optima)."""
import sys
import unittest

import test_dynamic_replan as base
from test_dynamic_replan import encode, fixture, rehash  # noqa: F401


class DynamicReplanV23Cases(base.DynamicReplanCases):
    pass


def _swap(module_solve):
    import dynamic_replan
    import dynamic_replan_v23
    dynamic_replan.solve = dynamic_replan_v23.solve


if __name__ == "__main__":
    _swap(None)
    unittest.main(defaultTest="DynamicReplanV23Cases")

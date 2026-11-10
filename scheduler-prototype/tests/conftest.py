import json
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

DATA_DIR = ROOT / "data" / "synthetic"


@pytest.fixture(scope="session")
def catalog():
    from hc_sched.catalog import load_catalog
    return load_catalog()


def load_data(name: str) -> dict:
    return json.loads((DATA_DIR / name).read_text(encoding="utf-8"))

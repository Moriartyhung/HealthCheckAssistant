import pytest

from conftest import DATA_DIR, load_data
from hc_sched.synthetic import DEFAULT_SEED, generate
from hc_sched.validate import validate_input


def test_same_seed_same_output():
    assert generate(20, 123) == generate(20, 123)


def test_different_seed_differs():
    assert generate(20, 123)["patients"] != generate(20, 124)["patients"]


@pytest.mark.parametrize("n", [5, 20, 50])
def test_generated_scenarios_valid(n):
    d = generate(n)
    r = validate_input(d)
    assert r.ok, [i.to_dict() for i in r.issues if i.blocking]
    assert d["dataClass"] == "SYNTHETIC"
    for p in d["patients"]:
        assert p["patientId"].startswith("SYN-")
        codes = [x["examCode"] for x in p["demands"]]
        assert codes[0] == "REGISTRATION" and codes[-1] == "CHECKOUT"
        assert "PET" not in codes
    assert all(c["capacity"] == 1 for c in d["checkpoints"])
    assert d["session"]["startLocal"] == "08:00" and d["session"]["endLocal"] == "17:00"


def test_travel_edges_are_explicit_10_or_15():
    d = generate(1)
    mins = {(e["fromLocation"], e["toLocation"]): e["minutes"] for e in d["travel"]["edges"]}
    assert set(mins.values()) == {10, 15}
    assert len(mins) == 20  # 5 個已知位置的全部有向配對
    assert d["travel"]["sameLocationMin"] == 1


def test_include_pet_gives_data_incomplete():
    r = validate_input(generate(3, include_pet=True))
    assert r.status.value == "DATA_INCOMPLETE"


@pytest.mark.parametrize("n", [5, 20, 50])
def test_committed_data_files_match_generator(n):
    name = f"synthetic_p{n:03d}_seed{DEFAULT_SEED}.json"
    assert (DATA_DIR / name).is_file(), f"請執行 scripts/generate_data.py 產生 {name}"
    assert load_data(name) == generate(n)

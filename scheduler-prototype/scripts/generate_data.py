"""重新產生 data/synthetic/ 的合成情境檔（固定種子，可重現）。"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "src"))

from hc_sched.synthetic import DEFAULT_SEED, generate, write_scenario  # noqa: E402

out = ROOT / "data" / "synthetic"
out.mkdir(parents=True, exist_ok=True)
for n in (5, 20, 50):
    p = out / f"synthetic_p{n:03d}_seed{DEFAULT_SEED}.json"
    write_scenario(p, generate(n))
    print("wrote", p.relative_to(ROOT))
bad = generate(3, include_pet=True)
bad["scenarioId"] = "SYN-INCOMPLETE-PET-P003"
write_scenario(out / "incomplete_pet_p003.json", bad)
print("wrote data/synthetic/incomplete_pet_p003.json")

"""Synthetic CLI fixture replay. No solver or external dependencies."""
from pathlib import Path
import os
import subprocess
import sys
import time

mode = Path("mode.txt").read_text(encoding="utf-8").strip()
if mode == "early-exit":
    os._exit(17)
if mode in ("tree", "hang"):
    if mode == "tree":
        child = subprocess.Popen(
            [sys.executable, "-c", "import time; time.sleep(60)"],
            stdin=subprocess.DEVNULL,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        Path("pids.txt").write_text(f"{os.getpid()} {child.pid}", encoding="ascii")
    time.sleep(60)
    sys.exit(0)
if mode == "duplex":
    sys.stderr.buffer.write(b"D" * 100_000)
    sys.stderr.buffer.flush()
request = sys.stdin.buffer.read()
if mode == "nonzero":
    sys.stdout.buffer.write(b"unaccepted")
    sys.stderr.buffer.write(b"synthetic failure")
    sys.exit(23)
if mode in ("stdout-limit", "stderr-limit"):
    pipe = sys.stdout.buffer if mode == "stdout-limit" else sys.stderr.buffer
    pipe.write(b"x" * 131_072)
    pipe.flush()
    time.sleep(60)
if mode == "empty":
    sys.exit(0)
if mode == "echo":
    sys.stdout.buffer.write(request)
    sys.exit(0)
if request != Path("expected-input.json").read_bytes():
    sys.exit(41)
sys.stderr.buffer.write(b"synthetic fixture replay\n")
sys.stdout.buffer.write(Path("result.json").read_bytes())

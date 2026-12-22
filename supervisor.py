"""Keep the tray host available after crashes, respecting deliberate exits."""
import subprocess
import sys
import time
from pathlib import Path

host = Path(__file__).with_name("sofa.py")
failures = 0
while failures < 3:
    start = time.monotonic()
    result = subprocess.run([sys.executable, str(host)], creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    if result.returncode == 0:
        break
    if result.returncode == 42:
        failures = 0
        continue
    if time.monotonic() - start > 60:
        failures = 0
    failures += 1
    time.sleep(failures * 2)


"""Compare the two independent caller logs. No device or network access."""
import sys
from collections import Counter
from pathlib import Path

def load(path):
    result = {}
    for line in Path(path).read_text().splitlines():
        mode, *fields = line.split()
        counts = Counter({k: int(v) for k, v in (field.split("=") for field in fields)})
        # Exclude a seeded, already persisted row, but count writes in both caller invocations.
        counts["rows"] -= int(mode == "prior")
        result[mode] = counts
    return result

old, new = map(load, sys.argv[1:])
assert len(old) == len(new) == 44 and old.keys() == new.keys()
normal = "ok slow empty different multi likes alias other".split()
limits = "silent pixels carry".split()
negative = [name for name in old if name not in normal + limits]
expected = Counter({name: 1 for name in "duplicate reuse parallel".split()})
for name in normal:
    assert old[name] == new[name]
    assert new[name]["rows"] == {"multi": 2, "different": 2, "empty": 0}.get(name, 1)
    assert new[name]["next"] == (2 if name == "different" else 1)
for name in negative:
    assert new[name]["rows"] == new[name]["next"] == expected[name], name
assert not any(v["delete"] for v in new.values())
for name in ("failure", "insert", "compress", "unknown"):
    assert old[name]["capture"] == 2 and new[name]["capture"] == 1
assert new["parallel"]["pixel"] == 1 and old["parallel"]["pixel"] == 2
assert new["carry"]["rows"] == 0
assert new["pixels"]["rows"] == new["silent"]["rows"] == 1
for names in (normal, negative, limits, list(old)):
    for log in (old, new):
        total = sum((log[n] for n in names), Counter())
        print(len(names), "old" if log is old else "new", " ".join(
            f"{key}={total[key]}" for key in ("capture","insert","stream","delete","put","rows","next")))
for log in (old, new):
    print("excess rows", [n for n in negative if log[n]["rows"] > expected[n]])

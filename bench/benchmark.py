import argparse
import hashlib
import json
from pathlib import Path
import statistics
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
SORT = ROOT / "examples/Sort.lama"


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description="Benchmark Sort on Truffle and native Lama.")
    parser.add_argument("--native", type=Path, required=True)
    parser.add_argument("--native-build-info", type=Path)
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--output", type=Path, default=ROOT / "bench/results.json")
    args = parser.parse_args()

    native = args.native.resolve()
    report = {"source_sha256": digest(SORT), "native_sha256": digest(native)}
    if args.native_build_info:
        report["native_build"] = json.loads(args.native_build_info.read_text())

    commands = {"Lama/Truffle": [str(ROOT / "lama"), str(SORT)], "lamac native": [str(native)]}
    samples = {name: [] for name in commands}
    for i in range(args.repeats):
        for name in (commands if i % 2 == 0 else reversed(commands)):
            start = time.perf_counter()
            subprocess.run(commands[name], check=True, stdin=subprocess.DEVNULL)
            seconds = time.perf_counter() - start
            samples[name].append(seconds)
            print(f"{name} {seconds:.3f}s", flush=True)

    report["variants"] = {}
    for name, times in samples.items():
        median = statistics.median(times)
        report["variants"][name] = {"seconds": times, "median_seconds": median}
        print(f"{name} median {median:.3f}s")
    args.output.parent.mkdir(exist_ok=True, parents=True)
    args.output.write_text(json.dumps(report, indent=2) + "\n")


if __name__ == "__main__":
    main()

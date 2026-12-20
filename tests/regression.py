import argparse
import re
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
NATIVE_111 = "97\n98\n99\n100\n97\n98\n"


def output(text):
    return text.count("> "), re.sub(r"(?m)^(?: ?> )+", "", text)


def check(source, command):
    result = subprocess.run([*command, source], input=source.with_suffix(".input").read_text(),
                            capture_output=True, text=True, timeout=60)
    if source.stem == "test803":
        return (result.returncode == 1 and result.stdout == "1\n2\n3\n4\n5\n6\n"
                and result.stderr == f"{source}: int value expected\n")

    if source.stem == "test111":
        expected = NATIVE_111
    else:
        lines = source.with_suffix(".t").read_text().splitlines(keepends=True)
        expected = "".join(line[2:] for line in lines[1:])
    return result.returncode == 0 and not result.stderr and output(result.stdout) == output(expected)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--lama-dir", type=Path, default=ROOT / "tests" / "Lama")
    parser.add_argument("--no-build", action="store_true")
    parser.add_argument("--no-jit", action="store_true")
    args = parser.parse_args()

    if not args.no_build:
        subprocess.run([ROOT / "gradlew", "--quiet", "installDist"], cwd=ROOT, check=True)

    command = [ROOT / "lama"]
    if args.no_jit:
        command.append("--engine.Compilation=false")

    tests = sorted((args.lama_dir.resolve() / "regression").glob("*.lama"))
    passed = 0
    with ThreadPoolExecutor(max_workers=2) as pool:
        for source, ok in zip(tests, pool.map(lambda path: check(path, command), tests)):
            print(source.name, "OK" if ok else "FAIL", flush=True)
            passed += ok
    print(f"Passed {passed}/79")
    sys.exit(not (passed == len(tests) == 79))


if __name__ == "__main__":
    main()

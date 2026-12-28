"""Round trip synthetic AI settings between two trusted source trees."""
import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory

from project import ROOT, require


def compile_fixture(tree, work):
    source = tree / "core"
    work.mkdir()
    for name in ("Cargo.toml", "Cargo.lock"):
        shutil.copy2(source / name, work / name)
    for name in ("src", "web"):
        shutil.copytree(source / name, work / name, copy_function=shutil.copyfile)
    (work / "examples").mkdir()
    shutil.copyfile(ROOT / "scripts/compat.rs", work / "examples/compat.rs")
    # cdylib + rlib produces a non-hashed cxstudy artifact. Never share
    # it with the host tests or the other version, even for equal versions.
    target = Path(os.getenv("CARGO_TARGET_DIR", work.parent / "target")).resolve() / "compat" / work.name
    cmd = ["cargo", "build", "--locked", "--offline", "--example", "compat",
           "--message-format=json-render-diagnostics", "--target-dir", target]
    events = subprocess.check_output(cmd, cwd=work).splitlines()
    library = [event for line in events if (event := json.loads(line))["reason"] == "compiler-artifact"
               and event["target"]["name"] == "cxstudy"]
    require(len(library) == 1 and Path(library[0]["target"]["src_path"]).samefile(work / "src/lib.rs")
            and not library[0]["fresh"], "Fixture must rebuild its own library")
    print(f"PASS {work.name} compiled its own cxstudy library", flush=True)
    name = "compat.exe" if os.name == "nt" else "compat"
    out = work / name
    shutil.copyfile(target / "debug/examples" / name, out)
    out.chmod(0o700)
    return out


def rust_sources(tree):
    source = tree / "core/src"
    return {p.relative_to(source): p.read_bytes() for p in source.rglob("*.rs")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("baseline", type=Path, help="Trusted original 4.0.0 cx-rust directory")
    baseline = parser.parse_args().baseline.resolve(strict=True)
    require(baseline != ROOT, "Select a different source tree")
    require(rust_sources(baseline) != rust_sources(ROOT), "Input Rust trees are identical")
    with TemporaryDirectory(prefix="study-compat-") as tmp:
        work = Path(tmp)
        old = compile_fixture(baseline, work / "old")
        new = compile_fixture(ROOT, work / "new")
        for tool, phase in [(old, "original"), (new, "updated"), (old, "rollback")]:
            subprocess.run([tool, phase, work], check=True, cwd=work)
    print("PASS old -> new -> old: v4 AI settings and controls")


if __name__ == "__main__":
    main()

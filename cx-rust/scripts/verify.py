"""Run the local release checks without installing, signing or publishing an app."""
import argparse
import os
from pathlib import Path
import subprocess
import sys

from project import ROOT


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--browser", type=Path, help="Local Chromium or Chrome executable")
    parser.add_argument("--android", action="store_true", help="Also build the lab and unsigned release and run Lint")
    parser.add_argument("--workers", type=int, default=1, help="Gradle worker limit (default 1)")
    parser.add_argument("--gradle", help="Use a local Gradle executable instead of the wrapper")
    parser.add_argument("--offline", action="store_true", help="Use only local Gradle and Cargo dependencies")
    parser.add_argument("--baseline", type=Path, help="Trusted prior cx-rust directory for two-way data checks")
    args = parser.parse_args()
    if args.workers < 1:
        parser.error("--workers must be positive")
    env = dict(os.environ, CX_PYTHON=sys.executable, PYTHONIOENCODING="utf-8")
    if args.browser:
        env["CX_BROWSER"] = str(args.browser.resolve(strict=True))
    if args.offline:
        env["CARGO_NET_OFFLINE"] = "true"

    def run(*cmd):
        label = cmd[2:] if cmd[0] == sys.executable else cmd
        print("Checking", *label, flush=True)
        subprocess.run(cmd, cwd=ROOT, check=True, env=env)

    for script in ("check_contracts", "test_contracts", "check_native", "check_https", "check_stem", "check_adapter", "probe_delays", "check_repeat"):
        run(sys.executable, "-B", f"scripts/{script}.py")
    if args.baseline:
        run(sys.executable, "-B", "scripts/check_compat.py", str(args.baseline.resolve(strict=True)))
    if args.android:
        gradle = args.gradle or ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
        options = ["--offline"] if args.offline else []
        run(gradle, *options, "--no-daemon", "--console=plain", f"--max-workers={args.workers}", ":app:assembleLabDebug",
            ":app:assembleModuleRelease", ":app:lintModuleRelease")


if __name__ == "__main__":
    main()

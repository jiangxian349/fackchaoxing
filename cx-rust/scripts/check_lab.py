"""Run the installed, network-free lab build on one explicitly selected Android device."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time
from zipfile import ZipFile

from project import APP, LAB as PKG, LAB_ABIS, native, require

APK = APP / "build/outputs/apk/lab/debug/app-lab-debug.apk"
COMPONENT = PKG + "/dev.cx.study.lab.ProbeActivity"
TAG = "CxStudyLab"
EXPECTED_CASES = 131


def cases(lines):
    # A recreated Activity produces a new run ID. Report its actual failed
    # stage instead of a misleading count mismatch. Never dump raw log lines.
    if lines and lines[-1].startswith("END fail=1 stage=settings"):
        raise RuntimeError("Lab setup failed. Check settings and routes.")
    failed = [int(m[1]) for line in lines if (m := re.match(r"CASE (\d+) \w+ \d+ FAIL ", line))]
    require(not failed, f"Failed lab case numbers: {failed}")
    require(len(lines) == EXPECTED_CASES + 3 and lines[0] == f"BEGIN count={EXPECTED_CASES}", "Expected one complete run")
    require(lines[1] == "SETTINGS pass routes=5", "Settings or Android route test failed")
    require(lines[-1] == f"END total={EXPECTED_CASES} fail=0", "Android lab test failed")
    results = []
    for n, text in enumerate(lines[2:-1], start=1):
        match = re.fullmatch(r"CASE (\d+) (\w+) (\d+) PASS expected=(\w+) actual=(\w+)(?: (.*))?", text)
        require(match and int(match[1]) == n and match[4] == match[5], f"Case {n} failed")
        row = dict(case=n, name=match[2], size=int(match[3]), result=match[5])
        if match[6]:
            for key, value in re.findall(r"(\w+)=(\d+|true|false)", match[6]):
                if key in ("calls", "pulse", "writes", "shape",
                           "touches", "ends", "clicks", "paints", "waits"):
                    row[key] = json.loads(value)
        results.append(row)
    return results


def read_run(adb):
    data = adb("logcat", "-d", "-v", "raw", "-s", TAG + ":I")
    ids = re.findall(r"^([0-9a-f]+) BEGIN count=\d+\s*$", data, re.M)
    if not ids:
        return "", []
    key = ids[-1] + " "
    return ids[-1], [s[len(key):] for s in data.splitlines() if s.startswith(key)]


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--serial", required=True)
    cli.add_argument("--report", type=Path, required=True)
    cli.add_argument("--apk", type=Path, default=APK)
    cli.add_argument("--release", type=Path, help="Also compare packaged arm64 Rust core with release")
    args = cli.parse_args()

    def adb(*parts):
        raw = subprocess.check_output(["adb", "-s", args.serial, *parts], timeout=35)
        return raw.decode("utf8", "replace").replace("\r", "").strip()

    aapt = Path(os.environ["ANDROID_HOME"]) / "build-tools/36.1.0" / ("aapt2.exe" if os.name=="nt" else "aapt2")
    info = subprocess.check_output([aapt, "dump", "badging", args.apk]).decode("utf8", "replace")
    require(info.startswith("package: name='" + PKG + "'") and "android.permission.INTERNET" not in info,
            "Only the offline lab APK is allowed")
    require(adb("shell", "am", "get-current-user") == "0", "Test user must be Android user 0")
    path = adb("shell", "pm", "path", "--user", "0", PKG).removeprefix("package:")
    require(re.fullmatch(rf"/data/app/[A-Za-z0-9+=_~.-]+/{re.escape(PKG)}-[A-Za-z0-9+=_~.-]+/base\.apk", path),
            "Install the lab APK first")
    digest = hashlib.sha256(args.apk.read_bytes()).hexdigest()
    require(adb("shell", "sha256sum", path).split()[0] == digest, "The installed test app differs from this build")
    arm = "lib/arm64-v8a/libcxstudy.so"
    with ZipFile(args.apk) as f:
        arm_digest = hashlib.sha256(f.read(arm)).hexdigest()
        for abi in LAB_ABIS:
            binary = f.read(f"lib/{abi}/libcxstudy.so")
            native.verify_adapters(binary, abi)
    if args.release:
        with ZipFile(args.release) as f:
            require(hashlib.sha256(f.read(arm)).hexdigest() == arm_digest, "arm64 binaries differ")
    old, previous = read_run(adb)
    require(not previous or previous[-1].startswith("END "), "Previous run unfinished")
    launch = adb("shell", "am", "start", "-W", "-S", "--user", "0", "-n", COMPONENT)
    require("Status: ok" in launch, "Could not launch lab")
    deadline = time.monotonic() + 240
    last = 0
    while time.monotonic() < deadline:
        time.sleep(3)
        key, lines = read_run(adb)
        if not key or key == old or not lines:
            continue
        if lines[-1].startswith("END "):
            checks = cases(lines)
            report = dict(device_abi=adb("shell", "getprop", "ro.product.cpu.abi"),
                          sdk=int(adb("shell", "getprop", "ro.build.version.sdk")),
                          lab_sha256=digest, arm64_sha256=arm_digest, compared_release=bool(args.release),
                          settings=True, route_checks=5, passed=len(checks), cases=checks)
            args.report.parent.mkdir(parents=True, exist_ok=True)
            args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf8")
            print("PASS", len(checks), "WebView cases, 5 JNI routes and settings")
            return
        if len(lines) >= last + 15:
            last = len(lines)
            print("Completed", last - 2, "cases", flush=True)
    raise TimeoutError("No complete test run")


if __name__ == "__main__":
    main()

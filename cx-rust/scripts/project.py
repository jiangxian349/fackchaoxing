"""Project metadata and common checks for the offline build and APK tools."""
import os
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
CORE = ROOT / "core"
WEB = CORE / "web"
APP = ROOT / "app"
SRC = APP / "src"
SCOPE = "com.chaoxing.mobile"
EXERCISE = SRC / "lab/assets/exercise.html"

# Keep core/build_native.py directly executable by Gradle. All Python callers
# use this one import and leave the rest of the process's module search intact.
sys.path.insert(0, str(CORE))
try:
    import build_native as native
finally:
    sys.path.pop(0)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def properties():
    values = {}
    for line in (ROOT / "gradle.properties").read_text("utf8").splitlines():
        if line.startswith("cx."):
            key, sep, value = line[3:].partition("=")
            require(sep and value and key not in values, f"Invalid or duplicate cx.{key}")
            values[key] = value
    return values


META = properties()
MODULE = META["moduleId"]
LAB = META["labId"]
VERSION = META["versionName"]
CODE = int(META["versionCode"])
for package in (MODULE, LAB):
    require(re.fullmatch(r"[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*)+", package), "Invalid package")
require(MODULE != LAB and SCOPE not in (LAB, MODULE), "Application IDs must be distinct")
require(0 < CODE <= 2_100_000_000, "Invalid Android version code")
require(re.fullmatch(r"\d+\.\d+\.\d+(?:-[a-zA-Z0-9.-]+)?", VERSION), "Invalid version")


def architectures(key):
    entries = tuple(META[key].split(","))
    require(len(set(entries)) == len(entries) and set(entries) <= native.TARGETS.keys(),
            f"Unknown or duplicate ABI in cx.{key}")
    return entries


MODULE_ABIS = architectures("moduleAbis")
LAB_ABIS = architectures("labAbis")


def host_env(**extra):
    """Use identical input tracking for the desktop suite and TLS loopback."""
    return dict(os.environ, CX_STUDY_BUILD_INPUT=native.source_digest(), **extra)

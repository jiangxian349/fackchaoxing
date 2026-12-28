"""Build the Rust core for API 26+. No change to the user's Rust defaults."""

from pathlib import Path
import argparse
import hashlib
import os
import struct
import subprocess as sp
import sys

ROOT = Path(__file__).resolve().parent
TARGETS = {
    "arm64-v8a": ("aarch64-linux-android", 183),
    "x86_64": ("x86_64-linux-android", 62),
}


def verify_adapters(blob, label):
    """Check both Cargo outputs and copies extracted from the lab and module APKs."""
    for path in sorted((ROOT / "web").glob("*.js")):
        data = path.read_bytes()
        if not data or data not in blob:
            raise ValueError(f"Missing or stale adapter in {label}: {path.name}")


def source_digest():
    """Cloud sync and archives may restore old timestamps. Include source bytes."""
    paths = [ROOT / name for name in ("Cargo.lock", "Cargo.toml", "build_native.py")]
    paths.extend((ROOT / "src").rglob("*.rs"))
    paths.extend((ROOT / "web").rglob("*.js"))
    digest = hashlib.sha256()
    for path in sorted(paths):
        digest.update(path.relative_to(ROOT).as_posix().encode("utf8") + b"\0")
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    return digest.hexdigest()


def verify_blob(raw, machine, core=True):
    if raw[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", raw, 18)[0] != machine:
        raise ValueError("Expected a 64-bit little-endian library for the selected ABI")
    pos = struct.unpack_from("<Q", raw, 32)[0]
    width, count = struct.unpack_from("<HH", raw, 54)
    loads = []
    for i in range(count):
        seg = struct.unpack_from("<IIQQQQQQ", raw, pos + i * width)
        if seg[0] == 1:
            loads.append(seg[-1])
    if not loads or min(loads) < 16384:
        raise ValueError("Expected 16 KiB ELF alignment")
    if core and any(b"Java_dev_cx_study_platform_Native_"+api+b"\0" not in raw for api in (b"engine", b"pageScript")):
        raise ValueError("JNI entry missing")


def toolchain_env(abi):
    triple, _ = TARGETS[abi]
    ndk = Path(os.environ["ANDROID_NDK_HOME"])
    host = {"win32": "windows-x86_64", "linux": "linux-x86_64", "darwin": "darwin-x86_64"}[
        sys.platform
    ]
    tools = ndk / "toolchains/llvm/prebuilt" / host / "bin"
    exe = ".exe" if os.name == "nt" else ""
    clang, ar = tools / ("clang" + exe), tools / ("llvm-ar" + exe)
    if not clang.is_file() or not ar.is_file():
        raise FileNotFoundError("Set ANDROID_NDK_HOME to the installed NDK")
    env = os.environ.copy()
    target = triple.replace("-", "_")
    cmake = Path(os.environ["ANDROID_HOME"]) / "cmake/3.22.1/bin"
    env["PATH"] = str(cmake) + os.pathsep + env["PATH"]
    env["ANDROID_NDK"] = str(ndk)
    env["CMAKE_GENERATOR"] = "Ninja"
    env["CMAKE_TOOLCHAIN_FILE_" + target] = str(ndk / "build/cmake/android.toolchain.cmake")
    env["CC_" + target] = str(clang)
    env["AR_" + target] = str(ar)
    env["CFLAGS_" + target] = "--target=" + triple + "26 -fvisibility=hidden"
    key = "CARGO_TARGET_" + target.upper() + "_"
    env[key + "LINKER"] = str(clang)
    # Encoded arguments keep paths containing spaces intact. Dependency panic
    # locations should not disclose the developer's local account name.
    cargo_home = Path(env.get("CARGO_HOME", Path.home() / ".cargo")).resolve()
    env["CARGO_ENCODED_RUSTFLAGS"] = "\x1f".join([
        "-Clink-arg=--target=" + triple + "26",
        "-Clink-arg=-Wl,-z,max-page-size=16384",
        "-Clink-arg=-Wl,--exclude-libs,ALL",
        # APS2 relocation packing is available since API 23 (minSdk 26).
        "-Clink-arg=-Wl,--icf=safe,--pack-dyn-relocs=android",
        f"--remap-path-prefix={cargo_home}=/cargo",
    ])
    env["CX_STUDY_BUILD_INPUT"] = source_digest()
    return env


def build(abi, out):
    triple, machine = TARGETS[abi]
    env = toolchain_env(abi)
    sp.run(
        ["cargo", "build", "--lib", "--release", "--locked", "--target", triple],
        cwd=ROOT,
        env=env,
        check=True,
    )
    source = Path(env.get("CARGO_TARGET_DIR", ROOT / "target")) / triple / "release/libcxstudy.so"
    if env["CX_STUDY_BUILD_INPUT"] != source_digest():
        raise RuntimeError("Sources changed during the Rust build. Build again.")
    data = source.read_bytes()
    verify_blob(data, machine)
    verify_adapters(data, abi)
    dest = out / abi / "libcxstudy.so"
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(data)
    if dest.read_bytes() != data:
        raise IOError("Native library copy is incomplete")
    print("PASS", abi, len(data), "bytes, 16 KiB aligned, JNI exported", flush=True)
    return dest


if __name__ == "__main__":
    cli = argparse.ArgumentParser()
    cli.add_argument("abi", nargs="+", choices=TARGETS)
    cli.add_argument("--out", type=Path, required=True)
    args = cli.parse_args()
    for arch in args.abi:
        build(arch, args.out)

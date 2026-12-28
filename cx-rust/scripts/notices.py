"""Create the dependency inventory from Cargo and Android release metadata, offline."""
from pathlib import Path
from xml.etree import ElementTree
from collections import defaultdict
import os
import re
import subprocess

from project import APP, CORE, MODULE_ABIS, ROOT, native

OUT = ROOT / "notices"


def varint(data, pos):
    value = shift = 0
    while pos < len(data) and shift <= 63:
        byte = data[pos]
        pos += 1
        value |= (byte & 127) << shift
        if byte < 128:
            return value, pos
        shift += 7
    raise ValueError("Invalid protobuf value")


def fields(data):
    pos = 0
    while pos < len(data):
        key, pos = varint(data, pos)
        if key & 7 == 0:
            value, pos = varint(data, pos)
        elif key & 7 == 2:
            length, pos = varint(data, pos)
            value = data[pos:pos + length]
            pos += length
        else:
            raise ValueError("Unsupported Android metadata type")
        yield key >> 3, value


def android():
    directory = APP / "build/intermediates/metadata_library_dependencies_report/moduleRelease"
    pb, = directory.rglob("dependencies.pb")
    cache = Path(os.getenv("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1"
    rows = set()
    for tag, value in fields(pb.read_bytes()):
        if tag != 1:
            continue
        component = dict(fields(dict(fields(value))[1]))
        group, lib, version = [component[n].decode() for n in [1, 2, 5]]
        if not all(re.fullmatch(r"[a-zA-Z0-9.+_-]+", s) for s in [group, lib, version]):
            raise ValueError("Invalid coordinates")
        pom, = (cache / group / lib / version).glob("*/*.pom")
        tree = ElementTree.parse(pom)
        license_names = [n.text for n in tree.findall(".//{*}licenses/{*}license/{*}name")]
        parent = tree.find("{*}parent")
        if not license_names and parent is not None:
            path = [parent.findtext("{*}" + key) for key in ("groupId", "artifactId", "version")]
            if not all(s and re.fullmatch(r"[a-zA-Z0-9_+-][a-zA-Z0-9.+_-]*", s) for s in path):
                raise ValueError("Invalid parent coordinates")
            inherited, = cache.joinpath(*path).glob("*/*.pom")
            license_names = [n.text for n in ElementTree.parse(inherited).findall(".//{*}licenses/{*}license/{*}name")]
        if not license_names:
            raise ValueError("No license in " + lib)
        rows.add(f"{group}:{lib}:{version} | {', '.join(license_names)}")
    data = ["Android release classpath, from AGP metadata and locally resolved POMs.", "",
            *sorted(rows), "", "Miuix, Copyright 2025 compose-miuix-ui contributors.",
            "libxposed API 101.0.1 is compile-only. It is supplied by the runtime framework.",
            "Gradle wrapper 8.14.3, Copyright Gradle, Inc., Apache License 2.0."]
    (OUT / "android.txt").write_text("\n".join(data) + "\n", encoding="utf8")
    print("Android runtime artifacts", len(rows))


def rust():
    registry = Path(os.getenv("CARGO_HOME", Path.home() / ".cargo")) / "registry/src"
    texts, crates = defaultdict(list), {}
    for abi in MODULE_ABIS:
        target = native.TARGETS[abi][0]
        tree = subprocess.check_output([
            "cargo", "tree", "--offline", "--locked", "--target", target,
            "-e", "normal", "--prefix", "none", "--format", "{p}|{l}|{r}",
        ], cwd=CORE, text=True, encoding="utf8")
        for line in tree.splitlines()[1:]:
            name, license_id, repo = line.split("|")
            crate = name.split(" (")[0].replace(" v", "-")
            if crate in crates:
                continue
            if not re.fullmatch(r"[a-zA-Z0-9.+_-]+", crate):
                raise ValueError("Invalid package")
            crates[crate] = (license_id, repo.removesuffix(" (*)"))
            directory, = registry.glob("index.crates*/" + crate)
            files = sorted(p for p in directory.iterdir() if p.is_file() and
                           p.name.lower().startswith(("license","notice","copying","copyright","licence")))
            if not files and not ("Apache-2.0" in license_id and crate.startswith("jni-sys-macros-")):
                raise ValueError("Missing notice for " + crate)
            for path in files:
                text = path.read_text("utf8").strip()
                texts[text].append(crate + " / " + path.name)
    # Preserve a bundled copy across dependency changes when it still matches.
    apache = OUT / "Apache-2.0.txt"
    if not apache.is_file() or apache.read_text("utf8").strip() not in texts:
        license_text = next(t for t in texts if t.startswith("Apache License") and "Version 2.0" in t)
        apache.write_text(license_text + "\n", encoding="utf8")
    data = ["Rust crates in the locked Android dependency tree, including proc macros.",
            "Apache License 2.0 is included in Apache-2.0.txt.", ""]
    for name, info in sorted(crates.items()):
        data.append(" | ".join([name, *info]))
    for text, names in texts.items():
        data.extend(["", "-" * 72, *names, "", text])
    (OUT / "rust.txt").write_text("\n".join(data)+"\n", encoding="utf8")
    print("Rust crates", len(crates))


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    rust()
    android()

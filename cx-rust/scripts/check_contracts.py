"""Fast, offline source checks. Run as part of preBuild and on their own."""
import ast
import re
import tomllib

from project import (APP, CORE, LAB_ABIS, MODULE_ABIS, ROOT, SCOPE, SRC, VERSION, WEB,
                     native, require)

RUST = CORE / "src"
PLATFORM = SRC / "main/java/dev/cx/study/platform"
META = SRC / "module/resources/META-INF/xposed"


def read(path):
    return path.read_text("utf8")


def same(left, right, label):
    require(left and left == right, f"{label}: {left!r} != {right!r}")


def release_identity():
    cargo = tomllib.loads(read(CORE / "Cargo.toml"))
    same(VERSION, cargo["package"]["version"], "Gradle vs Cargo version")
    locked = tomllib.loads(read(CORE / "Cargo.lock"))["package"]
    require(not {"rusqlite", "libsqlite3-sys"}.intersection(p["name"] for p in locked),
            "Unexpected database dependency")
    own = [p["version"] for p in locked if p["name"] == cargo["package"]["name"]]
    same([VERSION], own, "Cargo.lock version")
    if (ROOT.parent / "VERSION").is_file() and (ROOT.parent / ".git").exists():
        same(VERSION, read(ROOT.parent / "VERSION").strip(), "Repository VERSION")
    gradle = read(APP / "build.gradle")
    same(set(re.findall(r"gradleProperty\('cx\.(\w+)'\)", gradle)),
         {"versionCode", "versionName", "moduleId", "labId", "moduleAbis", "labAbis"}, "Gradle properties")
    same(MODULE_ABIS, ("arm64-v8a",), "Module must be ARM64 only")
    same(set(LAB_ABIS), {"arm64-v8a", "x86_64"}, "Lab architectures")
    same(set(native.TARGETS), set(LAB_ABIS), "Native build targets")
    same([SCOPE], read(META / "scope.list").split(), "Module scope")
    same(["dev.cx.study.hook.StudyModule"], read(META / "java_init.list").split(), "Entry")
    require('android.permission.INTERNET' not in read(SRC / "lab/AndroidManifest.xml"),
            "The lab must stay offline")


def boundaries():
    for path in SRC.rglob("*"):
        if path.suffix not in {".kt", ".java"}:
            continue
        text = read(path)
        require(re.fullmatch("[A-Z][A-Za-z0-9]*", path.stem), f"Class/file name: {path}")
        area, lang, *package = path.relative_to(SRC).parts[:-1]
        require(area in {"main", "module", "lab"} and lang == ("kotlin" if path.suffix == ".kt" else "java"),
                f"Unexpected source set: {path}")
        declared = re.search(r"(?m)^package\s+([\w.]+)", text)
        require(declared and declared[1] == ".".join(package), f"Package and path disagree: {path}")
        if area != "lab":
            require("dev.cx.study.lab" not in text, f"Lab dependency in {path.name}")
        if area == "main":
            require("dev.cx.study.hook" not in text and "libxposed" not in text, f"Host dependency in {path.name}")
        if package[-1] == "platform":
            require("dev.cx.study.ui" not in text and "androidx.compose" not in text, f"UI dependency in {path.name}")
        if package[-1] == "ui" and path.name != "SettingsModel.kt":
            require("dev.cx.study.platform" not in text, f"View bypasses model: {path.name}")
        if re.search(r"\bNative\.run\s*\(", text):
            require(path == PLATFORM / "Engine.java", f"Raw JNI call in {path.name}")
    for path in RUST.rglob("*.rs"):
        text = read(path)
        require(re.fullmatch("[a-z][a-z0-9_]*", path.stem), f"Rust module name: {path.name}")
        area = path.relative_to(RUST).parts[0].split(".")[0]
        if area not in ("android", "lib"):
            require(not re.search(r"\b(?:jni|android)::", text), f"JNI outside Android boundary: {path.name}")
        if area in ("answer", "session", "client"):
            imports = " ".join(re.findall(r"\buse\s+crate::([^;]+);", text))
            direct = " ".join(re.findall(r"\bcrate::(\w+)", text))
            blocked = {"engine"}
            if area != "client":
                blocked.update({"client", "Fetch", "Https"})
                require("ureq::" not in text, f"Network dependency: {path}")
            forbidden = blocked.intersection(re.findall(r"\w+", imports + " " + direct))
            require(not forbidden, f"Wrong dependency direction in {path}: {forbidden}")
    for path in (ROOT / "scripts").glob("*.py"):
        require(re.fullmatch("[a-z][a-z0-9_]*", path.stem), f"Script name: {path.name}")
        ast.parse(read(path), filename=str(path))


def bridge():
    java = read(PLATFORM / "Engine.java")
    used = set(re.findall(r'(?:\bop\(|\.put\("op",\s*)"(\w+)"', java))
    arms = re.findall(r'(?m)^\s*("[a-zA-Z]+"(?:\s*\|\s*"[a-zA-Z]+")*)\s*=>',
                      read(RUST / "engine.rs"))
    supported = set(re.findall(r'"(\w+)"', " ".join(arms)))
    same(used, supported, "Engine operations")
    native = read(RUST / "android.rs")
    methods = set(re.findall(r"native byte\[\] (\w+)\(", read(PLATFORM / "Native.java")))
    same(methods, set(re.findall(r"\bJava_dev_cx_study_platform_Native_(\w+)", native)), "JNI symbols")
    same(methods, {"engine", "pageScript"}, "JNI surface")
    print(f"PASS {len(used)} operations, {len(methods)} JNI methods")


def web():
    paths = {p.name for p in WEB.glob("*.js")}
    same(paths, set(re.findall(r'include_str!\("\.\./web/([^"]+)"\)', read(RUST / "web.rs"))),
         "Bundled adapters")
    for path in WEB.glob("*.js"):
        require(re.fullmatch("[a-z][a-z0-9_]*", path.stem), f"Web module name: {path.name}")
        require(not re.search(r"\b(?:fetch|eval|alert|prompt|confirm)\s*\(|\bXMLHttpRequest\b", read(path)),
                f"Unexpected network, dynamic code or popup in {path.name}")
    phases = set(re.findall(r'put\("phase",\s*"(\w+)"\)', read(PLATFORM / "StudySession.java")))
    same(phases, set(re.findall(r"case '(\w+)'", read(WEB / "page.js"))), "WebView commands")
    reducer = read(RUST / "session.rs").split("#[cfg(test)]")[0]
    results = set(re.findall(r'"phase"\s*:\s*"(\w+)"', reducer))
    session = read(PLATFORM / "StudySession.java")
    dispatch = re.search(r'switch\s*\(\s*effect\.getString\("phase"\)\s*\)\s*\{(.*?)default\s*:',
                         session, re.S)
    require(dispatch, "Missing reducer effect switch")
    handled = set(re.findall(r'case\s+"(\w+)"', dispatch[1]))
    require(re.search(r'"resolve"\.equals\(action\.optString\("phase"\)\)', session),
            "Missing initial phase")
    same(results, handled | {"resolve"}, "Reducer effects")
    signals = set(re.findall(r"'(option_\w+)'", "\n".join(read(p) for p in WEB.glob("*.js"))))
    same(signals, set(re.findall(r'"(option_\w+)"', reducer)) - {"option_blocked"}, "Option signals")
    print(f"PASS {len(paths)} web files, {len(phases)} web commands, {len(results)} effects")


def main():
    release_identity()
    boundaries()
    bridge()
    web()
    print(f"PASS module boundaries and release identity {VERSION}")


if __name__ == "__main__":
    main()

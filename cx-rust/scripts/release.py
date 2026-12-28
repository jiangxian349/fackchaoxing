"""Sign a standalone module with a user-supplied identity or check a finished APK."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import struct
import subprocess
import zipfile

from project import (APP, CODE, MODULE, MODULE_ABIS, SCOPE, SRC, VERSION as NAME, WEB,
                     native, require)

TOOLS = Path(os.environ["ANDROID_HOME"]) / "build-tools/36.1.0"
EXE = ".exe" if os.name == "nt" else ""
SIGNER = TOOLS / "lib/apksigner.jar"
UNSIGNED = APP / "build/outputs/apk/module/release/app-module-release-unsigned.apk"
LIBRARIES = ("libcxstudy.so","libandroidx.graphics.path.so")

def verify_feedback(apk):
    """Review the app's own transient messages. The full-screen settings
    container, user-opened selectors and the host's UI are outside this check."""
    product = [p for area in ("main", "module")
               for p in (SRC / area).rglob("*")
               if p.suffix in (".kt", ".java")]
    forbidden = re.compile(r"\b(?:Toast|Snackbar|AlertDialog|SuperDialog|notifyUser|showSnackbar|PopupWindow)\b")
    for p in product:
        require(not forbidden.search(p.read_text("utf8")), "Popup API in " + p.name)
    for p in WEB.glob("*.js"):
        require(not re.search(r"\b(?:alert|confirm|prompt)\s*\(", p.read_text("utf8")),
                "Script popup in " + p.name)
    require(product, "Missing platform sources")
    dex_count = 0
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                dex_count += 1
                data = z.read(name)
                for marker in ("Landroid/widget/Toast;", "Landroid/app/AlertDialog;",
                               "放弃未保存的修改？", "学伴设置打开失败"):
                    require(marker.encode() not in data, "Popup reference in " + name)
            elif name.endswith("/libcxstudy.so"):
                data = z.read(name)
                for marker in ("AI 返回了空答案，已保留原内容", "未读到题目正文，未发起请求",
                               "未确认写入，已停止翻页", "当前选项与答案一致"):
                    require(marker.encode() not in data, "Answer notification in " + name)
    require(dex_count, "No DEX found")
    return dict(platform_sources=len(product), dex_checked=dex_count, toast_references=0,
                popup_api_check_passed=True)

def run(*args):
    return subprocess.check_output(args, text=True, encoding="utf8", errors="replace")

def sign(source, dest):
    names = ("CX_KEYSTORE", "CX_KEY_ALIAS", "CX_STORE_PASS", "CX_SIGNER_PASS")
    require(all(os.environ.get(k) for k in names), "Signing environment not supplied")
    require(source.resolve() != dest.resolve(), "Use a separate output path")
    dest.parent.mkdir(parents=True, exist_ok=True)
    run("java", "-jar", SIGNER, "sign", "--ks", os.environ["CX_KEYSTORE"],
        "--ks-key-alias", os.environ["CX_KEY_ALIAS"], "--ks-pass", "env:CX_STORE_PASS",
        "--key-pass", "env:CX_SIGNER_PASS", "--v1-signing-enabled", "true",
        "--v2-signing-enabled", "true", "--v3-signing-enabled", "true",
        "--v4-signing-enabled", "false", "--out", dest, source)

def class_names(dex):
    require(dex[:4] == b"dex\n", "Unknown class format")
    _, strings, _, types = struct.unpack_from("<4I", dex, 56)
    count, definitions = struct.unpack_from("<2I", dex, 96)
    def u32(offset):
        return struct.unpack_from("<I", dex, offset)[0]

    for i in range(count):
        class_id=u32(definitions+i*32)
        offset=u32(strings+u32(types+class_id*4)*4)
        while dex[offset]&128:
            offset+=1
        yield dex[offset+1:dex.index(b"\0",offset+1)]

def verify(apk, expected=None):
    report=run("java","-jar",SIGNER,"verify","--min-sdk-version","21","--verbose","--print-certs",apk)
    ids=re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})",report)
    require(len(ids)==1, "Expected one signing identity")
    if expected:
        require(ids[0]==expected.lower(),"Unexpected signing identity")
    for scheme in "123":
        require(re.search("Verified using v"+scheme+r" scheme [^\n]+: true",report),"Signing scheme missing")
    run(TOOLS/("zipalign"+EXE),"-c","-P","16","4",apk)
    aapt=TOOLS/("aapt2"+EXE)
    badge=run(aapt,"dump","badging",apk)
    manifest=run(aapt,"dump","xmltree","--file","AndroidManifest.xml",apk)
    require(f"package: name='{MODULE}' versionCode='{CODE}' versionName='{NAME}'" in badge, "Wrong application/version")
    require("application-debuggable" not in badge and ":testOnly(" not in manifest, "Test build")
    require("dev.cx.study.ui.SettingsActivity" in badge and "dev.cx.study.platform.StudyBridge" not in manifest,"Unexpected components")
    permissions=re.findall(r"^uses-permission: name='([^']+)'",badge,re.M)
    require(set(permissions)=={MODULE+".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"},"Unexpected permission")
    classes=set()
    with zipfile.ZipFile(apk) as f:
        names=f.namelist()
        require(len(names)==len(set(names)) and f.testzip() is None,"Corrupt or duplicate entries")
        meta="META-INF/xposed/"
        require({n[len(meta):] for n in names if n.startswith(meta)}=={"module.prop","java_init.list","scope.list"}, "Unexpected module entry")
        require(f.read(meta+"scope.list").decode().split()==[SCOPE], "Unexpected scope")
        require(f.read(meta+"java_init.list").decode().split()==["dev.cx.study.hook.StudyModule"], "Unexpected entry")
        require(set(f.read(meta+"module.prop").decode().split())=={"minApiVersion=101","targetApiVersion=102","staticScope=true"}, "API mismatch")
        libs=sorted(n for n in names if n.startswith("lib/"))
        require(libs==sorted(f"lib/{arch}/{lib}" for arch in MODULE_ABIS for lib in LIBRARIES),"Unexpected native library")
        for name in libs:
            _,arch,lib=name.split("/")
            data=f.read(name)
            require(f.getinfo(name).compress_type==zipfile.ZIP_STORED,"Compressed native library")
            native.verify_blob(data,native.TARGETS[arch][1],core=lib=="libcxstudy.so")
            if lib=="libcxstudy.so":
                require(not re.search(rb"(?i)(?:[a-z]:[\\/](?:Users|Documents and Settings)[\\/]|/(?:home|Users)/)[^/\\\x00\r\n]+[\\/]",data),
                        "Unexpected local user directory in native code")
                native.verify_adapters(data, arch)
                require(b"Java_dev_cx_study_platform_Native_bank" not in data and
                        b"sqlite3_open" not in data, "Retired native storage in release")
        require(not any(n.lower().endswith((".keystore",".p12",".jks",".apk","exercise.html","xposed_init")) for n in names),"Development file")
        for n in names:
            if re.fullmatch(r"classes\d*\.dex",n):
                classes.update(class_names(f.read(n)))
            if n.endswith((".dex",".so",".arsc",".xml",".js",".html")):
                raw=f.read(n)
                for token in ("卡密","激活码","激活卡","试用到期","libnative-lib.so","libcxbank.so","本地题库","外部题库","records.db","store-key",
                    "dev.cx.study.lab","CxStudyLab","ProbeActivity","Lcom/yinshibai/chaoxingx/"):
                    require(token.encode() not in raw and token.encode("utf-16le") not in raw,"Unexpected artifact in "+n)
        for descriptor in ("Ldev/cx/study/hook/StudyModule;","Ldev/cx/study/platform/Native;",
                "Ldev/cx/study/ui/SettingsActivity;"):
            require(descriptor.encode() in classes,"Missing entry class "+descriptor)
        for prefix in (b"Lcom/yinshibai/", b"Ldev/cx/study/lab/", b"Lio/github/libxposed/"):
            require(not any(k.startswith(prefix) for k in classes),"Non-shippable classes")
    return dict(package=MODULE,version=NAME,code=CODE,size=apk.stat().st_size,sha256=hashlib.sha256(apk.read_bytes()).hexdigest(),
        certificate=ids[0],schemes=[1,2,3],classes=len(classes),page_size_kib=16,
        scope=[SCOPE],libraries=libs,adapter_source_matches=True,
        checked_legacy_classes=0,test_components=0,permissions=permissions,feedback=verify_feedback(apk))

def main():
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("apk",type=Path)
    cli.add_argument("--sign",action="store_true",help="Sign the unsigned build from Gradle")
    cli.add_argument("--certificate",help="Required SHA-256 of signing certificate")
    cli.add_argument("--report",type=Path)
    opts=cli.parse_args()
    if opts.sign:
        sign(UNSIGNED,opts.apk)
    result=verify(opts.apk,opts.certificate)
    output=json.dumps(result,ensure_ascii=False,indent=2)
    if opts.report:
        opts.report.write_text(output+"\n",encoding="utf8")
    print(output)

if __name__=="__main__":
    main()

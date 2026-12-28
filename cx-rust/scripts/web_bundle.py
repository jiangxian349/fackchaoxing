"""Load the same byte strings as JNI, including optional local web fixtures."""
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory

from project import CORE, WEB


def expressions(web=None):
    core = CORE
    with TemporaryDirectory(prefix="study-web-") as tmp:
        work = Path(tmp)
        if web and web.resolve() != WEB:
            for sub, name in [("src", "web.rs"), ("examples", "web_bundle.rs")]:
                (work / sub).mkdir()
                shutil.copyfile(core / sub / name, work / sub / name)
            (work / "web").mkdir()
            for path in web.glob("*.js"):
                shutil.copyfile(path, work / "web" / path.name)
            core = work
        tool = work / ("bundle.exe" if os.name == "nt" else "bundle")
        subprocess.run(["rustc", "--edition=2021", "examples/web_bundle.rs", "-o", tool],
                       cwd=core, check=True)
        body, probe = subprocess.check_output([tool]).decode("utf8").split("\x00")
        return body, probe

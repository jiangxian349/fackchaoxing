"""Check the desktop code and every Android target, including the JNI layer."""
import subprocess as sp

from project import CORE, ROOT, WEB, host_env, native


def run(*cmd, env=None):
    sp.run(cmd, check=True, cwd=CORE, env=env)


if __name__ == "__main__":
    env = host_env()
    run("cargo", "fmt", "--all", "--check")
    for file in sorted(WEB.glob("*.js")):
        run("node", "--check", file)
    run("node", "--check", ROOT / "scripts/choice_matrix.js")
    run("rustfmt", "--edition", "2021", "--check", ROOT / "scripts/compat.rs")
    run("cargo", "test", "--locked", env=env)
    run("cargo", "clippy", "--locked", "--all-targets", "--", "-D", "warnings", env=env)
    for abi, (target, _) in native.TARGETS.items():
        print("Checking", abi, flush=True)
        run("cargo", "clippy", "--locked", "--release", "--lib", "--target", target, "--",
            "-D", "warnings", env=native.toolchain_env(abi))

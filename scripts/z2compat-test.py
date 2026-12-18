#!/usr/bin/env python3
"""Guest tests, no package operations, no build. Use --owners in the updated z2k."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"


def check_commands(work):
    helper = work / "service.py"
    helper.write_text((ASSETS / "z2term-service.py").read_text().replace(
        'Path("/run" if os.geteuid() == 0 else "/tmp")', f"Path({str(work)!r})"))
    wrapper = work / "z2compat"
    wrapper.write_text((ASSETS / "z2compat").read_text().replace(
        "/usr/local/lib/z2term-service.py", str(helper)))
    def run(*args, code=0, env=None):
        p = subprocess.run(["/bin/sh", wrapper, *args], env=env, text=True,
                           capture_output=True, timeout=12)
        assert p.returncode == code, (args, p.returncode, p.stdout, p.stderr)
        return p.stdout

    for tool, plan, install in [("apk", "add --simulate", "add --interactive"),
                                ("pacman", "-Sp", "-S"), ("apt-get", "-s install", "install")]:
        exe = work / tool
        exe.write_text('#!/bin/sh\necho "$@"\n')
        exe.chmod(0o700)
        env = {"PATH": str(work)}
        assert run("plan", "pkg", env=env).strip() == plan + " pkg"
        assert run("install", "pkg", env=env).splitlines()[0] == install + " pkg"
        run("install", "--bad", env=env, code=2)
        exe.unlink()
    run("status", "../bad", code=1)
    run("start", "test", "false", code=1)
    run("status", "test", code=3)
    run("start", "test", "sleep", "25")
    try:
        run("start", "test", "sleep", "25", code=1)
        run("restart", "test", "/missing/z2compat-test", code=1)
        run("status", "test")
        run("restart", "test", "sh", "-c", "echo ready; exec sleep 25")
        assert "running" in run("status", "test")
        assert "ready" in run("log", "test")
    finally:
        run("stop", "test")
    run("status", "test", code=3)
    state = work / f"z2term-services-{os.geteuid()}" / "test.pid"
    state.write_text(f"{os.getpid()} 0\n")
    run("status", "test", code=3)
    assert not state.exists()


def check_owners(work):
    assert os.geteuid() == 0 and os.environ.get("Z2K_OWNERS") == "1"
    work.chmod(0o777)
    existing = work / "existing"
    existing.touch()
    existing.chmod(0o666)
    folder = work / "dir"
    target = folder / "file"
    subprocess.run([sys.executable, "-B", "-c", """
import os, sys
os.setgid(1234)
os.setuid(1234)
os.mkdir(sys.argv[1])
with open(sys.argv[2], "w") as f:
    assert os.fstat(f.fileno()).st_uid == 1234
open(sys.argv[3], "a").close()
""", folder, target, existing], check=True)
    assert existing.stat().st_uid == 0
    assert folder.stat().st_uid == target.stat().st_gid == 1234
    os.chown(target, 2345, -1)
    with target.open() as f:
        assert os.fstat(f.fileno()).st_uid == 2345
        assert os.fstat(f.fileno()).st_gid == 1234
        os.fchown(f.fileno(), 0, 0)
    assert target.stat().st_uid == target.stat().st_gid == 0


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(dir="/tmp") as td:
        (check_owners if "--owners" in sys.argv else check_commands)(Path(td))
    print("OK")

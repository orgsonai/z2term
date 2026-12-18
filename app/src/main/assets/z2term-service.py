# z2term-compat
"""Track explicitly started foreground services. Never run commands from state files."""
import fcntl
import os
from pathlib import Path
import re
import select
import shutil
import signal
import subprocess
import sys
import time


def identity(pid):
    # comm can include spaces and closing parentheses. Field 22 is starttime.
    fields = Path(f"/proc/{pid}/stat").read_bytes().rsplit(b") ", 1)[1].split()
    if fields[0] in (b"Z", b"X") or int(fields[3]) != pid:
        return None
    return int(fields[19])


def tracked(state):
    if not state.exists():
        return None
    pid, started = map(int, state.read_text().split())
    if pid <= 1:
        raise ValueError("invalid PID")
    try:
        if identity(pid) == started:
            return pid, started
    except FileNotFoundError:
        pass
    state.unlink()
    return None


def stop(current, state):
    pid, started = current
    # Pin the process before checking its start time again. Never signal a reused PID.
    fd = os.pidfd_open(pid)
    try:
        if identity(pid) != started:
            raise RuntimeError("process identity changed")
        signal.pidfd_send_signal(fd, signal.SIGTERM)
        poller = select.poll()
        poller.register(fd, select.POLLIN)
        if not poller.poll(5000):
            raise RuntimeError("still running after SIGTERM")
    finally:
        os.close(fd)
    state.unlink()


def main():
    if len(sys.argv) < 3:
        raise ValueError("usage: z2compat start|restart NAME COMMAND... or status|stop|log NAME")
    action, name, *cmd = sys.argv[1:]
    if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.-]{0,63}", name):
        raise ValueError("invalid service name")
    if action not in ("start", "restart", "status", "stop", "log") or bool(cmd) != (action in ("start", "restart")):
        raise ValueError("check arguments with z2compat --help")
    if cmd and not shutil.which(cmd[0]):
        raise ValueError(f"command not found: {cmd[0]}")
    if sys.version_info < (3, 9) or not hasattr(os, "pidfd_open") or not hasattr(signal, "pidfd_send_signal"):
        raise RuntimeError("service control requires Python 3.9+ with pidfd support")
    original_mask = os.umask(0o077)
    root = Path("/run" if os.geteuid() == 0 else "/tmp") / f"z2term-services-{os.geteuid()}"
    root.mkdir(mode=0o700, exist_ok=True)
    if root.is_symlink() or root.stat().st_uid != os.geteuid() or root.stat().st_mode & 0o077:
        raise RuntimeError("unsafe service directory")
    state = root / (name + ".pid")
    log = root / (name + ".log")
    with (root / (name + ".lock")).open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        if action == "log":
            with log.open("rb") as src:
                src.seek(max(0, os.fstat(src.fileno()).st_size - 16384))
                sys.stdout.buffer.write(src.read(16384))
            return 0
        current = tracked(state)
        if action == "status":
            print(name, "running pid=" + str(current[0]) if current else "stopped")
            return 0 if current else 3
        if current:
            if action == "start":
                raise RuntimeError(f"{name} already running (pid={current[0]})")
            stop(current, state)
        if action == "stop":
            print(name, "stopped")
            return 0
        # Refuse to start a process if this kernel cannot signal it safely.
        probe = os.pidfd_open(os.getpid())
        try:
            signal.pidfd_send_signal(probe, 0)
        finally:
            os.close(probe)
        with log.open("wb") as out:
            proc = subprocess.Popen(cmd, stdin=subprocess.DEVNULL, stdout=out,
                                    stderr=subprocess.STDOUT, start_new_session=True, umask=original_mask)
        try:
            time.sleep(0.6)
            if proc.poll() is not None:
                raise RuntimeError(f"exited ({proc.returncode}), check z2compat log {name}")
            started = identity(proc.pid)
            if started is None:
                raise RuntimeError("foreground process required")
            tmp = root / (name + ".new")
            tmp.write_text(f"{proc.pid} {started}\n")
            tmp.replace(state)
        except BaseException:
            if proc.poll() is None:
                proc.terminate()
            raise
        print(name, "running pid=" + str(proc.pid))
        return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, RuntimeError, IndexError) as exc:
        sys.exit(f"z2compat: {exc}")

# z2term-compat
"""Track explicitly started foreground services. Never run commands from state files."""
import fcntl
import os
from pathlib import Path
import re
import select
import shlex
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


UNIT_DIRS = ("/etc/systemd/system", "/run/systemd/system", "/usr/local/lib/systemd/system",
             "/usr/lib/systemd/system", "/lib/systemd/system")
FOREGROUND_TYPES = ("simple", "exec", "notify", "notify-reload", "idle", "dbus")
# Keys this reader turns into the command. Others are listed so the user knows they were skipped.
HANDLED = {"Type", "ExecStart", "ExecStartPre", "Environment", "EnvironmentFile", "User", "Group",
           "WorkingDirectory", "RuntimeDirectory", "StateDirectory", "CacheDirectory", "LogDirectory",
           "ConfigurationDirectory", "DynamicUser"}
QUIET = {"Restart", "RestartSec", "ExecReload", "ExecStop", "KillMode", "KillSignal", "TimeoutStopSec",
         "TimeoutStartSec", "TimeoutSec", "SuccessExitStatus", "StandardOutput", "StandardError", "SyslogIdentifier"}
# Sandboxing settings. z2term cannot apply them, and listing each one hides the keys that matter.
SANDBOX = ("Protect", "Private", "Restrict", "Lock", "Memory", "NoNewPrivileges", "Capability",
           "AmbientCapabilities", "SystemCall", "Device", "ReadOnly", "ReadWrite", "Inaccessible",
           "Seccomp", "Keyring", "IPAddress", "UMask", "Personality", "Remove", "Limit", "Nice",
           "CPU", "IO", "OOM", "Tasks", "Delegate", "Slice", "Secure")
DIR_BASE = {"RuntimeDirectory": "/run", "StateDirectory": "/var/lib", "CacheDirectory": "/var/cache",
            "LogDirectory": "/var/log", "ConfigurationDirectory": "/etc"}


def unit_files(name):
    """The unit file and its drop-ins, as systemd would read them. Templates use name@.service."""
    if not name.endswith(".service"):
        name += ".service"
    base = name[:-len(".service")]
    prefix, _, instance = base.partition("@")
    candidates = [name] + ([f"{prefix}@.service"] if "@" in base else [])
    main = next((Path(d) / c for c in candidates for d in UNIT_DIRS if (Path(d) / c).is_file()), None)
    if main is None:
        raise ValueError(f"unit not found: {name} (looked in {', '.join(UNIT_DIRS)})")
    dropins = {}
    for c in candidates:
        for d in reversed(UNIT_DIRS):
            for conf in sorted((Path(d) / f"{c}.d").glob("*.conf")):
                dropins[conf.name] = conf
    return name, base, prefix, instance, [main] + [dropins[k] for k in sorted(dropins)]


def parse_unit(files):
    """[Service] assignments in order. An empty assignment resets lists, as in systemd."""
    values = {}
    for path in files:
        section, pending = None, ""
        for raw in path.read_text(errors="replace").splitlines():
            line = pending + raw.strip()
            pending = ""
            if line.endswith("\\"):
                pending = line[:-1] + " "
                continue
            if not line or line[0] in "#;":
                continue
            if line.startswith("[") and line.endswith("]"):
                section = line[1:-1]
                continue
            if section != "Service" or "=" not in line:
                continue
            key, value = (part.strip() for part in line.split("=", 1))
            if value == "":
                values[key] = []
            else:
                values.setdefault(key, []).append(value)
    return values


def specifiers(text, name, base, prefix, instance, home):
    table = {"n": name, "N": base, "p": prefix, "P": prefix.replace("\\x2d", "-"), "i": instance,
             "I": instance.replace("\\x2d", "-").replace("-", "/"), "t": "/run", "S": "/var/lib",
             "C": "/var/cache", "L": "/var/log", "E": "/etc", "T": "/tmp", "h": home, "%": "%"}

    def repl(match):
        key = match.group(1)
        if key not in table:
            raise ValueError(f"unsupported specifier %{key}")
        return table[key]
    return re.sub(r"%(.)", repl, text)


def read_env_file(spec, env):
    optional = spec.startswith("-")
    path = Path(spec.lstrip("-"))
    if not path.is_file():
        if optional:
            return
        raise ValueError(f"EnvironmentFile not found: {path}")
    for line in path.read_text(errors="replace").splitlines():
        line = line.strip()
        if not line or line[0] in "#;" or "=" not in line:
            continue
        key, value = line.split("=", 1)
        key = key.strip()
        if key.startswith("export "):
            key = key[len("export "):].strip()
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
            value = value[1:-1]
        env[key] = value


def expand(words, env):
    """systemd's $VAR (whole word, split on spaces) and ${VAR} (inside a word)."""
    out = []
    for word in words:
        whole = re.fullmatch(r"\$([A-Za-z_][A-Za-z0-9_]*)", word)
        if whole:
            out.extend(env.get(whole.group(1), "").split())
            continue
        out.append(re.sub(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\}", lambda m: env.get(m.group(1), ""), word))
    return out


def exec_line(raw, env):
    """Split one Exec*= line. Returns (words, ignore_failure, keep_privileges)."""
    flags = ""
    while raw and raw[0] in "-@:+!":
        flags += raw[0]
        raw = raw[1:]
    if "@" in flags:
        raise ValueError("ExecStart with @ (a separate argv[0]) is not supported")
    words = shlex.split(raw)
    if not words:
        raise ValueError("empty Exec line")
    if ":" not in flags:
        words = expand(words, env)
    return words, "-" in flags, bool(set(flags) & set("+!"))


def unit_command(name):
    """Turn a systemd service into one foreground shell command for the resident servers."""
    import pwd
    full, base, prefix, instance, files = unit_files(name)
    values = parse_unit(files)
    last = lambda key, default="": (values.get(key) or [default])[-1]
    kind = last("Type", "simple")
    if kind not in FOREGROUND_TYPES:
        hint = (" Pass the daemon's foreground option yourself: z2compat enable NAME COMMAND..."
                if kind == "forking" else "")
        raise ValueError(f"Type={kind} is not supported: a resident server must stay in the foreground.{hint}")
    if last("DynamicUser", "no").lower() in ("yes", "true", "1", "on"):
        raise ValueError("DynamicUser=yes is not supported: give the service a fixed User= instead")
    user, group = last("User"), last("Group")
    home = "/root"
    if user and user not in ("root", "0"):
        try:
            home = pwd.getpwnam(user).pw_dir
        except KeyError:
            raise ValueError(f"User={user} does not exist on this OS")
    sub = lambda text: specifiers(text, full, base, prefix, instance, home)
    env = {}
    for value in values.get("Environment", []):
        for item in shlex.split(sub(value)):
            if "=" in item:
                key, val = item.split("=", 1)
                env[key] = val
    for spec in values.get("EnvironmentFile", []):
        read_env_file(sub(spec), env)
    starts = values.get("ExecStart", [])
    if len(starts) != 1:
        raise ValueError(f"{full}: expected one ExecStart=, found {len(starts)}")
    switch = []
    if user and user not in ("root", "0"):
        if not shutil.which("runuser"):
            raise ValueError(f"User={user} needs runuser (util-linux) on this OS")
        switch = ["runuser", "-u", user] + (["-g", group] if group else []) + ["--"]
    envs = [f"{k}={v}" for k, v in env.items()]
    q = lambda words: " ".join(shlex.quote(w) for w in words)
    parts = [f": z2compat {shlex.quote(full)}"]
    for key, root in DIR_BASE.items():
        for rel in " ".join(values.get(key, [])).split():
            path = os.path.join(root, sub(rel))
            parts.append(f"mkdir -p {shlex.quote(path)}")
            if switch:
                owner = user + (f":{group}" if group else "")
                parts.append(f"chown {shlex.quote(owner)} {shlex.quote(path)}")
    workdir = last("WorkingDirectory")
    if workdir:
        optional = workdir.startswith("-")
        workdir = sub(workdir.lstrip("-"))
        workdir = home if workdir == "~" else workdir
        parts.append(f"cd {shlex.quote(workdir)}" + (" 2>/dev/null || true" if optional else ""))
    for raw in values.get("ExecStartPre", []):
        words, ignore, privileged = exec_line(sub(raw), env)
        line = q((["env"] + envs if envs else []) + words)
        if switch and not privileged:
            line = q(switch) + " " + line
        parts.append(line + (" || true" if ignore else ""))
    words, _, privileged = exec_line(sub(starts[0]), env)
    main = q((["env"] + envs if envs else []) + words)
    if switch and not privileged:
        main = q(switch) + " " + main
    parts.append("exec " + main)
    rest = [k for k in values if k not in HANDLED and k not in QUIET]
    sandbox = [k for k in rest if k.startswith(SANDBOX)]
    skipped = sorted(k for k in rest if k not in sandbox)
    if skipped or sandbox:
        note = ", ".join(skipped)
        if sandbox:
            note += (", " if note else "") + f"{len(sandbox)} sandbox/limit settings"
        print("z2compat: not applied: " + note, file=sys.stderr)
    # Socket activation hands the service a listening socket that z2term cannot create.
    if any((Path(d) / f"{prefix}.socket").is_file() for d in UNIT_DIRS):
        print(f"z2compat: {prefix}.socket exists. If the command expects a socket from systemd "
              "(fd:// or similar), give it its own listen address with z2compat enable NAME COMMAND...",
              file=sys.stderr)
    # The marker comment first, then each step must succeed before the next one runs, as with systemd.
    return parts[0] + "; " + " && ".join(parts[1:])


def main():
    if len(sys.argv) < 3:
        raise ValueError("usage: z2compat start|restart NAME COMMAND... or status|stop|log NAME")
    action, name, *cmd = sys.argv[1:]
    if action == "unit":
        # Prints the command for z2compat enable. Never runs anything.
        if cmd or not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.@:\\-]{0,127}", name):
            raise ValueError("usage: z2compat enable UNIT")
        print(unit_command(name))
        return 0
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

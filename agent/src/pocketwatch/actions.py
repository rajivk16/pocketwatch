"""Phone-triggered maintenance actions for the laptop agent.

The phone can only name an action id; everything that runs (a built-in function or a fixed Claude Code
prompt) comes from ~/.pocketwatch/actions.json on this laptop. Nothing from the network ever reaches a
command line, a prompt or an environment variable.

Public surface used by the server: configure, ensure_actions_file, get_actions, get_run, post_run,
post_cancel, parse_run_body.  clean_stale / find_orphans are pure enough to unit-test.
"""
import collections
import json
import math
import os
import re
import secrets
import shutil
import subprocess
import sys
import threading
import time
from dataclasses import dataclass
from pathlib import Path

import psutil

from pocketwatch import home as agent_home

MAX_BODY = 1024
COOLDOWN_S = 20
MAX_RUNS_PER_HOUR = 30
OUTPUT_CHARS = 3000
BUFFER_BYTES = 65536
DEFAULT_TIMEOUT_S, MAX_TIMEOUT_S = 300, 900
SLUG = re.compile(r"^[a-z0-9][a-z0-9-]{0,39}$")
TOOL = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\([^\r\n,]{1,120}\))?$")
MODELS = ("haiku", "sonnet", "opus")
ANSI = re.compile(r"\x1b\[[0-?]*[ -/]*[@-~]|\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)|\x1b[@-Z\\-_]")
CTRL = re.compile(r"[\x00-\x08\x0b-\x1f\x7f]")

_token = ""
_restrict = lambda p: None  # replaced by agent.restrict through configure()
_lock = threading.RLock()
_run = None            # current or last run (dict)
_proc = None           # subprocess of the current claude run
_worker = None
_cancel = threading.Event()
_tail = None
_starts = collections.deque()  # start times, for cooldown and hourly cap
_good_config = []      # last actions.json that parsed, used if the file is later broken


def configure(token, restrict):
    global _token, _restrict
    _token, _restrict = token or "", restrict


# ---------------------------------------------------------------- config
def actions_path() -> Path:
    return Path(os.environ.get("PW_ACTIONS") or agent_home.state_file("actions.json"))  # PW_ACTIONS: tests only


def log_path() -> Path:
    return actions_path().parent / "runs.log"


def claude_cmd() -> list | None:
    """How to start Claude Code: on PATH, else the native installer's ~/.local/bin, else None (not installed)."""
    raw = os.environ.get("PW_CLAUDE_CMD")  # tests only: JSON list standing in for claude
    if raw:
        v = json.loads(raw)
        if isinstance(v, list) and v and all(isinstance(x, str) for x in v):
            return v
    found = shutil.which("claude")
    if found:
        return [found]
    for name in ("claude.exe", "claude") if os.name == "nt" else ("claude",):
        candidate = Path.home() / ".local" / "bin" / name
        if candidate.is_file():
            return [str(candidate)]
    return None


def _memory_prompt(deep: bool, os_name: str) -> str:
    system = {"nt": "Windows", "darwin": "macOS"}.get(os_name, "Linux")
    scope = ("Look further than usual: dev servers left running, duplicate node or python processes, large "
             "processes whose parent is gone, and idle virtual machines or containers. " if deep else "")
    return (
        f"You are writing a short report for the owner of a {system} laptop, who reads it on their phone. You "
        "cannot run anything and must not ask questions. Pocketwatch has already closed what its own safety rules "
        "allow (orphaned headless browsers and idle dev-server or MCP helpers; see Closed below) and measured "
        "memory before and after. From the snapshot below, suggest what the owner might close themselves. "
        + scope +
        "Never suggest stopping Claude, the owner's editor or browser windows, or system processes. Finish with "
        "exactly a 5-line plain-text summary, no markdown: 1) Memory before, 2) Memory after, 3) What was closed, "
        "4) Suggestions for the owner (at most three, by name and size), 5) Anything unusual."
    )


def default_actions(os_name: str = None) -> list:
    os_name = os_name or ("darwin" if sys.platform == "darwin" else os.name)
    # The AI actions get no tools: the agent closes what its rules allow and hands Claude a snapshot to report on.
    return [
        {"id": "clean-stale", "label": "Clean stale helpers",
         "desc": "Close orphaned headless browsers and idle dev/MCP processes. No AI, takes seconds.",
         "kind": "builtin"},
        {"id": "free-ram", "label": "Free up RAM",
         "desc": "Quick memory check with safe fixes only; lists anything else as a suggestion. Needs Claude Code.",
         "kind": "claude", "model": "haiku", "prompt": _memory_prompt(False, os_name), "allowed_tools": [],
         "context": "memory", "max_turns": 2, "timeout_s": 120},
        {"id": "deep-clean", "label": "Deep clean",
         "desc": "Fuller look: stale dev servers, duplicate runtimes, big orphans, idle VMs. Safe fixes only.",
         "kind": "claude", "model": "sonnet", "prompt": _memory_prompt(True, os_name), "allowed_tools": [],
         "context": "memory", "max_turns": 2, "timeout_s": 300},
    ]


def ensure_actions_file():
    p = actions_path()
    if p.exists():
        return
    try:
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps({"actions": default_actions()}, indent=2), encoding="utf-8")
        _restrict(p)
    except OSError:
        pass


def _int(v, lo, hi, default):
    if v is None:
        return default
    if isinstance(v, bool) or not isinstance(v, int) or not lo <= v <= hi:
        raise ValueError("bad int")
    return v


def _validate(e) -> dict:
    """Return a normalised action or raise ValueError. Strict: anything unexpected rejects the entry."""
    if not isinstance(e, dict):
        raise ValueError("not an object")
    aid, kind = e.get("id"), e.get("kind")
    if not isinstance(aid, str) or not SLUG.match(aid):
        raise ValueError("id")
    label, desc = e.get("label"), e.get("desc", "")
    if not isinstance(label, str) or not 1 <= len(label) <= 60 or not isinstance(desc, str) or len(desc) > 300:
        raise ValueError("label/desc")
    a = {"id": aid, "label": label, "desc": desc, "kind": kind}
    if kind == "builtin":
        if aid not in BUILTINS:
            raise ValueError("unknown builtin")
        a.update(model=None, timeout_s=60)
    elif kind == "claude":
        prompt, tools, model = e.get("prompt"), e.get("allowed_tools"), e.get("model")
        if model not in MODELS:
            raise ValueError("model")
        if not isinstance(prompt, str) or not 1 <= len(prompt) <= 6000 or prompt.lstrip().startswith("-"):
            raise ValueError("prompt")
        if (not isinstance(tools, list) or len(tools) > 20
                or not all(isinstance(t, str) and TOOL.match(t) for t in tools)):
            raise ValueError("allowed_tools")
        context = e.get("context")
        if context not in (None, "memory"):
            raise ValueError("context")
        cwd = e.get("cwd")
        if cwd is not None and (not isinstance(cwd, str) or not cwd or "\x00" in cwd):
            raise ValueError("cwd")
        a.update(model=model, prompt=prompt, allowed_tools=list(tools), context=context,
                 max_turns=_int(e.get("max_turns"), 1, 100, 8),
                 timeout_s=min(_int(e.get("timeout_s"), 5, 10**6, DEFAULT_TIMEOUT_S), MAX_TIMEOUT_S),  # hard cap
                 cwd=cwd or str(Path.home()))
    else:
        raise ValueError("kind")
    return a


def load_actions() -> list:
    """Re-read the config every call. A missing file is created; a broken one never raises."""
    global _good_config
    ensure_actions_file()
    try:
        raw = actions_path().read_text(encoding="utf-8-sig")
        data = json.loads(raw)
        entries = data.get("actions") if isinstance(data, dict) else data
        if not isinstance(entries, list):
            raise ValueError("no list")
    except (OSError, ValueError, RecursionError):
        return list(_good_config)
    out, seen = [], set()
    for e in entries[:50]:
        try:
            a = _validate(e)
        except (ValueError, TypeError):
            continue
        if a["id"] not in seen:
            seen.add(a["id"])
            out.append(a)
    _good_config = out
    return list(out)


def _public(a, claude_ready: bool = True) -> dict:
    return {"id": a["id"], "label": a["label"], "desc": a["desc"], "kind": a["kind"], "model": a["model"],
            "minutes": 1 if a["kind"] == "builtin" else max(1, math.ceil(a["timeout_s"] / 60)),
            "available": a["kind"] != "claude" or claude_ready}


# ---------------------------------------------------------------- orphan matcher (pure)
@dataclass
class Rec:
    pid: int
    ppid: int
    name: str
    cmd: str            # full command line, joined
    ctime: float
    rss: int = 0
    status: str = "running"


BROWSER_NAME = re.compile(r"chrome|chromium|msedge|headless[_-]shell|firefox")
BROWSER_FLAGS = ("--headless", "--remote-debugging-pipe", "--remote-debugging-port",
                 "playwright", "ms-playwright", "puppeteer")
RUNTIME_NAME = re.compile(r"^(node|python[0-9.]*|pythonw|py)(\.exe)?$")
HELPER_CMD = re.compile(r"(?<![a-z0-9])(mcp|vite)(?![a-z0-9])|playwright|next dev|next-server")
EDITOR_NAME = re.compile(r"^(code|cursor|windsurf|devenv|idea\d*|pycharm\d*|webstorm\d*|rider\d*|sublime_text"
                         r"|notepad\+\+|notepad|zed|nvim|vim|emacs)(\.exe)?$")
EDITOR_CMD = ("\\microsoft vs code\\", "\\cursor\\", "\\windsurf\\", "jetbrains", "\\.vscode", "\\.cursor\\",
              ".vscode-server", "/.vscode/", "visual studio code.app", "cursor.app", "windsurf.app", "/.cursor/")
SYSTEM_NAME = re.compile(r"^(system|registry|smss|csrss|wininit|winlogon|services|lsass|svchost|dwm|explorer"
                         r"|fontdrvhost|memory compression|system idle process"
                         r"|init|systemd|launchd|kernel_task|windowserver|loginwindow|xorg|xwayland|gnome-shell"
                         r"|kwin_wayland|kwin_x11|plasmashell|sshd|dbus-daemon)(\.exe)?$")
OLD_BROWSER_S = 30 * 60


def _gone(r: Rec, procs: dict) -> bool:
    """True if the parent no longer exists (missing, zombie, or its PID was recycled by a newer process)."""
    p = procs.get(r.ppid)
    return p is None or p.pid == r.pid or p.status == psutil.STATUS_ZOMBIE or p.ctime > r.ctime + 0.5


def _links(procs: dict):
    parent, kids = {}, collections.defaultdict(list)
    for r in procs.values():
        if not _gone(r, procs):
            parent[r.pid] = r.ppid
            kids[r.ppid].append(r.pid)
    return parent, kids


def _is_claude(r: Rec) -> bool:
    n, c = r.name.lower(), r.cmd.lower()
    if "anthropicclaude" in c or "windowsapps" in c or "--type=" in c:
        return False  # Claude Desktop (Electron)
    return n in ("claude", "claude.exe") or (n in ("node", "node.exe") and ("claude-code" in c or "@anthropic-ai" in c))


def descendants(pid: int, kids: dict) -> list:
    out, stack = [], list(kids.get(pid, ()))
    while stack:
        x = stack.pop()
        out.append(x)
        stack.extend(kids.get(x, ()))
    return out


def protected_pids(procs: dict, self_pid: int) -> set:
    """Live claude sessions and this agent, with every ancestor and descendant of each."""
    parent, kids = _links(procs)
    roots = [r.pid for r in procs.values() if _is_claude(r) and r.status != psutil.STATUS_ZOMBIE]
    roots.append(self_pid)
    prot = set()
    for root in roots:
        prot.add(root)
        prot.update(descendants(root, kids))
        x = root
        while x in parent and parent[x] not in prot:
            x = parent[x]
            prot.add(x)
    return prot


def find_orphans(procs: dict, now: float, self_pid: int, cpu: dict = None) -> list:
    """Return [(pid, kind, reason)] for orphaned helper processes.

    cpu=None: rule (b) candidates are returned with kind 'helper?' so the caller can sample CPU for them;
    with a {pid: percent} dict, rule (b) needs a sample under 1%."""
    prot = protected_pids(procs, self_pid)
    out = []
    for r in procs.values():
        n, c = r.name.lower(), r.cmd.lower()
        if r.pid <= 4 or r.pid in prot or r.status == psutil.STATUS_ZOMBIE or not c:
            continue
        if SYSTEM_NAME.match(n) or EDITOR_NAME.match(n) or any(m in c for m in EDITOR_CMD):
            continue
        if BROWSER_NAME.search(n) and any(f in c for f in BROWSER_FLAGS):
            par = procs.get(r.ppid)
            if _gone(r, procs):
                out.append((r.pid, "browser", "headless browser, parent gone"))
            elif (now - r.ctime > OLD_BROWSER_S and par and RUNTIME_NAME.match(par.name.lower())
                  and _gone(par, procs)):
                out.append((r.pid, "browser", "headless browser, launcher orphaned, >30 min old"))
        elif RUNTIME_NAME.match(n) and HELPER_CMD.search(c) and _gone(r, procs):
            if cpu is None:
                out.append((r.pid, "helper?", "orphaned dev/MCP helper"))
            elif cpu.get(r.pid, 100.0) < 1.0:
                out.append((r.pid, "helper", "orphaned dev/MCP helper, idle"))
    return out


def snapshot_procs() -> dict:
    procs = {}
    for p in psutil.process_iter(["pid", "ppid", "name", "cmdline", "create_time", "status", "memory_info"]):
        try:
            i = p.info
            procs[i["pid"]] = Rec(i["pid"], i["ppid"] or 0, i["name"] or "", " ".join(i["cmdline"] or []),
                                  i["create_time"] or 0.0, i["memory_info"].rss if i["memory_info"] else 0,
                                  i["status"] or "")
        except (psutil.NoSuchProcess, psutil.AccessDenied, OSError):
            continue
    return procs


def _sample_cpu(pids) -> dict:
    ps = {}
    for pid in pids:
        try:
            ps[pid] = psutil.Process(pid)
            ps[pid].cpu_percent(None)
        except psutil.Error:
            pass
    time.sleep(1.0)
    out = {}
    for pid, p in ps.items():
        try:
            out[pid] = p.cpu_percent(None)
        except psutil.Error:
            pass
    return out


def _stop(targets, cancel=None):
    """terminate, wait 3 s, then kill. targets: [(pid, ctime)]; skips any PID whose start time changed."""
    live = []
    for pid, ctime in targets:
        try:
            p = psutil.Process(pid)
            if abs(p.create_time() - ctime) < 1.0:
                live.append(p)
        except psutil.Error:
            pass
    for p in live:
        try:
            p.terminate()
        except psutil.Error:
            pass
    _, alive = psutil.wait_procs(live, timeout=3)
    for p in alive:
        try:
            p.kill()
        except psutil.Error:
            pass
    psutil.wait_procs(alive, timeout=3)
    return [p.pid for p in live if not p.is_running()]


def clean_stale(cancel=None, dry_run=False, procs=None, now=None, self_pid=None, cpu=None):
    """Built-in action. Returns (exit_code, output_text, summary). dry_run lists without killing."""
    procs = procs if procs is not None else snapshot_procs()
    now = now or time.time()
    self_pid = self_pid or os.getpid()
    found = find_orphans(procs, now, self_pid, cpu)
    if any(k == "helper?" for _, k, _ in found):
        cpu = _sample_cpu([pid for pid, k, _ in found if k == "helper?"])
        found = find_orphans(procs, now, self_pid, cpu)
    prot = protected_pids(procs, self_pid)
    _, kids = _links(procs)
    lines, targets, total = [], [], 0
    roots = {pid for pid, _, _ in found}
    for pid, _, why in found:
        r = procs[pid]
        # a match that lives under another match is reported once, with its root
        kid_pids = [k for k in descendants(pid, kids) if k not in prot and k in procs]
        if any(x in roots for x in _ancestors(pid, procs)):
            continue
        mb = (r.rss + sum(procs[k].rss for k in kid_pids)) / 2**20
        total += mb
        lines.append(f"  {r.name}  pid {pid}  {mb:.0f} MB  ({why}" + (f", +{len(kid_pids)} children)" if kid_pids else ")"))
        targets += [(x, procs[x].ctime) for x in [pid] + kid_pids]
    if not found:
        return 0, "Nothing stale found.\nfreed ~0 MB", "Nothing stale found"
    head = f"{'Would close' if dry_run else 'Closing'} {len(lines)} stale process group(s):"
    if not dry_run and not (cancel and cancel.is_set()):
        _stop(targets, cancel)
    verb = "would free" if dry_run else "freed"
    out = "\n".join([head] + lines + [f"{verb} ~{total:.0f} MB"])
    return 0, out, f"{'Would close' if dry_run else 'Closed'} {len(lines)}, {verb} ~{total:.0f} MB"


def _ancestors(pid, procs):
    parent, out = _links(procs)[0], []
    while pid in parent and parent[pid] not in out:
        pid = parent[pid]
        out.append(pid)
    return out


BUILTINS = {"clean-stale": clean_stale}


# ---------------------------------------------------------------- run state
class Tail:
    """Bounded, thread-safe byte tail of a child's combined output."""

    def __init__(self):
        self._b, self._l = bytearray(), threading.Lock()

    def add(self, data: bytes):
        with self._l:
            self._b += data
            if len(self._b) > BUFFER_BYTES:
                del self._b[:len(self._b) - BUFFER_BYTES]

    def text(self) -> str:
        with self._l:
            raw = bytes(self._b)
        return clean_output(raw.decode("utf-8", "replace"))


def clean_output(s: str) -> str:
    s = scrub(s)
    s = CTRL.sub("", ANSI.sub("", s).replace("\r\n", "\n").replace("\r", "\n"))
    return scrub(s)[-OUTPUT_CHARS:]


def scrub(s: str) -> str:
    """Text fit to leave the laptop (run output, summaries, process command lines): the legacy token, values of
    secret-looking options (--api-key x, token=x) and long opaque letter-and-digit strings are redacted."""
    if len(_token) >= 8:
        s = s.replace(_token, "[redacted]")
    s = _SECRET_ARG.sub(lambda m: f"{m.group(1)}{m.group(2)}[redacted]", s)
    return _LONG_SECRET.sub("[redacted]", s)


def _summary(text: str, fallback: str) -> str:
    for line in reversed(text.strip().splitlines()):
        if line.strip() and not re.search(r"hook.*(failed|cancelled)", line):  # skip CLI hook noise
            return line.strip()[:140]
    return fallback


def _snapshot() -> dict:
    with _lock:
        if not _run:
            return None
        snap = dict(_run)
        if snap["state"] == "running" and _tail is not None:
            snap["output"] = _tail.text()  # live progress while a Claude run is going
        return snap


def _log(run):
    try:
        p = log_path()
        line = (f"{time.strftime('%Y-%m-%d %H:%M:%S', time.localtime(run['started']))} {run['id']} "
                f"{run['action']} {run['state']} {(run['ended'] or time.time()) - run['started']:.0f}s "
                f"exit={run['exit']}\n")
        with p.open("a", encoding="utf-8") as f:
            f.write(line)
        if p.stat().st_size > 262144:
            p.write_text("".join(p.read_text(encoding="utf-8").splitlines(True)[-500:]), encoding="utf-8")
    except OSError:
        pass


def _finish(run_id, state, code, output, summary):
    """Close the run once; a cancel that got there first wins."""
    with _lock:
        if not _run or _run["id"] != run_id or _run["state"] != "running":
            return
        _run.update(state=state, exit=code, ended=time.time(), output=clean_output(output),
                    summary=scrub(summary)[:140])
        _log(_run)


def kill_tree(proc):
    try:
        root = psutil.Process(proc.pid)
        procs = root.children(recursive=True) + [root]
    except psutil.Error:
        return
    for p in procs:
        try:
            p.terminate()
        except psutil.Error:
            pass
    _, alive = psutil.wait_procs(procs, timeout=3)
    for p in alive:
        try:
            p.kill()
        except psutil.Error:
            pass
    psutil.wait_procs(alive, timeout=3)


def claude_args(a, prompt: str = None) -> list:
    tools = ",".join(a["allowed_tools"])
    allowed = ["--allowedTools", tools] if tools else []  # only these run unprompted
    return claude_cmd() + [
        "-p", prompt if prompt is not None else a["prompt"], "--model", a["model"],
        "--max-turns", str(a["max_turns"]),
        "--tools", tools, *allowed,                     # only these tools exist ("" = none at all)
        "--permission-mode", "dontAsk",                 # anything else is denied, nobody is there to ask
        "--no-session-persistence", "--strict-mcp-config",
    ]


# ---------------------------------------------------------------- the memory snapshot (pure)
CONTEXT_PROCS = 25
CMD_CHARS = 120
# An option or variable whose name mentions a secret, then its value. Anchored at a word start and bounded, so a
# long run of output cannot make it backtrack; [ \t] so a value is never taken from the next line.
_SECRET_ARG = re.compile(
    r"(?i)(?<![\w.-])(-{0,2}[\w.-]{0,40}?(?:key|token|secret|passw(?:or)?d|auth|cookie)[\w.-]{0,40})(=|[ \t]+)(\S+)")
# 32+ characters mixing letters and digits, not an option name; no "/", so long paths stay readable
_LONG_SECRET = re.compile(r"(?<![\w-])(?=[\w+=-]*\d)(?=[\w+=-]*[A-Za-z])[A-Za-z0-9_+=][A-Za-z0-9_+=-]{31,}")


def redact_cmd(cmd: str) -> str:
    """A command line fit to leave the laptop (see [scrub])."""
    return scrub(cmd)


def memory_context(procs: dict, ram_before: str, ram_after: str, closed: str) -> str:
    """What an AI memory action is given instead of a shell: memory before and after Pocketwatch's own clean-up,
    what it closed, and the largest processes (size, age, whether the parent is gone, the command line redacted)."""
    rows = sorted(procs.values(), key=lambda r: r.rss, reverse=True)[:CONTEXT_PROCS]
    now = time.time()
    lines = [f"Memory before: {ram_before}", f"Memory after: {ram_after}",
             "Closed:", closed.strip() or "  nothing", f"Largest {len(rows)} processes:"]
    for r in rows:
        age_min = max(0, int((now - r.ctime) / 60)) if r.ctime else 0
        orphan = ", parent gone" if _gone(r, procs) else ""
        cmd = redact_cmd(clean_output(r.cmd))[:CMD_CHARS]
        lines.append(f"  {r.name}  pid {r.pid}  {r.rss / 2 ** 20:.0f} MB  up {age_min} min{orphan}  {cmd}")
    return "\n".join(lines)


def ram_line() -> str:
    vm = psutil.virtual_memory()
    return f"{vm.percent:.0f}% of {vm.total / 2 ** 30:.0f} GB used"


def _run_claude(a, run_id):
    global _proc, _tail
    cwd = a["cwd"] if os.path.isdir(a["cwd"]) else None
    if cwd is None:
        return _finish(run_id, "failed", None, "", "Working folder missing")
    env = dict(os.environ)
    flags = (0x08000000 | 0x00000200) if os.name == "nt" else 0  # no console window, own process group
    tail = Tail()
    prompt = a["prompt"]
    if a.get("context") == "memory":
        before = ram_line()
        _, closed, _ = clean_stale(cancel=_cancel)
        prompt += "\n\nSnapshot:\n" + memory_context(snapshot_procs(), before, ram_line(), closed)
    try:
        proc = subprocess.Popen(claude_args(a, prompt), cwd=cwd, env=env, stdin=subprocess.DEVNULL,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, shell=False,
                                creationflags=flags, start_new_session=os.name != "nt")
    except OSError:
        return _finish(run_id, "failed", None, "", "Could not start Claude")
    with _lock:
        _proc, _tail = proc, tail
        if _run and _run["id"] == run_id and _run["state"] != "running":  # cancelled during spawn
            kill_tree(proc)
            return

    def pump():
        try:
            while True:
                chunk = proc.stdout.read1(4096)
                if not chunk:
                    break
                tail.add(chunk)
        except (OSError, ValueError):
            pass

    reader = threading.Thread(target=pump, daemon=True)
    reader.start()
    deadline = time.time() + a["timeout_s"]
    state = None
    while proc.poll() is None:
        if time.time() > deadline:
            state = "timeout"
            kill_tree(proc)
            break
        with _lock:
            if _run["id"] != run_id or _run["state"] != "running":
                return  # cancelled: post_cancel already killed the tree and closed the run
        time.sleep(0.2)
    reader.join(3)
    code = proc.poll()
    out = tail.text()
    if state == "timeout":
        return _finish(run_id, "timeout", code, out, f"Timed out after {a['timeout_s']} s")
    _finish(run_id, "done" if code == 0 else "failed", code, out,
            _summary(out, "Finished" if code == 0 else f"Exited with code {code}"))


def _run_builtin(a, run_id):
    try:
        code, out, summ = BUILTINS[a["id"]](cancel=_cancel)
        _finish(run_id, "done" if code == 0 else "failed", code, out, summ)
    except Exception:  # noqa: BLE001 - a built-in must never take the server down
        _finish(run_id, "failed", None, "", "Internal error")


def _worker_main(a, run_id):
    global _proc
    try:
        (_run_claude if a["kind"] == "claude" else _run_builtin)(a, run_id)
    except Exception:  # noqa: BLE001
        _finish(run_id, "failed", None, "", "Internal error")
    finally:
        with _lock:
            _proc = None


# ---------------------------------------------------------------- API (called by agent.py)
def parse_run_body(raw: bytes):
    """Return the action id from {"action": "<id>"} or None. Exactly one key, a string slug."""
    try:
        d = json.loads(raw.decode("utf-8"))
    except (ValueError, UnicodeDecodeError, RecursionError):
        return None
    if not isinstance(d, dict) or set(d) != {"action"} or not isinstance(d["action"], str):
        return None
    return d["action"] if SLUG.match(d["action"]) else None


def get_actions():
    ready = claude_cmd() is not None
    return 200, {"actions": [_public(a, ready) for a in load_actions()], "run": _snapshot()}


def get_run():
    load_actions()  # re-read so edits apply without a restart
    return 200, {"run": _snapshot()}


def post_run(action_id):
    global _run, _worker, _proc, _tail
    a = next((x for x in load_actions() if x["id"] == action_id), None)
    if a is None:
        return 404, {"error": "unknown action"}
    if a["kind"] == "claude" and claude_cmd() is None:
        return 409, {"error": "claude not found"}
    with _lock:
        if _run and _run["state"] == "running":
            return 409, {"error": "a run is already in progress", "run": dict(_run)}
        now = time.time()
        while _starts and now - _starts[0] > 3600:
            _starts.popleft()
        if _starts and now - _starts[-1] < COOLDOWN_S:
            return 429, {"error": "wait a few seconds between runs"}
        if len(_starts) >= MAX_RUNS_PER_HOUR:
            return 429, {"error": "hourly run limit reached"}
        _starts.append(now)
        _cancel.clear()
        _proc = _tail = None
        _run = {"id": f"{int(now)}-{secrets.token_hex(3)}", "action": a["id"], "label": a["label"],
                "state": "running", "started": now, "ended": None, "exit": None, "output": "",
                "summary": "Running"}
        run_id, snap = _run["id"], dict(_run)
        _worker = threading.Thread(target=_worker_main, args=(a, run_id), daemon=True)
        _worker.start()
    return 202, {"run": snap}


def post_cancel():
    with _lock:
        if not _run or _run["state"] != "running":
            return 409, {"error": "nothing is running", "run": dict(_run) if _run else None}
        _cancel.set()
        proc, tail = _proc, _tail
        _run.update(state="cancelled", ended=time.time(), summary="Cancelled from the phone")
        run_id = _run["id"]
    if proc is not None:
        kill_tree(proc)
    with _lock:
        if _run["id"] == run_id:
            _run["output"] = tail.text() if tail else _run["output"]
        snap = dict(_run)
        _log(snap)
    return 200, {"run": snap}

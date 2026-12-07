"""Unit and in-process HTTP tests for the laptop agent actions. Run from the agent folder:

    python -m unittest discover -s tests -v

Nothing here kills a real process: the matcher runs on fake process records, and the HTTP tests use
fake built-in actions.
"""
import http.client
import json
import os
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

import support  # noqa: F401  (path setup, and no approval dialog can ever open)
from support import TOKEN, LiveAgent

from pocketwatch import app as agent  # noqa: E402
from pocketwatch import actions as aa  # noqa: E402
from pocketwatch import home as agent_home  # noqa: E402
from pocketwatch import server as agent_server  # noqa: E402
from pocketwatch.actions import Rec  # noqa: E402

NOW = 1_000_000.0
OLD = NOW - 3 * 3600


def P(pid, ppid, name, cmd, ctime=OLD, rss=100 * 2**20, status="running"):
    return Rec(pid, ppid, name, cmd, ctime, rss, status)


def table(*recs):
    return {r.pid: r for r in recs}


def pids(found):
    return sorted(p for p, _, _ in found)


class OrphanMatcher(unittest.TestCase):
    def test_orphaned_headless_chrome_matches(self):
        t = table(P(500, 9999, "chrome.exe", r"C:\x\chrome.exe --headless=new --remote-debugging-pipe"))
        self.assertEqual(pids(aa.find_orphans(t, NOW, 1)), [500])

    def test_playwright_path_without_flags_matches(self):
        t = table(P(500, 9999, "chrome-headless-shell.exe", r"C:\Users\x\AppData\Local\ms-playwright\chromium\x.exe"))
        self.assertEqual(pids(aa.find_orphans(t, NOW, 1)), [500])

    def test_normal_chrome_never_matches(self):
        t = table(P(500, 9999, "chrome.exe", r"C:\Program Files\Google\Chrome\chrome.exe --profile-directory=Default"),
                  P(501, 500, "chrome.exe", r"chrome.exe --type=renderer --lang=en-US"))
        self.assertEqual(aa.find_orphans(t, NOW, 1), [])

    def test_headless_with_live_parent_is_kept(self):
        t = table(P(10, 4, "svchost.exe", "svchost"), P(20, 10, "cmd.exe", "cmd", ctime=OLD - 5),
                  P(500, 20, "chrome.exe", "chrome.exe --headless", ctime=OLD))
        self.assertEqual(aa.find_orphans(t, NOW, 1), [])

    def test_old_headless_under_orphaned_node_matches(self):
        t = table(P(300, 9999, "node.exe", "node server.js", ctime=OLD - 10),
                  P(500, 300, "chrome.exe", "chrome.exe --remote-debugging-port=9222", ctime=OLD))
        self.assertEqual(pids(aa.find_orphans(t, NOW, 1)), [500])

    def test_old_headless_under_healthy_node_kept(self):
        t = table(P(200, 4, "explorer.exe", "explorer", ctime=OLD - 20),
                  P(300, 200, "node.exe", "node server.js", ctime=OLD - 10),
                  P(500, 300, "chrome.exe", "chrome.exe --headless", ctime=OLD))
        self.assertEqual(aa.find_orphans(t, NOW, 1), [])

    def test_young_headless_under_orphaned_node_kept(self):
        t = table(P(300, 9999, "node.exe", "node server.js", ctime=NOW - 100),
                  P(500, 300, "chrome.exe", "chrome.exe --headless", ctime=NOW - 60))
        self.assertEqual(aa.find_orphans(t, NOW, 1), [])

    def test_process_under_live_claude_never_matches(self):
        t = table(P(100, 9999, "claude.exe", r"C:\Users\x\.local\bin\claude.exe"),
                  P(200, 100, "node.exe", "node playwright-mcp --headless", ctime=OLD + 1),
                  P(500, 200, "chrome.exe", "chrome.exe --headless --remote-debugging-pipe", ctime=OLD + 2))
        self.assertEqual(aa.find_orphans(t, NOW, 1, cpu={200: 0.0}), [])
        self.assertTrue({100, 200, 500} <= aa.protected_pids(t, 1))

    def test_claude_node_itself_is_protected_even_if_it_looks_orphaned(self):
        t = table(P(100, 9999, "node.exe", r"node C:\x\node_modules\@anthropic-ai\claude-code\cli.js mcp playwright"))
        self.assertEqual(aa.find_orphans(t, NOW, 1, cpu={100: 0.0}), [])

    def test_agent_itself_and_its_children_protected(self):
        t = table(P(77, 9999, "python.exe", "python agent.py mcp vite"),
                  P(78, 77, "node.exe", "node mcp", ctime=OLD + 1))
        self.assertEqual(aa.find_orphans(t, NOW, 77, cpu={77: 0.0, 78: 0.0}), [])

    def test_helper_rule_needs_orphan_and_idle(self):
        t = table(P(600, 9999, "node.exe", r"node C:\p\node_modules\.bin\next dev"),
                  P(601, 9999, "python.exe", "python -m mcp_server"),
                  P(602, 9999, "node.exe", "node vite.js"))
        self.assertEqual(pids(aa.find_orphans(t, NOW, 1, cpu={600: 0.2, 601: 0.9, 602: 40.0})), [600, 601])
        # no sample yet: flagged for sampling
        self.assertEqual({k for _, k, _ in aa.find_orphans(t, NOW, 1)}, {"helper?"})
        self.assertEqual(aa.find_orphans(t, NOW, 1, cpu={}), [])  # no sample for a pid counts as busy

    def test_helper_with_live_parent_kept(self):
        t = table(P(10, 4, "cmd.exe", "cmd", ctime=OLD - 5), P(600, 10, "node.exe", "node mcp-server.js"))
        self.assertEqual(aa.find_orphans(t, NOW, 1, cpu={600: 0.0}), [])

    def test_helper_needs_whole_word(self):
        t = table(P(600, 9999, "python.exe", "python favorites.py"), P(601, 9999, "node.exe", "node invite.js"),
                  P(602, 9999, "node.exe", "node build.js"))
        self.assertEqual(aa.find_orphans(t, NOW, 1, cpu={600: 0, 601: 0, 602: 0}), [])

    def test_recycled_parent_pid_counts_as_gone(self):
        t = table(P(10, 4, "notepad.exe", "notepad", ctime=NOW - 10),  # new process reusing the old parent pid
                  P(500, 10, "chrome.exe", "chrome.exe --headless", ctime=OLD))
        self.assertEqual(pids(aa.find_orphans(t, NOW, 1)), [500])

    def test_zombie_parent_counts_as_gone(self):
        t = table(P(10, 4, "cmd.exe", "cmd", ctime=OLD - 5, status="zombie"),
                  P(500, 10, "chrome.exe", "chrome.exe --headless", ctime=OLD))
        self.assertEqual(pids(aa.find_orphans(t, NOW, 1)), [500])

    def test_editors_and_system_untouched(self):
        t = table(P(700, 9999, "Code.exe", r"C:\Microsoft VS Code\Code.exe mcp playwright"),
                  P(701, 9999, "node.exe", r"node C:\Users\x\.vscode\extensions\y\mcp.js"),
                  P(4, 0, "System", "mcp"), P(702, 9999, "svchost.exe", "svchost playwright"))
        self.assertEqual(aa.find_orphans(t, NOW, 1, cpu={700: 0, 701: 0, 4: 0, 702: 0}), [])

    def test_unreadable_cmdline_skipped(self):
        self.assertEqual(aa.find_orphans(table(P(500, 9999, "chrome.exe", "")), NOW, 1), [])

    def test_dry_run_report(self):
        t = table(P(500, 9999, "chrome.exe", "chrome.exe --headless", rss=300 * 2**20),
                  P(501, 500, "chrome.exe", "chrome.exe --type=renderer", ctime=OLD + 1, rss=100 * 2**20),
                  P(900, 9999, "chrome.exe", "chrome.exe --profile-directory=Default", rss=999 * 2**20))
        with mock.patch.object(aa, "_stop", side_effect=AssertionError("must not kill in a dry run")):
            code, out, summary = aa.clean_stale(dry_run=True, procs=t, now=NOW, self_pid=1)
        self.assertEqual(code, 0)
        self.assertIn("pid 500", out)
        self.assertIn("400 MB", out)
        self.assertNotIn("pid 900", out)
        self.assertIn("would free ~400 MB", out)

    def test_nothing_found_report(self):
        out = aa.clean_stale(dry_run=True, procs=table(P(900, 4, "x.exe", "x")), now=NOW, self_pid=1)[1]
        self.assertIn("freed ~0 MB", out)


class Config(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.TemporaryDirectory()
        self.path = Path(self.d.name) / "actions.json"
        self.env = mock.patch.dict(os.environ, {"PW_ACTIONS": str(self.path)})
        self.env.start()
        aa._good_config = []

    def tearDown(self):
        self.env.stop()
        self.d.cleanup()

    def test_defaults_created_and_valid(self):
        got = aa.load_actions()
        self.assertTrue(self.path.exists())
        self.assertEqual([a["id"] for a in got], ["clean-stale", "free-ram", "deep-clean"])
        by = {a["id"]: a for a in got}
        self.assertEqual(by["free-ram"]["model"], "haiku")
        self.assertEqual(by["free-ram"]["max_turns"], 2)
        self.assertEqual(by["free-ram"]["allowed_tools"], [])
        self.assertEqual((by["deep-clean"]["model"], by["deep-clean"]["max_turns"], by["deep-clean"]["timeout_s"]),
                         ("sonnet", 2, 300))
        self.assertNotIn("ram-doctor", by["free-ram"]["prompt"])  # self-contained: no personal skill
        self.assertIn("5-line", by["free-ram"]["prompt"])
        pub = aa.get_actions()[1]["actions"]
        self.assertEqual(set(pub[0]), {"id", "label", "desc", "kind", "model", "minutes", "available"})
        self.assertIsNone(pub[0]["model"])

    def write(self, entries):
        self.path.write_text(json.dumps({"actions": entries}))

    def good(self, **kw):
        e = {"id": "ok", "label": "Ok", "desc": "d", "kind": "claude", "model": "haiku", "prompt": "hi",
             "allowed_tools": ["Read"]}
        e.update(kw)
        return e

    def test_strict_validation_skips_bad_entries(self):
        bad = [self.good(id="Bad Id"), self.good(id="../x"), self.good(model="gpt"), self.good(prompt="--dangerous"),
               self.good(prompt=""), self.good(context="shell"), self.good(allowed_tools=["Bash,Write"]),
               self.good(allowed_tools="Bash"), self.good(max_turns=True), self.good(max_turns=0),
               self.good(max_turns="8"), self.good(kind="shell"), self.good(timeout_s=1),
               {"id": "evil", "label": "x", "kind": "builtin"}, "string", 5, None, self.good(cwd=3)]
        self.write(bad + [self.good(id="fine")])
        self.assertEqual([a["id"] for a in aa.load_actions()], ["fine"])

    def test_timeout_capped_and_defaults(self):
        self.write([self.good(timeout_s=99999)])
        a = aa.load_actions()[0]
        self.assertEqual((a["timeout_s"], a["max_turns"], a["cwd"]), (900, 8, str(Path.home())))

    def test_duplicate_ids_first_wins(self):
        self.write([self.good(label="first"), self.good(label="second")])
        self.assertEqual([a["label"] for a in aa.load_actions()], ["first"])

    def test_malformed_file_never_raises(self):
        self.write([self.good()])
        self.assertEqual(len(aa.load_actions()), 1)
        for junk in ("{not json", "", "[[[[", '{"actions": 5}', "\x00\x01", "[" * 100000, '"str"', "null"):
            self.path.write_text(junk)
            self.assertEqual([a["id"] for a in aa.load_actions()], ["ok"])  # last good config is kept
            self.assertEqual(aa.get_actions()[0], 200)
        self.path.write_bytes(b"\xff\xfe\x00bad")
        aa.load_actions()

    def test_reread_on_every_call(self):
        self.write([self.good(id="one")])
        self.assertEqual(aa.get_actions()[1]["actions"][0]["id"], "one")
        self.write([self.good(id="two")])
        self.assertEqual(aa.get_actions()[1]["actions"][0]["id"], "two")

    def test_no_tools_means_claude_gets_none(self):
        self.write([self.good(allowed_tools=[], context="memory")])
        a = aa.load_actions()[0]
        self.assertEqual((a["allowed_tools"], a["context"]), ([], "memory"))
        with mock.patch.dict(os.environ, {"PW_CLAUDE_CMD": ""}),                 mock.patch.object(aa.shutil, "which", return_value="/opt/bin/claude"):
            args = aa.claude_args(a, prompt="snapshot")
        self.assertEqual(args[args.index("--tools") + 1], "")
        self.assertNotIn("--allowedTools", args)
        self.assertIn("dontAsk", args)
        self.assertEqual(args[args.index("-p") + 1], "snapshot")

    def test_claude_args_are_a_fixed_list(self):
        self.write([self.good(model="sonnet", max_turns=5, allowed_tools=["Read", "Grep"])])
        a = aa.load_actions()[0]
        with mock.patch.dict(os.environ, {"PW_CLAUDE_CMD": ""}), \
                mock.patch.object(aa.shutil, "which", return_value="/opt/bin/claude"):
            args = aa.claude_args(a)
        self.assertIsInstance(args, list)
        self.assertEqual(args[0], "/opt/bin/claude")
        self.assertEqual(args[1:5], ["-p", "hi", "--model", "sonnet"])
        self.assertIn("dontAsk", args)
        self.assertEqual(args[args.index("--tools") + 1], "Read,Grep")
        self.assertEqual(args[args.index("--max-turns") + 1], "5")

    def test_restrict_is_called_on_new_file(self):
        calls = []
        aa._restrict = calls.append
        try:
            aa.ensure_actions_file()
        finally:
            aa._restrict = lambda p: None
        self.assertEqual(calls, [self.path])


class Output(unittest.TestCase):
    def setUp(self):
        aa.configure(TOKEN, lambda p: None)

    def test_token_ansi_and_cap(self):
        raw = f"\x1b[31mred\x1b[0m token={TOKEN} \x1b]0;title\x07done\r\n" + "x" * 5000
        out = aa.clean_output(raw)
        self.assertNotIn(TOKEN, out)
        self.assertNotIn("\x1b", out)
        self.assertEqual(len(out), 3000)
        short = aa.clean_output(f"\x1b[31mred\x1b[0m token={TOKEN} \x1b]0;title\x07done")
        self.assertEqual(short, "red token=[redacted] done")

    def test_tail_is_bounded_and_scrubbed(self):
        t = aa.Tail()
        for _ in range(100):
            t.add(b"y" * 4000 + TOKEN.encode() + b"\n")
        self.assertLessEqual(len(t._b), aa.BUFFER_BYTES)
        self.assertNotIn(TOKEN, t.text())

    def test_parse_run_body(self):
        ok = aa.parse_run_body
        self.assertEqual(ok(b'{"action":"free-ram"}'), "free-ram")
        for bad in (b"", b"{", b"[]", b'"free-ram"', b'{"action":5}', b'{"action":"x","cmd":"calc"}',
                    b'{"action":"../../x"}', b'{"action":"a b"}', b'{"cmd":"calc"}', b"\xff\xfe", b"[" * 5000):
            self.assertIsNone(ok(bad), bad)


def wait_idle(timeout=10):
    t0 = time.time()
    while time.time() - t0 < timeout:
        r = aa._snapshot()
        if r and r["state"] != "running":
            return r
        time.sleep(0.05)
    raise AssertionError("run did not finish")


class RunControl(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.TemporaryDirectory()
        self.path = Path(self.d.name) / "actions.json"
        self.path.write_text(json.dumps({"actions": [
            {"id": "quick", "label": "Quick", "kind": "builtin"},
            {"id": "clean-stale", "label": "Clean", "kind": "builtin"}]}))
        self.env = mock.patch.dict(os.environ, {"PW_ACTIONS": str(self.path)})
        self.env.start()
        self.bi = mock.patch.dict(aa.BUILTINS, {"quick": lambda cancel=None: (0, "hello " + TOKEN, "ok")})
        self.bi.start()
        aa.configure(TOKEN, lambda p: None)
        aa._good_config, aa._run = [], None
        aa._starts.clear()

    def tearDown(self):
        self.bi.stop()
        self.env.stop()
        self.d.cleanup()
        aa._run = None
        aa._starts.clear()

    def test_unknown_404_and_known_202_then_cooldown(self):
        self.assertEqual(aa.post_run("nope")[0], 404)
        with mock.patch.object(aa, "COOLDOWN_S", 0.0):
            code, body = aa.post_run("quick")
        self.assertEqual(code, 202)
        r = wait_idle()
        self.assertEqual((r["state"], r["exit"], r["summary"]), ("done", 0, "ok"))
        self.assertNotIn(TOKEN, r["output"])
        log = self.path.parent.joinpath("runs.log").read_text()
        self.assertIn(" quick done ", log)
        self.assertNotIn("hello", log)  # the log never holds output bodies
        self.assertEqual(aa.post_run("quick")[0], 429)  # 20 s default cooldown

    def test_hourly_cap(self):
        with mock.patch.object(aa, "COOLDOWN_S", 0.0), mock.patch.object(aa, "MAX_RUNS_PER_HOUR", 3):
            for _ in range(3):
                self.assertEqual(aa.post_run("quick")[0], 202)
                wait_idle()
            self.assertEqual(aa.post_run("quick")[0], 429)

    def test_second_start_while_running_409(self):
        gate = threading.Event()
        def slow(cancel=None):
            gate.wait(5)
            return 0, "", "slow"
        with mock.patch.dict(aa.BUILTINS, {"quick": slow}), \
                mock.patch.object(aa, "COOLDOWN_S", 0.0):
            self.assertEqual(aa.post_run("quick")[0], 202)
            self.assertEqual(aa.post_run("quick")[0], 409)
            self.assertEqual(aa.post_run("clean-stale")[0], 409)
            gate.set()
            wait_idle()

    def test_cancel_when_idle_409(self):
        self.assertEqual(aa.post_cancel()[0], 409)

    def test_builtin_exception_is_contained(self):
        def boom(cancel=None):
            raise RuntimeError("boom " + TOKEN)
        with mock.patch.dict(aa.BUILTINS, {"quick": boom}), mock.patch.object(aa, "COOLDOWN_S", 0.0):
            aa.post_run("quick")
            r = wait_idle()
        self.assertEqual((r["state"], r["summary"]), ("failed", "Internal error"))


class Http(unittest.TestCase):
    """The real handler over TLS on a loopback port, with fake built-in actions."""

    @classmethod
    def setUpClass(cls):
        cls.live = LiveAgent().start()
        (cls.live.home / "actions.json").write_text(
            json.dumps({"actions": [{"id": "quick", "label": "Quick", "kind": "builtin"}]}))
        cls.bi = mock.patch.dict(aa.BUILTINS, {"quick": lambda cancel=None: (0, "ok", "ok")})
        cls.bi.start()

    @classmethod
    def tearDownClass(cls):
        cls.bi.stop()
        cls.live.stop()

    def setUp(self):
        self.live.services.lockout.reset()
        self.live.services.open_limiter.reset()
        aa._run, aa._good_config = None, []
        aa._starts.clear()

    def call(self, *args, **kwargs):
        return self.live.call(*args, **kwargs)

    def test_stats_still_works_and_unknown_paths_404(self):
        s, d = self.call("GET", "/stats")
        self.assertEqual(s, 200)
        self.assertIn("ram", d)
        self.assertEqual(self.live.seen_from[-1:], ["127.0.0.1"])
        self.assertEqual(self.call("GET", "/nope")[0], 404)
        self.assertEqual(self.call("POST", "/stats", b"{}")[0], 404)
        self.assertEqual(self.call("GET", "/cancel")[0], 404)

    def test_actions_and_run_flow(self):
        s, d = self.call("GET", "/actions")
        self.assertEqual((s, [a["id"] for a in d["actions"]], d["run"]), (200, ["quick"], None))
        self.assertEqual(self.call("POST", "/run", b'{"action":"nope"}')[0], 404)
        s, d = self.call("POST", "/run", b'{"action":"quick"}')
        self.assertEqual((s, d["run"]["action"]), (202, "quick"))
        wait_idle()
        s, d = self.call("GET", "/run")
        self.assertEqual((s, d["run"]["state"]), (200, "done"))
        self.assertEqual(self.call("POST", "/cancel", b"")[0], 409)

    def test_bad_bodies(self):
        for body in (b"", b"{", b"[]", b'{"action":"quick","x":1}', b'{"action":"../x"}', b"\xff"):
            self.assertEqual(self.call("POST", "/run", body)[0], 400, body)
        self.assertEqual(self.call("POST", "/run", b"{}", headers={"Content-Length": "abc"})[0], 400)

    def test_oversized_body_rejected(self):
        s, _ = self.call("POST", "/run", b'{"action":"quick","pad":"' + b"a" * 2000 + b'"}')
        self.assertEqual(s, 413)
        self.assertEqual(self.call("GET", "/stats")[0], 200)  # server still fine
        s, _ = self.call("POST", "/run", b"x" * 1024)
        self.assertEqual(s, 400)  # exactly at the limit is read, then judged on content

    def test_auth_and_lockout_apply_to_post(self):
        self.assertEqual(self.call("POST", "/run", b'{"action":"quick"}', token="wrong")[0], 401)
        self.assertEqual(self.call("POST", "/run", b'{"action":"quick"}', token=None)[0], 401)
        self.assertIsNone(aa._run)  # nothing started
        for _ in range(agent_server.LOCKOUT_AFTER):
            self.call("POST", "/cancel", b"", token="wrong")
        self.assertEqual(self.call("POST", "/run", b'{"action":"quick"}')[0], 429)  # locked out even with the right token
        self.assertEqual(self.call("GET", "/actions")[0], 429)

    def test_allowlist_applies_to_post(self):
        with mock.patch.object(agent_server, "allowed_client", lambda ip: False):
            # A public address is dropped at admission: no thread, no handshake, no reply.
            with self.assertRaises((OSError, http.client.HTTPException)):
                self.call("POST", "/run", b'{"action":"quick"}')
            with self.assertRaises((OSError, http.client.HTTPException)):
                self.call("GET", "/actions")
        self.assertIsNone(aa._run)

    def test_malformed_actions_file_does_not_crash_server(self):
        p = Path(os.environ["PW_ACTIONS"])
        good = p.read_text()
        try:
            self.assertEqual(self.call("GET", "/actions")[0], 200)  # loads the good config once
            p.write_text("{{{{ nope")
            self.assertEqual(self.call("GET", "/actions")[0], 200)
            self.assertEqual(self.call("GET", "/run")[0], 200)
            self.assertEqual(self.call("POST", "/run", b'{"action":"quick"}')[0], 202)  # last good config still serves
            wait_idle()
        finally:
            p.write_text(good)
        self.assertEqual(self.call("GET", "/actions")[0], 200)


class State(unittest.TestCase):
    """PW_HOME moves every state file; the first-run marker and the CLI work against it."""

    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.home = Path(self.dir.name) / "state"
        for patch in (mock.patch.dict(os.environ, {"PW_HOME": str(self.home)}),
                      mock.patch.object(agent_home, "restrict", lambda p: None),
                      mock.patch.object(agent, "restrict", lambda p: None)):
            patch.start()
            self.addCleanup(patch.stop)

    def test_home_follows_pw_home_for_every_state_file(self):
        self.assertEqual(agent_home.home(), self.home)
        for fn, name in ((agent.cert_path, "cert.pem"), (agent.key_path, "key.pem"), (agent.paired_marker, "paired")):
            self.assertEqual(fn(), self.home / name)
        with mock.patch.dict(os.environ, {"PW_ACTIONS": ""}):
            self.assertEqual(aa.actions_path(), self.home / "actions.json")
        with mock.patch.dict(os.environ, {"PW_HOME": ""}):
            self.assertEqual(agent_home.home(), Path.home() / ".pocketwatch")

    def test_prepare_creates_everything_inside_pw_home_only(self):
        store = agent.prepare()
        self.assertEqual(sorted(p.name for p in self.home.iterdir()), ["cert.pem", "key.pem"])  # no shared token
        self.assertEqual(store.legacy_token(), "")
        self.assertEqual(len(agent.cert_fingerprint()), 64)
        fp = agent.cert_fingerprint()
        agent.prepare()
        self.assertEqual(agent.cert_fingerprint(), fp)  # a second start keeps the certificate phones pinned

    def test_rotate_starts_over(self):
        store = agent.prepare()
        store.add("A", "t" * 30)
        agent.mark_paired()
        old = (store.legacy_token(), agent.cert_fingerprint())
        fresh = agent.prepare(rotate=True)
        self.assertNotEqual((fresh.legacy_token(), agent.cert_fingerprint()), old)
        self.assertEqual((fresh.count(), agent.paired_marker().exists()), (0, False))

    def test_the_laptop_itself_is_not_a_phone(self):
        agent_home.ensure_home()
        agent.note_phone_seen("127.0.0.1")
        agent.note_phone_seen(agent.lan_ip())
        self.assertFalse(agent.paired_marker().exists())
        agent.note_phone_seen("192.0.2.77")  # some other machine on the network
        self.assertTrue(agent.paired_marker().exists())

    def test_pairing_link_carries_the_certificate_and_no_secret(self):
        # Anyone may see the code (a screenshot, the saved pair.png): it says where and who, never grants access.
        agent.prepare()
        link = agent.pairing_link("192.168.1.5", 8765)
        query = dict(part.split("=", 1) for part in link.split("?", 1)[1].split("&"))
        self.assertEqual(set(query), {"h", "p", "f", "c", "n"})
        self.assertEqual(query["f"], agent.cert_fingerprint())
        self.assertEqual((query["h"], query["p"]), ("192.168.1.5", "8765"))

    def test_a_fresh_install_has_no_shared_token(self):
        store = agent.prepare()
        self.assertEqual(store.legacy_token(), "")
        self.assertFalse(agent.state_file("token").exists())
        self.assertIsNone(store.verify(""))

    def test_a_token_kept_from_an_earlier_install_still_works_until_revoked(self):
        agent.prepare()
        agent.state_file("token").write_text("kept-from-the-private-app-0123")
        store = agent.prepare()
        self.assertEqual(store.verify("kept-from-the-private-app-0123"), "legacy")

    def run_cli(self, *args):
        src = str(Path(agent.__file__).resolve().parent.parent)
        env = {**os.environ, "PW_HOME": str(self.home), "PYTHONIOENCODING": "utf-8", "PYTHONPATH": os.pathsep.join(filter(None, [src, os.environ.get("PYTHONPATH")]))}
        done = subprocess.run([sys.executable, "-m", "pocketwatch", *args], env=env, capture_output=True,
                              text=True, timeout=60, cwd=self.dir.name)
        self.assertEqual(done.returncode, 0, done.stderr)
        return done.stdout

    def test_cli_lists_and_revokes_devices(self):
        self.assertIn("No paired devices", self.run_cli("--devices"))
        store = agent.prepare()
        keep, drop = store.add("Pixel 8", "a" * 30), store.add("Old tablet", "b" * 30)
        listing = self.run_cli("--devices")
        self.assertIn(keep, listing)
        self.assertIn("Old tablet", listing)
        self.assertIn("last seen", listing)
        self.assertNotIn("a" * 30, listing)
        out = self.run_cli("--revoke", drop)
        self.assertIn("Revoked", out)
        self.assertNotIn("Old tablet", out)
        self.assertIsNone(store.verify("b" * 30))
        self.assertEqual(store.verify("a" * 30), keep)
        self.assertIn("No device with id nope", self.run_cli("--revoke", "nope"))


if __name__ == "__main__":
    unittest.main()

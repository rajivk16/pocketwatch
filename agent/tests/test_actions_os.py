"""Actions on every OS: Claude found on PATH (or refused cleanly), self-contained default prompts, POSIX process
names in the orphan matcher, and cancelling a run kills its whole process tree."""
import os
import subprocess
import sys
import time
import unittest
from unittest import mock

import support  # noqa: F401
from support import LiveAgent

from pocketwatch import actions as aa
from pocketwatch.actions import Rec

NOW = 1_000_000.0
OLD = NOW - 3 * 3600


def P(pid, ppid, name, cmd, ctime=OLD):
    return Rec(pid, ppid, name, cmd, ctime, 100 * 2 ** 20, "running")


class ClaudeCommand(unittest.TestCase):
    def test_not_found_is_none(self):
        with mock.patch.dict(os.environ, {"PW_CLAUDE_CMD": ""}), \
                mock.patch.object(aa.shutil, "which", return_value=None), \
                mock.patch.object(aa.Path, "home", return_value=aa.Path("/nonexistent-home")):
            self.assertIsNone(aa.claude_cmd())

    def test_found_on_path(self):
        with mock.patch.dict(os.environ, {"PW_CLAUDE_CMD": ""}), \
                mock.patch.object(aa.shutil, "which", return_value="/usr/local/bin/claude"):
            self.assertEqual(aa.claude_cmd(), ["/usr/local/bin/claude"])

    def test_actions_marked_unavailable_and_refused_without_claude(self):
        with LiveAgent() as live, mock.patch.object(aa, "claude_cmd", return_value=None):
            code, body = live.call("GET", "/actions")
            self.assertEqual(code, 200)
            by_id = {a["id"]: a for a in body["actions"]}
            self.assertFalse(by_id["free-ram"]["available"])
            self.assertTrue(by_id["clean-stale"]["available"])
            code, body = live.call("POST", "/run", {"action": "free-ram"})
            self.assertEqual((code, body["error"]), (409, "claude not found"))


class DefaultPrompts(unittest.TestCase):
    def test_the_ai_actions_get_no_tools_on_any_system(self):
        # The agent closes what its own rules allow and hands Claude a snapshot: Claude reads, never runs.
        for os_name in ("nt", "darwin", "posix"):
            claude = [a for a in aa.default_actions(os_name) if a["kind"] == "claude"]
            self.assertEqual(len(claude), 2)
            for a in claude:
                self.assertEqual(a["allowed_tools"], [])
                self.assertEqual(a["context"], "memory")
                self.assertNotIn(".claude/skills", a["prompt"].replace("\\", "/"))
                self.assertIn("cannot run", a["prompt"])

    def test_prompts_name_the_laptops_system(self):
        self.assertIn("Windows", aa.default_actions("nt")[1]["prompt"])
        self.assertIn("macOS", aa.default_actions("darwin")[1]["prompt"])
        self.assertIn("Linux", aa.default_actions("posix")[1]["prompt"])

    def test_same_three_ids(self):
        for os_name in ("nt", "posix"):
            self.assertEqual([a["id"] for a in aa.default_actions(os_name)], ["clean-stale", "free-ram", "deep-clean"])


class PosixNames(unittest.TestCase):
    def test_orphaned_python3_helper_matches(self):
        t = {500: P(500, 9999, "python3", "python3 -m some_mcp_server mcp")}
        self.assertEqual([p for p, _, _ in aa.find_orphans(t, NOW, 1)], [500])

    def test_system_processes_are_protected(self):
        for name in ("systemd", "launchd", "WindowServer", "kernel_task", "Xorg", "gnome-shell", "kwin_wayland"):
            self.assertTrue(aa.SYSTEM_NAME.match(name.lower()), name)

    def test_vscode_server_is_an_editor(self):
        t = {500: P(500, 9999, "node", "/home/ada/.vscode-server/bin/x/node out/server-main.js mcp")}
        self.assertEqual(aa.find_orphans(t, NOW, 1), [])


@unittest.skipIf(os.name == "nt", "POSIX process groups")
class PosixCancel(unittest.TestCase):
    def test_kill_tree_stops_a_child_tree(self):
        proc = subprocess.Popen([sys.executable, "-c", "import subprocess,time; subprocess.Popen(['sleep','60']); time.sleep(60)"],
                                start_new_session=True)
        time.sleep(0.5)
        start = time.time()
        aa.kill_tree(proc)
        self.assertIsNotNone(proc.poll())
        self.assertLess(time.time() - start, 6.5)


if __name__ == "__main__":
    unittest.main()

"""The text the AI actions get instead of a shell: what was closed and the largest processes, secrets redacted."""
import unittest

import support  # noqa: F401

from pocketwatch import actions as aa
from pocketwatch.actions import Rec

MB = 2 ** 20


def rec(pid, ppid, name, cmd="", rss_mb=10, ctime=1000.0):
    return Rec(pid, ppid, name, cmd, ctime, rss_mb * MB, "running")


class MemoryContext(unittest.TestCase):
    def setUp(self):
        self.procs = {
            1: rec(1, 0, "init", rss_mb=5),
            10: rec(10, 1, "code", "code --folder W:/project", rss_mb=900),
            20: rec(20, 999, "node", "node vite --port 5173", rss_mb=400),
            30: rec(30, 1, "python", "python serve.py --api-key=sk-abcdefghijklmnop --token hunter2hunter2", rss_mb=300),
        }

    def text(self, **kw):
        return aa.memory_context(self.procs, ram_before="62% of 16 GB", ram_after="58% of 16 GB",
                                 closed="Closing 1 stale process group(s):\n  chrome  pid 7  300 MB", **kw)

    def test_largest_first_with_sizes_and_orphans_marked(self):
        t = self.text()
        self.assertLess(t.index("code"), t.index("node"))
        self.assertLess(t.index("node"), t.index("python"))
        self.assertIn("900 MB", t)
        self.assertIn("parent gone", t.splitlines()[[i for i, l in enumerate(t.splitlines()) if "node" in l][0]])

    def test_memory_and_what_was_closed_come_first(self):
        t = self.text()
        self.assertIn("62% of 16 GB", t)
        self.assertIn("58% of 16 GB", t)
        self.assertIn("chrome  pid 7", t)

    def test_secrets_in_command_lines_are_redacted(self):
        t = self.text()
        self.assertNotIn("sk-abcdefghijklmnop", t)
        self.assertNotIn("hunter2hunter2", t)
        self.assertIn("serve.py", t)

    def test_run_output_sent_to_phones_is_scrubbed_too(self):
        # Whatever a run prints reaches every paired phone: a key echoed by a script must not.
        out = aa.scrub("started: deploy --api-key sk-live-0123456789abcdefghijklmnop OK\n")
        self.assertNotIn("sk-live-0123456789abcdefghijklmnop", out)
        self.assertIn("deploy", out)

    def test_long_paths_survive_redaction(self):
        cmd = "node /usr/lib/node_modules/typescript/lib/tsserver --useInferredProjectPerProjectRoot"
        self.assertEqual(aa.redact_cmd(cmd), cmd)

    def test_bounded(self):
        many = {i: rec(i, 1, f"p{i}", "x" * 5000, rss_mb=i) for i in range(2, 400)}
        t = aa.memory_context(many, "a", "b", "")
        self.assertLessEqual(len([l for l in t.splitlines() if l.startswith("  p")]), aa.CONTEXT_PROCS)
        self.assertLess(len(t), 6000)


if __name__ == "__main__":
    unittest.main()

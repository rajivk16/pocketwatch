"""An unauthenticated client must not be able to hold the agent's threads or memory (audit F1)."""
import socket
import time
import unittest
from unittest import mock

import support  # noqa: F401
from support import LiveAgent

from pocketwatch import server as agent_server


class Slots(unittest.TestCase):
    def test_per_address_and_total_caps(self):
        s = agent_server.Slots(total=3, per_ip=2)
        self.assertTrue(s.take("10.0.0.1"))
        self.assertTrue(s.take("10.0.0.1"))
        self.assertFalse(s.take("10.0.0.1"))  # this address has its two
        self.assertTrue(s.take("10.0.0.2"))
        self.assertFalse(s.take("10.0.0.3"))  # three in all
        s.give("10.0.0.1")
        self.assertTrue(s.take("10.0.0.3"))

    def test_giving_back_more_than_taken_never_goes_negative(self):
        s = agent_server.Slots(total=1, per_ip=1)
        s.give("10.0.0.1")
        self.assertTrue(s.take("10.0.0.1"))
        self.assertFalse(s.take("10.0.0.2"))


class LiveLimits(unittest.TestCase):
    def test_a_silent_connection_is_closed_at_the_deadline(self):
        with mock.patch.object(agent_server, "CONN_DEADLINE_S", 1.0), LiveAgent() as live:
            raw = socket.create_connection(("127.0.0.1", live.port), timeout=5)
            raw.settimeout(5)
            t = time.monotonic()
            raw.sendall(b"\x16")  # one byte of a TLS hello, then nothing: a slow-loris
            try:
                while raw.recv(4096):
                    pass
            except OSError:
                pass
            self.assertLess(time.monotonic() - t, 3.5)
            raw.close()

    def test_one_address_cannot_take_every_connection(self):
        with mock.patch.object(agent_server, "PER_IP_CONNECTIONS", 2), LiveAgent() as live:
            held = [socket.create_connection(("127.0.0.1", live.port), timeout=5) for _ in range(2)]
            time.sleep(0.2)
            extra = socket.create_connection(("127.0.0.1", live.port), timeout=5)
            extra.settimeout(3)
            try:
                self.assertEqual(extra.recv(1), b"")  # refused at once: closed without a handshake
            except ConnectionError:
                pass
            for c in held + [extra]:
                c.close()
            time.sleep(0.3)
            self.assertEqual(live.call("GET", "/hello")[0], 200)  # and the slots came back

    def test_oversized_headers_are_refused(self):
        with LiveAgent() as live:
            code = live.call("GET", "/hello", headers={f"X-Pad-{i}": "a" * 100 for i in range(40)})[0]
            self.assertIn(code, (400, 431, None))
            self.assertEqual(live.call("GET", "/hello")[0], 200)


if __name__ == "__main__":
    unittest.main()

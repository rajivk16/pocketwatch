"""mDNS TXT record: chunking round trip, size, fingerprint, and re-announcing."""
import base64
import hashlib
import os
import socket
import threading
import unittest
from unittest import mock

import support  # noqa: F401
from support import LiveAgent, wait_for

from pocketwatch import app as agent
from pocketwatch import discovery as dsc


class Txt(unittest.TestCase):
    def test_chunks_are_ordered_and_at_most_200_characters(self):
        for size in (1, 149, 150, 151, 300, 388, 600, 1000):
            der = os.urandom(size)
            chunks = dsc.cert_chunks(der)
            self.assertEqual(list(chunks), [f"c{i}" for i in range(len(chunks))])
            self.assertTrue(all(0 < len(v) <= 200 for v in chunks.values()))
            self.assertTrue(all(len(v) == 200 for v in list(chunks.values())[:-1]))
            self.assertEqual(dsc.cert_from_txt(chunks), der)

    def test_encoding_is_base64url_without_padding(self):
        der = bytes(range(256))
        text = "".join(dsc.cert_chunks(der).values())
        self.assertNotIn("=", text)
        self.assertTrue(set(text) <= set("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"))
        self.assertEqual(text, base64.urlsafe_b64encode(der).decode().rstrip("="))

    def test_properties(self):
        der = os.urandom(388)
        props = dsc.txt_properties("LAPTOP-EXAMPLE", der, 2)
        self.assertEqual((props["v"], props["n"], props["p"]), ("2", "LAPTOP-EXAMPLE", "2"))
        self.assertEqual(props["fp"], hashlib.sha256(der).hexdigest())
        self.assertEqual(dsc.cert_from_txt(props), der)
        self.assertEqual(len(dsc.txt_properties("N" * 90, der, 0)["n"]), 40)

    def test_nothing_secret_is_published(self):
        with LiveAgent() as live:
            props = dsc.txt_properties(socket.gethostname(), agent.cert_der(), live.store.count())
            joined = " ".join(f"{k}={v}" for k, v in props.items())
            self.assertNotIn("unit-test-token", joined)
            self.assertNotIn(live.store.legacy_token(), joined)
            self.assertNotIn("PRIVATE", joined)
            self.assertEqual(set(props) - {f"c{i}" for i in range(10)}, {"v", "n", "fp", "p"})

    def test_real_certificate_record_size_and_zeroconf_wire_form(self):
        from zeroconf import ServiceInfo
        with LiveAgent() as live:
            der = agent.cert_der()
            props = dsc.txt_properties("LAPTOP-EXAMPLE", der, 12)
            wire = dsc.txt_wire_size(props)
            self.assertLess(wire, 1000)  # one mDNS packet; every single string is under the 255 byte limit
            self.assertTrue(all(len(f"{k}={v}") <= 255 for k, v in props.items()))
            info = ServiceInfo(dsc.SERVICE_TYPE, f"x.{dsc.SERVICE_TYPE}", addresses=[socket.inet_aton("10.0.0.2")],
                               port=8765, properties=props, server="x.local.")
            self.assertEqual(len(info.text), wire)
            decoded = info.decoded_properties
            self.assertEqual(dsc.cert_from_txt(decoded), der)
            self.assertEqual(hashlib.sha256(dsc.cert_from_txt(decoded)).hexdigest(), decoded["fp"])
            self.assertEqual(decoded["fp"], agent.cert_fingerprint())
            self.assertTrue(live.port)


class FakeZeroconf:
    instances = []

    def __init__(self):
        self.registered, self.updated = [], []
        FakeZeroconf.instances.append(self)

    def register_service(self, info, allow_name_change=False):
        self.registered.append(info)
        self.allow_name_change = allow_name_change
        info.name = "RENAMED." + info.name  # what zeroconf does when the name is taken

    def update_service(self, info):
        self.updated.append(info)


class Announce(unittest.TestCase):
    def test_an_agent_on_another_port_gets_its_own_service_name(self):
        FakeZeroconf.instances.clear()
        with mock.patch("zeroconf.Zeroconf", FakeZeroconf):
            stop = dsc.advertise(8767, b"x" * 100, lambda: 0, lambda: "10.0.0.2")
            self.addCleanup(stop.set)
            self.assertTrue(wait_for(lambda: FakeZeroconf.instances and FakeZeroconf.instances[0].registered))
        self.assertEqual(FakeZeroconf.instances[0].registered[0].name,
                         f"RENAMED.{socket.gethostname()}-8767.{dsc.SERVICE_TYPE}")

    def test_reannounces_when_the_address_or_the_paired_count_changes(self):
        FakeZeroconf.instances.clear()
        state = {"ip": "192.168.1.5", "paired": 0}
        with mock.patch("zeroconf.Zeroconf", FakeZeroconf), mock.patch.object(dsc, "CHECK_EVERY_S", 0.01):
            stop = dsc.advertise(8765, b"x" * 100, lambda: state["paired"], lambda: state["ip"])
            self.addCleanup(stop.set)
            self.assertTrue(wait_for(lambda: FakeZeroconf.instances and FakeZeroconf.instances[0].registered))
            zc = FakeZeroconf.instances[0]
            first = zc.registered[0]
            self.assertEqual((first.decoded_properties["p"], socket.inet_ntoa(first.addresses[0])), ("0", "192.168.1.5"))
            self.assertEqual(first.name, f"RENAMED.{socket.gethostname()}.{dsc.SERVICE_TYPE}")
            self.assertTrue(zc.allow_name_change)
            self.assertEqual(zc.updated, [])  # nothing changed: nothing re-announced
            state["paired"] = 1
            self.assertTrue(wait_for(lambda: zc.updated))
            self.assertEqual(zc.updated[-1].decoded_properties["p"], "1")
            self.assertTrue(zc.updated[-1].name.startswith("RENAMED."))  # updates keep the accepted name
            state["ip"] = "10.0.0.7"
            self.assertTrue(wait_for(lambda: socket.inet_ntoa(zc.updated[-1].addresses[0]) == "10.0.0.7"))
            state["ip"] = "127.0.0.1"  # no network: keep the last good address
            n = len(zc.updated)
            threading.Event().wait(0.1)
            self.assertEqual(len(zc.updated), n)


if __name__ == "__main__":
    unittest.main()

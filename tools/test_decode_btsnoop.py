"""Tests for decode_btsnoop.py using a synthetic snoop log.

Run: python3 -m unittest discover -s tools
"""

import os
import struct
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import decode_btsnoop as d  # noqa: E402

ADDR = bytes([0x34, 0x12, 0x00, 0x20, 0xFF, 0xBE])  # BE:FF:20:00:12:34, little-endian
CONN = 0x0040
T0 = d.BTSNOOP_EPOCH_DELTA_US + 1_700_000_000 * 1_000_000


def record(ts, sent, h4_type, payload):
    pkt = bytes([h4_type]) + payload
    flags = (0 if sent else 1) | (2 if h4_type in (d.H4_CMD, d.H4_EVT) else 0)
    return struct.pack(">IIIIq", len(pkt), len(pkt), flags, 0, ts) + pkt


def le_meta(sub, body):
    return bytes([0x3E, len(body) + 1, sub]) + body


def adv_report(name):
    ad = bytes([len(name) + 1, 0x09]) + name.encode()
    return le_meta(0x02, bytes([1, 0x00, 0x00]) + ADDR + bytes([len(ad)]) + ad + bytes([0xC0]))


def conn_complete():
    body = bytes([0x00]) + struct.pack("<H", CONN) + bytes([0x00, 0x00]) + ADDR + bytes(6)
    return le_meta(0x01, body)


def acl(att, pb=0x2, l2len=None, raw=None):
    """One ACL packet carrying an ATT PDU (or a raw continuation fragment)."""
    if raw is None:
        raw = struct.pack("<HH", len(att) if l2len is None else l2len, 0x0004) + att
    return struct.pack("<HH", CONN | (pb << 12), len(raw)) + raw


def write_cmd(handle, value):
    return bytes([0x52]) + struct.pack("<H", handle) + bytes(value)


POWER_ON = bytes.fromhex("7e0004f00001ff00ef")
RED = bytes.fromhex("7e000503ff000000ef")


def build_log():
    recs = [
        record(T0, False, d.H4_EVT, adv_report("ELK-BLEDOM")),
        record(T0 + 1000, False, d.H4_EVT, conn_complete()),
        # Discovery: Read By Type (characteristic declarations) and its response.
        record(T0 + 2000, True, d.H4_ACL,
               acl(bytes([0x08]) + struct.pack("<HHH", 0x0001, 0xFFFF, 0x2803))),
        record(T0 + 3000, False, d.H4_ACL,
               acl(bytes([0x09, 7]) + struct.pack("<HBHH", 0x0002, 0x0C, 0x0003, 0xFFF3)
                   + struct.pack("<HBHH", 0x0004, 0x10, 0x0005, 0xFFF4))),
        # Step 1: two quick writes.
        record(T0 + 1_000_000, True, d.H4_ACL, acl(write_cmd(0x0003, POWER_ON))),
        record(T0 + 1_100_000, True, d.H4_ACL, acl(write_cmd(0x0003, POWER_ON))),
        # A notification from the light.
        record(T0 + 1_200_000, False, d.H4_ACL,
               acl(bytes([0x1B]) + struct.pack("<H", 0x0005) + bytes.fromhex("7e0123ef"))),
    ]
    # Step 2, after a 5 s pause: a write split across two ACL fragments.
    pdu = write_cmd(0x0003, RED)
    first = struct.pack("<HH", len(pdu), 0x0004) + pdu[:4]
    recs.append(record(T0 + 6_100_000, True, d.H4_ACL, acl(None, pb=0x2, raw=first)))
    recs.append(record(T0 + 6_100_500, True, d.H4_ACL, acl(None, pb=0x1, raw=pdu[4:])))
    return b"btsnoop\x00" + struct.pack(">II", 1, 1002) + b"".join(recs)


class DecodeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.log = os.path.join(self.tmp.name, "btsnoop_hci.log")
        with open(self.log, "wb") as f:
            f.write(build_log())

    def tearDown(self):
        self.tmp.cleanup()

    def test_rows_devices_and_characteristics(self):
        dec = d.decode([self.log])
        self.assertEqual(dec.names["BE:FF:20:00:12:34"], "ELK-BLEDOM")
        self.assertEqual(dec.char_uuids["BE:FF:20:00:12:34"], {0x0003: "fff3", 0x0005: "fff4"})
        sent = [r for r in dec.rows if r.sent]
        self.assertEqual([r.value for r in sent], [POWER_ON, POWER_ON, RED])
        self.assertTrue(all(r.op == "write-cmd" for r in sent))
        notes = [r for r in dec.rows if not r.sent]
        self.assertEqual(len(notes), 1)
        self.assertEqual(notes[0].op, "notify")

    def test_report_numbers_steps_after_pauses(self):
        dec = d.decode([self.log])
        text = d.report(dec, d.select_rows(dec), gap_s=2.0)
        self.assertIn("── step 1 ", text)
        self.assertIn("── step 2 (after 5.0 s)", text)
        self.assertNotIn("step 3", text)
        self.assertIn("ELK-BLEDOM (BE:FF:20:00:12:34)", text)
        self.assertIn("fff3", text)
        self.assertIn("7e 00 05 03 ff 00 00 00 ef", text)
        self.assertIn("x2", text)  # summary counts the two power-on writes together

    def test_device_filter_and_no_notify(self):
        dec = d.decode([self.log])
        self.assertEqual(d.select_rows(dec, device_filter="nothing-matches"), [])
        self.assertEqual(len(d.select_rows(dec, device_filter="elk")), 4)
        self.assertEqual(len(d.select_rows(dec, notifications=False)), 3)

    def test_reads_log_inside_bugreport_zip(self):
        zpath = os.path.join(self.tmp.name, "bugreport.zip")
        with zipfile.ZipFile(zpath, "w") as z:
            z.write(self.log, "FS/data/misc/bluetooth/logs/btsnoop_hci.log")
            z.writestr("bugreport.txt", "unrelated")
        dec = d.decode([zpath])
        self.assertEqual(len([r for r in dec.rows if r.sent]), 3)

    def test_csv_output(self):
        dec = d.decode([self.log])
        out = os.path.join(self.tmp.name, "out.csv")
        d.write_csv(dec, d.select_rows(dec), out)
        with open(out) as f:
            lines = f.read().splitlines()
        self.assertEqual(len(lines), 5)  # header + 4 rows
        self.assertIn("ELK-BLEDOM", lines[1])


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""Decode an Android Bluetooth HCI snoop log into a readable list of BLE writes.

Shows every GATT write the phone sent and every notification it received,
labelled with the device name and characteristic UUID when the log contains
them. Writes are split into numbered steps wherever there is a pause, so they
can be matched against the action checklist in captures/README.md.

Usage:
    python3 tools/decode_btsnoop.py captures/btsnoop_hci.log*
    python3 tools/decode_btsnoop.py bugreport.zip --device ELK --gap 3
    python3 tools/decode_btsnoop.py captures/btsnoop_hci.log --csv out.csv

No dependencies beyond the Python 3.9+ standard library.
"""

import argparse
import csv
import datetime
import struct
import sys
import zipfile
from collections import Counter, OrderedDict, defaultdict, namedtuple

# btsnoop timestamps count microseconds from 0000-01-01; this shifts them to Unix time.
BTSNOOP_EPOCH_DELTA_US = 0x00DCDDB30F2F8000

H4_CMD, H4_ACL, H4_SCO, H4_EVT = 1, 2, 3, 4

ATT_READ_BY_TYPE_REQ = 0x08
ATT_READ_BY_TYPE_RSP = 0x09
ATT_VALUE_OPS = {
    0x12: "write-req",
    0x52: "write-cmd",
    0x1B: "notify",
    0x1D: "indicate",
}
CHAR_DECLARATION = "2803"
BASE_UUID_SUFFIX = "-0000-1000-8000-00805f9b34fb"

Row = namedtuple("Row", "ts_us sent device handle op value")


def fmt_addr(raw):
    """Bluetooth addresses are little-endian on the wire."""
    return ":".join("%02X" % b for b in reversed(raw))


def uuid_str(raw):
    """Format a 16- or 128-bit UUID; standard-base UUIDs are shortened to 4 hex digits."""
    raw = bytes(raw)
    if len(raw) == 2:
        return "%04x" % struct.unpack("<H", raw)[0]
    if len(raw) == 16:
        h = raw[::-1].hex()
        full = "%s-%s-%s-%s-%s" % (h[0:8], h[8:12], h[12:16], h[16:20], h[20:32])
        if full.startswith("0000") and full.endswith(BASE_UUID_SUFFIX):
            return full[4:8]
        return full
    return raw.hex()


def parse_ad_name(data):
    """Return the local name from advertising data, if present."""
    i = 0
    while i < len(data):
        length = data[i]
        if length == 0 or i + 1 + length > len(data):
            break
        ad_type = data[i + 1]
        if ad_type in (0x08, 0x09):  # shortened / complete local name
            return bytes(data[i + 2:i + 1 + length]).decode("utf-8", "replace").strip("\x00")
        i += 1 + length
    return None


def iter_records(data):
    """Yield (timestamp_us, sent, h4_type, payload) for each record in a btsnoop file."""
    if data[:8] != b"btsnoop\x00":
        raise ValueError("not a btsnoop file (bad magic)")
    _version, datalink = struct.unpack(">II", data[8:16])
    if datalink not in (1001, 1002):
        raise ValueError("unsupported btsnoop datalink type %d" % datalink)
    off = 16
    while off + 24 <= len(data):
        _orig, incl, flags, _drops, ts = struct.unpack(">IIIIq", data[off:off + 24])
        off += 24
        pkt = data[off:off + incl]
        off += incl
        if len(pkt) < incl:
            break  # truncated final record
        received = bool(flags & 1)
        if datalink == 1002:  # H4: first byte is the packet type
            if not pkt:
                continue
            ptype, payload = pkt[0], pkt[1:]
        else:  # 1001: no type byte; flag bit 1 = command/event
            ptype = (H4_EVT if received else H4_CMD) if flags & 2 else H4_ACL
            payload = pkt
        yield ts, not received, ptype, payload


class Decoder:
    def __init__(self):
        self.conn_device = {}                 # connection handle -> address
        self.names = {}                       # address -> advertised name
        self.char_uuids = defaultdict(dict)   # address -> {value handle: uuid}
        self.pending_type = {}                # (conn, sent) -> UUID asked for in Read By Type
        self.fragments = {}                   # (conn, sent) -> partial L2CAP frame
        self.rows = []

    # -- HCI events -------------------------------------------------------

    def _event(self, p):
        if len(p) < 2:
            return
        code, plen = p[0], p[1]
        body = p[2:2 + plen]
        if code != 0x3E or not body:  # only LE meta events matter here
            return
        sub = body[0]
        if sub in (0x01, 0x0A) and len(body) >= 12:  # (enhanced) connection complete
            status = body[1]
            handle = struct.unpack_from("<H", body, 2)[0] & 0x0FFF
            if status == 0:
                self.conn_device[handle] = fmt_addr(body[6:12])
        elif sub == 0x02:
            self._adv_reports(body[1:])
        elif sub == 0x0D:
            self._ext_adv_reports(body[1:])

    def _adv_reports(self, p):
        if not p:
            return
        off = 1
        for _ in range(p[0]):
            if off + 9 > len(p):
                return
            addr = fmt_addr(p[off + 2:off + 8])
            dlen = p[off + 8]
            name = parse_ad_name(p[off + 9:off + 9 + dlen])
            if name:
                self.names[addr] = name
            off += 9 + dlen + 1  # + RSSI

    def _ext_adv_reports(self, p):
        if not p:
            return
        off = 1
        for _ in range(p[0]):
            if off + 24 > len(p):
                return
            addr = fmt_addr(p[off + 3:off + 9])
            dlen = p[off + 23]
            name = parse_ad_name(p[off + 24:off + 24 + dlen])
            if name:
                self.names[addr] = name
            off += 24 + dlen

    # -- ACL / L2CAP / ATT ------------------------------------------------

    def _acl(self, ts, sent, p):
        if len(p) < 4:
            return
        hf, length = struct.unpack_from("<HH", p, 0)
        conn, pb = hf & 0x0FFF, (hf >> 12) & 0x3
        data = bytes(p[4:4 + length])
        key = (conn, sent)
        if pb in (0x0, 0x2):  # start of an L2CAP frame
            self.fragments.pop(key, None)
            if len(data) < 4:
                return
            if len(data) - 4 >= struct.unpack_from("<H", data, 0)[0]:
                self._l2cap(ts, sent, conn, data)
            else:
                self.fragments[key] = bytearray(data)
        elif pb == 0x1:  # continuation
            buf = self.fragments.get(key)
            if buf is None:
                return
            buf.extend(data)
            if len(buf) - 4 >= struct.unpack_from("<H", buf, 0)[0]:
                del self.fragments[key]
                self._l2cap(ts, sent, conn, bytes(buf))

    def _l2cap(self, ts, sent, conn, data):
        l2len, cid = struct.unpack_from("<HH", data, 0)
        if cid == 0x0004:  # ATT
            self._att(ts, sent, conn, data[4:4 + l2len])

    def _att(self, ts, sent, conn, a):
        if not a:
            return
        op = a[0]
        device = self.conn_device.get(conn, "conn-0x%03x" % conn)
        if op == ATT_READ_BY_TYPE_REQ and len(a) >= 7:
            self.pending_type[(conn, sent)] = uuid_str(a[5:])
        elif op == ATT_READ_BY_TYPE_RSP and len(a) >= 2:
            if self.pending_type.get((conn, not sent)) != CHAR_DECLARATION:
                return
            n = a[1]
            if n not in (7, 21):
                return
            for i in range(2, len(a) - n + 1, n):
                entry = a[i:i + n]
                value_handle = struct.unpack_from("<H", entry, 3)[0]
                self.char_uuids[device][value_handle] = uuid_str(entry[5:])
        elif op in ATT_VALUE_OPS and len(a) >= 3:
            handle = struct.unpack_from("<H", a, 1)[0]
            self.rows.append(Row(ts, sent, device, handle, ATT_VALUE_OPS[op], bytes(a[3:])))

    # -- entry point ------------------------------------------------------

    def feed(self, ts, sent, ptype, payload):
        if ptype == H4_EVT:
            self._event(payload)
        elif ptype == H4_ACL:
            self._acl(ts, sent, payload)

    def label(self, device):
        name = self.names.get(device)
        return "%s (%s)" % (name, device) if name else device

    def char_label(self, device, handle):
        return self.char_uuids.get(device, {}).get(handle, "handle 0x%04x" % handle)


def load_logs(paths):
    """Return a list of (source name, bytes) for each btsnoop log in the given files or zips."""
    logs = []
    for path in paths:
        if zipfile.is_zipfile(path):
            with zipfile.ZipFile(path) as z:
                members = [n for n in z.namelist() if "btsnoop" in n.lower() and not n.endswith("/")]
                if not members:
                    raise SystemExit("No btsnoop log inside %s" % path)
                for m in members:
                    logs.append(("%s:%s" % (path, m), z.read(m)))
        else:
            with open(path, "rb") as f:
                logs.append((path, f.read()))
    return logs


def decode(paths):
    decoder = Decoder()
    records = []
    for source, data in load_logs(paths):
        try:
            records.extend(iter_records(data))
        except ValueError as e:
            print("Skipping %s: %s" % (source, e), file=sys.stderr)
    records.sort(key=lambda r: r[0])  # merge .log and .log.last in time order
    for rec in records:
        decoder.feed(*rec)
    return decoder


def fmt_time(ts_us):
    t = datetime.datetime(1970, 1, 1) + datetime.timedelta(microseconds=ts_us - BTSNOOP_EPOCH_DELTA_US)
    return t.strftime("%H:%M:%S.") + "%03d" % (t.microsecond // 1000)


def select_rows(decoder, device_filter=None, notifications=True):
    rows = decoder.rows
    if not notifications:
        rows = [r for r in rows if r.sent]
    if device_filter:
        needle = device_filter.lower()
        rows = [r for r in rows if needle in decoder.label(r.device).lower()]
    return rows


def report(decoder, rows, gap_s=2.0):
    out = []
    devices = OrderedDict()
    for r in decoder.rows:
        devices.setdefault(r.device, None)
    out.append("Devices with GATT traffic:")
    for d in devices:
        chars = ", ".join("0x%04x=%s" % kv for kv in sorted(decoder.char_uuids.get(d, {}).items()))
        out.append("  %s%s" % (decoder.label(d), ("   chars: " + chars) if chars else ""))
    if not devices:
        out.append("  (none: was the snoop log set to Enabled and Bluetooth restarted?)")
    out.append("")

    step, last_sent_ts = 0, None
    for r in rows:
        if r.sent:
            if last_sent_ts is None or (r.ts_us - last_sent_ts) / 1e6 >= gap_s:
                step += 1
                pause = "" if last_sent_ts is None else " (after %.1f s)" % ((r.ts_us - last_sent_ts) / 1e6)
                out.append("")
                out.append("── step %d%s %s" % (step, pause, "─" * 30))
            last_sent_ts = r.ts_us
        arrow = "→" if r.sent else "←"
        out.append("%s  %s %-20s %-14s %-9s %s" % (
            fmt_time(r.ts_us), arrow, decoder.names.get(r.device, r.device)[:20],
            decoder.char_label(r.device, r.handle)[:14], r.op, r.value.hex(" ")))

    out.append("")
    out.append("Summary of writes (grouped by the first 3 bytes):")
    groups = defaultdict(Counter)
    examples = {}
    for r in rows:
        if not r.sent:
            continue
        key = (r.device, decoder.char_label(r.device, r.handle), r.value[:3].hex(" "))
        groups[key[:2]][key[2]] += 1
        examples.setdefault(key, r.value.hex(" "))
    for (device, char), heads in groups.items():
        out.append("  %s  %s" % (decoder.label(device), char))
        for head, count in heads.most_common():
            out.append("    %-10s x%-4d e.g. %s" % (head, count, examples[(device, char, head)]))
    return "\n".join(out)


def write_csv(decoder, rows, path):
    with open(path, "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["time", "direction", "device", "name", "characteristic", "op", "hex"])
        for r in rows:
            w.writerow([fmt_time(r.ts_us), "sent" if r.sent else "received", r.device,
                        decoder.names.get(r.device, ""), decoder.char_label(r.device, r.handle),
                        r.op, r.value.hex(" ")])


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("logs", nargs="+", help="btsnoop_hci.log file(s) or a bugreport .zip")
    ap.add_argument("--device", help="only show devices whose name or MAC contains this text")
    ap.add_argument("--gap", type=float, default=2.0, help="pause in seconds that starts a new step (default 2)")
    ap.add_argument("--no-notify", action="store_true", help="hide notifications from the lights")
    ap.add_argument("--csv", help="also write the rows to this CSV file")
    args = ap.parse_args(argv)

    decoder = decode(args.logs)
    rows = select_rows(decoder, args.device, notifications=not args.no_notify)
    print(report(decoder, rows, args.gap))
    if args.csv:
        write_csv(decoder, rows, args.csv)
        print("\nWrote %d rows to %s" % (len(rows), args.csv))


if __name__ == "__main__":
    main()

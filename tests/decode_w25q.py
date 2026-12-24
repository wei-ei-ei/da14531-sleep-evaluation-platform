"""Decode an external W25Q128 dump (v4 offline 32-byte slots, 20-byte 0xE4 records)."""
import csv
import struct
import sys

def crc8(data):
    c = 255
    for b in data:
        c ^= b
        for _ in range(8):
            c = ((c << 1) ^ (0x31 if c & 128 else 0)) & 255
    return c

MODES = {0: "UNWORN", 1: "ACTIVE", 2: "SLEEP"}

def decode(src, dest):
    w = csv.writer(dest)
    w.writerow(["seq", "uptime_s", "mode", "worn", "bpm", "spo2_pct", "skin_c", "motion_mg", "lux", "air_c", "rh_pct"])
    for i, slot in enumerate(iter(lambda: src.read(32), b"")):
        raw = slot[:20]
        if len(raw) < 20 or raw == bytes([255]) * 20:
            break
        if raw[0] != 0xE4 or crc8(raw[:19]) != raw[19]:
            raise ValueError(f"Bad record at slot {i} ({i*32:#x})")
        seq = raw[1] | (raw[2] << 8) | (raw[3] << 16)
        uptime_s = raw[4] | (raw[5] << 8) | (raw[6] << 16)
        flags, bpm, spo2, skin_c, motion_mg, lux_raw, air_c, rh_pct = struct.unpack("<BBBhHHhB", raw[7:19])
        mode = MODES.get((flags >> 4) & 3, "UNKNOWN")
        worn = 1 if (flags & 8) else 0
        w.writerow([
            seq, uptime_s, mode, worn,
            bpm if bpm else "",
            spo2 if spo2 else "",
            round(skin_c / 100, 2) if (flags & 4) else "",
            motion_mg,
            round(lux_raw * 0.0576, 2) if (flags & 1) else "",
            round(air_c / 100, 2) if (flags & 2) else "",
            rh_pct if (flags & 2) else "",
        ])

if __name__ == "__main__":
    with open(sys.argv[1], "rb") as src, open(sys.argv[2], "w", newline="", encoding="utf-8-sig") as dest:
        decode(src, dest)

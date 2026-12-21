"""Run from any directory after building the generated Keil project."""
from pathlib import Path
import re
import uuid

base = Path(__file__).resolve().parent.parent
fw = (base/'firmware/generated/src/custom_profile/user_custs1_def.h').read_text(encoding='utf-8')
app = (base/'android/app/src/main/java/dev/sleep/monitor/BleLink.java').read_text(encoding='utf-8')
image = (base/'firmware/generated/Keil_5/out_DA14531/Objects/DA14531_Sleep.bin').read_bytes()
assert b'DA-SLEEP' in image
for label, name in [('SERVICE',''),('CONTROL','CTRL_POINT_'),('TEMP','ADC_VAL_1_'),('PPG','PPG_'),('ACC','LONG_VALUE_')]:
    raw = re.search(r'DEF_SVC1_'+name+r'UUID_128\s+\{([^}]+)\}',fw)[1]
    b = bytes(int(t.strip(),16) for t in raw.split(','))
    key = str(uuid.UUID(bytes=b[::-1]))
    assert key == re.search(label+r' = UUID.fromString\("([^"]+)"',app)[1], label
    assert b in image, label
    print(label, key)
addr = 0
data = {}
for line in (base/'firmware/generated/Keil_5/out_DA14531/Objects/DA14531_Sleep.hex').read_text().splitlines():
    row=bytes.fromhex(line[1:])
    assert len(row)==row[0]+5 and sum(row)%256==0
    typ=row[3]
    if typ==4:
        addr=int.from_bytes(row[4:6],'big')<<16
    if typ==0:
        start=addr+int.from_bytes(row[1:3],'big')
        data.update(enumerate(row[4:-1],start))
first=min(data)
assert all(image[k-first]==v for k,v in data.items())
assert len(image)==max(data)-first+1
print('PASS: Android UUIDs, firmware name, HEX and BIN payloads')

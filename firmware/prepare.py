"""Build a local Keil project from a licensed SDK 6.0.24.1464 and the application changes."""
from pathlib import Path
import hashlib
import re
import shutil

HERE = Path(__file__).resolve().parent
SDK_DIR = Path("SDK_6.0.24.1464/DA145xx_SDK/6.0.24.1464")
SDK = HERE.parent.parent / SDK_DIR
EXAMPLE = SDK / "projects/target_apps/ble_examples/ble_app_peripheral"
OUT = HERE / "generated"


def apply_changes(original, delta):
    # Each @@ start end @@ replaces the original zero-based half-open line range.
    original = original.replace(b"\r\n", b"\n")
    rows = original.splitlines(keepends=True)
    changes = delta.read_text(encoding="utf8").splitlines(keepends=True)
    if changes[0].strip() != "sha256 " + hashlib.sha256(original).hexdigest():
        raise SystemExit(f"SDK source differs for {delta.name}. Check the SDK version and local changes.")
    result = []
    end = 0
    for line in changes[1:]:
        if line.startswith("+"):
            result.append(line[1:].encode("utf8"))
        else:
            m = re.fullmatch(r"@@ (\d+) (\d+) @@", line.strip())
            if not m or not end <= int(m[1]) <= int(m[2]) <= len(rows):
                raise ValueError(f"Invalid source range in {delta}")
            result.extend(rows[end:int(m[1])])
            end = int(m[2])
    return b"".join(result + rows[end:])


def main():
    if not (EXAMPLE / "src").is_dir():
        raise SystemExit(f"Install the Renesas SDK at {SDK}")
    files = {}
    for f in (EXAMPLE / "src").rglob("*"):
        if f.suffix in (".c", ".h"):
            files[f.relative_to(EXAMPLE)] = f.read_bytes()
    for delta in (HERE / "changes").rglob("*.delta"):
        rel = delta.relative_to(HERE / "changes").with_suffix("")
        files[rel] = apply_changes(files[rel], delta)
    for f in (HERE / "src").glob("*.[ch]"):
        files[f.relative_to(HERE)] = f.read_bytes()
    scatter = Path("scatterfiles/DA14531_armclang.sct")
    data = (SDK / "sdk/common_project_files" / scatter).read_bytes()
    prefix = b"..\\" * 4 + str(SDK_DIR).replace("/", "\\").encode() + b"\\sdk\\"
    files["Keil_5" / scatter] = data.replace(b"..\\" * 5 + b"sdk\\", prefix, 1)
    for rel, data in files.items():
        target = OUT / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
    shutil.copyfile(HERE / "Keil_5/DA14531_Sleep.uvprojx", OUT / "Keil_5/DA14531_Sleep.uvprojx")
    print("Open", OUT / "Keil_5/DA14531_Sleep.uvprojx")


if __name__ == "__main__":
    main()

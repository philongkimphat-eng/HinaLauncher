import io
import os
import shutil
import urllib.request
import zipfile

CACHE_DIR = "retro_cores_cache"
JNI_DIR = "app/src/main/jniLibs/arm64-v8a"
CORE_NAME = "libpcsx_rearmed_libretro_android.so"
BUILDBOT_URL = "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/pcsx_rearmed_libretro_android.so.zip"


def is_arm64_elf_bytes(data):
    return (
        len(data) >= 20
        and data[:4] == b"\x7fELF"
        and data[4] == 2
        and int.from_bytes(data[18:20], "little") == 183
    )


def is_arm64_elf_file(path):
    try:
        with open(path, "rb") as f:
            return is_arm64_elf_bytes(f.read(20))
    except OSError:
        return False


def main():
    os.makedirs(CACHE_DIR, exist_ok=True)
    os.makedirs(JNI_DIR, exist_ok=True)

    dst = os.path.join(JNI_DIR, CORE_NAME)
    cached = os.path.join(CACHE_DIR, CORE_NAME)

    if is_arm64_elf_file(dst):
        print(f"[OK] Using committed {dst} ({os.path.getsize(dst) / 1048576:.2f} MB)", flush=True)
        return

    if not is_arm64_elf_file(cached):
        print(f"[RUN] Downloading {BUILDBOT_URL}", flush=True)
        req = urllib.request.Request(
            BUILDBOT_URL,
            headers={"User-Agent": "HinaLauncher-CI/1.0"},
        )
        with urllib.request.urlopen(req, timeout=90) as resp:
            raw_zip = resp.read()

        extracted = None
        with zipfile.ZipFile(io.BytesIO(raw_zip)) as zf:
            candidates = [n for n in zf.namelist() if n.endswith(".so")]
            if not candidates:
                raise RuntimeError("Khong tim thay tep .so trong file zip PCSX-ReARMed!")
            chosen = next((n for n in candidates if "pcsx_rearmed" in n.lower()), candidates[0])
            extracted = zf.read(chosen)

        if not is_arm64_elf_bytes(extracted):
            raise RuntimeError("Tep core tai ve khong phai ARM64 ELF hop le!")

        with open(cached, "wb") as f:
            f.write(extracted)
        print(f"[OK] Downloaded {CORE_NAME} ({len(extracted) / 1048576:.2f} MB)", flush=True)
    else:
        print(f"[OK] Restored {CORE_NAME} from cache!", flush=True)

    shutil.copy2(cached, dst)
    print(f"[OK] Bundled jniLibs/arm64-v8a/{CORE_NAME} ({os.path.getsize(dst) / 1048576:.2f} MB)", flush=True)


if __name__ == "__main__":
    main()

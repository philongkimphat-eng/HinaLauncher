import io
import os
import shutil
import subprocess
import urllib.request
import zipfile

CACHE_DIR = "ppsspp_core_cache"
JNI_DIR = "app/src/main/jniLibs/arm64-v8a"
ASSETS_DIR = "app/src/main/assets"

CORE_NAME = "libppsspp_libretro_android.so"
CORE_URL = "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/ppsspp_libretro_android.so.zip"

SYS_ZIP_NAME = "ppsspp_system.zip"
SYS_URL = "https://buildbot.libretro.com/assets/system/PPSSPP.zip"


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


def is_valid_ppsspp_assets_zip(path):
    try:
        if not os.path.isfile(path) or os.path.getsize(path) < 100_000:
            return False
        if not zipfile.is_zipfile(path):
            return False
        with zipfile.ZipFile(path, "r") as zf:
            names = [n.lower() for n in zf.namelist()]
            return any("flash0" in n or "ppge_atlas" in n or "ui_atlas" in n for n in names)
    except (OSError, zipfile.BadZipFile):
        return False


def download_bytes(url, timeout=180):
    print(f"[RUN] Downloading {url}", flush=True)
    req = urllib.request.Request(
        url,
        headers={"User-Agent": "HinaLauncher-CI/1.0"},
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return resp.read()


def log_needed_libs(so_path):
    try:
        out = subprocess.check_output(
            ["readelf", "-d", so_path], text=True, errors="replace"
        )
        needed = [ln.strip() for ln in out.splitlines() if "NEEDED" in ln]
        print(f"[INFO] {CORE_NAME} NEEDED libs ({len(needed)}):", flush=True)
        for ln in needed:
            print(f"       {ln}", flush=True)
    except Exception:
        pass


def fetch_core():
    dst = os.path.join(JNI_DIR, CORE_NAME)
    cached = os.path.join(CACHE_DIR, CORE_NAME)

    if is_arm64_elf_file(dst):
        print(f"[OK] Using committed {dst} ({os.path.getsize(dst) / 1048576:.2f} MB)", flush=True)
        return

    if not is_arm64_elf_file(cached):
        raw_zip = download_bytes(CORE_URL, timeout=180)
        with zipfile.ZipFile(io.BytesIO(raw_zip)) as zf:
            candidates = [n for n in zf.namelist() if n.endswith(".so")]
            if not candidates:
                raise RuntimeError("Khong tim thay tep .so trong file zip PPSSPP!")
            chosen = next((n for n in candidates if "ppsspp" in n.lower()), candidates[0])
            extracted = zf.read(chosen)

        if not is_arm64_elf_bytes(extracted):
            raise RuntimeError("Tep core PPSSPP tai ve khong phai ARM64 ELF hop le!")

        with open(cached, "wb") as f:
            f.write(extracted)
        print(f"[OK] Downloaded {CORE_NAME} ({len(extracted) / 1048576:.2f} MB)", flush=True)
    else:
        print(f"[OK] Restored {CORE_NAME} from cache!", flush=True)

    shutil.copy2(cached, dst)
    print(f"[OK] Bundled jniLibs/arm64-v8a/{CORE_NAME} ({os.path.getsize(dst) / 1048576:.2f} MB)", flush=True)
    log_needed_libs(dst)


def fetch_system_assets():
    dst = os.path.join(ASSETS_DIR, SYS_ZIP_NAME)
    cached = os.path.join(CACHE_DIR, SYS_ZIP_NAME)

    if is_valid_ppsspp_assets_zip(dst):
        print(f"[OK] Using committed {dst} ({os.path.getsize(dst) / 1048576:.2f} MB)", flush=True)
        return

    if not is_valid_ppsspp_assets_zip(cached):
        raw_zip = download_bytes(SYS_URL, timeout=180)
        tmp_path = cached + ".tmp"
        with open(tmp_path, "wb") as f:
            f.write(raw_zip)
        if not is_valid_ppsspp_assets_zip(tmp_path):
            os.remove(tmp_path)
            raise RuntimeError("Tep PPSSPP.zip tai ve khong hop le hoac thieu flash0/atlas!")
        os.replace(tmp_path, cached)
        print(f"[OK] Downloaded {SYS_ZIP_NAME} ({os.path.getsize(cached) / 1048576:.2f} MB)", flush=True)
    else:
        print(f"[OK] Restored {SYS_ZIP_NAME} from cache!", flush=True)

    shutil.copy2(cached, dst)
    print(f"[OK] Bundled assets/{SYS_ZIP_NAME} ({os.path.getsize(dst) / 1048576:.2f} MB)", flush=True)


def main():
    os.makedirs(CACHE_DIR, exist_ok=True)
    os.makedirs(JNI_DIR, exist_ok=True)
    os.makedirs(ASSETS_DIR, exist_ok=True)
    fetch_core()
    fetch_system_assets()


if __name__ == "__main__":
    main()

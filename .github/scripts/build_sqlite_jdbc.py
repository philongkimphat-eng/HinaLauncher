import glob
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile

SQLITE_JDBC_TAG = "3.15.1"
SQLITE_JDBC_REPO = "https://github.com/xerial/sqlite-jdbc.git"
SQLITE_AMAL_URL = "https://www.sqlite.org/2016/sqlite-amalgamation-3150100.zip"

CACHE_DIR = "sqlite_jdbc_cache"
JNI_DIR = "app/src/main/jniLibs/arm64-v8a"
SQLITE_SO = "libsqlitejdbc.so"


def is_arm64_elf(path):
    try:
        with open(path, "rb") as f:
            h = f.read(20)
        return (
            len(h) == 20
            and h[:4] == b"\x7fELF"
            and h[4] == 2
            and int.from_bytes(h[18:20], "little") == 183
        )
    except OSError:
        return False


def has_sqlite_jni_symbols(path):
    try:
        with open(path, "rb") as f:
            data = f.read()
        return b"Java_org_sqlite_core_NativeDB" in data
    except OSError:
        return False


def run(cmd, cwd=None):
    print(f"[RUN] {' '.join(cmd)}", flush=True)
    subprocess.run(cmd, cwd=cwd, check=True)


def download(url, dst):
    print(f"[INFO] Downloading {url}...", flush=True)
    req = urllib.request.Request(url, headers={"User-Agent": "HinaLauncher-CI"})
    with urllib.request.urlopen(req, timeout=120) as r, open(dst, "wb") as f:
        shutil.copyfileobj(r, f)


def find_ndk():
    for env_key in ("ANDROID_NDK_LATEST_HOME", "ANDROID_NDK_HOME", "ANDROID_NDK_ROOT"):
        val = os.environ.get(env_key, "")
        if val and os.path.exists(os.path.join(val, "toolchains/llvm/prebuilt")):
            return val
    cands = sorted(glob.glob("/usr/local/lib/android/sdk/ndk/*"), reverse=True)
    for c in cands:
        if os.path.exists(os.path.join(c, "toolchains/llvm/prebuilt")):
            return c
    raise RuntimeError("Khong tim thay Android NDK tren GitHub Actions runner!")


def find_arm64_clang(ndk):
    for api in ("24", "23", "22", "21"):
        cands = glob.glob(
            os.path.join(ndk, f"toolchains/llvm/prebuilt/*/bin/aarch64-linux-android{api}-clang")
        )
        if cands:
            return cands[0]
    raise RuntimeError(f"Khong tim thay aarch64-linux-android24-clang trong {ndk}!")


def find_strip(ndk):
    cands = glob.glob(os.path.join(ndk, "toolchains/llvm/prebuilt/*/bin/llvm-strip"))
    return cands[0] if cands else shutil.which("llvm-strip")


def find_file(root_dir, rel_suffix):
    norm_suffix = rel_suffix.replace("/", os.sep)
    for r, _, fs in os.walk(root_dir):
        for fn in fs:
            full = os.path.join(r, fn)
            if full.endswith(norm_suffix):
                return full
    raise FileNotFoundError(f"Khong tim thay {rel_suffix} trong {root_dir}!")


def build_sqlite_jdbc(cache_dst):
    ndk = find_ndk()
    clang = find_arm64_clang(ndk)
    strip_bin = find_strip(ndk)
    print(f"[INFO] NDK={ndk} | clang={clang}", flush=True)

    with tempfile.TemporaryDirectory() as work:
        repo_dir = os.path.join(work, "sqlite-jdbc")
        run([
            "git", "clone", "--depth=1",
            "--branch", SQLITE_JDBC_TAG,
            SQLITE_JDBC_REPO, repo_dir,
        ])

        native_db_c = find_file(repo_dir, "org/sqlite/core/NativeDB.c")
        native_db_java = find_file(repo_dir, "org/sqlite/core/NativeDB.java")
        src_main_java = os.path.abspath(os.path.join(repo_dir, "src/main/java"))

        # Sinh NativeDB.h bang javac -h (thay the javah tren JDK 17)
        hdr_dir = os.path.join(work, "headers")
        cls_dir = os.path.join(work, "classes")
        os.makedirs(hdr_dir, exist_ok=True)
        os.makedirs(cls_dir, exist_ok=True)
        run([
            "javac", "--release", "8", "-encoding", "UTF-8",
            "-h", hdr_dir,
            "-d", cls_dir,
            "-sourcepath", src_main_java,
            native_db_java,
        ])
        gen_hdr = os.path.join(hdr_dir, "org_sqlite_core_NativeDB.h")
        if not os.path.exists(gen_hdr):
            raise FileNotFoundError(f"javac khong sinh ra {gen_hdr}!")
        shutil.copy2(gen_hdr, os.path.join(hdr_dir, "NativeDB.h"))

        # Tai va giai nen SQLite amalgamation 3.15.1
        amal_zip = os.path.join(work, "sqlite-amalgamation.zip")
        download(SQLITE_AMAL_URL, amal_zip)
        amal_extract = os.path.join(work, "amal")
        with zipfile.ZipFile(amal_zip) as zf:
            zf.extractall(amal_extract)
        sqlite3_c = find_file(amal_extract, "sqlite3.c")
        amal_dir = os.path.dirname(sqlite3_c)

        sqlite3_o = os.path.join(work, "sqlite3.o")
        native_db_o = os.path.join(work, "NativeDB.o")
        built_so = os.path.join(work, SQLITE_SO)

        sqlite_cflags = [
            "-DHAVE_USLEEP=1",
            "-DSQLITE_HAVE_ISNAN=1",
            "-DSQLITE_THREADSAFE=1",
            "-DSQLITE_TEMP_STORE=2",
            "-DSQLITE_ENABLE_LOAD_EXTENSION=1",
            "-DSQLITE_ENABLE_COLUMN_METADATA=1",
            "-DSQLITE_ENABLE_FTS3=1",
            "-DSQLITE_ENABLE_FTS3_PARENTHESIS=1",
            "-DSQLITE_ENABLE_FTS5=1",
            "-DSQLITE_ENABLE_JSON1=1",
            "-DSQLITE_ENABLE_RTREE=1",
            "-DSQLITE_ENABLE_STAT4=1",
            "-DSQLITE_MAX_VARIABLE_NUMBER=250000",
            "-DSQLITE_DEFAULT_MEMSTATUS=0",
            "-Wno-deprecated-declarations",
        ]
        run([clang, "-fPIC", "-O2", "-c", *sqlite_cflags, sqlite3_c, "-o", sqlite3_o])
        run([
            clang, "-fPIC", "-O2", "-c",
            f"-I{amal_dir}",
            f"-I{hdr_dir}",
            "-Wno-deprecated-declarations",
            "-Wno-pointer-sign",
            "-Wno-incompatible-pointer-types-discards-qualifiers",
            native_db_c, "-o", native_db_o,
        ])
        run([
            clang, "-shared", "-fPIC",
            f"-Wl,-soname,{SQLITE_SO}",
            native_db_o, sqlite3_o,
            "-o", built_so,
            "-llog", "-ldl", "-lm",
        ])

        os.makedirs(CACHE_DIR, exist_ok=True)
        shutil.copy2(built_so, cache_dst)
        if strip_bin:
            subprocess.run([strip_bin, "--strip-unneeded", cache_dst], check=False)

        if not is_arm64_elf(cache_dst):
            raise RuntimeError(f"{cache_dst} khong phai tep ARM64 ELF hop le!")
        if not has_sqlite_jni_symbols(cache_dst):
            raise RuntimeError(f"{cache_dst} thieu symbol JNI Java_org_sqlite_core_NativeDB!")
        print(f"[OK] Built {SQLITE_SO} ({os.path.getsize(cache_dst) / 1024:.0f} KB)", flush=True)


def main():
    os.makedirs(CACHE_DIR, exist_ok=True)
    os.makedirs(JNI_DIR, exist_ok=True)

    cache_dst = os.path.join(CACHE_DIR, SQLITE_SO)
    if is_arm64_elf(cache_dst) and has_sqlite_jni_symbols(cache_dst):
        print(f"[OK] Restored {SQLITE_SO} from cache!", flush=True)
    else:
        build_sqlite_jdbc(cache_dst)

    jni_dst = os.path.join(JNI_DIR, SQLITE_SO)
    shutil.copy2(cache_dst, jni_dst)
    print(f"[OK] Bundled jniLibs/arm64-v8a/{SQLITE_SO} ({os.path.getsize(jni_dst) / 1024:.0f} KB)", flush=True)


if __name__ == "__main__":
    main()

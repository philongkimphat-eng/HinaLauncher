import glob
import json
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile

OUT_TAR = "app/src/main/assets/jre8/jre8-arm64.tar.xz"
TOKEN = os.environ.get("GITHUB_TOKEN", "")
APK_REPOS = [
    "PojavLauncherTeam/PojavLauncher",
    "FCL-Team/FoldCraftLauncher",
    "MovTery/ZalithLauncher",
]


def http_req(url):
    headers = {"User-Agent": "HinaLauncher-CI", "Accept": "application/vnd.github+json"}
    if TOKEN:
        headers["Authorization"] = f"Bearer {TOKEN}"
    return urllib.request.Request(url, headers=headers)


def api_json(url):
    with urllib.request.urlopen(http_req(url), timeout=30) as r:
        return json.loads(r.read().decode("utf-8"))


def download(url, dst):
    with urllib.request.urlopen(http_req(url), timeout=120) as r, open(dst, "wb") as f:
        shutil.copyfileobj(r, f)


def is_arm64_elf(path):
    try:
        with open(path, "rb") as f:
            h = f.read(20)
        return len(h) == 20 and h[:4] == b"\x7fELF" and h[4] == 2 and int.from_bytes(h[18:20], "little") == 183
    except OSError:
        return False


def find_unpack200():
    p = shutil.which("unpack200")
    if p:
        return p
    cands = sorted(glob.glob("/usr/lib/jvm/*/bin/unpack200"))
    if cands:
        return cands[0]
    subprocess.run(["sudo", "apt-get", "update", "-qq"], check=False)
    subprocess.run(["sudo", "apt-get", "install", "-y", "-qq", "openjdk-8-jre-headless"], check=False)
    cands = sorted(glob.glob("/usr/lib/jvm/*/bin/unpack200"))
    return shutil.which("unpack200") or (cands[0] if cands else None)


def unpack_and_verify(tar_paths):
    with tempfile.TemporaryDirectory() as work:
        for tp in tar_paths:
            res = subprocess.run(["tar", "-xJf", tp, "-C", work], capture_output=True)
            if res.returncode != 0:
                print(f"[SKIP] tar failed on {tp}: {res.stderr.decode(errors='ignore')[:200]}")
                return False

        packs = []
        for root, _, files in os.walk(work):
            for fn in files:
                if fn.endswith(".pack"):
                    packs.append(os.path.join(root, fn))

        if packs:
            u200 = find_unpack200()
            if not u200:
                print("[WARN] Found .pack files but no unpack200")
                return False
            print(f"[INFO] Unpacking {len(packs)} Pack200 files with {u200}...")
            for pf in packs:
                jf = pf[:-5] if pf.endswith(".jar.pack") else pf[:-5] + ".jar"
                subprocess.run([u200, "-r", pf, jf], check=True)

        jvm_path, rt_path, jli_path = None, None, None
        for root, _, files in os.walk(work):
            for fn in files:
                fp = os.path.join(root, fn)
                if fn == "libjvm.so" and is_arm64_elf(fp):
                    jvm_path = fp
                elif fn == "libjli.so" and is_arm64_elf(fp):
                    jli_path = fp
                elif fn == "rt.jar":
                    rt_path = fp

        if not jvm_path or not rt_path:
            print(f"[SKIP] Missing required files (jvm={bool(jvm_path)}, rt.jar={bool(rt_path)})")
            return False

        os.makedirs(os.path.dirname(OUT_TAR), exist_ok=True)
        env = os.environ.copy()
        env["XZ_OPT"] = "-2"
        subprocess.run(["tar", "-cJf", OUT_TAR, "-C", work, "."], check=True, env=env)
        mb = os.path.getsize(OUT_TAR) / (1024 * 1024)
        print(f"[OK] Bundled verified Android ARM64 OpenJDK 8 ({mb:.1f} MB)!")
        print(f"     libjvm.so: {os.path.relpath(jvm_path, work)}")
        print(f"     libjli.so: {os.path.relpath(jli_path, work) if jli_path else 'none'}")
        print(f"     rt.jar:    {os.path.relpath(rt_path, work)}")
        return True


def try_apk_repo(repo):
    print(f"[INFO] Checking releases in {repo}...")
    try:
        rels = api_json(f"https://api.github.com/repos/{repo}/releases?per_page=8")
    except Exception as e:
        print(f"[WARN] Failed querying {repo}: {e}")
        return False

    for rel in rels:
        apks = []
        for a in rel.get("assets", []):
            name = a["name"].lower()
            if not name.endswith(".apk"):
                continue
            if any(bad in name for bad in ("x86", "armeabi", "arm32")):
                continue
            apks.append((0 if "arm64" in name else 1, a["name"], a["browser_download_url"]))
        apks.sort()

        for _, name, url in apks[:2]:
            print(f"[INFO] Downloading {name}...")
            with tempfile.TemporaryDirectory() as td:
                apk_path = os.path.join(td, "ref.apk")
                try:
                    download(url, apk_path)
                    with zipfile.ZipFile(apk_path) as zf:
                        groups = {}
                        for info in zf.infolist():
                            n = info.filename
                            if n.startswith("assets/") and n.endswith(".tar.xz"):
                                groups.setdefault(os.path.dirname(n), []).append(n)
                        for folder, items in sorted(groups.items()):
                            fl = folder.lower()
                            if any(bad in fl for bad in ("17", "21", "jre-new", "jre_new")):
                                continue
                            uni = [x for x in items if os.path.basename(x) == "universal.tar.xz"]
                            arm = [x for x in items if os.path.basename(x) in ("bin-arm64.tar.xz", "bin-aarch64.tar.xz")]
                            if uni and arm:
                                u_out = os.path.join(td, "universal.tar.xz")
                                a_out = os.path.join(td, "bin-arm64.tar.xz")
                                with zf.open(uni[0]) as src, open(u_out, "wb") as dst:
                                    shutil.copyfileobj(src, dst)
                                with zf.open(arm[0]) as src, open(a_out, "wb") as dst:
                                    shutil.copyfileobj(src, dst)
                                print(f"[INFO] Testing JRE pair from {folder}...")
                                if unpack_and_verify([u_out, a_out]):
                                    return True
                except Exception as e:
                    print(f"[WARN] Error inspecting {name}: {e}")
    return False


def main():
    for repo in APK_REPOS:
        if try_apk_repo(repo):
            return
    print("[ERROR] Could not fetch a verified Android ARM64 OpenJDK 8 runtime!")
    sys.exit(1)


if __name__ == "__main__":
    main()
      

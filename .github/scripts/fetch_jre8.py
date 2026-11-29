import glob
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile

OUT_TAR = "app/src/main/assets/jre8/jre8-arm64.tar.xz"
LWJGL_DIR = "app/src/main/assets/lwjgl3"
JNI_DIR = "app/src/main/jniLibs/arm64-v8a"
GEN_BRIDGE = "app/src/main/cpp/generated_bridge.c"
TOKEN = os.environ.get("GITHUB_TOKEN", "")
APK_REPOS = [
    "PojavLauncherTeam/PojavLauncher",
    "FCL-Team/FoldCraftLauncher",
    "MovTery/ZalithLauncher",
]
MODERN_RENDERER_REPOS = [
    "MobileGL-Dev/MobileGlues-release",
    "MovTery/ZalithLauncher",
    "FCL-Team/FoldCraftLauncher",
]
KEEP_SO = (
    "libgl4es", "libmobileglues", "libltw",
    "liblwjgl", "libopenal", "libjemalloc", "libc++_shared", "libtinyfd", "libstb",
)
SKIP_SO = ("libpojavexec", "libhina", "libexithook", "libawt", "libxawt", "libfreetype")
SYS_SO = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libz.so",
    "libEGL.so", "libGLESv2.so", "libGLESv3.so", "libandroid.so",
    "libjnigraphics.so", "libnativewindow.so", "libOpenSLES.so", "libvulkan.so",
}
OWN_POJAV = {
    "pojavInit", "pojavInitOpenGL", "pojavInitContexts", "pojavCreateContext",
    "pojavCreateContextV2", "pojavMakeCurrent", "pojavSwapBuffers",
    "pojavSwapInterval", "pojavDestroyContext", "pojavTerminate",
    "pojavGetCurrentContext", "pojavSetWindowHint",
    "pojavPumpEvents", "pojavStartPumping", "pojavStopPumping",
}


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


def unpack_jre(tar_paths):
    with tempfile.TemporaryDirectory() as work:
        for tp in tar_paths:
            if subprocess.run(["tar", "-xJf", tp, "-C", work], capture_output=True).returncode != 0:
                return False
        packs = [os.path.join(r, fn) for r, _, fs in os.walk(work) for fn in fs if fn.endswith(".pack")]
        if packs:
            u200 = find_unpack200()
            if not u200:
                return False
            for pf in packs:
                jf = pf[:-5] if pf.endswith(".jar.pack") else pf[:-5] + ".jar"
                subprocess.run([u200, "-r", pf, jf], check=True)
        has_jvm, has_rt = False, False
        for r, _, fs in os.walk(work):
            for fn in fs:
                fp = os.path.join(r, fn)
                if fn == "libjvm.so" and is_arm64_elf(fp):
                    has_jvm = True
                elif fn == "rt.jar":
                    has_rt = True
        if not (has_jvm and has_rt):
            return False
        os.makedirs(os.path.dirname(OUT_TAR), exist_ok=True)
        env = os.environ.copy()
        env["XZ_OPT"] = "-2"
        subprocess.run(["tar", "-cJf", OUT_TAR, "-C", work, "."], check=True, env=env)
        print(f"[OK] JRE8 ARM64 bundled ({os.path.getsize(OUT_TAR) / 1048576:.1f} MB)")
        return True


def jni_escape(s):
    return s.replace("_", "_1").replace("/", "_").replace(";", "_2").replace("[", "_3").replace("$", "_00024")


def parse_args(desc):
    out, i = [], 0
    while i < len(desc):
        c = desc[i]
        if c == "[":
            j = i + 1
            while j < len(desc) and desc[j] == "[":
                j += 1
            if j < len(desc) and desc[j] == "L":
                j = desc.index(";", j)
            out.append("jobject")
            i = j + 1
        elif c == "L":
            j = desc.index(";", i)
            t = desc[i:j + 1]
            out.append("jstring" if t == "Ljava/lang/String;" else "jobject")
            i = j + 1
        else:
            out.append({
                "Z": "jboolean", "B": "jbyte", "C": "jchar", "S": "jshort",
                "I": "jint", "J": "jlong", "F": "jfloat", "D": "jdouble",
            }.get(c, "jobject"))
            i += 1
    return out


def ret_type_and_body(ret_desc, mname):
    if ret_desc == "V":
        return "void", ""
    if ret_desc == "Z":
        low = mname.lower()
        val = "JNI_FALSE" if ("grab" in low or "close" in low) else "JNI_TRUE"
        return "jboolean", f"return {val};"
    if ret_desc == "Ljava/nio/ByteBuffer;":
        return "jobject", "return (*env)->NewDirectByteBuffer(env, g_stub_buf, sizeof(g_stub_buf));"
    if ret_desc == "Ljava/nio/FloatBuffer;":
        return "jobject", (
            "jobject bb = (*env)->NewDirectByteBuffer(env, g_stub_buf, sizeof(g_stub_buf)); "
            "jclass c = (*env)->GetObjectClass(env, bb); "
            "jmethodID m = (*env)->GetMethodID(env, c, \"asFloatBuffer\", \"()Ljava/nio/FloatBuffer;\"); "
            "return (*env)->CallObjectMethod(env, bb, m);"
        )
    if ret_desc == "Ljava/lang/String;":
        return "jstring", "return (*env)->NewStringUTF(env, \"\");"
    if ret_desc.startswith(("L", "[")):
        return "jobject", "return NULL;"
    ct = {
        "B": "jbyte", "C": "jchar", "S": "jshort", "I": "jint",
        "J": "jlong", "F": "jfloat", "D": "jdouble",
    }.get(ret_desc, "jint")
    return ct, "return 0;"


def match_cb_setter(name):
    low = name.lower()
    if "set" not in low or "callback" not in low:
        return None
    if "charmods" in low or "charactermods" in low:
        return "hina_set_char_mods_cb"
    if "char" in low:
        return "hina_set_char_cb"
    if "cursorenter" in low:
        return "hina_set_cursor_enter_cb"
    if "cursorpos" in low:
        return "hina_set_cursor_pos_cb"
    if "framebuffersize" in low:
        return "hina_set_fb_size_cb"
    if "keycallback" in low:
        return "hina_set_key_cb"
    if "mousebutton" in low:
        return "hina_set_mouse_button_cb"
    if "scroll" in low:
        return "hina_set_scroll_cb"
    if "windowsize" in low:
        return "hina_set_win_size_cb"
    return None


def wire_jni_body(nm, arg_types, ret_desc, default_body):
    low = nm.lower()
    setter = match_cb_setter(nm)
    if setter:
        longs = [i for i, t in enumerate(arg_types) if t == "jlong"]
        if longs:
            li = longs[-1]
            if ret_desc == "J":
                return f"return (jlong)(intptr_t){setter}((void*)(intptr_t)a{li});"
            if ret_desc == "V":
                return f"{setter}((void*)(intptr_t)a{li});"
    if "windowattrib" in low or "inputmode" in low:
        ints = [i for i, t in enumerate(arg_types) if t == "jint"]
        if len(ints) >= 2:
            call = f"hina_set_window_attrib((int)a{ints[-2]}, (int)a{ints[-1]});"
            return call if ret_desc == "V" else f"{call} return 0;"
    if "isgrabbing" in low and ret_desc == "Z":
        return "return hina_is_grabbing() ? JNI_TRUE : JNI_FALSE;"
    if "setgrabbing" in low and arg_types:
        call = f"hina_set_grabbing((int)a{len(arg_types) - 1});"
        return call if ret_desc == "V" else f"{call} return 0;"
    if "gettime" in low and "timer" not in low and ret_desc == "D":
        return "return hina_get_time();"
    if "settime" in low and "timer" not in low and arg_types:
        doubles = [i for i, t in enumerate(arg_types) if t == "jdouble"]
        if doubles:
            return f"hina_set_time((double)a{doubles[-1]});"
    if "gettimervalue" in low and ret_desc == "J":
        return "return (jlong)hina_get_timer_value();"
    if "gettimerfrequency" in low and ret_desc == "J":
        return "return (jlong)1000000000LL;"
    if "getprocaddress" in low and ret_desc == "J" and arg_types:
        return "return (jlong)(intptr_t)hina_get_proc_address((const char*)(intptr_t)a0);"
    return default_body


def generate_bridge_c(jar_paths):
    lines = [
        "#include <jni.h>",
        "#include <stdint.h>",
        "static unsigned char g_stub_buf[4096];",
        "extern void *hina_set_char_cb(void *cb);",
        "extern void *hina_set_char_mods_cb(void *cb);",
        "extern void *hina_set_cursor_enter_cb(void *cb);",
        "extern void *hina_set_cursor_pos_cb(void *cb);",
        "extern void *hina_set_fb_size_cb(void *cb);",
        "extern void *hina_set_key_cb(void *cb);",
        "extern void *hina_set_mouse_button_cb(void *cb);",
        "extern void *hina_set_scroll_cb(void *cb);",
        "extern void *hina_set_win_size_cb(void *cb);",
        "extern void hina_set_window_attrib(int attrib, int value);",
        "extern void hina_set_grabbing(int grabbing);",
        "extern int hina_is_grabbing(void);",
        "extern double hina_get_time(void);",
        "extern void hina_set_time(double t);",
        "extern uint64_t hina_get_timer_value(void);",
        "extern void hina_get_window_size(int *pw, int *ph);",
        "extern void *hina_get_proc_address(const char *name);",
    ]
    extra_syms = set()
    seen_jni = set()
    field_to_sym = {}
    sym_arity = {}
    wired = []

    for jar_path in jar_paths:
        with zipfile.ZipFile(jar_path) as zf:
            all_cls = sorted(n[:-6].replace("/", ".") for n in zf.namelist() if n.endswith(".class"))

        jni_targets = [
            c for c in all_cls
            if "callbackbridge" in c.lower() or "pojav" in c.lower() or c.startswith("org.lwjgl.glfw.GLFW")
        ]
        for cls in jni_targets:
            res = subprocess.run(["javap", "-p", "-s", "-cp", jar_path, cls], capture_output=True, text=True)
            if res.returncode != 0:
                continue
            raw = res.stdout.splitlines()
            methods = []
            for idx, ln in enumerate(raw):
                if " native " not in ln or "(" not in ln:
                    continue
                m = re.search(r"\b([A-Za-z0-9_$]+)\s*\(", ln)
                if not m:
                    continue
                desc = ""
                if idx + 1 < len(raw) and "descriptor:" in raw[idx + 1]:
                    desc = raw[idx + 1].split("descriptor:", 1)[1].strip()
                if desc.startswith("(") and ")" in desc:
                    methods.append((m.group(1), desc, " static " in ln))
            counts = {}
            for nm, _, _ in methods:
                counts[nm] = counts.get(nm, 0) + 1
            cls_jni = jni_escape(cls.replace(".", "/"))
            for nm, desc, is_stat in methods:
                arg_desc, ret_desc = desc[1:].split(")", 1)
                sym = f"Java_{cls_jni}_{jni_escape(nm)}"
                if counts[nm] > 1:
                    sym += f"__{jni_escape(arg_desc)}"
                if sym in seen_jni:
                    continue
                seen_jni.add(sym)
                arg_types = parse_args(arg_desc)
                c_ret, def_body = ret_type_and_body(ret_desc, nm)
                body = wire_jni_body(nm, arg_types, ret_desc, def_body)
                if body != def_body:
                    wired.append(f"JNI:{nm}")
                c_args = ["JNIEnv *env", "jclass cls" if is_stat else "jobject thiz"]
                for ai, at in enumerate(arg_types):
                    c_args.append(f"{at} a{ai}")
                lines.append(f"JNIEXPORT {c_ret} JNICALL {sym}({', '.join(c_args)}) {{ {body} }}")

        scan_cls = [c for c in all_cls if c.startswith("org.lwjgl.glfw.") or "pojav" in c.lower()]
        if scan_cls:
            v = subprocess.run(["javap", "-c", "-p", "-v", "-cp", jar_path] + scan_cls, capture_output=True, text=True)
            if v.returncode == 0:
                for sym in re.findall(r"\b(pojav[A-Za-z0-9_]+)\b", v.stdout):
                    if sym not in OWN_POJAV:
                        extra_syms.add(sym)
                vlines = v.stdout.splitlines()
                for i, ln in enumerate(vlines):
                    if "FunctionAddress" in ln:
                        found = None
                        for k in range(max(0, i - 4), i):
                            sm = re.search(r"//\s*String\s+([A-Za-z_][A-Za-z0-9_]*)\s*$", vlines[k])
                            if sm:
                                s = sm.group(1)
                                is_gl = s.startswith("gl") and not s.startswith("glfw")
                                if s not in OWN_POJAV and not is_gl and not s.startswith(("egl", "al", "alc")):
                                    extra_syms.add(s)
                                    found = s
                        if found:
                            for k in range(i + 1, min(len(vlines), i + 5)):
                                if "putstatic" in vlines[k]:
                                    fm = re.search(r"Field\s+(?:[\w/$]+\.)?([A-Za-z0-9_$]+):J", vlines[k])
                                    if fm:
                                        field_to_sym[fm.group(1)] = found
                                    break
                for i, ln in enumerate(vlines):
                    if "getstatic" in ln and "Functions." in ln:
                        fm = re.search(r"Functions\.([A-Za-z0-9_$]+):J", ln)
                        if fm and fm.group(1) in field_to_sym:
                            s = field_to_sym[fm.group(1)]
                            for k in range(i + 1, min(len(vlines), i + 8)):
                                im = re.search(r"JNI\.invoke[A-Za-z]+:\(([^)]*)\)", vlines[k])
                                if im:
                                    sym_arity[s] = max(0, len(im.group(1)) - 1)
                                    break

    for sym in sorted(extra_syms):
        setter = match_cb_setter(sym)
        low = sym.lower()
        arity = sym_arity.get(sym, 1)
        if setter:
            wired.append(f"C:{sym}({arity})")
            if arity >= 2:
                lines.append(f'__attribute__((visibility("default"))) void *{sym}(void *w, void *cb) {{ (void)w; return {setter}(cb); }}')
            else:
                lines.append(f'__attribute__((visibility("default"))) void *{sym}(void *cb) {{ return {setter}(cb); }}')
        elif "windowattrib" in low or "inputmode" in low:
            wired.append(f"C:{sym}({arity})")
            if arity >= 3:
                lines.append(f'__attribute__((visibility("default"))) void {sym}(void *w, int a, int b) {{ (void)w; hina_set_window_attrib(a, b); }}')
            else:
                lines.append(f'__attribute__((visibility("default"))) void {sym}(int a, int b) {{ hina_set_window_attrib(a, b); }}')
        elif "isgrabbing" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) int {sym}(void) {{ return hina_is_grabbing(); }}')
        elif "setgrabbing" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void {sym}(int g) {{ hina_set_grabbing(g); }}')
        elif "gettime" in low and "timer" not in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) double {sym}(void) {{ return hina_get_time(); }}')
        elif "settime" in low and "timer" not in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void {sym}(double t) {{ hina_set_time(t); }}')
        elif "gettimervalue" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) uint64_t {sym}(void) {{ return hina_get_timer_value(); }}')
        elif "gettimerfrequency" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) uint64_t {sym}(void) {{ return 1000000000ULL; }}')
        elif "getprocaddress" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void *{sym}(const char *name) {{ return hina_get_proc_address(name); }}')
        elif ("framebuffersize" in low or "windowsize" in low) and "set" not in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void {sym}(void *w, int *pw, int *ph) {{ (void)w; hina_get_window_size(pw, ph); }}')
        elif "contentscale" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void {sym}(void *w, float *px, float *py) {{ (void)w; if (px) *px = 1.0f; if (py) *py = 1.0f; }}')
        else:
            rv = 0 if "close" in low else 1
            lines.append(f'__attribute__((visibility("default"))) intptr_t {sym}(void) {{ return {rv}; }}')

    os.makedirs(os.path.dirname(GEN_BRIDGE), exist_ok=True)
    with open(GEN_BRIDGE, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print(f"[OK] Generated {GEN_BRIDGE} ({len(seen_jni)} JNI, {len(extra_syms)} C, wired={wired})")


def pull_so_deps(zf, so_path):
    try:
        res = subprocess.run(["readelf", "-d", so_path], capture_output=True, text=True)
        if res.returncode != 0:
            return
        needed = re.findall(r"Shared library:\s*\[([^\]]+)\]", res.stdout)
        avail = {}
        for i in zf.infolist():
            fn = i.filename
            low = fn.lower()
            if fn.endswith(".so") and "x86" not in low and "armeabi" not in low:
                avail[os.path.basename(fn)] = fn
        for dep in needed:
            if dep in SYS_SO:
                continue
            dst = os.path.join(JNI_DIR, dep)
            if not os.path.exists(dst) and dep in avail:
                with zf.open(avail[dep]) as src, open(dst, "wb") as out:
                    shutil.copyfileobj(src, out)
                if is_arm64_elf(dst):
                    print(f"[OK] Bundled renderer dep: {dep}")
                    pull_so_deps(zf, dst)
                else:
                    os.remove(dst)
    except Exception:
        pass


def fetch_modern_renderer():
    existing = os.listdir(JNI_DIR) if os.path.isdir(JNI_DIR) else []
    if any(f.lower().startswith("libmobileglues") for f in existing):
        print("[OK] MobileGlues already bundled in jniLibs!")
        return

    found = []
    for repo in MODERN_RENDERER_REPOS:
        print(f"[INFO] Searching modern renderer (MobileGlues / LTW) in {repo}...")
        try:
            rels = api_json(f"https://api.github.com/repos/{repo}/releases?per_page=6")
        except Exception as e:
            print(f"[WARN] {repo}: {e}")
            continue
        for rel in rels:
            cands = []
            for a in rel.get("assets", []):
                nm = a["name"].lower()
                if not nm.endswith((".apk", ".zip")):
                    continue
                if any(b in nm for b in ("x86", "armeabi", "arm32")):
                    continue
                pri = 0 if ("arm64" in nm or "aarch64" in nm) else 1
                cands.append((pri, a["name"], a["browser_download_url"]))
            cands.sort()
            for _, name, url in cands[:2]:
                with tempfile.TemporaryDirectory() as td:
                    arc = os.path.join(td, "pkg.zip")
                    try:
                        download(url, arc)
                        with zipfile.ZipFile(arc) as zf:
                            for info in zf.infolist():
                                n = info.filename
                                base = os.path.basename(n)
                                low_b = base.lower()
                                if not low_b.endswith(".so"):
                                    continue
                                if not (low_b.startswith("libmobileglues") or low_b.startswith("libltw")):
                                    continue
                                if "x86" in n.lower() or "armeabi" in n.lower():
                                    continue
                                dst = os.path.join(JNI_DIR, base)
                                with zf.open(n) as src, open(dst, "wb") as out:
                                    shutil.copyfileobj(src, out)
                                if is_arm64_elf(dst):
                                    found.append(base)
                                    print(f"[OK] Modern renderer bundled from {repo}/{name}: {base}")
                                    pull_so_deps(zf, dst)
                                else:
                                    os.remove(dst)
                    except Exception as e:
                        print(f"[WARN] {repo}/{name}: {e}")
            if found:
                return
    if not found:
        print("[WARN] Could not fetch MobileGlues/LTW, falling back to GL4ES only.")


def extract_graphics(zf):
    os.makedirs(LWJGL_DIR, exist_ok=True)
    os.makedirs(JNI_DIR, exist_ok=True)
    jars, sos = [], []
    for info in zf.infolist():
        n = info.filename
        base = os.path.basename(n)
        low_b = base.lower()
        if n.startswith("assets/") and "lwjgl" in n.lower() and low_b.endswith(".jar"):
            dst = os.path.join(LWJGL_DIR, base)
            with zf.open(n) as src, open(dst, "wb") as out:
                shutil.copyfileobj(src, out)
            jars.append(dst)
        elif n.startswith("lib/arm64-v8a/") and low_b.endswith(".so"):
            if any(low_b.startswith(p) for p in KEEP_SO) and not any(low_b.startswith(s) for s in SKIP_SO):
                dst = os.path.join(JNI_DIR, base)
                with zf.open(n) as src, open(dst, "wb") as out:
                    shutil.copyfileobj(src, out)
                sos.append(base)
    print(f"[OK] LWJGL jars ({len(jars)}): {', '.join(sorted(os.path.basename(x) for x in jars))}")
    print(f"[OK] Graphics .so ({len(sos)}): {', '.join(sorted(sos))}")
    glfw_jar = os.path.join(LWJGL_DIR, "lwjgl-glfw-classes.jar")
    if not os.path.exists(glfw_jar) or not any(s.lower().startswith("libgl4es") for s in sos):
        return False
    generate_bridge_c(sorted(jars))
    fetch_modern_renderer()
    return True


def try_apk_repo(repo):
    print(f"[INFO] Checking {repo}...")
    try:
        rels = api_json(f"https://api.github.com/repos/{repo}/releases?per_page=8")
    except Exception as e:
        print(f"[WARN] {repo}: {e}")
        return False
    for rel in rels:
        apks = []
        for a in rel.get("assets", []):
            name = a["name"].lower()
            if not name.endswith(".apk") or any(b in name for b in ("x86", "armeabi", "arm32")):
                continue
            apks.append((0 if "arm64" in name else 1, a["name"], a["browser_download_url"]))
        apks.sort()
        for _, name, url in apks[:2]:
            print(f"[INFO] Inspecting {name}...")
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
                        jre_ok = False
                        for folder, items in sorted(groups.items()):
                            if any(b in folder.lower() for b in ("17", "21", "jre-new", "jre_new")):
                                continue
                            uni = [x for x in items if os.path.basename(x) == "universal.tar.xz"]
                            arm = [x for x in items if os.path.basename(x) in ("bin-arm64.tar.xz", "bin-aarch64.tar.xz")]
                            if uni and arm:
                                u_out, a_out = os.path.join(td, "u.tar.xz"), os.path.join(td, "a.tar.xz")
                                with zf.open(uni[0]) as s, open(u_out, "wb") as d:
                                    shutil.copyfileobj(s, d)
                                with zf.open(arm[0]) as s, open(a_out, "wb") as d:
                                    shutil.copyfileobj(s, d)
                                if unpack_jre([u_out, a_out]):
                                    jre_ok = True
                                    break
                        if jre_ok and extract_graphics(zf):
                            return True
                except Exception as e:
                    print(f"[WARN] {name}: {e}")
    return False


def main():
    for repo in APK_REPOS:
        if try_apk_repo(repo):
            return
    print("[ERROR] Could not bundle JRE8 + GL4ES + LWJGL!")
    sys.exit(1)


if __name__ == "__main__":
    main()

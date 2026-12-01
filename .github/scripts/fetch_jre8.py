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
LWJGL34_DIR = "app/src/main/assets/lwjgl34"
BOOTSTRAP_JAR = "app/src/main/assets/hina_bootstrap.jar"
JNI_DIR = "app/src/main/jniLibs/arm64-v8a"
GEN_BRIDGE = "app/src/main/cpp/generated_bridge.c"
GEN_LWJGL34_SHIM = "app/src/main/cpp/generated_lwjgl34_shim.c"
SDL_BRIDGE_C = "app/src/main/cpp/hina_sdl_bridge.c"
JNA_AAR_URL = "https://repo1.maven.org/maven2/net/java/dev/jna/jna/5.12.1/jna-5.12.1.aar"
LWJGL34_CORE_URL = "https://repo1.maven.org/maven2/org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar"
LWJGL34_SDL_URL = "https://repo1.maven.org/maven2/org/lwjgl/lwjgl-sdl/3.4.3/lwjgl-sdl-3.4.3.jar"
TOKEN = os.environ.get("GITHUB_TOKEN", "")
APK_REPOS = [
    "PojavLauncherTeam/PojavLauncher",
    "FCL-Team/FoldCraftLauncher",
    "MovTery/ZalithLauncher",
]
MODERN_EXTRA_REPOS = [
    "MobileGL-Dev/MobileGlues-release",
    "MovTery/ZalithLauncher2",
    "MojoLauncher/MojoLauncher",
    "MovTery/ZalithLauncher",
    "FCL-Team/FoldCraftLauncher",
]
KEEP_SO = (
    "libgl4es", "libmobileglues", "liblwjgl", "libopenal", "libjemalloc",
    "libc++_shared", "libtinyfd", "libstb", "libjnidispatch", "libsdl3",
    "libfreetype",
)
SKIP_SO = ("libpojavexec", "libhina", "libexithook", "libawt", "libxawt")
OWN_POJAV = {
    "pojavInit", "pojavInitOpenGL", "pojavInitContexts", "pojavCreateContext",
    "pojavCreateContextV2", "pojavMakeCurrent", "pojavSwapBuffers",
    "pojavSwapInterval", "pojavDestroyContext", "pojavTerminate",
    "pojavGetCurrentContext", "pojavSetWindowHint",
    "pojavPumpEvents", "pojavStartPumping", "pojavStopPumping",
}


def http_req(url):
    headers = {"User-Agent": "HinaLauncher-CI"}
    if "github.com" in url:
        headers["Accept"] = "application/vnd.github+json"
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


def parse_args_typed(desc):
    prim_jni = {
        "Z": "jboolean", "B": "jbyte", "C": "jchar", "S": "jshort",
        "I": "jint", "J": "jlong", "F": "jfloat", "D": "jdouble",
    }
    arr_jni = {
        "Z": "jbooleanArray", "B": "jbyteArray", "C": "jcharArray", "S": "jshortArray",
        "I": "jintArray", "J": "jlongArray", "F": "jfloatArray", "D": "jdoubleArray",
    }
    out, i = [], 0
    while i < len(desc):
        c = desc[i]
        if c == "[":
            j = i + 1
            while j < len(desc) and desc[j] == "[":
                j += 1
            dims = j - i
            if j < len(desc) and desc[j] == "L":
                k = desc.index(";", j)
                out.append(("jobjectArray", "obj_arr", "L"))
                i = k + 1
            elif dims == 1 and j < len(desc) and desc[j] in arr_jni:
                out.append((arr_jni[desc[j]], "prim_arr", desc[j]))
                i = j + 1
            else:
                out.append(("jobjectArray", "obj_arr", "["))
                i = j + 1
        elif c == "L":
            j = desc.index(";", i)
            t = desc[i:j + 1]
            out.append(("jstring" if t == "Ljava/lang/String;" else "jobject", "obj", t))
            i = j + 1
        else:
            out.append((prim_jni.get(c, "jobject"), "prim", c))
            i += 1
    return out


def ret_type_and_body(ret_desc, mname):
    if ret_desc == "V":
        return "void", ""
    if ret_desc == "Z":
        low = mname.lower()
        val = "JNI_FALSE" if ("grab" in low or "close" in low or "rawmouse" in low or "iconify" in low) else "JNI_TRUE"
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
    low = mname.lower()
    rv = 0 if ("close" in low or "error" in low or "getkey" in low or "getmousebutton" in low or "iconify" in low) else 1
    return ct, f"return {rv};"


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
    if "getwindowattrib" in low and ret_desc == "I":
        ints = [i for i, t in enumerate(arg_types) if t == "jint"]
        if ints:
            return f"return (jint)hina_get_window_attrib((int)a{ints[-1]});"
    if ("windowattrib" in low or "inputmode" in low) and "get" not in low:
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
    if ("getframebuffersize" in low or "getwindowsize" in low) and len(arg_types) >= 3:
        return "hina_get_window_size((int*)(intptr_t)a1, (int*)(intptr_t)a2);"
    if "contentscale" in low and len(arg_types) >= 3:
        return "hina_get_content_scale((float*)(intptr_t)a1, (float*)(intptr_t)a2);"
    if "getmonitorpos" in low and len(arg_types) >= 3:
        return "hina_get_monitor_pos((int*)(intptr_t)a1, (int*)(intptr_t)a2);"
    if "getmonitorworkarea" in low and len(arg_types) >= 5:
        return "hina_get_monitor_workarea((int*)(intptr_t)a1, (int*)(intptr_t)a2, (int*)(intptr_t)a3, (int*)(intptr_t)a4);"
    if "getvideomodes" in low and ret_desc == "J" and len(arg_types) >= 2:
        return "return (jlong)(intptr_t)hina_get_vidmodes((int*)(intptr_t)a1);"
    if "getvideomode" in low and ret_desc == "J":
        return "return (jlong)(intptr_t)hina_get_vidmode();"
    if "getmonitors" in low and ret_desc == "J" and arg_types:
        return "return (jlong)(intptr_t)hina_get_monitors((int*)(intptr_t)a0);"
    if "getcursorpos" in low and len(arg_types) >= 3:
        return "hina_get_cursor_pos((double*)(intptr_t)a1, (double*)(intptr_t)a2);"
    if "geterror" in low and ret_desc == "I" and arg_types:
        return "return (jint)hina_get_error((const char**)(intptr_t)a0);"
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
        "extern int hina_get_window_attrib(int attrib);",
        "extern void hina_set_grabbing(int grabbing);",
        "extern int hina_is_grabbing(void);",
        "extern double hina_get_time(void);",
        "extern void hina_set_time(double t);",
        "extern uint64_t hina_get_timer_value(void);",
        "extern void hina_get_window_size(int *pw, int *ph);",
        "extern void hina_get_content_scale(float *px, float *py);",
        "extern void hina_get_monitor_pos(int *px, int *py);",
        "extern void hina_get_monitor_workarea(int *px, int *py, int *pw, int *ph);",
        "extern void *hina_get_vidmode(void);",
        "extern void *hina_get_vidmodes(int *pcount);",
        "extern void *hina_get_monitors(int *pcount);",
        "extern void hina_get_cursor_pos(double *px, double *py);",
        "extern int hina_get_error(const char **pdesc);",
        "extern void *hina_get_proc_address(const char *name);",
        "extern void hina_sync_glfw_window_size(JNIEnv *env);",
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
                lines.append(f"JNIEXPORT {c_ret} JNICALL {sym}({', '.join(c_args)}) {{ hina_sync_glfw_window_size(env); {body} }}")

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
        elif "getwindowattrib" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) int {sym}(void *w, int a) {{ (void)w; return hina_get_window_attrib(a); }}')
        elif ("windowattrib" in low or "inputmode" in low) and "get" not in low:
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
            lines.append(f'__attribute__((visibility("default"))) void {sym}(void *w, float *px, float *py) {{ (void)w; hina_get_content_scale(px, py); }}')
        elif "getmonitorpos" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void {sym}(void *m, int *px, int *py) {{ (void)m; hina_get_monitor_pos(px, py); }}')
        elif "getmonitorworkarea" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void {sym}(void *m, int *px, int *py, int *pw, int *ph) {{ (void)m; hina_get_monitor_workarea(px, py, pw, ph); }}')
        elif "getvideomodes" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void *{sym}(void *m, int *pc) {{ (void)m; return hina_get_vidmodes(pc); }}')
        elif "getvideomode" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void *{sym}(void *m) {{ (void)m; return hina_get_vidmode(); }}')
        elif "getmonitors" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void *{sym}(int *pc) {{ return hina_get_monitors(pc); }}')
        elif "getcursorpos" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) void {sym}(void *w, double *px, double *py) {{ (void)w; hina_get_cursor_pos(px, py); }}')
        elif "geterror" in low:
            wired.append(f"C:{sym}")
            lines.append(f'__attribute__((visibility("default"))) int {sym}(const char **pdesc) {{ return hina_get_error(pdesc); }}')
        else:
            rv = 0 if ("close" in low or "error" in low or "getkey" in low or "getmousebutton" in low or "iconify" in low) else 1
            lines.append(f'__attribute__((visibility("default"))) intptr_t {sym}(void) {{ return {rv}; }}')

    os.makedirs(os.path.dirname(GEN_BRIDGE), exist_ok=True)
    with open(GEN_BRIDGE, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print(f"[OK] Generated {GEN_BRIDGE} ({len(seen_jni)} JNI, {len(extra_syms)} C, wired={wired})")


def list_defined_jni_symbols(so_path):
    syms = set()
    if not os.path.exists(so_path):
        return syms
    for cmd in (["readelf", "-Ws", "--wide", so_path], ["nm", "-D", "--defined-only", so_path]):
        try:
            res = subprocess.run(cmd, capture_output=True, text=True)
            if res.returncode == 0 and res.stdout:
                for ln in res.stdout.splitlines():
                    parts = ln.split()
                    if not parts:
                        continue
                    if cmd[0] == "readelf":
                        if len(parts) >= 8 and parts[6] != "UND":
                            name = parts[7].split("@", 1)[0]
                            if name.startswith("Java_"):
                                syms.add(name)
                    else:
                        name = parts[-1].split("@", 1)[0]
                        if name.startswith("Java_"):
                            syms.add(name)
                if syms:
                    return syms
        except OSError:
            pass
    try:
        with open(so_path, "rb") as f:
            data = f.read()
        for m in re.findall(rb"Java_org_lwjgl_[A-Za-z0-9_]+", data):
            syms.add(m.decode("ascii", errors="ignore"))
    except OSError:
        pass
    return syms


def list_defined_sdl_symbols(c_path):
    syms = set()
    if not os.path.exists(c_path):
        return syms
    try:
        with open(c_path, "r", encoding="utf-8") as f:
            content = f.read()
        for m in re.finditer(r"SDL_API[^;{}]*?\b(SDL_[A-Za-z0-9_]+)\s*\(", content):
            syms.add(m.group(1))
    except OSError:
        pass
    return syms


def collect_sdl3_fallback_stubs():
    defined = list_defined_sdl_symbols(SDL_BRIDGE_C)
    required = set()
    with tempfile.TemporaryDirectory() as td:
        sdl_jar = os.path.join(td, "lwjgl-sdl-3.4.3.jar")
        try:
            print("[INFO] Downloading lwjgl-sdl-3.4.3.jar from Maven Central to auto-fill missing SDL3 symbols...")
            download(LWJGL34_SDL_URL, sdl_jar)
            with zipfile.ZipFile(sdl_jar) as zf:
                fn_cls = sorted(
                    n[:-6].replace("/", ".")
                    for n in zf.namelist()
                    if n.endswith("$Functions.class") and n.startswith("org/lwjgl/sdl/")
                )
            for i in range(0, len(fn_cls), 40):
                batch = fn_cls[i:i + 40]
                res = subprocess.run(["javap", "-c", "-p", "-v", "-cp", sdl_jar] + batch, capture_output=True, text=True)
                if res.returncode != 0:
                    continue
                for ln in res.stdout.splitlines():
                    if "String" in ln and "SDL_" in ln:
                        m = re.search(r"//\s*(?:String\s+)?(SDL_[A-Za-z0-9_]+)\s*$", ln)
                        if m:
                            s = m.group(1)
                            if any(ch.islower() for ch in s[4:]):
                                required.add(s)
        except Exception as e:
            print(f"[WARN] Could not inspect lwjgl-sdl-3.4.3.jar: {e}")

    for must_have in (
        "SDL_GetLogPriority", "SDL_ResetLogPriorities", "SDL_SetLogPriorityPrefix",
        "SDL_GetDefaultLogOutputFunction", "SDL_GetLogOutputFunction",
        "SDL_Log", "SDL_LogTrace", "SDL_LogVerbose", "SDL_LogDebug", "SDL_LogInfo",
        "SDL_LogWarn", "SDL_LogError", "SDL_LogCritical", "SDL_LogMessage", "SDL_LogMessageV",
    ):
        required.add(must_have)

    missing = sorted(s for s in required if s not in defined)
    stub_lines = [f'__attribute__((visibility("default"))) intptr_t {s}(void) {{ return 0; }}' for s in missing]
    print(f"[OK] SDL3 symbol audit: {len(defined)} implemented in hina_sdl_bridge.c, {len(missing)} auto-stubbed")
    return stub_lines


def emit_lwjgl34_jni_trampoline(sym, typed_args, ret_desc):
    if not typed_args or typed_args[-1][0] != "jlong":
        return None
    call_args = typed_args[:-1]
    if any(kind not in ("prim", "prim_arr") for _, kind, _ in call_args):
        return None

    c_arg_map = {
        "Z": "uint8_t", "B": "int8_t", "C": "uint16_t", "S": "int16_t",
        "I": "int32_t", "J": "int64_t", "F": "float", "D": "double",
    }
    ret_jni_map = {
        "V": ("void", "void"),
        "Z": ("jboolean", "uint8_t"),
        "B": ("jbyte", "int8_t"),
        "C": ("jchar", "uint16_t"),
        "S": ("jshort", "int16_t"),
        "I": ("jint", "int32_t"),
        "J": ("jlong", "int64_t"),
        "F": ("jfloat", "float"),
        "D": ("jdouble", "double"),
    }
    if ret_desc not in ret_jni_map:
        return None
    jni_ret, fn_ret = ret_jni_map[ret_desc]

    c_sig_args = ["JNIEnv *env", "jclass cls"]
    for idx, (jt, _, _) in enumerate(typed_args):
        c_sig_args.append(f"{jt} a{idx}")
    fn_idx = len(typed_args) - 1

    fn_param_types = []
    pre_stmts = ["(void)cls;"]
    pass_exprs = []
    post_stmts = []
    has_arr = False

    for idx, (_, kind, code) in enumerate(call_args):
        if kind == "prim":
            ct = c_arg_map[code]
            fn_param_types.append(ct)
            pass_exprs.append(f"({ct})a{idx}")
        else:
            has_arr = True
            fn_param_types.append("void *")
            pre_stmts.append(f"void *p{idx} = a{idx} ? (*env)->GetPrimitiveArrayCritical(env, a{idx}, NULL) : NULL;")
            pass_exprs.append(f"p{idx}")
            post_stmts.append(f"if (p{idx}) (*env)->ReleasePrimitiveArrayCritical(env, a{idx}, p{idx}, 0);")

    if not has_arr:
        pre_stmts.insert(0, "(void)env;")

    fn_params_str = ", ".join(fn_param_types) if fn_param_types else "void"
    fn_cast = f"(({fn_ret} (*)({fn_params_str}))(intptr_t)a{fn_idx})"
    call_expr = f"{fn_cast}({', '.join(pass_exprs)})"

    body = list(pre_stmts)
    if ret_desc == "V":
        body.append(f"{call_expr};")
        body.extend(post_stmts)
    else:
        body.append(f"{fn_ret} _r = {call_expr};")
        body.extend(post_stmts)
        if ret_desc == "Z":
            body.append("return _r ? JNI_TRUE : JNI_FALSE;")
        else:
            body.append(f"return ({jni_ret})_r;")

    return f"JNIEXPORT {jni_ret} JNICALL {sym}({', '.join(c_sig_args)}) {{ {' '.join(body)} }}"


def emit_mem_get_put(nm, sym, sig_head, owner_void, typed_args, ret_desc):
    get_specs = {
        "ngetByte": ("jbyte", "int8_t"), "nmemGetByte": ("jbyte", "int8_t"),
        "ngetShort": ("jshort", "int16_t"), "nmemGetShort": ("jshort", "int16_t"),
        "ngetInt": ("jint", "int32_t"), "nmemGetInt": ("jint", "int32_t"),
        "ngetLong": ("jlong", "int64_t"), "nmemGetLong": ("jlong", "int64_t"),
        "ngetFloat": ("jfloat", "float"), "nmemGetFloat": ("jfloat", "float"),
        "ngetDouble": ("jdouble", "double"), "nmemGetDouble": ("jdouble", "double"),
        "ngetAddress": ("jlong", "uintptr_t"), "nmemGetAddress": ("jlong", "uintptr_t"),
    }
    if nm in get_specs and len(typed_args) == 1:
        jret, ctype = get_specs[nm]
        return (
            f"JNIEXPORT {jret} JNICALL {sym}{sig_head} {{ (void)env; {owner_void} "
            f"{ctype} _v = 0; memcpy(&_v, (const void *)(intptr_t)a0, sizeof(_v)); return ({jret})_v; }}"
        )
    put_specs = {
        "nputByte": "int8_t", "nmemPutByte": "int8_t",
        "nputShort": "int16_t", "nmemPutShort": "int16_t",
        "nputInt": "int32_t", "nmemPutInt": "int32_t",
        "nputLong": "int64_t", "nmemPutLong": "int64_t",
        "nputFloat": "float", "nmemPutFloat": "float",
        "nputDouble": "double", "nmemPutDouble": "double",
        "nputAddress": "uintptr_t", "nmemPutAddress": "uintptr_t",
    }
    if nm in put_specs and len(typed_args) == 2 and ret_desc == "V":
        ctype = put_specs[nm]
        return (
            f"JNIEXPORT void JNICALL {sym}{sig_head} {{ (void)env; {owner_void} "
            f"{ctype} _v = ({ctype})a1; memcpy((void *)(intptr_t)a0, &_v, sizeof(_v)); }}"
        )
    return None


def emit_lwjgl34_known_helper(cls, nm, sym, typed_args, ret_desc, is_stat):
    owner_param = "jclass cls" if is_stat else "jobject thiz"
    owner_void = "(void)cls;" if is_stat else "(void)thiz;"
    c_sig_args = ["JNIEnv *env", owner_param]
    for idx, (jt, _, _) in enumerate(typed_args):
        c_sig_args.append(f"{jt} a{idx}")
    sig_head = f"({', '.join(c_sig_args)})"

    if cls in ("org.lwjgl.system.MemoryUtil", "org.lwjgl.system.MemoryAccessJNI"):
        mp = emit_mem_get_put(nm, sym, sig_head, owner_void, typed_args, ret_desc)
        if mp:
            return mp

    if cls == "org.lwjgl.system.MemoryUtil":
        if nm == "ngetPageSize" and ret_desc == "I":
            return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jint)sysconf(_SC_PAGESIZE); }}"
        if nm == "ngetCacheLineSize" and ret_desc == "I":
            return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jint)64; }}"
        if nm == "nNewDirectByteBuffer" and len(typed_args) == 2:
            return f"JNIEXPORT jobject JNICALL {sym}{sig_head} {{ {owner_void} return (*env)->NewDirectByteBuffer(env, (void *)(intptr_t)a0, (jlong)a1); }}"
        if nm == "nGetDirectBufferAddress" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ {owner_void} return (jlong)(intptr_t)(*env)->GetDirectBufferAddress(env, a0); }}"
        if nm == "nNewGlobalRef" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ {owner_void} return (jlong)(intptr_t)(*env)->NewGlobalRef(env, a0); }}"
        if nm == "nDeleteGlobalRef" and len(typed_args) == 1:
            return f"JNIEXPORT void JNICALL {sym}{sig_head} {{ {owner_void} (*env)->DeleteGlobalRef(env, (jobject)(intptr_t)a0); }}"
        if nm == "nNewWeakGlobalRef" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ {owner_void} return (jlong)(intptr_t)(*env)->NewWeakGlobalRef(env, a0); }}"
        if nm == "nDeleteWeakGlobalRef" and len(typed_args) == 1:
            return f"JNIEXPORT void JNICALL {sym}{sig_head} {{ {owner_void} (*env)->DeleteWeakGlobalRef(env, (jobject)(intptr_t)a0); }}"
        if nm == "nmemCopy" and len(typed_args) == 3:
            return f"JNIEXPORT void JNICALL {sym}{sig_head} {{ (void)env; {owner_void} memcpy((void *)(intptr_t)a1, (const void *)(intptr_t)a0, (size_t)a2); }}"
        if nm == "nmemSet" and len(typed_args) == 3:
            return f"JNIEXPORT void JNICALL {sym}{sig_head} {{ (void)env; {owner_void} memset((void *)(intptr_t)a0, (int)a1, (size_t)a2); }}"

    if cls == "org.lwjgl.system.MemoryAccessJNI":
        if nm == "getPointerSize" and ret_desc == "I":
            return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jint)sizeof(void *); }}"
        if nm == "malloc" and len(typed_args) == 0 and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)&malloc; }}"
        if nm == "calloc" and len(typed_args) == 0 and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)&calloc; }}"
        if nm == "realloc" and len(typed_args) == 0 and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)&realloc; }}"
        if nm == "free" and len(typed_args) == 0 and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)&free; }}"
        if nm == "aligned_alloc" and len(typed_args) == 0 and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)&hina_aligned_alloc; }}"
        if nm == "aligned_free" and len(typed_args) == 0 and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)&free; }}"

    if cls == "org.lwjgl.system.SharedLibraryUtil":
        if nm == "getLibraryPath" and len(typed_args) == 3 and ret_desc == "I":
            return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jint)hina_get_library_path((void *)(intptr_t)a0, (char *)(intptr_t)a1, (int)a2); }}"

    if cls == "org.lwjgl.system.ThreadLocalUtil":
        if nm == "getThreadJNIEnv" and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ {owner_void} return (jlong)(intptr_t)env; }}"
        if nm == "getFunctionMissingAbort" and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)&hina_fn_missing_abort; }}"
        if nm == "setFunctionMissingAddresses" and ret_desc == "J":
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return 0; }}"

    if cls == "org.lwjgl.system.jni.JNINativeInterface":
        if nm == "NewGlobalRef" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ {owner_void} return (jlong)(intptr_t)(*env)->NewGlobalRef(env, a0); }}"
        if nm == "DeleteGlobalRef" and len(typed_args) == 1:
            return f"JNIEXPORT void JNICALL {sym}{sig_head} {{ {owner_void} (*env)->DeleteGlobalRef(env, (jobject)(intptr_t)a0); }}"
        if nm == "NewWeakGlobalRef" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ {owner_void} return (jlong)(intptr_t)(*env)->NewWeakGlobalRef(env, a0); }}"
        if nm == "DeleteWeakGlobalRef" and len(typed_args) == 1:
            return f"JNIEXPORT void JNICALL {sym}{sig_head} {{ {owner_void} (*env)->DeleteWeakGlobalRef(env, (jobject)(intptr_t)a0); }}"
        if nm == "NewDirectByteBuffer" and len(typed_args) == 2:
            return f"JNIEXPORT jobject JNICALL {sym}{sig_head} {{ {owner_void} return (*env)->NewDirectByteBuffer(env, (void *)(intptr_t)a0, (jlong)a1); }}"
        if nm == "GetDirectBufferAddress" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ {owner_void} return (jlong)(intptr_t)(*env)->GetDirectBufferAddress(env, a0); }}"
        if nm == "GetDirectBufferCapacity" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ {owner_void} return (*env)->GetDirectBufferCapacity(env, a0); }}"
        if nm == "GetObjectRefType" and len(typed_args) == 1:
            return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ {owner_void} return (jint)(*env)->GetObjectRefType(env, a0); }}"

    if cls == "org.lwjgl.system.linux.DynamicLinkLoader":
        if nm == "ndlopen" and len(typed_args) == 2:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)dlopen((const char *)(intptr_t)a0, (int)a1); }}"
        if nm == "ndlsym" and len(typed_args) == 2:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)dlsym((void *)(intptr_t)a0, (const char *)(intptr_t)a1); }}"
        if nm == "ndlclose" and len(typed_args) == 1:
            return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jint)dlclose((void *)(intptr_t)a0); }}"
        if nm == "ndlerror" and len(typed_args) == 0:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)dlerror(); }}"

    if cls == "org.lwjgl.system.libc.LibCStdlib":
        if nm == "nmalloc" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)malloc((size_t)a0); }}"
        if nm == "ncalloc" and len(typed_args) == 2:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)calloc((size_t)a0, (size_t)a1); }}"
        if nm == "nrealloc" and len(typed_args) == 2:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)realloc((void *)(intptr_t)a0, (size_t)a1); }}"
        if nm == "nfree" and len(typed_args) == 1:
            return f"JNIEXPORT void JNICALL {sym}{sig_head} {{ (void)env; {owner_void} free((void *)(intptr_t)a0); }}"
        if nm == "naligned_alloc" and len(typed_args) == 2:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)hina_aligned_alloc((size_t)a0, (size_t)a1); }}"
        if nm == "naligned_free" and len(typed_args) == 1:
            return f"JNIEXPORT void JNICALL {sym}{sig_head} {{ (void)env; {owner_void} free((void *)(intptr_t)a0); }}"

    if cls == "org.lwjgl.system.libc.LibCString":
        if nm == "nmemcpy" and len(typed_args) == 3:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)memcpy((void *)(intptr_t)a0, (const void *)(intptr_t)a1, (size_t)a2); }}"
        if nm == "nmemmove" and len(typed_args) == 3:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)memmove((void *)(intptr_t)a0, (const void *)(intptr_t)a1, (size_t)a2); }}"
        if nm == "nmemset" and len(typed_args) == 3:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)(intptr_t)memset((void *)(intptr_t)a0, (int)a1, (size_t)a2); }}"
        if nm == "nstrlen" and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)strlen((const char *)(intptr_t)a0); }}"
        if nm == "nstrnlen" and len(typed_args) == 2:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)strnlen((const char *)(intptr_t)a0, (size_t)a1); }}"

    if cls == "org.lwjgl.system.libc.LibCErrno" and "errno" in nm.lower() and ret_desc == "I":
        return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jint)errno; }}"

    if cls == "org.lwjgl.system.linux.UNISTD":
        if nm in ("getpid", "ngetpid"):
            return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jint)getpid(); }}"
        if nm in ("sysconf", "nsysconf") and len(typed_args) == 1:
            return f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jlong)sysconf((int)a0); }}"

    if cls == "org.lwjgl.system.linux.MMAN":
        if nm == "nmmap" and len(typed_args) == 6:
            return (
                f"JNIEXPORT jlong JNICALL {sym}{sig_head} {{ (void)env; {owner_void} "
                f"return (jlong)(intptr_t)mmap((void *)(intptr_t)a0, (size_t)a1, (int)a2, (int)a3, (int)a4, (off_t)a5); }}"
            )
        if nm == "nmunmap" and len(typed_args) == 2:
            return f"JNIEXPORT jint JNICALL {sym}{sig_head} {{ (void)env; {owner_void} return (jint)munmap((void *)(intptr_t)a0, (size_t)a1); }}"

    return None


def generate_lwjgl34_shim_c():
    header_lines = [
        "#define _GNU_SOURCE",
        "#include <jni.h>",
        "#include <stdint.h>",
        "#include <stddef.h>",
        "#include <stdlib.h>",
        "#include <string.h>",
        "#include <unistd.h>",
        "#include <errno.h>",
        "#include <dlfcn.h>",
        "#include <sys/mman.h>",
        "",
        "extern void hina_log_line(const char *msg);",
        "",
        "static void *hina_aligned_alloc(size_t alignment, size_t size) {",
        "    void *p = NULL;",
        "    size_t al = alignment < sizeof(void *) ? sizeof(void *) : alignment;",
        "    return posix_memalign(&p, al, size) == 0 ? p : NULL;",
        "}",
        "",
        "static int hina_get_library_path(void *addr, char *out, int bufSize) {",
        "    if (!addr || !out || bufSize <= 0) return 0;",
        "    Dl_info info;",
        "    memset(&info, 0, sizeof(info));",
        "    if (!dladdr(addr, &info) || !info.dli_fname) return 0;",
        "    size_t len = strlen(info.dli_fname);",
        "    if ((int)len >= bufSize) len = (size_t)(bufSize - 1);",
        "    memcpy(out, info.dli_fname, len);",
        "    out[len] = '\\0';",
        "    return (int)len + 1;",
        "}",
        "",
        "static void hina_fn_missing_abort(void) {",
        "    hina_log_line(\"[LWJGL34-WARN] Called unbound native function pointer!\");",
        "}",
        "",
    ]
    existing = list_defined_jni_symbols(os.path.join(JNI_DIR, "liblwjgl.so"))
    print(f"[INFO] Found {len(existing)} existing JNI symbols in bundled liblwjgl.so")

    emitted_lines = []
    seen = set(existing)
    generated_names = []
    unhandled_names = []

    with tempfile.TemporaryDirectory() as td:
        jar_path = os.path.join(td, "lwjgl-3.4.3.jar")
        try:
            print("[INFO] Downloading lwjgl-3.4.3.jar from Maven Central to generate 3.4.3 JNI delta shim...")
            download(LWJGL34_CORE_URL, jar_path)
            with zipfile.ZipFile(jar_path) as zf:
                all_cls = sorted(
                    n[:-6].replace("/", ".")
                    for n in zf.namelist()
                    if n.endswith(".class") and n.startswith("org/lwjgl/system/")
                )
            for cls in all_cls:
                res = subprocess.run(["javap", "-p", "-s", "-cp", jar_path, cls], capture_output=True, text=True)
                if res.returncode != 0 or " native " not in res.stdout:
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
                if not methods:
                    continue

                counts = {}
                for nm, _, _ in methods:
                    counts[nm] = counts.get(nm, 0) + 1
                cls_jni = jni_escape(cls.replace(".", "/"))

                for nm, desc, is_stat in methods:
                    arg_desc, ret_desc = desc[1:].split(")", 1)
                    sym = f"Java_{cls_jni}_{jni_escape(nm)}"
                    if counts[nm] > 1:
                        sym += f"__{jni_escape(arg_desc)}"
                    if sym in seen:
                        continue

                    typed_args = parse_args_typed(arg_desc)
                    line = None
                    if cls == "org.lwjgl.system.JNI":
                        line = emit_lwjgl34_jni_trampoline(sym, typed_args, ret_desc)
                    if line is None:
                        line = emit_lwjgl34_known_helper(cls, nm, sym, typed_args, ret_desc, is_stat)

                    if line is not None:
                        seen.add(sym)
                        emitted_lines.append(line)
                        generated_names.append(f"{cls.rsplit('.', 1)[-1]}.{nm}")
                    else:
                        unhandled_names.append(f"{cls}.{nm}{desc}")
        except Exception as e:
            print(f"[WARN] Could not inspect lwjgl-3.4.3.jar: {e}")

    for req_sym, req_code, req_label in (
        (
            "Java_org_lwjgl_system_MemoryUtil_ngetPageSize",
            "JNIEXPORT jint JNICALL Java_org_lwjgl_system_MemoryUtil_ngetPageSize(JNIEnv *env, jclass cls) { (void)env; (void)cls; return (jint)sysconf(_SC_PAGESIZE); }",
            "MemoryUtil.ngetPageSize",
        ),
        (
            "Java_org_lwjgl_system_MemoryUtil_ngetCacheLineSize",
            "JNIEXPORT jint JNICALL Java_org_lwjgl_system_MemoryUtil_ngetCacheLineSize(JNIEnv *env, jclass cls) { (void)env; (void)cls; return (jint)64; }",
            "MemoryUtil.ngetCacheLineSize",
        ),
    ):
        if req_sym not in seen:
            seen.add(req_sym)
            emitted_lines.append(req_code)
            generated_names.append(req_label)

    sdl_stubs = collect_sdl3_fallback_stubs()

    os.makedirs(os.path.dirname(GEN_LWJGL34_SHIM), exist_ok=True)
    with open(GEN_LWJGL34_SHIM, "w", encoding="utf-8") as f:
        f.write("\n".join(header_lines + emitted_lines + ["", "/* Auto-generated SDL3 fallback stubs */"] + sdl_stubs) + "\n")
    preview = ", ".join(generated_names[:25])
    if len(generated_names) > 25:
        preview += f", ... (+{len(generated_names) - 25} more)"
    print(f"[OK] Generated {GEN_LWJGL34_SHIM} ({len(emitted_lines)} JNI delta + {len(sdl_stubs)} SDL3 stubs: {preview})")
    if unhandled_names:
        print(f"[INFO] Unhandled LWJGL 3.4.3 symbols ({len(unhandled_names)}): {', '.join(unhandled_names[:25])}")


def build_hina_bootstrap_jar():
    java_src = """package com.hinalauncher;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;

public final class HinaBootstrap {
    public static void main(String[] args) throws Throwable {
        if (args == null || args.length == 0) {
            throw new IllegalArgumentException("HinaBootstrap: missing mainClass");
        }
        String absSo = System.getProperty("hina.pojavexec.path", "");
        boolean loaded = false;
        if (absSo != null && !absSo.isEmpty() && new File(absSo).exists()) {
            try {
                System.load(absSo);
                loaded = true;
            } catch (Throwable t) {
                System.err.println("[HINA-BOOT] System.load failed: " + t);
            }
        }
        if (!loaded) {
            try {
                System.loadLibrary("pojavexec");
                loaded = true;
            } catch (Throwable t) {
                System.err.println("[HINA-BOOT] System.loadLibrary(pojavexec) failed: " + t);
            }
        }
        System.out.println("[HINA-BOOT] LWJGL 3.4 shim bridge active=" + loaded);
        System.out.flush();
        String realMain = args[0];
        String[] realArgs = Arrays.copyOfRange(args, 1, args.length);
        Class<?> cls = Class.forName(realMain);
        Method m = cls.getMethod("main", String[].class);
        try {
            m.invoke(null, (Object) realArgs);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException() != null ? ite.getTargetException() : ite;
            cause.printStackTrace(System.err);
            throw cause;
        }
    }
}
"""
    with tempfile.TemporaryDirectory() as td:
        src_dir = os.path.join(td, "src", "com", "hinalauncher")
        out_dir = os.path.join(td, "classes")
        os.makedirs(src_dir, exist_ok=True)
        os.makedirs(out_dir, exist_ok=True)
        src_file = os.path.join(src_dir, "HinaBootstrap.java")
        with open(src_file, "w", encoding="utf-8") as f:
            f.write(java_src)
        subprocess.run(["javac", "--release", "8", "-d", out_dir, src_file], check=True)
        os.makedirs(os.path.dirname(BOOTSTRAP_JAR), exist_ok=True)
        subprocess.run(["jar", "cf", os.path.abspath(BOOTSTRAP_JAR), "-C", out_dir, "."], check=True)
        print(f"[OK] Built {BOOTSTRAP_JAR} ({os.path.getsize(BOOTSTRAP_JAR)} bytes)")


def fetch_jna_android():
    dst = os.path.join(JNI_DIR, "libjnidispatch.so")
    with tempfile.TemporaryDirectory() as td:
        aar_path = os.path.join(td, "jna-5.12.1.aar")
        try:
            print("[INFO] Downloading Android ARM64 JNA 5.12.1 (libjnidispatch.so)...")
            download(JNA_AAR_URL, aar_path)
            with zipfile.ZipFile(aar_path) as zf:
                target = None
                for info in zf.infolist():
                    if info.filename.endswith("arm64-v8a/libjnidispatch.so"):
                        target = info.filename
                        break
                if target:
                    with zf.open(target) as src, open(dst, "wb") as out:
                        shutil.copyfileobj(src, out)
                    if is_arm64_elf(dst):
                        print(f"[OK] Bundled Android ARM64 libjnidispatch.so ({os.path.getsize(dst) / 1024:.0f} KB)")
                        return True
                    os.remove(dst)
        except Exception as e:
            print(f"[WARN] Could not fetch jna-5.12.1.aar: {e}")
    return os.path.exists(dst) and is_arm64_elf(dst)


def save_verified_arm64_so(zf, member_name, target_dir, dst_name):
    os.makedirs(target_dir, exist_ok=True)
    dst = os.path.join(target_dir, dst_name)
    tmp = dst + ".tmp"
    with zf.open(member_name) as src, open(tmp, "wb") as out:
        shutil.copyfileobj(src, out)
    if is_arm64_elf(tmp):
        os.replace(tmp, dst)
        print(f"[OK] Bundled modern native {os.path.basename(target_dir)}/{dst_name} ({os.path.getsize(dst) / 1024:.0f} KB)")
        return True
    try:
        os.remove(tmp)
    except OSError:
        pass
    return False


def scan_archive_for_modern_libs(archive_path, want_mg, want_ft, want_sdl, want_lwjgl34):
    got_mg = not want_mg
    got_ft = not want_ft
    got_sdl = not want_sdl
    got_l34 = not want_lwjgl34
    try:
        with zipfile.ZipFile(archive_path) as zf:
            entries = sorted(
                zf.infolist(),
                key=lambda i: 0 if ("arm64-v8a" in i.filename.lower() or "aarch64" in i.filename.lower()) else 1,
            )

            has_34_hint = any(
                "3.4" in i.filename.lower() or "sdl" in os.path.basename(i.filename).lower()
                for i in entries
                if "lwjgl" in i.filename.lower() or "sdl3" in i.filename.lower()
            )

            lwjgl_arm64_members = []
            for info in entries:
                n = info.filename
                low_n = n.lower()
                if info.is_dir() or not low_n.endswith(".so"):
                    continue
                if any(bad in low_n for bad in ("x86", "armeabi", "arm32", "mips")):
                    continue
                base = os.path.basename(low_n)
                if not got_mg and "mobileglues" in base:
                    if save_verified_arm64_so(zf, n, JNI_DIR, "libmobileglues.so"):
                        got_mg = True
                elif not got_ft and base in ("libfreetype.so", "liblwjgl_freetype.so"):
                    if save_verified_arm64_so(zf, n, JNI_DIR, "libfreetype.so"):
                        got_ft = True
                elif not got_sdl and base == "libsdl3.so":
                    if save_verified_arm64_so(zf, n, JNI_DIR, "libSDL3.so"):
                        got_sdl = True

                if not got_l34 and base.startswith("liblwjgl"):
                    lwjgl_arm64_members.append((n, os.path.basename(n)))

            if not got_l34 and lwjgl_arm64_members:
                core_member = next((m for m, b in lwjgl_arm64_members if b.lower() == "liblwjgl.so"), None)
                is_modern_lwjgl = has_34_hint
                if core_member and not is_modern_lwjgl:
                    try:
                        data = zf.read(core_member)
                        if b"3.4." in data or b"ngetPageSize" in data or b"org/lwjgl/sdl" in data:
                            is_modern_lwjgl = True
                    except Exception:
                        pass
                if is_modern_lwjgl:
                    saved = 0
                    for m, b in lwjgl_arm64_members:
                        if save_verified_arm64_so(zf, m, LWJGL34_DIR, b):
                            saved += 1
                    if saved > 0:
                        got_l34 = True
    except Exception as e:
        print(f"[WARN] Could not inspect archive {os.path.basename(archive_path)}: {e}")
    return got_mg, got_ft, got_sdl, got_l34


def fetch_modern_extras():
    os.makedirs(JNI_DIR, exist_ok=True)
    has_mg = os.path.exists(os.path.join(JNI_DIR, "libmobileglues.so"))
    has_ft = (
        os.path.exists(os.path.join(JNI_DIR, "libfreetype.so"))
        or os.path.exists(os.path.join(JNI_DIR, "liblwjgl_freetype.so"))
    )
    has_sdl = os.path.exists(os.path.join(JNI_DIR, "libSDL3.so"))
    has_l34 = os.path.exists(os.path.join(LWJGL34_DIR, "liblwjgl.so"))

    if not (has_mg and has_ft and has_sdl and has_l34):
        for repo in MODERN_EXTRA_REPOS:
            if has_mg and has_ft and has_sdl and has_l34:
                break
            print(f"[INFO] Checking modern libs in {repo}...")
            try:
                rels = api_json(f"https://api.github.com/repos/{repo}/releases?per_page=5")
            except Exception as e:
                print(f"[WARN] {repo}: {e}")
                continue

            for rel in rels[:3]:
                if has_mg and has_ft and has_sdl and has_l34:
                    break
                cands = []
                for a in rel.get("assets", []):
                    name = a["name"].lower()
                    if any(b in name for b in ("x86", "armeabi", "arm32", "debug", "ios")):
                        continue
                    if name.endswith(".so") and "mobileglues" in name and not has_mg:
                        cands.append((0, a["name"], a["browser_download_url"], "so"))
                    elif name.endswith((".apk", ".zip")):
                        prio = 1 if ("arm64" in name or "aarch64" in name) else 2
                        cands.append((prio, a["name"], a["browser_download_url"], "zip"))
                cands.sort()

                for _, aname, url, kind in cands[:2]:
                    if has_mg and has_ft and has_sdl and has_l34:
                        break
                    with tempfile.TemporaryDirectory() as td:
                        dl_path = os.path.join(td, aname)
                        try:
                            print(f"[INFO] Fetching {aname} from {repo}...")
                            download(url, dl_path)
                            if kind == "so":
                                if is_arm64_elf(dl_path):
                                    dst = os.path.join(JNI_DIR, "libmobileglues.so")
                                    shutil.copyfile(dl_path, dst)
                                    has_mg = True
                                    print(f"[OK] Bundled libmobileglues.so ({os.path.getsize(dst) / 1024:.0f} KB)")
                            else:
                                g_mg, g_ft, g_sdl, g_l34 = scan_archive_for_modern_libs(
                                    dl_path,
                                    want_mg=not has_mg,
                                    want_ft=not has_ft,
                                    want_sdl=not has_sdl,
                                    want_lwjgl34=not has_l34,
                                )
                                has_mg = has_mg or g_mg
                                has_ft = has_ft or g_ft
                                has_sdl = has_sdl or g_sdl
                                has_l34 = has_l34 or g_l34
                        except Exception as e:
                            print(f"[WARN] Failed {aname}: {e}")

    final_sos = sorted(f for f in os.listdir(JNI_DIR) if f.endswith(".so"))
    print(f"[INFO] Final arm64-v8a libs ({len(final_sos)}): {', '.join(final_sos)}")
    if os.path.isdir(LWJGL34_DIR):
        l34_sos = sorted(f for f in os.listdir(LWJGL34_DIR) if f.endswith(".so"))
        print(f"[INFO] Final assets/lwjgl34 libs ({len(l34_sos)}): {', '.join(l34_sos)}")
    if not has_mg:
        print("[WARN] libmobileglues.so was not found; falling back to GL4ES only.")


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
    fetch_jna_android()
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
                            if any(b in folder.lower() for b in ("17", "21", "25", "jre-new", "jre_new")):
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
            fetch_modern_extras()
            generate_lwjgl34_shim_c()
            build_hina_bootstrap_jar()
            return
    print("[ERROR] Could not bundle JRE8 + GL4ES + LWJGL!")
    sys.exit(1)


if __name__ == "__main__":
    main()

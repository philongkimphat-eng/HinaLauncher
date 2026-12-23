import glob
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.error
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
MAVEN_LWJGL_OPENGL_URL = "https://repo1.maven.org/maven2/org/lwjgl/lwjgl-opengl/{ver}/lwjgl-opengl-{ver}.jar"
MAVEN_OPENGL_CANDIDATES = ["3.3.3", "3.3.4", "3.3.2", "3.3.5", "3.3.6", "3.3.1", "3.3.0"]
MAVEN_OPENGL_AUDIT_ONLY = ["3.4.0", "3.4.1"]
TOKEN = os.environ.get("GITHUB_TOKEN", "")
APK_REPOS = [
    "PojavLauncherTeam/PojavLauncher",
    "FCL-Team/FoldCraftLauncher",
    "MovTery/ZalithLauncher2",
]
LWJGL_ALIGN_REPOS = [
    "MojoLauncher/MojoLauncher",
    "FCL-Team/FoldCraftLauncher",
    "MovTery/ZalithLauncher2",
]
MODERN_EXTRA_REPOS = [
    "MobileGL-Dev/MobileGlues-release",
    "MovTery/ZalithLauncher2",
    "MojoLauncher/MojoLauncher",
    "MovTery/ZalithLauncher2",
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
GL_CAP_CHECKS = [
    (("GL30C_glBindFramebuffer", "GL30_glBindFramebuffer"), "glBindFramebuffer"),
    (("GL30C_nglGenFramebuffers", "GL30_nglGenFramebuffers"), "glGenFramebuffers"),
    (("EXTFramebufferObject_glBindFramebufferEXT",), "glBindFramebufferEXT"),
    (("EXTFramebufferObject_nglDeleteFramebuffersEXT",), "glDeleteFramebuffersEXT"),
    (("EXTFramebufferObject_nglGenFramebuffersEXT",), "glGenFramebuffersEXT"),
    (("EXTFramebufferObject_glCheckFramebufferStatusEXT",), "glCheckFramebufferStatusEXT"),
    (("EXTFramebufferObject_glFramebufferTexture1DEXT",), "glFramebufferTexture1DEXT"),
    (("EXTFramebufferObject_glFramebufferTexture2DEXT",), "glFramebufferTexture2DEXT"),
    (("EXTFramebufferObject_glFramebufferTexture3DEXT",), "glFramebufferTexture3DEXT"),
    (("EXTFramebufferObject_glFramebufferRenderbufferEXT",), "glFramebufferRenderbufferEXT"),
]
CORE_SYS_CLASSES = (
    "org.lwjgl.system.MemoryUtil",
    "org.lwjgl.system.MemoryAccessJNI",
    "org.lwjgl.system.ThreadLocalUtil",
    "org.lwjgl.system.Library",
    "org.lwjgl.system.SharedLibraryUtil",
)
OBJECT_METHODS = {"clone", "toString", "hashCode", "equals", "getClass", "notify", "notifyAll", "wait"}


MAVEN_CACHE_DIR = os.environ.get("HINA_MAVEN_CACHE", ".cache/hina-maven")
MAVEN_MIRRORS = [
    m.strip().rstrip("/")
    for m in os.environ.get("MAVEN_MIRRORS", "").split(",")
    if m.strip()
]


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


def download(url, dst, retries=3):
    cache_path = None
    urls = [url]
    if "/maven2/" in url:
        rel = url.split("/maven2/", 1)[1]
        cache_path = os.path.join(MAVEN_CACHE_DIR, *rel.split("/"))
        if os.path.isfile(cache_path) and os.path.getsize(cache_path) > 0:
            shutil.copyfile(cache_path, dst)
            print(f"[CACHE] {rel}")
            return
        for mirror in MAVEN_MIRRORS:
            cand = f"{mirror}/{rel}"
            if cand not in urls:
                urls.append(cand)

    last_err = None
    tmp = dst + ".tmp"
    for cur_url in urls:
        for attempt in range(retries):
            try:
                with urllib.request.urlopen(http_req(cur_url), timeout=120) as r, open(tmp, "wb") as f:
                    shutil.copyfileobj(r, f)
                os.replace(tmp, dst)
                if cache_path:
                    os.makedirs(os.path.dirname(cache_path), exist_ok=True)
                    shutil.copyfile(dst, cache_path)
                return
            except urllib.error.HTTPError as e:
                last_err = e
                if os.path.exists(tmp):
                    os.remove(tmp)
                if e.code in (429, 500, 502, 503, 504) and attempt < retries - 1:
                    ra = e.headers.get("Retry-After", "") if e.headers else ""
                    wait = min(int(ra), 20) if ra.isdigit() else min(2 ** (attempt + 1), 15)
                    print(f"[WARN] HTTP {e.code} for {cur_url}, retrying in {wait}s...")
                    time.sleep(wait)
                    continue
                break
            except (urllib.error.URLError, TimeoutError, OSError) as e:
                last_err = e
                if os.path.exists(tmp):
                    os.remove(tmp)
                if attempt < retries - 1:
                    wait = min(2 ** (attempt + 1), 12)
                    print(f"[WARN] {e} for {cur_url}, retrying in {wait}s...")
                    time.sleep(wait)
                    continue
                break
    raise last_err


def is_arm64_elf(path):
    try:
        with open(path, "rb") as f:
            h = f.read(20)
        return len(h) == 20 and h[:4] == b"\x7fELF" and h[4] == 2 and int.from_bytes(h[18:20], "little") == 183
    except OSError:
        return False


def file_sha1(path):
    h = hashlib.sha1()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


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
    unwired_jni = []
    unwired_c = []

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
                else:
                    unwired_jni.append(f"{nm}{desc}")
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
            unwired_c.append(sym)
            rv = 0 if ("close" in low or "error" in low or "getkey" in low or "getmousebutton" in low or "iconify" in low) else 1
            lines.append(f'__attribute__((visibility("default"))) intptr_t {sym}(void) {{ return {rv}; }}')

    os.makedirs(os.path.dirname(GEN_BRIDGE), exist_ok=True)
    with open(GEN_BRIDGE, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print(f"[OK] Generated {GEN_BRIDGE} ({len(seen_jni)} JNI, {len(extra_syms)} C, wired={wired})")
    print(f"[INFO] Unwired JNI ({len(unwired_jni)}): {unwired_jni}")
    print(f"[INFO] Unwired C ({len(unwired_c)}): {unwired_c}")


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


def read_jar_arm64_sha1s(jar_path):
    out = {}
    try:
        with zipfile.ZipFile(jar_path) as zf:
            for n in zf.namelist():
                nl = n.lower()
                if nl.endswith(".sha1") and "linux" in nl and "arm64" in nl:
                    base = os.path.basename(n)[:-5].lower()
                    if base.startswith("liblwjgl"):
                        out[base] = zf.read(n).decode("utf-8", errors="replace").strip().lower()
    except Exception:
        pass
    return out


def get_jar_lwjgl_version(jar_path):
    try:
        res = subprocess.run(
            ["javap", "-constants", "-p", "-cp", jar_path, "org.lwjgl.Version"],
            capture_output=True, text=True,
        )
        if res.returncode != 0:
            return None
        maj = re.search(r"VERSION_MAJOR\s*=\s*(\d+)", res.stdout)
        minv = re.search(r"VERSION_MINOR\s*=\s*(\d+)", res.stdout)
        rev = re.search(r"VERSION_REVISION\s*=\s*(\d+)", res.stdout)
        if maj and minv:
            return (int(maj.group(1)), int(minv.group(1)), int(rev.group(1)) if rev else 0)
    except Exception:
        pass
    return None


def jar_has_entry(jar_path, entry_path):
    try:
        with zipfile.ZipFile(jar_path) as zf:
            return entry_path in zf.namelist()
    except Exception:
        return False


def jar_has_pojav_glfw(jar_path):
    try:
        with zipfile.ZipFile(jar_path) as zf:
            names = zf.namelist()
        return (
            "org/lwjgl/glfw/GLFW.class" in names
            and "org/lwjgl/opengl/GLCapabilities.class" in names
            and any("callbackbridge" in n.lower() and n.endswith(".class") for n in names)
        )
    except Exception:
        return False


def get_all_jar_glcap_offsets(jar_path):
    offsets = {}
    total_fields = 0
    try:
        res = subprocess.run(
            ["javap", "-c", "-p", "-cp", jar_path, "org.lwjgl.opengl.GLCapabilities"],
            capture_output=True, text=True,
        )
        if res.returncode != 0:
            return offsets, 0
        lines = res.stdout.splitlines()
        fields = []
        for ln in lines:
            m = re.match(r"^\s+(?:public\s+)?final long ([^;\s]+);", ln)
            if m:
                fields.append(m.group(1))
        total_fields = len(fields)
        for i, ln in enumerate(lines):
            pm = re.search(r"putfield\s+#\d+\s+//\s+Field\s+([A-Za-z0-9_$]+):J", ln)
            if not pm:
                continue
            fname = pm.group(1)
            if i >= 2 and "PointerBuffer.get:(I)J" in lines[i - 1]:
                im = re.search(
                    r"\b(?:sipush|bipush)\s+(\d+)|\biconst_([0-5])\b|\bldc(?:_w)?\s+#\d+\s+//\s+int\s+(\d+)",
                    lines[i - 2],
                )
                if im:
                    idx = int(im.group(1) or im.group(2) or im.group(3))
                    offsets[fname] = idx * 8
        for idx, fname in enumerate(fields):
            if fname not in offsets:
                offsets[fname] = idx * 8
    except Exception:
        pass
    return offsets, total_fields


def get_required_core_jni_syms(jar_path):
    syms = set()
    try:
        with zipfile.ZipFile(jar_path) as zf:
            names = set(zf.namelist())
        present = [c for c in CORE_SYS_CLASSES if c.replace(".", "/") + ".class" in names]
        for cls in present:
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
                    methods.append((m.group(1), desc))
            counts = {}
            for nm, _ in methods:
                counts[nm] = counts.get(nm, 0) + 1
            cls_jni = jni_escape(cls.replace(".", "/"))
            for nm, desc in methods:
                arg_desc = desc[1:].split(")", 1)[0]
                sym = f"Java_{cls_jni}_{jni_escape(nm)}"
                if counts[nm] > 1:
                    sym += f"__{jni_escape(arg_desc)}"
                syms.add(sym)
    except Exception:
        pass
    return syms


def fmt_off(val):
    return f"0x{val:x}" if val is not None else "?"


def replace_jni_lwjgl_sos(so_dir_path):
    for fn in os.listdir(JNI_DIR):
        if fn.lower().startswith("liblwjgl") and fn.lower().endswith(".so"):
            os.remove(os.path.join(JNI_DIR, fn))
    copied = []
    for fn in sorted(os.listdir(so_dir_path)):
        low = fn.lower()
        if not (low.startswith("liblwjgl") and low.endswith(".so")):
            continue
        if low in ("liblwjgl_vma.so", "liblwjgl_spng.so"):
            continue
        src = os.path.join(so_dir_path, fn)
        dst = os.path.join(JNI_DIR, fn)
        if is_arm64_elf(src):
            shutil.copyfile(src, dst)
            copied.append(fn)
    return copied


import tarfile

MAVEN_OPENGL_33_VERS = ("3.3.3", "3.3.4", "3.3.2", "3.3.5", "3.3.6", "3.3.1", "3.3.0")
MAVEN_OPENGL_AUDIT_ONLY = ("3.4.0", "3.4.1")
OBJ_METHODS = {
    ("<init>", "()V"), ("getClass", "()Ljava/lang/Class;"), ("hashCode", "()I"),
    ("equals", "(Ljava/lang/Object;)Z"), ("toString", "()Ljava/lang/String;"),
    ("notify", "()V"), ("notifyAll", "()V"), ("wait", "()V"),
    ("wait", "(J)V"), ("wait", "(JI)V"),
}


def decode_aarch64_cap_offset(fn_bytes):
    n = len(fn_bytes) // 4
    if n < 3:
        return None
    words = struct.unpack(f"<{n}I", fn_bytes[:n * 4])
    cap_reg = None
    loaded = {}
    for w in words:
        if (w & 0xffc00000) == 0xf9400000:
            rt, rn = w & 0x1f, (w >> 5) & 0x1f
            imm_bytes = ((w >> 10) & 0xfff) * 8
            if imm_bytes == 0x18 and cap_reg is None:
                cap_reg = rt
                loaded.pop(rt, None)
            elif (cap_reg is None or rn == cap_reg) and imm_bytes >= 0x20:
                loaded[rt] = imm_bytes
            else:
                loaded.pop(rt, None)
        if (w & 0xfffffc1f) in (0xd61f0000, 0xd63f0000):
            br_reg = (w >> 5) & 0x1f
            if br_reg in loaded:
                return loaded[br_reg]
    return None


def get_all_jar_glcap_offsets(jar_path):
    offsets, max_slot = {}, -1
    try:
        res = subprocess.run(
            ["javap", "-c", "-p", "-cp", jar_path, "org.lwjgl.opengl.GLCapabilities"],
            capture_output=True, text=True,
        )
        if res.returncode != 0:
            return offsets, max_slot
        lines = res.stdout.splitlines()
        idx_pat = re.compile(
            r"\b(?:sipush|bipush)\s+(\d+)|\biconst_([0-5])\b|\bldc(?:_w)?\s+#\d+\s+//\s+int\s+(\d+)"
        )
        for i, ln in enumerate(lines):
            pm = re.search(r"putfield\s+#\d+\s+//\s+Field\s+([A-Za-z0-9_$]+):J", ln)
            if not pm:
                continue
            fname = pm.group(1)
            for back in (1, 2):
                if i - back >= 1 and "PointerBuffer.get:(I)J" in lines[i - back]:
                    for pb in (1, 2):
                        if i - back - pb >= 0:
                            im = idx_pat.search(lines[i - back - pb])
                            if im:
                                slot = int(im.group(1) or im.group(2) or im.group(3))
                                offsets[fname] = slot * 8
                                if slot > max_slot:
                                    max_slot = slot
                                break
                    break
    except Exception:
        pass
    return offsets, max_slot


def get_all_so_glcap_offsets(so_path):
    fn_offsets, gl_syms = [], set()
    try:
        sec_res = subprocess.run(["readelf", "-S", "--wide", so_path], capture_output=True, text=True)
        sym_res = subprocess.run(["readelf", "-Ws", "--wide", so_path], capture_output=True, text=True)
        if sec_res.returncode != 0 or sym_res.returncode != 0:
            return fn_offsets, gl_syms
        sections = []
        sec_pat = re.compile(r"^\s*\[\s*\d+\]\s+\S+\s+(\S+)\s+([0-9a-fA-F]+)\s+([0-9a-fA-F]+)\s+([0-9a-fA-F]+)")
        for ln in sec_res.stdout.splitlines():
            m = sec_pat.match(ln)
            if m and m.group(1) == "PROGBITS":
                va, off, sz = int(m.group(2), 16), int(m.group(3), 16), int(m.group(4), 16)
                if sz > 0:
                    sections.append((va, off, sz))
        with open(so_path, "rb") as f:
            elf_data = f.read()

        def vaddr_to_foff(va_q):
            for va, off, sz in sections:
                if va <= va_q < va + sz:
                    return off + (va_q - va)
            return None

        for ln in sym_res.stdout.splitlines():
            parts = ln.split()
            if len(parts) < 8 or parts[6] == "UND" or not parts[7].startswith("Java_org_lwjgl_opengl_"):
                continue
            sym_name = parts[7].split("@", 1)[0]
            gl_syms.add(sym_name)
            base = sym_name.split("__", 1)[0]
            method = base.rsplit("_", 1)[-1]
            if not (method.startswith("gl") or method.startswith("ngl")):
                continue
            vaddr = int(parts[1], 16)
            sym_sz = int(parts[2], 0) if parts[2].isdigit() or parts[2].startswith("0x") else 0
            foff = vaddr_to_foff(vaddr)
            if foff is not None and foff + 12 <= len(elf_data):
                cap_off = decode_aarch64_cap_offset(elf_data[foff:foff + min(max(sym_sz, 24), 128)])
                if cap_off is not None:
                    fn_offsets.append((sym_name, method, cap_off))
    except Exception:
        pass
    return fn_offsets, gl_syms


def evaluate_glcap_full(jar_offsets, max_jar_slot, so_fn_offsets):
    matched, mismatched, anchors = 0, [], {}
    max_so_slot = -1
    for sym_name, method, so_off in so_fn_offsets:
        field = method if method in jar_offsets else (method[1:] if method.startswith("ngl") and method[1:] in jar_offsets else None)
        if not field:
            continue
        jar_off = jar_offsets[field]
        max_so_slot = max(max_so_slot, so_off // 8)
        if field in ("glBindFramebuffer", "glBindFramebufferEXT", "glGenFramebuffersEXT"):
            anchors[field] = (jar_off, so_off)
        if jar_off == so_off:
            matched += 1
        else:
            mismatched.append((field, jar_off, so_off))
    anchor_ok = all(
        k in anchors and anchors[k][0] == anchors[k][1]
        for k in ("glBindFramebuffer", "glBindFramebufferEXT", "glGenFramebuffersEXT")
    )
    ok = matched >= 500 and not mismatched and anchor_ok and max_jar_slot >= max_so_slot
    return {
        "ok": ok, "matched": matched, "mismatched": mismatched,
        "anchors": anchors, "max_jar_slot": max_jar_slot, "max_so_slot": max_so_slot,
    }


def fmt_full_summary(ev):
    a = ev["anchors"]
    first = ", ".join(f"{f}:{fmt_off(j)}/{fmt_off(s)}" for f, j, s in ev["mismatched"][:4])
    extra = f" first_mis=[{first}]" if first else ""
    def _p(k): return f"{fmt_off(a[k][0])}/{fmt_off(a[k][1])}" if k in a else "?"
    return (
        f"match={ev['matched']} mis={len(ev['mismatched'])} "
        f"slots={ev['max_so_slot']}/{ev['max_jar_slot']} "
        f"bind={_p('glBindFramebuffer')} bindEXT={_p('glBindFramebufferEXT')} "
        f"genEXT={_p('glGenFramebuffersEXT')}{extra}"
    )


def parse_class_members(data):
    try:
        if len(data) < 10 or data[:4] != b"\xca\xfe\xba\xbe":
            return None
        major = struct.unpack_from(">H", data, 6)[0]
        cp_count = struct.unpack_from(">H", data, 8)[0]
        pos, i, cp = 10, 1, {}
        while i < cp_count:
            tag = data[pos]; pos += 1
            if tag == 1:
                ln = struct.unpack_from(">H", data, pos)[0]; pos += 2
                cp[i] = ("u", data[pos:pos + ln].decode("utf-8", "replace")); pos += ln
            elif tag in (3, 4):
                pos += 4
            elif tag in (5, 6):
                pos += 8; i += 2; continue
            elif tag in (7, 8, 16, 19, 20):
                cp[i] = (tag, struct.unpack_from(">H", data, pos)[0]); pos += 2
            elif tag in (9, 10, 11):
                cp[i] = (tag, *struct.unpack_from(">HH", data, pos)); pos += 4
            elif tag == 12:
                cp[i] = (12, *struct.unpack_from(">HH", data, pos)); pos += 4
            elif tag == 15:
                pos += 3
            elif tag in (17, 18):
                pos += 4
            else:
                return None
            i += 1
        def u(idx): return cp[idx][1] if idx in cp and cp[idx][0] == "u" else ""
        def cname(idx): return u(cp[idx][1]) if idx in cp and cp[idx][0] == 7 else ""
        _, this_i, super_i = struct.unpack_from(">HHH", data, pos); pos += 6
        if_cnt = struct.unpack_from(">H", data, pos)[0]; pos += 2
        ifaces = [cname(struct.unpack_from(">H", data, pos + 2 * k)[0]) for k in range(if_cnt)]
        pos += 2 * if_cnt
        fields, methods, natives = set(), set(), set()
        for is_m in (False, True):
            cnt = struct.unpack_from(">H", data, pos)[0]; pos += 2
            for _ in range(cnt):
                af, ni, di, ac = struct.unpack_from(">HHHH", data, pos); pos += 8
                item = (u(ni), u(di))
                if is_m:
                    methods.add(item)
                    if af & 0x0100:
                        natives.add(item)
                else:
                    fields.add(item)
                for _ in range(ac):
                    pos += 6 + struct.unpack_from(">I", data, pos + 2)[0]
        cls_refs, mem_refs = set(), []
        for entry in cp.values():
            if entry[0] == 7:
                cn = u(entry[1])
                if cn and not cn.startswith("["):
                    cls_refs.add(cn)
            elif entry[0] in (9, 10, 11):
                owner = cname(entry[1])
                if owner and not owner.startswith("[") and entry[2] in cp:
                    _, ni, di = cp[entry[2]]
                    mem_refs.append((entry[0], owner, u(ni), u(di)))
        return {
            "major": major, "this": cname(this_i), "super": cname(super_i),
            "ifaces": ifaces, "fields": fields, "methods": methods,
            "natives": natives, "cls_refs": cls_refs, "mem_refs": mem_refs,
        }
    except Exception:
        return None


def verify_opengl_patch_links(jar_path, so_gl_syms, replaced_set=None):
    parsed, bad_ver = {}, []
    with zipfile.ZipFile(jar_path) as zf:
        for n in zf.namelist():
            if n.startswith("org/lwjgl/") and n.endswith(".class"):
                info = parse_class_members(zf.read(n))
                if info is None:
                    return False, f"parse_fail={n}", set(), 0, 0
                cls = n[:-6]
                parsed[cls] = info
                check_ver = (cls in replaced_set) if replaced_set is not None else cls.startswith("org/lwjgl/opengl/")
                if check_ver and info["major"] > 52:
                    bad_ver.append((cls, info["major"]))
    if bad_ver:
        return False, f"java_ver>{52}:{bad_ver[0]}", set(), 0, 0

    def is_mod(c):
        return (c in replaced_set) if replaced_set is not None else c.startswith("org/lwjgl/opengl/")

    def has_member(owner, tag, name, desc, seen=None):
        if seen is None:
            seen = set()
        if owner in seen:
            return False
        seen.add(owner)
        if not owner.startswith("org/lwjgl/"):
            return (name, desc) in OBJ_METHODS if owner == "java/lang/Object" else True
        info = parsed.get(owner)
        if not info:
            return False
        if (name, desc) in (info["fields"] if tag == 9 else info["methods"]):
            return True
        if info["super"] and has_member(info["super"], tag, name, desc, seen):
            return True
        return any(has_member(ifc, tag, name, desc, seen) for ifc in info["ifaces"])

    miss_links, miss_cls, miss_nat = [], [], set()
    for cls, info in parsed.items():
        if replaced_set is None or replaced_set:
            for cr in info["cls_refs"]:
                if cr.startswith("org/lwjgl/") and (is_mod(cr) != is_mod(cls)) and cr not in parsed:
                    miss_cls.append(f"{cls}->{cr}")
            for tag, owner, nm, desc in info["mem_refs"]:
                if owner.startswith("org/lwjgl/") and (is_mod(owner) != is_mod(cls)):
                    if not has_member(owner, tag, nm, desc):
                        miss_links.append(f"{owner}.{nm}{desc}")
        if cls.startswith("org/lwjgl/opengl/") and info["natives"]:
            counts = {}
            for nm, _ in info["natives"]:
                counts[nm] = counts.get(nm, 0) + 1
            cls_jni = jni_escape(cls)
            for nm, desc in info["natives"]:
                arg_desc = desc[1:].split(")", 1)[0]
                sym_short = f"Java_{cls_jni}_{jni_escape(nm)}"
                sym_long = f"{sym_short}__{jni_escape(arg_desc)}"
                sym = sym_long if counts[nm] > 1 else sym_short
                if sym not in so_gl_syms and sym_long not in so_gl_syms:
                    miss_nat.add(sym)

    ok = not miss_cls and not miss_links
    parts = []
    if miss_cls:
        parts.append(f"missCls={len(miss_cls)}({miss_cls[0]})")
    if miss_links:
        parts.append(f"missRef={len(miss_links)}({miss_links[0]})")
    msg = "links_ok" if ok else " ".join(parts)
    return ok, msg, miss_nat, len(miss_cls), len(miss_links)


def patch_jar_opengl_classes(src_jar, overlay_jar, dst_jar, only_glcap=False):
    written, replaced_set = set(), set()
    with zipfile.ZipFile(src_jar) as zs, zipfile.ZipFile(overlay_jar) as zm, zipfile.ZipFile(dst_jar, "w", zipfile.ZIP_DEFLATED) as zd:
        if only_glcap:
            replace_tops = {"org/lwjgl/opengl/GLCapabilities"}
        else:
            replace_tops = {
                n[:-6].split("$", 1)[0]
                for n in zm.namelist()
                if n.startswith("org/lwjgl/opengl/") and n.endswith(".class")
            }
        for info in zs.infolist():
            n = info.filename
            nl = n.lower()
            if n.startswith("org/lwjgl/opengl/") and nl.endswith(".class"):
                if n[:-6].split("$", 1)[0] in replace_tops:
                    continue
            if nl.startswith("meta-inf/") and nl.endswith((".sf", ".rsa", ".dsa")):
                continue
            if n not in written:
                zd.writestr(info, zs.read(n))
                written.add(n)
        for info in zm.infolist():
            n = info.filename
            if n.startswith("org/lwjgl/opengl/") and n.endswith(".class"):
                if n[:-6].split("$", 1)[0] in replace_tops and n not in written:
                    zd.writestr(n, zm.read(n))
                    written.add(n)
                    replaced_set.add(n[:-6])
    return replaced_set


def collect_apk_lwjgl(apk_path, work, tag):
    base_dir = os.path.join(work, tag)
    jars_dir = os.path.join(base_dir, "jars")
    os.makedirs(jars_dir, exist_ok=True)
    so_groups = {}
    jar_files = []
    hints = []
    valid_sos = []
    with zipfile.ZipFile(apk_path) as zf:
        for idx, info in enumerate(zf.infolist()):
            if info.is_dir():
                continue
            n = info.filename
            low = n.lower()
            base = os.path.basename(n)
            base_low = base.lower()
            if any(b in low for b in ("x86", "armeabi", "arm32", "mips")):
                continue
            if base_low.startswith("liblwjgl") and base_low.endswith(".so"):
                dk = os.path.dirname(n) or "."
                so_groups.setdefault(dk, []).append((n, base))
            elif "lwjgl" in low and base_low.endswith(".jar"):
                out_jar = os.path.join(jars_dir, f"{idx}_{base}")
                with zf.open(n) as src, open(out_jar, "wb") as dst:
                    shutil.copyfileobj(src, dst)
                jar_files.append((n, out_jar))
            elif ("lwjgl" in low or base_low.endswith((".zip", ".tar.xz"))) and len(hints) < 12:
                hints.append(n)
        for dk, items in sorted(so_groups.items()):
            safe = re.sub(r"[^A-Za-z0-9_.-]+", "_", dk)
            dpath = os.path.join(base_dir, "so_" + safe)
            os.makedirs(dpath, exist_ok=True)
            for member, base in items:
                out_so = os.path.join(dpath, base)
                with zf.open(member) as src, open(out_so, "wb") as dst:
                    shutil.copyfileobj(src, dst)
            cp = os.path.join(dpath, "liblwjgl.so")
            gp = os.path.join(dpath, "liblwjgl_opengl.so")
            if os.path.exists(cp) and os.path.exists(gp) and is_arm64_elf(cp) and is_arm64_elf(gp):
                valid_sos.append((dk, dpath, cp, gp))
    return valid_sos, jar_files, hints


def ensure_aligned_lwjgl3():
    cur_jar = os.path.join(LWJGL_DIR, "lwjgl-glfw-classes.jar")
    cur_core = os.path.join(JNI_DIR, "liblwjgl.so")
    cur_gl = os.path.join(JNI_DIR, "liblwjgl_opengl.so")
    if not (os.path.exists(cur_jar) and os.path.exists(cur_core) and os.path.exists(cur_gl)):
        print("[ERROR] Missing LWJGL3 files before alignment check.")
        sys.exit(1)

    cur_ver = get_jar_lwjgl_version(cur_jar)
    cur_jar_all, cur_max_slot = get_all_jar_glcap_offsets(cur_jar)
    cur_so_fn, cur_gl_syms = get_all_so_glcap_offsets(cur_gl)
    cur_ev = evaluate_glcap_full(cur_jar_all, cur_max_slot, cur_so_fn)
    cur_core_syms = list_defined_jni_symbols(cur_core)
    cur_exported_sys = get_required_core_jni_syms(cur_jar) & cur_core_syms
    print(f"[CHECK] Current Pojav pair v{cur_ver}: {fmt_full_summary(cur_ev)}")
    if cur_ev["ok"]:
        print("[OK] Bundled LWJGL3 jar and native .so GLCapabilities offsets match (full table).")
        return

    print("[WARN] Pojav LWJGL3 pair misaligned! Running PASS1/PASS2 (Android APKs) and PASS3 (LWJGLX-safe opengl patch)...")
    so_cands = []
    extra_33_jars = []
    seen_extra_sha = set()
    seen_so_sha = {(file_sha1(cur_core), file_sha1(cur_gl))}
    audit_rows = []

    with tempfile.TemporaryDirectory() as work:
        cand_idx = 0
        for repo in LWJGL_ALIGN_REPOS:
            print(f"[INFO] Scanning {repo}...")
            try:
                rels = api_json(f"https://api.github.com/repos/{repo}/releases?per_page=5")
            except Exception as e:
                print(f"[WARN] {repo}: {e}")
                continue
            if not rels:
                print(f"[INFO] {repo}: 0 releases returned")
            for rel in rels[:3]:
                apks = []
                for a in rel.get("assets", []):
                    name = a["name"].lower()
                    if any(b in name for b in ("x86", "armeabi", "arm32", "debug", "ios")):
                        continue
                    if name.endswith(".apk"):
                        apks.append((0 if ("arm64" in name or "aarch64" in name) else 1, a["name"], a["browser_download_url"]))
                apks.sort()
                if not apks:
                    print(f"[INFO] {repo}/{rel.get('tag_name', '?')}: 0 matching ARM64/universal .apk assets")
                for _, aname, url in apks[:2]:
                    apk_path = os.path.join(work, f"dl_{cand_idx}.apk")
                    cand_idx += 1
                    try:
                        print(f"[INFO] Downloading {aname} from {repo}...")
                        download(url, apk_path)
                        valid_sos, jar_files, hints = collect_apk_lwjgl(apk_path, work, f"c{cand_idx}")
                    except Exception as e:
                        print(f"[WARN] Failed {aname}: {e}")
                        continue
                    if not valid_sos:
                        print(f"[INFO]   {aname}: 0 liblwjgl*.so groups, {len(jar_files)} lwjgl jars, hints={hints[:6]}")
                        continue
                    for dk, dpath, cp, gp in valid_sos:
                        label = f"{repo}/{aname}:{dk}"
                        so_fn, gl_syms = get_all_so_glcap_offsets(gp)
                        ev = evaluate_glcap_full(cur_jar_all, cur_max_slot, so_fn)
                        sys_miss = sorted(s for s in cur_exported_sys if s not in list_defined_jni_symbols(cp))
                        audit_rows.append(f"  PASS1 {label} | sysMiss={len(sys_miss)} | {fmt_full_summary(ev)}")
                        if ev["ok"] and not sys_miss:
                            copied = replace_jni_lwjgl_sos(dpath)
                            print(f"[OK] PASS1 FULL-TABLE ALIGNED from {label}! Replaced: {', '.join(copied)}")
                            return
                        sha_pair = (file_sha1(cp), file_sha1(gp))
                        if sha_pair not in seen_so_sha:
                            seen_so_sha.add(sha_pair)
                            so_cands.append((label, dpath, cp, gp, len(sys_miss), so_fn, gl_syms))
                    for jm, jp in jar_files:
                        jv = get_jar_lwjgl_version(jp)
                        if "merged-modules" in jm.lower():
                            has_glcap = jar_has_entry(jp, "org/lwjgl/opengl/GLCapabilities.class")
                            audit_rows.append(
                                f"  INFO  extra jar candidate: {aname}:{jm} ver={jv} hasGLCap={has_glcap}"
                            )
                            if has_glcap and ((jv and jv[:2] == (3, 3)) or (jv is None and "/3.3." in jm.replace("\\", "/"))):
                                jsha = file_sha1(jp)
                                if jsha not in seen_extra_sha:
                                    seen_extra_sha.add(jsha)
                                    extra_33_jars.append((f"apk:{repo}/{aname}:{jm}", jp))
                        if not jv or jv[:2] != (3, 3):
                            continue
                        if not jar_has_pojav_glfw(jp):
                            continue
                        j_off, j_max = get_all_jar_glcap_offsets(jp)
                        j_sys = get_required_core_jni_syms(jp) & cur_core_syms
                        for dk, dpath, cp, gp in valid_sos:
                            so_fn, _ = get_all_so_glcap_offsets(gp)
                            ev = evaluate_glcap_full(j_off, j_max, so_fn)
                            sys_miss = len([s for s in j_sys if s not in list_defined_jni_symbols(cp)])
                            audit_rows.append(f"  PASS2 {repo}/{aname}:{dk} + {jm} (v{jv}) | sysMiss={sys_miss} | {fmt_full_summary(ev)}")
                            if ev["ok"] and sys_miss == 0:
                                for fn in os.listdir(LWJGL_DIR):
                                    if fn.lower().endswith(".jar"):
                                        os.remove(os.path.join(LWJGL_DIR, fn))
                                shutil.copyfile(jp, cur_jar)
                                copied = replace_jni_lwjgl_sos(dpath)
                                generate_bridge_c([cur_jar])
                                print(f"[OK] PASS2 ALIGNED 3.3.x PAIR v{jv} from {repo}/{aname}:{dk} + {jm}! Replaced jar +: {', '.join(copied)}")
                                return
                    if jar_files:
                        audit_rows.append(f"  INFO  {aname} lwjgl jars: {', '.join(n for n, _ in jar_files[:6])}")

        # Diagnostic baseline for Pojav jar + liblwjgl_opengl.so
        _, _, cur_base_miss, _, _ = verify_opengl_patch_links(cur_jar, cur_gl_syms, set())
        with open(cur_gl, "rb") as f:
            gl_raw = f.read()
        amd_so = sorted(s for s in cur_gl_syms if "AMDDebugOutput" in s)[:2]
        with zipfile.ZipFile(cur_jar) as zc:
            has_amd_cls = "org/lwjgl/opengl/AMDDebugOutput.class" in zc.namelist()
        gl_jp = subprocess.run(["javap", "-c", "-p", "-cp", cur_jar, "org.lwjgl.opengl.GL"], capture_output=True, text=True)
        gl_has_2222 = bool(re.search(r"\b(?:sipush|bipush|int)\s+2222\b", gl_jp.stdout)) if gl_jp.returncode == 0 else True
        print(
            f"[DIAG] Pojav liblwjgl_opengl.so: glSyms={len(cur_gl_syms)} regNat={b'RegisterNatives' in gl_raw} "
            f"javaCrit={b'JavaCritical_' in gl_raw} amdSo={amd_so} hasAmdCls={has_amd_cls} "
            f"baseMissNat={len(cur_base_miss)}({sorted(cur_base_miss)[:2]}) glHas2222={gl_has_2222}"
        )

        # PASS3: LWJGLX-preserving pure-Java org/lwjgl/opengl patch (NEVER copy Maven .so!)
        targets = [("Pojav-current", None, cur_core, cur_gl, 0, cur_so_fn, cur_gl_syms)] + [c for c in so_cands if c[4] == 0]
        modes = [("overlay", False)]
        if not gl_has_2222:
            modes.append(("glcap_only", True))

        def try_overlay(src_lbl, src_jar_p):
            moff, mmax = get_all_jar_glcap_offsets(src_jar_p)
            for mode_name, only_glcap in modes:
                for label, dpath, cp, gp, _, so_fn, gl_syms in targets:
                    ev = evaluate_glcap_full(moff, mmax, so_fn)
                    if not ev["ok"]:
                        if mode_name == "overlay":
                            audit_rows.append(f"  PASS3 {src_lbl} vs {label} | {fmt_full_summary(ev)}")
                        continue
                    _, _, base_miss_nat, _, _ = verify_opengl_patch_links(cur_jar, gl_syms, set())
                    patched_tmp = os.path.join(work, f"patched_{mode_name}.jar")
                    replaced_set = patch_jar_opengl_classes(cur_jar, src_jar_p, patched_tmp, only_glcap=only_glcap)
                    link_ok, link_msg, p_miss_nat, _, _ = verify_opengl_patch_links(patched_tmp, gl_syms, replaced_set)
                    new_miss_nat = sorted(p_miss_nat - base_miss_nat)
                    fbo_miss = [s for s in new_miss_nat if "Framebuffer" in s]
                    audit_rows.append(
                        f"  PASS3[{mode_name}] {src_lbl} vs {label} | {fmt_full_summary(ev)} | "
                        f"replaced={len(replaced_set)} {link_msg} newMissNat={len(new_miss_nat)}({new_miss_nat[:3]})"
                    )
                    if link_ok and not new_miss_nat and not fbo_miss:
                        if dpath is not None:
                            replace_jni_lwjgl_sos(dpath)
                        shutil.copyfile(patched_tmp, cur_jar)
                        v_off, v_max = get_all_jar_glcap_offsets(cur_jar)
                        v_so, v_syms = get_all_so_glcap_offsets(cur_gl)
                        v_ev = evaluate_glcap_full(v_off, v_max, v_so)
                        v_ok, v_msg, v_miss_nat, _, _ = verify_opengl_patch_links(cur_jar, v_syms, replaced_set)
                        v_new_miss = sorted(v_miss_nat - base_miss_nat)
                        print(
                            f"[OK] PASS3[{mode_name}] PATCHED {len(replaced_set)} classes from {src_lbl} for {label} "
                            f"(LWJGLX preserved)! Verify: {fmt_full_summary(v_ev)} | {v_msg} | newMissNat={len(v_new_miss)}"
                        )
                        if not (v_ev["ok"] and v_ok and not v_new_miss):
                            sys.exit(1)
                        return True
            return False

        # Ưu tiên jar 3.3.x sẵn trong APK (không gọi Maven)
        for x_lbl, x_path in extra_33_jars:
            if try_overlay(x_lbl, x_path):
                return

        # Nếu vẫn chưa khớp mới tải Maven từng bản một, có nghỉ giữa các request
        for i, ver in enumerate(MAVEN_OPENGL_CANDIDATES):
            if i > 0:
                time.sleep(1.5)
            mj = os.path.join(work, f"lwjgl-opengl-{ver}.jar")
            url = MAVEN_LWJGL_OPENGL_URL.format(ver=ver)
            try:
                download(url, mj)
            except Exception as e:
                audit_rows.append(f"  PASS3 maven {ver} download_fail={e}")
                continue
            if try_overlay(f"maven:{ver}", mj):
                return

        print("[INFO] LWJGL3 alignment audit:")
        for row in audit_rows:
            print(row)

    print("[ERROR] No fully aligned LWJGL3 pair or safe LWJGLX-preserving opengl patch found!")
    sys.exit(1)
    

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
    trap_src = r"""package com.hinalauncher;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.security.CodeSource;
import java.security.Permission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class HinaOpsuTrap {
    private static volatile String sTrapLogPath = "";

    private static synchronized void trapLog(String text) {
        System.err.println(text);
        System.err.flush();
        String path = sTrapLogPath;
        if (path != null && !path.isEmpty()) {
            try (FileOutputStream fos = new FileOutputStream(path, true)) {
                fos.write((text + "\n").getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String stackOf(Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }

    private static int readU2(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    private static byte[] readEntryBytes(ZipFile zf, ZipEntry e) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        try (InputStream is = zf.getInputStream(e)) {
            int r;
            while ((r = is.read(buf)) > 0) {
                baos.write(buf, 0, r);
            }
        }
        return baos.toByteArray();
    }

    private static String typeDesc(Class<?> c) {
        if (c == void.class) return "V";
        if (c == boolean.class) return "Z";
        if (c == byte.class) return "B";
        if (c == char.class) return "C";
        if (c == short.class) return "S";
        if (c == int.class) return "I";
        if (c == long.class) return "J";
        if (c == float.class) return "F";
        if (c == double.class) return "D";
        if (c.isArray()) return c.getName().replace('.', '/');
        return "L" + c.getName().replace('.', '/') + ";";
    }

    private static String methodDesc(Class<?>[] params, Class<?> ret) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < params.length; i++) {
            sb.append(typeDesc(params[i]));
        }
        sb.append(')').append(typeDesc(ret));
        return sb.toString();
    }

    private static void collectHierarchyMembers(Class<?> cls, Set<String> methodSigs, Set<String> fieldSigs, Set<Class<?>> visited) {
        if (cls == null || !visited.add(cls)) return;
        try {
            Method[] ms = cls.getDeclaredMethods();
            for (int i = 0; i < ms.length; i++) {
                try {
                    methodSigs.add(ms[i].getName() + methodDesc(ms[i].getParameterTypes(), ms[i].getReturnType()));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Field[] fs = cls.getDeclaredFields();
            for (int i = 0; i < fs.length; i++) {
                try {
                    fieldSigs.add(fs[i].getName() + ":" + typeDesc(fs[i].getType()));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        collectHierarchyMembers(cls.getSuperclass(), methodSigs, fieldSigs, visited);
        Class<?>[] ifaces = cls.getInterfaces();
        for (int i = 0; i < ifaces.length; i++) {
            collectHierarchyMembers(ifaces[i], methodSigs, fieldSigs, visited);
        }
    }

    private static String findCandidates(String mName, Set<String> methodSigs) {
        List<String> hits = new ArrayList<String>();
        for (String sig : methodSigs) {
            if (sig.startsWith(mName + "(") || sig.startsWith(mName + "v(")
                || sig.startsWith(mName + "i(") || sig.startsWith(mName + "f(")
                || sig.startsWith(mName + "d(") || sig.startsWith(mName + "iv(")
                || sig.startsWith(mName + "fv(") || sig.startsWith(mName + "dv(")) {
                hits.add(sig);
                if (hits.size() >= 4) break;
            }
        }
        return hits.isEmpty() ? "none" : hits.toString();
    }

    private static void scanClassCp(byte[] b, String caller,
                                    Map<String, String> classRefs,
                                    Map<String, String> methodRefs,
                                    Map<String, String> fieldRefs) {
        if (b.length < 10) return;
        if ((b[0] & 0xFF) != 0xCA || (b[1] & 0xFF) != 0xFE || (b[2] & 0xFF) != 0xBA || (b[3] & 0xFF) != 0xBE) return;
        int cpCount = readU2(b, 8);
        if (cpCount <= 1) return;

        int[] tags = new int[cpCount];
        String[] utf8 = new String[cpCount];
        int[] clsNameIdx = new int[cpCount];
        int[] refClsIdx = new int[cpCount];
        int[] refNatIdx = new int[cpCount];
        int[] natNameIdx = new int[cpCount];
        int[] natDescIdx = new int[cpCount];

        int pos = 10;
        for (int i = 1; i < cpCount; i++) {
            if (pos >= b.length) return;
            int tag = b[pos] & 0xFF;
            tags[i] = tag;
            switch (tag) {
                case 1: {
                    if (pos + 3 > b.length) return;
                    int len = readU2(b, pos + 1);
                    if (pos + 3 + len > b.length) return;
                    utf8[i] = new String(b, pos + 3, len, StandardCharsets.ISO_8859_1);
                    pos += 3 + len;
                    break;
                }
                case 3: case 4: case 17: case 18: pos += 5; break;
                case 5: case 6: pos += 9; i++; break;
                case 7:
                    if (pos + 3 > b.length) return;
                    clsNameIdx[i] = readU2(b, pos + 1);
                    pos += 3;
                    break;
                case 8: case 16: case 19: case 20: pos += 3; break;
                case 9: case 10: case 11:
                    if (pos + 5 > b.length) return;
                    refClsIdx[i] = readU2(b, pos + 1);
                    refNatIdx[i] = readU2(b, pos + 3);
                    pos += 5;
                    break;
                case 12:
                    if (pos + 5 > b.length) return;
                    natNameIdx[i] = readU2(b, pos + 1);
                    natDescIdx[i] = readU2(b, pos + 3);
                    pos += 5;
                    break;
                case 15: pos += 4; break;
                default: return;
            }
        }

        for (int i = 1; i < cpCount; i++) {
            int t = tags[i];
            if (t == 7) {
                int ni = clsNameIdx[i];
                if (ni > 0 && ni < cpCount && utf8[ni] != null) {
                    String cname = utf8[ni];
                    if (cname.startsWith("org/lwjgl/") && !classRefs.containsKey(cname)) {
                        classRefs.put(cname, caller);
                    }
                }
            } else if (t == 9 || t == 10 || t == 11) {
                int ci = refClsIdx[i];
                int nat = refNatIdx[i];
                if (ci <= 0 || ci >= cpCount || nat <= 0 || nat >= cpCount) continue;
                if (tags[ci] != 7 || tags[nat] != 12) continue;
                String owner = utf8[clsNameIdx[ci]];
                String mname = utf8[natNameIdx[nat]];
                String mdesc = utf8[natDescIdx[nat]];
                if (owner == null || mname == null || mdesc == null) continue;
                if (!owner.startsWith("org/lwjgl/")) continue;
                String key = owner + "|" + mname + "|" + mdesc;
                if (t == 9) {
                    if (!fieldRefs.containsKey(key)) fieldRefs.put(key, caller);
                } else {
                    if (!methodRefs.containsKey(key)) methodRefs.put(key, caller);
                }
            }
        }
    }

    private static void auditLwjglRefs(String jarPath) {
        if (jarPath == null || jarPath.isEmpty()) return;
        File jarFile = new File(jarPath);
        if (!jarFile.exists()) return;

        Map<String, String> classRefs = new TreeMap<String, String>();
        Map<String, String> methodRefs = new TreeMap<String, String>();
        Map<String, String> fieldRefs = new TreeMap<String, String>();
        int scanned = 0;

        try (ZipFile zf = new ZipFile(jarFile)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory() || !name.endsWith(".class") || name.startsWith("org/lwjgl/")) continue;
                scanClassCp(readEntryBytes(zf, e), name.substring(0, name.length() - 6), classRefs, methodRefs, fieldRefs);
                scanned++;
            }
        } catch (Throwable t) {
            trapLog("[OPSU-AUDIT] Failed reading jar: " + t);
            return;
        }

        ClassLoader cl = HinaOpsuTrap.class.getClassLoader();
        Set<String> shadowClasses = new TreeSet<String>();
        Set<String> missingClasses = new TreeSet<String>();
        Map<String, Set<String>> methodCache = new TreeMap<String, Set<String>>();
        Map<String, Set<String>> fieldCache = new TreeMap<String, Set<String>>();

        for (Map.Entry<String, String> entry : classRefs.entrySet()) {
            String owner = entry.getKey();
            try {
                Class<?> cls = Class.forName(owner.replace('/', '.'), false, cl);
                String src = "";
                try {
                    CodeSource cs = cls.getProtectionDomain().getCodeSource();
                    if (cs != null && cs.getLocation() != null) src = cs.getLocation().toString();
                } catch (Throwable ignored) {
                }
                if (src.contains("opsu_runtime.jar")) {
                    shadowClasses.add(owner + " (caller: " + entry.getValue() + ")");
                }
                Set<String> ms = new TreeSet<String>();
                Set<String> fs = new HashSet<String>();
                try {
                    Constructor<?>[] ctors = cls.getDeclaredConstructors();
                    for (int i = 0; i < ctors.length; i++) {
                        try {
                            ms.add("<init>" + methodDesc(ctors[i].getParameterTypes(), void.class));
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
                collectHierarchyMembers(cls, ms, fs, new HashSet<Class<?>>());
                methodCache.put(owner, ms);
                fieldCache.put(owner, fs);
            } catch (Throwable t) {
                missingClasses.add(owner + " (caller: " + entry.getValue() + ") -> " + t.getClass().getSimpleName());
            }
        }

        List<String> lines = new ArrayList<String>();
        for (String sc : shadowClasses) {
            lines.add("[OPSU-AUDIT] SHADOW_LWJGL2_CLASS: " + sc);
        }
        for (String mc : missingClasses) {
            lines.add("[OPSU-AUDIT] MISSING_CLASS: " + mc);
        }

        int missingMethods = 0;
        for (Map.Entry<String, String> entry : methodRefs.entrySet()) {
            String[] parts = entry.getKey().split("\\|", 3);
            if (parts.length != 3) continue;
            String owner = parts[0], mName = parts[1], mDesc = parts[2];
            if ("<clinit>".equals(mName)) continue;
            Set<String> ms = methodCache.get(owner);
            if (ms == null) continue;
            if (!ms.contains(mName + mDesc)) {
                missingMethods++;
                if (lines.size() < 180) {
                    lines.add("[OPSU-AUDIT] MISSING_METHOD: " + owner + "." + mName + mDesc
                        + " (caller: " + entry.getValue() + ") | candidates: " + findCandidates(mName, ms));
                }
            }
        }

        int missingFields = 0;
        for (Map.Entry<String, String> entry : fieldRefs.entrySet()) {
            String[] parts = entry.getKey().split("\\|", 3);
            if (parts.length != 3) continue;
            String owner = parts[0], fName = parts[1], fDesc = parts[2];
            Set<String> fs = fieldCache.get(owner);
            if (fs == null) continue;
            if (!fs.contains(fName + ":" + fDesc)) {
                missingFields++;
                if (lines.size() < 180) {
                    lines.add("[OPSU-AUDIT] MISSING_FIELD: " + owner + "." + fName + ":" + fDesc
                        + " (caller: " + entry.getValue() + ")");
                }
            }
        }

        StringBuilder report = new StringBuilder();
        report.append("[OPSU-AUDIT] scanned=").append(scanned)
            .append(" classes=").append(classRefs.size())
            .append(" shadowLwjgl2=").append(shadowClasses.size())
            .append(" missingClasses=").append(missingClasses.size())
            .append(" missingMethods=").append(missingMethods)
            .append(" missingFields=").append(missingFields);
        for (int i = 0; i < lines.size(); i++) {
            report.append('\n').append(lines.get(i));
        }
        trapLog(report.toString());
    }

    private static void dumpStaticFields(String className) {
        try {
            Class<?> c = Class.forName(className, false, HinaOpsuTrap.class.getClassLoader());
            StringBuilder sb = new StringBuilder("[OPSU-PROBE] FIELDS ").append(className).append(':');
            Field[] fs = c.getDeclaredFields();
            int shown = 0;
            boolean isDisp = "org.lwjgl.opengl.Display".equals(className);
            for (int i = 0; i < fs.length && shown < (isDisp ? 60 : 25); i++) {
                Field f = fs[i];
                if (!Modifier.isStatic(f.getModifiers())) continue;
                if (Modifier.isFinal(f.getModifiers())) continue;
                String fn = f.getName();
                String low = fn.toLowerCase();
                if (!isDisp && !(low.contains("width") || low.contains("height") || low.contains("size")
                    || low.contains("grab") || low.contains("mouse") || low.contains("cursor")
                    || low.contains("scale") || low.contains("window") || low.contains("last")
                    || low.equals("x") || low.equals("y"))) continue;
                try {
                    f.setAccessible(true);
                    sb.append(' ').append(fn).append('=').append(f.get(null));
                    shown++;
                } catch (Throwable ignored) {
                }
            }
            trapLog(sb.toString());
        } catch (Throwable t) {
            trapLog("[OPSU-PROBE] FIELDS " + className + " err=" + t);
        }
    }

    private static int countNzA(java.awt.image.BufferedImage img) {
        int nz = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if ((img.getRGB(x, y) >>> 24) != 0) nz++;
            }
        }
        return nz;
    }

    private static String inspectFont2D(java.awt.Font font) {
        try {
            Class<?> fu = Class.forName("sun.font.FontUtilities");
            Object f2d = fu.getMethod("getFont2D", java.awt.Font.class).invoke(null, font);
            if (f2d == null) return "null";
            StringBuilder sb = new StringBuilder(f2d.getClass().getName());
            Object phys = f2d;
            try {
                Method slot0 = f2d.getClass().getMethod("getSlotFont", int.class);
                Object s0 = slot0.invoke(f2d, 0);
                if (s0 != null) {
                    sb.append(" slot0=").append(s0.getClass().getName());
                    phys = s0;
                }
            } catch (Throwable ignored) {}
            for (Class<?> c = phys.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Field plat = c.getDeclaredField("platName");
                    plat.setAccessible(true);
                    sb.append(" file=").append(plat.get(phys));
                    break;
                } catch (NoSuchFieldException ignored) {}
            }
            Method getScaler = null;
            for (Class<?> c = phys.getClass(); c != null && getScaler == null; c = c.getSuperclass()) {
                try { getScaler = c.getDeclaredMethod("getScaler"); } catch (NoSuchMethodException ignored) {}
            }
            Object sc = null;
            if (getScaler != null) {
                getScaler.setAccessible(true);
                sc = getScaler.invoke(phys);
                sb.append(" scaler=").append(sc == null ? "null" : sc.getClass().getName());
            } else {
                sb.append(" scaler=NO_METHOD");
            }
            if (sc != null && sc.getClass().getName().contains("NullFontScaler")) {
                try {
                    Class<?> ftc = Class.forName("sun.font.FreetypeFontScaler");
                    java.lang.reflect.Constructor<?> ctor = ftc.getConstructor(
                        Class.forName("sun.font.Font2D"), int.class, boolean.class, int.class);
                    ctor.setAccessible(true);
                    int fsize = 0;
                    for (Class<?> c = phys.getClass(); c != null; c = c.getSuperclass()) {
                        try {
                            java.lang.reflect.Field fsf = c.getDeclaredField("fileSize");
                            fsf.setAccessible(true);
                            fsize = ((Number) fsf.get(phys)).intValue();
                            break;
                        } catch (NoSuchFieldException ignored) {}
                    }
                    sb.append(" tryFT=").append(ctor.newInstance(phys, 0, false, fsize));
                } catch (Throwable ftErr) {
                    Throwable cause = (ftErr instanceof java.lang.reflect.InvocationTargetException && ftErr.getCause() != null)
                        ? ftErr.getCause() : ftErr;
                    sb.append(" tryFTErr=").append(cause);
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return "err=" + t;
        }
    }

    private static void dumpMaps(String tag) {
        java.io.BufferedReader br = null;
        try {
            br = new java.io.BufferedReader(new java.io.FileReader("/proc/self/maps"));
            java.util.Set<String> seen = new java.util.LinkedHashSet<String>();
            String line;
            while ((line = br.readLine()) != null) {
                String low = line.toLowerCase();
                if (low.contains("freetype") || low.contains("fontmanager")
                    || low.contains("libawt") || low.contains("harfbuzz")
                    || low.contains("libpng") || low.contains("libbz2")) {
                    int idx = line.indexOf('/');
                    if (idx >= 0) seen.add(line.substring(idx).trim());
                }
            }
            trapLog("[OPSU-MAPS-" + tag + "] " + seen);
        } catch (Throwable t) {
            trapLog("[OPSU-MAPS-" + tag + "] err=" + t);
        } finally {
            if (br != null) {
                try { br.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static void setStaticField(Class<?> cls, String name, Object val) throws Exception {
        java.lang.reflect.Field f = cls.getDeclaredField(name);
        f.setAccessible(true);
        try {
            java.lang.reflect.Field mods = java.lang.reflect.Field.class.getDeclaredField("modifiers");
            mods.setAccessible(true);
            mods.setInt(f, f.getModifiers() & ~java.lang.reflect.Modifier.FINAL);
        } catch (Throwable ignored) {}
        f.set(null, val);
    }

    private static void primeAndDiagnoseFreetype() {
        String jh = System.getProperty("java.home", "");
        String jreArch = jh + "/lib/aarch64";
        trapLog("[OPSU-FT-ENV] bootLib=" + System.getProperty("sun.boot.library.path")
            + " javaLib=" + System.getProperty("java.library.path")
            + " LD_LIBRARY_PATH=" + System.getenv("LD_LIBRARY_PATH")
            + " vendor=" + System.getProperty("java.vendor")
            + " os=" + System.getProperty("os.name"));
        dumpMaps("PRE");
        try {
            System.load(jreArch + "/libfreetype.so");
            trapLog("[OPSU-FT-LOAD] jre8 libfreetype.so OK");
        } catch (Throwable t) {
            trapLog("[OPSU-FT-LOAD] jre8 libfreetype.so ERR=" + t);
        }
        try {
            Class<?> fm = Class.forName("sun.font.FontManagerNativeLibrary");
            fm.getMethod("load").invoke(null);
            trapLog("[OPSU-FT-LOAD] FontManagerNativeLibrary.load() OK");
        } catch (Throwable t) {
            Throwable c = (t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null)
                ? t.getCause() : t;
            trapLog("[OPSU-FT-LOAD] FontManagerNativeLibrary.load() ERR=" + c);
        }
        try {
            Class<?> ftc = Class.forName("sun.font.FreetypeFontScaler", true, null);
            trapLog("[OPSU-FT-LOAD] FreetypeFontScaler class OK: " + ftc.getName());
        } catch (Throwable t) {
            Throwable c = t;
            StringBuilder sb = new StringBuilder();
            while (c != null) {
                if (sb.length() > 0) sb.append(" <- ");
                sb.append(c);
                c = c.getCause();
            }
            trapLog("[OPSU-FT-LOAD] FreetypeFontScaler ERR=" + sb);
        }
        try {
            Class<?> fu = Class.forName("sun.font.FontUtilities");
            java.lang.reflect.Field fOpen = fu.getDeclaredField("isOpenJDK");
            fOpen.setAccessible(true);
            Class<?> fs = Class.forName("sun.font.FontScaler");
            java.lang.reflect.Field fCtor = fs.getDeclaredField("scalerConstructor");
            fCtor.setAccessible(true);
            trapLog("[OPSU-FT-STATE] isOpenJDK=" + fOpen.get(null) + " scalerConstructor=" + fCtor.get(null));
        } catch (Throwable t) {
            trapLog("[OPSU-FT-STATE] err=" + t);
        }
        try {
            Class<?> fu = Class.forName("sun.font.FontUtilities");
            Class<?> fs = Class.forName("sun.font.FontScaler");
            Class<?> f2d = Class.forName("sun.font.Font2D");
            Class<?> ftc = Class.forName("sun.font.FreetypeFontScaler", true, null);
            java.lang.reflect.Constructor<?> ftCtor = ftc.getConstructor(
                f2d, int.class, boolean.class, int.class);
            setStaticField(fu, "isOpenJDK", Boolean.TRUE);
            setStaticField(fs, "scalerConstructor", ftCtor);

            java.lang.reflect.Field fOpen = fu.getDeclaredField("isOpenJDK");
            fOpen.setAccessible(true);
            java.lang.reflect.Field fCtor = fs.getDeclaredField("scalerConstructor");
            fCtor.setAccessible(true);
            trapLog("[OPSU-FT-PATCH] OK isOpenJDK=" + fOpen.get(null)
                + " scalerConstructor=" + fCtor.get(null));
        } catch (Throwable t) {
            trapLog("[OPSU-FT-PATCH] ERR=" + t);
        }
        dumpMaps("POST");
    }

    private static void testAwtFont(String label, java.awt.Font font) {
        try {
            java.awt.image.BufferedImage rImg = new java.awt.image.BufferedImage(
                16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D rg = rImg.createGraphics();
            rg.setColor(java.awt.Color.WHITE);
            rg.fillRect(2, 2, 10, 10);
            rg.dispose();
            int rectNzA = countNzA(rImg);

            java.awt.image.BufferedImage img1 = new java.awt.image.BufferedImage(
                160, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g1 = img1.createGraphics();
            g1.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g1.setColor(java.awt.Color.WHITE);
            g1.setFont(font);
            java.awt.FontMetrics fm = g1.getFontMetrics();
            int sw = fm.stringWidth("ABC 123"), asc = fm.getAscent(), h = fm.getHeight();
            g1.drawString("ABC 123", 4, 42);
            java.awt.font.GlyphVector gv = font.createGlyphVector(g1.getFontRenderContext(), "ABC 123");
            java.awt.Shape outline = gv.getOutline(4, 42);
            java.awt.geom.Rectangle2D ob = outline.getBounds2D();
            g1.dispose();
            int aaOnNzA = countNzA(img1);

            java.awt.image.BufferedImage img2 = new java.awt.image.BufferedImage(
                160, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g2 = img2.createGraphics();
            g2.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING,
                java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
            g2.setColor(java.awt.Color.WHITE);
            g2.setFont(font);
            g2.drawString("ABC 123", 4, 42);
            g2.dispose();
            int aaOffNzA = countNzA(img2);

            java.awt.image.BufferedImage img3 = new java.awt.image.BufferedImage(
                160, 64, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g3 = img3.createGraphics();
            g3.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
            g3.setColor(java.awt.Color.WHITE);
            g3.fill(outline);
            g3.dispose();
            int outNzA = countNzA(img3);

            trapLog("[OPSU-AWT] " + label
                + " rect=" + rectNzA
                + " aaOn=" + aaOnNzA + " aaOff=" + aaOffNzA + " fillOut=" + outNzA
                + " fm=(sw=" + sw + ",asc=" + asc + ",h=" + h + ")"
                + " gv=(n=" + gv.getNumGlyphs() + ",out=" + Math.round(ob.getWidth()) + "x" + Math.round(ob.getHeight()) + ")"
                + " f2d=[" + inspectFont2D(font) + "]");
        } catch (Throwable t) {
            trapLog("[OPSU-AWT] " + label + " err=" + t);
        }
    }

    private static void dumpAwtLibs() {
        String jh = System.getProperty("java.home", "");
        String jlp = System.getProperty("java.library.path", "");
        trapLog("[OPSU-LIB] java.home=" + jh + " java.library.path=" + jlp);
        String[] dirs = { jh + "/lib/aarch64", jlp.split(":")[0] };
        for (String d : dirs) {
            java.io.File[] fs = new java.io.File(d).listFiles();
            if (fs == null) {
                trapLog("[OPSU-LIB] dir=" + d + " (unreadable)");
                continue;
            }
            java.util.Arrays.sort(fs);
            StringBuilder sb = new StringBuilder("[OPSU-LIB] dir=").append(d).append(":");
            for (java.io.File f : fs) {
                String n = f.getName().toLowerCase();
                if (n.contains("free") || n.contains("font") || n.contains("awt")) {
                    sb.append(' ').append(f.getName()).append('(').append(f.length()).append("B)");
                }
            }
            trapLog(sb.toString());
        }
    }

    private static void dumpOpsuFontsOnly(String tag) {
        try {
            Class<?> fonts = Class.forName("itdelatrisu.opsu.ui.Fonts", false, HinaOpsuTrap.class.getClassLoader());
            for (Field f : fonts.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object val = f.get(null);
                if (val == null || !val.getClass().getName().contains("UnicodeFont")) continue;
                Object pagesObj = val.getClass().getMethod("getGlyphPages").invoke(val);
                int n = (pagesObj instanceof List) ? ((List<?>) pagesObj).size() : -1;
                trapLog("[OPSU-FONT-" + tag + "] " + f.getName() + " pages=" + n);
            }
        } catch (Throwable t) {
            trapLog("[OPSU-FONT-" + tag + "] err=" + t);
        }
    }

    private static void dumpOpsuFontsAndOptions() {
        ClassLoader cl = HinaOpsuTrap.class.getClassLoader();
        dumpAwtLibs();
        testAwtFont("SansSerif", new java.awt.Font("SansSerif", java.awt.Font.PLAIN, 28));
        try {
            Class<?> fonts = Class.forName("itdelatrisu.opsu.ui.Fonts", false, cl);
            boolean testedOpsuFont = false;
            for (Field f : fonts.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object val = f.get(null);
                if (val == null || !val.getClass().getName().contains("UnicodeFont")) continue;
                if (!testedOpsuFont) {
                    testedOpsuFont = true;
                    try {
                        java.awt.Font af = (java.awt.Font) val.getClass().getMethod("getFont").invoke(val);
                        if (af != null) testAwtFont("Opsu." + f.getName(), af.deriveFont(28f));
                    } catch (Throwable t) {
                        trapLog("[OPSU-AWT] Opsu." + f.getName() + " err=" + t);
                    }
                }
                StringBuilder sb = new StringBuilder("[OPSU-FONT] ").append(f.getName());
                try {
                    sb.append(" pageWH=").append(val.getClass().getMethod("getGlyphPageWidth").invoke(val))
                      .append('x').append(val.getClass().getMethod("getGlyphPageHeight").invoke(val));
                } catch (Throwable ignored) {}
                Object pagesObj = val.getClass().getMethod("getGlyphPages").invoke(val);
                if (pagesObj instanceof List) {
                    List<?> pages = (List<?>) pagesObj;
                    sb.append(" pages=").append(pages.size());
                    for (int i = 0; i < pages.size() && i < 6; i++) {
                        Object page = pages.get(i);
                        sb.append(" | p").append(i).append(':');
                        for (Field pf : page.getClass().getDeclaredFields()) {
                            pf.setAccessible(true);
                            Object pv = pf.get(page);
                            if (pv == null) continue;
                            String pn = pf.getName();
                            String pl = pn.toLowerCase();
                            if (pl.contains("image")) {
                                try {
                                    Object tex = pv.getClass().getMethod("getTexture").invoke(pv);
                                    if (tex != null) {
                                        sb.append(" texId=").append(tex.getClass().getMethod("getTextureID").invoke(tex))
                                          .append(" wh=").append(tex.getClass().getMethod("getTextureWidth").invoke(tex))
                                          .append('x').append(tex.getClass().getMethod("getTextureHeight").invoke(tex));
                                    }
                                } catch (Throwable ignored) {}
                            } else if (pv instanceof List) {
                                sb.append(' ').append(pn).append('=').append(((List<?>) pv).size());
                            } else if (pv instanceof Integer) {
                                sb.append(' ').append(pn).append('=').append(pv);
                            }
                        }
                    }
                }
                trapLog(sb.toString());
            }
        } catch (Throwable t) {
            trapLog("[OPSU-FONT] err=" + t);
        }

        try {
            Class<?> opt = Class.forName("itdelatrisu.opsu.options.Options", false, cl);
            StringBuilder sb = new StringBuilder("[OPSU-OPT]");
            for (Method m : opt.getDeclaredMethods()) {
                if (!Modifier.isStatic(m.getModifiers()) || m.getParameterTypes().length != 0) continue;
                String mn = m.getName();
                String ml = mn.toLowerCase();
                if (ml.contains("resolution") || ml.equals("getwidth") || ml.equals("getheight")
                    || ml.contains("fullscreen")) {
                    try {
                        m.setAccessible(true);
                        Object r = m.invoke(null);
                        sb.append(' ').append(mn).append('=').append(
                            r instanceof Object[] ? Arrays.toString((Object[]) r) : String.valueOf(r));
                    } catch (Throwable ignored) {}
                }
            }
            trapLog(sb.toString());
        } catch (Throwable t) {
            trapLog("[OPSU-OPT] err=" + t);
        }

        try {
            Class<?> resCls = Class.forName("itdelatrisu.opsu.options.Options$Resolution", false, cl);
            Object[] vals = resCls.getEnumConstants();
            trapLog("[OPSU-RES-ENUM] " + (vals != null ? Arrays.toString(vals) : "not-enum"));
        } catch (Throwable t) {
            trapLog("[OPSU-RES-ENUM] err=" + t);
        }
    }

    private static void logAudioProbe(int tick) {
        StringBuilder sb = new StringBuilder("[OPSU-AUDIO #").append(tick).append("]");
        try {
            Class<?> ssCls = Class.forName("org.newdawn.slick.openal.SoundStore");
            Object ss = ssCls.getMethod("get").invoke(null);
            for (String fn : new String[]{"inited", "soundWorks", "musicOn", "paused", "musicVolume", "lastCurrent"}) {
                try {
                    java.lang.reflect.Field f = ssCls.getDeclaredField(fn);
                    f.setAccessible(true);
                    sb.append(' ').append(fn).append('=').append(f.get(ss));
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            sb.append(" ssErr=").append(t.getClass().getSimpleName());
        }
        try {
            Class<?> mcCls = Class.forName("itdelatrisu.opsu.audio.MusicController");
            boolean any = false;
            for (String mn : new String[]{"isTrackPlaying", "isPaused", "isPlaying", "getPosition", "getDuration", "getPitch"}) {
                try {
                    java.lang.reflect.Method m = mcCls.getMethod(mn);
                    sb.append(" mc.").append(mn).append('=').append(m.invoke(null));
                    any = true;
                } catch (Throwable ignored) {}
            }
            if (!any && tick == 1) {
                sb.append(" mcMethods=[");
                for (java.lang.reflect.Method m : mcCls.getDeclaredMethods()) {
                    if (java.lang.reflect.Modifier.isStatic(m.getModifiers()) && m.getParameterTypes().length == 0) {
                        sb.append(m.getName()).append(',');
                    }
                }
                sb.append(']');
            }
        } catch (Throwable t) {
            sb.append(" mcErr=").append(t.getClass().getSimpleName());
        }
        trapLog(sb.toString());
    }

    private static java.lang.reflect.Method mGlTexImage2D, mGlBindTexture, mGlTexParamI, mGlTexParamF, mGlEnable, mGlDisable, mGlGetError;
    private static boolean gl1dInitDone = false;
    private static boolean gl1dBindLogged = false;
    private static int gl1dImgLogCount = 0;

    private static void initGl1DMethods() {
        if (gl1dInitDone) return;
        gl1dInitDone = true;
        try {
            Class<?> gl = Class.forName("org.lwjgl.opengl.GL11");
            mGlTexImage2D = gl.getMethod("glTexImage2D", int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class, java.nio.ByteBuffer.class);
            mGlBindTexture = gl.getMethod("glBindTexture", int.class, int.class);
            mGlTexParamI = gl.getMethod("glTexParameteri", int.class, int.class, int.class);
            mGlTexParamF = gl.getMethod("glTexParameterf", int.class, int.class, float.class);
            mGlEnable = gl.getMethod("glEnable", int.class);
            mGlDisable = gl.getMethod("glDisable", int.class);
            mGlGetError = gl.getMethod("glGetError");
        } catch (Throwable t) {
            trapLog("[GL1D-FIX] init ERR: " + t);
        }
    }

    public static void glTexImage1D(int target, int level, int internalFormat, int width,
                                    int border, int format, int type, java.nio.ByteBuffer pixels) {
        initGl1DMethods();
        if (target == 0x0DE0) target = 0x0DE1; // GL_TEXTURE_1D -> GL_TEXTURE_2D (cao 1 px)
        try {
            int errPre = ((Integer) mGlGetError.invoke(null)).intValue();
            mGlTexImage2D.invoke(null, target, level, internalFormat, width, 1, border, format, type, pixels);
            int errPost = ((Integer) mGlGetError.invoke(null)).intValue();
            if (gl1dImgLogCount < 4) {
                gl1dImgLogCount++;
                trapLog("[GL1D-FIX] tex1D->2D w=" + width + " ifmt=0x" + Integer.toHexString(internalFormat)
                        + " fmt=0x" + Integer.toHexString(format) + " type=0x" + Integer.toHexString(type)
                        + " bytes=" + (pixels != null ? pixels.remaining() : -1)
                        + " err=0x" + Integer.toHexString(errPre) + "->0x" + Integer.toHexString(errPost));
            }
        } catch (Throwable t) {
            trapLog("[GL1D-FIX] texImage1D ERR: " + t);
        }
    }

    public static void glBindTexture(int target, int texture) {
        initGl1DMethods();
        if (target == 0x0DE0) {
            target = 0x0DE1;
            if (!gl1dBindLogged) {
                gl1dBindLogged = true;
                trapLog("[GL1D-FIX] glBindTexture(1D->2D) tex=" + texture);
            }
        }
        try { mGlBindTexture.invoke(null, target, texture); } catch (Throwable ignored) {}
    }

    public static void glTexParameteri(int target, int pname, int param) {
        initGl1DMethods();
        if (target == 0x0DE0) {
            target = 0x0DE1;
            // GL_CLAMP / GL_CLAMP_TO_BORDER -> GL_CLAMP_TO_EDGE
            if ((pname == 0x2802 || pname == 0x2803) && (param == 0x2900 || param == 0x812D)) {
                param = 0x812F;
            }
        }
        try { mGlTexParamI.invoke(null, target, pname, param); } catch (Throwable ignored) {}
    }

    public static void glTexParameterf(int target, int pname, float param) {
        initGl1DMethods();
        if (target == 0x0DE0) target = 0x0DE1;
        try { mGlTexParamF.invoke(null, target, pname, param); } catch (Throwable ignored) {}
    }

    public static void glEnable(int cap) {
        if (cap == 0x0DE0) return;
        initGl1DMethods();
        try { mGlEnable.invoke(null, cap); } catch (Throwable ignored) {}
    }

    public static void glDisable(int cap) {
        if (cap == 0x0DE0) return;
        initGl1DMethods();
        try { mGlDisable.invoke(null, cap); } catch (Throwable ignored) {}
    }

    public static volatile int opsuSurfW = 0;
    public static volatile int opsuSurfH = 0;
    public static volatile float opsuLogicW = 0.0f;
    public static volatile float opsuLogicH = 0.0f;

    private static java.lang.reflect.Method mGlScissor;
    private static boolean scisInitDone = false;
    private static int scisLogCount = 0;
    private static boolean scisNoDimsLogged = false;

    private static int scaleScisCoord(int v, float s) {
        float fv = v * s;
        return (fv >= 0.0f) ? (int)(fv + 0.5f) : (int)(fv - 0.5f);
    }

    public static void glScissor(int x, int y, int width, int height) {
        if (!scisInitDone) {
            scisInitDone = true;
            try {
                Class<?> gl = Class.forName("org.lwjgl.opengl.GL11");
                mGlScissor = gl.getMethod("glScissor", int.class, int.class, int.class, int.class);
            } catch (Throwable t) {
                trapLog("[SCIS-TRAP] init ERR: " + t);
            }
        }
        if (mGlScissor == null) return;

        int swSurf = opsuSurfW;
        int shSurf = opsuSurfH;
        float lw = opsuLogicW;
        float lh = opsuLogicH;

        int ox = x, oy = y, ow = width, oh = height;
        if (swSurf <= 0 || shSurf <= 0 || lw <= 1.0f || lh <= 1.0f) {
            if (!scisNoDimsLogged) {
                scisNoDimsLogged = true;
                trapLog("[SCIS-TRAP] chua co dims tu C, pass-through (" + x + "," + y + "," + width + "," + height + ")");
            }
        } else {
            float dw = swSurf - lw;
            float dh = shSurf - lh;
            boolean sameSize = (dw > -1.0f && dw < 1.0f && dh > -1.0f && dh < 1.0f);
            boolean alreadyFull = (x == 0 && y == 0 && width == swSurf && height == shSurf);
            if (!sameSize && !alreadyFull) {
                float fx = (float) swSurf / lw;
                float fy = (float) shSurf / lh;
                ox = scaleScisCoord(x, fx);
                oy = scaleScisCoord(y, fy);
                ow = scaleScisCoord(x + width, fx) - ox;
                oh = scaleScisCoord(y + height, fy) - oy;
                if (ow < 0) ow = 0;
                if (oh < 0) oh = 0;
                if (scisLogCount < 10) {
                    scisLogCount++;
                    trapLog("[SCIS-TRAP #" + scisLogCount + "] in=(" + x + "," + y + "," + width + "," + height
                            + ") out=(" + ox + "," + oy + "," + ow + "," + oh
                            + ") logic=" + lw + "x" + lh + " surf=" + swSurf + "x" + shSurf);
                }
            }
        }

        try {
            mGlScissor.invoke(null, ox, oy, ow, oh);
        } catch (Throwable t) {
            trapLog("[SCIS-TRAP] invoke ERR: " + t);
        }
    }

    private static java.lang.reflect.Method mGlClear;
    private static java.lang.reflect.Method mGlClearColor;
    private static java.lang.reflect.Method mGlGetInteger;
    private static java.lang.reflect.Method mGlIsEnabled;
    private static java.lang.reflect.Method mGlGetFloatv;
    private static java.lang.reflect.Method mGlGetIntegerv;
    private static java.lang.reflect.Method mGlGetBooleanv;
    private static java.lang.reflect.Method mCheckFboStatus;
    private static java.lang.reflect.Method mGetFboAttachParam;
    private static String fboApiName = "NONE";
    private static boolean clrInitDone = false;
    private static int clearLogFbo0 = 0;
    private static int clearLogFboNonZero = 0;
    private static int clearColorLogCount = 0;

    private static void initClearDiag() {
        if (clrInitDone) return;
        clrInitDone = true;
        try {
            Class<?> gl = Class.forName("org.lwjgl.opengl.GL11");
            mGlClear = gl.getMethod("glClear", int.class);
            mGlClearColor = gl.getMethod("glClearColor", float.class, float.class, float.class, float.class);
            mGlGetError = gl.getMethod("glGetError");
            mGlGetInteger = gl.getMethod("glGetInteger", int.class);
            mGlIsEnabled = gl.getMethod("glIsEnabled", int.class);
            try { mGlGetFloatv = gl.getMethod("glGetFloatv", int.class, java.nio.FloatBuffer.class); } catch (Throwable ignored) {}
            try { mGlGetIntegerv = gl.getMethod("glGetIntegerv", int.class, java.nio.IntBuffer.class); } catch (Throwable ignored) {}
            try { mGlGetBooleanv = gl.getMethod("glGetBooleanv", int.class, java.nio.ByteBuffer.class); } catch (Throwable ignored) {}
        } catch (Throwable t) {
            trapLog("[CLR-DIAG] GL11 init ERR: " + t);
        }
        try {
            Class<?> gl30 = Class.forName("org.lwjgl.opengl.GL30");
            mCheckFboStatus = gl30.getMethod("glCheckFramebufferStatus", int.class);
            mGetFboAttachParam = gl30.getMethod("glGetFramebufferAttachmentParameteri", int.class, int.class, int.class);
            fboApiName = "GL30";
        } catch (Throwable ignored) {
            try {
                Class<?> ext = Class.forName("org.lwjgl.opengl.EXTFramebufferObject");
                mCheckFboStatus = ext.getMethod("glCheckFramebufferStatusEXT", int.class);
                mGetFboAttachParam = ext.getMethod("glGetFramebufferAttachmentParameteriEXT", int.class, int.class, int.class);
                fboApiName = "EXT";
            } catch (Throwable t2) {
                trapLog("[CLR-DIAG] FBO api init ERR: " + t2);
            }
        }
    }

    public static void glClearColor(float r, float g, float b, float a) {
        initClearDiag();
        if (clearColorLogCount < 12) {
            clearColorLogCount++;
            int fbo = -1;
            try { if (mGlGetInteger != null) fbo = ((Integer) mGlGetInteger.invoke(null, 0x8CA6)).intValue(); } catch (Throwable ignored) {}
            trapLog("[CLR-COLOR #" + clearColorLogCount + "] fbo=" + fbo
                + " rgba=(" + r + "," + g + "," + b + "," + a + ")");
        }
        try {
            if (mGlClearColor != null) mGlClearColor.invoke(null, r, g, b, a);
        } catch (Throwable t) {
            trapLog("[CLR-COLOR] invoke ERR: " + t);
        }
    }

    public static void glClear(int mask) {
        initClearDiag();
        int fbo = -1;
        try {
            if (mGlGetInteger != null) fbo = ((Integer) mGlGetInteger.invoke(null, 0x8CA6)).intValue();
        } catch (Throwable ignored) {}

        boolean shouldLog = (fbo != 0 && clearLogFboNonZero < 12) || (fbo == 0 && clearLogFbo0 < 3);
        int errPre = -1;
        if (shouldLog) {
            if (fbo != 0) clearLogFboNonZero++; else clearLogFbo0++;
            try { if (mGlGetError != null) errPre = ((Integer) mGlGetError.invoke(null)).intValue(); } catch (Throwable ignored) {}
            StringBuilder sb = new StringBuilder();
            sb.append("[CLR-DIAG] fbo=").append(fbo)
              .append(" api=").append(fboApiName)
              .append(" mask=0x").append(Integer.toHexString(mask))
              .append(" errPre=0x").append(Integer.toHexString(errPre));
            try {
                if (fbo > 0 && mCheckFboStatus != null) {
                    int st = ((Integer) mCheckFboStatus.invoke(null, 0x8D40)).intValue();
                    sb.append(" fboStatus=0x").append(Integer.toHexString(st));
                }
                if (fbo > 0 && mGetFboAttachParam != null) {
                    int cType = ((Integer) mGetFboAttachParam.invoke(null, 0x8D40, 0x8CE0, 0x8CD0)).intValue();
                    int cName = ((Integer) mGetFboAttachParam.invoke(null, 0x8D40, 0x8CE0, 0x8CD1)).intValue();
                    int dType = ((Integer) mGetFboAttachParam.invoke(null, 0x8D40, 0x8D00, 0x8CD0)).intValue();
                    int dName = ((Integer) mGetFboAttachParam.invoke(null, 0x8D40, 0x8D00, 0x8CD1)).intValue();
                    sb.append(" col0=").append(Integer.toHexString(cType)).append(":").append(cName)
                      .append(" dep=").append(Integer.toHexString(dType)).append(":").append(dName);
                }
                if (mGlGetFloatv != null) {
                    java.nio.FloatBuffer cc = java.nio.ByteBuffer.allocateDirect(16)
                        .order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
                    mGlGetFloatv.invoke(null, 0x0C22, cc);
                    sb.append(" cc=(").append(cc.get(0)).append(",").append(cc.get(1))
                      .append(",").append(cc.get(2)).append(",").append(cc.get(3)).append(")");
                }
                if (mGlGetBooleanv != null) {
                    java.nio.ByteBuffer cm = java.nio.ByteBuffer.allocateDirect(4)
                        .order(java.nio.ByteOrder.nativeOrder());
                    mGlGetBooleanv.invoke(null, 0x0C23, cm);
                    sb.append(" maskRGBA=").append(cm.get(0) != 0 ? 1 : 0).append(cm.get(1) != 0 ? 1 : 0)
                      .append(cm.get(2) != 0 ? 1 : 0).append(cm.get(3) != 0 ? 1 : 0);
                }
                if (mGlGetIntegerv != null) {
                    java.nio.IntBuffer vp = java.nio.ByteBuffer.allocateDirect(16)
                        .order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
                    mGlGetIntegerv.invoke(null, 0x0BA2, vp);
                    sb.append(" vp=(").append(vp.get(0)).append(",").append(vp.get(1))
                      .append(",").append(vp.get(2)).append(",").append(vp.get(3)).append(")");
                }
                if (mGlIsEnabled != null) {
                    boolean bl = ((Boolean) mGlIsEnabled.invoke(null, 0x0BE2)).booleanValue();
                    boolean dp = ((Boolean) mGlIsEnabled.invoke(null, 0x0B71)).booleanValue();
                    boolean sc = ((Boolean) mGlIsEnabled.invoke(null, 0x0C11)).booleanValue();
                    sb.append(" en(bl,dp,sc)=").append(bl ? 1 : 0).append(dp ? 1 : 0).append(sc ? 1 : 0);
                }
            } catch (Throwable t) {
                sb.append(" qErr=").append(t);
            }
            try {
                if (mGlClear != null) mGlClear.invoke(null, mask);
            } catch (Throwable t) {
                sb.append(" invokeErr=").append(t);
            }
            try {
                if (mGlGetError != null) {
                    int errPost = ((Integer) mGlGetError.invoke(null)).intValue();
                    sb.append(" errPost=0x").append(Integer.toHexString(errPost));
                }
            } catch (Throwable ignored) {}
            trapLog(sb.toString());
            return;
        }

        try {
            if (mGlClear != null) mGlClear.invoke(null, mask);
        } catch (Throwable t) {
            trapLog("[CLR-DIAG] invoke ERR: " + t);
        }
    }

    private static java.lang.reflect.Method mGlBindTextureFbo;
    private static java.lang.reflect.Method mGlViewport;
    private static java.lang.reflect.Method mGlBindRenderbufferEXT;
    private static java.lang.reflect.Method mGlRenderbufferStorageEXT;
    private static java.lang.reflect.Method mGlFramebufferRenderbufferEXT;
    private static java.lang.reflect.Method mGlFramebufferTexture2DEXT;
    private static boolean fboHookInitDone = false;
    private static boolean inFboFix = false;
    private static int fboTexLogCount = 0;
    private static int fboRboLogCount = 0;
    private static int fboAttachLogCount = 0;
    private static int fboVpLogCount = 0;
    private static int fboFixAttempts = 0;
    private static final java.util.HashMap<Integer, int[]> texInfoMap = new java.util.HashMap<Integer, int[]>();
    private static final java.util.HashMap<Integer, int[]> rboInfoMap = new java.util.HashMap<Integer, int[]>();

    private static void initFboHooks() {
        if (fboHookInitDone) return;
        fboHookInitDone = true;
        initClearDiag();
        try {
            Class<?> gl = Class.forName("org.lwjgl.opengl.GL11");
            mGlBindTextureFbo = gl.getMethod("glBindTexture", int.class, int.class);
            mGlTexImage2D = gl.getMethod("glTexImage2D", int.class, int.class, int.class, int.class,
                int.class, int.class, int.class, int.class, java.nio.ByteBuffer.class);
            mGlViewport = gl.getMethod("glViewport", int.class, int.class, int.class, int.class);
        } catch (Throwable t) {
            trapLog("[FBO-HOOK] GL11 init ERR: " + t);
        }
        try {
            Class<?> ext = Class.forName("org.lwjgl.opengl.EXTFramebufferObject");
            mGlBindRenderbufferEXT = ext.getMethod("glBindRenderbufferEXT", int.class, int.class);
            mGlRenderbufferStorageEXT = ext.getMethod("glRenderbufferStorageEXT", int.class, int.class, int.class, int.class);
            mGlFramebufferRenderbufferEXT = ext.getMethod("glFramebufferRenderbufferEXT", int.class, int.class, int.class, int.class);
            mGlFramebufferTexture2DEXT = ext.getMethod("glFramebufferTexture2DEXT", int.class, int.class, int.class, int.class, int.class);
        } catch (Throwable t) {
            trapLog("[FBO-HOOK] EXT init ERR: " + t);
        }
    }

    private static void drainGlError() {
        try {
            if (mGlGetError != null) {
                for (int i = 0; i < 4; i++) {
                    if (((Integer) mGlGetError.invoke(null)).intValue() == 0) break;
                }
            }
        } catch (Throwable ignored) {}
    }

    public static void glViewport(int x, int y, int w, int h) {
        initFboHooks();
        if (fboVpLogCount < 16 || w <= 0 || h <= 0) {
            fboVpLogCount++;
            int fbo = -1;
            try { if (mGlGetInteger != null) fbo = ((Integer) mGlGetInteger.invoke(null, 0x8CA6)).intValue(); } catch (Throwable ignored) {}
            trapLog("[FBO-VP #" + fboVpLogCount + "] fbo=" + fbo + " (" + x + "," + y + "," + w + "," + h + ")");
        }
        try {
            if (mGlViewport != null) mGlViewport.invoke(null, x, y, w, h);
        } catch (Throwable t) {
            trapLog("[FBO-VP] invoke ERR: " + t);
        }
    }

    public static void glTexImage2D(int target, int level, int ifmt, int w, int h, int border, int fmt, int type, java.nio.ByteBuffer pixels) {
        initFboHooks();
        int tex = -1;
        int fbo = -1;
        try {
            if (mGlGetInteger != null) {
                tex = ((Integer) mGlGetInteger.invoke(null, 0x8069)).intValue();
                fbo = ((Integer) mGlGetInteger.invoke(null, 0x8CA6)).intValue();
            }
        } catch (Throwable ignored) {}
        if (tex > 0 && texInfoMap.size() < 512) {
            texInfoMap.put(Integer.valueOf(tex), new int[]{ifmt, w, h, fmt, type});
        }
        drainGlError();
        try {
            if (mGlTexImage2D != null) mGlTexImage2D.invoke(null, target, level, ifmt, w, h, border, fmt, type, pixels);
        } catch (Throwable t) {
            trapLog("[FBO-TEX2D] invoke ERR: " + t);
        }
        int err = -1;
        try { if (mGlGetError != null) err = ((Integer) mGlGetError.invoke(null)).intValue(); } catch (Throwable ignored) {}
        if (fboTexLogCount < 16 || fbo > 0 || w <= 0 || h <= 0 || err != 0 || ifmt != 0x1908) {
            fboTexLogCount++;
            trapLog("[FBO-TEX2D #" + fboTexLogCount + "] fbo=" + fbo + " tex=" + tex
                + " tgt=0x" + Integer.toHexString(target) + " lvl=" + level
                + " ifmt=0x" + Integer.toHexString(ifmt) + " " + w + "x" + h
                + " fmt=0x" + Integer.toHexString(fmt) + " type=0x" + Integer.toHexString(type)
                + " nullPx=" + (pixels == null) + " err=0x" + Integer.toHexString(err));
        }
    }

    public static void glRenderbufferStorageEXT(int target, int ifmt, int w, int h) {
        initFboHooks();
        int rbo = -1;
        int fbo = -1;
        try {
            if (mGlGetInteger != null) {
                rbo = ((Integer) mGlGetInteger.invoke(null, 0x8CA7)).intValue();
                fbo = ((Integer) mGlGetInteger.invoke(null, 0x8CA6)).intValue();
            }
        } catch (Throwable ignored) {}
        if (rbo > 0 && rboInfoMap.size() < 128) {
            rboInfoMap.put(Integer.valueOf(rbo), new int[]{ifmt, w, h});
        }
        drainGlError();
        try {
            if (mGlRenderbufferStorageEXT != null) mGlRenderbufferStorageEXT.invoke(null, target, ifmt, w, h);
        } catch (Throwable t) {
            trapLog("[FBO-RBO] invoke ERR: " + t);
        }
        int err = -1;
        try { if (mGlGetError != null) err = ((Integer) mGlGetError.invoke(null)).intValue(); } catch (Throwable ignored) {}
        if (fboRboLogCount < 16 || err != 0) {
            fboRboLogCount++;
            trapLog("[FBO-RBO #" + fboRboLogCount + "] fbo=" + fbo + " rbo=" + rbo
                + " tgt=0x" + Integer.toHexString(target)
                + " ifmt=0x" + Integer.toHexString(ifmt) + " " + w + "x" + h
                + " err=0x" + Integer.toHexString(err));
        }
    }

    private static void checkAndTryFixFbo(String from, int fbTarget) {
        if (inFboFix || mCheckFboStatus == null) return;
        int fbo = -1;
        try { if (mGlGetInteger != null) fbo = ((Integer) mGlGetInteger.invoke(null, 0x8CA6)).intValue(); } catch (Throwable ignored) {}
        if (fbo <= 0) return;
        int st = -1;
        try { st = ((Integer) mCheckFboStatus.invoke(null, fbTarget)).intValue(); } catch (Throwable ignored) {}

        int colType = 0, colTex = 0, depType = 0, depRbo = 0;
        try {
            if (mGetFboAttachParam != null) {
                colType = ((Integer) mGetFboAttachParam.invoke(null, fbTarget, 0x8CE0, 0x8CD0)).intValue();
                if (colType == 0x1702) colTex = ((Integer) mGetFboAttachParam.invoke(null, fbTarget, 0x8CE0, 0x8CD1)).intValue();
                depType = ((Integer) mGetFboAttachParam.invoke(null, fbTarget, 0x8D00, 0x8CD0)).intValue();
                if (depType == 0x8D41) depRbo = ((Integer) mGetFboAttachParam.invoke(null, fbTarget, 0x8D00, 0x8CD1)).intValue();
            }
        } catch (Throwable ignored) {}

        if (fboAttachLogCount < 24) {
            fboAttachLogCount++;
            int[] ci = colTex > 0 ? texInfoMap.get(Integer.valueOf(colTex)) : null;
            int[] di = depRbo > 0 ? rboInfoMap.get(Integer.valueOf(depRbo)) : null;
            String cStr = ci != null ? ("0x" + Integer.toHexString(ci[0]) + ":" + ci[1] + "x" + ci[2]) : "?";
            String dStr = di != null ? ("0x" + Integer.toHexString(di[0]) + ":" + di[1] + "x" + di[2]) : "?";
            trapLog("[FBO-ATT #" + fboAttachLogCount + "] " + from + " fbo=" + fbo
                + " st=0x" + Integer.toHexString(st)
                + " col0=" + Integer.toHexString(colType) + ":" + colTex + "(" + cStr + ")"
                + " dep=" + Integer.toHexString(depType) + ":" + depRbo + "(" + dStr + ")");
        }

        if (st == 0x8CD5 || colTex <= 0 || depRbo <= 0 || fboFixAttempts >= 8) return;
        inFboFix = true;
        fboFixAttempts++;
        try {
            int[] di = rboInfoMap.get(Integer.valueOf(depRbo));
            if (di != null && di[1] > 0 && di[2] > 0 && mGlBindRenderbufferEXT != null && mGlRenderbufferStorageEXT != null) {
                int prevRbo = ((Integer) mGlGetInteger.invoke(null, 0x8CA7)).intValue();
                drainGlError();
                mGlBindRenderbufferEXT.invoke(null, 0x8D41, depRbo);
                mGlRenderbufferStorageEXT.invoke(null, 0x8D41, 0x81A5, di[1], di[2]);
                int err1 = mGlGetError != null ? ((Integer) mGlGetError.invoke(null)).intValue() : -1;
                int st1 = ((Integer) mCheckFboStatus.invoke(null, fbTarget)).intValue();
                mGlBindRenderbufferEXT.invoke(null, 0x8D41, prevRbo);
                trapLog("[FBO-FIX-TRY] fbo=" + fbo + " depRbo=" + depRbo + " DEPTH16 " + di[1] + "x" + di[2]
                    + " err=0x" + Integer.toHexString(err1) + " st=0x" + Integer.toHexString(st1));
                st = st1;
                if (st == 0x8CD5) return;
            }
            int[] ci = texInfoMap.get(Integer.valueOf(colTex));
            if (ci != null && ci[1] > 0 && ci[2] > 0 && ci[0] != 0x1908 && mGlBindTextureFbo != null && mGlTexImage2D != null) {
                int prevTex = ((Integer) mGlGetInteger.invoke(null, 0x8069)).intValue();
                drainGlError();
                mGlBindTextureFbo.invoke(null, 0x0DE1, colTex);
                mGlTexImage2D.invoke(null, 0x0DE1, 0, 0x1908, ci[1], ci[2], 0, 0x1908, 0x1401, null);
                int err2 = mGlGetError != null ? ((Integer) mGlGetError.invoke(null)).intValue() : -1;
                int st2 = ((Integer) mCheckFboStatus.invoke(null, fbTarget)).intValue();
                mGlBindTextureFbo.invoke(null, 0x0DE1, prevTex);
                trapLog("[FBO-FIX-TRY] fbo=" + fbo + " colTex=" + colTex + " RGBA " + ci[1] + "x" + ci[2]
                    + " err=0x" + Integer.toHexString(err2) + " st=0x" + Integer.toHexString(st2));
                st = st2;
                if (st == 0x8CD5) return;
            }
            if (mGlFramebufferRenderbufferEXT != null) {
                mGlFramebufferRenderbufferEXT.invoke(null, fbTarget, 0x8D00, 0x8D41, 0);
                int stNoDep = ((Integer) mCheckFboStatus.invoke(null, fbTarget)).intValue();
                trapLog("[FBO-FIX-PROBE] fbo=" + fbo + " withoutDepth st=0x" + Integer.toHexString(stNoDep));
                if (stNoDep != 0x8CD5) {
                    mGlFramebufferRenderbufferEXT.invoke(null, fbTarget, 0x8D00, 0x8D41, depRbo);
                }
            }
        } catch (Throwable t) {
            trapLog("[FBO-FIX] ERR: " + t);
        } finally {
            inFboFix = false;
        }
    }

    public static void glFramebufferRenderbufferEXT(int target, int attachment, int rbTarget, int rbo) {
        initFboHooks();
        try {
            if (mGlFramebufferRenderbufferEXT != null) mGlFramebufferRenderbufferEXT.invoke(null, target, attachment, rbTarget, rbo);
        } catch (Throwable t) {
            trapLog("[FBO-ATT] fbRbo invoke ERR: " + t);
        }
        checkAndTryFixFbo("fbRbo(att=0x" + Integer.toHexString(attachment) + ",rbo=" + rbo + ")", target);
    }

    public static void glFramebufferTexture2DEXT(int target, int attachment, int texTarget, int tex, int level) {
        initFboHooks();
        try {
            if (mGlFramebufferTexture2DEXT != null) mGlFramebufferTexture2DEXT.invoke(null, target, attachment, texTarget, tex, level);
        } catch (Throwable t) {
            trapLog("[FBO-ATT] fbTex invoke ERR: " + t);
        }
        checkAndTryFixFbo("fbTex(att=0x" + Integer.toHexString(attachment) + ",tex=" + tex + ")", target);
    }

    private static int alGenBufLogCount = 0;
    private static int alKillLogCount = 0;

    private static long getCurAlcCtx() {
        try {
            Class<?> alc10 = Class.forName("org.lwjgl.openal.ALC10");
            return ((Long) alc10.getMethod("alcGetCurrentContext").invoke(null)).longValue();
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static String dumpCallerStack(int maxFrames) {
        StackTraceElement[] st = Thread.currentThread().getStackTrace();
        StringBuilder sb = new StringBuilder();
        for (int i = 2; i < st.length && i < maxFrames + 2; i++) {
            sb.append("\n  at ").append(st[i]);
        }
        return sb.toString();
    }

    public static void alDestroyTrap() {
        long before = getCurAlcCtx();
        trapLog("[AL-KILL] AL.destroy() thread=" + Thread.currentThread().getName()
            + " ctxBefore=0x" + Long.toHexString(before) + dumpCallerStack(16));
        try {
            Class.forName("org.lwjgl.openal.AL").getMethod("destroy").invoke(null);
        } catch (Throwable t) {
            trapLog("[AL-KILL] AL.destroy ERR: " + t);
        }
        trapLog("[AL-KILL] AL.destroy() done ctxAfter=0x" + Long.toHexString(getCurAlcCtx()));
    }

    public static boolean alcMakeContextCurrent(long context) {
        long before = getCurAlcCtx();
        if (context == 0L || alKillLogCount < 10) {
            alKillLogCount++;
            trapLog("[AL-KILL] alcMakeContextCurrent(0x" + Long.toHexString(context)
                + ") thread=" + Thread.currentThread().getName()
                + " ctxBefore=0x" + Long.toHexString(before) + dumpCallerStack(14));
        }
        try {
            Class<?> alc10 = Class.forName("org.lwjgl.openal.ALC10");
            return ((Boolean) alc10.getMethod("alcMakeContextCurrent", long.class).invoke(null, context)).booleanValue();
        } catch (Throwable t) {
            trapLog("[AL-KILL] alcMakeContextCurrent ERR: " + t);
            return false;
        }
    }

    public static void alcDestroyContext(long context) {
        long before = getCurAlcCtx();
        trapLog("[AL-KILL] alcDestroyContext(0x" + Long.toHexString(context)
            + ") thread=" + Thread.currentThread().getName()
            + " ctxBefore=0x" + Long.toHexString(before) + dumpCallerStack(16));
        try {
            Class<?> alc10 = Class.forName("org.lwjgl.openal.ALC10");
            alc10.getMethod("alcDestroyContext", long.class).invoke(null, context);
        } catch (Throwable t) {
            trapLog("[AL-KILL] alcDestroyContext ERR: " + t);
        }
    }

    public static boolean alcCloseDevice(long device) {
        long before = getCurAlcCtx();
        trapLog("[AL-KILL] alcCloseDevice(0x" + Long.toHexString(device)
            + ") thread=" + Thread.currentThread().getName()
            + " ctxBefore=0x" + Long.toHexString(before) + dumpCallerStack(16));
        try {
            Class<?> alc10 = Class.forName("org.lwjgl.openal.ALC10");
            return ((Boolean) alc10.getMethod("alcCloseDevice", long.class).invoke(null, device)).booleanValue();
        } catch (Throwable t) {
            trapLog("[AL-KILL] alcCloseDevice ERR: " + t);
            return false;
        }
    }

    public static void alGenBuffers(java.nio.IntBuffer buffers) {
        long ctx = getCurAlcCtx();
        int pos = buffers != null ? buffers.position() : -1;
        int rem = buffers != null ? buffers.remaining() : -1;
        try {
            Class<?> al10 = Class.forName("org.lwjgl.openal.AL10");
            al10.getMethod("alGenBuffers", java.nio.IntBuffer.class).invoke(null, buffers);
        } catch (Throwable t) {
            trapLog("[AL-GENBUF] invoke ERR: " + t);
        }
        int firstId = (buffers != null && pos >= 0 && rem > 0) ? buffers.get(pos) : -1;
        int err = -1;
        try {
            Class<?> al10 = Class.forName("org.lwjgl.openal.AL10");
            err = ((Integer) al10.getMethod("alGetError").invoke(null)).intValue();
        } catch (Throwable ignored) {}
        if (alGenBufLogCount < 8 || ctx <= 0L || firstId <= 0 || err != 0) {
            alGenBufLogCount++;
            String extra = (ctx <= 0L || firstId <= 0 || err != 0) ? dumpCallerStack(12) : "";
            trapLog("[AL-GENBUF #" + alGenBufLogCount + "] thread=" + Thread.currentThread().getName()
                + " ctx=0x" + Long.toHexString(ctx) + " rem=" + rem
                + " firstId=" + firstId + " err=0x" + Integer.toHexString(err) + extra);
        }
    }

    private static boolean oaspMetaLogged = false;
    private static int lastProbeAlErr = 0;

    private static void logOpenALDeep(int sampleIdx, Object storeObj, int alSrc, Object trackLoaderObj, int alErr) {
        StringBuilder sb = new StringBuilder();
        sb.append("[AL-DEEP #").append(sampleIdx).append("] ");
        try {
            Class<?> alc10 = Class.forName("org.lwjgl.openal.ALC10");
            long ctx = ((Long) alc10.getMethod("alcGetCurrentContext").invoke(null)).longValue();
            sb.append("ctx=0x").append(Long.toHexString(ctx));
            if (ctx != 0L) {
                long dev = ((Long) alc10.getMethod("alcGetContextsDevice", long.class).invoke(null, ctx)).longValue();
                int alcErr = ((Integer) alc10.getMethod("alcGetError", long.class).invoke(null, dev)).intValue();
                sb.append(" dev=0x").append(Long.toHexString(dev)).append(" alcErr=0x").append(Integer.toHexString(alcErr));
            }
        } catch (Throwable t) {
            sb.append("alcQ=").append(t.getClass().getSimpleName());
        }
        try {
            if (alSrc > 0) {
                Class<?> al10 = Class.forName("org.lwjgl.openal.AL10");
                boolean isSrc = ((Boolean) al10.getMethod("alIsSource", int.class).invoke(null, alSrc)).booleanValue();
                int st = ((Integer) al10.getMethod("alGetSourcei", int.class, int.class).invoke(null, alSrc, 0x1010)).intValue();
                int bq = ((Integer) al10.getMethod("alGetSourcei", int.class, int.class).invoke(null, alSrc, 0x1015)).intValue();
                int bp = ((Integer) al10.getMethod("alGetSourcei", int.class, int.class).invoke(null, alSrc, 0x1016)).intValue();
                sb.append(" isSrc=").append(isSrc).append(" st=0x").append(Integer.toHexString(st))
                  .append(" bq=").append(bq).append(" bp=").append(bp);
            }
        } catch (Throwable t) {
            sb.append(" alQ=").append(t.getClass().getSimpleName());
        }
        if (trackLoaderObj instanceof Thread) {
            Thread tl = (Thread) trackLoaderObj;
            sb.append(" loader=").append(tl.getState()).append("/alive=").append(tl.isAlive());
        } else {
            sb.append(" loader=null");
        }
        if (storeObj != null) {
            try {
                java.lang.reflect.Field fStream = storeObj.getClass().getDeclaredField("stream");
                fStream.setAccessible(true);
                Object streamObj = fStream.get(storeObj);
                if (streamObj != null) {
                    java.lang.reflect.Field[] fs = streamObj.getClass().getDeclaredFields();
                    if (!oaspMetaLogged) {
                        oaspMetaLogged = true;
                        StringBuilder msb = new StringBuilder("[DEEP-OASP-META] ");
                        for (java.lang.reflect.Field f : fs) {
                            msb.append(f.getName()).append(":").append(f.getType().getSimpleName()).append(",");
                        }
                        trapLog(msb.toString());
                    }
                    sb.append(" oasp={");
                    for (java.lang.reflect.Field f : fs) {
                        Class<?> ty = f.getType();
                        if (ty == boolean.class || ty == int.class || ty == float.class || ty == long.class || ty == String.class) {
                            f.setAccessible(true);
                            sb.append(f.getName()).append("=").append(f.get(streamObj)).append(" ");
                        } else if (ty.getName().equals("java.nio.IntBuffer")) {
                            f.setAccessible(true);
                            java.nio.IntBuffer ib = (java.nio.IntBuffer) f.get(streamObj);
                            if (ib != null && ib.capacity() > 0) {
                                sb.append(f.getName()).append("[0]=").append(ib.get(0)).append(" ");
                            }
                        }
                    }
                    sb.append("}");
                } else {
                    sb.append(" oasp=null");
                }
            } catch (Throwable t) {
                sb.append(" oaspErr=").append(t.getClass().getSimpleName());
            }
        }
        trapLog(sb.toString());

        if (lastProbeAlErr == 0 && alErr != 0) {
            StringBuilder tsb = new StringBuilder("[AL-ERR-STACK] alErr=0x" + Integer.toHexString(alErr));
            java.util.Map<Thread, StackTraceElement[]> all = Thread.getAllStackTraces();
            for (java.util.Map.Entry<Thread, StackTraceElement[]> en : all.entrySet()) {
                String tn = en.getKey().getName();
                if (tn.equals("main") || tn.toLowerCase().contains("track") || tn.toLowerCase().contains("audio") || tn.toLowerCase().contains("opsu")) {
                    tsb.append("\n  [").append(tn).append(" ").append(en.getKey().getState()).append("]");
                    StackTraceElement[] st = en.getValue();
                    for (int k = 0; k < st.length && k < 6; k++) {
                        tsb.append(" <- ").append(st[k]);
                    }
                }
            }
            trapLog(tsb.toString());
        }
        lastProbeAlErr = alErr;
    }

    private static String lastDeepState = null;

    private static boolean logDeepProbe(int tick) {
        StringBuilder sb = new StringBuilder("[DEEP #").append(tick).append("]");
        Object storeObj = null, trackLoaderObj = null;
        int alSrcOut = -1, alErrOut = 0;
        String paused = "?", trackEnded = "?";
        try {
            Class<?> mcCls = Class.forName("itdelatrisu.opsu.audio.MusicController");
            if (tick == 1) {
                StringBuilder ms = new StringBuilder("[DEEP-MC-META] fields=");
                for (java.lang.reflect.Field f : mcCls.getDeclaredFields()) {
                    ms.append(f.getName()).append(':').append(f.getType().getSimpleName()).append(',');
                }
                ms.append(" methods=");
                for (java.lang.reflect.Method m : mcCls.getDeclaredMethods()) {
                    ms.append(m.getName()).append('(').append(m.getParameterTypes().length).append("),");
                }
                trapLog(ms.toString());
            }
            try {
                java.lang.reflect.Field tl = mcCls.getDeclaredField("trackLoader");
                tl.setAccessible(true);
                trackLoaderObj = tl.get(null);
            } catch (Throwable ignored) {}
            try {
                java.lang.reflect.Field te = mcCls.getDeclaredField("trackEnded");
                te.setAccessible(true);
                trackEnded = String.valueOf(te.get(null));
            } catch (Throwable ignored) {}
            for (String mn : new String[]{"getPosition"}) {
                try {
                    sb.append(" pos(T)=").append(mcCls.getMethod(mn, boolean.class).invoke(null, true));
                } catch (Throwable ignored) {}
                try {
                    sb.append(" pos(F)=").append(mcCls.getMethod(mn, boolean.class).invoke(null, false));
                } catch (Throwable ignored) {}
                try {
                    sb.append(" pos()=").append(mcCls.getMethod(mn).invoke(null));
                } catch (Throwable ignored) {}
            }
            for (java.lang.reflect.Field f : mcCls.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object v = f.get(null);
                String n = f.getName();
                if (v == null || v instanceof Boolean || v instanceof Number) {
                    sb.append(' ').append(n).append('=').append(v);
                } else if (v.getClass().getName().endsWith("Music")) {
                    sb.append(" musicObj=").append(v.getClass().getSimpleName());
                    try {
                        java.lang.reflect.Field pf = v.getClass().getDeclaredField("music");
                        pf.setAccessible(true);
                        Object ap = pf.get(v);
                        if (ap != null) {
                            for (String fn : new String[]{"playing", "done", "loop", "sourceIndex", "positionOffset"}) {
                                try {
                                    java.lang.reflect.Field sf = ap.getClass().getDeclaredField(fn);
                                    sf.setAccessible(true);
                                    sb.append(" ap.").append(fn).append('=').append(sf.get(ap));
                                } catch (Throwable ignored) {}
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable t) {
            sb.append(" mcErr=").append(t.getClass().getSimpleName());
        }
        try {
            Class<?> ssCls = Class.forName("org.newdawn.slick.openal.SoundStore");
            Object ss = ssCls.getMethod("get").invoke(null);
            storeObj = ss;
            try {
                java.lang.reflect.Field pa = ssCls.getDeclaredField("paused");
                pa.setAccessible(true);
                paused = String.valueOf(pa.get(ss));
            } catch (Throwable ignored) {}
            if (tick == 1) {
                StringBuilder sMeta = new StringBuilder("[DEEP-SS-META] ");
                for (java.lang.reflect.Field f : ssCls.getDeclaredFields()) {
                    sMeta.append(f.getName()).append(':').append(f.getType().getSimpleName()).append(',');
                }
                trapLog(sMeta.toString());
            }
            int src = -1;
            try {
                java.lang.reflect.Field fSrc = ssCls.getDeclaredField("source");
                fSrc.setAccessible(true);
                Object val = fSrc.get(ss);
                if (val instanceof Integer) src = ((Integer) val).intValue();
            } catch (Throwable ignored) {}
            if (src < 0) {
                try {
                    java.lang.reflect.Method gm = ssCls.getMethod("getSource", int.class);
                    Object val = gm.invoke(ss, 0);
                    if (val instanceof Integer) src = ((Integer) val).intValue();
                } catch (Throwable ignored) {}
            }
            alSrcOut = src;
            if (src >= 0) {
                Class<?> al = Class.forName("org.lwjgl.openal.AL10");
                int st = ((Integer) al.getMethod("alGetSourcei", int.class, int.class).invoke(null, src, 0x1010)).intValue();
                float sec = ((Float) al.getMethod("alGetSourcef", int.class, int.class).invoke(null, src, 0x1024)).floatValue();
                int err = ((Integer) al.getMethod("alGetError").invoke(null)).intValue();
                alErrOut = err;
                sb.append(" alSrc=").append(src).append(" alState=0x").append(Integer.toHexString(st))
                  .append(" alSec=").append(sec).append(" alErr=0x").append(Integer.toHexString(err));
            }
        } catch (Throwable t) {
            sb.append(" alErr=").append(t.getClass().getSimpleName());
        }
        if (tick == 1 || tick == 5) {
            try {
                Class<?> optCls = Class.forName("itdelatrisu.opsu.options.Options");
                StringBuilder ob = new StringBuilder("[DEEP-OPT #").append(tick).append("]");
                for (String mn : new String[]{"getWidth", "getHeight", "isFullscreen", "getScreenResolution"}) {
                    try { ob.append(' ').append(mn).append('=').append(optCls.getMethod(mn).invoke(null)); } catch (Throwable ignored) {}
                }
                trapLog(ob.toString());
            } catch (Throwable ignored) {}
        }
        // Tu #21 chi in khi alErr / paused / trackEnded thay doi
        String state = alErrOut + "|" + paused + "|" + trackEnded;
        boolean changed = !state.equals(lastDeepState);
        lastDeepState = state;
        if (tick > 20 && !changed) return false;
        trapLog(sb.toString());
        logOpenALDeep(tick, storeObj, alSrcOut, trackLoaderObj, alErrOut);
        return true;
    }

    private static void startRuntimeProbe() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                trapLog("[OPSU-PROBE] Probe thread started");
                try {
                    Thread.sleep(3000L);
                } catch (InterruptedException ignored) {
                }
                try {
                    StringBuilder envSb = new StringBuilder("[OPSU-PROBE] ENV:");
                    for (Map.Entry<String, String> e : new TreeMap<String, String>(System.getenv()).entrySet()) {
                        String k = e.getKey().toUpperCase();
                        if (k.startsWith("LIBGL") || k.startsWith("GL") || k.startsWith("POJAV")
                            || k.startsWith("LWJGL") || k.startsWith("SDL") || k.startsWith("EGL")) {
                            envSb.append(' ').append(e.getKey()).append('=').append(e.getValue());
                        }
                    }
                    trapLog(envSb.toString());
                } catch (Throwable ignored) {
                }

                try {
                    Class<?> disp = Class.forName("org.lwjgl.opengl.Display", false, HinaOpsuTrap.class.getClassLoader());
                    Object w = disp.getMethod("getWidth").invoke(null);
                    Object h = disp.getMethod("getHeight").invoke(null);
                    Object fs = disp.getMethod("isFullscreen").invoke(null);
                    Object dm = disp.getMethod("getDisplayMode").invoke(null);
                    Object ddm = disp.getMethod("getDesktopDisplayMode").invoke(null);
                    Object modes = disp.getMethod("getAvailableDisplayModes").invoke(null);
                    int modeCount = modes instanceof Object[] ? ((Object[]) modes).length : -1;
                    trapLog("[OPSU-PROBE] Display w=" + w + " h=" + h + " fullscreen=" + fs
                        + " mode=" + dm + " desktop=" + ddm + " modesCount=" + modeCount);
                } catch (Throwable err) {
                    trapLog("[OPSU-PROBE] Display err=" + err);
                }

                try {
                    Class<?> ren = Class.forName("org.newdawn.slick.opengl.renderer.Renderer", false, HinaOpsuTrap.class.getClassLoader());
                    Object impl = ren.getMethod("get").invoke(null);
                    trapLog("[OPSU-PROBE] SlickRenderer=" + (impl != null ? impl.getClass().getName() : "NULL"));
                } catch (Throwable ignored) {
                }

                dumpStaticFields("org.lwjgl.glfw.CallbackBridge");
                dumpStaticFields("org.lwjgl.glfw.GLFW");
                dumpStaticFields("org.lwjgl.input.Mouse");
                dumpStaticFields("org.lwjgl.opengl.Display");
                dumpOpsuFontsAndOptions();

                try {
                    Class<?> mouse = Class.forName("org.lwjgl.input.Mouse", false, HinaOpsuTrap.class.getClassLoader());
                    for (int s = 1; s <= 90; s++) {
                        boolean grabbed = Boolean.TRUE.equals(mouse.getMethod("isGrabbed").invoke(null));
                        if (grabbed && s <= 20) {
                            mouse.getMethod("setGrabbed", boolean.class).invoke(null, Boolean.FALSE);
                        }
                        boolean deepChanged = (s > 20) && logDeepProbe(s);
                        if (s <= 20 || deepChanged) {
                            Object mx = mouse.getMethod("getX").invoke(null);
                            Object my = mouse.getMethod("getY").invoke(null);
                            trapLog("[OPSU-PROBE] sample#" + s + " wasGrabbed=" + grabbed
                                + " nowGrabbed=" + mouse.getMethod("isGrabbed").invoke(null)
                                + " x=" + mx + " y=" + my);
                            logAudioProbe(s);
                        }
                        if (s <= 20) logDeepProbe(s);
                        Thread.sleep(1000L);
                    }
                    dumpOpsuFontsOnly("LATE");
                } catch (Throwable err) {
                    trapLog("[OPSU-PROBE] Mouse err=" + err);
                }
            }
        }, "HinaOpsuProbe");
        t.setDaemon(true);
        t.start();
    }

    public static void main(String[] args) throws Throwable {
        System.setProperty("sun.java2d.debugfonts", "true");
        if (args == null || args.length == 0) {
            throw new IllegalArgumentException("HinaOpsuTrap: missing mainClass");
        }
        sTrapLogPath = System.getProperty("hina.trap.log", "");
        trapLog("[OPSU-TRAP] Starting wrapper for " + args[0]);

        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                trapLog("[OPSU-TRAP] Uncaught on thread '" + t.getName() + "':\n" + stackOf(e));
            }
        });

        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            @Override
            public void run() {
                trapLog("[OPSU-TRAP] ShutdownHook fired (JVM exiting)");
            }
        }, "HinaTrapShutdown"));

        try {
            System.setSecurityManager(new SecurityManager() {
                @Override
                public void checkPermission(Permission perm) {}

                @Override
                public void checkPermission(Permission perm, Object context) {}

                @Override
                public void checkExit(int status) {
                    Throwable trace = new Throwable("System.exit(" + status + ") intercepted");
                    trapLog("[OPSU-TRAP] EXIT_CODE=" + status
                        + " thread='" + Thread.currentThread().getName() + "'\n"
                        + stackOf(trace));
                }
            });
            trapLog("[OPSU-TRAP] SecurityManager checkExit installed OK");
            try {
                final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
                Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                    public void uncaughtException(Thread t, Throwable e) {
                        StringBuilder sb = new StringBuilder();
                        sb.append("[UNCAUGHT] thread=").append(t.getName()).append(" err=").append(e);
                        StackTraceElement[] st = e.getStackTrace();
                        for (int i = 0; i < st.length && i < 12; i++) {
                            sb.append("\n  at ").append(st[i]);
                        }
                        trapLog(sb.toString());
                        if (prev != null) prev.uncaughtException(t, e);
                    }
                });
            } catch (Throwable ignored) {}
        } catch (Throwable t) {
            trapLog("[OPSU-TRAP] Failed to install SecurityManager: " + stackOf(t));
        }

        primeAndDiagnoseFreetype();

        try {
            auditLwjglRefs(System.getProperty("hina.opsu.jar", ""));
        } catch (Throwable t) {
            trapLog("[OPSU-AUDIT] Error: " + stackOf(t));
        }

        startRuntimeProbe();
        String realMain = args[0];
        String[] realArgs = Arrays.copyOfRange(args, 1, args.length);
        try {
            Class<?> cls = Class.forName(realMain);
            Method m = cls.getMethod("main", String[].class);
            m.invoke(null, (Object) realArgs);
            trapLog("[OPSU-TRAP] " + realMain + ".main() returned normally");
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getTargetException() != null ? ite.getTargetException() : ite;
            trapLog("[OPSU-TRAP] Exception in " + realMain + ".main():\n" + stackOf(cause));
            throw cause;
        } catch (Throwable t) {
            trapLog("[OPSU-TRAP] Wrapper error:\n" + stackOf(t));
            throw t;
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
        trap_file = os.path.join(src_dir, "HinaOpsuTrap.java")
        with open(src_file, "w", encoding="utf-8") as f:
            f.write(java_src)
        with open(trap_file, "w", encoding="utf-8") as f:
            f.write(trap_src)
        subprocess.run(["javac", "--release", "8", "-d", out_dir, src_file, trap_file], check=True)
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
            ensure_aligned_lwjgl3()
            fetch_modern_extras()
            generate_lwjgl34_shim_c()
            build_hina_bootstrap_jar()
            return
    print("[ERROR] Could not bundle JRE8 + GL4ES + LWJGL!")
    sys.exit(1)


if __name__ == "__main__":
    main()

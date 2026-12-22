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
    "MovTery/ZalithLauncher",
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


def decode_aarch64_cap_offset(fn_bytes):
    n = len(fn_bytes) // 4
    if n < 4:
        return None
    words = struct.unpack(f"<{n}I", fn_bytes[:n * 4])
    env_reg = None
    cap_reg = None
    loaded = {}
    for w in words:
        if (w & 0xffc00000) == 0xf9400000:
            rt = w & 0x1f
            rn = (w >> 5) & 0x1f
            imm_bytes = ((w >> 10) & 0xfff) * 8
            if rn == 0 and imm_bytes == 0 and env_reg is None:
                env_reg = rt
            elif env_reg is not None and rn == env_reg and imm_bytes == 0x18 and cap_reg is None:
                cap_reg = rt
            elif cap_reg is not None and rn == cap_reg and imm_bytes >= 0x20:
                loaded[rt] = imm_bytes
            else:
                loaded.pop(rt, None)
        if (w & 0xfffffc1f) == 0xd61f0000:
            br_reg = (w >> 5) & 0x1f
            if br_reg in loaded:
                return loaded[br_reg]
    return None


def sym_to_glcap_field(sym_name, valid_fields):
    prefix = "Java_org_lwjgl_opengl_"
    if not sym_name.startswith(prefix):
        return None
    rest = sym_name[len(prefix):]
    if "__" in rest:
        rest = rest.split("__", 1)[0]
    tmp = rest.replace("_1", "\x01")
    if "_" not in tmp:
        return None
    _, meth_raw = tmp.rsplit("_", 1)
    meth = meth_raw.replace("\x01", "_")
    if meth in valid_fields:
        return meth
    if meth.startswith("ngl") and ("gl" + meth[3:]) in valid_fields:
        return "gl" + meth[3:]
    if meth.startswith("n") and meth[1:] in valid_fields:
        return meth[1:]
    return None


def get_all_so_glcap_offsets(so_path):
    sym_offsets = {}
    max_off = 0
    try:
        sec_res = subprocess.run(["readelf", "-S", "--wide", so_path], capture_output=True, text=True)
        sym_res = subprocess.run(["readelf", "-Ws", "--wide", so_path], capture_output=True, text=True)
        if sec_res.returncode != 0 or sym_res.returncode != 0:
            return sym_offsets, 0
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

        def vaddr_to_foff(vaddr):
            for va, off, sz in sections:
                if va <= vaddr < va + sz:
                    return off + (vaddr - va)
            return None

        for ln in sym_res.stdout.splitlines():
            parts = ln.split()
            if len(parts) >= 8 and parts[6] != "UND" and parts[7].startswith("Java_org_lwjgl_opengl_"):
                sym_name = parts[7].split("@", 1)[0]
                vaddr = int(parts[1], 16)
                sym_sz = int(parts[2], 0) if parts[2].isdigit() or parts[2].startswith("0x") else 0
                foff = vaddr_to_foff(vaddr)
                if foff is None or foff + 16 > len(elf_data):
                    continue
                read_len = min(max(sym_sz, 24), 96)
                cap_off = decode_aarch64_cap_offset(elf_data[foff:foff + read_len])
                if cap_off is not None:
                    sym_offsets[sym_name] = cap_off
                    if cap_off > max_off:
                        max_off = cap_off
    except Exception:
        pass
    return sym_offsets, max_off


def compare_glcap_tables(jar_offsets, total_fields, so_sym_offsets, max_so_off):
    field_offsets = {}
    anchor_offsets = {}
    for sym_name, cap_off in so_sym_offsets.items():
        fn = sym_to_glcap_field(sym_name, jar_offsets)
        if fn and fn not in field_offsets:
            field_offsets[fn] = cap_off
        for sub_pats, field_name in GL_CAP_CHECKS:
            if field_name not in anchor_offsets:
                for sp in sub_pats:
                    if sym_name.endswith(sp) or (f"_{sp}__" in sym_name):
                        anchor_offsets[field_name] = cap_off
                        break

    anchor_match, anchor_mis = 0, 0
    for _, field_name in GL_CAP_CHECKS:
        if field_name in jar_offsets and field_name in anchor_offsets:
            if jar_offsets[field_name] == anchor_offsets[field_name]:
                anchor_match += 1
            else:
                anchor_mis += 1

    matched = 0
    mismatched = []
    for fn, soff in field_offsets.items():
        joff = jar_offsets.get(fn)
        if joff is None:
            continue
        if joff == soff:
            matched += 1
        else:
            mismatched.append((joff // 8, soff // 8, (soff - joff) // 8, fn))
    mismatched.sort()
    in_bounds = total_fields > 0 and (max_so_off // 8) < total_fields
    return {
        "matched": matched,
        "mismatched": mismatched,
        "anchor_match": anchor_match,
        "anchor_mis": anchor_mis,
        "anchor_offsets": anchor_offsets,
        "max_so_slot": max_so_off // 8,
        "total_fields": total_fields,
        "in_bounds": in_bounds,
    }


def evaluate_lwjgl_pair(jar_offsets, total_fields, jar_sha1s, required_exported_syms, so_lwjgl_path, so_gl_path):
    so_sym_offsets, max_so_off = get_all_so_glcap_offsets(so_gl_path)
    cmp_res = compare_glcap_tables(jar_offsets, total_fields, so_sym_offsets, max_so_off)
    actual_core_sha1 = file_sha1(so_lwjgl_path)
    actual_gl_sha1 = file_sha1(so_gl_path)
    sha1_core_ok = bool(jar_sha1s.get("liblwjgl.so")) and actual_core_sha1 == jar_sha1s["liblwjgl.so"]
    sha1_gl_ok = bool(jar_sha1s.get("liblwjgl_opengl.so")) and actual_gl_sha1 == jar_sha1s["liblwjgl_opengl.so"]
    so_syms = list_defined_jni_symbols(so_lwjgl_path)
    missing_sys = sorted(s for s in required_exported_syms if s not in so_syms) if required_exported_syms else []
    aligned = (
        cmp_res["matched"] >= 500
        and not cmp_res["mismatched"]
        and cmp_res["anchor_match"] >= 6
        and cmp_res["anchor_mis"] == 0
        and cmp_res["in_bounds"]
        and not missing_sys
    )
    cmp_res.update({
        "aligned": aligned,
        "sha1_exact": sha1_core_ok and sha1_gl_ok,
        "missing_sys": missing_sys,
        "actual_core_sha1": actual_core_sha1,
        "actual_gl_sha1": actual_gl_sha1,
    })
    return cmp_res


def parse_class_info(data):
    if len(data) < 10 or data[:4] != b"\xca\xfe\xba\xbe":
        return None
    pos = 8
    (cp_count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    cp = [None] * cp_count
    i = 1
    while i < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            (ln,) = struct.unpack_from(">H", data, pos)
            pos += 2
            cp[i] = ("utf8", data[pos:pos + ln].decode("utf-8", "replace"))
            pos += ln
        elif tag in (3, 4):
            pos += 4
        elif tag in (5, 6):
            pos += 8
            i += 1
        elif tag == 7:
            (ni,) = struct.unpack_from(">H", data, pos)
            pos += 2
            cp[i] = ("class", ni)
        elif tag in (8, 16, 19, 20):
            pos += 2
        elif tag in (9, 10, 11, 12):
            a, b = struct.unpack_from(">HH", data, pos)
            pos += 4
            kind = {9: "fieldref", 10: "methodref", 11: "imethodref", 12: "nat"}[tag]
            cp[i] = (kind, a, b)
        elif tag == 15:
            pos += 3
        elif tag in (17, 18):
            pos += 4
        else:
            return None
        i += 1

    def utf8(idx):
        it = cp[idx] if 0 < idx < cp_count else None
        return it[1] if it and it[0] == "utf8" else ""

    def cls_name(idx):
        it = cp[idx] if 0 < idx < cp_count else None
        return utf8(it[1]) if it and it[0] == "class" else ""

    def skip_attrs(p):
        (ac,) = struct.unpack_from(">H", data, p)
        p += 2
        for _ in range(ac):
            _, alen = struct.unpack_from(">HI", data, p)
            p += 6 + alen
        return p

    _, this_idx, super_idx, iface_cnt = struct.unpack_from(">HHHH", data, pos)
    pos += 8
    ifaces = []
    for _ in range(iface_cnt):
        (ii,) = struct.unpack_from(">H", data, pos)
        pos += 2
        cn = cls_name(ii)
        if cn:
            ifaces.append(cn)
    this_cls = cls_name(this_idx)
    super_cls = cls_name(super_idx)

    (field_cnt,) = struct.unpack_from(">H", data, pos)
    pos += 2
    def_fields = set()
    for _ in range(field_cnt):
        _, ni, di = struct.unpack_from(">HHH", data, pos)
        pos += 6
        def_fields.add((utf8(ni), utf8(di)))
        pos = skip_attrs(pos)

    (method_cnt,) = struct.unpack_from(">H", data, pos)
    pos += 2
    def_methods = set()
    for _ in range(method_cnt):
        _, ni, di = struct.unpack_from(">HHH", data, pos)
        pos += 6
        def_methods.add((utf8(ni), utf8(di)))
        pos = skip_attrs(pos)

    ref_classes, ref_methods, ref_fields = set(), set(), set()
    for it in cp:
        if not it:
            continue
        if it[0] == "class":
            cn = utf8(it[1])
            if cn and not cn.startswith("["):
                ref_classes.add(cn)
        elif it[0] in ("methodref", "imethodref"):
            cn = cls_name(it[1])
            nat = cp[it[2]] if 0 < it[2] < cp_count else None
            if cn and not cn.startswith("[") and nat and nat[0] == "nat":
                ref_methods.add((cn, utf8(nat[1]), utf8(nat[2])))
        elif it[0] == "fieldref":
            cn = cls_name(it[1])
            nat = cp[it[2]] if 0 < it[2] < cp_count else None
            if cn and not cn.startswith("[") and nat and nat[0] == "nat":
                ref_fields.add((cn, utf8(nat[1]), utf8(nat[2])))

    return {
        "this": this_cls,
        "super": super_cls,
        "ifaces": ifaces,
        "methods": def_methods,
        "fields": def_fields,
        "ref_classes": ref_classes,
        "ref_methods": ref_methods,
        "ref_fields": ref_fields,
    }


def index_jar_classes(jar_path, prefix_filter=None):
    idx = {}
    with zipfile.ZipFile(jar_path) as zf:
        for n in zf.namelist():
            if not n.endswith(".class"):
                continue
            if prefix_filter and not n.startswith(prefix_filter):
                continue
            info = parse_class_info(zf.read(n))
            if info and info["this"]:
                idx[info["this"]] = info
    return idx


def member_exists_in_hierarchy(cls_idx, cls_name, kind, name, desc, seen=None):
    if seen is None:
        seen = set()
    if not cls_name or cls_name in seen:
        return False
    seen.add(cls_name)
    info = cls_idx.get(cls_name)
    if not info:
        return False
    if (name, desc) in info[kind]:
        return True
    if info["super"] and member_exists_in_hierarchy(cls_idx, info["super"], kind, name, desc, seen):
        return True
    for iface in info["ifaces"]:
        if member_exists_in_hierarchy(cls_idx, iface, kind, name, desc, seen):
            return True
    return False


def verify_opengl_patch_links(base_jar, src_opengl_jar):
    base_idx = index_jar_classes(base_jar, "org/lwjgl/")
    new_gl_idx = index_jar_classes(src_opengl_jar, "org/lwjgl/opengl/")
    if "org/lwjgl/opengl/GLCapabilities" not in new_gl_idx:
        return ["missing org/lwjgl/opengl/GLCapabilities"]
    missing = []
    for info in new_gl_idx.values():
        for rc in info["ref_classes"]:
            if not rc.startswith("org/lwjgl/") or rc.startswith("org/lwjgl/opengl/"):
                continue
            if rc not in base_idx:
                missing.append(f"CLS {rc}")
        for rc, mn, md in info["ref_methods"]:
            if not rc.startswith("org/lwjgl/") or rc.startswith("org/lwjgl/opengl/"):
                continue
            if rc not in base_idx or mn in OBJECT_METHODS:
                continue
            if not member_exists_in_hierarchy(base_idx, rc, "methods", mn, md):
                missing.append(f"METH {rc}.{mn}{md}")
        for rc, fn, fd in info["ref_fields"]:
            if not rc.startswith("org/lwjgl/") or rc.startswith("org/lwjgl/opengl/"):
                continue
            if rc not in base_idx:
                continue
            if not member_exists_in_hierarchy(base_idx, rc, "fields", fn, fd):
                missing.append(f"FLD {rc}.{fn}:{fd}")
    for cn, info in base_idx.items():
        if cn.startswith("org/lwjgl/opengl/"):
            continue
        for rc, mn, md in info["ref_methods"]:
            if rc.startswith("org/lwjgl/opengl/") and rc in new_gl_idx and mn not in OBJECT_METHODS:
                if not member_exists_in_hierarchy(new_gl_idx, rc, "methods", mn, md):
                    missing.append(f"REV_METH {cn}->{rc}.{mn}{md}")
        for rc, fn, fd in info["ref_fields"]:
            if rc.startswith("org/lwjgl/opengl/") and rc in new_gl_idx:
                if not member_exists_in_hierarchy(new_gl_idx, rc, "fields", fn, fd):
                    missing.append(f"REV_FLD {cn}->{rc}.{fn}:{fd}")
    return sorted(set(missing))


def patch_jar_opengl_classes(target_jar, src_opengl_jar):
    keep_gl_class = False
    with zipfile.ZipFile(target_jar, "r") as zt:
        if "org/lwjgl/opengl/GL.class" in zt.namelist():
            gl_bytes = zt.read("org/lwjgl/opengl/GL.class").lower()
            if any(tok in gl_bytes for tok in (b"pojav", b"gl4es", b"fcl", b"zalith", b"libgl4es")):
                keep_gl_class = True
    if keep_gl_class:
        print("[INFO] Preserving launcher-patched org/lwjgl/opengl/GL*.class inside lwjgl-glfw-classes.jar")

    tmp_jar = target_jar + ".patched.tmp"
    replaced_cnt = 0
    with zipfile.ZipFile(target_jar, "r") as zin, zipfile.ZipFile(src_opengl_jar, "r") as zsrc, zipfile.ZipFile(tmp_jar, "w", zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            n = item.filename
            is_gl_cls = n.startswith("org/lwjgl/opengl/") and n.endswith(".class")
            is_gl_root = n == "org/lwjgl/opengl/GL.class" or n.startswith("org/lwjgl/opengl/GL$")
            if is_gl_cls and not (keep_gl_class and is_gl_root):
                continue
            zout.writestr(item, zin.read(n))
        for item in zsrc.infolist():
            n = item.filename
            if not (n.startswith("org/lwjgl/opengl/") and n.endswith(".class")):
                continue
            is_gl_root = n == "org/lwjgl/opengl/GL.class" or n.startswith("org/lwjgl/opengl/GL$")
            if keep_gl_class and is_gl_root:
                continue
            zout.writestr(n, zsrc.read(n))
            replaced_cnt += 1
    os.replace(tmp_jar, target_jar)
    return replaced_cnt


def fmt_off(val):
    return f"0x{val:x}" if val is not None else "?"


def fmt_first_shifts(mismatched):
    if not mismatched:
        return "none"
    return ", ".join(f"{fn}(jar={js}->so={ss},d{d:+d})" for js, ss, d, fn in mismatched[:5])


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


def collect_candidates_from_apk(apk_path, work_dir, tag, repo_label):
    so_dirs = []
    jar_files = []
    inventory = []
    seen_so_dirs = set()

    def register_tree(root_dir, src_prefix):
        grouped = {}
        for r, _, fs in os.walk(root_dir):
            for fn in fs:
                low = fn.lower()
                fp = os.path.join(r, fn)
                rel = os.path.relpath(fp, root_dir)
                if low.endswith(".so") and low.startswith("liblwjgl") and not any(b in rel.lower() for b in ("x86", "armeabi", "arm32", "mips")):
                    grouped.setdefault(os.path.dirname(rel), []).append(fp)
                elif low.endswith(".jar") and "lwjgl" in rel.lower() and jar_has_entry(fp, "org/lwjgl/opengl/GLCapabilities.class"):
                    jar_files.append((f"{src_prefix}:{rel}", fp))
        for grp_rel, paths in sorted(grouped.items()):
            bases = {os.path.basename(p).lower(): p for p in paths}
            if "liblwjgl.so" not in bases or "liblwjgl_opengl.so" not in bases:
                continue
            d = os.path.dirname(bases["liblwjgl.so"])
            if d in seen_so_dirs:
                continue
            if is_arm64_elf(bases["liblwjgl.so"]) and is_arm64_elf(bases["liblwjgl_opengl.so"]):
                seen_so_dirs.add(d)
                so_dirs.append((f"{src_prefix}:{grp_rel}", d, bases["liblwjgl.so"], bases["liblwjgl_opengl.so"]))

    try:
        with zipfile.ZipFile(apk_path) as zf:
            direct_so_groups = {}
            nested_archives = []
            for info in zf.infolist():
                if info.is_dir():
                    continue
                n = info.filename
                nl = n.lower()
                base = os.path.basename(nl)
                if any(k in nl for k in ("lwjgl", "graphics", "component")) and nl.endswith((".so", ".jar", ".zip", ".xz", ".gz")):
                    if len(inventory) < 12:
                        inventory.append(n)
                if nl.endswith(".so") and base.startswith("liblwjgl") and not any(b in nl for b in ("x86", "armeabi", "arm32", "mips")):
                    direct_so_groups.setdefault(os.path.dirname(n), []).append(n)
                elif nl.endswith(".jar") and "lwjgl" in nl:
                    out_j = os.path.join(work_dir, f"{tag}_jar_{len(jar_files)}.jar")
                    with zf.open(n) as s, open(out_j, "wb") as d:
                        shutil.copyfileobj(s, d)
                    if jar_has_entry(out_j, "org/lwjgl/opengl/GLCapabilities.class"):
                        jar_files.append((f"{repo_label}:{n}", out_j))
                elif (
                    nl.endswith((".zip", ".tar.xz", ".tar.gz", ".tgz"))
                    and info.file_size < 100 * 1024 * 1024
                    and any(k in nl for k in ("lwjgl", "runtime", "component", "native", "graphics"))
                    and not any(b in nl for b in ("jre", "jdk", "17", "21", "25", "x86", "arm32", "armeabi"))
                ):
                    nested_archives.append(n)

            for gi, (grp_dir, members) in enumerate(sorted(direct_so_groups.items())):
                bases = {os.path.basename(m).lower() for m in members}
                if "liblwjgl.so" not in bases or "liblwjgl_opengl.so" not in bases:
                    continue
                out_d = os.path.join(work_dir, f"{tag}_so_{gi}")
                os.makedirs(out_d, exist_ok=True)
                for m in members:
                    with zf.open(m) as s, open(os.path.join(out_d, os.path.basename(m)), "wb") as d:
                        shutil.copyfileobj(s, d)
                core_p = os.path.join(out_d, "liblwjgl.so")
                gl_p = os.path.join(out_d, "liblwjgl_opengl.so")
                if is_arm64_elf(core_p) and is_arm64_elf(gl_p):
                    seen_so_dirs.add(out_d)
                    so_dirs.append((f"{repo_label}:{grp_dir}", out_d, core_p, gl_p))

            for ni, nm in enumerate(nested_archives[:5]):
                n_out = os.path.join(work_dir, f"{tag}_nest_{ni}_{os.path.basename(nm)}")
                ext_d = os.path.join(work_dir, f"{tag}_ext_{ni}")
                os.makedirs(ext_d, exist_ok=True)
                try:
                    with zf.open(nm) as s, open(n_out, "wb") as d:
                        shutil.copyfileobj(s, d)
                    if nm.lower().endswith(".zip"):
                        with zipfile.ZipFile(n_out) as nz:
                            nz.extractall(ext_d)
                    else:
                        with tarfile.open(n_out, "r:*") as tf:
                            tf.extractall(ext_d)
                    register_tree(ext_d, f"{repo_label}/{nm}")
                except Exception as e:
                    print(f"[WARN] Nested archive {nm}: {e}")
    except Exception as e:
        print(f"[WARN] Could not inspect {repo_label}: {e}")

    if not so_dirs and inventory:
        print(f"[INFO] Inventory hints in {repo_label}: {', '.join(inventory)}")
    return so_dirs, jar_files


def ensure_aligned_lwjgl3():
    cur_jar = os.path.join(LWJGL_DIR, "lwjgl-glfw-classes.jar")
    cur_core = os.path.join(JNI_DIR, "liblwjgl.so")
    cur_gl = os.path.join(JNI_DIR, "liblwjgl_opengl.so")
    if not (os.path.exists(cur_jar) and os.path.exists(cur_core) and os.path.exists(cur_gl)):
        print("[ERROR] Missing LWJGL3 files before alignment check.")
        sys.exit(1)

    cur_ver = get_jar_lwjgl_version(cur_jar)
    cur_jar_offsets, cur_total_fields = get_all_jar_glcap_offsets(cur_jar)
    cur_jar_sha1s = read_jar_arm64_sha1s(cur_jar)
    cur_exported_sys = get_required_core_jni_syms(cur_jar) & list_defined_jni_symbols(cur_core)

    cur_ev = evaluate_lwjgl_pair(cur_jar_offsets, cur_total_fields, cur_jar_sha1s, cur_exported_sys, cur_core, cur_gl)
    print(
        f"[CHECK] Current Pojav pair v{cur_ver}: fields={cur_total_fields} maxSoSlot={cur_ev['max_so_slot']} "
        f"full={cur_ev['matched']}/{cur_ev['matched'] + len(cur_ev['mismatched'])} "
        f"anchor={cur_ev['anchor_match']}/{len(GL_CAP_CHECKS)} sha1_exact={cur_ev['sha1_exact']} "
        f"bind={fmt_off(cur_jar_offsets.get('glBindFramebuffer'))}/{fmt_off(cur_ev['anchor_offsets'].get('glBindFramebuffer'))} "
        f"bindEXT={fmt_off(cur_jar_offsets.get('glBindFramebufferEXT'))}/{fmt_off(cur_ev['anchor_offsets'].get('glBindFramebufferEXT'))} "
        f"genEXT={fmt_off(cur_jar_offsets.get('glGenFramebuffersEXT'))}/{fmt_off(cur_ev['anchor_offsets'].get('glGenFramebuffersEXT'))}"
    )
    if cur_ev["mismatched"]:
        print(f"[CHECK] First Pojav shift boundaries: {fmt_first_shifts(cur_ev['mismatched'])}")
    if cur_ev["aligned"]:
        print("[OK] Bundled LWJGL3 jar and native .so GLCapabilities offsets match 100%.")
        return

    print("[WARN] Bundled PojavLauncher LWJGL3 pair is misaligned! Running full alignment recovery...")
    best_so_only = None
    best_full_pair = None
    best_split_pair = None
    audit_rows = []
    maven_so_targets = [("PojavLauncher:jniLibs", None, cur_core, cur_gl)]
    seen_so_shas = {(cur_ev["actual_core_sha1"], cur_ev["actual_gl_sha1"])}

    with tempfile.TemporaryDirectory() as work:
        cand_idx = 0
        for repo in LWJGL_ALIGN_REPOS:
            print(f"[INFO] Scanning {repo} for aligned LWJGL3...")
            try:
                rels = api_json(f"https://api.github.com/repos/{repo}/releases?per_page=4")
            except Exception as e:
                print(f"[WARN] {repo}: {e}")
                continue
            for rel in rels[:2]:
                apks = []
                for a in rel.get("assets", []):
                    name = a["name"].lower()
                    if any(b in name for b in ("x86", "armeabi", "arm32", "debug", "ios")):
                        continue
                    if name.endswith(".apk"):
                        prio = 0 if ("arm64" in name or "aarch64" in name) else 1
                        apks.append((prio, a["name"], a["browser_download_url"]))
                apks.sort()
                for _, aname, url in apks[:1]:
                    cand_idx += 1
                    apk_path = os.path.join(work, f"dl_{cand_idx}.apk")
                    repo_label = f"{repo}/{aname}"
                    try:
                        print(f"[INFO] Downloading {aname} from {repo}...")
                        download(url, apk_path)
                    except Exception as e:
                        print(f"[WARN] Failed {aname}: {e}")
                        continue

                    so_dirs, jar_files = collect_candidates_from_apk(apk_path, work, f"c{cand_idx}", repo_label)
                    print(f"[INFO] {repo_label}: {len(so_dirs)} ARM64 liblwjgl dir(s), {len(jar_files)} GLCapabilities jar(s)")

                    for label, out_dir, core_p, gl_p in so_dirs:
                        ev = evaluate_lwjgl_pair(cur_jar_offsets, cur_total_fields, cur_jar_sha1s, cur_exported_sys, core_p, gl_p)
                        audit_rows.append(
                            f"  PASS1 {label} | core={os.path.getsize(core_p)}B gl={os.path.getsize(gl_p)}B | "
                            f"full={ev['matched']}/{ev['matched'] + len(ev['mismatched'])} "
                            f"anchor={ev['anchor_match']}/{len(GL_CAP_CHECKS)} sha1={ev['sha1_exact']} "
                            f"sysMiss={len(ev['missing_sys'])} | bindEXT={fmt_off(ev['anchor_offsets'].get('glBindFramebufferEXT'))}"
                        )
                        if ev["aligned"]:
                            score = (1 if ev["sha1_exact"] else 0, ev["matched"])
                            if best_so_only is None or score > best_so_only[0]:
                                best_so_only = (score, label, out_dir, ev)
                            if ev["sha1_exact"]:
                                copied = replace_jni_lwjgl_sos(out_dir)
                                print(f"[OK] PASS1 EXACT SHA1 MATCH from {label}! Replaced: {', '.join(copied)}")
                                return
                        sha_pair = (ev["actual_core_sha1"], ev["actual_gl_sha1"])
                        if not ev["missing_sys"] and sha_pair not in seen_so_shas and len(maven_so_targets) < 4:
                            seen_so_shas.add(sha_pair)
                            maven_so_targets.append((label, out_dir, core_p, gl_p))

                    for j_label, j_out in jar_files:
                        j_off, j_total = get_all_jar_glcap_offsets(j_out)
                        j_sha = read_jar_arm64_sha1s(j_out)
                        j_ver = get_jar_lwjgl_version(j_out)
                        is_full = jar_has_pojav_glfw(j_out)
                        j_sys = get_required_core_jni_syms(j_out) & list_defined_jni_symbols(cur_core) if is_full else cur_exported_sys
                        for s_label, out_dir, core_p, gl_p in so_dirs:
                            ev = evaluate_lwjgl_pair(j_off, j_total, j_sha, j_sys, core_p, gl_p)
                            audit_rows.append(
                                f"  PASS2 {s_label} + {j_label} (v{j_ver}, fullJar={is_full}) | "
                                f"full={ev['matched']}/{ev['matched'] + len(ev['mismatched'])} "
                                f"mis={len(ev['mismatched'])} sysMiss={len(ev['missing_sys'])} "
                                f"inBounds={ev['in_bounds']} | shifts={fmt_first_shifts(ev['mismatched'])}"
                            )
                            if not ev["aligned"]:
                                continue
                            if is_full and (not j_ver or j_ver[:2] == (3, 3)):
                                score = (1 if ev["sha1_exact"] else 0, ev["matched"])
                                if best_full_pair is None or score > best_full_pair[0]:
                                    best_full_pair = (score, f"{s_label} + {j_label}", j_out, out_dir, j_ver, ev)
                            elif not is_full:
                                link_miss = verify_opengl_patch_links(cur_jar, j_out)
                                if not link_miss:
                                    score = (1 if ev["sha1_exact"] else 0, ev["matched"])
                                    if best_split_pair is None or score > best_split_pair[0]:
                                        best_split_pair = (score, f"{s_label} + {j_label}", j_out, out_dir, j_ver, ev)
                                else:
                                    audit_rows.append(f"    -> LINK_MISS ({len(link_miss)}): {', '.join(link_miss[:6])}")

        print("[INFO] LWJGL3 alignment audit:")
        for row in audit_rows:
            print(row)

        if best_so_only is not None:
            _, label, out_dir, ev = best_so_only
            copied = replace_jni_lwjgl_sos(out_dir)
            print(f"[OK] PASS1 FULL-TABLE ALIGNED ({ev['matched']} matched, 0 mis) from {label}! Replaced: {', '.join(copied)}")
            return

        if best_full_pair is not None:
            _, label, j_out, out_dir, ver, ev = best_full_pair
            for fn in os.listdir(LWJGL_DIR):
                if fn.lower().endswith(".jar"):
                    os.remove(os.path.join(LWJGL_DIR, fn))
            dst_jar = os.path.join(LWJGL_DIR, "lwjgl-glfw-classes.jar")
            shutil.copyfile(j_out, dst_jar)
            copied = replace_jni_lwjgl_sos(out_dir)
            generate_bridge_c([dst_jar])
            print(f"[OK] PASS2 FULL-PAIR MATCH v{ver} ({ev['matched']} matched, 0 mis) from {label}! Replaced jar +: {', '.join(copied)}")
            return

        if best_split_pair is not None:
            _, label, j_out, out_dir, ver, ev = best_split_pair
            replaced = patch_jar_opengl_classes(cur_jar, j_out)
            copied = replace_jni_lwjgl_sos(out_dir)
            print(f"[OK] PASS2 SPLIT-JAR MATCH v{ver} ({ev['matched']} matched, 0 mis) from {label}! Patched {replaced} opengl classes +: {', '.join(copied)}")
            return

        print("[INFO] PASS3: Checking pure-Java org.lwjgl:lwjgl-opengl classes from Maven Central against Android ARM64 liblwjgl_opengl.so...")
        cached_so_maps = []
        for s_label, out_dir, core_p, gl_p in maven_so_targets:
            so_map, max_off = get_all_so_glcap_offsets(gl_p)
            cached_so_maps.append((s_label, out_dir, core_p, gl_p, so_map, max_off))

        for ver in MAVEN_OPENGL_CANDIDATES + MAVEN_OPENGL_AUDIT_ONLY:
            audit_only = ver in MAVEN_OPENGL_AUDIT_ONLY
            m_jar = os.path.join(work, f"lwjgl-opengl-{ver}.jar")
            url = MAVEN_LWJGL_OPENGL_URL.format(ver=ver)
            try:
                download(url, m_jar)
            except Exception as e:
                print(f"  PASS3 maven:{ver} download failed: {e}")
                continue
            j_off, j_total = get_all_jar_glcap_offsets(m_jar)
            for s_label, out_dir, core_p, gl_p, so_map, max_off in cached_so_maps:
                cmp_res = compare_glcap_tables(j_off, j_total, so_map, max_off)
                print(
                    f"  PASS3 maven:{ver} vs {s_label} | fields={j_total} maxSoSlot={cmp_res['max_so_slot']} "
                    f"full={cmp_res['matched']}/{cmp_res['matched'] + len(cmp_res['mismatched'])} "
                    f"anchor={cmp_res['anchor_match']}/{len(GL_CAP_CHECKS)} inBounds={cmp_res['in_bounds']} "
                    f"bindEXT={fmt_off(j_off.get('glBindFramebufferEXT'))}/{fmt_off(cmp_res['anchor_offsets'].get('glBindFramebufferEXT'))} | "
                    f"shifts={fmt_first_shifts(cmp_res['mismatched'])}"
                )
                if (
                    not audit_only
                    and cmp_res["matched"] >= 500
                    and not cmp_res["mismatched"]
                    and cmp_res["anchor_match"] >= 6
                    and cmp_res["anchor_mis"] == 0
                    and cmp_res["in_bounds"]
                ):
                    link_miss = verify_opengl_patch_links(cur_jar, m_jar)
                    if link_miss:
                        print(f"    -> PASS3 LINK_MISS ({len(link_miss)}): {', '.join(link_miss[:8])}")
                        continue
                    replaced = patch_jar_opengl_classes(cur_jar, m_jar)
                    if out_dir is not None:
                        copied = replace_jni_lwjgl_sos(out_dir)
                        print(f"[OK] PASS3 MAVEN-JAVA MATCH {ver} vs {s_label} ({cmp_res['matched']} matched, 0 mis)! Patched {replaced} classes +: {', '.join(copied)}")
                    else:
                        print(f"[OK] PASS3 MAVEN-JAVA MATCH {ver} vs {s_label} ({cmp_res['matched']} matched, 0 mis)! Patched {replaced} pure-Java opengl classes (kept Pojav Android .so)")
                    post_off, post_tot = get_all_jar_glcap_offsets(cur_jar)
                    post_cmp = compare_glcap_tables(post_off, post_tot, so_map, max_off)
                    if post_cmp["mismatched"] or post_cmp["anchor_mis"] or not post_cmp["in_bounds"]:
                        print(f"[ERROR] Post-patch verification failed! shifts={fmt_first_shifts(post_cmp['mismatched'])}")
                        sys.exit(1)
                    print(f"[OK] Post-patch verification passed: {post_cmp['matched']}/{post_cmp['matched']} slots match 100%.")
                    return

    print("[ERROR] No aligned LWJGL3 jar + liblwjgl*.so pair found across Android launcher APKs or Maven Central pure-Java classes!")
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
            ensure_aligned_lwjgl3()
            fetch_modern_extras()
            generate_lwjgl34_shim_c()
            build_hina_bootstrap_jar()
            return
    print("[ERROR] Could not bundle JRE8 + GL4ES + LWJGL!")
    sys.exit(1)


if __name__ == "__main__":
    main()

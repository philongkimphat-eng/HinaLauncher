#define _GNU_SOURCE
#include <jni.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>
#include <stdint.h>
#include <signal.h>
#include <limits.h>
#include <dirent.h>
#include <sys/stat.h>
#include <android/log.h>

typedef int (*JLI_Launch_func)(
    int argc, char **argv,
    int jargc, const char **jargv,
    int appclassc, const char **appclassv,
    const char *fullversion, const char *dotversion,
    const char *pname, const char *lname,
    jboolean javaargs, jboolean cpwildcard,
    jboolean javaw, jint ergo
);

static int g_log_fd = -1;

static void write_raw(const char *s) {
    if (g_log_fd >= 0 && s) {
        write(g_log_fd, s, strlen(s));
    }
}

static void write_int(int val) {
    char buf[24];
    int i = 0;
    if (val < 0) {
        write_raw("-");
        val = -val;
    }
    if (val == 0) {
        write_raw("0");
        return;
    }
    while (val > 0 && i < 20) {
        buf[i++] = (char)('0' + (val % 10));
        val /= 10;
    }
    while (i > 0) {
        char c = buf[--i];
        if (g_log_fd >= 0) write(g_log_fd, &c, 1);
    }
}

static void hina_crash_handler(int sig, siginfo_t *info, void *ucontext) {
    (void)ucontext;
    write_raw("\n[JNI-CRASH] Tien trinh bi dung boi signal=");
    write_int(sig);
    if (info) {
        write_raw(" code=");
        write_int(info->si_code);
    }
    write_raw("\n");
    if (g_log_fd >= 0) fsync(g_log_fd);
    signal(sig, SIG_DFL);
    raise(sig);
}

static void dump_latest_crash_report(void) {
    DIR *d = opendir("crash-reports");
    if (!d) return;
    struct dirent *ent;
    char newest[512] = {0};
    time_t newest_mtime = 0;
    while ((ent = readdir(d)) != NULL) {
        size_t len = strlen(ent->d_name);
        if (len < 5 || strcmp(ent->d_name + len - 4, ".txt") != 0) continue;
        char full[768];
        snprintf(full, sizeof(full), "crash-reports/%s", ent->d_name);
        struct stat st;
        if (stat(full, &st) == 0 && st.st_mtime >= newest_mtime) {
            newest_mtime = st.st_mtime;
            snprintf(newest, sizeof(newest), "%s", full);
        }
    }
    closedir(d);
    if (newest[0] == '\0') return;

    FILE *fp = fopen(newest, "r");
    if (!fp) return;
    write_raw("\n=== CRASH REPORT HEAD ===\n");
    char line[512];
    int count = 0;
    while (count < 28 && fgets(line, sizeof(line), fp)) {
        write_raw(line);
        count++;
    }
    write_raw("=== END CRASH HEAD ===\n");
    fclose(fp);
}

static void hina_atexit_hook(void) {
    dump_latest_crash_report();
    write_raw("[JNI-EXIT] Tien trinh JVM da goi exit()\n");
    if (g_log_fd >= 0) fsync(g_log_fd);
}

void hina_log_line(const char *msg) {
    __android_log_print(ANDROID_LOG_INFO, "HinaJVM", "%s", msg);
    if (g_log_fd >= 0) {
        write(g_log_fd, msg, strlen(msg));
        write(g_log_fd, "\n", 1);
    }
}

static void preload_abs(const char *path, const char *label) {
    if (!path || path[0] == '\0') return;
    if (dlopen(path, RTLD_GLOBAL | RTLD_NOW)) {
        char msg[512];
        snprintf(msg, sizeof(msg), "[GL] Nap thanh cong: %s", label);
        hina_log_line(msg);
    } else {
        char msg[512];
        snprintf(msg, sizeof(msg), "[GL-WARN] Loi nap %s: %s", label, dlerror());
        hina_log_line(msg);
    }
}

static void preload_so(const char *dir, const char *sub) {
    char path[1024];
    snprintf(path, sizeof(path), "%s/%s", dir, sub);
    if (access(path, R_OK) == 0) dlopen(path, RTLD_GLOBAL | RTLD_LAZY);
}

JNIEXPORT jint JNICALL Java_com_hinalauncher_GameBridge_launchJvm(
    JNIEnv *env, jclass clazz,
    jstring jJreHome, jstring jArchDir,
    jstring jJliPath, jstring jJvmPath,
    jstring jNativeDir, jstring jGl4esPath, jstring jOpenalPath,
    jstring jGameDir, jstring jTmpDir,
    jstring jLogPath, jobjectArray jArgs
) {
    (void)clazz;
    const char *jreHome    = (*env)->GetStringUTFChars(env, jJreHome, NULL);
    const char *archDir    = (*env)->GetStringUTFChars(env, jArchDir, NULL);
    const char *jliPath    = (*env)->GetStringUTFChars(env, jJliPath, NULL);
    const char *jvmPath    = (*env)->GetStringUTFChars(env, jJvmPath, NULL);
    const char *nativeDir  = (*env)->GetStringUTFChars(env, jNativeDir, NULL);
    const char *gl4esPath  = (*env)->GetStringUTFChars(env, jGl4esPath, NULL);
    const char *openalPath = (*env)->GetStringUTFChars(env, jOpenalPath, NULL);
    const char *gameDir    = (*env)->GetStringUTFChars(env, jGameDir, NULL);
    const char *tmpDir     = (*env)->GetStringUTFChars(env, jTmpDir, NULL);
    const char *logPath    = (*env)->GetStringUTFChars(env, jLogPath, NULL);

    g_log_fd = open(logPath, O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (g_log_fd >= 0) {
        dup2(g_log_fd, STDOUT_FILENO);
        dup2(g_log_fd, STDERR_FILENO);
        setvbuf(stdout, NULL, _IONBF, 0);
        setvbuf(stderr, NULL, _IONBF, 0);
    }

    hina_log_line("[JNI] Da vao cau noi Hina Graphic Engine 3.3!");

    char realJreBuf[PATH_MAX];
    const char *realJre = realpath(jreHome, realJreBuf) ? realJreBuf : jreHome;
    char realArchBuf[PATH_MAX];
    const char *realArch = realpath(archDir, realArchBuf) ? realArchBuf : archDir;

    char modPath[1024];
    snprintf(modPath, sizeof(modPath), "%s/lib/modules", realJre);
    int is_java17 = (access(modPath, R_OK) == 0) ? 1 : 0;

    int is_mg  = (gl4esPath && strcasestr(gl4esPath, "mobileglues") != NULL) ? 1 : 0;
    int is_ltw = (gl4esPath && strcasestr(gl4esPath, "libltw") != NULL) ? 1 : 0;
    int is_modern_gl = is_mg || is_ltw;

    unsetenv("CLASSPATH");
    unsetenv("_JAVA_LAUNCHER_DEBUG");
    setenv("JAVA_HOME", realJre, 1);
    setenv("HOME", gameDir, 1);
    setenv("TMPDIR", tmpDir, 1);
    setenv("POJAV_NATIVEDIR", nativeDir, 1);

    if (is_modern_gl) {
        char mgDir[1024];
        snprintf(mgDir, sizeof(mgDir), "%s/mobileglues", gameDir);
        mkdir(mgDir, 0755);
        setenv("POJAV_RENDERER", "opengles3", 1);
        setenv("HINA_MODERN_GL", "1", 1);
        setenv("LIBGL_ES", "3", 1);
        setenv("MG_DIR_PATH", mgDir, 1);
        unsetenv("LIBGL_GL");
        unsetenv("LIBGL_NOERROR");
    } else {
        setenv("POJAV_RENDERER", "opengles2", 1);
        setenv("LIBGL_ES", "2", 1);
        setenv("LIBGL_MIPMAP", "3", 1);
        setenv("LIBGL_NORMALIZE", "1", 1);
        setenv("LIBGL_VSYNC", "0", 1);
        setenv("LIBGL_NOINTOVLHACK", "1", 1);
        if (is_java17) {
            unsetenv("LIBGL_GL");
            setenv("HINA_MODERN_GL", "1", 1);
            setenv("LIBGL_NOERROR", "0", 1);
        } else {
            setenv("LIBGL_GL", "21", 1);
            setenv("LIBGL_NOERROR", "1", 1);
            unsetenv("HINA_MODERN_GL");
        }
    }

    if (is_java17) {
        unsetenv("LD_LIBRARY_PATH");
    } else {
        const char *oldLd = getenv("LD_LIBRARY_PATH");
        char ldBuf[4096];
        snprintf(ldBuf, sizeof(ldBuf), "%s/server:%s:%s/jli:%s/client:%s:%s",
                 realArch, realArch, realArch, realArch, nativeDir, oldLd ? oldLd : "");
        setenv("LD_LIBRARY_PATH", ldBuf, 1);
    }

    chdir(gameDir);

    char selfSo[1024];
    snprintf(selfSo, sizeof(selfSo), "%s/libpojavexec.so", nativeDir);
    dlopen(selfSo, RTLD_GLOBAL | RTLD_LAZY);
    preload_so(nativeDir, "libc++_shared.so");

    if (is_mg) {
        preload_abs(gl4esPath, "MobileGlues-OpenGL4");
    } else if (is_ltw) {
        preload_abs(gl4esPath, "LTW-OpenGL3");
    } else {
        preload_abs(gl4esPath, "GL4ES");
    }
    preload_abs(openalPath, "OpenAL");

    if (!dlopen(jvmPath, RTLD_GLOBAL | RTLD_LAZY)) {
        char err[512];
        snprintf(err, sizeof(err), "[JNI-ERR] Loi libjvm.so: %s", dlerror());
        hina_log_line(err);
        return -1;
    }
    preload_so(realArch, "libjsig.so");
    preload_so(realArch, "libjimage.so");
    preload_so(realArch, "libverify.so");
    preload_so(realArch, "libjava.so");
    preload_so(realArch, "libnet.so");
    preload_so(realArch, "libnio.so");
    preload_so(realArch, "libzip.so");
    if (is_java17) {
        preload_so(realArch, "libawt.so");
        preload_so(realArch, "libawt_headless.so");
        preload_so(realArch, "libmanagement.so");
        preload_so(realArch, "libmanagement_ext.so");
        preload_so(realArch, "libextnet.so");
        preload_so(realArch, "libprefs.so");
        preload_so(realArch, "libinstrument.so");
    }

    void *jli = dlopen(jliPath, RTLD_GLOBAL | RTLD_LAZY);
    JLI_Launch_func jli_launch = jli ? (JLI_Launch_func)dlsym(jli, "JLI_Launch") : NULL;
    if (!jli_launch) {
        hina_log_line("[JNI-ERR] Khong tim thay JLI_Launch trong libjli.so");
        return -2;
    }

    jsize argc = (*env)->GetArrayLength(env, jArgs);
    char **argv = (char **)calloc((size_t)argc + 1, sizeof(char *));
    for (jsize i = 0; i < argc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, jArgs, i);
        const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
        argv[i] = strdup(utf);
        (*env)->ReleaseStringUTFChars(env, s, utf);
        (*env)->DeleteLocalRef(env, s);
    }

    atexit(hina_atexit_hook);
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_sigaction = hina_crash_handler;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigaction(SIGABRT, &sa, NULL);
    sigaction(SIGILL, &sa, NULL);
    sigaction(SIGBUS, &sa, NULL);
    sigaction(SIGFPE, &sa, NULL);
    sigaction(SIGSYS, &sa, NULL);
    sigaction(SIGSEGV, &sa, NULL);

    hina_log_line(is_mg
        ? "[JNI] Khoi chay Minecraft voi OpenJDK 17 + MobileGlues (OpenGL 4.0)..."
        : is_ltw
            ? "[JNI] Khoi chay Minecraft voi OpenJDK 17 + LTW (OpenGL 3.2+)..."
            : is_java17
                ? "[JNI] Khoi chay Minecraft voi OpenJDK 17 + GL4ES..."
                : "[JNI] Khoi chay Minecraft voi OpenJDK 8 + GL4ES...");
    if (g_log_fd >= 0) fsync(g_log_fd);

    int rc = jli_launch(
        (int)argc, argv,
        0, NULL, 0, NULL,
        is_java17 ? "17.0-hina" : "1.8.0-hina",
        is_java17 ? "17" : "1.8",
        "java", "java",
        JNI_FALSE, JNI_FALSE, JNI_FALSE, 0
    );
    fflush(stdout);
    fflush(stderr);
    char endMsg[128];
    snprintf(endMsg, sizeof(endMsg), "[JNI] OpenJDK ket thuc voi ma: %d", rc);
    hina_log_line(endMsg);
    return rc;
}

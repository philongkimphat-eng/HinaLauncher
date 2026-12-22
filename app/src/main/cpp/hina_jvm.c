#define _GNU_SOURCE
#include <jni.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <ctype.h>
#include <unistd.h>
#include <fcntl.h>
#include <stdint.h>
#include <signal.h>
#include <ucontext.h>
#include <limits.h>
#include <dirent.h>
#include <sys/stat.h>
#include <sys/syscall.h>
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
static void *g_jvm_dl = NULL;
static void *g_gl_dl = NULL;
static char g_mg_dir[512] = {0};
static volatile sig_atomic_t g_in_crash = 0;

void *hina_get_jvm_dl(void) {
    return g_jvm_dl;
}

void *hina_get_gl_dl(void) {
    return g_gl_dl;
}

static long hina_tid_safe(void) {
    return (long)syscall(SYS_gettid);
}

static int is_valid_user_ptr(uintptr_t addr) {
    return (addr >= 0x10000000UL && addr < 0x0001000000000000UL);
}

static int contains_icase(const char *hay, const char *needle) {
    if (!hay || !needle || !needle[0]) return 0;
    size_t nlen = strlen(needle);
    for (const char *p = hay; *p; p++) {
        size_t i = 0;
        while (i < nlen && p[i] && tolower((unsigned char)p[i]) == tolower((unsigned char)needle[i])) {
            i++;
        }
        if (i == nlen) return 1;
    }
    return 0;
}

static int detect_java_major(const char *realJre) {
    char relPath[1024];
    snprintf(relPath, sizeof(relPath), "%s/release", realJre);
    FILE *fp = fopen(relPath, "r");
    if (fp) {
        char line[256];
        while (fgets(line, sizeof(line), fp)) {
            if (strncmp(line, "JAVA_VERSION=", 13) == 0) {
                const char *p = line + 13;
                while (*p == '"' || *p == ' ') p++;
                int first = atoi(p);
                if (first == 1) {
                    const char *dot = strchr(p, '.');
                    int sec = dot ? atoi(dot + 1) : 8;
                    fclose(fp);
                    return sec > 0 ? sec : 8;
                }
                if (first >= 9) {
                    fclose(fp);
                    return first;
                }
            }
        }
        fclose(fp);
    }

    if (contains_icase(realJre, "jre25") || contains_icase(realJre, "jdk25")) return 25;
    if (contains_icase(realJre, "jre21") || contains_icase(realJre, "jdk21")) return 21;
    if (contains_icase(realJre, "jre17") || contains_icase(realJre, "jdk17")) return 17;

    char modPath[1024];
    snprintf(modPath, sizeof(modPath), "%s/lib/modules", realJre);
    return (access(modPath, R_OK) == 0) ? 17 : 8;
}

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

static void write_hex(uintptr_t val) {
    static const char hex[] = "0123456789abcdef";
    char buf[20];
    buf[0] = '0';
    buf[1] = 'x';
    if (val == 0) {
        buf[2] = '0';
        if (g_log_fd >= 0) write(g_log_fd, buf, 3);
        return;
    }
    char rev[18];
    int i = 0;
    while (val > 0 && i < 16) {
        rev[i++] = hex[val & 0xFU];
        val >>= 4;
    }
    int j = 2;
    while (i > 0) {
        buf[j++] = rev[--i];
    }
    if (g_log_fd >= 0) write(g_log_fd, buf, (size_t)j);
}

static void write_crash_sym(const char *label, uintptr_t addr) {
    write_raw(label);
    write_hex(addr);
    if (addr != 0) {
        Dl_info di;
        memset(&di, 0, sizeof(di));
        if (dladdr((void *)addr, &di) != 0) {
            write_raw(" (");
            write_raw(di.dli_fname ? di.dli_fname : "?");
            write_raw("+");
            if (di.dli_fbase && addr >= (uintptr_t)di.dli_fbase) {
                write_hex(addr - (uintptr_t)di.dli_fbase);
            } else {
                write_raw("0x0");
            }
            if (di.dli_sname) {
                write_raw(" ");
                write_raw(di.dli_sname);
                if (di.dli_saddr && addr >= (uintptr_t)di.dli_saddr) {
                    write_raw("+");
                    write_hex(addr - (uintptr_t)di.dli_saddr);
                }
            }
            write_raw(")");
        }
    }
    write_raw("\n");
}

#if defined(__aarch64__)
static void write_hex32(uint32_t val) {
    static const char hex[] = "0123456789abcdef";
    char buf[8];
    for (int i = 7; i >= 0; i--) {
        buf[i] = hex[val & 0xFU];
        val >>= 4;
    }
    if (g_log_fd >= 0) write(g_log_fd, buf, 8);
}

static int parse_hex_field(const char **pp, uintptr_t *out) {
    const char *p = *pp;
    uintptr_t v = 0;
    int digits = 0;
    while (*p) {
        char c = *p;
        uintptr_t d;
        if (c >= '0' && c <= '9') d = (uintptr_t)(c - '0');
        else if (c >= 'a' && c <= 'f') d = (uintptr_t)(c - 'a' + 10);
        else if (c >= 'A' && c <= 'F') d = (uintptr_t)(c - 'A' + 10);
        else break;
        v = (v << 4) | d;
        digits++;
        p++;
    }
    if (digits == 0) return 0;
    *out = v;
    *pp = p;
    return 1;
}

static int is_range_readable(uintptr_t start, size_t len) {
    if (len == 0) return 0;
    uintptr_t end = start + len;
    if (end < start) return 0;
    int fd = open("/proc/self/maps", O_RDONLY);
    if (fd < 0) return 0;
    char buf[2048];
    size_t used = 0;
    int found = 0;
    int eof = 0;
    while (!found && !eof) {
        ssize_t r = read(fd, buf + used, sizeof(buf) - 1 - used);
        if (r <= 0) eof = 1;
        else used += (size_t)r;
        buf[used] = '\0';
        char *line = buf;
        while (1) {
            char *nl = strchr(line, '\n');
            if (!nl) {
                if (!eof || *line == '\0') break;
            } else {
                *nl = '\0';
            }
            const char *p = line;
            uintptr_t lo = 0, hi = 0;
            if (parse_hex_field(&p, &lo) && *p == '-' && (p++, parse_hex_field(&p, &hi)) && *p == ' ') {
                p++;
                if (p[0] == 'r' && start >= lo && end <= hi) {
                    found = 1;
                    break;
                }
            }
            if (!nl) break;
            line = nl + 1;
        }
        if (found || eof) break;
        size_t rem = used - (size_t)(line - buf);
        if (rem == used) {
            used = 0;
        } else if (rem > 0) {
            memmove(buf, line, rem);
            used = rem;
        } else {
            used = 0;
        }
    }
    close(fd);
    return found;
}

static void dump_code_words(const char *label, uintptr_t center, int before, int after) {
    if (!is_valid_user_ptr(center) || (center & 3UL) != 0) return;
    while (before > 0 && (center < (uintptr_t)before * 4UL ||
            !is_range_readable(center - (uintptr_t)before * 4UL, (size_t)before * 4UL))) {
        before -= 4;
    }
    if (before < 0) before = 0;
    while (after > 0 && !is_range_readable(center, (size_t)after * 4UL)) {
        after -= 4;
    }
    if (after < 0) after = 0;
    if (before == 0 && after == 0) return;
    uintptr_t start = center - (uintptr_t)before * 4UL;
    int total = before + after;
    if (!is_range_readable(start, (size_t)total * 4UL)) return;
    const uint32_t *ins = (const uint32_t *)start;
    for (int i = 0; i < total; i++) {
        uintptr_t cur = start + (uintptr_t)i * 4UL;
        if ((i % 8) == 0) {
            write_raw("[JNI-CRASH] ");
            write_raw(label);
            write_raw(" @");
            write_hex(cur);
            write_raw(":");
        }
        write_raw(cur == center ? " *" : " ");
        write_hex32(ins[i]);
        if ((i % 8) == 7 || i == total - 1) {
            write_raw("\n");
        }
    }
    if (g_log_fd >= 0) fsync(g_log_fd);
}
#endif

static void write_mobileglues_config(const char *mgDir) {
    mkdir(mgDir, 0755);
    char cfgPath[1024];
    snprintf(cfgPath, sizeof(cfgPath), "%s/config.json", mgDir);
    FILE *fp = fopen(cfgPath, "w");
    if (!fp) return;
    fputs(
        "{\n"
        "  \"enableANGLE\": 0,\n"
        "  \"enableNoError\": 0,\n"
        "  \"enableExtGL43\": 1,\n"
        "  \"enableExtComputeShader\": 1,\n"
        "  \"enableExtTimerQuery\": 1,\n"
        "  \"enableExtDirectStateAccess\": 1,\n"
        "  \"maxGlslCacheSize\": 32,\n"
        "  \"multidrawMode\": 0,\n"
        "  \"customGLVersion\": 43,\n"
        "  \"fsr1Setting\": 0\n"
        "}\n",
        fp
    );
    fclose(fp);
}

static void hina_crash_handler(int sig, siginfo_t *info, void *ucontext) {
    if (g_in_crash) {
        signal(sig, SIG_DFL);
        raise(sig);
        return;
    }
    g_in_crash = 1;

    write_raw("\n[JNI-CRASH] Tien trinh bi dung boi signal=");
    write_int(sig);
    if (info) {
        write_raw(" code=");
        write_int(info->si_code);
        write_raw(" fault=");
        write_hex((uintptr_t)info->si_addr);
    }
    write_raw(" tid=");
    write_int((int)hina_tid_safe());
    write_raw("\n");

#if defined(__aarch64__)
    if (ucontext) {
        ucontext_t *uc = (ucontext_t *)ucontext;
        uintptr_t pc = (uintptr_t)uc->uc_mcontext.pc;
        uintptr_t lr = (uintptr_t)uc->uc_mcontext.regs[30];
        uintptr_t fp = (uintptr_t)uc->uc_mcontext.regs[29];
        uintptr_t sp = (uintptr_t)uc->uc_mcontext.sp;

        write_raw("[JNI-CRASH] pc=");
        write_hex(pc);
        write_raw(" lr=");
        write_hex(lr);
        write_raw(" sp=");
        write_hex(sp);
        write_raw(" fp=");
        write_hex(fp);
        write_raw("\n");

        for (int r = 0; r < 29; r += 4) {
            write_raw("[JNI-CRASH]");
            for (int k = 0; k < 4 && (r + k) < 29; k++) {
                int idx = r + k;
                write_raw(" x");
                write_int(idx);
                write_raw("=");
                write_hex((uintptr_t)uc->uc_mcontext.regs[idx]);
            }
            write_raw("\n");
        }
        if (g_log_fd >= 0) fsync(g_log_fd);

        write_crash_sym("[JNI-CRASH] pc_sym=", pc);
        write_crash_sym("[JNI-CRASH] lr_sym=", lr);
        if (g_log_fd >= 0) fsync(g_log_fd);

        uintptr_t fp1_ret = 0;
        uintptr_t cur_fp = fp;
        for (int i = 0; i < 16; i++) {
            if (!is_valid_user_ptr(cur_fp) || (cur_fp & 7UL) != 0 || cur_fp < sp || (cur_fp - sp) > 0x10000UL) break;
            if (!is_range_readable(cur_fp, 16)) break;
            uintptr_t *frame = (uintptr_t *)cur_fp;
            uintptr_t next_fp = frame[0];
            uintptr_t ret = frame[1];
            if (is_valid_user_ptr(ret)) {
                if (i == 1) fp1_ret = ret;
                write_raw("[JNI-CRASH] fp[");
                write_int(i);
                write_raw("]=");
                write_crash_sym("", ret);
            }
            if (next_fp <= cur_fp || (next_fp - cur_fp) > 0x10000UL || (next_fp & 7UL) != 0) break;
            cur_fp = next_fp;
        }
        if (g_log_fd >= 0) fsync(g_log_fd);

        dump_code_words("code_pc", pc, 8, 8);
        dump_code_words("code_lr", lr, 8, 4);
        if (fp1_ret) dump_code_words("code_fp1", fp1_ret, 64, 16);

        if (is_valid_user_ptr(sp) && (sp & 7UL) == 0 && is_range_readable(sp, 32 * sizeof(uintptr_t))) {
            uintptr_t *sptr = (uintptr_t *)sp;
            for (int i = 0; i < 32; i += 4) {
                write_raw("[JNI-CRASH] stk_raw[");
                write_int(i);
                write_raw("]:");
                for (int k = 0; k < 4; k++) {
                    write_raw(" ");
                    write_hex(sptr[i + k]);
                }
                write_raw("\n");
            }
            if (g_log_fd >= 0) fsync(g_log_fd);
        }

        if (is_valid_user_ptr(sp) && (sp & 7UL) == 0 && is_range_readable(sp, 512 * sizeof(uintptr_t))) {
            uintptr_t *sptr = (uintptr_t *)sp;
            int adreno_hits = 0;
            int other_hits = 0;
            uintptr_t last_printed = 0;
            for (int i = 0; i < 512 && (adreno_hits < 10 || other_hits < 24); i++) {
                uintptr_t val = sptr[i];
                if (!is_valid_user_ptr(val) || val == last_printed || (val & 3UL) != 0) continue;
                Dl_info di;
                memset(&di, 0, sizeof(di));
                if (dladdr((void *)val, &di) != 0 && di.dli_fname && di.dli_fbase) {
                    int is_adreno = (strstr(di.dli_fname, "libGLESv2_adreno") != NULL);
                    if (is_adreno) {
                        if (adreno_hits >= 10) continue;
                        adreno_hits++;
                    } else {
                        if (other_hits >= 24) continue;
                        other_hits++;
                    }
                    last_printed = val;
                    write_raw("[JNI-CRASH] stk[");
                    write_int(i);
                    write_raw("]=");
                    write_hex(val);
                    write_raw(" (");
                    write_raw(di.dli_fname);
                    write_raw("+");
                    write_hex(val >= (uintptr_t)di.dli_fbase ? (val - (uintptr_t)di.dli_fbase) : 0);
                    if (di.dli_sname) {
                        write_raw(" ");
                        write_raw(di.dli_sname);
                        if (di.dli_saddr && val >= (uintptr_t)di.dli_saddr) {
                            write_raw("+");
                            write_hex(val - (uintptr_t)di.dli_saddr);
                        }
                    }
                    write_raw(")\n");
                }
            }
        }
    }
#else
    (void)ucontext;
#endif

    if (g_log_fd >= 0) fsync(g_log_fd);
    signal(sig, SIG_DFL);
    raise(sig);
}

static void dump_shader_errors(void) {
    FILE *fp = fopen("logs/latest.log", "r");
    if (!fp) return;
    char line[512];
    int printed = 0;
    while (fgets(line, sizeof(line), fp) && printed < 18) {
        if (strstr(line, "Couldn't compile") || strstr(line, "ERROR: 0:")) {
            if (printed == 0) write_raw("\n=== SHADER ERRORS (latest.log) ===\n");
            write_raw(line);
            printed++;
        }
    }
    if (printed > 0) write_raw("=== END SHADER ERRORS ===\n");
    fclose(fp);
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
    int extra_after_cause = 0;
    while (fgets(line, sizeof(line), fp)) {
        if (count < 48) {
            write_raw(line);
            count++;
            if (strncmp(line, "A detailed walkthrough", 22) == 0) {
                count = 48;
            }
        } else if (strstr(line, "Caused by:") != NULL) {
            write_raw(line);
            extra_after_cause = 8;
        } else if (extra_after_cause > 0) {
            write_raw(line);
            extra_after_cause--;
        }
    }
    write_raw("=== END CRASH HEAD ===\n");
    fclose(fp);
}

static void hina_atexit_hook(void) {
    dump_shader_errors();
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

static void *preload_abs(const char *path, const char *label) {
    if (!path || path[0] == '\0') return NULL;
    void *h = dlopen(path, RTLD_GLOBAL | RTLD_NOW);
    if (h) {
        char msg[512];
        snprintf(msg, sizeof(msg), "[GL] Nap thanh cong: %s", label);
        hina_log_line(msg);
    } else {
        char msg[512];
        snprintf(msg, sizeof(msg), "[GL-WARN] Loi nap %s: %s", label, dlerror());
        hina_log_line(msg);
    }
    return h;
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
    jstring jNativeDir, jstring jGlLibPath, jstring jOpenalPath,
    jstring jGameDir, jstring jTmpDir,
    jstring jLogPath, jobjectArray jArgs
) {
    (void)clazz;
    const char *jreHome    = (*env)->GetStringUTFChars(env, jJreHome, NULL);
    const char *archDir    = (*env)->GetStringUTFChars(env, jArchDir, NULL);
    const char *jliPath    = (*env)->GetStringUTFChars(env, jJliPath, NULL);
    const char *jvmPath    = (*env)->GetStringUTFChars(env, jJvmPath, NULL);
    const char *nativeDir  = (*env)->GetStringUTFChars(env, jNativeDir, NULL);
    const char *glLibPath  = (*env)->GetStringUTFChars(env, jGlLibPath, NULL);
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

    hina_log_line("[JNI] Da vao cau noi Hina Graphic Engine 4.2!");

    char realJreBuf[PATH_MAX];
    const char *realJre = realpath(jreHome, realJreBuf) ? realJreBuf : jreHome;
    char realArchBuf[PATH_MAX];
    const char *realArch = realpath(archDir, realArchBuf) ? realArchBuf : archDir;

    int java_major = detect_java_major(realJre);
    int is_modern_java = (java_major >= 17) ? 1 : 0;
    int is_mobileglues = contains_icase(glLibPath, "mobileglues");

    unsetenv("CLASSPATH");
    unsetenv("_JAVA_LAUNCHER_DEBUG");
    setenv("JAVA_HOME", realJre, 1);
    setenv("HOME", gameDir, 1);
    setenv("TMPDIR", tmpDir, 1);
    setenv("POJAV_ENVIRON", "1", 1);
    setenv("POJAV_NATIVEDIR", nativeDir, 1);
    setenv("DRIVER_PATH", nativeDir, 1);
    setenv("LIBGL_VSYNC", "0", 1);
    setenv("LIBGL_NOERROR", "1", 1);

    if (is_mobileglues) {
        snprintf(g_mg_dir, sizeof(g_mg_dir), "%s/MG", gameDir);
        write_mobileglues_config(g_mg_dir);
        setenv("POJAV_RENDERER", "opengles3_mobileglues", 1);
        setenv("LIBGL_ES", "3", 1);
        setenv("LIBGL_GL", "43", 1);
        setenv("MG_DIR_PATH", g_mg_dir, 1);
        setenv("MG_CUSTOM_GL_VERSION", "43", 1);
    } else {
        setenv("POJAV_RENDERER", "opengles2", 1);
        setenv("LIBGL_ES", "2", 1);
        setenv("LIBGL_MIPMAP", "3", 1);
        setenv("LIBGL_NORMALIZE", "1", 1);
        setenv("LIBGL_NOINTOVLHACK", "1", 1);
        if (is_modern_java) {
            setenv("LIBGL_GL", "32", 1);
            setenv("LIBGL_SHADERCONVERTER", "1", 1);
            setenv("force_glsl_extensions_warn", "true", 1);
            setenv("allow_higher_compat_version", "true", 1);
            setenv("allow_glsl_extension_directive_midshader", "true", 1);
        } else {
            setenv("LIBGL_GL", "21", 1);
        }
    }

    if (is_modern_java) {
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
    preload_so(nativeDir, "libfreetype.so");

    const char *glLabel = is_mobileglues
        ? "MobileGlues-GL43"
        : (is_modern_java ? "Holy-GL4ES-GL32" : "GL4ES-GL21");
    g_gl_dl = preload_abs(glLibPath, glLabel);
    preload_abs(openalPath, "OpenAL");

    g_jvm_dl = dlopen(jvmPath, RTLD_GLOBAL | RTLD_LAZY);
    if (!g_jvm_dl) {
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
    if (is_modern_java) {
        preload_so(realArch, "libfreetype.so");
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

    char startMsg[192];
    snprintf(startMsg, sizeof(startMsg), "[JNI] Khoi chay Minecraft voi OpenJDK %d + %s...", java_major, glLabel);
    hina_log_line(startMsg);
    if (g_log_fd >= 0) fsync(g_log_fd);

    char fullVer[32];
    char dotVer[16];
    if (java_major <= 8) {
        snprintf(fullVer, sizeof(fullVer), "1.8.0-hina");
        snprintf(dotVer, sizeof(dotVer), "1.8");
    } else {
        snprintf(fullVer, sizeof(fullVer), "%d.0-hina", java_major);
        snprintf(dotVer, sizeof(dotVer), "%d", java_major);
    }

    int rc = jli_launch(
        (int)argc, argv,
        0, NULL, 0, NULL,
        fullVer, dotVer,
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

/* ===== Export truc tiep de chan ids == NULL truoc khi vao libgl4es_114.so ===== */
__attribute__((visibility("default"))) void glGenFramebuffers(int n, unsigned int *ids) {
    static gen_fb_fn real_fn = NULL;
    if (!real_fn) {
        void *glDl = hina_get_gl_dl();
        if (glDl) real_fn = (gen_fb_fn)dlsym(glDl, "glGenFramebuffers");
    }
    if (!ids) {
        char msg[160];
        snprintf(msg, sizeof(msg),
            "[FBO-FIX] Chan glGenFramebuffers(n=%d, ids=NULL) tid=%ld!", n, hina_tid());
        hina_log_line(msg);
        return;
    }
    if (real_fn) real_fn(n, ids);
}

__attribute__((visibility("default"))) void glGenFramebuffersEXT(int n, unsigned int *ids) {
    static gen_fb_fn real_fn = NULL;
    if (!real_fn) {
        void *glDl = hina_get_gl_dl();
        if (glDl) real_fn = (gen_fb_fn)dlsym(glDl, "glGenFramebuffersEXT");
    }
    if (!ids) {
        char msg[160];
        snprintf(msg, sizeof(msg),
            "[FBO-FIX] Chan glGenFramebuffersEXT(n=%d, ids=NULL) tid=%ld!", n, hina_tid());
        hina_log_line(msg);
        return;
    }
    if (real_fn) real_fn(n, ids);
}

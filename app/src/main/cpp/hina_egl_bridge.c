#define _GNU_SOURCE
#include <jni.h>
#include <dlfcn.h>
#include <EGL/egl.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <pthread.h>
#include <unistd.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <time.h>
#include <sys/stat.h>
#include <sys/syscall.h>

#ifndef EGL_OPENGL_ES3_BIT
#define EGL_OPENGL_ES3_BIT 0x00000040
#endif
#ifndef EGL_CONTEXT_MAJOR_VERSION
#define EGL_CONTEXT_MAJOR_VERSION 0x3098
#endif
#ifndef EGL_CONTEXT_MINOR_VERSION
#define EGL_CONTEXT_MINOR_VERSION 0x30FB
#endif

extern void hina_log_line(const char *msg);
extern void *hina_get_jvm_dl(void);
extern void *hina_get_gl_dl(void);

typedef jint (*JNI_GetCreatedJavaVMs_fn)(JavaVM **, jsize, jsize *);
typedef const unsigned char *(*glGetString_fn)(unsigned int name);
typedef unsigned int (*glGetError_fn)(void);
typedef void (*gen_fb_fn)(int n, unsigned int *ids);
typedef void (*bind_fb_fn)(unsigned int target, unsigned int fb);
typedef void (*del_fb_fn)(int n, const unsigned int *ids);
typedef void (*gen_tex_fn)(int n, unsigned int *textures);
typedef void (*bind_tex_fn)(unsigned int target, unsigned int texture);
typedef void (*del_tex_fn)(int n, const unsigned int *textures);
typedef void (*tex_img2d_fn)(unsigned int target, int level, int internalformat, int width, int height, int border, unsigned int format, unsigned int type, const void *pixels);
typedef void (*fb_tex2d_fn)(unsigned int target, unsigned int attachment, unsigned int textarget, unsigned int texture, int level);
typedef unsigned int (*check_fb_fn)(unsigned int target);
typedef void (*clear_fn)(unsigned int mask);

static pthread_mutex_t g_egl_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow *g_window = NULL;
static int g_width = 1280;
static int g_height = 720;
static double g_cursor_x = 640.0;
static double g_cursor_y = 360.0;

static volatile int g_synced_w = 0;
static volatile int g_synced_h = 0;
static volatile int g_fb_dirty = 0;
static volatile int g_win_dirty = 0;

static EGLDisplay g_display = EGL_NO_DISPLAY;
static EGLConfig g_config = NULL;
static EGLSurface g_surface = EGL_NO_SURFACE;
static int g_first_make_current = 0;
static int g_frame_count = 0;
static int g_cfg_logged = 0;
static long g_ctx_tid = 0;
static int g_swap_started = 0;
static int g_gl_fb_logs = 0;
static int g_fbo_logs = 0;
static int g_fbo_res_logs = 0;
static int g_gpa_logs = 0;
static int g_cur_send_logs = 0;
static int g_cur_pump_logs = 0;
static int g_win_attr_logs = 0;
static int g_gl_probe_mask = 0;
static int g_diag_tex_logs = 0;
static int g_diag_f120_done = 0;
static int g_vidmode_logged = 0;
static int g_winsize_logged = 0;
static volatile int g_err_hook_hits = 0;
static volatile int g_err_trap_logs = 0;
static volatile int g_menu_click_count = 0;
static volatile int g_menu_probe_target_a = 0;
static volatile int g_menu_probe_target_b = 0;
static volatile int g_menu_probes_emitted = 0;

static volatile float g_logic_w = 0.0f;
static volatile float g_logic_h = 0.0f;
static volatile int g_scis_hook_hits = 0;
static volatile int g_scis_hook_logs = 0;
static int g_dims_last_w = 0;
static int g_dims_last_h = 0;
static float g_dims_last_lw = 0.0f;
static float g_dims_last_lh = 0.0f;
static int g_dims_find_tries = 0;
static jclass g_opsu_trap_cls = NULL;
static jfieldID g_f_surf_w = NULL;
static jfieldID g_f_surf_h = NULL;
static jfieldID g_f_logic_w = NULL;
static jfieldID g_f_logic_h = NULL;

static int hina_is_opsu_cwd(void) {
    char cwd[256];
    if (getcwd(cwd, sizeof(cwd)) != NULL && strstr(cwd, "/opsu") != NULL) return 1;
    return 0;
}

static long hina_tid(void) {
    return (long)syscall(SYS_gettid);
}

static int want_gles3(void) {
    const char *esEnv = getenv("LIBGL_ES");
    return (esEnv && esEnv[0] >= '3') ? 1 : 0;
}

static int is_raw_gl_func_name(const char *name) {
    return (name && strncmp(name, "gl", 2) == 0 && strncmp(name, "glX", 3) != 0);
}

static void log_gpa(const char *name, void *addr) {
    if (__sync_fetch_and_add(&g_gpa_logs, 1) >= 25) return;
    char msg[224];
    snprintf(msg, sizeof(msg), "[GPA] %s -> %p", name, addr);
    hina_log_line(msg);
}

static void log_gl_fallback(const char *name, const char *how, void *addr) {
    if (__sync_fetch_and_add(&g_gl_fb_logs, 1) >= 60) return;
    Dl_info di;
    memset(&di, 0, sizeof(di));
    const char *fname = "";
    if (addr && dladdr(addr, &di) && di.dli_fname) {
        fname = di.dli_fname;
    }
    char msg[320];
    if (fname[0]) {
        snprintf(msg, sizeof(msg), "[GL-FALLBACK] %s -> %s (%s)", name, how, fname);
    } else {
        snprintf(msg, sizeof(msg), "[GL-FALLBACK] %s -> %s", name, how);
    }
    hina_log_line(msg);
}

/* ===== Shader interceptor cho MobileGlues / Minecraft 26.3 ===== */
typedef void (*glShaderSource_fn)(unsigned int shader, int count, const char *const *string, const int *length);
typedef void (*glCompileShader_fn)(unsigned int shader);
typedef void (*glDeleteShader_fn)(unsigned int shader);
typedef void (*glGetShaderiv_fn)(unsigned int shader, unsigned int pname, int *params);
typedef void (*glGetShaderInfoLog_fn)(unsigned int shader, int maxLength, int *length, char *infoLog);

#define MAX_TRACKED_SHADERS 512
typedef struct {
    unsigned int id;
    char *src;
} HinaTrackedShader;

static pthread_mutex_t g_shader_lock = PTHREAD_MUTEX_INITIALIZER;
static HinaTrackedShader g_shaders[MAX_TRACKED_SHADERS];
static int g_shader_hook_logged = 0;
static int g_shader_fail_dumps = 0;

__attribute__((visibility("default"))) void *glXGetProcAddress(const unsigned char *name);
void *hina_get_proc_address(const char *name);

static void *hina_get_raw_gl_proc(const char *name) {
    if (!name || name[0] == '\0') return NULL;
    void *glDl = hina_get_gl_dl();
    if (glDl) {
        void *sym = dlsym(glDl, name);
        if (sym) return sym;

        typedef void *(*get_proc_fn)(const char *);
        static get_proc_fn s_mg_glx = NULL;
        static get_proc_fn s_mg_egl = NULL;
        static int s_mg_checked = 0;
        if (!s_mg_checked) {
            s_mg_checked = 1;
            s_mg_glx = (get_proc_fn)dlsym(glDl, "glXGetProcAddress");
            if ((void *)s_mg_glx == (void *)glXGetProcAddress) s_mg_glx = NULL;
            s_mg_egl = (get_proc_fn)dlsym(glDl, "eglGetProcAddress");
        }
        if (s_mg_glx) {
            sym = s_mg_glx(name);
            if (sym) return sym;
        }
        if (s_mg_egl) {
            sym = s_mg_egl(name);
            if (sym) {
                log_gl_fallback(name, "glDl-eglGetProcAddress", sym);
                return sym;
            }
        }
    }
    void *sym = dlsym(RTLD_DEFAULT, name);
    if (sym) {
        if (!want_gles3() && is_raw_gl_func_name(name)) {
            Dl_info di;
            memset(&di, 0, sizeof(di));
            if (dladdr(sym, &di) && di.dli_fname && strstr(di.dli_fname, "libGLES") != NULL) {
                log_gl_fallback(name, "BLOCKED-RTLD_DEFAULT-GLES", sym);
                return NULL;
            }
            log_gl_fallback(name, "RTLD_DEFAULT", sym);
        }
        return sym;
    }
    sym = (void *)eglGetProcAddress(name);
    if (sym) {
        if (!want_gles3() && is_raw_gl_func_name(name)) {
            log_gl_fallback(name, "BLOCKED-eglGetProcAddress", sym);
            return NULL;
        }
        log_gl_fallback(name, "eglGetProcAddress", sym);
        return sym;
    }
    return NULL;
}

/* ===== FBO diagnostic hooks & probe cho GL4ES / Adreno ===== */
static void log_fbo_resolve(const char *name, void *raw_addr) {
    if (__sync_fetch_and_add(&g_fbo_res_logs, 1) >= 24) return;
    char msg[192];
    snprintf(msg, sizeof(msg), "[FBO-RES] %s -> raw=%p", name, raw_addr);
    hina_log_line(msg);
}

static void log_gl4es_sym_offset(void *glDl, uintptr_t fbase, const char *name) {
    if (!glDl || !name) return;
    void *sym = dlsym(glDl, name);
    char msg[192];
    if (!sym) {
        snprintf(msg, sizeof(msg), "[GL4ES-SYM] %s = NULL", name);
    } else if (fbase && (uintptr_t)sym >= fbase) {
        snprintf(msg, sizeof(msg), "[GL4ES-SYM] %s = %p (+0x%lx)", name, sym, (unsigned long)((uintptr_t)sym - fbase));
    } else {
        snprintf(msg, sizeof(msg), "[GL4ES-SYM] %s = %p", name, sym);
    }
    hina_log_line(msg);
}

static void hina_trace_gen_fb(const char *tag, int n, unsigned int *ids, gen_fb_fn real_fn) {
    int idx = __sync_fetch_and_add(&g_fbo_logs, 1);
    if (idx < 40) {
        char msg[256];
        snprintf(msg, sizeof(msg),
            "[FBO] %s(n=%d, ids=%p) tid=%ld ctx=%p draw=%p",
            tag, n, (void *)ids, hina_tid(),
            (void *)eglGetCurrentContext(), (void *)eglGetCurrentSurface(EGL_DRAW));
        hina_log_line(msg);
    }
    if (n <= 0 || n > 4096 || !ids) {
        char msg[160];
        snprintf(msg, sizeof(msg), "[FBO-GUARD] Bo qua %s vi n=%d ids=%p", tag, n, (void *)ids);
        hina_log_line(msg);
        return;
    }
    if (real_fn) {
        real_fn(n, ids);
        if (idx < 40) {
            char msg[128];
            snprintf(msg, sizeof(msg), "[FBO] %s OK -> first_id=%u", tag, ids[0]);
            hina_log_line(msg);
        }
    }
}

static void hina_trace_bind_fb(const char *tag, unsigned int target, unsigned int fb, bind_fb_fn real_fn) {
    int idx = __sync_fetch_and_add(&g_fbo_logs, 1);
    if (idx < 40) {
        char msg[256];
        snprintf(msg, sizeof(msg),
            "[FBO] %s(target=0x%x, fb=%u) tid=%ld ctx=%p draw=%p",
            tag, target, fb, hina_tid(),
            (void *)eglGetCurrentContext(), (void *)eglGetCurrentSurface(EGL_DRAW));
        hina_log_line(msg);
    }
    if (real_fn) {
        real_fn(target, fb);
        if (idx < 40) {
            char msg[128];
            snprintf(msg, sizeof(msg), "[FBO] %s OK", tag);
            hina_log_line(msg);
        }
    }
}

static void hina_trace_del_fb(const char *tag, int n, const unsigned int *ids, del_fb_fn real_fn) {
    int idx = __sync_fetch_and_add(&g_fbo_logs, 1);
    if (idx < 40) {
        unsigned int first = (n > 0 && ids) ? ids[0] : 0;
        char msg[256];
        snprintf(msg, sizeof(msg),
            "[FBO] %s(n=%d, ids=%p, first=%u) tid=%ld ctx=%p",
            tag, n, (void *)ids, first, hina_tid(), (void *)eglGetCurrentContext());
        hina_log_line(msg);
    }
    if (n <= 0 || n > 4096 || !ids) return;
    if (real_fn) {
        real_fn(n, ids);
    }
}

static void hina_glGenFramebuffers(int n, unsigned int *ids) {
    static gen_fb_fn real_fn = NULL;
    if (!real_fn) real_fn = (gen_fb_fn)hina_get_raw_gl_proc("glGenFramebuffers");
    hina_trace_gen_fb("glGenFramebuffers", n, ids, real_fn);
}

static void hina_glGenFramebuffersEXT(int n, unsigned int *ids) {
    static gen_fb_fn real_fn = NULL;
    if (!real_fn) real_fn = (gen_fb_fn)hina_get_raw_gl_proc("glGenFramebuffersEXT");
    hina_trace_gen_fb("glGenFramebuffersEXT", n, ids, real_fn);
}

static void hina_glGenFramebuffersARB(int n, unsigned int *ids) {
    static gen_fb_fn real_fn = NULL;
    if (!real_fn) real_fn = (gen_fb_fn)hina_get_raw_gl_proc("glGenFramebuffersARB");
    hina_trace_gen_fb("glGenFramebuffersARB", n, ids, real_fn);
}

static void hina_glBindFramebuffer(unsigned int target, unsigned int fb) {
    static bind_fb_fn real_fn = NULL;
    if (!real_fn) real_fn = (bind_fb_fn)hina_get_raw_gl_proc("glBindFramebuffer");
    hina_trace_bind_fb("glBindFramebuffer", target, fb, real_fn);
}

static void hina_glBindFramebufferEXT(unsigned int target, unsigned int fb) {
    static bind_fb_fn real_fn = NULL;
    if (!real_fn) real_fn = (bind_fb_fn)hina_get_raw_gl_proc("glBindFramebufferEXT");
    hina_trace_bind_fb("glBindFramebufferEXT", target, fb, real_fn);
}

static void hina_glBindFramebufferARB(unsigned int target, unsigned int fb) {
    static bind_fb_fn real_fn = NULL;
    if (!real_fn) real_fn = (bind_fb_fn)hina_get_raw_gl_proc("glBindFramebufferARB");
    hina_trace_bind_fb("glBindFramebufferARB", target, fb, real_fn);
}

static void hina_glDeleteFramebuffers(int n, const unsigned int *ids) {
    static del_fb_fn real_fn = NULL;
    if (!real_fn) real_fn = (del_fb_fn)hina_get_raw_gl_proc("glDeleteFramebuffers");
    hina_trace_del_fb("glDeleteFramebuffers", n, ids, real_fn);
}

static void hina_glDeleteFramebuffersEXT(int n, const unsigned int *ids) {
    static del_fb_fn real_fn = NULL;
    if (!real_fn) real_fn = (del_fb_fn)hina_get_raw_gl_proc("glDeleteFramebuffersEXT");
    hina_trace_del_fb("glDeleteFramebuffersEXT", n, ids, real_fn);
}

static void probe_fbo_after_make_current(void) {
    char msg[320];
    snprintf(msg, sizeof(msg),
        "[EGL-PROBE] Start tid=%ld ctx=%p draw=%p read=%p",
        hina_tid(),
        (void *)eglGetCurrentContext(),
        (void *)eglGetCurrentSurface(EGL_DRAW),
        (void *)eglGetCurrentSurface(EGL_READ));
    hina_log_line(msg);

    void *glesDl = dlopen("libGLESv2.so", RTLD_LAZY);
    void *glDl = hina_get_gl_dl();

    gen_fb_fn gles_gen = glesDl ? (gen_fb_fn)dlsym(glesDl, "glGenFramebuffers") : NULL;
    del_fb_fn gles_del = glesDl ? (del_fb_fn)dlsym(glesDl, "glDeleteFramebuffers") : NULL;
    glGetString_fn gles_str = glesDl ? (glGetString_fn)dlsym(glesDl, "glGetString") : NULL;
    glGetError_fn gles_err = glesDl ? (glGetError_fn)dlsym(glesDl, "glGetError") : NULL;

    if (gles_str) {
        const char *ver = (const char *)gles_str(0x1F02u /* GL_VERSION */);
        const char *ren = (const char *)gles_str(0x1F01u /* GL_RENDERER */);
        snprintf(msg, sizeof(msg), "[EGL-PROBE] GLES_VER=%s | GLES_REN=%s",
            ver ? ver : "NULL", ren ? ren : "NULL");
        hina_log_line(msg);
    }

    gen_fb_fn gl4es_gen = glDl ? (gen_fb_fn)dlsym(glDl, "glGenFramebuffers") : NULL;
    del_fb_fn gl4es_del = glDl ? (del_fb_fn)dlsym(glDl, "glDeleteFramebuffers") : NULL;
    bind_fb_fn gl4es_bind = glDl ? (bind_fb_fn)dlsym(glDl, "glBindFramebuffer") : NULL;
    gen_tex_fn gl4es_gentex = glDl ? (gen_tex_fn)dlsym(glDl, "glGenTextures") : NULL;
    bind_tex_fn gl4es_bindtex = glDl ? (bind_tex_fn)dlsym(glDl, "glBindTexture") : NULL;
    del_tex_fn gl4es_deltex = glDl ? (del_tex_fn)dlsym(glDl, "glDeleteTextures") : NULL;
    tex_img2d_fn gl4es_teximg2d = glDl ? (tex_img2d_fn)dlsym(glDl, "glTexImage2D") : NULL;
    fb_tex2d_fn gl4es_fbtex2d = glDl ? (fb_tex2d_fn)dlsym(glDl, "glFramebufferTexture2D") : NULL;
    check_fb_fn gl4es_checkfb = glDl ? (check_fb_fn)dlsym(glDl, "glCheckFramebufferStatus") : NULL;
    clear_fn gl4es_clear = glDl ? (clear_fn)dlsym(glDl, "glClear") : NULL;
    glGetString_fn gl4es_str = glDl ? (glGetString_fn)dlsym(glDl, "glGetString") : NULL;

    uintptr_t gl4es_base = 0;
    if (gl4es_gen) {
        Dl_info di;
        memset(&di, 0, sizeof(di));
        if (dladdr((void *)gl4es_gen, &di) && di.dli_fbase) {
            gl4es_base = (uintptr_t)di.dli_fbase;
        }
    }
    snprintf(msg, sizeof(msg), "[EGL-PROBE] gles_gen=%p | gl4es_gen=%p | gl4es_base=%p",
        (void *)gles_gen, (void *)gl4es_gen, (void *)gl4es_base);
    hina_log_line(msg);

    if (glDl) {
        static const char *const kSyms[] = {
            "glGenFramebuffers", "glGenFramebuffersEXT", "glGenFramebuffersARB", "glGenFramebuffersOES",
            "glBindFramebuffer", "glBindFramebufferEXT", "glBindFramebufferARB", "glBindFramebufferOES",
            "glDeleteFramebuffers", "glDeleteFramebuffersEXT",
            "glFramebufferTexture2D", "glFramebufferTexture2DEXT",
            "glFramebufferRenderbuffer", "glFramebufferRenderbufferEXT",
            "glCheckFramebufferStatus", "glCheckFramebufferStatusEXT",
            "glGenRenderbuffers", "glGenRenderbuffersEXT",
            "glBindRenderbuffer", "glRenderbufferStorage", "glBlitFramebuffer",
            "glClear", "glDrawArrays", "glDrawElements", "glTexImage2D", "glFlush", "glFinish"
        };
        for (size_t i = 0; i < sizeof(kSyms) / sizeof(kSyms[0]); i++) {
            log_gl4es_sym_offset(glDl, gl4es_base, kSyms[i]);
        }
    }

    if (gles_gen) {
        unsigned int gles_fbo = 0;
        hina_log_line("[EGL-PROBE] Calling libGLESv2 glGenFramebuffers(1, &gles_fbo)...");
        gles_gen(1, &gles_fbo);
        unsigned int err = gles_err ? gles_err() : 0;
        snprintf(msg, sizeof(msg), "[EGL-PROBE] libGLESv2 glGenFramebuffers OK -> id=%u err=0x%x", gles_fbo, err);
        hina_log_line(msg);
        if (gles_fbo && gles_del) {
            gles_del(1, &gles_fbo);
        }
    }

    if (gl4es_str) {
        const char *ver = (const char *)gl4es_str(0x1F02u /* GL_VERSION */);
        const char *exts = (const char *)gl4es_str(0x1F03u /* GL_EXTENSIONS */);
        int has_ext_fbo = (exts && strstr(exts, "GL_EXT_framebuffer_object") != NULL) ? 1 : 0;
        int has_arb_fbo = (exts && strstr(exts, "GL_ARB_framebuffer_object") != NULL) ? 1 : 0;
        snprintf(msg, sizeof(msg), "[EGL-PROBE] GL4ES_VER=%s | EXT_FBO=%d | ARB_FBO=%d",
            ver ? ver : "NULL", has_ext_fbo, has_arb_fbo);
        hina_log_line(msg);
    }

    if (gl4es_gen) {
        unsigned int gl4es_fbo = 0;
        unsigned int gl4es_tex = 0;
        hina_log_line("[EGL-PROBE] Calling libgl4es glGenFramebuffers(1, &gl4es_fbo)...");
        gl4es_gen(1, &gl4es_fbo);
        snprintf(msg, sizeof(msg), "[EGL-PROBE] libgl4es glGenFramebuffers OK -> id=%u", gl4es_fbo);
        hina_log_line(msg);

        if (gl4es_fbo && gl4es_bind && gl4es_gentex && gl4es_bindtex && gl4es_teximg2d && gl4es_fbtex2d && gl4es_checkfb) {
            hina_log_line("[EGL-PROBE] Calling libgl4es glBindFramebuffer(FBO)...");
            gl4es_bind(0x8D40u /* GL_FRAMEBUFFER */, gl4es_fbo);

            hina_log_line("[EGL-PROBE] Calling libgl4es tex64 + glFramebufferTexture2D...");
            gl4es_gentex(1, &gl4es_tex);
            gl4es_bindtex(0x0DE1u /* GL_TEXTURE_2D */, gl4es_tex);
            gl4es_teximg2d(0x0DE1u, 0, 0x1908 /* GL_RGBA */, 64, 64, 0, 0x1908, 0x1401 /* GL_UNSIGNED_BYTE */, NULL);
            gl4es_fbtex2d(0x8D40u, 0x8CE0u /* GL_COLOR_ATTACHMENT0 */, 0x0DE1u, gl4es_tex, 0);

            unsigned int st = gl4es_checkfb(0x8D40u);
            snprintf(msg, sizeof(msg), "[EGL-PROBE] libgl4es glCheckFramebufferStatus -> 0x%x", st);
            hina_log_line(msg);

            if (gl4es_clear) {
                hina_log_line("[EGL-PROBE] Calling libgl4es glClear(COLOR) on FBO...");
                gl4es_clear(0x00004000u /* GL_COLOR_BUFFER_BIT */);
                hina_log_line("[EGL-PROBE] libgl4es glClear(COLOR) OK");
            }

            gl4es_bind(0x8D40u, 0);
            gl4es_bindtex(0x0DE1u, 0);
        }

        if (gl4es_tex && gl4es_deltex) gl4es_deltex(1, &gl4es_tex);
        if (gl4es_fbo && gl4es_del) gl4es_del(1, &gl4es_fbo);
    }

    hina_log_line("[EGL-PROBE] Done!");
}

static void track_shader_source(unsigned int shader, const char *src) {
    if (!src) return;
    char *copy = strdup(src);
    if (!copy) return;

    pthread_mutex_lock(&g_shader_lock);
    int free_slot = -1;
    for (int i = 0; i < MAX_TRACKED_SHADERS; i++) {
        if (g_shaders[i].id == shader) {
            free(g_shaders[i].src);
            g_shaders[i].src = copy;
            pthread_mutex_unlock(&g_shader_lock);
            return;
        }
        if (free_slot < 0 && g_shaders[i].id == 0) {
            free_slot = i;
        }
    }
    if (free_slot >= 0) {
        g_shaders[free_slot].id = shader;
        g_shaders[free_slot].src = copy;
    } else {
        free(g_shaders[0].src);
        g_shaders[0].id = shader;
        g_shaders[0].src = copy;
    }
    pthread_mutex_unlock(&g_shader_lock);
}

static char *copy_tracked_shader(unsigned int shader) {
    char *out = NULL;
    pthread_mutex_lock(&g_shader_lock);
    for (int i = 0; i < MAX_TRACKED_SHADERS; i++) {
        if (g_shaders[i].id == shader && g_shaders[i].src) {
            out = strdup(g_shaders[i].src);
            break;
        }
    }
    pthread_mutex_unlock(&g_shader_lock);
    return out;
}

static void untrack_shader(unsigned int shader) {
    pthread_mutex_lock(&g_shader_lock);
    for (int i = 0; i < MAX_TRACKED_SHADERS; i++) {
        if (g_shaders[i].id == shader) {
            free(g_shaders[i].src);
            g_shaders[i].id = 0;
            g_shaders[i].src = NULL;
            break;
        }
    }
    pthread_mutex_unlock(&g_shader_lock);
}

static void dump_failed_shader_file(unsigned int shader, const char *infoLog, const char *src, int dumpIdx) {
    mkdir("logs", 0755);
    char path[128];
    if (dumpIdx == 1) {
        snprintf(path, sizeof(path), "logs/hina_failed_shader.glsl");
    } else {
        snprintf(path, sizeof(path), "logs/hina_failed_shader_%d.glsl", dumpIdx);
    }
    FILE *fp = fopen(path, "w");
    if (fp) {
        fprintf(fp, "/* Shader ID: %u */\n", shader);
        fprintf(fp, "/* Compile Error:\n%s\n*/\n\n", infoLog ? infoLog : "(empty)");
        if (src) {
            int lineNo = 1;
            const char *p = src;
            while (*p) {
                const char *nl = strchr(p, '\n');
                size_t len = nl ? (size_t)(nl - p) : strlen(p);
                fprintf(fp, "%4d | %.*s\n", lineNo++, (int)len, p);
                if (!nl) break;
                p = nl + 1;
            }
        }
        fclose(fp);
    }

    int errLine = 0;
    if (infoLog) {
        const char *tag = strstr(infoLog, "ERROR: 0:");
        if (tag) errLine = atoi(tag + 9);
    }
    int hasUnderscoreUniform = (src && strstr(src, "_uniform") != NULL) ? 1 : 0;
    int hasInstance00 = (src && strstr(src, "_instance_00") != NULL) ? 1 : 0;
    char hdr[256];
    snprintf(
        hdr, sizeof(hdr),
        "[SHADER-DUMP] Saved %s (id=%u errLine=%d in_has__uniform=%d in_has__instance00=%d)",
        path, shader, errLine, hasUnderscoreUniform, hasInstance00
    );
    hina_log_line(hdr);

    if (src && errLine > 0) {
        int startLine = errLine > 12 ? errLine - 12 : 1;
        int endLine = errLine + 8;
        int lineNo = 1;
        const char *p = src;
        while (*p && lineNo <= endLine) {
            const char *nl = strchr(p, '\n');
            size_t len = nl ? (size_t)(nl - p) : strlen(p);
            if (lineNo >= startLine) {
                char row[320];
                snprintf(row, sizeof(row), "[GLSL %4d] %.*s", lineNo, (int)(len > 280 ? 280 : len), p);
                hina_log_line(row);
            }
            lineNo++;
            if (!nl) break;
            p = nl + 1;
        }
    }
}

static void hina_glShaderSource(unsigned int shader, int count, const char *const *strings, const int *lengths) {
    static glShaderSource_fn real_fn = NULL;
    if (!real_fn) real_fn = (glShaderSource_fn)hina_get_raw_gl_proc("glShaderSource");
    if (!real_fn) return;

    if (!g_shader_hook_logged) {
        g_shader_hook_logged = 1;
        hina_log_line("[SHADER] Hook glShaderSource da kich hoat cho MobileGlues!");
    }

    if (count <= 0 || !strings) {
        real_fn(shader, count, strings, lengths);
        return;
    }

    size_t total = 0;
    for (int i = 0; i < count; i++) {
        if (!strings[i]) continue;
        if (lengths && lengths[i] >= 0) total += (size_t)lengths[i];
        else total += strlen(strings[i]);
    }

    char *merged = (char *)malloc(total + 1);
    if (!merged) {
        real_fn(shader, count, strings, lengths);
        return;
    }

    size_t pos = 0;
    for (int i = 0; i < count; i++) {
        if (!strings[i]) continue;
        size_t chunk = (lengths && lengths[i] >= 0) ? (size_t)lengths[i] : strlen(strings[i]);
        if (chunk > 0) {
            memcpy(merged + pos, strings[i], chunk);
            pos += chunk;
        }
    }
    merged[pos] = '\0';

    track_shader_source(shader, merged);

    const char *one = merged;
    int oneLen = (int)pos;
    real_fn(shader, 1, &one, &oneLen);
    free(merged);
}

static void hina_glCompileShader(unsigned int shader) {
    static glCompileShader_fn real_compile = NULL;
    static glGetShaderiv_fn real_getiv = NULL;
    static glGetShaderInfoLog_fn real_getlog = NULL;
    if (!real_compile) real_compile = (glCompileShader_fn)hina_get_raw_gl_proc("glCompileShader");
    if (!real_compile) return;

    real_compile(shader);

    if (!real_getiv) real_getiv = (glGetShaderiv_fn)hina_get_raw_gl_proc("glGetShaderiv");
    if (!real_getlog) real_getlog = (glGetShaderInfoLog_fn)hina_get_raw_gl_proc("glGetShaderInfoLog");
    if (!real_getiv || !real_getlog) return;

    int status = 1;
    real_getiv(shader, 0x8B81u /* GL_COMPILE_STATUS */, &status);
    if (status == 0) {
        int dumpIdx = 0;
        pthread_mutex_lock(&g_shader_lock);
        if (g_shader_fail_dumps < 2) {
            g_shader_fail_dumps++;
            dumpIdx = g_shader_fail_dumps;
        }
        pthread_mutex_unlock(&g_shader_lock);

        if (dumpIdx > 0) {
            char infoLog[2048];
            memset(infoLog, 0, sizeof(infoLog));
            real_getlog(shader, (int)sizeof(infoLog) - 1, NULL, infoLog);
            char *src = copy_tracked_shader(shader);
            dump_failed_shader_file(shader, infoLog, src, dumpIdx);
            free(src);
        }
    }
}


/* ===== Diagnostic hooks: [DIAG-TEX] & [DIAG-F120] cho opsu! (GL4ES) ===== */
typedef void (*glGetIntegerv_fn)(unsigned int pname, int *params);
typedef void (*glGetBooleanv_fn)(unsigned int pname, unsigned char *params);
typedef void (*glGetFloatv_fn)(unsigned int pname, float *params);
typedef unsigned char (*glIsEnabled_fn)(unsigned int cap);
typedef unsigned char (*glIsTexture_fn)(unsigned int texture);
typedef void (*glGetTexLevelParameteriv_fn)(unsigned int target, int level, unsigned int pname, int *params);
typedef void (*glGetTexParameteriv_fn)(unsigned int target, unsigned int pname, int *params);
typedef void (*glGetTexEnviv_fn)(unsigned int target, unsigned int pname, int *params);
typedef void (*glGetTexImage_fn)(unsigned int target, int level, unsigned int format, unsigned int type, void *pixels);
typedef void (*glPixelStorei_fn)(unsigned int pname, int param);
typedef void (*glReadPixels_fn)(int x, int y, int width, int height, unsigned int format, unsigned int type, void *pixels);

static int diag_tex_format_info(unsigned int fmt, int *bpp, int *r_off, int *g_off, int *b_off, int *a_off) {
    switch (fmt) {
        case 0x1908u: /* GL_RGBA */
            *bpp = 4; *r_off = 0; *g_off = 1; *b_off = 2; *a_off = 3; return 1;
        case 0x80E1u: /* GL_BGRA */
            *bpp = 4; *r_off = 2; *g_off = 1; *b_off = 0; *a_off = 3; return 1;
        case 0x190Au: /* GL_LUMINANCE_ALPHA */
            *bpp = 2; *r_off = 0; *g_off = 0; *b_off = 0; *a_off = 1; return 1;
        case 0x1906u: /* GL_ALPHA */
            *bpp = 1; *r_off = -1; *g_off = -1; *b_off = -1; *a_off = 0; return 1;
        case 0x1907u: /* GL_RGB */
            *bpp = 3; *r_off = 0; *g_off = 1; *b_off = 2; *a_off = -1; return 1;
        case 0x1909u: /* GL_LUMINANCE */
            *bpp = 1; *r_off = 0; *g_off = 0; *b_off = 0; *a_off = -1; return 1;
        default:
            return 0;
    }
}

static void hina_glTexImage2D(
    unsigned int target, int level, int internalformat,
    int width, int height, int border,
    unsigned int format, unsigned int type, const void *pixels
) {
    static tex_img2d_fn real_fn = NULL;
    if (!real_fn) real_fn = (tex_img2d_fn)hina_get_raw_gl_proc("glTexImage2D");
    if (!real_fn) return;

    int should_log = 0;
    int hit_idx = 0;
    if (!want_gles3() && target == 0x0DE1u /* GL_TEXTURE_2D */ && level == 0 && hina_is_opsu_cwd()) {
        int cur = __sync_fetch_and_add(&g_diag_tex_logs, 1);
        if (cur < 40) {
            should_log = 1;
            hit_idx = cur + 1;
        }
    }

    int tex_id = -1, unpack_buf = 0, align = 4, row_len = 0, skip_rows = 0, skip_pix = 0;
    int r0 = -1, g0 = -1, b0 = -1, a0 = -1, a_mid = -1;
    int peek_ok = 0;
    glGetError_fn fn_err = NULL;

    if (should_log) {
        void *glDl = hina_get_gl_dl();
        glGetIntegerv_fn fn_gi = glDl ? (glGetIntegerv_fn)dlsym(glDl, "glGetIntegerv") : NULL;
        fn_err = glDl ? (glGetError_fn)dlsym(glDl, "glGetError") : NULL;
        if (fn_gi) {
            fn_gi(0x8069u /* GL_TEXTURE_BINDING_2D */, &tex_id);
            fn_gi(0x88EFu /* GL_PIXEL_UNPACK_BUFFER_BINDING */, &unpack_buf);
            fn_gi(0x0CF5u /* GL_UNPACK_ALIGNMENT */, &align);
            fn_gi(0x0CF2u /* GL_UNPACK_ROW_LENGTH */, &row_len);
            fn_gi(0x0CF3u /* GL_UNPACK_SKIP_ROWS */, &skip_rows);
            fn_gi(0x0CF4u /* GL_UNPACK_SKIP_PIXELS */, &skip_pix);
        }
        if (align != 1 && align != 2 && align != 4 && align != 8) align = 4;

        int bpp = 0, ro = -1, go = -1, bo = -1, ao = -1;
        if (pixels != NULL && unpack_buf == 0 && skip_rows == 0 && skip_pix == 0 &&
            width > 0 && height > 0 && type == 0x1401u /* GL_UNSIGNED_BYTE */ &&
            diag_tex_format_info(format, &bpp, &ro, &go, &bo, &ao)) {
            const unsigned char *p = (const unsigned char *)pixels;
            r0 = (ro >= 0) ? (int)p[ro] : -1;
            g0 = (go >= 0) ? (int)p[go] : -1;
            b0 = (bo >= 0) ? (int)p[bo] : -1;
            a0 = (ao >= 0) ? (int)p[ao] : -1;

            size_t rw = (row_len > 0) ? (size_t)row_len : (size_t)width;
            size_t row_bytes = rw * (size_t)bpp;
            if (align > 1) {
                size_t am = (size_t)(align - 1);
                row_bytes = (row_bytes + am) & ~am;
            }
            if (ao >= 0 && row_bytes > 0) {
                size_t mx = (size_t)(width / 2);
                size_t my = (size_t)(height / 2);
                size_t off = my * row_bytes + mx * (size_t)bpp + (size_t)ao;
                a_mid = (int)p[off];
            }
            peek_ok = 1;
        }
    }

    real_fn(target, level, internalformat, width, height, border, format, type, pixels);

    if (should_log) {
        unsigned int err = fn_err ? fn_err() : 0u;
        char msg[320];
        snprintf(msg, sizeof(msg),
            "[DIAG-TEX #%d] tex=%d lvl=%d ifmt=0x%x %dx%d fmt=0x%x type=0x%x ptr=%p pbo=%d peek=%d rgba0=(%d,%d,%d,%d) aMid=%d err=0x%x",
            hit_idx, tex_id, level, internalformat, width, height, format, type,
            pixels, unpack_buf, peek_ok, r0, g0, b0, a0, a_mid, err);
        hina_log_line(msg);
    }
}

static void hina_glDeleteShader(unsigned int shader) {
    static glDeleteShader_fn real_del = NULL;
    if (!real_del) real_del = (glDeleteShader_fn)hina_get_raw_gl_proc("glDeleteShader");
    untrack_shader(shader);
    if (real_del) real_del(shader);
}

typedef void (*glCap_hook_fn)(unsigned int cap);
typedef void (*glTexEnvi_fn)(unsigned int target, unsigned int pname, int param);
typedef void (*glTexParameteri_fn)(unsigned int target, unsigned int pname, int param);
typedef void (*glAlphaFunc_fn)(unsigned int func, float ref);
typedef void (*glBlendFunc_fn)(unsigned int sfactor, unsigned int dfactor);
typedef void (*glHint_fn)(unsigned int target, unsigned int mode);

static void bump_err_hook_hit(void) {
    if (g_err_hook_hits < 100000) {
        __sync_fetch_and_add(&g_err_hook_hits, 1);
    }
}

static int diag_err_trap_pre(const char *fn, unsigned int a0, unsigned int a1) {
    if (want_gles3() || !hina_is_opsu_cwd()) return 0;
    if (g_ctx_tid == 0 || hina_tid() != g_ctx_tid) return 0;
    if (g_err_trap_logs >= 30) return 0;
    static glGetError_fn s_raw_err = NULL;
    if (!s_raw_err) s_raw_err = (glGetError_fn)hina_get_raw_gl_proc("glGetError");
    if (!s_raw_err) return 0;
    unsigned int pre = s_raw_err();
    if (pre != 0u) {
        int idx = __sync_fetch_and_add(&g_err_trap_logs, 1);
        if (idx < 30) {
            char msg[192];
            snprintf(msg, sizeof(msg),
                "[GL-ERR-PRE #%d] before=%s(0x%x,0x%x) err=0x%x f=%d",
                idx + 1, fn, a0, a1, pre, g_frame_count);
            hina_log_line(msg);
        }
    }
    return 1;
}

static void diag_err_trap_post(const char *fn, unsigned int a0, unsigned int a1, int armed) {
    if (!armed || g_err_trap_logs >= 30) return;
    static glGetError_fn s_raw_err = NULL;
    if (!s_raw_err) s_raw_err = (glGetError_fn)hina_get_raw_gl_proc("glGetError");
    if (!s_raw_err) return;
    unsigned int err = s_raw_err();
    if (err != 0u) {
        int idx = __sync_fetch_and_add(&g_err_trap_logs, 1);
        if (idx < 30) {
            char msg[192];
            snprintf(msg, sizeof(msg),
                "[GL-ERR-TRAP #%d] in=%s(0x%x,0x%x) err=0x%x f=%d",
                idx + 1, fn, a0, a1, err, g_frame_count);
            hina_log_line(msg);
        }
    }
}

static void hina_glEnable_chk(unsigned int cap) {
    static glCap_hook_fn real_fn = NULL;
    if (!real_fn) real_fn = (glCap_hook_fn)hina_get_raw_gl_proc("glEnable");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glEnable", cap, 0u);
    real_fn(cap);
    diag_err_trap_post("glEnable", cap, 0u, armed);
}

static void hina_glDisable_chk(unsigned int cap) {
    static glCap_hook_fn real_fn = NULL;
    if (!real_fn) real_fn = (glCap_hook_fn)hina_get_raw_gl_proc("glDisable");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glDisable", cap, 0u);
    real_fn(cap);
    diag_err_trap_post("glDisable", cap, 0u, armed);
}

static void hina_glGetIntegerv_chk(unsigned int pname, int *params) {
    static glGetIntegerv_fn real_fn = NULL;
    if (!real_fn) real_fn = (glGetIntegerv_fn)hina_get_raw_gl_proc("glGetIntegerv");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glGetIntegerv", pname, 0u);
    real_fn(pname, params);
    diag_err_trap_post("glGetIntegerv", pname, 0u, armed);
}

static void hina_glTexEnvi_chk(unsigned int target, unsigned int pname, int param) {
    static glTexEnvi_fn real_fn = NULL;
    if (!real_fn) real_fn = (glTexEnvi_fn)hina_get_raw_gl_proc("glTexEnvi");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glTexEnvi", target, pname);
    real_fn(target, pname, param);
    diag_err_trap_post("glTexEnvi", target, pname, armed);
}

static void hina_glTexParameteri_chk(unsigned int target, unsigned int pname, int param) {
    static glTexParameteri_fn real_fn = NULL;
    if (!real_fn) real_fn = (glTexParameteri_fn)hina_get_raw_gl_proc("glTexParameteri");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glTexParameteri", target, pname);
    real_fn(target, pname, param);
    diag_err_trap_post("glTexParameteri", target, pname, armed);
}

static void hina_glAlphaFunc_chk(unsigned int func, float ref) {
    static glAlphaFunc_fn real_fn = NULL;
    if (!real_fn) real_fn = (glAlphaFunc_fn)hina_get_raw_gl_proc("glAlphaFunc");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glAlphaFunc", func, 0u);
    real_fn(func, ref);
    diag_err_trap_post("glAlphaFunc", func, 0u, armed);
}

static void hina_glBlendFunc_chk(unsigned int sfactor, unsigned int dfactor) {
    static glBlendFunc_fn real_fn = NULL;
    if (!real_fn) real_fn = (glBlendFunc_fn)hina_get_raw_gl_proc("glBlendFunc");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glBlendFunc", sfactor, dfactor);
    real_fn(sfactor, dfactor);
    diag_err_trap_post("glBlendFunc", sfactor, dfactor, armed);
}

static void hina_glHint_chk(unsigned int target, unsigned int mode) {
    static glHint_fn real_fn = NULL;
    if (!real_fn) real_fn = (glHint_fn)hina_get_raw_gl_proc("glHint");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glHint", target, mode);
    real_fn(target, mode);
    diag_err_trap_post("glHint", target, mode, armed);
}

static void hina_glPixelStorei_chk(unsigned int pname, int param) {
    static glPixelStorei_fn real_fn = NULL;
    if (!real_fn) real_fn = (glPixelStorei_fn)hina_get_raw_gl_proc("glPixelStorei");
    if (!real_fn) return;
    bump_err_hook_hit();
    int armed = diag_err_trap_pre("glPixelStorei", pname, (unsigned int)param);
    real_fn(pname, param);
    diag_err_trap_post("glPixelStorei", pname, (unsigned int)param, armed);
}

typedef void (*glScissor_hook_fn)(int x, int y, int width, int height);

static void hina_glScissor_chk(int x, int y, int width, int height) {
    static glScissor_hook_fn real_fn = NULL;
    if (!real_fn) real_fn = (glScissor_hook_fn)hina_get_raw_gl_proc("glScissor");
    if (!real_fn) return;
    if (g_scis_hook_hits < 100000) {
        __sync_fetch_and_add(&g_scis_hook_hits, 1);
    }
    if (!want_gles3() && hina_is_opsu_cwd()) {
        int idx = __sync_fetch_and_add(&g_scis_hook_logs, 1);
        if (idx < 6) {
            char msg[160];
            snprintf(msg, sizeof(msg),
                "[SCIS-C-HOOK #%d] (%d,%d,%d,%d) logic=%.1fx%.1f surf=%dx%d",
                idx + 1, x, y, width, height,
                (double)g_logic_w, (double)g_logic_h, g_width, g_height);
            hina_log_line(msg);
        }
    }
    real_fn(x, y, width, height);
}

/* ===== Dong bo kich thuoc cua so vao CallbackBridge / GLFW ben trong JVM ===== */
void hina_sync_glfw_window_size(JNIEnv *env) {
    static __thread int t_in_sync = 0;
    static jclass s_glfw_cls = NULL;
    static jfieldID s_fw = NULL, s_fh = NULL, s_fvm = NULL, s_fready = NULL;
    static jmethodID s_mchg = NULL, s_vm_w = NULL, s_vm_h = NULL;
    static int s_last_w = 0, s_last_h = 0, s_last_ready = -1, s_last_vm_seen = -1;
    static int s_tries = 0;

    if (!env || t_in_sync) return;
    int w = g_width;
    int h = g_height;
    if (w <= 0 || h <= 0) return;

    t_in_sync = 1;

    if (!s_glfw_cls) {
        jclass local = (*env)->FindClass(env, "org/lwjgl/glfw/GLFW");
        if (!local || (*env)->ExceptionCheck(env)) {
            if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
            if (local) (*env)->DeleteLocalRef(env, local);
            t_in_sync = 0;
            return;
        }
        s_glfw_cls = (jclass)(*env)->NewGlobalRef(env, local);
        (*env)->DeleteLocalRef(env, local);
        if (!s_glfw_cls) {
            t_in_sync = 0;
            return;
        }

        s_fw = (*env)->GetStaticFieldID(env, s_glfw_cls, "mGLFWWindowWidth", "I");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_fw = NULL; }

        s_fh = (*env)->GetStaticFieldID(env, s_glfw_cls, "mGLFWWindowHeight", "I");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_fh = NULL; }

        s_fvm = (*env)->GetStaticFieldID(env, s_glfw_cls, "mGLFWVideoMode", "Lorg/lwjgl/glfw/GLFWVidMode;");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_fvm = NULL; }

        s_fready = (*env)->GetStaticFieldID(env, s_glfw_cls, "isGLFWReady", "Z");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_fready = NULL; }

        s_mchg = (*env)->GetStaticMethodID(env, s_glfw_cls, "internalChangeMonitorSize", "(II)V");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_mchg = NULL; }
    }

    int ready = -1;
    if (s_fready) {
        ready = (*env)->GetStaticBooleanField(env, s_glfw_cls, s_fready) ? 1 : 0;
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); ready = -1; }
    }

    jobject vm = NULL;
    int vm_w = -1, vm_h = -1;
    if (s_fvm) {
        vm = (*env)->GetStaticObjectField(env, s_glfw_cls, s_fvm);
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); vm = NULL; }
        if (vm) {
            if (!s_vm_w || !s_vm_h) {
                jclass vm_cls = (*env)->GetObjectClass(env, vm);
                if (vm_cls) {
                    s_vm_w = (*env)->GetMethodID(env, vm_cls, "width", "()I");
                    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_vm_w = NULL; }
                    s_vm_h = (*env)->GetMethodID(env, vm_cls, "height", "()I");
                    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_vm_h = NULL; }
                    (*env)->DeleteLocalRef(env, vm_cls);
                }
            }
            if (s_vm_w && s_vm_h) {
                vm_w = (int)(*env)->CallIntMethod(env, vm, s_vm_w);
                if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); vm_w = -1; }
                vm_h = (int)(*env)->CallIntMethod(env, vm, s_vm_h);
                if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); vm_h = -1; }
            }
        }
    }

    int vm_seen = vm ? 1 : 0;
    if (w != s_last_w || h != s_last_h || ready != s_last_ready || vm_seen != s_last_vm_seen) {
        s_tries = 0;
        s_last_w = w;
        s_last_h = h;
        s_last_ready = ready;
        s_last_vm_seen = vm_seen;
    }

    int vm_ok = (vm && vm_w == w && vm_h == h);
    if (vm_ok || s_tries >= 3) {
        if (vm) (*env)->DeleteLocalRef(env, vm);
        t_in_sync = 0;
        return;
    }
    s_tries++;

    int bef_w = vm_w, bef_h = vm_h;
    if (vm) {
        (*env)->DeleteLocalRef(env, vm);
        vm = NULL;
    }

    if (s_fw) (*env)->SetStaticIntField(env, s_glfw_cls, s_fw, (jint)w);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (s_fh) (*env)->SetStaticIntField(env, s_glfw_cls, s_fh, (jint)h);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);

    int chg_err = 0;
    if (s_mchg) {
        (*env)->CallStaticVoidMethod(env, s_glfw_cls, s_mchg, (jint)w, (jint)h);
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionClear(env);
            chg_err = 1;
        }
    }

    int aft_w = -1, aft_h = -1;
    if (s_fvm) {
        jobject vm2 = (*env)->GetStaticObjectField(env, s_glfw_cls, s_fvm);
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); vm2 = NULL; }
        if (vm2) {
            if (!s_vm_w || !s_vm_h) {
                jclass vm_cls = (*env)->GetObjectClass(env, vm2);
                if (vm_cls) {
                    s_vm_w = (*env)->GetMethodID(env, vm_cls, "width", "()I");
                    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_vm_w = NULL; }
                    s_vm_h = (*env)->GetMethodID(env, vm_cls, "height", "()I");
                    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); s_vm_h = NULL; }
                    (*env)->DeleteLocalRef(env, vm_cls);
                }
            }
            if (s_vm_w && s_vm_h) {
                aft_w = (int)(*env)->CallIntMethod(env, vm2, s_vm_w);
                if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); aft_w = -1; }
                aft_h = (int)(*env)->CallIntMethod(env, vm2, s_vm_h);
                if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); aft_h = -1; }
            }
            (*env)->DeleteLocalRef(env, vm2);
        }
    }

    char logbuf[256];
    snprintf(logbuf, sizeof(logbuf),
             "[EGL-SYNC] req=%dx%d ready=%d try=%d chg=%d err=%d vm=%dx%d->%dx%d",
             w, h, ready, s_tries, s_mchg ? 1 : 0, chg_err, bef_w, bef_h, aft_w, aft_h);
    hina_log_line(logbuf);

    t_in_sync = 0;
}

static void hina_sync_glfw_from_c(void) {
    if (g_synced_w == g_width && g_synced_h == g_height) return;
    void *jvmDl = hina_get_jvm_dl();
    if (!jvmDl) return;
    JNI_GetCreatedJavaVMs_fn getVms = (JNI_GetCreatedJavaVMs_fn)dlsym(jvmDl, "JNI_GetCreatedJavaVMs");
    if (!getVms) return;
    JavaVM *vms[2] = { NULL, NULL };
    jsize n = 0;
    if (getVms(vms, 2, &n) == JNI_OK && n > 0 && vms[0]) {
        JNIEnv *env = NULL;
        if ((*vms[0])->GetEnv(vms[0], (void **)&env, JNI_VERSION_1_6) == JNI_OK && env) {
            hina_sync_glfw_window_size(env);
        }
    }
}

static void hina_sync_opsu_dims(void) {
    if (!hina_is_opsu_cwd()) return;
    int w = g_width;
    int h = g_height;
    float lw = g_logic_w;
    float lh = g_logic_h;
    if (w <= 0 || h <= 0 || lw <= 1.0f || lh <= 1.0f) return;

    if (w == g_dims_last_w && h == g_dims_last_h &&
        lw == g_dims_last_lw && lh == g_dims_last_lh &&
        g_opsu_trap_cls != NULL) {
        return;
    }
    if (g_opsu_trap_cls == NULL && g_dims_find_tries >= 4) return;

    void *jvmDl = hina_get_jvm_dl();
    if (!jvmDl) return;
    JNI_GetCreatedJavaVMs_fn getVms = (JNI_GetCreatedJavaVMs_fn)dlsym(jvmDl, "JNI_GetCreatedJavaVMs");
    if (!getVms) return;
    JavaVM *vms[2] = { NULL, NULL };
    jsize n = 0;
    if (getVms(vms, 2, &n) != JNI_OK || n <= 0 || !vms[0]) return;
    JNIEnv *env = NULL;
    if ((*vms[0])->GetEnv(vms[0], (void **)&env, JNI_VERSION_1_6) != JNI_OK || !env) return;

    if (g_opsu_trap_cls == NULL) {
        g_dims_find_tries++;
        jclass local = (*env)->FindClass(env, "com/hinalauncher/HinaOpsuTrap");
        if (!local || (*env)->ExceptionCheck(env)) {
            if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
            if (local) (*env)->DeleteLocalRef(env, local);
            if (g_dims_find_tries == 4) {
                hina_log_line("[OPSU-DIMS] FindClass(HinaOpsuTrap) khong thay sau 4 lan thu");
            }
            return;
        }
        g_opsu_trap_cls = (jclass)(*env)->NewGlobalRef(env, local);
        (*env)->DeleteLocalRef(env, local);
        if (!g_opsu_trap_cls) return;

        g_f_surf_w  = (*env)->GetStaticFieldID(env, g_opsu_trap_cls, "opsuSurfW", "I");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); g_f_surf_w = NULL; }
        g_f_surf_h  = (*env)->GetStaticFieldID(env, g_opsu_trap_cls, "opsuSurfH", "I");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); g_f_surf_h = NULL; }
        g_f_logic_w = (*env)->GetStaticFieldID(env, g_opsu_trap_cls, "opsuLogicW", "F");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); g_f_logic_w = NULL; }
        g_f_logic_h = (*env)->GetStaticFieldID(env, g_opsu_trap_cls, "opsuLogicH", "F");
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); g_f_logic_h = NULL; }
    }

    if (g_f_surf_w) (*env)->SetStaticIntField(env, g_opsu_trap_cls, g_f_surf_w, (jint)w);
    if (g_f_surf_h) (*env)->SetStaticIntField(env, g_opsu_trap_cls, g_f_surf_h, (jint)h);
    if (g_f_logic_w) (*env)->SetStaticFloatField(env, g_opsu_trap_cls, g_f_logic_w, (jfloat)lw);
    if (g_f_logic_h) (*env)->SetStaticFloatField(env, g_opsu_trap_cls, g_f_logic_h, (jfloat)lh);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);

    g_dims_last_w = w;
    g_dims_last_h = h;
    g_dims_last_lw = lw;
    g_dims_last_lh = lh;

    char msg[160];
    snprintf(msg, sizeof(msg),
        "[OPSU-DIMS] pushed surf=%dx%d logic=%.1fx%.1f fields=%d%d%d%d",
        w, h, (double)lw, (double)lh,
        g_f_surf_w ? 1 : 0, g_f_surf_h ? 1 : 0, g_f_logic_w ? 1 : 0, g_f_logic_h ? 1 : 0);
    hina_log_line(msg);
}

/* ===== Dong ho thuc, kich thuoc cua so & man hinh cho GLFW 3 ===== */
static double g_time_offset = 0.0;
static int g_time_init = 0;
static int g_vidmode[6] = { 1280, 720, 8, 8, 8, 60 };
static intptr_t g_monitors[1] = { 1 };

static double mono_seconds(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec + (double)ts.tv_nsec * 1e-9;
}

double hina_get_time(void) {
    double now = mono_seconds();
    if (!g_time_init) {
        g_time_offset = now;
        g_time_init = 1;
    }
    return now - g_time_offset;
}

void hina_set_time(double t) {
    g_time_offset = mono_seconds() - t;
    g_time_init = 1;
}

uint64_t hina_get_timer_value(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ULL + (uint64_t)ts.tv_nsec;
}

void hina_get_window_size(int *pw, int *ph) {
    int ow = g_width > 0 ? g_width : 1280;
    int oh = g_height > 0 ? g_height : 720;
    if (pw) *pw = ow;
    if (ph) *ph = oh;
    if (__sync_bool_compare_and_swap(&g_winsize_logged, 0, 1)) {
        char msg[128];
        snprintf(msg, sizeof(msg), "[WINSIZE] g=%dx%d -> out=%dx%d", g_width, g_height, ow, oh);
        hina_log_line(msg);
    }
}

void hina_get_content_scale(float *px, float *py) {
    if (px) *px = 1.0f;
    if (py) *py = 1.0f;
}

void hina_get_monitor_pos(int *px, int *py) {
    if (px) *px = 0;
    if (py) *py = 0;
}

void hina_get_monitor_workarea(int *px, int *py, int *pw, int *ph) {
    if (px) *px = 0;
    if (py) *py = 0;
    hina_get_window_size(pw, ph);
}

void *hina_get_vidmode(void) {
    g_vidmode[0] = g_width > 0 ? g_width : 1280;
    g_vidmode[1] = g_height > 0 ? g_height : 720;
    if (__sync_bool_compare_and_swap(&g_vidmode_logged, 0, 1)) {
        char msg[160];
        snprintf(msg, sizeof(msg),
            "[VIDMODE] ptr=%p g=%dx%d mode=%dx%d rgb=%d/%d/%d hz=%d",
            (void *)g_vidmode, g_width, g_height,
            g_vidmode[0], g_vidmode[1], g_vidmode[2], g_vidmode[3], g_vidmode[4], g_vidmode[5]);
        hina_log_line(msg);
    }
    return (void *)g_vidmode;
}

void *hina_get_vidmodes(int *pcount) {
    if (pcount) *pcount = 1;
    return hina_get_vidmode();
}

void *hina_get_monitors(int *pcount) {
    if (pcount) *pcount = 1;
    return (void *)g_monitors;
}

void hina_get_cursor_pos(double *px, double *py) {
    if (px) *px = g_cursor_x;
    if (py) *py = g_cursor_y;
}

int hina_get_error(const char **pdesc) {
    if (pdesc) *pdesc = NULL;
    return 0;
}

int hina_get_window_attrib(int attrib) {
    const char *glEnv = getenv("LIBGL_GL");
    int glVer = (glEnv && glEnv[0] != '\0') ? atoi(glEnv) : 21;
    int glMajor = glVer >= 10 ? (glVer / 10) : 2;
    int glMinor = glVer >= 10 ? (glVer % 10) : 1;
    switch (attrib) {
        case 0x00020001: return 1;          /* GLFW_FOCUSED */
        case 0x00020002: return 0;          /* GLFW_ICONIFIED = FALSE */
        case 0x00020003: return 1;          /* GLFW_RESIZABLE */
        case 0x00020004: return 1;          /* GLFW_VISIBLE */
        case 0x00020005: return 1;          /* GLFW_DECORATED */
        case 0x00020008: return 0;          /* GLFW_MAXIMIZED */
        case 0x0002000B: return 1;          /* GLFW_HOVERED */
        case 0x00022001: return 0x00030001; /* GLFW_CLIENT_API = OPENGL */
        case 0x00022002: return glMajor;
        case 0x00022003: return glMinor;
        default: return 0;
    }
}

void *hina_get_proc_address(const char *name) {
    if (!name || name[0] == '\0') return NULL;
    if (want_gles3()) {
        if (strcmp(name, "glShaderSource") == 0) { log_gpa(name, (void *)hina_glShaderSource); return (void *)hina_glShaderSource; }
        if (strcmp(name, "glCompileShader") == 0) { log_gpa(name, (void *)hina_glCompileShader); return (void *)hina_glCompileShader; }
        if (strcmp(name, "glDeleteShader") == 0) { log_gpa(name, (void *)hina_glDeleteShader); return (void *)hina_glDeleteShader; }
    } else {
        if (strcmp(name, "glTexImage2D") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glTexImage2D); return (void *)hina_glTexImage2D; }
        }
        if (strcmp(name, "glEnable") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glEnable_chk); return (void *)hina_glEnable_chk; }
        }
        if (strcmp(name, "glDisable") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glDisable_chk); return (void *)hina_glDisable_chk; }
        }
        if (strcmp(name, "glGetIntegerv") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glGetIntegerv_chk); return (void *)hina_glGetIntegerv_chk; }
        }
        if (strcmp(name, "glTexEnvi") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glTexEnvi_chk); return (void *)hina_glTexEnvi_chk; }
        }
        if (strcmp(name, "glTexParameteri") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glTexParameteri_chk); return (void *)hina_glTexParameteri_chk; }
        }
        if (strcmp(name, "glAlphaFunc") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glAlphaFunc_chk); return (void *)hina_glAlphaFunc_chk; }
        }
        if (strcmp(name, "glBlendFunc") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glBlendFunc_chk); return (void *)hina_glBlendFunc_chk; }
        }
        if (strcmp(name, "glHint") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glHint_chk); return (void *)hina_glHint_chk; }
        }
        if (strcmp(name, "glPixelStorei") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glPixelStorei_chk); return (void *)hina_glPixelStorei_chk; }
        }
        if (strcmp(name, "glScissor") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            if (raw) { log_gpa(name, (void *)hina_glScissor_chk); return (void *)hina_glScissor_chk; }
        }
        if (strcmp(name, "glGenFramebuffers") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            log_fbo_resolve(name, raw);
            if (raw) { log_gpa(name, (void *)hina_glGenFramebuffers); return (void *)hina_glGenFramebuffers; }
        }
        if (strcmp(name, "glGenFramebuffersEXT") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            log_fbo_resolve(name, raw);
            if (raw) { log_gpa(name, (void *)hina_glGenFramebuffersEXT); return (void *)hina_glGenFramebuffersEXT; }
        }
        if (strcmp(name, "glGenFramebuffersARB") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            log_fbo_resolve(name, raw);
            if (raw) { log_gpa(name, (void *)hina_glGenFramebuffersARB); return (void *)hina_glGenFramebuffersARB; }
        }
        if (strcmp(name, "glBindFramebuffer") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            log_fbo_resolve(name, raw);
            if (raw) { log_gpa(name, (void *)hina_glBindFramebuffer); return (void *)hina_glBindFramebuffer; }
        }
        if (strcmp(name, "glBindFramebufferEXT") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            log_fbo_resolve(name, raw);
            if (raw) { log_gpa(name, (void *)hina_glBindFramebufferEXT); return (void *)hina_glBindFramebufferEXT; }
        }
        if (strcmp(name, "glBindFramebufferARB") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            log_fbo_resolve(name, raw);
            if (raw) { log_gpa(name, (void *)hina_glBindFramebufferARB); return (void *)hina_glBindFramebufferARB; }
        }
        if (strcmp(name, "glDeleteFramebuffers") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            log_fbo_resolve(name, raw);
            if (raw) { log_gpa(name, (void *)hina_glDeleteFramebuffers); return (void *)hina_glDeleteFramebuffers; }
        }
        if (strcmp(name, "glDeleteFramebuffersEXT") == 0) {
            void *raw = hina_get_raw_gl_proc(name);
            log_fbo_resolve(name, raw);
            if (raw) { log_gpa(name, (void *)hina_glDeleteFramebuffersEXT); return (void *)hina_glDeleteFramebuffersEXT; }
        }
    }
    void *res = hina_get_raw_gl_proc(name);
    log_gpa(name, res);
    return res;
}

__attribute__((visibility("default"))) void *glXGetProcAddress(const unsigned char *name) {
    return hina_get_proc_address((const char *)name);
}

__attribute__((visibility("default"))) void *glXGetProcAddressARB(const unsigned char *name) {
    return hina_get_proc_address((const char *)name);
}

/* ===== Input callbacks & ring buffer ===== */
typedef void (*cb_char_t)(void *w, unsigned int cp);
typedef void (*cb_char_mods_t)(void *w, unsigned int cp, int mods);
typedef void (*cb_cursor_enter_t)(void *w, int entered);
typedef void (*cb_cursor_pos_t)(void *w, double x, double y);
typedef void (*cb_fb_size_t)(void *w, int width, int height);
typedef void (*cb_key_t)(void *w, int key, int scancode, int action, int mods);
typedef void (*cb_mouse_btn_t)(void *w, int button, int action, int mods);
typedef void (*cb_scroll_t)(void *w, double xoff, double yoff);
typedef void (*cb_win_size_t)(void *w, int width, int height);

static cb_char_t g_cb_char = NULL;
static cb_char_mods_t g_cb_char_mods = NULL;
static cb_cursor_enter_t g_cb_cursor_enter = NULL;
static cb_cursor_pos_t g_cb_cursor_pos = NULL;
static cb_fb_size_t g_cb_fb_size = NULL;
static cb_key_t g_cb_key = NULL;
static cb_mouse_btn_t g_cb_mouse_btn = NULL;
static cb_scroll_t g_cb_scroll = NULL;
static cb_win_size_t g_cb_win_size = NULL;

static volatile int g_is_grabbing = 0;

enum {
    EV_CURSOR_POS = 1,
    EV_MOUSE_BTN  = 2,
    EV_KEY        = 3,
    EV_CHAR       = 4,
    EV_SCROLL     = 5
};

typedef struct {
    int type;
    int i1, i2, i3, i4;
    double d1, d2;
} HinaInputEvent;

#define MAX_EV 512
static pthread_mutex_t g_in_lock = PTHREAD_MUTEX_INITIALIZER;
static HinaInputEvent g_ev_q[MAX_EV];
static int g_ev_head = 0;
static int g_ev_tail = 0;

static void push_ev(const HinaInputEvent *ev) {
    pthread_mutex_lock(&g_in_lock);
    int next = (g_ev_tail + 1) % MAX_EV;
    if (next == g_ev_head) g_ev_head = (g_ev_head + 1) % MAX_EV;
    g_ev_q[g_ev_tail] = *ev;
    g_ev_tail = next;
    pthread_mutex_unlock(&g_in_lock);
}

void *hina_set_char_cb(void *cb) { void *old = (void *)g_cb_char; g_cb_char = (cb_char_t)cb; return old; }
void *hina_set_char_mods_cb(void *cb) { void *old = (void *)g_cb_char_mods; g_cb_char_mods = (cb_char_mods_t)cb; return old; }
void *hina_set_cursor_enter_cb(void *cb) { void *old = (void *)g_cb_cursor_enter; g_cb_cursor_enter = (cb_cursor_enter_t)cb; return old; }
void *hina_set_scroll_cb(void *cb) { void *old = (void *)g_cb_scroll; g_cb_scroll = (cb_scroll_t)cb; return old; }

void *hina_set_fb_size_cb(void *cb) {
    void *old = (void *)g_cb_fb_size;
    if (cb && !old) hina_log_line("[INPUT] Da ket noi callback FramebufferSize!");
    g_cb_fb_size = (cb_fb_size_t)cb;
    if (cb) g_fb_dirty = 1;
    return old;
}

void *hina_set_win_size_cb(void *cb) {
    void *old = (void *)g_cb_win_size;
    if (cb && !old) hina_log_line("[INPUT] Da ket noi callback WindowSize!");
    g_cb_win_size = (cb_win_size_t)cb;
    if (cb) g_win_dirty = 1;
    return old;
}

void *hina_set_cursor_pos_cb(void *cb) {
    void *old = (void *)g_cb_cursor_pos;
    if (cb && !old) hina_log_line("[INPUT] Da ket noi callback CursorPos!");
    g_cb_cursor_pos = (cb_cursor_pos_t)cb;
    return old;
}

void *hina_set_mouse_button_cb(void *cb) {
    void *old = (void *)g_cb_mouse_btn;
    if (cb && !old) hina_log_line("[INPUT] Da ket noi callback MouseButton!");
    g_cb_mouse_btn = (cb_mouse_btn_t)cb;
    return old;
}

void *hina_set_key_cb(void *cb) {
    void *old = (void *)g_cb_key;
    if (cb && !old) hina_log_line("[INPUT] Da ket noi callback Key!");
    g_cb_key = (cb_key_t)cb;
    return old;
}

void hina_set_grabbing(int grabbing) {
    if (hina_is_opsu_cwd()) {
        grabbing = 0;
    }
    int v = grabbing ? 1 : 0;
    if (g_is_grabbing != v) {
        g_is_grabbing = v;
        char msg[64];
        snprintf(msg, sizeof(msg), "[INPUT] Che do chuot: %s", v ? "3D Camera" : "Menu");
        hina_log_line(msg);
    }
}

int hina_is_grabbing(void) { return g_is_grabbing; }

void hina_set_window_attrib(int attrib, int value) {
    if (__sync_fetch_and_add(&g_win_attr_logs, 1) < 20) {
        char msg[128];
        snprintf(msg, sizeof(msg), "[WIN-ATTR] attrib=0x%x value=0x%x (prev_grab=%d)", attrib, value, g_is_grabbing);
        hina_log_line(msg);
    }
    if (hina_is_opsu_cwd()) { hina_set_grabbing(0); return; }
    if (attrib == 0x00033001) {
        hina_set_grabbing(value == 0x00034003);
    } else if (value == 0x00034003) {
        hina_set_grabbing(1);
    } else if (value == 0x00034001) {
        hina_set_grabbing(0);
    }
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeSendCursorPos(
    JNIEnv *env, jclass cls, jdouble x, jdouble y
) {
    (void)env; (void)cls;
    double sx = (double)x;
    double sy = (double)y;
    if (hina_is_opsu_cwd() && g_width > 0 && g_height > 0 && g_logic_w > 1.0f && g_logic_h > 1.0f) {
        sx = sx * ((double)g_logic_w / (double)g_width);
        sy = sy * ((double)g_logic_h / (double)g_height);
    }
    g_cursor_x = sx;
    g_cursor_y = sy;
    if (__sync_fetch_and_add(&g_cur_send_logs, 1) < 15) {
        char msg[192];
        snprintf(msg, sizeof(msg),
            "[CUR-SEND] raw=(%.1f,%.1f) map=(%.1f,%.1f) logic=%.0fx%.0f surf=%dx%d grab=%d",
            (double)x, (double)y, sx, sy, g_logic_w, g_logic_h, g_width, g_height, g_is_grabbing);
        hina_log_line(msg);
    }
    HinaInputEvent ev = { EV_CURSOR_POS, 0, 0, 0, 0, sx, sy };
    push_ev(&ev);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeSendMouseButton(
    JNIEnv *env, jclass cls, jint button, jboolean down
) {
    (void)env; (void)cls;
    if (down && hina_is_opsu_cwd() && !want_gles3()) {
        int clk = __sync_add_and_fetch(&g_menu_click_count, 1);
        if (clk <= 4) {
            g_menu_probe_target_a = g_frame_count + 45;
            g_menu_probe_target_b = g_frame_count + 120;
        }
    }
    HinaInputEvent ev = { EV_MOUSE_BTN, (int)button, down ? 1 : 0, 0, 0, 0.0, 0.0 };
    push_ev(&ev);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeSendKey(
    JNIEnv *env, jclass cls, jint key, jint scancode, jboolean down
) {
    (void)env; (void)cls;
    HinaInputEvent ev = { EV_KEY, (int)key, (int)scancode, down ? 1 : 0, 0, 0.0, 0.0 };
    push_ev(&ev);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeSendChar(
    JNIEnv *env, jclass cls, jint codepoint
) {
    (void)env; (void)cls;
    HinaInputEvent ev = { EV_CHAR, (int)codepoint, 0, 0, 0, 0.0, 0.0 };
    push_ev(&ev);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeSendScroll(
    JNIEnv *env, jclass cls, jdouble dx, jdouble dy
) {
    (void)env; (void)cls;
    HinaInputEvent ev = { EV_SCROLL, 0, 0, 0, 0, (double)dx, (double)dy };
    push_ev(&ev);
}

JNIEXPORT jboolean JNICALL Java_com_hinalauncher_GameBridge_nativeIsGrabbing(
    JNIEnv *env, jclass cls
) {
    (void)env; (void)cls;
    return g_is_grabbing ? JNI_TRUE : JNI_FALSE;
}

/* ===== EGL bridge ===== */
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)vm; (void)reserved;
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeSetSurface(
    JNIEnv *env, jclass cls, jobject surface, jint width, jint height
) {
    (void)cls;
    pthread_mutex_lock(&g_egl_lock);
    if (g_window) { ANativeWindow_release(g_window); g_window = NULL; }
    if (surface) g_window = ANativeWindow_fromSurface(env, surface);
    if (width > 0) g_width = (int)width;
    if (height > 0) g_height = (int)height;
    g_fb_dirty = 1;
    g_win_dirty = 1;
    pthread_mutex_unlock(&g_egl_lock);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeClearSurface(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    pthread_mutex_lock(&g_egl_lock);
    if (g_surface != EGL_NO_SURFACE && g_display != EGL_NO_DISPLAY) {
        eglDestroySurface(g_display, g_surface);
        g_surface = EGL_NO_SURFACE;
    }
    if (g_window) { ANativeWindow_release(g_window); g_window = NULL; }
    pthread_mutex_unlock(&g_egl_lock);
}

static int ensure_egl_surface_locked(void) {
    if (g_display == EGL_NO_DISPLAY) {
        g_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (g_display == EGL_NO_DISPLAY) return 0;
        EGLint maj = 0, min = 0;
        if (!eglInitialize(g_display, &maj, &min)) return 0;

        EGLint num = 0;
        const int gles3 = want_gles3();
        if (gles3) {
            const EGLint cfg3_ds[] = {
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                EGL_DEPTH_SIZE, 24, EGL_STENCIL_SIZE, 8, EGL_NONE
            };
            const EGLint cfg3_d[] = {
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                EGL_DEPTH_SIZE, 24, EGL_NONE
            };
            eglChooseConfig(g_display, cfg3_ds, &g_config, 1, &num);
            if (num == 0) eglChooseConfig(g_display, cfg3_d, &g_config, 1, &num);
        }

        if (num == 0) {
            /* Nhanh !want_gles3(): yeu cau EGL_ALPHA_SIZE=0 va cham diem de uu tien
               config opaque (A=0) neu van giu duoc R8G8B8, D>=24, S>=8 va khong bi SLOW_CONFIG. */
            const int req_alpha = gles3 ? 8 : 0;
            const EGLint cfg24[] = {
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, req_alpha,
                EGL_DEPTH_SIZE, 24, EGL_NONE
            };
            const EGLint cfg16[] = {
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, req_alpha,
                EGL_DEPTH_SIZE, 16, EGL_NONE
            };
            EGLConfig cfgs[32];
            eglChooseConfig(g_display, cfg24, cfgs, 32, &num);
            if (num == 0) {
                eglChooseConfig(g_display, cfg16, cfgs, 32, &num);
            }
            if (num > 0) {
                int best_idx = 0;
                int best_score = -1;
                for (EGLint i = 0; i < num; i++) {
                    EGLint r = 0, g = 0, b = 0, a = 0, dp = 0, st = 0, cav = 0;
                    eglGetConfigAttrib(g_display, cfgs[i], EGL_RED_SIZE, &r);
                    eglGetConfigAttrib(g_display, cfgs[i], EGL_GREEN_SIZE, &g);
                    eglGetConfigAttrib(g_display, cfgs[i], EGL_BLUE_SIZE, &b);
                    eglGetConfigAttrib(g_display, cfgs[i], EGL_ALPHA_SIZE, &a);
                    eglGetConfigAttrib(g_display, cfgs[i], EGL_DEPTH_SIZE, &dp);
                    eglGetConfigAttrib(g_display, cfgs[i], EGL_STENCIL_SIZE, &st);
                    eglGetConfigAttrib(g_display, cfgs[i], EGL_CONFIG_CAVEAT, &cav);
                    int score = 0;
                    if (cav == EGL_NONE) score += 2000;
                    if (r == 8 && g == 8 && b == 8) score += 1000;
                    if (dp >= 24) score += 400;
                    if (st >= 8) score += 200;
                    if (!gles3 && a == 0) score += 100;
                    if (gles3 && a == 8) score += 100;
                    if (score > best_score) {
                        best_score = score;
                        best_idx = i;
                    }
                }
                g_config = cfgs[best_idx];
            }
        }
        if (num == 0 || !g_config) return 0;

        if (!g_cfg_logged) {
            g_cfg_logged = 1;
            EGLint r = 0, g = 0, b = 0, a = 0, dp = 0, st = 0, fmt = 0;
            eglGetConfigAttrib(g_display, g_config, EGL_RED_SIZE, &r);
            eglGetConfigAttrib(g_display, g_config, EGL_GREEN_SIZE, &g);
            eglGetConfigAttrib(g_display, g_config, EGL_BLUE_SIZE, &b);
            eglGetConfigAttrib(g_display, g_config, EGL_ALPHA_SIZE, &a);
            eglGetConfigAttrib(g_display, g_config, EGL_DEPTH_SIZE, &dp);
            eglGetConfigAttrib(g_display, g_config, EGL_STENCIL_SIZE, &st);
            eglGetConfigAttrib(g_display, g_config, EGL_NATIVE_VISUAL_ID, &fmt);
            char msg[192];
            snprintf(msg, sizeof(msg), "[EGL] Config: R=%d G=%d B=%d A=%d D=%d S=%d fmt=%d n=%d (EGL %d.%d)", r, g, b, a, dp, st, fmt, num, maj, min);
            hina_log_line(msg);
        }
    }
    if (g_surface == EGL_NO_SURFACE && g_window) {
        EGLint fmt = 0;
        if (eglGetConfigAttrib(g_display, g_config, EGL_NATIVE_VISUAL_ID, &fmt)) {
            ANativeWindow_setBuffersGeometry(g_window, 0, 0, fmt);
        }
        g_surface = eglCreateWindowSurface(g_display, g_config, g_window, NULL);
        if (g_surface == EGL_NO_SURFACE) return 0;
    }
    return g_surface != EGL_NO_SURFACE;
}

__attribute__((visibility("default"))) int pojavInit(void) {
    hina_sync_glfw_from_c();
    return 1;
}

__attribute__((visibility("default"))) int pojavInitOpenGL(void) {
    for (int i = 0; i < 100 && !g_window; i++) usleep(50000);
    hina_sync_glfw_from_c();
    pthread_mutex_lock(&g_egl_lock);
    int ok = ensure_egl_surface_locked();
    pthread_mutex_unlock(&g_egl_lock);
    return ok;
}

__attribute__((visibility("default"))) int pojavInitContexts(void) { return pojavInitOpenGL(); }

__attribute__((visibility("default"))) void *pojavCreateContext(void *contextSrc) {
    if (!pojavInitOpenGL()) return NULL;
    hina_sync_glfw_from_c();
    pthread_mutex_lock(&g_egl_lock);
    EGLContext share = contextSrc ? (EGLContext)contextSrc : EGL_NO_CONTEXT;
    EGLContext ctx = EGL_NO_CONTEXT;
    long tid = hina_tid();

    if (want_gles3()) {
        const EGLint a32[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 2, EGL_NONE };
        const EGLint a31[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_CONTEXT_MINOR_VERSION, 1, EGL_NONE };
        const EGLint a30[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
        ctx = eglCreateContext(g_display, g_config, share, a32);
        if (ctx != EGL_NO_CONTEXT) {
            hina_log_line("[EGL] Da tao ngu canh OpenGL ES 3.2 (MobileGlues)");
        } else {
            ctx = eglCreateContext(g_display, g_config, share, a31);
            if (ctx != EGL_NO_CONTEXT) {
                hina_log_line("[EGL] Da tao ngu canh OpenGL ES 3.1");
            } else {
                ctx = eglCreateContext(g_display, g_config, share, a30);
                if (ctx != EGL_NO_CONTEXT) {
                    hina_log_line("[EGL] Da tao ngu canh OpenGL ES 3.0");
                }
            }
        }
    }

    if (ctx == EGL_NO_CONTEXT) {
        const EGLint ctxAttribs2[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
        ctx = eglCreateContext(g_display, g_config, share, ctxAttribs2);
        if (ctx != EGL_NO_CONTEXT) {
            char msg[128];
            snprintf(msg, sizeof(msg), "[EGL] Da tao ngu canh OpenGL ES 2.0 (tid=%ld ctx=%p)", tid, (void *)ctx);
            hina_log_line(msg);
        }
    }
    pthread_mutex_unlock(&g_egl_lock);
    return ctx == EGL_NO_CONTEXT ? NULL : (void *)ctx;
}

__attribute__((visibility("default"))) void *pojavCreateContextV2(void *contextSrc) {
    return pojavCreateContext(contextSrc);
}

static int g_blend_sync_force_es = 0;

static void sync_gl4es_blend_to_es(int frameNo) {
    if (want_gles3() || !hina_is_opsu_cwd()) return;

    const int is_log_frame = (
        frameNo == 0 || frameNo == 1 || frameNo == 2 ||
        frameNo == 10 || frameNo == 60 || frameNo == 120 || frameNo == 180
    );
    if (!is_log_frame && !g_blend_sync_force_es) return;

    void *glDl = hina_get_gl_dl();
    if (!glDl) return;

    typedef void (*glCap_fn)(unsigned int);
    typedef void (*glBlendFunc_fn)(unsigned int, unsigned int);
    typedef void (*glBlendFuncSep_fn)(unsigned int, unsigned int, unsigned int, unsigned int);
    typedef void (*glBlendEq_fn)(unsigned int);
    typedef void (*glBlendEqSep_fn)(unsigned int, unsigned int);

    static void *s_gl_dl = NULL;
    static glIsEnabled_fn    fn_en   = NULL;
    static glGetIntegerv_fn  fn_gi   = NULL;
    static glGetBooleanv_fn  fn_gb   = NULL;
    static glCap_fn          fn_ena  = NULL;
    static glCap_fn          fn_dis  = NULL;
    static glBlendFunc_fn    fn_bf   = NULL;
    static glBlendFuncSep_fn fn_bfs  = NULL;
    static glBlendEq_fn      fn_beq  = NULL;
    static glBlendEqSep_fn   fn_beqs = NULL;

    static void *s_es_dl = NULL;
    static glIsEnabled_fn    es_en   = NULL;
    static glGetIntegerv_fn  es_gi   = NULL;
    static glGetBooleanv_fn  es_gb   = NULL;
    static glCap_fn          es_ena  = NULL;
    static glCap_fn          es_dis  = NULL;
    static glBlendFunc_fn    es_bf   = NULL;
    static glBlendFuncSep_fn es_bfs  = NULL;
    static glBlendEq_fn      es_beq  = NULL;
    static glBlendEqSep_fn   es_beqs = NULL;

    if (s_gl_dl != glDl) {
        s_gl_dl = glDl;
        fn_en   = (glIsEnabled_fn)dlsym(glDl, "glIsEnabled");
        fn_gi   = (glGetIntegerv_fn)dlsym(glDl, "glGetIntegerv");
        fn_gb   = (glGetBooleanv_fn)dlsym(glDl, "glGetBooleanv");
        fn_ena  = (glCap_fn)dlsym(glDl, "glEnable");
        fn_dis  = (glCap_fn)dlsym(glDl, "glDisable");
        fn_bf   = (glBlendFunc_fn)dlsym(glDl, "glBlendFunc");
        fn_bfs  = (glBlendFuncSep_fn)dlsym(glDl, "glBlendFuncSeparate");
        fn_beq  = (glBlendEq_fn)dlsym(glDl, "glBlendEquation");
        fn_beqs = (glBlendEqSep_fn)dlsym(glDl, "glBlendEquationSeparate");
    }
    if (!s_es_dl) {
        s_es_dl = dlopen("libGLESv2.so", RTLD_LAZY);
        if (s_es_dl) {
            es_en   = (glIsEnabled_fn)dlsym(s_es_dl, "glIsEnabled");
            es_gi   = (glGetIntegerv_fn)dlsym(s_es_dl, "glGetIntegerv");
            es_gb   = (glGetBooleanv_fn)dlsym(s_es_dl, "glGetBooleanv");
            es_ena  = (glCap_fn)dlsym(s_es_dl, "glEnable");
            es_dis  = (glCap_fn)dlsym(s_es_dl, "glDisable");
            es_bf   = (glBlendFunc_fn)dlsym(s_es_dl, "glBlendFunc");
            es_bfs  = (glBlendFuncSep_fn)dlsym(s_es_dl, "glBlendFuncSeparate");
            es_beq  = (glBlendEq_fn)dlsym(s_es_dl, "glBlendEquation");
            es_beqs = (glBlendEqSep_fn)dlsym(s_es_dl, "glBlendEquationSeparate");
        }
    }
    if (!fn_en || !fn_gi || !es_en || !es_gi) return;

    int gl_b = fn_en(0x0BE2u) ? 1 : 0;
    int gl_sr = -1, gl_dr = -1, gl_sa = -1, gl_da = -1, gl_er = -1, gl_ea = -1;
    fn_gi(0x80C9u, &gl_sr);
    fn_gi(0x80C8u, &gl_dr);
    fn_gi(0x80CBu, &gl_sa);
    fn_gi(0x80CAu, &gl_da);
    fn_gi(0x8009u, &gl_er);
    fn_gi(0x883Du, &gl_ea);

    int es_b = es_en(0x0BE2u) ? 1 : 0;
    int es_sr = -1, es_dr = -1, es_sa = -1, es_da = -1, es_er = -1, es_ea = -1;
    es_gi(0x80C9u, &es_sr);
    es_gi(0x80C8u, &es_dr);
    es_gi(0x80CBu, &es_sa);
    es_gi(0x80CAu, &es_da);
    es_gi(0x8009u, &es_er);
    es_gi(0x883Du, &es_ea);

    int mismatch = (es_b != gl_b) ||
                   (gl_sr >= 0 && es_sr != gl_sr) ||
                   (gl_dr >= 0 && es_dr != gl_dr) ||
                   (gl_sa >= 0 && es_sa != gl_sa) ||
                   (gl_da >= 0 && es_da != gl_da) ||
                   (gl_er >= 0 && es_er != gl_er) ||
                   (gl_ea >= 0 && es_ea != gl_ea);

    if (is_log_frame && (frameNo == 0 || frameNo == 1 || frameNo == 120 || mismatch)) {
        int gl_vp[4] = {0}, es_vp[4] = {0}, gl_sc[4] = {0}, es_sc[4] = {0};
        unsigned char gl_m[4] = {0}, es_m[4] = {0};
        fn_gi(0x0BA2u, gl_vp); es_gi(0x0BA2u, es_vp);
        fn_gi(0x0C10u, gl_sc); es_gi(0x0C10u, es_sc);
        if (fn_gb) fn_gb(0x0C23u, gl_m);
        if (es_gb) es_gb(0x0C23u, es_m);
        char sbuf[384];
        snprintf(sbuf, sizeof(sbuf),
            "[STATE-CHK f=%d] match=%d glVP=(%d,%d,%d,%d) esVP=(%d,%d,%d,%d) esEn(sc,dp,cu)=(%d,%d,%d) glEn=(%d,%d,%d) esMask=%d%d%d%d glMask=%d%d%d%d",
            frameNo, mismatch ? 0 : 1,
            gl_vp[0], gl_vp[1], gl_vp[2], gl_vp[3],
            es_vp[0], es_vp[1], es_vp[2], es_vp[3],
            es_en(0x0C11u) ? 1 : 0, es_en(0x0B71u) ? 1 : 0, es_en(0x0B44u) ? 1 : 0,
            fn_en(0x0C11u) ? 1 : 0, fn_en(0x0B71u) ? 1 : 0, fn_en(0x0B44u) ? 1 : 0,
            es_m[0]?1:0, es_m[1]?1:0, es_m[2]?1:0, es_m[3]?1:0,
            gl_m[0]?1:0, gl_m[1]?1:0, gl_m[2]?1:0, gl_m[3]?1:0);
        hina_log_line(sbuf);
    }

    if (!mismatch) {
        if (is_log_frame) {
            char msg[256];
            snprintf(msg, sizeof(msg),
                "[BLEND-SYNC f=%d] MATCH b=%d rgb=(0x%x,0x%x) a=(0x%x,0x%x) eq=(0x%x,0x%x)",
                frameNo, gl_b, gl_sr, gl_dr, gl_sa, gl_da, gl_er, gl_ea);
            hina_log_line(msg);
        }
        return;
    }

    int bef_b = es_b, bef_sr = es_sr, bef_dr = es_dr, bef_sa = es_sa, bef_da = es_da;

    /* Buoc 1: pha cache GL4ES bang cach doi sang gia tri khac roi dat lai dung trang thai GL4ES */
    if (!g_blend_sync_force_es && fn_ena && fn_dis) {
        if (gl_b) { fn_dis(0x0BE2u); fn_ena(0x0BE2u); }
        else      { fn_ena(0x0BE2u); fn_dis(0x0BE2u); }

        if (gl_sr >= 0 && gl_dr >= 0 && gl_sa >= 0 && gl_da >= 0) {
            unsigned int alt_sr = (gl_sr == 0x0001) ? 0x0302u : 0x0001u;
            unsigned int alt_dr = (gl_dr == 0x0000) ? 0x0303u : 0x0000u;
            unsigned int alt_sa = (gl_sa == 0x0001) ? 0x0302u : 0x0001u;
            unsigned int alt_da = (gl_da == 0x0000) ? 0x0303u : 0x0000u;
            if (fn_bfs) {
                fn_bfs(alt_sr, alt_dr, alt_sa, alt_da);
                fn_bfs((unsigned int)gl_sr, (unsigned int)gl_dr, (unsigned int)gl_sa, (unsigned int)gl_da);
            } else if (fn_bf) {
                fn_bf(alt_sr, alt_dr);
                fn_bf((unsigned int)gl_sr, (unsigned int)gl_dr);
            }
        }
        if (gl_er >= 0 && gl_ea >= 0) {
            unsigned int alt_er = (gl_er == 0x8006) ? 0x800Au : 0x8006u;
            unsigned int alt_ea = (gl_ea == 0x8006) ? 0x800Au : 0x8006u;
            if (fn_beqs) {
                fn_beqs(alt_er, alt_ea);
                fn_beqs((unsigned int)gl_er, (unsigned int)gl_ea);
            } else if (fn_beq) {
                fn_beq(alt_er);
                fn_beq((unsigned int)gl_er);
            }
        }
    }

    es_b = es_en(0x0BE2u) ? 1 : 0;
    es_gi(0x80C9u, &es_sr);
    es_gi(0x80C8u, &es_dr);
    es_gi(0x80CBu, &es_sa);
    es_gi(0x80CAu, &es_da);
    es_gi(0x8009u, &es_er);
    es_gi(0x883Du, &es_ea);

    int after1_b = es_b, after1_sr = es_sr, after1_dr = es_dr;
    int still_bad = (es_b != gl_b) ||
                    (gl_sr >= 0 && es_sr != gl_sr) ||
                    (gl_dr >= 0 && es_dr != gl_dr) ||
                    (gl_sa >= 0 && es_sa != gl_sa) ||
                    (gl_da >= 0 && es_da != gl_da) ||
                    (gl_er >= 0 && es_er != gl_er) ||
                    (gl_ea >= 0 && es_ea != gl_ea);

    /* Buoc 2 (du phong): neu GL4ES van khong day xuong libGLESv2, ep truc tiep vao libGLESv2 */
    int used_es_direct = 0;
    if (still_bad && es_ena && es_dis) {
        used_es_direct = 1;
        g_blend_sync_force_es = 1;
        if (gl_b) es_ena(0x0BE2u); else es_dis(0x0BE2u);
        if (gl_sr >= 0 && gl_dr >= 0 && gl_sa >= 0 && gl_da >= 0) {
            if (es_bfs) es_bfs((unsigned int)gl_sr, (unsigned int)gl_dr, (unsigned int)gl_sa, (unsigned int)gl_da);
            else if (es_bf) es_bf((unsigned int)gl_sr, (unsigned int)gl_dr);
        }
        if (gl_er >= 0 && gl_ea >= 0) {
            if (es_beqs) es_beqs((unsigned int)gl_er, (unsigned int)gl_ea);
            else if (es_beq) es_beq((unsigned int)gl_er);
        }
        es_b = es_en(0x0BE2u) ? 1 : 0;
        es_gi(0x80C9u, &es_sr);
        es_gi(0x80C8u, &es_dr);
    }

    if (is_log_frame || used_es_direct == 0) {
        char msg[384];
        snprintf(msg, sizeof(msg),
            "[BLEND-SYNC f=%d] DESYNC gl=(b=%d 0x%x/0x%x 0x%x/0x%x eq=0x%x/0x%x) befES=(b=%d 0x%x/0x%x 0x%x/0x%x) aftGL4ES=(b=%d 0x%x/0x%x) forceES=%d finES=(b=%d 0x%x/0x%x)",
            frameNo, gl_b, gl_sr, gl_dr, gl_sa, gl_da, gl_er, gl_ea,
            bef_b, bef_sr, bef_dr, bef_sa, bef_da,
            after1_b, after1_sr, after1_dr,
            used_es_direct, es_b, es_sr, es_dr);
        hina_log_line(msg);
    }
}

__attribute__((visibility("default"))) void pojavMakeCurrent(void *window) {
    hina_sync_glfw_from_c();
    long tid = hina_tid();
    int do_probe = 0;
    pthread_mutex_lock(&g_egl_lock);
    if (g_display == EGL_NO_DISPLAY) { pthread_mutex_unlock(&g_egl_lock); return; }
    if (!window) {
        char msg[96];
        snprintf(msg, sizeof(msg), "[EGL] pojavMakeCurrent(NULL) tid=%ld", tid);
        hina_log_line(msg);
        eglMakeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    } else if (ensure_egl_surface_locked()) {
        EGLBoolean ok = eglMakeCurrent(g_display, g_surface, g_surface, (EGLContext)window);
        if (ok && !g_first_make_current) {
            g_first_make_current = 1;
            g_ctx_tid = tid;
            do_probe = 1;
            char msg[128];
            snprintf(msg, sizeof(msg), "[EGL] Da kich hoat ngu canh ve len man hinh! tid=%ld ctx=%p", tid, window);
            hina_log_line(msg);
        } else if (!ok) {
            char msg[128];
            snprintf(msg, sizeof(msg), "[EGL-ERR] eglMakeCurrent that bai! err=0x%x tid=%ld", (unsigned)eglGetError(), tid);
            hina_log_line(msg);
        } else if (g_ctx_tid != tid) {
            char msg[128];
            snprintf(msg, sizeof(msg), "[EGL] Chuyen MakeCurrent sang tid=%ld (cu=%ld)", tid, g_ctx_tid);
            hina_log_line(msg);
            g_ctx_tid = tid;
        }
    }
    pthread_mutex_unlock(&g_egl_lock);

    if (do_probe && !want_gles3()) {
        probe_fbo_after_make_current();
        sync_gl4es_blend_to_es(0);
    }
}

static void probe_gl_state_on_frame(int frameNo) {
    int bit = 0;
    if (frameNo == 10) bit = 1;
    else if (frameNo == 60) bit = 2;
    else if (frameNo == 180) bit = 4;
    else return;
    if ((g_gl_probe_mask & bit) != 0) return;
    g_gl_probe_mask |= bit;

    void *glDl = hina_get_gl_dl();
    if (!glDl) return;
    glIsEnabled_fn fn_en = (glIsEnabled_fn)dlsym(glDl, "glIsEnabled");
    glGetIntegerv_fn fn_gi = (glGetIntegerv_fn)dlsym(glDl, "glGetIntegerv");
    glGetBooleanv_fn fn_gb = (glGetBooleanv_fn)dlsym(glDl, "glGetBooleanv");
    glGetFloatv_fn fn_gf = (glGetFloatv_fn)dlsym(glDl, "glGetFloatv");
    glGetError_fn fn_err = (glGetError_fn)dlsym(glDl, "glGetError");
    if (!fn_en || !fn_gi || !fn_gf) return;

    void *glesDl = dlopen("libGLESv2.so", RTLD_LAZY);
    glGetError_fn fn_es_err = glesDl ? (glGetError_fn)dlsym(glesDl, "glGetError") : NULL;
    unsigned int err_pre = fn_err ? fn_err() : 0u;
    unsigned int err_es = fn_es_err ? fn_es_err() : 0u;

    int vp[4] = {0}, sc[4] = {0};
    unsigned char bmask[4] = {0};
    int b_sr = 0, b_dr = 0, b_sa = 0, b_da = 0, b_er = 0, b_ea = 0;
    int fbo = 0, tex = 0, prog = 0, atex = 0, afunc = 0;
    float cc[4] = {0}, curc[4] = {0}, proj[16] = {0}, mv[16] = {0}, aref = 0.0f;

    fn_gi(0x0BA2u, vp);
    fn_gi(0x0C10u, sc);
    if (fn_gb) {
        fn_gb(0x0C23u, bmask);
    }
    unsigned int err_vp_sc = fn_err ? fn_err() : 0u;

    fn_gi(0x80C9u, &b_sr);
    fn_gi(0x80C8u, &b_dr);
    fn_gi(0x80CBu, &b_sa);
    fn_gi(0x80CAu, &b_da);
    fn_gi(0x8009u, &b_er);
    fn_gi(0x883Du, &b_ea);
    unsigned int err_bl = fn_err ? fn_err() : 0u;

    fn_gi(0x8CA6u, &fbo);
    fn_gi(0x8069u, &tex);
    fn_gi(0x8B8Du, &prog);
    fn_gi(0x84E0u, &atex);
    unsigned int err_obj = fn_err ? fn_err() : 0u;

    fn_gi(0x0BC1u, &afunc);
    fn_gf(0x0BC2u, &aref);
    unsigned int err_af = fn_err ? fn_err() : 0u;

    fn_gf(0x0C22u, cc);
    fn_gf(0x0B00u, curc);
    fn_gf(0x0BA7u, proj);
    fn_gf(0x0BA6u, mv);
    unsigned int err_mat = fn_err ? fn_err() : 0u;

    unsigned char en_bl = fn_en(0x0BE2u), en_af = fn_en(0x0BC0u), en_t2 = fn_en(0x0DE1u);
    unsigned char en_sc = fn_en(0x0C11u), en_dp = fn_en(0x0B71u), en_cu = fn_en(0x0B44u);
    unsigned int err_en = fn_err ? fn_err() : 0u;

    char msg[384];
    snprintf(msg, sizeof(msg),
        "[GL-STATE f=%d] surf=%dx%d vp=(%d,%d,%d,%d) sc=(%d,%d,%d,%d) fbo=%d tex=%d prog=%d atex=0x%x",
        frameNo, g_width, g_height, vp[0], vp[1], vp[2], vp[3], sc[0], sc[1], sc[2], sc[3], fbo, tex, prog, atex);
    hina_log_line(msg);

    snprintf(msg, sizeof(msg),
        "[GL-STATE f=%d] EN blend=%d alpha=%d tex2d=%d scis=%d depth=%d cull=%d mask=%d%d%d%d errGL=0x%x errES=0x%x",
        frameNo, en_bl, en_af, en_t2, en_sc, en_dp, en_cu,
        (int)(bmask[0] != 0), (int)(bmask[1] != 0), (int)(bmask[2] != 0), (int)(bmask[3] != 0),
        err_pre, err_es);
    hina_log_line(msg);

    snprintf(msg, sizeof(msg),
        "[GL-ERR-CHK f=%d] pre=0x%x/0x%x vpSc=0x%x bl=0x%x obj=0x%x af=0x%x mat=0x%x en=0x%x errHooks=%d texHooks=%d scisHooks=%d",
        frameNo, err_pre, err_es, err_vp_sc, err_bl, err_obj, err_af, err_mat, err_en, g_err_hook_hits, g_diag_tex_logs, g_scis_hook_hits);
    hina_log_line(msg);

    snprintf(msg, sizeof(msg),
        "[GL-STATE f=%d] BLEND srcRGB=0x%x dstRGB=0x%x srcA=0x%x dstA=0x%x eqRGB=0x%x eqA=0x%x afunc=0x%x aref=%.2f",
        frameNo, b_sr, b_dr, b_sa, b_da, b_er, b_ea, afunc, aref);
    hina_log_line(msg);

    snprintf(msg, sizeof(msg),
        "[GL-STATE f=%d] cc=(%.2f,%.2f,%.2f,%.2f) col=(%.2f,%.2f,%.2f,%.2f) proj=(%.5f,%.5f,%.2f,%.2f) mv=(%.2f,%.2f,%.2f,%.2f)",
        frameNo, cc[0], cc[1], cc[2], cc[3], curc[0], curc[1], curc[2], curc[3],
        proj[0], proj[5], proj[12], proj[13], mv[0], mv[5], mv[12], mv[13]);
    hina_log_line(msg);

    float px_abs = proj[0] < 0.0f ? -proj[0] : proj[0];
    float py_abs = proj[5] < 0.0f ? -proj[5] : proj[5];
    if (px_abs > 0.0001f && py_abs > 0.0001f) {
        float lw = 2.0f / px_abs;
        float lh = 2.0f / py_abs;
        if (lw >= 320.0f && lw <= 4096.0f && lh >= 240.0f && lh <= 4096.0f) {
            g_logic_w = lw;
            g_logic_h = lh;
            snprintf(msg, sizeof(msg), "[PROJ-MAP] logical=%.1fx%.1f surf=%dx%d", lw, lh, g_width, g_height);
            hina_log_line(msg);
        }
    }
}


static void diag_inspect_bound_tex(
    void *glDl, int tex_id, const char *tag, int prev_fbo, int pack_buf,
    glGetTexLevelParameteriv_fn fn_gtl, glGetTexParameteriv_fn fn_gtp,
    glGetTexImage_fn fn_gti, glPixelStorei_fn fn_ps,
    glReadPixels_fn fn_rp, glGetError_fn fn_err
) {
    int tw = 0, th = 0, ifmt = 0;
    int min_f = 0, mag_f = 0, wrap_s = 0, wrap_t = 0;
    if (fn_gtp) {
        fn_gtp(0x0DE1u, 0x2801u /* GL_TEXTURE_MIN_FILTER */, &min_f);
        fn_gtp(0x0DE1u, 0x2800u /* GL_TEXTURE_MAG_FILTER */, &mag_f);
        fn_gtp(0x0DE1u, 0x2802u /* GL_TEXTURE_WRAP_S */, &wrap_s);
        fn_gtp(0x0DE1u, 0x2803u /* GL_TEXTURE_WRAP_T */, &wrap_t);
    }
    if (fn_gtl) {
        fn_gtl(0x0DE1u, 0, 0x1000u /* GL_TEXTURE_WIDTH */, &tw);
        fn_gtl(0x0DE1u, 0, 0x1001u /* GL_TEXTURE_HEIGHT */, &th);
        fn_gtl(0x0DE1u, 0, 0x1003u /* GL_TEXTURE_INTERNAL_FORMAT */, &ifmt);
    }

    char msg[384];
    snprintf(msg, sizeof(msg),
        "[DIAG-F120-%s] texId=%d %dx%d ifmt=0x%x minF=0x%x magF=0x%x wrap=(0x%x,0x%x)",
        tag, tex_id, tw, th, ifmt, min_f, mag_f, wrap_s, wrap_t);
    hina_log_line(msg);

    if (tw <= 0 || th <= 0) return;

    int gti_ok = 0;
    int gti_all_zero = 1;
    if (fn_gti && fn_ps && pack_buf == 0 && tw <= 1024 && th <= 1024) {
        size_t total_px = (size_t)tw * (size_t)th;
        size_t bytes = total_px * 4u;
        unsigned char *buf = (unsigned char *)calloc(1, bytes);
        if (buf) {
            if (fn_err) (void)fn_err();
            fn_ps(0x0D05u /* GL_PACK_ALIGNMENT */, 1);
            fn_gti(0x0DE1u, 0, 0x1908u /* GL_RGBA */, 0x1401u /* GL_UNSIGNED_BYTE */, buf);
            unsigned int err = fn_err ? fn_err() : 0u;
            if (err == 0u) {
                int a_min = 255, a_max = 0;
                size_t zero_a = 0, nonzero_rgb = 0;
                for (size_t i = 0; i < total_px; i++) {
                    unsigned char r = buf[i * 4 + 0];
                    unsigned char g = buf[i * 4 + 1];
                    unsigned char b = buf[i * 4 + 2];
                    unsigned char a = buf[i * 4 + 3];
                    if (r || g || b || a) gti_all_zero = 0;
                    if (r || g || b) nonzero_rgb++;
                    if (a == 0) zero_a++;
                    if ((int)a < a_min) a_min = (int)a;
                    if ((int)a > a_max) a_max = (int)a;
                }
                size_t mid_i = ((size_t)(th / 2) * (size_t)tw + (size_t)(tw / 2)) * 4u;
                snprintf(msg, sizeof(msg),
                    "[DIAG-F120-%s-GTI] texId=%d rgba0=(%u,%u,%u,%u) rgbaMid=(%u,%u,%u,%u) aMin=%d aMax=%d zeroA=%zu/%zu nzRGB=%zu",
                    tag, tex_id,
                    buf[0], buf[1], buf[2], buf[3],
                    buf[mid_i + 0], buf[mid_i + 1], buf[mid_i + 2], buf[mid_i + 3],
                    a_min, a_max, zero_a, total_px, nonzero_rgb);
                hina_log_line(msg);
                gti_ok = 1;
            } else {
                snprintf(msg, sizeof(msg),
                    "[DIAG-F120-%s-GTI] texId=%d glGetTexImage err=0x%x",
                    tag, tex_id, err);
                hina_log_line(msg);
            }
            free(buf);
        }
    }

    if ((!gti_ok || gti_all_zero) && fn_rp && fn_ps && pack_buf == 0) {
        gen_fb_fn fn_genfb = (gen_fb_fn)dlsym(glDl, "glGenFramebuffers");
        bind_fb_fn fn_bindfb = (bind_fb_fn)dlsym(glDl, "glBindFramebuffer");
        fb_tex2d_fn fn_fbtex = (fb_tex2d_fn)dlsym(glDl, "glFramebufferTexture2D");
        check_fb_fn fn_chkfb = (check_fb_fn)dlsym(glDl, "glCheckFramebufferStatus");
        del_fb_fn fn_delfb = (del_fb_fn)dlsym(glDl, "glDeleteFramebuffers");
        if (fn_genfb && fn_bindfb && fn_fbtex && fn_chkfb && fn_delfb) {
            unsigned int tmp_fbo = 0;
            fn_genfb(1, &tmp_fbo);
            if (tmp_fbo != 0) {
                fn_bindfb(0x8D40u /* GL_FRAMEBUFFER */, tmp_fbo);
                fn_fbtex(0x8D40u, 0x8CE0u /* GL_COLOR_ATTACHMENT0 */, 0x0DE1u, (unsigned int)tex_id, 0);
                unsigned int st = fn_chkfb(0x8D40u);
                if (st == 0x8CD5u /* GL_FRAMEBUFFER_COMPLETE */) {
                    unsigned char p0[4] = {0}, pm[4] = {0}, pe[4] = {0};
                    fn_ps(0x0D05u, 1);
                    fn_rp(0, 0, 1, 1, 0x1908u, 0x1401u, p0);
                    fn_rp(tw / 2, th / 2, 1, 1, 0x1908u, 0x1401u, pm);
                    fn_rp(tw - 1, th - 1, 1, 1, 0x1908u, 0x1401u, pe);
                    unsigned int err = fn_err ? fn_err() : 0u;
                    snprintf(msg, sizeof(msg),
                        "[DIAG-F120-%s-FBO] texId=%d rgba0=(%u,%u,%u,%u) rgbaMid=(%u,%u,%u,%u) rgbaEnd=(%u,%u,%u,%u) err=0x%x",
                        tag, tex_id,
                        p0[0], p0[1], p0[2], p0[3],
                        pm[0], pm[1], pm[2], pm[3],
                        pe[0], pe[1], pe[2], pe[3], err);
                    hina_log_line(msg);
                } else {
                    snprintf(msg, sizeof(msg),
                        "[DIAG-F120-%s-FBO] texId=%d incomplete status=0x%x",
                        tag, tex_id, st);
                    hina_log_line(msg);
                }
                fn_bindfb(0x8D40u, (unsigned int)prev_fbo);
                fn_delfb(1, &tmp_fbo);
            }
        }
    }
}

static void diag_frame_120(int frameNo) {
    if (frameNo != 120) return;
    if (want_gles3() || !hina_is_opsu_cwd()) return;
    if (!__sync_bool_compare_and_swap(&g_diag_f120_done, 0, 1)) return;

    void *glDl = hina_get_gl_dl();
    if (!glDl) return;

    glIsEnabled_fn fn_en = (glIsEnabled_fn)dlsym(glDl, "glIsEnabled");
    glGetIntegerv_fn fn_gi = (glGetIntegerv_fn)dlsym(glDl, "glGetIntegerv");
    glGetBooleanv_fn fn_gb = (glGetBooleanv_fn)dlsym(glDl, "glGetBooleanv");
    glGetFloatv_fn fn_gf = (glGetFloatv_fn)dlsym(glDl, "glGetFloatv");
    glGetTexLevelParameteriv_fn fn_gtl = (glGetTexLevelParameteriv_fn)dlsym(glDl, "glGetTexLevelParameteriv");
    glGetTexParameteriv_fn fn_gtp = (glGetTexParameteriv_fn)dlsym(glDl, "glGetTexParameteriv");
    glGetTexEnviv_fn fn_gte = (glGetTexEnviv_fn)dlsym(glDl, "glGetTexEnviv");
    glGetTexImage_fn fn_gti = (glGetTexImage_fn)dlsym(glDl, "glGetTexImage");
    glPixelStorei_fn fn_ps = (glPixelStorei_fn)dlsym(glDl, "glPixelStorei");
    glReadPixels_fn fn_rp = (glReadPixels_fn)dlsym(glDl, "glReadPixels");
    glIsTexture_fn fn_istex = (glIsTexture_fn)dlsym(glDl, "glIsTexture");
    bind_tex_fn fn_bindtex = (bind_tex_fn)dlsym(glDl, "glBindTexture");
    glGetError_fn fn_err = (glGetError_fn)dlsym(glDl, "glGetError");
    if (!fn_en || !fn_gi) return;

    void *glesDl = dlopen("libGLESv2.so", RTLD_LAZY);
    glGetError_fn fn_es_err = glesDl ? (glGetError_fn)dlsym(glesDl, "glGetError") : NULL;
    unsigned int err_gl = fn_err ? fn_err() : 0u;
    unsigned int err_es = fn_es_err ? fn_es_err() : 0u;

    int prev_fbo = 0, prev_tex = 0, prog = 0, atex = 0, tex_env = 0, pack_buf = 0, prev_pack = 4;
    int b_sr = 0, b_dr = 0, b_sa = 0, b_da = 0, b_er = 0, b_ea = 0, afunc = 0;
    int vp[4] = {0}, sc[4] = {0};
    unsigned char bmask[4] = {0};
    float cc[4] = {0}, curc[4] = {0}, aref = 0.0f;

    fn_gi(0x8CA6u /* GL_FRAMEBUFFER_BINDING */, &prev_fbo);
    fn_gi(0x8069u /* GL_TEXTURE_BINDING_2D */, &prev_tex);
    fn_gi(0x8B8Du /* GL_CURRENT_PROGRAM */, &prog);
    fn_gi(0x84E0u /* GL_ACTIVE_TEXTURE */, &atex);
    fn_gi(0x88EDu /* GL_PIXEL_PACK_BUFFER_BINDING */, &pack_buf);
    fn_gi(0x0D05u /* GL_PACK_ALIGNMENT */, &prev_pack);
    fn_gi(0x0BA2u /* GL_VIEWPORT */, vp);
    fn_gi(0x0C10u /* GL_SCISSOR_BOX */, sc);
    fn_gi(0x80C9u, &b_sr);
    fn_gi(0x80C8u, &b_dr);
    fn_gi(0x80CBu, &b_sa);
    fn_gi(0x80CAu, &b_da);
    fn_gi(0x8009u, &b_er);
    fn_gi(0x883Du, &b_ea);
    fn_gi(0x0BC1u, &afunc);
    if (fn_gb) fn_gb(0x0C23u /* GL_COLOR_WRITEMASK */, bmask);
    if (fn_gte) fn_gte(0x2300u /* GL_TEXTURE_ENV */, 0x2200u /* GL_TEXTURE_ENV_MODE */, &tex_env);
    if (fn_gf) {
        fn_gf(0x0BC2u, &aref);
        fn_gf(0x0C22u, cc);
        fn_gf(0x0B00u, curc);
    }

    char msg[384];
    snprintf(msg, sizeof(msg),
        "[DIAG-F120] blend=%d alpha=%d tex2d=%d scis=%d depth=%d cull=%d texId=%d fbo=%d prog=%d atex=0x%x texEnv=0x%x mask=%d%d%d%d errGL=0x%x errES=0x%x texHookHits=%d",
        fn_en(0x0BE2u), fn_en(0x0BC0u), fn_en(0x0DE1u), fn_en(0x0C11u), fn_en(0x0B71u), fn_en(0x0B44u),
        prev_tex, prev_fbo, prog, atex, tex_env,
        (int)(bmask[0] != 0), (int)(bmask[1] != 0), (int)(bmask[2] != 0), (int)(bmask[3] != 0),
        err_gl, err_es, g_diag_tex_logs);
    hina_log_line(msg);

    snprintf(msg, sizeof(msg),
        "[DIAG-F120] vp=(%d,%d,%d,%d) sc=(%d,%d,%d,%d) srcRGB=0x%x dstRGB=0x%x srcA=0x%x dstA=0x%x eqRGB=0x%x eqA=0x%x afunc=0x%x aref=%.2f cc=(%.2f,%.2f,%.2f,%.2f) col=(%.2f,%.2f,%.2f,%.2f)",
        vp[0], vp[1], vp[2], vp[3], sc[0], sc[1], sc[2], sc[3],
        b_sr, b_dr, b_sa, b_da, b_er, b_ea, afunc, aref,
        cc[0], cc[1], cc[2], cc[3], curc[0], curc[1], curc[2], curc[3]);
    hina_log_line(msg);

    if (fn_rp && fn_ps && pack_buf == 0 && g_width >= 8 && g_height >= 8) {
        unsigned char c0[4] = {0}, c1[4] = {0}, c2[4] = {0}, c3[4] = {0}, c4[4] = {0};
        fn_ps(0x0D05u, 1);
        fn_rp(2, 2, 1, 1, 0x1908u, 0x1401u, c0);
        fn_rp(g_width / 4, g_height / 4, 1, 1, 0x1908u, 0x1401u, c1);
        fn_rp(g_width / 2, g_height / 2, 1, 1, 0x1908u, 0x1401u, c2);
        fn_rp((g_width * 3) / 4, g_height / 4, 1, 1, 0x1908u, 0x1401u, c3);
        fn_rp(g_width - 3, g_height - 3, 1, 1, 0x1908u, 0x1401u, c4);
        unsigned int rp_err = fn_err ? fn_err() : 0u;
        snprintf(msg, sizeof(msg),
            "[DIAG-F120-FB] fbo=%d (2,2)=(%u,%u,%u,%u) (w/4,h/4)=(%u,%u,%u,%u) (mid)=(%u,%u,%u,%u) (3w/4,h/4)=(%u,%u,%u,%u) (end)=(%u,%u,%u,%u) err=0x%x",
            prev_fbo,
            c0[0], c0[1], c0[2], c0[3],
            c1[0], c1[1], c1[2], c1[3],
            c2[0], c2[1], c2[2], c2[3],
            c3[0], c3[1], c3[2], c3[3],
            c4[0], c4[1], c4[2], c4[3], rp_err);
        hina_log_line(msg);
    }

    if (prev_tex > 0) {
        diag_inspect_bound_tex(glDl, prev_tex, "CUR", prev_fbo, pack_buf, fn_gtl, fn_gtp, fn_gti, fn_ps, fn_rp, fn_err);
    }

    /* Fallback: neu glTexImage2D hook khong duoc goi qua glXGetProcAddress (LWJGL3 goi dlsym truc tiep),
       quet moi texture hop le trong [1..75] (bo qua texture >= 2048px) de soi RGB/alpha cua GlyphPage. */
    if (g_diag_tex_logs == 0 && fn_bindtex && fn_istex) {
        for (unsigned int id = 1; id <= 75; id++) {
            if ((int)id == prev_tex) continue;
            if (!fn_istex(id)) continue;
            fn_bindtex(0x0DE1u, id);
            if (fn_gtl) {
                int sw = 0, sh = 0;
                fn_gtl(0x0DE1u, 0, 0x1000u /* GL_TEXTURE_WIDTH */, &sw);
                fn_gtl(0x0DE1u, 0, 0x1001u /* GL_TEXTURE_HEIGHT */, &sh);
                if (sw >= 2048 || sh >= 2048) continue;
            }
            diag_inspect_bound_tex(glDl, (int)id, "SCAN", prev_fbo, pack_buf, fn_gtl, fn_gtp, fn_gti, fn_ps, fn_rp, fn_err);
        }
        fn_bindtex(0x0DE1u, (unsigned int)prev_tex);
    }

    if (fn_ps && (prev_pack == 1 || prev_pack == 2 || prev_pack == 4 || prev_pack == 8)) {
        fn_ps(0x0D05u, prev_pack);
    }
    if (fn_err) (void)fn_err();
}

static void diag_menu_probe(int frameNo) {
    if (want_gles3() || !hina_is_opsu_cwd()) return;
    int ta = g_menu_probe_target_a;
    int tb = g_menu_probe_target_b;
    int hit = 0;
    if (ta > 0 && frameNo >= ta) {
        g_menu_probe_target_a = 0;
        hit = 1;
    } else if (tb > 0 && frameNo >= tb) {
        g_menu_probe_target_b = 0;
        hit = 2;
    }
    if (!hit) return;
    if (__sync_fetch_and_add(&g_menu_probes_emitted, 1) >= 6) return;

    void *glDl = hina_get_gl_dl();
    if (!glDl) return;

    glIsEnabled_fn fn_en = (glIsEnabled_fn)dlsym(glDl, "glIsEnabled");
    glGetIntegerv_fn fn_gi = (glGetIntegerv_fn)dlsym(glDl, "glGetIntegerv");
    glGetBooleanv_fn fn_gb = (glGetBooleanv_fn)dlsym(glDl, "glGetBooleanv");
    glGetFloatv_fn fn_gf = (glGetFloatv_fn)dlsym(glDl, "glGetFloatv");
    glGetTexLevelParameteriv_fn fn_gtl = (glGetTexLevelParameteriv_fn)dlsym(glDl, "glGetTexLevelParameteriv");
    glGetTexParameteriv_fn fn_gtp = (glGetTexParameteriv_fn)dlsym(glDl, "glGetTexParameteriv");
    glGetTexEnviv_fn fn_gte = (glGetTexEnviv_fn)dlsym(glDl, "glGetTexEnviv");
    glPixelStorei_fn fn_ps = (glPixelStorei_fn)dlsym(glDl, "glPixelStorei");
    glReadPixels_fn fn_rp = (glReadPixels_fn)dlsym(glDl, "glReadPixels");
    glIsTexture_fn fn_istex = (glIsTexture_fn)dlsym(glDl, "glIsTexture");
    bind_tex_fn fn_bindtex = (bind_tex_fn)dlsym(glDl, "glBindTexture");
    glGetError_fn fn_err = (glGetError_fn)dlsym(glDl, "glGetError");
    if (!fn_en || !fn_gi) return;

    void *glesDl = dlopen("libGLESv2.so", RTLD_LAZY);
    glGetError_fn fn_es_err = glesDl ? (glGetError_fn)dlsym(glesDl, "glGetError") : NULL;
    unsigned int err_pre = fn_err ? fn_err() : 0u;
    unsigned int err_es = fn_es_err ? fn_es_err() : 0u;
    if (fn_err) {
        for (int k = 0; k < 4 && fn_err() != 0u; k++) {}
    }

    int prev_fbo = 0, prev_tex = 0, prog = 0, atex = 0, tex_env = 0, pack_buf = 0, prev_pack = 4;
    int b_sr = 0, b_dr = 0, b_sa = 0, b_da = 0, b_er = 0, b_ea = 0, afunc = 0;
    int vp[4] = {0}, sc[4] = {0};
    unsigned char bmask[4] = {0};
    float cc[4] = {0}, curc[4] = {0}, proj[16] = {0}, mv[16] = {0}, aref = 0.0f;

    fn_gi(0x8CA6u, &prev_fbo);
    fn_gi(0x8069u, &prev_tex);
    fn_gi(0x8B8Du, &prog);
    fn_gi(0x84E0u, &atex);
    fn_gi(0x88EDu, &pack_buf);
    fn_gi(0x0D05u, &prev_pack);
    fn_gi(0x0BA2u, vp);
    fn_gi(0x0C10u, sc);
    fn_gi(0x80C9u, &b_sr);
    fn_gi(0x80C8u, &b_dr);
    fn_gi(0x80CBu, &b_sa);
    fn_gi(0x80CAu, &b_da);
    fn_gi(0x8009u, &b_er);
    fn_gi(0x883Du, &b_ea);
    fn_gi(0x0BC1u, &afunc);
    if (fn_gb) fn_gb(0x0C23u, bmask);
    if (fn_gte) fn_gte(0x2300u, 0x2200u, &tex_env);
    if (fn_gf) {
        fn_gf(0x0BC2u, &aref);
        fn_gf(0x0C22u, cc);
        fn_gf(0x0B00u, curc);
        fn_gf(0x0BA7u, proj);
        fn_gf(0x0BA6u, mv);
    }
    unsigned int err_after_q = fn_err ? fn_err() : 0u;

    char msg[384];
    snprintf(msg, sizeof(msg),
        "[MENU-PROBE f=%d clk=%d tag=%d] surf=%dx%d vp=(%d,%d,%d,%d) sc=(%d,%d,%d,%d) fbo=%d tex=%d prog=%d atex=0x%x texEnv=0x%x",
        frameNo, g_menu_click_count, hit, g_width, g_height,
        vp[0], vp[1], vp[2], vp[3], sc[0], sc[1], sc[2], sc[3],
        prev_fbo, prev_tex, prog, atex, tex_env);
    hina_log_line(msg);

    snprintf(msg, sizeof(msg),
        "[MENU-PROBE f=%d] EN blend=%d alpha=%d tex2d=%d scis=%d depth=%d cull=%d mask=%d%d%d%d errPre=0x%x/0x%x errQ=0x%x errHooks=%d texHooks=%d",
        frameNo,
        fn_en(0x0BE2u), fn_en(0x0BC0u), fn_en(0x0DE1u), fn_en(0x0C11u), fn_en(0x0B71u), fn_en(0x0B44u),
        (int)(bmask[0] != 0), (int)(bmask[1] != 0), (int)(bmask[2] != 0), (int)(bmask[3] != 0),
        err_pre, err_es, err_after_q, g_err_hook_hits, g_diag_tex_logs);
    hina_log_line(msg);

    snprintf(msg, sizeof(msg),
        "[MENU-PROBE f=%d] BLEND src=0x%x/0x%x a=0x%x/0x%x eq=0x%x/0x%x af=0x%x/%.2f proj=(%.5f,%.5f,%.2f,%.2f) mv=(%.2f,%.2f,%.2f,%.2f) col=(%.2f,%.2f,%.2f,%.2f)",
        frameNo, b_sr, b_dr, b_sa, b_da, b_er, b_ea, afunc, aref,
        proj[0], proj[5], proj[12], proj[13], mv[0], mv[5], mv[12], mv[13],
        curc[0], curc[1], curc[2], curc[3]);
    hina_log_line(msg);

    if (fn_rp && fn_ps && pack_buf == 0 && g_width >= 8 && g_height >= 8) {
        unsigned char c0[4] = {0}, c1[4] = {0}, c2[4] = {0}, c3[4] = {0}, c4[4] = {0};
        fn_ps(0x0D05u, 1);
        fn_rp(2, 2, 1, 1, 0x1908u, 0x1401u, c0);
        fn_rp(g_width / 4, g_height / 4, 1, 1, 0x1908u, 0x1401u, c1);
        fn_rp(g_width / 2, g_height / 2, 1, 1, 0x1908u, 0x1401u, c2);
        fn_rp((g_width * 3) / 4, g_height / 4, 1, 1, 0x1908u, 0x1401u, c3);
        fn_rp(g_width - 3, g_height - 3, 1, 1, 0x1908u, 0x1401u, c4);
        unsigned int rp_err = fn_err ? fn_err() : 0u;
        snprintf(msg, sizeof(msg),
            "[MENU-PROBE-FB f=%d] fbo=%d (2,2)=(%u,%u,%u,%u) (w/4,h/4)=(%u,%u,%u,%u) (mid)=(%u,%u,%u,%u) (3w/4,h/4)=(%u,%u,%u,%u) (end)=(%u,%u,%u,%u) err=0x%x",
            frameNo, prev_fbo,
            c0[0], c0[1], c0[2], c0[3], c1[0], c1[1], c1[2], c1[3],
            c2[0], c2[1], c2[2], c2[3], c3[0], c3[1], c3[2], c3[3],
            c4[0], c4[1], c4[2], c4[3], rp_err);
        hina_log_line(msg);
    }

    if (prev_tex > 0 && fn_gtl) {
        int tw = 0, th = 0, ifmt = 0, min_f = 0, mag_f = 0, ws = 0, wt = 0;
        fn_gtl(0x0DE1u, 0, 0x1000u, &tw);
        fn_gtl(0x0DE1u, 0, 0x1001u, &th);
        fn_gtl(0x0DE1u, 0, 0x1003u, &ifmt);
        if (fn_gtp) {
            fn_gtp(0x0DE1u, 0x2801u, &min_f);
            fn_gtp(0x0DE1u, 0x2800u, &mag_f);
            fn_gtp(0x0DE1u, 0x2802u, &ws);
            fn_gtp(0x0DE1u, 0x2803u, &wt);
        }
        snprintf(msg, sizeof(msg),
            "[MENU-TEX f=%d CUR] id=%d %dx%d ifmt=0x%x filt=(0x%x,0x%x) wrap=(0x%x,0x%x)",
            frameNo, prev_tex, tw, th, ifmt, min_f, mag_f, ws, wt);
        hina_log_line(msg);
    }

    if (hit == 2 && fn_bindtex && fn_istex && fn_gtl) {
        int shown = 0;
        for (unsigned int id = 76; id <= 256 && shown < 16; id++) {
            if ((int)id == prev_tex) continue;
            if (!fn_istex(id)) continue;
            fn_bindtex(0x0DE1u, id);
            int tw = 0, th = 0, ifmt = 0;
            fn_gtl(0x0DE1u, 0, 0x1000u, &tw);
            fn_gtl(0x0DE1u, 0, 0x1001u, &th);
            fn_gtl(0x0DE1u, 0, 0x1003u, &ifmt);
            if (tw > 0 && th > 0) {
                snprintf(msg, sizeof(msg),
                    "[MENU-TEX f=%d SCAN] id=%u %dx%d ifmt=0x%x",
                    frameNo, id, tw, th, ifmt);
                hina_log_line(msg);
                shown++;
            }
        }
        fn_bindtex(0x0DE1u, (unsigned int)prev_tex);
    }

    if (fn_ps && (prev_pack == 1 || prev_pack == 2 || prev_pack == 4 || prev_pack == 8)) {
        fn_ps(0x0D05u, prev_pack);
    }
    if (fn_err) {
        for (int k = 0; k < 4 && fn_err() != 0u; k++) {}
    }
}

static void force_opaque_alpha_fbo0(int frameNo) {
    if (want_gles3() || !hina_is_opsu_cwd()) return;
    void *glDl = hina_get_gl_dl();
    if (!glDl) return;

    typedef void (*glColorMask_fn)(unsigned char, unsigned char, unsigned char, unsigned char);
    typedef void (*glClearColor_fn)(float, float, float, float);
    typedef void (*glCap_fn)(unsigned int);

    static void *s_cached_dl = NULL;
    static glGetIntegerv_fn fn_gi = NULL;
    static glGetBooleanv_fn fn_gb = NULL;
    static glGetFloatv_fn fn_gf = NULL;
    static glIsEnabled_fn fn_en = NULL;
    static glColorMask_fn fn_cm = NULL;
    static glClearColor_fn fn_cc = NULL;
    static clear_fn fn_clr = NULL;
    static glCap_fn fn_dis = NULL;
    static glCap_fn fn_ena = NULL;
    static glReadPixels_fn fn_rp = NULL;
    static glGetError_fn fn_err = NULL;

    if (s_cached_dl != glDl) {
        s_cached_dl = glDl;
        fn_gi  = (glGetIntegerv_fn)dlsym(glDl, "glGetIntegerv");
        fn_gb  = (glGetBooleanv_fn)dlsym(glDl, "glGetBooleanv");
        fn_gf  = (glGetFloatv_fn)dlsym(glDl, "glGetFloatv");
        fn_en  = (glIsEnabled_fn)dlsym(glDl, "glIsEnabled");
        fn_cm  = (glColorMask_fn)dlsym(glDl, "glColorMask");
        fn_cc  = (glClearColor_fn)dlsym(glDl, "glClearColor");
        fn_clr = (clear_fn)dlsym(glDl, "glClear");
        fn_dis = (glCap_fn)dlsym(glDl, "glDisable");
        fn_ena = (glCap_fn)dlsym(glDl, "glEnable");
        fn_rp  = (glReadPixels_fn)dlsym(glDl, "glReadPixels");
        fn_err = (glGetError_fn)dlsym(glDl, "glGetError");
    }
    if (!fn_gi || !fn_gb || !fn_gf || !fn_en || !fn_cm || !fn_cc || !fn_clr) return;

    int prev_fbo = 0;
    fn_gi(0x8CA6u /* GL_FRAMEBUFFER_BINDING */, &prev_fbo);
    if (prev_fbo != 0) return;

    unsigned char prev_mask[4] = {1, 1, 1, 1};
    float prev_cc[4] = {0.0f, 0.0f, 0.0f, 1.0f};
    unsigned char scis_was_on = fn_en(0x0C11u /* GL_SCISSOR_TEST */);
    fn_gb(0x0C23u /* GL_COLOR_WRITEMASK */, prev_mask);
    fn_gf(0x0C22u /* GL_COLOR_CLEAR_VALUE */, prev_cc);

    if (scis_was_on && fn_dis) fn_dis(0x0C11u);
    fn_cm(0, 0, 0, 1);
    fn_cc(prev_cc[0], prev_cc[1], prev_cc[2], 1.0f);
    fn_clr(0x00004000u /* GL_COLOR_BUFFER_BIT */);

    /* Khoi phuc trang thai */
    fn_cm(prev_mask[0], prev_mask[1], prev_mask[2], prev_mask[3]);
    fn_cc(prev_cc[0], prev_cc[1], prev_cc[2], prev_cc[3]);
    if (scis_was_on && fn_ena) fn_ena(0x0C11u);

    if (frameNo == 120 && fn_rp) {
        int pack_buf = 0;
        fn_gi(0x88EDu /* GL_PIXEL_PACK_BUFFER_BINDING */, &pack_buf);
        if (pack_buf == 0) {
            unsigned char p_q[4] = {0, 0, 0, 0}, p_m[4] = {0, 0, 0, 0};
            int sw = g_width > 0 ? g_width : 1;
            int sh = g_height > 0 ? g_height : 1;
            fn_rp(sw / 4, sh / 4, 1, 1, 0x1908u /* GL_RGBA */, 0x1401u /* GL_UNSIGNED_BYTE */, p_q);
            fn_rp(sw / 2, sh / 2, 1, 1, 0x1908u /* GL_RGBA */, 0x1401u /* GL_UNSIGNED_BYTE */, p_m);
            unsigned int err = fn_err ? fn_err() : 0;
            char msg[192];
            snprintf(msg, sizeof(msg),
                "[ALPHA-FIX f=120] (w/4,h/4)=(%u,%u,%u,%u) (mid)=(%u,%u,%u,%u) prevMask=%d%d%d%d err=0x%x",
                p_q[0], p_q[1], p_q[2], p_q[3], p_m[0], p_m[1], p_m[2], p_m[3],
                prev_mask[0] ? 1 : 0, prev_mask[1] ? 1 : 0, prev_mask[2] ? 1 : 0, prev_mask[3] ? 1 : 0, err);
            hina_log_line(msg);
        }
    }
}

static int g_diag_selftest_done = 0;

static void diag_blend_selftest_f120(int frameNo) {
    if (frameNo != 120) return;
    if (want_gles3() || !hina_is_opsu_cwd()) return;
    if (!__sync_bool_compare_and_swap(&g_diag_selftest_done, 0, 1)) return;
    if (g_width < 256 || g_height < 128) return;

    void *glDl = hina_get_gl_dl();
    if (!glDl) return;

    typedef void (*glCap_fn)(unsigned int);
    typedef void (*glBlendFunc_fn)(unsigned int, unsigned int);
    typedef void (*glBlendFuncSep_fn)(unsigned int, unsigned int, unsigned int, unsigned int);
    typedef void (*glBlendEq_fn)(unsigned int);
    typedef void (*glBlendEqSep_fn)(unsigned int, unsigned int);
    typedef void (*glColorMask_fn)(unsigned char, unsigned char, unsigned char, unsigned char);
    typedef void (*glClearColor_fn)(float, float, float, float);
    typedef void (*glViewport_fn)(int, int, int, int);
    typedef void (*glScissor_fn)(int, int, int, int);
    typedef void (*glMatrixMode_fn)(unsigned int);
    typedef void (*glMatVoid_fn)(void);
    typedef void (*glOrtho_fn)(double, double, double, double, double, double);
    typedef void (*glActiveTex_fn)(unsigned int);
    typedef void (*glUseProg_fn)(unsigned int);
    typedef void (*glTexEnvi_fn)(unsigned int, unsigned int, int);
    typedef void (*glTexParami_fn)(unsigned int, unsigned int, int);
    typedef void (*glColor4f_fn)(float, float, float, float);
    typedef void (*glTexCoord2f_fn)(float, float);
    typedef void (*glVertex2f_fn)(float, float);
    typedef void (*glBegin_fn)(unsigned int);
    typedef void (*glEnd_fn)(void);
    typedef void (*glFinish_fn)(void);

    glIsEnabled_fn      fn_en      = (glIsEnabled_fn)dlsym(glDl, "glIsEnabled");
    glGetIntegerv_fn    fn_gi      = (glGetIntegerv_fn)dlsym(glDl, "glGetIntegerv");
    glGetBooleanv_fn    fn_gb      = (glGetBooleanv_fn)dlsym(glDl, "glGetBooleanv");
    glGetFloatv_fn      fn_gf      = (glGetFloatv_fn)dlsym(glDl, "glGetFloatv");
    glGetTexEnviv_fn    fn_gte     = (glGetTexEnviv_fn)dlsym(glDl, "glGetTexEnviv");
    glIsTexture_fn      fn_istex   = (glIsTexture_fn)dlsym(glDl, "glIsTexture");
    glGetError_fn       fn_err     = (glGetError_fn)dlsym(glDl, "glGetError");
    glPixelStorei_fn    fn_ps      = (glPixelStorei_fn)dlsym(glDl, "glPixelStorei");
    glReadPixels_fn     fn_rp      = (glReadPixels_fn)dlsym(glDl, "glReadPixels");
    gen_tex_fn          fn_gentex  = (gen_tex_fn)dlsym(glDl, "glGenTextures");
    bind_tex_fn         fn_bindtex = (bind_tex_fn)dlsym(glDl, "glBindTexture");
    del_tex_fn          fn_deltex  = (del_tex_fn)dlsym(glDl, "glDeleteTextures");
    tex_img2d_fn        fn_teximg  = (tex_img2d_fn)dlsym(glDl, "glTexImage2D");
    bind_fb_fn          fn_bindfb  = (bind_fb_fn)dlsym(glDl, "glBindFramebuffer");
    clear_fn            fn_clr     = (clear_fn)dlsym(glDl, "glClear");
    glCap_fn            fn_ena     = (glCap_fn)dlsym(glDl, "glEnable");
    glCap_fn            fn_dis     = (glCap_fn)dlsym(glDl, "glDisable");
    glBlendFunc_fn      fn_bf      = (glBlendFunc_fn)dlsym(glDl, "glBlendFunc");
    glBlendFuncSep_fn   fn_bfs     = (glBlendFuncSep_fn)dlsym(glDl, "glBlendFuncSeparate");
    glBlendEq_fn        fn_beq     = (glBlendEq_fn)dlsym(glDl, "glBlendEquation");
    glBlendEqSep_fn     fn_beqs    = (glBlendEqSep_fn)dlsym(glDl, "glBlendEquationSeparate");
    glColorMask_fn      fn_cm      = (glColorMask_fn)dlsym(glDl, "glColorMask");
    glClearColor_fn     fn_cc      = (glClearColor_fn)dlsym(glDl, "glClearColor");
    glViewport_fn       fn_vp      = (glViewport_fn)dlsym(glDl, "glViewport");
    glScissor_fn        fn_sc      = (glScissor_fn)dlsym(glDl, "glScissor");
    glMatrixMode_fn     fn_mm      = (glMatrixMode_fn)dlsym(glDl, "glMatrixMode");
    glMatVoid_fn        fn_pushm   = (glMatVoid_fn)dlsym(glDl, "glPushMatrix");
    glMatVoid_fn        fn_popm    = (glMatVoid_fn)dlsym(glDl, "glPopMatrix");
    glMatVoid_fn        fn_ident   = (glMatVoid_fn)dlsym(glDl, "glLoadIdentity");
    glOrtho_fn          fn_ortho   = (glOrtho_fn)dlsym(glDl, "glOrtho");
    glActiveTex_fn      fn_atex    = (glActiveTex_fn)dlsym(glDl, "glActiveTexture");
    glUseProg_fn        fn_usep    = (glUseProg_fn)dlsym(glDl, "glUseProgram");
    glTexEnvi_fn        fn_te      = (glTexEnvi_fn)dlsym(glDl, "glTexEnvi");
    glTexParami_fn      fn_tp      = (glTexParami_fn)dlsym(glDl, "glTexParameteri");
    glColor4f_fn        fn_col4    = (glColor4f_fn)dlsym(glDl, "glColor4f");
    glTexCoord2f_fn     fn_tc2     = (glTexCoord2f_fn)dlsym(glDl, "glTexCoord2f");
    glVertex2f_fn       fn_v2      = (glVertex2f_fn)dlsym(glDl, "glVertex2f");
    glBegin_fn          fn_begin   = (glBegin_fn)dlsym(glDl, "glBegin");
    glEnd_fn            fn_end     = (glEnd_fn)dlsym(glDl, "glEnd");
    glFinish_fn         fn_fin     = (glFinish_fn)dlsym(glDl, "glFinish");

    if (!fn_en || !fn_gi || !fn_gb || !fn_gf || !fn_ps || !fn_rp ||
        !fn_clr || !fn_ena || !fn_dis || !fn_bf || !fn_cm || !fn_cc ||
        !fn_vp || !fn_sc || !fn_mm || !fn_pushm || !fn_popm || !fn_ident ||
        !fn_ortho || !fn_col4 || !fn_tc2 || !fn_v2 || !fn_begin || !fn_end ||
        !fn_bindtex || !fn_gentex || !fn_deltex || !fn_teximg) {
        hina_log_line("[SELFTEST-F120] Thieu ham GL de chay selftest!");
        return;
    }

    void *glesDl = dlopen("libGLESv2.so", RTLD_LAZY);
    glIsEnabled_fn   es_en  = glesDl ? (glIsEnabled_fn)dlsym(glesDl, "glIsEnabled") : NULL;
    glGetIntegerv_fn es_gi  = glesDl ? (glGetIntegerv_fn)dlsym(glesDl, "glGetIntegerv") : NULL;
    glGetError_fn    es_err = glesDl ? (glGetError_fn)dlsym(glesDl, "glGetError") : NULL;

    /* Luu trang thai GL hien tai */
    int prev_fbo = 0, prev_prog = 0, prev_atex = 0x84C0, prev_tex = 0, prev_mm = 0x1700;
    int prev_pack_buf = 0, prev_unpack_buf = 0, prev_pack = 4, prev_unpack = 4;
    int prev_tex_env = 0x2100;
    int prev_vp[4] = {0}, prev_sc[4] = {0};
    int b_sr = 0x0302, b_dr = 0x0303, b_sa = 0x0302, b_da = 0x0303;
    int b_er = 0x8006, b_ea = 0x8006;
    unsigned char prev_mask[4] = {1, 1, 1, 1};
    float prev_cc[4] = {0}, prev_col[4] = {1, 1, 1, 1};

    unsigned char was_blend = fn_en(0x0BE2u);
    unsigned char was_alpha = fn_en(0x0BC0u);
    unsigned char was_tex2d = fn_en(0x0DE1u);
    unsigned char was_scis  = fn_en(0x0C11u);
    unsigned char was_depth = fn_en(0x0B71u);
    unsigned char was_cull  = fn_en(0x0B44u);
    unsigned char was_sten  = fn_en(0x0B90u);
    unsigned char was_light = fn_en(0x0B50u);
    unsigned char was_fog   = fn_en(0x0B60u);

    fn_gi(0x8CA6u, &prev_fbo);
    fn_gi(0x8B8Du, &prev_prog);
    fn_gi(0x84E0u, &prev_atex);
    fn_gi(0x8069u, &prev_tex);
    fn_gi(0x0BA0u, &prev_mm);
    fn_gi(0x88EDu, &prev_pack_buf);
    fn_gi(0x88EFu, &prev_unpack_buf);
    fn_gi(0x0D05u, &prev_pack);
    fn_gi(0x0CF5u, &prev_unpack);
    fn_gi(0x0BA2u, prev_vp);
    fn_gi(0x0C10u, prev_sc);
    fn_gi(0x80C9u, &b_sr);
    fn_gi(0x80C8u, &b_dr);
    fn_gi(0x80CBu, &b_sa);
    fn_gi(0x80CAu, &b_da);
    fn_gi(0x8009u, &b_er);
    fn_gi(0x883Du, &b_ea);
    fn_gb(0x0C23u, prev_mask);
    fn_gf(0x0C22u, prev_cc);
    fn_gf(0x0B00u, prev_col);
    if (fn_gte) fn_gte(0x2300u, 0x2200u, &prev_tex_env);

    if (prev_pack_buf != 0 || prev_unpack_buf != 0) {
        char msg[160];
        snprintf(msg, sizeof(msg), "[SELFTEST-F120] Bo qua vi PBO dang bind (pack=%d unpack=%d)", prev_pack_buf, prev_unpack_buf);
        hina_log_line(msg);
        return;
    }

    int real_tex = (fn_istex && fn_istex(75u)) ? 75 : prev_tex;

    /* Xoa hang doi loi truoc khi test */
    if (fn_err) { while (fn_err() != 0u) {} }
    if (es_err) { while (es_err() != 0u) {} }

    /* Ep trang thai ve co ban nhat len FBO 0 */
    if (prev_fbo != 0 && fn_bindfb) fn_bindfb(0x8D40u, 0u);
    if (prev_prog != 0 && fn_usep) fn_usep(0u);
    if (fn_atex) fn_atex(0x84C0u);
    fn_dis(0x0BC0u); /* GL_ALPHA_TEST */
    fn_dis(0x0B71u); /* GL_DEPTH_TEST */
    fn_dis(0x0B44u); /* GL_CULL_FACE */
    fn_dis(0x0B90u); /* GL_STENCIL_TEST */
    fn_dis(0x0B50u); /* GL_LIGHTING */
    fn_dis(0x0B60u); /* GL_FOG */
    fn_cm(1, 1, 1, 1);

    fn_ena(0x0C11u); /* GL_SCISSOR_TEST */
    fn_sc(0, 0, 256, 96);
    fn_vp(0, 0, g_width, g_height);
    fn_cc(0.0f, 0.5f, 1.0f, 1.0f); /* xanh duong nen ~ (0,128,255,255) */
    fn_clr(0x00004000u);

    fn_ena(0x0BE2u); /* GL_BLEND */
    if (fn_beqs) fn_beqs(0x8006u, 0x8006u);
    else if (fn_beq) fn_beq(0x8006u);
    if (fn_bfs) fn_bfs(0x0302u, 0x0303u, 0x0302u, 0x0303u);
    else fn_bf(0x0302u, 0x0303u);

    fn_mm(0x1701u); /* GL_PROJECTION */
    fn_pushm();
    fn_ident();
    fn_ortho(0.0, (double)g_width, 0.0, (double)g_height, -1.0, 1.0);
    fn_mm(0x1700u); /* GL_MODELVIEW */
    fn_pushm();
    fn_ident();

    /* --- Test A: texture RGBA 4x4 tu tao (trai=do dac A=255, phai=den trong suot A=0) --- */
    unsigned char syn_px[4 * 4 * 4];
    for (int y = 0; y < 4; y++) {
        for (int x = 0; x < 4; x++) {
            int i = (y * 4 + x) * 4;
            if (x < 2) { syn_px[i] = 255; syn_px[i+1] = 0; syn_px[i+2] = 0; syn_px[i+3] = 255; }
            else       { syn_px[i] = 0;   syn_px[i+1] = 0; syn_px[i+2] = 0; syn_px[i+3] = 0;   }
        }
    }
    unsigned int syn_tex = 0;
    fn_gentex(1, &syn_tex);
    fn_ena(0x0DE1u);
    fn_bindtex(0x0DE1u, syn_tex);
    if (fn_tp) {
        fn_tp(0x0DE1u, 0x2801u, 0x2600); /* GL_NEAREST */
        fn_tp(0x0DE1u, 0x2800u, 0x2600);
        fn_tp(0x0DE1u, 0x2802u, 0x812F); /* GL_CLAMP_TO_EDGE */
        fn_tp(0x0DE1u, 0x2803u, 0x812F);
    }
    if (fn_te) fn_te(0x2300u, 0x2200u, 0x2100); /* GL_MODULATE */
    fn_ps(0x0CF5u, 1);
    fn_teximg(0x0DE1u, 0, 0x1908, 4, 4, 0, 0x1908u, 0x1401u, syn_px);

    fn_col4(1.0f, 1.0f, 1.0f, 1.0f);
    fn_begin(0x0007u); /* GL_QUADS */
    fn_tc2(0.0f, 0.0f); fn_v2(16.0f, 16.0f);
    fn_tc2(1.0f, 0.0f); fn_v2(80.0f, 16.0f);
    fn_tc2(1.0f, 1.0f); fn_v2(80.0f, 80.0f);
    fn_tc2(0.0f, 1.0f); fn_v2(16.0f, 80.0f);
    fn_end();
    if (fn_fin) fn_fin();

    /* Doc trang thai THUC TE ben duoi libGLESv2 sau khi GL4ES da flush lenh ve */
    int es_b = -1, es_sr = -1, es_dr = -1, es_sa = -1, es_da = -1;
    unsigned int err_a_gl = fn_err ? fn_err() : 0u;
    unsigned int err_a_es = es_err ? es_err() : 0u;
    if (es_en) es_b = (int)es_en(0x0BE2u);
    if (es_gi) {
        es_gi(0x80C9u, &es_sr);
        es_gi(0x80C8u, &es_dr);
        es_gi(0x80CBu, &es_sa);
        es_gi(0x80CAu, &es_da);
    }

    /* --- Test B: quad KHONG texture, vertex color xanh la (0,1,0,0) alpha=0 --- */
    fn_dis(0x0DE1u);
    fn_col4(0.0f, 1.0f, 0.0f, 0.0f);
    fn_begin(0x0007u);
    fn_v2(96.0f,  16.0f);
    fn_v2(160.0f, 16.0f);
    fn_v2(160.0f, 80.0f);
    fn_v2(96.0f,  80.0f);
    fn_end();
    if (fn_fin) fn_fin();
    unsigned int err_b_gl = fn_err ? fn_err() : 0u;

    /* --- Test C: texture con tro that cua opsu! (texId=75 neu ton tai) --- */
    fn_ena(0x0DE1u);
    fn_bindtex(0x0DE1u, (unsigned int)real_tex);
    if (fn_te) fn_te(0x2300u, 0x2200u, 0x2100);
    fn_col4(1.0f, 1.0f, 1.0f, 1.0f);
    fn_begin(0x0007u);
    fn_tc2(0.0f, 0.0f); fn_v2(176.0f, 16.0f);
    fn_tc2(1.0f, 0.0f); fn_v2(240.0f, 16.0f);
    fn_tc2(1.0f, 1.0f); fn_v2(240.0f, 80.0f);
    fn_tc2(0.0f, 1.0f); fn_v2(176.0f, 80.0f);
    fn_end();
    if (fn_fin) fn_fin();
    unsigned int err_c_gl = fn_err ? fn_err() : 0u;

    /* Doc ket qua pixel tu FBO 0 */
    unsigned char bg[4] = {0}, p_red[4] = {0}, p_a0[4] = {0}, p_va0[4] = {0}, p_ccor[4] = {0}, p_cmid[4] = {0};
    fn_ps(0x0D05u, 1);
    fn_rp(8,   8,  1, 1, 0x1908u, 0x1401u, bg);
    fn_rp(32,  48, 1, 1, 0x1908u, 0x1401u, p_red);
    fn_rp(64,  48, 1, 1, 0x1908u, 0x1401u, p_a0);
    fn_rp(128, 48, 1, 1, 0x1908u, 0x1401u, p_va0);
    fn_rp(178, 18, 1, 1, 0x1908u, 0x1401u, p_ccor);
    fn_rp(208, 48, 1, 1, 0x1908u, 0x1401u, p_cmid);
    unsigned int err_rp = fn_err ? fn_err() : 0u;

    char msg[384];
    snprintf(msg, sizeof(msg),
        "[SELFTEST-F120] bg=(%u,%u,%u,%u) synRed=(%u,%u,%u,%u) synA0=(%u,%u,%u,%u) untexA0=(%u,%u,%u,%u) tex%dCor=(%u,%u,%u,%u) tex%dMid=(%u,%u,%u,%u)",
        bg[0], bg[1], bg[2], bg[3],
        p_red[0], p_red[1], p_red[2], p_red[3],
        p_a0[0], p_a0[1], p_a0[2], p_a0[3],
        p_va0[0], p_va0[1], p_va0[2], p_va0[3],
        real_tex, p_ccor[0], p_ccor[1], p_ccor[2], p_ccor[3],
        real_tex, p_cmid[0], p_cmid[1], p_cmid[2], p_cmid[3]);
    hina_log_line(msg);

    snprintf(msg, sizeof(msg),
        "[SELFTEST-F120-ES] esBlend=%d esSrcRGB=0x%x esDstRGB=0x%x esSrcA=0x%x esDstA=0x%x errA=0x%x/0x%x errB=0x%x errC=0x%x errRP=0x%x",
        es_b, es_sr, es_dr, es_sa, es_da, err_a_gl, err_a_es, err_b_gl, err_c_gl, err_rp);
    hina_log_line(msg);

    /* Xoa texture tam va khoi phuc toan bo trang thai GL */
    fn_bindtex(0x0DE1u, (unsigned int)prev_tex);
    if (syn_tex != 0u) fn_deltex(1, &syn_tex);
    if (fn_te) fn_te(0x2300u, 0x2200u, prev_tex_env);

    fn_mm(0x1700u); fn_popm();
    fn_mm(0x1701u); fn_popm();
    fn_mm((unsigned int)prev_mm);

    fn_vp(prev_vp[0], prev_vp[1], prev_vp[2], prev_vp[3]);
    fn_sc(prev_sc[0], prev_sc[1], prev_sc[2], prev_sc[3]);
    fn_cc(prev_cc[0], prev_cc[1], prev_cc[2], prev_cc[3]);
    fn_cm(prev_mask[0], prev_mask[1], prev_mask[2], prev_mask[3]);
    fn_col4(prev_col[0], prev_col[1], prev_col[2], prev_col[3]);

    if (fn_beqs) fn_beqs((unsigned int)b_er, (unsigned int)b_ea);
    else if (fn_beq) fn_beq((unsigned int)b_er);
    if (fn_bfs) fn_bfs((unsigned int)b_sr, (unsigned int)b_dr, (unsigned int)b_sa, (unsigned int)b_da);
    else fn_bf((unsigned int)b_sr, (unsigned int)b_dr);

    if (fn_ps) {
        if (prev_pack == 1 || prev_pack == 2 || prev_pack == 4 || prev_pack == 8) fn_ps(0x0D05u, prev_pack);
        if (prev_unpack == 1 || prev_unpack == 2 || prev_unpack == 4 || prev_unpack == 8) fn_ps(0x0CF5u, prev_unpack);
    }

    if (was_blend) fn_ena(0x0BE2u); else fn_dis(0x0BE2u);
    if (was_alpha) fn_ena(0x0BC0u); else fn_dis(0x0BC0u);
    if (was_tex2d) fn_ena(0x0DE1u); else fn_dis(0x0DE1u);
    if (was_scis)  fn_ena(0x0C11u); else fn_dis(0x0C11u);
    if (was_depth) fn_ena(0x0B71u); else fn_dis(0x0B71u);
    if (was_cull)  fn_ena(0x0B44u); else fn_dis(0x0B44u);
    if (was_sten)  fn_ena(0x0B90u); else fn_dis(0x0B90u);
    if (was_light) fn_ena(0x0B50u); else fn_dis(0x0B50u);
    if (was_fog)   fn_ena(0x0B60u); else fn_dis(0x0B60u);

    if (fn_atex) fn_atex((unsigned int)prev_atex);
    if (prev_prog != 0 && fn_usep) fn_usep((unsigned int)prev_prog);
    if (prev_fbo != 0 && fn_bindfb) fn_bindfb(0x8D40u, (unsigned int)prev_fbo);
    if (fn_err) (void)fn_err();
}

__attribute__((visibility("default"))) void pojavSwapBuffers(void) {
    if (g_display != EGL_NO_DISPLAY && g_surface != EGL_NO_SURFACE) {
        if (__sync_bool_compare_and_swap(&g_swap_started, 0, 1)) {
            char msg[96];
            snprintf(msg, sizeof(msg), "[EGL] Bat dau eglSwapBuffers lan dau (tid=%ld)", hina_tid());
            hina_log_line(msg);
        }
        const int next_frame = g_frame_count + 1;
        probe_gl_state_on_frame(next_frame);
        hina_sync_opsu_dims();
        diag_frame_120(next_frame);
        diag_menu_probe(next_frame);
        sync_gl4es_blend_to_es(next_frame);
        diag_blend_selftest_f120(next_frame);
        force_opaque_alpha_fbo0(next_frame);
        if (eglSwapBuffers(g_display, g_surface)) {
            g_frame_count++;
            if (g_frame_count == 1) {
                hina_log_line("[EGL] FIRST_FRAME Khung hinh dau tien cua Minecraft da ve len man hinh!");
            } else if (g_frame_count == 60) {
                hina_log_line("[EGL] Da ve du 60 khung hinh lien tuc!");
            }
        }
    }
}

__attribute__((visibility("default"))) void pojavSwapInterval(int interval) {
    if (g_display != EGL_NO_DISPLAY) eglSwapInterval(g_display, interval);
}

__attribute__((visibility("default"))) void pojavDestroyContext(void *window) {
    if (window && g_display != EGL_NO_DISPLAY) eglDestroyContext(g_display, (EGLContext)window);
}

__attribute__((visibility("default"))) void pojavTerminate(void) {
    pthread_mutex_lock(&g_egl_lock);
    if (g_display != EGL_NO_DISPLAY) {
        eglMakeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_surface != EGL_NO_SURFACE) { eglDestroySurface(g_display, g_surface); g_surface = EGL_NO_SURFACE; }
        eglTerminate(g_display);
        g_display = EGL_NO_DISPLAY;
    }
    g_first_make_current = 0;
    g_frame_count = 0;
    g_synced_w = 0;
    g_synced_h = 0;
    g_cfg_logged = 0;
    g_ctx_tid = 0;
    g_swap_started = 0;
    g_gl_fb_logs = 0;
    g_fbo_logs = 0;
    g_fbo_res_logs = 0;
    g_gpa_logs = 0;
    g_cur_send_logs = 0;
    g_cur_pump_logs = 0;
    g_win_attr_logs = 0;
    g_gl_probe_mask = 0;
    g_diag_tex_logs = 0;
    g_diag_f120_done = 0;
    g_vidmode_logged = 0;
    g_winsize_logged = 0;
    g_err_hook_hits = 0;
    g_err_trap_logs = 0;
    g_menu_click_count = 0;
    g_menu_probe_target_a = 0;
    g_menu_probe_target_b = 0;
    g_menu_probes_emitted = 0;
    g_logic_w = 0.0f;
    g_logic_h = 0.0f;
    g_scis_hook_hits = 0;
    g_scis_hook_logs = 0;
    g_dims_last_w = 0;
    g_dims_last_h = 0;
    g_dims_last_lw = 0.0f;
    g_dims_last_lh = 0.0f;
    g_dims_find_tries = 0;
    pthread_mutex_unlock(&g_egl_lock);
}

__attribute__((visibility("default"))) void *pojavGetCurrentContext(void) {
    EGLContext ctx = eglGetCurrentContext();
    return ctx == EGL_NO_CONTEXT ? NULL : (void *)ctx;
}

__attribute__((visibility("default"))) void pojavSetWindowHint(int hint, int value) {
    (void)hint; (void)value;
}

__attribute__((visibility("default"))) void pojavStartPumping(void) {}
__attribute__((visibility("default"))) void pojavStopPumping(void) {}

__attribute__((visibility("default"))) void pojavPumpEvents(void *window) {
    hina_sync_glfw_from_c();

    if (g_fb_dirty && g_cb_fb_size && g_width > 0 && g_height > 0) {
        g_fb_dirty = 0;
        char msg[96];
        snprintf(msg, sizeof(msg), "[EGL] Da gui FramebufferSize %dx%d cho Minecraft!", g_width, g_height);
        hina_log_line(msg);
        g_cb_fb_size(window, g_width, g_height);
    }
    if (g_win_dirty && g_cb_win_size && g_width > 0 && g_height > 0) {
        g_win_dirty = 0;
        g_cb_win_size(window, g_width, g_height);
    }

    HinaInputEvent batch[64];
    int count = 0;
    pthread_mutex_lock(&g_in_lock);
    while (g_ev_head != g_ev_tail && count < 64) {
        batch[count++] = g_ev_q[g_ev_head];
        g_ev_head = (g_ev_head + 1) % MAX_EV;
    }
    pthread_mutex_unlock(&g_in_lock);

    for (int i = 0; i < count; i++) {
        HinaInputEvent *e = &batch[i];
        switch (e->type) {
            case EV_CURSOR_POS:
                if (__sync_fetch_and_add(&g_cur_pump_logs, 1) < 15) {
                    char msg[160];
                    snprintf(msg, sizeof(msg), "[CUR-PUMP] (%.1f, %.1f) cb=%p grab=%d", e->d1, e->d2, (void *)g_cb_cursor_pos, g_is_grabbing);
                    hina_log_line(msg);
                }
                if (g_cb_cursor_pos) g_cb_cursor_pos(window, e->d1, e->d2);
                break;
            case EV_MOUSE_BTN:
                if (g_cb_mouse_btn) g_cb_mouse_btn(window, e->i1, e->i2, e->i3);
                break;
            case EV_KEY:
                if (g_cb_key) g_cb_key(window, e->i1, e->i2, e->i3, e->i4);
                break;
            case EV_CHAR:
                if (g_cb_char) g_cb_char(window, (unsigned int)e->i1);
                else if (g_cb_char_mods) g_cb_char_mods(window, (unsigned int)e->i1, 0);
                break;
            case EV_SCROLL:
                if (g_cb_scroll) g_cb_scroll(window, e->d1, e->d2);
                break;
        }
    }
}

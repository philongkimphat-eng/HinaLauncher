#include <jni.h>
#include <dlfcn.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <android/log.h>
#include <pthread.h>
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/stat.h>

#define RETRO_TAG "HinaRetro"

#ifndef EGL_OPENGL_ES3_BIT
#define EGL_OPENGL_ES3_BIT 0x0040
#endif
#ifndef EGL_CONTEXT_MAJOR_VERSION_KHR
#define EGL_CONTEXT_MAJOR_VERSION_KHR 0x3098
#endif
#ifndef EGL_CONTEXT_MINOR_VERSION_KHR
#define EGL_CONTEXT_MINOR_VERSION_KHR 0x30FB
#endif

/* ===== Hang so & kieu ABI chuan cua libretro.h ===== */
#define RETRO_PIXEL_FORMAT_0RGB1555 0
#define RETRO_PIXEL_FORMAT_XRGB8888 1
#define RETRO_PIXEL_FORMAT_RGB565   2

#define RETRO_DEVICE_JOYPAD         1
#define RETRO_DEVICE_ANALOG         5
#define RETRO_DEVICE_ID_JOYPAD_MASK 256

#define RETRO_DEVICE_INDEX_ANALOG_LEFT  0
#define RETRO_DEVICE_INDEX_ANALOG_RIGHT 1
#define RETRO_DEVICE_ID_ANALOG_X        0
#define RETRO_DEVICE_ID_ANALOG_Y        1

#define RETRO_MEMORY_SAVE_RAM       0

#define RETRO_ENVIRONMENT_EXPERIMENTAL                  0x10000u
#define RETRO_ENVIRONMENT_GET_CAN_DUPE                  3
#define RETRO_ENVIRONMENT_SET_MESSAGE                   6
#define RETRO_ENVIRONMENT_SHUTDOWN                      7
#define RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL         8
#define RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY          9
#define RETRO_ENVIRONMENT_SET_PIXEL_FORMAT              10
#define RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS         11
#define RETRO_ENVIRONMENT_SET_HW_RENDER                 14
#define RETRO_ENVIRONMENT_GET_VARIABLE                  15
#define RETRO_ENVIRONMENT_SET_VARIABLES                 16
#define RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE           17
#define RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES 24
#define RETRO_ENVIRONMENT_GET_LOG_INTERFACE             27
#define RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY     30
#define RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY            31
#define RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO            32
#define RETRO_ENVIRONMENT_SET_GEOMETRY                  37
#define RETRO_ENVIRONMENT_GET_USERNAME                  38
#define RETRO_ENVIRONMENT_GET_LANGUAGE                  39
#define RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE       (41 | RETRO_ENVIRONMENT_EXPERIMENTAL)
#define RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT         (44 | RETRO_ENVIRONMENT_EXPERIMENTAL)
#define RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE        (47 | RETRO_ENVIRONMENT_EXPERIMENTAL)
#define RETRO_ENVIRONMENT_GET_FASTFORWARDING            (49 | RETRO_ENVIRONMENT_EXPERIMENTAL)
#define RETRO_ENVIRONMENT_GET_TARGET_REFRESH_RATE       (50 | RETRO_ENVIRONMENT_EXPERIMENTAL)
#define RETRO_ENVIRONMENT_GET_INPUT_BITMASKS            (51 | RETRO_ENVIRONMENT_EXPERIMENTAL)
#define RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION      52
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS              53
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL         54
#define RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER       56
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2           67
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL      68

#define RETRO_HW_FRAME_BUFFER_VALID ((void *)-1)

#define RETRO_HW_CONTEXT_NONE             0
#define RETRO_HW_CONTEXT_OPENGL           1
#define RETRO_HW_CONTEXT_OPENGLES2        2
#define RETRO_HW_CONTEXT_OPENGL_CORE      3
#define RETRO_HW_CONTEXT_OPENGLES3        4
#define RETRO_HW_CONTEXT_OPENGLES_VERSION 5
#define RETRO_HW_CONTEXT_VULKAN           6

#define RETRO_ACTION_SAVE_STATE 1
#define RETRO_ACTION_LOAD_STATE 2
#define RETRO_ACTION_RESET      3
#define RETRO_ACTION_SAVE_SRM   4

struct retro_system_info {
    const char *library_name;
    const char *library_version;
    const char *valid_extensions;
    bool need_fullpath;
    bool block_extract;
};

struct retro_game_info {
    const char *path;
    const void *data;
    size_t size;
    const char *meta;
};

struct retro_game_geometry {
    unsigned base_width;
    unsigned base_height;
    unsigned max_width;
    unsigned max_height;
    float aspect_ratio;
};

struct retro_system_timing {
    double fps;
    double sample_rate;
};

struct retro_system_av_info {
    struct retro_game_geometry geometry;
    struct retro_system_timing timing;
};

struct retro_variable {
    const char *key;
    const char *value;
};

struct retro_message {
    const char *msg;
    unsigned frames;
};

typedef void (*retro_log_printf_t)(int level, const char *fmt, ...);
struct retro_log_callback {
    retro_log_printf_t log;
};

typedef void (*retro_hw_context_reset_t)(void);
typedef uintptr_t (*retro_hw_get_current_framebuffer_t)(void);
typedef void (*retro_proc_address_t)(void);
typedef retro_proc_address_t (*retro_hw_get_proc_address_t)(const char *sym);

/* Khop ABI libretro.h (aarch64: 64 bytes) */
struct retro_hw_render_callback {
    int context_type;
    retro_hw_context_reset_t context_reset;
    retro_hw_get_current_framebuffer_t get_current_framebuffer;
    retro_hw_get_proc_address_t get_proc_address;
    bool depth;
    bool stencil;
    bool bottom_left_origin;
    unsigned version_major;
    unsigned version_minor;
    bool cache_context;
    retro_hw_context_reset_t context_destroy;
    bool debug_context;
};

typedef bool (*retro_environment_t)(unsigned cmd, void *data);
typedef void (*retro_video_refresh_t)(const void *data, unsigned width, unsigned height, size_t pitch);
typedef void (*retro_audio_sample_t)(int16_t left, int16_t right);
typedef size_t (*retro_audio_sample_batch_t)(const int16_t *data, size_t frames);
typedef void (*retro_input_poll_t)(void);
typedef int16_t (*retro_input_state_t)(unsigned port, unsigned device, unsigned index, unsigned id);

/* Con tro ham tu core libretro */
static void (*fn_set_environment)(retro_environment_t) = NULL;
static void (*fn_set_video_refresh)(retro_video_refresh_t) = NULL;
static void (*fn_set_audio_sample)(retro_audio_sample_t) = NULL;
static void (*fn_set_audio_sample_batch)(retro_audio_sample_batch_t) = NULL;
static void (*fn_set_input_poll)(retro_input_poll_t) = NULL;
static void (*fn_set_input_state)(retro_input_state_t) = NULL;
static void (*fn_init)(void) = NULL;
static void (*fn_deinit)(void) = NULL;
static void (*fn_get_system_info)(struct retro_system_info *) = NULL;
static void (*fn_get_system_av_info)(struct retro_system_av_info *) = NULL;
static void (*fn_set_controller_port_device)(unsigned, unsigned) = NULL;
static bool (*fn_load_game)(const struct retro_game_info *) = NULL;
static void (*fn_unload_game)(void) = NULL;
static void (*fn_run)(void) = NULL;
static void (*fn_reset)(void) = NULL;
static size_t (*fn_serialize_size)(void) = NULL;
static bool (*fn_serialize)(void *, size_t) = NULL;
static bool (*fn_unserialize)(const void *, size_t) = NULL;
static void *(*fn_get_memory_data)(unsigned) = NULL;
static size_t (*fn_get_memory_size)(unsigned) = NULL;

/* Dong bo Surface giua UI thread va emu thread */
static pthread_mutex_t g_win_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_win_cond = PTHREAD_COND_INITIALIZER;
static pthread_cond_t g_win_ack_cond = PTHREAD_COND_INITIALIZER;
static ANativeWindow *g_window = NULL;
static uint64_t g_surface_gen = 1;
static uint64_t g_egl_ack_gen = 0;
static int g_egl_mode = 0;
static pthread_t g_emu_pthread;
static int g_emu_pthread_valid = 0;
static int g_buf_w = 0;
static int g_buf_h = 0;

/* Trang thai dieu khien & input */
static volatile int g_running = 0;
static volatile int g_paused = 0;
static volatile int g_pending_action = 0;
static volatile uint32_t g_pad_mask = 0;
static volatile int32_t g_analog_lx = 0;
static volatile int32_t g_analog_ly = 0;
static volatile int32_t g_analog_rx = 0;
static volatile int32_t g_analog_ry = 0;

static int g_pixel_fmt = RETRO_PIXEL_FORMAT_0RGB1555;
static double g_fps = 60.0;
static double g_sample_rate = 44100.0;
static float g_aspect = 0.0f;

/* Trang thai OpenGL ES / EGL (HW_RENDER) */
static int g_hw_requested = 0;
static int g_hw_active = 0;
static struct retro_hw_render_callback g_hw;
static void *g_gles_dl = NULL;

static EGLDisplay g_egl_dpy = EGL_NO_DISPLAY;
static EGLConfig g_egl_cfg = NULL;
static EGLContext g_egl_ctx = EGL_NO_CONTEXT;
static EGLSurface g_egl_pbuf = EGL_NO_SURFACE;
static EGLSurface g_egl_win_surf = EGL_NO_SURFACE;
static ANativeWindow *g_egl_bound_win = NULL;
static uint64_t g_egl_applied_gen = 0;
static int g_gl_es_major = 3;

static GLuint g_hw_fbo = 0;
static GLuint g_hw_tex = 0;
static GLuint g_hw_rbo = 0;
static int g_hw_fbo_w = 0;
static int g_hw_fbo_h = 0;
static int g_hw_target_w = 480;
static int g_hw_target_h = 272;
static int g_hw_need_resize = 0;

/* Fallback quad shader khi driver chi ho tro ES2 */
static GLuint g_present_prog = 0;
static GLint g_present_u_tex = -1;
static GLint g_present_u_flip = -1;

/* Tuy chon core (core options override tu Kotlin + mac dinh cho PPSSPP) */
#define MAX_CORE_OPTS 32
struct core_opt_entry {
    char key[96];
    char val[96];
};
static pthread_mutex_t g_opt_lock = PTHREAD_MUTEX_INITIALIZER;
static struct core_opt_entry g_core_opts[MAX_CORE_OPTS];
static int g_core_opt_count = 0;
static volatile int g_vars_dirty = 0;

static char g_system_dir[512] = {0};
static char g_save_dir[512] = {0};
static char g_srm_path[1024] = {0};
static char g_state_path[1024] = {0};

static JNIEnv *g_emu_env = NULL;
static jclass g_bridge_cls = NULL;
static jmethodID g_on_av_info_mid = NULL;
static jmethodID g_on_audio_mid = NULL;
static jmethodID g_on_status_mid = NULL;
static jshortArray g_audio_arr = NULL;

#define AUDIO_BUF_SHORTS 8192
static int16_t g_audio_buf[AUDIO_BUF_SHORTS];
static int g_audio_len = 0;

static void retro_log_cb(int level, const char *fmt, ...) {
    if (level < 1 || !fmt) return;
    int prio = ANDROID_LOG_INFO;
    if (level == 2) prio = ANDROID_LOG_WARN;
    else if (level >= 3) prio = ANDROID_LOG_ERROR;
    va_list ap;
    va_start(ap, fmt);
    __android_log_vprint(prio, RETRO_TAG, fmt, ap);
    va_end(ap);
}

static void notify_status(const char *msg) {
    if (!g_emu_env || !g_bridge_cls || !g_on_status_mid || !msg) return;
    jstring js = (*g_emu_env)->NewStringUTF(g_emu_env, msg);
    if (!js) return;
    (*g_emu_env)->CallStaticVoidMethod(g_emu_env, g_bridge_cls, g_on_status_mid, js);
    (*g_emu_env)->ExceptionClear(g_emu_env);
    (*g_emu_env)->DeleteLocalRef(g_emu_env, js);
}

static void notify_av_info(void) {
    if (!g_emu_env || !g_bridge_cls || !g_on_av_info_mid) return;
    (*g_emu_env)->CallStaticVoidMethod(
        g_emu_env, g_bridge_cls, g_on_av_info_mid,
        (jdouble)g_sample_rate, (jdouble)g_fps
    );
    (*g_emu_env)->ExceptionClear(g_emu_env);
}

static void flush_audio(void) {
    if (g_audio_len <= 0 || !g_emu_env || !g_bridge_cls || !g_on_audio_mid || !g_audio_arr) {
        g_audio_len = 0;
        return;
    }
    (*g_emu_env)->SetShortArrayRegion(g_emu_env, g_audio_arr, 0, g_audio_len, g_audio_buf);
    (*g_emu_env)->CallStaticVoidMethod(g_emu_env, g_bridge_cls, g_on_audio_mid, g_audio_arr, g_audio_len);
    (*g_emu_env)->ExceptionClear(g_emu_env);
    g_audio_len = 0;
}

static const char *lookup_core_option(const char *key) {
    if (!key) return NULL;

    pthread_mutex_lock(&g_opt_lock);
    for (int i = 0; i < g_core_opt_count; i++) {
        if (strcmp(g_core_opts[i].key, key) == 0) {
            const char *res = g_core_opts[i].val;
            pthread_mutex_unlock(&g_opt_lock);
            return res;
        }
    }
    pthread_mutex_unlock(&g_opt_lock);

    /* Gia tri mac dinh cho PPSSPP (khong dung vao cac key cua pcsx_rearmed) */
    if (strcmp(key, "ppsspp_backend") == 0) return "opengl";
    if (strcmp(key, "ppsspp_internal_resolution") == 0) return "960x544";
    if (strcmp(key, "ppsspp_cpu_core") == 0) return "JIT";
    if (strcmp(key, "ppsspp_fast_memory") == 0) return "enabled";
    if (strcmp(key, "ppsspp_ignore_bad_memory_access") == 0) return "enabled";
    if (strcmp(key, "ppsspp_rendering_mode") == 0) return "buffered";
    if (strcmp(key, "ppsspp_software_rendering") == 0) return "disabled";
    if (strcmp(key, "ppsspp_auto_frameskip") == 0) return "disabled";
    if (strcmp(key, "ppsspp_frameskip") == 0) return "0";
    if (strcmp(key, "ppsspp_language") == 0) return "English";
    return NULL;
}

/* ===== EGL / OpenGL ES HW_RENDER ===== */
static uintptr_t hw_get_current_framebuffer(void) {
    return (uintptr_t)g_hw_fbo;
}

static retro_proc_address_t hw_get_proc_address(const char *sym) {
    if (!sym) return NULL;
    retro_proc_address_t p = (retro_proc_address_t)eglGetProcAddress(sym);
    if (p) return p;
    if (g_gles_dl) {
        p = (retro_proc_address_t)dlsym(g_gles_dl, sym);
        if (p) return p;
    }
    return NULL;
}

static GLuint compile_shader(GLenum type, const char *src) {
    GLuint s = glCreateShader(type);
    if (!s) return 0;
    glShaderSource(s, 1, &src, NULL);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetShaderInfoLog(s, sizeof(log), NULL, log);
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "Shader error: %s", log);
        glDeleteShader(s);
        return 0;
    }
    return s;
}

static void init_present_shader_es2(void) {
    if (g_present_prog) return;
    static const char *vsSrc =
        "attribute vec2 aPos;\n"
        "attribute vec2 aUv;\n"
        "uniform float uFlipY;\n"
        "varying vec2 vUv;\n"
        "void main() {\n"
        "  gl_Position = vec4(aPos, 0.0, 1.0);\n"
        "  vUv = vec2(aUv.x, uFlipY > 0.5 ? (1.0 - aUv.y) : aUv.y);\n"
        "}\n";
    static const char *fsSrc =
        "precision mediump float;\n"
        "uniform sampler2D uTex;\n"
        "varying vec2 vUv;\n"
        "void main() {\n"
        "  gl_FragColor = texture2D(uTex, vUv);\n"
        "}\n";
    GLuint vs = compile_shader(GL_VERTEX_SHADER, vsSrc);
    GLuint fs = compile_shader(GL_FRAGMENT_SHADER, fsSrc);
    if (!vs || !fs) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return;
    }
    GLuint prog = glCreateProgram();
    glAttachShader(prog, vs);
    glAttachShader(prog, fs);
    glBindAttribLocation(prog, 0, "aPos");
    glBindAttribLocation(prog, 1, "aUv");
    glLinkProgram(prog);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint ok = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        glDeleteProgram(prog);
        return;
    }
    g_present_prog = prog;
    g_present_u_tex = glGetUniformLocation(prog, "uTex");
    g_present_u_flip = glGetUniformLocation(prog, "uFlipY");
}

static void destroy_hw_fbo(void) {
    if (g_hw_fbo) { glDeleteFramebuffers(1, &g_hw_fbo); g_hw_fbo = 0; }
    if (g_hw_rbo) { glDeleteRenderbuffers(1, &g_hw_rbo); g_hw_rbo = 0; }
    if (g_hw_tex) { glDeleteTextures(1, &g_hw_tex); g_hw_tex = 0; }
    g_hw_fbo_w = 0;
    g_hw_fbo_h = 0;
}

static bool create_or_resize_hw_fbo(int reqW, int reqH) {
    if (g_egl_ctx == EGL_NO_CONTEXT) return false;
    if (reqW < 64) reqW = 480;
    if (reqH < 64) reqH = 272;

    GLint maxTex = 2048;
    GLint maxRbo = 2048;
    glGetIntegerv(GL_MAX_TEXTURE_SIZE, &maxTex);
    glGetIntegerv(GL_MAX_RENDERBUFFER_SIZE, &maxRbo);
    int limit = maxTex < maxRbo ? maxTex : maxRbo;
    if (limit > 2048) limit = 2048;
    if (reqW > limit) reqW = limit;
    if (reqH > limit) reqH = limit;

    if (g_hw_fbo && g_hw_fbo_w == reqW && g_hw_fbo_h == reqH) return true;

    GLint prevDrawFbo = 0, prevReadFbo = 0, prevTex = 0, prevRbo = 0;
    if (g_gl_es_major >= 3) {
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &prevDrawFbo);
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &prevReadFbo);
    } else {
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevDrawFbo);
        prevReadFbo = prevDrawFbo;
    }
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex);
    glGetIntegerv(GL_RENDERBUFFER_BINDING, &prevRbo);

    destroy_hw_fbo();

    glGenTextures(1, &g_hw_tex);
    glBindTexture(GL_TEXTURE_2D, g_hw_tex);
    GLint internalFmt = (g_gl_es_major >= 3) ? GL_RGBA8 : GL_RGBA;
    glTexImage2D(GL_TEXTURE_2D, 0, internalFmt, reqW, reqH, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

    glGenFramebuffers(1, &g_hw_fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, g_hw_fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_hw_tex, 0);

    glGenRenderbuffers(1, &g_hw_rbo);
    glBindRenderbuffer(GL_RENDERBUFFER, g_hw_rbo);
    if (g_gl_es_major >= 3) {
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, reqW, reqH);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, g_hw_rbo);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, 0);
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, reqW, reqH);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_hw_rbo);
        }
    } else {
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, reqW, reqH);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_hw_rbo);
    }

    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status == GL_FRAMEBUFFER_COMPLETE) {
        GLboolean prevScissor = glIsEnabled(GL_SCISSOR_TEST);
        GLfloat prevClear[4] = {0.f, 0.f, 0.f, 0.f};
        glGetFloatv(GL_COLOR_CLEAR_VALUE, prevClear);
        glDisable(GL_SCISSOR_TEST);
        glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glClearColor(prevClear[0], prevClear[1], prevClear[2], prevClear[3]);
        if (prevScissor) glEnable(GL_SCISSOR_TEST);
        g_hw_fbo_w = reqW;
        g_hw_fbo_h = reqH;
        __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "HW FBO ready: %dx%d (ES%d)", reqW, reqH, g_gl_es_major);
    } else {
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "HW FBO incomplete: 0x%x", status);
        destroy_hw_fbo();
    }

    if (g_gl_es_major >= 3) {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, (GLuint)prevDrawFbo);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)prevReadFbo);
    } else {
        glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)prevDrawFbo);
    }
    glBindTexture(GL_TEXTURE_2D, (GLuint)prevTex);
    glBindRenderbuffer(GL_RENDERBUFFER, (GLuint)prevRbo);
    return g_hw_fbo != 0;
}

static void sync_egl_surface(void) {
    if (g_egl_dpy == EGL_NO_DISPLAY || g_egl_ctx == EGL_NO_CONTEXT) return;

    pthread_mutex_lock(&g_win_lock);
    uint64_t gen = g_surface_gen;
    if (gen == g_egl_applied_gen) {
        pthread_mutex_unlock(&g_win_lock);
        return;
    }
    ANativeWindow *nextWin = g_window;
    if (nextWin) ANativeWindow_acquire(nextWin);
    pthread_mutex_unlock(&g_win_lock);

    if (g_egl_win_surf != EGL_NO_SURFACE) {
        eglMakeCurrent(g_egl_dpy, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
        eglDestroySurface(g_egl_dpy, g_egl_win_surf);
        g_egl_win_surf = EGL_NO_SURFACE;
    }
    if (g_egl_bound_win) {
        ANativeWindow_release(g_egl_bound_win);
        g_egl_bound_win = NULL;
    }

    if (nextWin) {
        EGLint visualId = WINDOW_FORMAT_RGBA_8888;
        eglGetConfigAttrib(g_egl_dpy, g_egl_cfg, EGL_NATIVE_VISUAL_ID, &visualId);
        if (visualId != 0) {
            ANativeWindow_setBuffersGeometry(nextWin, 0, 0, visualId);
        }
        EGLSurface ws = eglCreateWindowSurface(g_egl_dpy, g_egl_cfg, nextWin, NULL);
        if (ws != EGL_NO_SURFACE) {
            g_egl_win_surf = ws;
            g_egl_bound_win = nextWin;
            eglMakeCurrent(g_egl_dpy, g_egl_win_surf, g_egl_win_surf, g_egl_ctx);
            eglSwapInterval(g_egl_dpy, 0);
        } else {
            __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG,
                                "eglCreateWindowSurface failed: 0x%x", eglGetError());
            ANativeWindow_release(nextWin);
            eglMakeCurrent(g_egl_dpy, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
        }
    } else {
        eglMakeCurrent(g_egl_dpy, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
    }

    g_egl_applied_gen = gen;
    pthread_mutex_lock(&g_win_lock);
    g_egl_ack_gen = gen;
    pthread_cond_broadcast(&g_win_ack_cond);
    pthread_mutex_unlock(&g_win_lock);
}

static bool egl_init_hw(void) {
    g_egl_dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (g_egl_dpy == EGL_NO_DISPLAY) {
        notify_status("Không mở được EGL display!");
        return false;
    }
    EGLint major = 0, minor = 0;
    if (!eglInitialize(g_egl_dpy, &major, &minor)) {
        notify_status("eglInitialize thất bại!");
        g_egl_dpy = EGL_NO_DISPLAY;
        return false;
    }

    int wantEs3 = (g_hw.context_type == RETRO_HW_CONTEXT_OPENGLES3) ||
                  (g_hw.context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION && g_hw.version_major >= 3);

    EGLint cfgAttribsEs3[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_NONE
    };
    EGLint cfgAttribsEs2[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_NONE
    };

    EGLint numCfg = 0;
    if (wantEs3 && eglChooseConfig(g_egl_dpy, cfgAttribsEs3, &g_egl_cfg, 1, &numCfg) && numCfg > 0) {
        g_gl_es_major = 3;
    } else if (eglChooseConfig(g_egl_dpy, cfgAttribsEs2, &g_egl_cfg, 1, &numCfg) && numCfg > 0) {
        g_gl_es_major = 2;
    } else {
        notify_status("GPU không có EGL config RGBA8 phù hợp!");
        eglTerminate(g_egl_dpy);
        g_egl_dpy = EGL_NO_DISPLAY;
        return false;
    }

    EGLint pbufAttribs[] = { EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE };
    g_egl_pbuf = eglCreatePbufferSurface(g_egl_dpy, g_egl_cfg, pbufAttribs);
    if (g_egl_pbuf == EGL_NO_SURFACE) {
        notify_status("Không tạo được EGL PBuffer!");
        eglTerminate(g_egl_dpy);
        g_egl_dpy = EGL_NO_DISPLAY;
        return false;
    }

    if (g_gl_es_major >= 3) {
        EGLint reqMaj = g_hw.version_major >= 3 ? (EGLint)g_hw.version_major : 3;
        EGLint reqMin = (EGLint)g_hw.version_minor;
        EGLint ctxVer[] = {
            EGL_CONTEXT_MAJOR_VERSION_KHR, reqMaj,
            EGL_CONTEXT_MINOR_VERSION_KHR, reqMin,
            EGL_NONE
        };
        g_egl_ctx = eglCreateContext(g_egl_dpy, g_egl_cfg, EGL_NO_CONTEXT, ctxVer);
        if (g_egl_ctx == EGL_NO_CONTEXT) {
            EGLint ctxEs3[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
            g_egl_ctx = eglCreateContext(g_egl_dpy, g_egl_cfg, EGL_NO_CONTEXT, ctxEs3);
        }
    }
    if (g_egl_ctx == EGL_NO_CONTEXT) {
        EGLint ctxEs2[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
        g_egl_ctx = eglCreateContext(g_egl_dpy, g_egl_cfg, EGL_NO_CONTEXT, ctxEs2);
        if (g_egl_ctx != EGL_NO_CONTEXT) g_gl_es_major = 2;
    }
    if (g_egl_ctx == EGL_NO_CONTEXT) {
        notify_status("Không tạo được OpenGL ES context!");
        eglDestroySurface(g_egl_dpy, g_egl_pbuf);
        g_egl_pbuf = EGL_NO_SURFACE;
        eglTerminate(g_egl_dpy);
        g_egl_dpy = EGL_NO_DISPLAY;
        return false;
    }

    if (!g_gles_dl) {
        g_gles_dl = dlopen(g_gl_es_major >= 3 ? "libGLESv3.so" : "libGLESv2.so", RTLD_LAZY);
        if (!g_gles_dl) g_gles_dl = dlopen("libGLESv2.so", RTLD_LAZY);
    }

    pthread_mutex_lock(&g_win_lock);
    g_egl_mode = 1;
    g_egl_applied_gen = 0;
    pthread_mutex_unlock(&g_win_lock);

    sync_egl_surface();

    const char *glVer = (const char *)glGetString(GL_VERSION);
    const char *glRen = (const char *)glGetString(GL_RENDERER);
    __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "EGL %d.%d | %s | %s",
                        major, minor, glVer ? glVer : "?", glRen ? glRen : "?");

    if (!create_or_resize_hw_fbo(g_hw_target_w, g_hw_target_h)) {
        notify_status("Không tạo được framebuffer OpenGL ES!");
        return false;
    }
    if (g_gl_es_major < 3) {
        init_present_shader_es2();
    }
    g_hw_active = 1;
    return true;
}

static void egl_shutdown_hw(void) {
    if (g_egl_dpy != EGL_NO_DISPLAY && g_egl_ctx != EGL_NO_CONTEXT) {
        eglMakeCurrent(g_egl_dpy, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
        destroy_hw_fbo();
        if (g_present_prog) {
            glDeleteProgram(g_present_prog);
            g_present_prog = 0;
        }
        eglMakeCurrent(g_egl_dpy, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    }
    if (g_egl_win_surf != EGL_NO_SURFACE) {
        eglDestroySurface(g_egl_dpy, g_egl_win_surf);
        g_egl_win_surf = EGL_NO_SURFACE;
    }
    if (g_egl_bound_win) {
        ANativeWindow_release(g_egl_bound_win);
        g_egl_bound_win = NULL;
    }
    if (g_egl_pbuf != EGL_NO_SURFACE) {
        eglDestroySurface(g_egl_dpy, g_egl_pbuf);
        g_egl_pbuf = EGL_NO_SURFACE;
    }
    if (g_egl_ctx != EGL_NO_CONTEXT) {
        eglDestroyContext(g_egl_dpy, g_egl_ctx);
        g_egl_ctx = EGL_NO_CONTEXT;
    }
    if (g_egl_dpy != EGL_NO_DISPLAY) {
        eglTerminate(g_egl_dpy);
        g_egl_dpy = EGL_NO_DISPLAY;
    }
    if (g_gles_dl) {
        dlclose(g_gles_dl);
        g_gles_dl = NULL;
    }
    g_egl_cfg = NULL;
    g_hw_active = 0;
    g_hw_requested = 0;
    g_hw_need_resize = 0;

    pthread_mutex_lock(&g_win_lock);
    g_egl_mode = 0;
    pthread_cond_broadcast(&g_win_ack_cond);
    pthread_mutex_unlock(&g_win_lock);
}

static void present_hw_frame(unsigned width, unsigned height) {
    sync_egl_surface();
    if (g_egl_win_surf == EGL_NO_SURFACE || !g_hw_fbo) return;

    if ((int)width > g_hw_fbo_w || (int)height > g_hw_fbo_h) {
        g_hw_target_w = (int)width;
        g_hw_target_h = (int)height;
        g_hw_need_resize = 1;
    }

    EGLint winW = 0, winH = 0;
    eglQuerySurface(g_egl_dpy, g_egl_win_surf, EGL_WIDTH, &winW);
    eglQuerySurface(g_egl_dpy, g_egl_win_surf, EGL_HEIGHT, &winH);
    if (winW <= 0 || winH <= 0) return;

    unsigned srcW = (width <= (unsigned)g_hw_fbo_w) ? width : (unsigned)g_hw_fbo_w;
    unsigned srcH = (height <= (unsigned)g_hw_fbo_h) ? height : (unsigned)g_hw_fbo_h;
    if (srcW == 0 || srcH == 0) return;

    float aspect = (g_aspect > 0.1f) ? g_aspect : ((float)srcW / (float)srcH);
    int fitW = winW;
    int fitH = (int)((float)winW / aspect + 0.5f);
    if (fitH > winH) {
        fitH = winH;
        fitW = (int)((float)winH * aspect + 0.5f);
    }
    if (fitW < 1) fitW = winW;
    if (fitH < 1) fitH = winH;
    int ox = (winW - fitW) / 2;
    int oy = (winH - fitH) / 2;

    if (g_gl_es_major >= 3) {
        GLint prevRead = 0, prevDraw = 0, prevVp[4] = {0};
        GLboolean prevScissor = glIsEnabled(GL_SCISSOR_TEST);
        GLboolean prevMask[4] = {1, 1, 1, 1};
        GLfloat prevClear[4] = {0.f, 0.f, 0.f, 0.f};

        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &prevRead);
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &prevDraw);
        glGetIntegerv(GL_VIEWPORT, prevVp);
        glGetBooleanv(GL_COLOR_WRITEMASK, prevMask);
        glGetFloatv(GL_COLOR_CLEAR_VALUE, prevClear);

        glDisable(GL_SCISSOR_TEST);
        glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, g_hw_fbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        glViewport(0, 0, winW, winH);
        glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);

        GLint dy0 = g_hw.bottom_left_origin ? oy : (oy + fitH);
        GLint dy1 = g_hw.bottom_left_origin ? (oy + fitH) : oy;
        glBlitFramebuffer(
            0, 0, (GLint)srcW, (GLint)srcH,
            ox, dy0, ox + fitW, dy1,
            GL_COLOR_BUFFER_BIT, GL_LINEAR
        );
        eglSwapBuffers(g_egl_dpy, g_egl_win_surf);

        glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)prevRead);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, (GLuint)prevDraw);
        glViewport(prevVp[0], prevVp[1], prevVp[2], prevVp[3]);
        glColorMask(prevMask[0], prevMask[1], prevMask[2], prevMask[3]);
        glClearColor(prevClear[0], prevClear[1], prevClear[2], prevClear[3]);
        if (prevScissor) glEnable(GL_SCISSOR_TEST);
    } else if (g_present_prog && g_hw_tex) {
        GLint prevFbo = 0, prevProg = 0, prevTex = 0, prevBuf = 0, prevVp[4] = {0};
        GLboolean prevScissor = glIsEnabled(GL_SCISSOR_TEST);
        GLboolean prevBlend = glIsEnabled(GL_BLEND);
        GLboolean prevDepth = glIsEnabled(GL_DEPTH_TEST);
        GLboolean prevCull = glIsEnabled(GL_CULL_FACE);

        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevFbo);
        glGetIntegerv(GL_CURRENT_PROGRAM, &prevProg);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex);
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prevBuf);
        glGetIntegerv(GL_VIEWPORT, prevVp);

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glViewport(0, 0, winW, winH);
        glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);
        glViewport(ox, oy, fitW, fitH);

        float uMax = (float)srcW / (float)g_hw_fbo_w;
        float vMax = (float)srcH / (float)g_hw_fbo_h;
        float pos[8] = { -1.f, -1.f,  1.f, -1.f,  -1.f,  1.f,  1.f,  1.f };
        float uvs[8] = {  0.f,  0.f, uMax,  0.f,   0.f, vMax, uMax, vMax };

        glUseProgram(g_present_prog);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, g_hw_tex);
        glUniform1i(g_present_u_tex, 0);
        glUniform1f(g_present_u_flip, g_hw.bottom_left_origin ? 0.0f : 1.0f);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        glEnableVertexAttribArray(0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, pos);
        glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 0, uvs);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glDisableVertexAttribArray(0);
        glDisableVertexAttribArray(1);

        eglSwapBuffers(g_egl_dpy, g_egl_win_surf);

        glBindBuffer(GL_ARRAY_BUFFER, (GLuint)prevBuf);
        glBindTexture(GL_TEXTURE_2D, (GLuint)prevTex);
        glUseProgram((GLuint)prevProg);
        glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)prevFbo);
        glViewport(prevVp[0], prevVp[1], prevVp[2], prevVp[3]);
        if (prevScissor) glEnable(GL_SCISSOR_TEST);
        if (prevBlend) glEnable(GL_BLEND);
        if (prevDepth) glEnable(GL_DEPTH_TEST);
        if (prevCull) glEnable(GL_CULL_FACE);
    }
}

/* ===== Libretro callbacks ===== */
static void update_geometry(const struct retro_game_geometry *geom) {
    if (!geom) return;
    if (geom->aspect_ratio > 0.1f) {
        g_aspect = geom->aspect_ratio;
    } else if (geom->base_width > 0 && geom->base_height > 0) {
        g_aspect = (float)geom->base_width / (float)geom->base_height;
    }
    int mw = (int)(geom->max_width > 0 ? geom->max_width : geom->base_width);
    int mh = (int)(geom->max_height > 0 ? geom->max_height : geom->base_height);
    if (mw >= 64 && mh >= 64) {
        g_hw_target_w = mw;
        g_hw_target_h = mh;
        if (g_hw_active && (mw > g_hw_fbo_w || mh > g_hw_fbo_h)) {
            g_hw_need_resize = 1;
        }
    }
}

static bool env_cb(unsigned cmd, void *data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            if (!data) return false;
            *(bool *)data = true;
            return true;
        case RETRO_ENVIRONMENT_SET_MESSAGE:
            if (data) {
                const struct retro_message *m = (const struct retro_message *)data;
                if (m->msg && m->msg[0]) {
                    __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "Core msg: %s", m->msg);
                }
            }
            return true;
        case RETRO_ENVIRONMENT_SHUTDOWN:
            __atomic_store_n(&g_running, 0, __ATOMIC_RELEASE);
            return true;
        case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
            return true;
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
            if (!data) return false;
            *(const char **)data = g_system_dir;
            return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
            if (!data) return false;
            *(const char **)data = g_save_dir;
            return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            if (!data) return false;
            int fmt = *(const int *)data;
            if (fmt == RETRO_PIXEL_FORMAT_0RGB1555 ||
                fmt == RETRO_PIXEL_FORMAT_XRGB8888 ||
                fmt == RETRO_PIXEL_FORMAT_RGB565) {
                g_pixel_fmt = fmt;
                __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "Pixel format = %d", fmt);
                return true;
            }
            return false;
        }
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
            return true;
        case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER:
            if (!data) return false;
            *(unsigned *)data = RETRO_HW_CONTEXT_OPENGLES3;
            return true;
        case RETRO_ENVIRONMENT_SET_HW_RENDER: {
            if (!data) return false;
            struct retro_hw_render_callback *cb = (struct retro_hw_render_callback *)data;
            if (cb->context_type != RETRO_HW_CONTEXT_OPENGLES3 &&
                cb->context_type != RETRO_HW_CONTEXT_OPENGLES_VERSION &&
                cb->context_type != RETRO_HW_CONTEXT_OPENGLES2) {
                return false;
            }
            cb->get_current_framebuffer = hw_get_current_framebuffer;
            cb->get_proc_address = hw_get_proc_address;
            memcpy(&g_hw, cb, sizeof(g_hw));
            g_hw_requested = 1;
            __android_log_print(ANDROID_LOG_INFO, RETRO_TAG,
                                "HW render requested: type=%d ver=%u.%u bottom_left=%d",
                                g_hw.context_type, g_hw.version_major, g_hw.version_minor,
                                g_hw.bottom_left_origin ? 1 : 0);
            return true;
        }
        case RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE:
        case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT:
            return false;
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            if (!data) return false;
            struct retro_variable *var = (struct retro_variable *)data;
            const char *val = lookup_core_option(var->key);
            if (!val) return false;
            var->value = val;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_VARIABLES:
            return true;
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
            if (data) {
                *(bool *)data = (__atomic_exchange_n(&g_vars_dirty, 0, __ATOMIC_ACQ_REL) != 0);
            }
            return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            if (!data) return false;
            *(unsigned *)data = 0; /* Dung legacy SET_VARIABLES + GET_VARIABLE */
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
            return false;
        case RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES:
            if (!data) return false;
            *(uint64_t *)data = (1ULL << RETRO_DEVICE_JOYPAD) | (1ULL << RETRO_DEVICE_ANALOG);
            return true;
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
            return true;
        case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE:
            if (!data) return false;
            *(int *)data = 3; /* Video | Audio */
            return true;
        case RETRO_ENVIRONMENT_GET_FASTFORWARDING:
            if (!data) return false;
            *(bool *)data = false;
            return true;
        case RETRO_ENVIRONMENT_GET_TARGET_REFRESH_RATE:
            if (!data) return false;
            *(float *)data = (float)(g_fps > 1.0 ? g_fps : 60.0);
            return true;
        case RETRO_ENVIRONMENT_GET_USERNAME:
            if (!data) return false;
            *(const char **)data = "Hina";
            return true;
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
            if (!data) return false;
            ((struct retro_log_callback *)data)->log = retro_log_cb;
            return true;
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
            if (!data) return false;
            const struct retro_system_av_info *av = (const struct retro_system_av_info *)data;
            update_geometry(&av->geometry);
            if (av->timing.fps >= 20.0 && av->timing.fps <= 120.0) g_fps = av->timing.fps;
            if (av->timing.sample_rate >= 8000.0 && av->timing.sample_rate <= 96000.0) {
                g_sample_rate = av->timing.sample_rate;
            }
            notify_av_info();
            return true;
        }
        case RETRO_ENVIRONMENT_SET_GEOMETRY:
            if (data) update_geometry((const struct retro_game_geometry *)data);
            return true;
        case RETRO_ENVIRONMENT_GET_LANGUAGE:
            if (!data) return false;
            *(unsigned *)data = 0; /* English */
            return true;
        default:
            return false;
    }
}

static void video_refresh_cb(const void *data, unsigned width, unsigned height, size_t pitch) {
    if (!data || width == 0 || height == 0) return;

    if (data == RETRO_HW_FRAME_BUFFER_VALID) {
        if (g_hw_active) present_hw_frame(width, height);
        return;
    }

    /* Khi da bat EGL cho HW_RENDER, khong duoc goi ANativeWindow_lock len cung Window */
    if (g_hw_active) return;

    pthread_mutex_lock(&g_win_lock);
    if (!g_window) {
        pthread_mutex_unlock(&g_win_lock);
        return;
    }

    if (g_buf_w != (int)width || g_buf_h != (int)height) {
        ANativeWindow_setBuffersGeometry(g_window, (int)width, (int)height, WINDOW_FORMAT_RGBA_8888);
        g_buf_w = (int)width;
        g_buf_h = (int)height;
    }

    ANativeWindow_Buffer buf;
    if (ANativeWindow_lock(g_window, &buf, NULL) == 0 && buf.bits) {
        if (buf.format == WINDOW_FORMAT_RGBA_8888 || buf.format == WINDOW_FORMAT_RGBX_8888) {
            unsigned copyW = (buf.width > 0 && width > (unsigned)buf.width) ? (unsigned)buf.width : width;
            unsigned copyH = (buf.height > 0 && height > (unsigned)buf.height) ? (unsigned)buf.height : height;
            uint32_t *dstBase = (uint32_t *)buf.bits;

            for (unsigned y = 0; y < copyH; y++) {
                const uint8_t *srcRow = (const uint8_t *)data + (size_t)y * pitch;
                uint32_t *dstRow = dstBase + (size_t)y * (size_t)buf.stride;

                if (g_pixel_fmt == RETRO_PIXEL_FORMAT_RGB565) {
                    const uint16_t *s = (const uint16_t *)srcRow;
                    for (unsigned x = 0; x < copyW; x++) {
                        uint16_t p = s[x];
                        uint32_t r = (p >> 11) & 31u; r = (r << 3) | (r >> 2);
                        uint32_t g = (p >> 5) & 63u;  g = (g << 2) | (g >> 4);
                        uint32_t b = p & 31u;         b = (b << 3) | (b >> 2);
                        dstRow[x] = 0xFF000000u | (b << 16) | (g << 8) | r;
                    }
                } else if (g_pixel_fmt == RETRO_PIXEL_FORMAT_XRGB8888) {
                    const uint32_t *s = (const uint32_t *)srcRow;
                    for (unsigned x = 0; x < copyW; x++) {
                        uint32_t p = s[x];
                        uint32_t r = (p >> 16) & 255u;
                        uint32_t g = (p >> 8) & 255u;
                        uint32_t b = p & 255u;
                        dstRow[x] = 0xFF000000u | (b << 16) | (g << 8) | r;
                    }
                } else {
                    const uint16_t *s = (const uint16_t *)srcRow;
                    for (unsigned x = 0; x < copyW; x++) {
                        uint16_t p = s[x];
                        uint32_t r = (p >> 10) & 31u; r = (r << 3) | (r >> 2);
                        uint32_t g = (p >> 5) & 31u;  g = (g << 3) | (g >> 2);
                        uint32_t b = p & 31u;         b = (b << 3) | (b >> 2);
                        dstRow[x] = 0xFF000000u | (b << 16) | (g << 8) | r;
                    }
                }
            }
        }
        ANativeWindow_unlockAndPost(g_window);
    }

    pthread_mutex_unlock(&g_win_lock);
}

static void audio_sample_cb(int16_t left, int16_t right) {
    if (g_audio_len + 2 > AUDIO_BUF_SHORTS) flush_audio();
    g_audio_buf[g_audio_len++] = left;
    g_audio_buf[g_audio_len++] = right;
}

static size_t audio_batch_cb(const int16_t *data, size_t frames) {
    if (!data || frames == 0) return 0;
    size_t totalShorts = frames * 2;
    size_t offset = 0;
    while (offset < totalShorts) {
        size_t space = (size_t)(AUDIO_BUF_SHORTS - g_audio_len);
        if (space == 0) {
            flush_audio();
            space = AUDIO_BUF_SHORTS;
        }
        size_t chunk = (totalShorts - offset) < space ? (totalShorts - offset) : space;
        memcpy(g_audio_buf + g_audio_len, data + offset, chunk * sizeof(int16_t));
        g_audio_len += (int)chunk;
        offset += chunk;
    }
    return frames;
}

static void input_poll_cb(void) {}

static int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port != 0) return 0;
    if (device == RETRO_DEVICE_JOYPAD) {
        uint32_t mask = __atomic_load_n(&g_pad_mask, __ATOMIC_ACQUIRE);
        if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t)(mask & 0xFFFFu);
        if (id < 16) return ((mask >> id) & 1u) ? 1 : 0;
        return 0;
    }
    if (device == RETRO_DEVICE_ANALOG) {
        if (index == RETRO_DEVICE_INDEX_ANALOG_LEFT) {
            if (id == RETRO_DEVICE_ID_ANALOG_X) {
                return (int16_t)__atomic_load_n(&g_analog_lx, __ATOMIC_ACQUIRE);
            }
            if (id == RETRO_DEVICE_ID_ANALOG_Y) {
                return (int16_t)__atomic_load_n(&g_analog_ly, __ATOMIC_ACQUIRE);
            }
        } else if (index == RETRO_DEVICE_INDEX_ANALOG_RIGHT) {
            if (id == RETRO_DEVICE_ID_ANALOG_X) {
                return (int16_t)__atomic_load_n(&g_analog_rx, __ATOMIC_ACQUIRE);
            }
            if (id == RETRO_DEVICE_ID_ANALOG_Y) {
                return (int16_t)__atomic_load_n(&g_analog_ry, __ATOMIC_ACQUIRE);
            }
        }
    }
    return 0;
}

static void make_srm_path(const char *saveDir, const char *romPath, char *out, size_t outSize) {
    const char *slash = strrchr(romPath, '/');
    const char *base = slash ? slash + 1 : romPath;
    const char *dot = strrchr(base, '.');
    size_t stemLen = (dot && dot > base) ? (size_t)(dot - base) : strlen(base);
    snprintf(out, outSize, "%s/%.*s.srm", saveDir, (int)stemLen, base);
}

static void load_srm(void) {
    if (!fn_get_memory_data || !fn_get_memory_size || g_srm_path[0] == '\0') return;
    size_t sz = fn_get_memory_size(RETRO_MEMORY_SAVE_RAM);
    void *ptr = fn_get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!ptr || sz == 0) return;
    FILE *fp = fopen(g_srm_path, "rb");
    if (!fp) return;
    size_t n = fread(ptr, 1, sz, fp);
    fclose(fp);
    if (n > 0) __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "Loaded SRM (%zu bytes)", n);
}

static void save_srm(void) {
    if (!fn_get_memory_data || !fn_get_memory_size || g_srm_path[0] == '\0') return;
    size_t sz = fn_get_memory_size(RETRO_MEMORY_SAVE_RAM);
    void *ptr = fn_get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!ptr || sz == 0) return;
    FILE *fp = fopen(g_srm_path, "wb");
    if (!fp) return;
    fwrite(ptr, 1, sz, fp);
    fclose(fp);
}

static void do_save_state(void) {
    if (!fn_serialize_size || !fn_serialize || g_state_path[0] == '\0') {
        notify_status("Core không hỗ trợ Save State.");
        return;
    }
    size_t sz = fn_serialize_size();
    if (sz == 0) return;
    void *buf = malloc(sz);
    if (!buf) {
        notify_status("Không đủ RAM để lưu Save State!");
        return;
    }
    bool ok = fn_serialize(buf, sz);
    if (ok) {
        FILE *fp = fopen(g_state_path, "wb");
        if (fp) {
            size_t wn = fwrite(buf, 1, sz, fp);
            fclose(fp);
            notify_status(wn == sz ? "Đã lưu nhanh (Save State)!" : "Ghi tệp Save State chưa đủ!");
        } else {
            notify_status("Không ghi được tệp Save State!");
        }
    } else {
        notify_status("Lưu Save State thất bại!");
    }
    free(buf);
}

static void do_load_state(void) {
    if (!fn_serialize_size || !fn_unserialize || g_state_path[0] == '\0') {
        notify_status("Core không hỗ trợ Load State.");
        return;
    }
    FILE *fp = fopen(g_state_path, "rb");
    if (!fp) {
        notify_status("Chưa có bản Save State nào!");
        return;
    }
    fseek(fp, 0, SEEK_END);
    long fsz = ftell(fp);
    fseek(fp, 0, SEEK_SET);
    if (fsz <= 0) {
        fclose(fp);
        notify_status("Tệp Save State trống!");
        return;
    }
    void *buf = malloc((size_t)fsz);
    if (!buf) {
        fclose(fp);
        notify_status("Không đủ RAM để nạp Save State!");
        return;
    }
    size_t n = fread(buf, 1, (size_t)fsz, fp);
    fclose(fp);
    bool ok = fn_unserialize(buf, n);
    free(buf);
    notify_status(ok ? "Đã nạp lại Save State!" : "Save State không khớp!");
}

static int64_t now_ns(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000000000LL + (int64_t)ts.tv_nsec;
}

static void reset_core_ptrs(void) {
    fn_set_environment = NULL;
    fn_set_video_refresh = NULL;
    fn_set_audio_sample = NULL;
    fn_set_audio_sample_batch = NULL;
    fn_set_input_poll = NULL;
    fn_set_input_state = NULL;
    fn_init = NULL;
    fn_deinit = NULL;
    fn_get_system_info = NULL;
    fn_get_system_av_info = NULL;
    fn_set_controller_port_device = NULL;
    fn_load_game = NULL;
    fn_unload_game = NULL;
    fn_run = NULL;
    fn_reset = NULL;
    fn_serialize_size = NULL;
    fn_serialize = NULL;
    fn_unserialize = NULL;
    fn_get_memory_data = NULL;
    fn_get_memory_size = NULL;
}

/* ===== JNI exports cho com.hinalauncher.RetroBridge ===== */
JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeSetSurface(
    JNIEnv *env, jclass cls, jobject surface
) {
    (void)cls;
    pthread_mutex_lock(&g_win_lock);
    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = NULL;
    }
    if (surface) {
        g_window = ANativeWindow_fromSurface(env, surface);
    }
    g_buf_w = 0;
    g_buf_h = 0;
    g_surface_gen++;
    pthread_cond_broadcast(&g_win_cond);
    pthread_mutex_unlock(&g_win_lock);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeClearSurface(
    JNIEnv *env, jclass cls
) {
    (void)env; (void)cls;
    pthread_mutex_lock(&g_win_lock);
    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = NULL;
    }
    g_buf_w = 0;
    g_buf_h = 0;
    uint64_t targetGen = ++g_surface_gen;
    pthread_cond_broadcast(&g_win_cond);

    /* Cho emu thread tach EGLSurface khoi ANativeWindow cu truoc khi huy Surface */
    if (g_egl_mode && (!g_emu_pthread_valid || !pthread_equal(pthread_self(), g_emu_pthread))) {
        struct timespec ts;
        clock_gettime(CLOCK_REALTIME, &ts);
        ts.tv_nsec += 300000000L;
        if (ts.tv_nsec >= 1000000000L) {
            ts.tv_sec += 1;
            ts.tv_nsec -= 1000000000L;
        }
        while (g_egl_mode && g_egl_ack_gen < targetGen) {
            if (pthread_cond_timedwait(&g_win_ack_cond, &g_win_lock, &ts) != 0) break;
        }
    }
    pthread_mutex_unlock(&g_win_lock);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeSetPadMask(
    JNIEnv *env, jclass cls, jint mask
) {
    (void)env; (void)cls;
    __atomic_store_n(&g_pad_mask, (uint32_t)mask, __ATOMIC_RELEASE);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeSetAnalog(
    JNIEnv *env, jclass cls, jint index, jint x, jint y
) {
    (void)env; (void)cls;
    int32_t cx = (x < -32767) ? -32767 : (x > 32767 ? 32767 : x);
    int32_t cy = (y < -32767) ? -32767 : (y > 32767 ? 32767 : y);
    if (index == RETRO_DEVICE_INDEX_ANALOG_LEFT) {
        __atomic_store_n(&g_analog_lx, cx, __ATOMIC_RELEASE);
        __atomic_store_n(&g_analog_ly, cy, __ATOMIC_RELEASE);
    } else if (index == RETRO_DEVICE_INDEX_ANALOG_RIGHT) {
        __atomic_store_n(&g_analog_rx, cx, __ATOMIC_RELEASE);
        __atomic_store_n(&g_analog_ry, cy, __ATOMIC_RELEASE);
    }
}

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeSetCoreOption(
    JNIEnv *env, jclass cls, jstring jKey, jstring jVal
) {
    (void)cls;
    if (!jKey || !jVal) return;
    const char *key = (*env)->GetStringUTFChars(env, jKey, NULL);
    const char *val = (*env)->GetStringUTFChars(env, jVal, NULL);
    if (key && val) {
        pthread_mutex_lock(&g_opt_lock);
        int found = -1;
        for (int i = 0; i < g_core_opt_count; i++) {
            if (strcmp(g_core_opts[i].key, key) == 0) {
                found = i;
                break;
            }
        }
        if (found >= 0) {
            snprintf(g_core_opts[found].val, sizeof(g_core_opts[found].val), "%s", val);
        } else if (g_core_opt_count < MAX_CORE_OPTS) {
            snprintf(g_core_opts[g_core_opt_count].key, sizeof(g_core_opts[0].key), "%s", key);
            snprintf(g_core_opts[g_core_opt_count].val, sizeof(g_core_opts[0].val), "%s", val);
            g_core_opt_count++;
        }
        pthread_mutex_unlock(&g_opt_lock);
        __atomic_store_n(&g_vars_dirty, 1, __ATOMIC_RELEASE);
    }
    if (key) (*env)->ReleaseStringUTFChars(env, jKey, key);
    if (val) (*env)->ReleaseStringUTFChars(env, jVal, val);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeClearCoreOptions(
    JNIEnv *env, jclass cls
) {
    (void)env; (void)cls;
    pthread_mutex_lock(&g_opt_lock);
    g_core_opt_count = 0;
    pthread_mutex_unlock(&g_opt_lock);
    __atomic_store_n(&g_vars_dirty, 1, __ATOMIC_RELEASE);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeSetPaused(
    JNIEnv *env, jclass cls, jboolean paused
) {
    (void)env; (void)cls;
    __atomic_store_n(&g_paused, paused ? 1 : 0, __ATOMIC_RELEASE);
    pthread_mutex_lock(&g_win_lock);
    pthread_cond_broadcast(&g_win_cond);
    pthread_mutex_unlock(&g_win_lock);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeRequestAction(
    JNIEnv *env, jclass cls, jint action
) {
    (void)env; (void)cls;
    __atomic_store_n(&g_pending_action, (int)action, __ATOMIC_RELEASE);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeStop(
    JNIEnv *env, jclass cls
) {
    (void)env; (void)cls;
    __atomic_store_n(&g_running, 0, __ATOMIC_RELEASE);
    pthread_mutex_lock(&g_win_lock);
    pthread_cond_broadcast(&g_win_cond);
    pthread_mutex_unlock(&g_win_lock);
}

JNIEXPORT jint JNICALL Java_com_hinalauncher_RetroBridge_nativeRunCore(
    JNIEnv *env, jclass cls,
    jstring jCorePath, jstring jRomPath,
    jstring jSysDir, jstring jSaveDir, jstring jStatePath
) {
    const char *corePath = (*env)->GetStringUTFChars(env, jCorePath, NULL);
    const char *romPath  = (*env)->GetStringUTFChars(env, jRomPath, NULL);
    const char *sysDir   = (*env)->GetStringUTFChars(env, jSysDir, NULL);
    const char *saveDir  = (*env)->GetStringUTFChars(env, jSaveDir, NULL);
    const char *stateP   = (*env)->GetStringUTFChars(env, jStatePath, NULL);

    snprintf(g_system_dir, sizeof(g_system_dir), "%s", sysDir);
    snprintf(g_save_dir, sizeof(g_save_dir), "%s", saveDir);
    snprintf(g_state_path, sizeof(g_state_path), "%s", stateP);
    make_srm_path(g_save_dir, romPath, g_srm_path, sizeof(g_srm_path));
    mkdir(g_system_dir, 0755);
    mkdir(g_save_dir, 0755);

    g_emu_env = env;
    g_emu_pthread = pthread_self();
    g_emu_pthread_valid = 1;
    g_bridge_cls = (jclass)(*env)->NewGlobalRef(env, cls);
    g_on_av_info_mid = (*env)->GetStaticMethodID(env, g_bridge_cls, "onAvInfo", "(DD)V");
    g_on_audio_mid = (*env)->GetStaticMethodID(env, g_bridge_cls, "onAudioSamples", "([SI)V");
    g_on_status_mid = (*env)->GetStaticMethodID(env, g_bridge_cls, "onStatus", "(Ljava/lang/String;)V");
    jshortArray localArr = (*env)->NewShortArray(env, AUDIO_BUF_SHORTS);
    g_audio_arr = localArr ? (jshortArray)(*env)->NewGlobalRef(env, localArr) : NULL;
    if (localArr) (*env)->DeleteLocalRef(env, localArr);
    (*env)->ExceptionClear(env);

    g_pixel_fmt = RETRO_PIXEL_FORMAT_0RGB1555;
    g_fps = 60.0;
    g_sample_rate = 44100.0;
    g_aspect = 0.0f;
    g_hw_requested = 0;
    g_hw_active = 0;
    g_hw_target_w = 480;
    g_hw_target_h = 272;
    g_hw_need_resize = 0;
    memset(&g_hw, 0, sizeof(g_hw));
    g_audio_len = 0;
    __atomic_store_n(&g_analog_lx, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_analog_ly, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_analog_rx, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_analog_ry, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_paused, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_pending_action, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_running, 1, __ATOMIC_RELEASE);

    int rc = 0;
    int gameLoaded = 0;
    int coreInited = 0;

    void *coreDl = dlopen(corePath, RTLD_LAZY);
    if (!coreDl) {
        char err[512];
        snprintf(err, sizeof(err), "Lỗi nạp core: %s", dlerror());
        notify_status(err);
        rc = -1;
        goto cleanup;
    }

    reset_core_ptrs();
    fn_set_environment = dlsym(coreDl, "retro_set_environment");
    fn_set_video_refresh = dlsym(coreDl, "retro_set_video_refresh");
    fn_set_audio_sample = dlsym(coreDl, "retro_set_audio_sample");
    fn_set_audio_sample_batch = dlsym(coreDl, "retro_set_audio_sample_batch");
    fn_set_input_poll = dlsym(coreDl, "retro_set_input_poll");
    fn_set_input_state = dlsym(coreDl, "retro_set_input_state");
    fn_init = dlsym(coreDl, "retro_init");
    fn_deinit = dlsym(coreDl, "retro_deinit");
    fn_get_system_info = dlsym(coreDl, "retro_get_system_info");
    fn_get_system_av_info = dlsym(coreDl, "retro_get_system_av_info");
    fn_set_controller_port_device = dlsym(coreDl, "retro_set_controller_port_device");
    fn_load_game = dlsym(coreDl, "retro_load_game");
    fn_unload_game = dlsym(coreDl, "retro_unload_game");
    fn_run = dlsym(coreDl, "retro_run");
    fn_reset = dlsym(coreDl, "retro_reset");
    fn_serialize_size = dlsym(coreDl, "retro_serialize_size");
    fn_serialize = dlsym(coreDl, "retro_serialize");
    fn_unserialize = dlsym(coreDl, "retro_unserialize");
    fn_get_memory_data = dlsym(coreDl, "retro_get_memory_data");
    fn_get_memory_size = dlsym(coreDl, "retro_get_memory_size");

    if (!fn_set_environment || !fn_set_video_refresh || !fn_set_audio_sample ||
        !fn_set_audio_sample_batch || !fn_set_input_poll || !fn_set_input_state ||
        !fn_init || !fn_deinit || !fn_load_game || !fn_unload_game || !fn_run) {
        notify_status("Core libretro thiếu hàm bắt buộc!");
        rc = -2;
        goto cleanup;
    }

    fn_set_environment(env_cb);
    fn_set_video_refresh(video_refresh_cb);
    fn_set_audio_sample(audio_sample_cb);
    fn_set_audio_sample_batch(audio_batch_cb);
    fn_set_input_poll(input_poll_cb);
    fn_set_input_state(input_state_cb);

    fn_init();
    coreInited = 1;

    struct retro_system_info sysInfo;
    memset(&sysInfo, 0, sizeof(sysInfo));
    if (fn_get_system_info) {
        fn_get_system_info(&sysInfo);
        __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "Core: %s %s",
                            sysInfo.library_name ? sysInfo.library_name : "?",
                            sysInfo.library_version ? sysInfo.library_version : "?");
    }

    struct retro_game_info gameInfo;
    memset(&gameInfo, 0, sizeof(gameInfo));
    gameInfo.path = romPath;
    if (!fn_load_game(&gameInfo)) {
        notify_status("Không mở được ROM (kiểm tra định dạng tệp hoặc assets hệ thống)!");
        rc = -3;
        goto cleanup;
    }
    gameLoaded = 1;

    if (fn_get_system_av_info) {
        struct retro_system_av_info av;
        memset(&av, 0, sizeof(av));
        fn_get_system_av_info(&av);
        update_geometry(&av.geometry);
        if (av.timing.fps >= 20.0 && av.timing.fps <= 120.0) g_fps = av.timing.fps;
        if (av.timing.sample_rate >= 8000.0 && av.timing.sample_rate <= 96000.0) {
            g_sample_rate = av.timing.sample_rate;
        }
    }

    if (g_hw_requested) {
        if (!egl_init_hw()) {
            rc = -4;
            goto cleanup;
        }
        if (g_hw.context_reset) {
            g_hw.context_reset();
        }
    }

    if (fn_set_controller_port_device) {
        fn_set_controller_port_device(0, RETRO_DEVICE_JOYPAD);
    }

    load_srm();
    notify_av_info();

    int64_t nextNs = now_ns();
    while (__atomic_load_n(&g_running, __ATOMIC_ACQUIRE)) {
        if (g_hw_active) {
            sync_egl_surface();
            if (g_hw_need_resize) {
                g_hw_need_resize = 0;
                create_or_resize_hw_fbo(g_hw_target_w, g_hw_target_h);
            }
        }

        int act = __atomic_exchange_n(&g_pending_action, 0, __ATOMIC_ACQ_REL);
        if (act == RETRO_ACTION_SAVE_STATE) do_save_state();
        else if (act == RETRO_ACTION_LOAD_STATE) do_load_state();
        else if (act == RETRO_ACTION_RESET && fn_reset) {
            fn_reset();
            notify_status("Đã khởi động lại game!");
        } else if (act == RETRO_ACTION_SAVE_SRM) {
            save_srm();
            notify_status("Đã lưu dữ liệu Save!");
        }

        if (__atomic_load_n(&g_paused, __ATOMIC_ACQUIRE)) {
            pthread_mutex_lock(&g_win_lock);
            if (g_surface_gen == g_egl_applied_gen) {
                struct timespec ts;
                clock_gettime(CLOCK_REALTIME, &ts);
                ts.tv_nsec += 16000000L;
                if (ts.tv_nsec >= 1000000000L) {
                    ts.tv_sec += 1;
                    ts.tv_nsec -= 1000000000L;
                }
                pthread_cond_timedwait(&g_win_cond, &g_win_lock, &ts);
            }
            pthread_mutex_unlock(&g_win_lock);
            nextNs = now_ns();
            continue;
        }

        int64_t frameNs = (int64_t)(1000000000.0 / (g_fps > 1.0 ? g_fps : 60.0));
        g_audio_len = 0;
        fn_run();
        flush_audio();

        nextNs += frameNs;
        int64_t t = now_ns();
        if (nextNs > t) {
            int64_t waitUs = (nextNs - t) / 1000;
            if (waitUs > 0 && waitUs < 50000) usleep((useconds_t)waitUs);
        } else if (t - nextNs > frameNs * 2) {
            nextNs = t;
        }
    }

    save_srm();

cleanup:
    if (g_hw_active && g_egl_dpy != EGL_NO_DISPLAY && g_egl_ctx != EGL_NO_CONTEXT) {
        eglMakeCurrent(g_egl_dpy, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
        if (g_hw.context_destroy) g_hw.context_destroy();
    }
    if (gameLoaded && fn_unload_game) fn_unload_game();
    if (coreInited && fn_deinit) fn_deinit();
    if (g_hw_active || g_egl_dpy != EGL_NO_DISPLAY) egl_shutdown_hw();

    if (coreDl) dlclose(coreDl);
    reset_core_ptrs();
    __atomic_store_n(&g_running, 0, __ATOMIC_RELEASE);
    g_emu_pthread_valid = 0;

    if (g_audio_arr) {
        (*env)->DeleteGlobalRef(env, g_audio_arr);
        g_audio_arr = NULL;
    }
    if (g_bridge_cls) {
        (*env)->DeleteGlobalRef(env, g_bridge_cls);
        g_bridge_cls = NULL;
    }
    g_emu_env = NULL;

    (*env)->ReleaseStringUTFChars(env, jCorePath, corePath);
    (*env)->ReleaseStringUTFChars(env, jRomPath, romPath);
    (*env)->ReleaseStringUTFChars(env, jSysDir, sysDir);
    (*env)->ReleaseStringUTFChars(env, jSaveDir, saveDir);
    (*env)->ReleaseStringUTFChars(env, jStatePath, stateP);
    return rc;
}

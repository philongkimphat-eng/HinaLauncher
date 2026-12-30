#include <jni.h>
#include <dlfcn.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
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

#define RETRO_DEVICE_JOYPAD             1
#define RETRO_DEVICE_ANALOG             5
#define RETRO_DEVICE_ID_JOYPAD_MASK     256
#define RETRO_DEVICE_INDEX_ANALOG_LEFT  0
#define RETRO_DEVICE_INDEX_ANALOG_RIGHT 1
#define RETRO_DEVICE_ID_ANALOG_X        0
#define RETRO_DEVICE_ID_ANALOG_Y        1
#define RETRO_MEMORY_SAVE_RAM           0

#define RETRO_ENVIRONMENT_GET_CAN_DUPE                  3
#define RETRO_ENVIRONMENT_SHUTDOWN                      7
#define RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL         8
#define RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY          9
#define RETRO_ENVIRONMENT_SET_PIXEL_FORMAT              10
#define RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS         11
#define RETRO_ENVIRONMENT_SET_HW_RENDER                 14
#define RETRO_ENVIRONMENT_GET_VARIABLE                  15
#define RETRO_ENVIRONMENT_SET_VARIABLES                 16
#define RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE           17
#define RETRO_ENVIRONMENT_GET_LIBRETRO_PATH             19
#define RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES 24
#define RETRO_ENVIRONMENT_GET_LOG_INTERFACE             27
#define RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY     30
#define RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY            31
#define RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO            32
#define RETRO_ENVIRONMENT_SET_GEOMETRY                  37
#define RETRO_ENVIRONMENT_GET_USERNAME                  38
#define RETRO_ENVIRONMENT_GET_LANGUAGE                  39
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS              53
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL         54
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY      55
#define RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER       56
#define RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION      65

#define RETRO_HW_CONTEXT_NONE             0
#define RETRO_HW_CONTEXT_OPENGL           1
#define RETRO_HW_CONTEXT_OPENGLES2        2
#define RETRO_HW_CONTEXT_OPENGL_CORE      3
#define RETRO_HW_CONTEXT_OPENGLES3        4
#define RETRO_HW_CONTEXT_OPENGLES_VERSION 5
#define RETRO_HW_FRAME_BUFFER_VALID       ((void *)(intptr_t)-1)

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

typedef void (*retro_log_printf_t)(int level, const char *fmt, ...);
struct retro_log_callback {
    retro_log_printf_t log;
};

typedef void (*retro_hw_context_reset_t)(void);
typedef uintptr_t (*retro_hw_get_current_framebuffer_t)(void);
typedef void (*retro_proc_address_t)(void);
typedef retro_proc_address_t (*retro_hw_get_proc_address_t)(const char *sym);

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

/* Trang thai cua so & dong bo luong */
static pthread_mutex_t g_win_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t g_win_cond = PTHREAD_COND_INITIALIZER;
static ANativeWindow *g_window = NULL;
static ANativeWindow *g_egl_bound_win = NULL;
static int g_win_dirty = 0;
static int g_buf_w = 0;
static int g_buf_h = 0;

/* Trang thai runtime & input */
static volatile int g_running = 0;
static volatile int g_paused = 0;
static volatile int g_pending_action = 0;
static volatile uint32_t g_pad_mask = 0;
static volatile int32_t g_analog_lx = 0;
static volatile int32_t g_analog_ly = 0;
static volatile int32_t g_analog_rx = 0;
static volatile int32_t g_analog_ry = 0;

/* Tuy chon PPSSPP (chi ap dung khi core hoi key ppsspp_*) */
static volatile int g_psp_res_scale = 2; /* 1=480x272, 2=960x544, 3=1440x816 */
static volatile int g_psp_frameskip = 0; /* 0..2 */
static volatile int g_psp_auto_frameskip = 0;
static volatile int g_var_updated = 0;

static int g_pixel_fmt = RETRO_PIXEL_FORMAT_0RGB1555;
static double g_fps = 60.0;
static double g_sample_rate = 44100.0;

static char g_core_dir[512] = {0};
static char g_system_dir[512] = {0};
static char g_save_dir[512] = {0};
static char g_srm_path[1024] = {0};
static char g_state_path[1024] = {0};

/* Trang thai HW Render (EGL / GLES) */
static volatile int g_hw_enabled = 0;
static struct retro_hw_render_callback g_hw_cb;
static void *g_gles_dl = NULL;
static EGLDisplay g_egl_display = EGL_NO_DISPLAY;
static EGLConfig g_egl_config = NULL;
static EGLContext g_egl_ctx = EGL_NO_CONTEXT;
static EGLSurface g_egl_pbuf = EGL_NO_SURFACE;
static EGLSurface g_egl_win_surf = EGL_NO_SURFACE;
static EGLint g_egl_surf_w = 0;
static EGLint g_egl_surf_h = 0;
static int g_gl_is_es3 = 0;

static GLuint g_hw_fbo = 0;
static GLuint g_hw_tex = 0;
static GLuint g_hw_rbo = 0;
static int g_fbo_w = 0;
static int g_fbo_h = 0;

static GLuint g_blit_prog = 0;
static GLint g_blit_u_tex = -1;
static GLuint g_blit_vao = 0;
static GLuint g_blit_vbo = 0;

/* JNI callback handles */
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
    (*g_emu_env)->CallStaticVoidMethod(g_emu_env, g_bridge_cls, g_on_av_info_mid, (jdouble)g_sample_rate, (jdouble)g_fps);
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

/* ===== HW Render helpers ===== */
static uintptr_t hw_get_current_framebuffer(void) {
    return (uintptr_t)g_hw_fbo;
}

static retro_proc_address_t hw_get_proc_address(const char *sym) {
    if (!sym) return NULL;
    __eglMustCastToProperFunctionPointerType p = eglGetProcAddress(sym);
    if (p) return (retro_proc_address_t)p;
    if (!g_gles_dl) {
        g_gles_dl = dlopen("libGLESv3.so", RTLD_LAZY);
        if (!g_gles_dl) g_gles_dl = dlopen("libGLESv2.so", RTLD_LAZY);
    }
    if (g_gles_dl) {
        void *s = dlsym(g_gles_dl, sym);
        if (s) return (retro_proc_address_t)s;
    }
    return (retro_proc_address_t)dlsym(RTLD_DEFAULT, sym);
}

static GLuint compile_shader(GLenum type, const char *src) {
    GLuint sh = glCreateShader(type);
    if (!sh) return 0;
    glShaderSource(sh, 1, &src, NULL);
    glCompileShader(sh);
    GLint ok = 0;
    glGetShaderiv(sh, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char logBuf[512];
        glGetShaderInfoLog(sh, sizeof(logBuf), NULL, logBuf);
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "Shader compile failed: %s", logBuf);
        glDeleteShader(sh);
        return 0;
    }
    return sh;
}

static void hw_destroy_blit(void) {
    if (g_blit_vao && g_gl_is_es3) {
        glDeleteVertexArrays(1, &g_blit_vao);
        g_blit_vao = 0;
    }
    if (g_blit_vbo) {
        glDeleteBuffers(1, &g_blit_vbo);
        g_blit_vbo = 0;
    }
    if (g_blit_prog) {
        glDeleteProgram(g_blit_prog);
        g_blit_prog = 0;
    }
    g_blit_u_tex = -1;
}

static int hw_init_blit(void) {
    hw_destroy_blit();
    const char *vsSrc =
        "#version 100\n"
        "attribute vec2 aPos;\n"
        "attribute vec2 aUv;\n"
        "varying vec2 vUv;\n"
        "void main() {\n"
        "  gl_Position = vec4(aPos, 0.0, 1.0);\n"
        "  vUv = aUv;\n"
        "}\n";
    const char *fsSrc =
        "#version 100\n"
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
        return 0;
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
        char logBuf[512];
        glGetProgramInfoLog(prog, sizeof(logBuf), NULL, logBuf);
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "Program link failed: %s", logBuf);
        glDeleteProgram(prog);
        return 0;
    }

    g_blit_prog = prog;
    g_blit_u_tex = glGetUniformLocation(prog, "uTex");
    glGenBuffers(1, &g_blit_vbo);
    if (g_gl_is_es3) {
        glGenVertexArrays(1, &g_blit_vao);
        glBindVertexArray(g_blit_vao);
        glBindBuffer(GL_ARRAY_BUFFER, g_blit_vbo);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), (const void *)0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), (const void *)(2 * sizeof(GLfloat)));
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
    }
    return 1;
}

static void hw_destroy_fbo(void) {
    if (g_hw_fbo) { glDeleteFramebuffers(1, &g_hw_fbo); g_hw_fbo = 0; }
    if (g_hw_rbo) { glDeleteRenderbuffers(1, &g_hw_rbo); g_hw_rbo = 0; }
    if (g_hw_tex) { glDeleteTextures(1, &g_hw_tex); g_hw_tex = 0; }
    g_fbo_w = 0;
    g_fbo_h = 0;
}

static int hw_create_fbo(int w, int h) {
    if (w < 64) w = 480;
    if (h < 64) h = 272;
    if (w > 2400) w = 2400;
    if (h > 1360) h = 1360;

    hw_destroy_fbo();

    glGenTextures(1, &g_hw_tex);
    glBindTexture(GL_TEXTURE_2D, g_hw_tex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(
        GL_TEXTURE_2D, 0,
        g_gl_is_es3 ? GL_RGBA8 : GL_RGBA,
        w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL
    );

    glGenFramebuffers(1, &g_hw_fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, g_hw_fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, g_hw_tex, 0);

    if (g_hw_cb.depth || g_hw_cb.stencil) {
        glGenRenderbuffers(1, &g_hw_rbo);
        glBindRenderbuffer(GL_RENDERBUFFER, g_hw_rbo);
        if (g_gl_is_es3) {
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, w, h);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, g_hw_rbo);
        } else {
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, w, h);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_hw_rbo);
        }
    }

    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE && g_hw_rbo && g_gl_is_es3) {
        __android_log_print(ANDROID_LOG_WARN, RETRO_TAG, "FBO incomplete (0x%x) with D24S8, retrying D16", status);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, 0);
        glBindRenderbuffer(GL_RENDERBUFFER, g_hw_rbo);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, w, h);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, g_hw_rbo);
        status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    }

    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, 0);

    if (status != GL_FRAMEBUFFER_COMPLETE) {
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "FBO failed: 0x%x", status);
        hw_destroy_fbo();
        return 0;
    }

    g_fbo_w = w;
    g_fbo_h = h;
    __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "HW FBO created: %dx%d (es3=%d)", w, h, g_gl_is_es3);
    return 1;
}

static void hw_reconcile_surface_locked(void) {
    if (!g_win_dirty || g_egl_display == EGL_NO_DISPLAY || g_egl_ctx == EGL_NO_CONTEXT) return;

    if (g_egl_win_surf != EGL_NO_SURFACE) {
        eglMakeCurrent(g_egl_display, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
        eglDestroySurface(g_egl_display, g_egl_win_surf);
        g_egl_win_surf = EGL_NO_SURFACE;
        g_egl_surf_w = 0;
        g_egl_surf_h = 0;
    }
    if (g_egl_bound_win) {
        ANativeWindow_release(g_egl_bound_win);
        g_egl_bound_win = NULL;
    }
    pthread_cond_broadcast(&g_win_cond);

    if (g_window) {
        ANativeWindow_acquire(g_window);
        g_egl_bound_win = g_window;

        EGLint nfmt = 0;
        if (eglGetConfigAttrib(g_egl_display, g_egl_config, EGL_NATIVE_VISUAL_ID, &nfmt) && nfmt != 0) {
            ANativeWindow_setBuffersGeometry(g_egl_bound_win, 0, 0, nfmt);
        }

        EGLSurface ws = eglCreateWindowSurface(g_egl_display, g_egl_config, g_egl_bound_win, NULL);
        if (ws != EGL_NO_SURFACE) {
            if (eglMakeCurrent(g_egl_display, ws, ws, g_egl_ctx)) {
                g_egl_win_surf = ws;
                eglSwapInterval(g_egl_display, 0);
                eglQuerySurface(g_egl_display, ws, EGL_WIDTH, &g_egl_surf_w);
                eglQuerySurface(g_egl_display, ws, EGL_HEIGHT, &g_egl_surf_h);
                __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "EGL window ready: %dx%d", g_egl_surf_w, g_egl_surf_h);
            } else {
                eglDestroySurface(g_egl_display, ws);
                eglMakeCurrent(g_egl_display, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
                ANativeWindow_release(g_egl_bound_win);
                g_egl_bound_win = NULL;
            }
        } else {
            __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "eglCreateWindowSurface failed: 0x%x", eglGetError());
            ANativeWindow_release(g_egl_bound_win);
            g_egl_bound_win = NULL;
            eglMakeCurrent(g_egl_display, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
        }
    } else {
        eglMakeCurrent(g_egl_display, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
    }

    g_win_dirty = 0;
}

static void hw_reconcile_surface(void) {
    if (!g_hw_enabled) return;
    pthread_mutex_lock(&g_win_lock);
    hw_reconcile_surface_locked();
    pthread_mutex_unlock(&g_win_lock);
}

static int hw_init_egl(int initW, int initH) {
    g_egl_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (g_egl_display == EGL_NO_DISPLAY) return 0;
    EGLint maj = 0, min = 0;
    if (!eglInitialize(g_egl_display, &maj, &min)) return 0;

    int wantMajor = 3;
    int wantMinor = 0;
    if (g_hw_cb.context_type == RETRO_HW_CONTEXT_OPENGLES2) {
        wantMajor = 2;
    } else if (g_hw_cb.context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION) {
        wantMajor = (g_hw_cb.version_major >= 2) ? (int)g_hw_cb.version_major : 3;
        wantMinor = (int)g_hw_cb.version_minor;
    }

    EGLint numCfg = 0;
    const EGLint cfgEs3Full[] = {
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 24, EGL_STENCIL_SIZE, 8,
        EGL_NONE
    };
    const EGLint cfgEs3Simple[] = {
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_NONE
    };
    const EGLint cfgEs2Simple[] = {
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_NONE
    };

    if (wantMajor >= 3) {
        if (!eglChooseConfig(g_egl_display, cfgEs3Full, &g_egl_config, 1, &numCfg) || numCfg < 1) {
            if (!eglChooseConfig(g_egl_display, cfgEs3Simple, &g_egl_config, 1, &numCfg) || numCfg < 1) {
                eglChooseConfig(g_egl_display, cfgEs2Simple, &g_egl_config, 1, &numCfg);
                wantMajor = 2;
                wantMinor = 0;
            }
        }
    } else {
        eglChooseConfig(g_egl_display, cfgEs2Simple, &g_egl_config, 1, &numCfg);
    }
    if (numCfg < 1) {
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "No suitable EGLConfig found");
        return 0;
    }

    if (wantMajor >= 3 && wantMinor > 0) {
        const EGLint ctxVer[] = {
            EGL_CONTEXT_MAJOR_VERSION_KHR, wantMajor,
            EGL_CONTEXT_MINOR_VERSION_KHR, wantMinor,
            EGL_NONE
        };
        g_egl_ctx = eglCreateContext(g_egl_display, g_egl_config, EGL_NO_CONTEXT, ctxVer);
        if (g_egl_ctx == EGL_NO_CONTEXT) (void)eglGetError();
    }
    if (g_egl_ctx == EGL_NO_CONTEXT && wantMajor >= 3) {
        const EGLint ctx3[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
        g_egl_ctx = eglCreateContext(g_egl_display, g_egl_config, EGL_NO_CONTEXT, ctx3);
        if (g_egl_ctx == EGL_NO_CONTEXT) {
            (void)eglGetError();
            wantMajor = 2;
        }
    }
    if (g_egl_ctx == EGL_NO_CONTEXT) {
        const EGLint ctx2[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
        g_egl_ctx = eglCreateContext(g_egl_display, g_egl_config, EGL_NO_CONTEXT, ctx2);
        wantMajor = 2;
    }
    if (g_egl_ctx == EGL_NO_CONTEXT) {
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "eglCreateContext failed: 0x%x", eglGetError());
        return 0;
    }

    const EGLint pbufAttrs[] = { EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE };
    g_egl_pbuf = eglCreatePbufferSurface(g_egl_display, g_egl_config, pbufAttrs);
    if (g_egl_pbuf == EGL_NO_SURFACE) {
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "eglCreatePbufferSurface failed: 0x%x", eglGetError());
        return 0;
    }

    if (!eglMakeCurrent(g_egl_display, g_egl_pbuf, g_egl_pbuf, g_egl_ctx)) {
        __android_log_print(ANDROID_LOG_ERROR, RETRO_TAG, "eglMakeCurrent(pbuf) failed: 0x%x", eglGetError());
        return 0;
    }

    g_gl_is_es3 = (wantMajor >= 3);
    const char *glVer = (const char *)glGetString(GL_VERSION);
    __android_log_print(ANDROID_LOG_INFO, RETRO_TAG, "GL_VERSION=%s (es3=%d)", glVer ? glVer : "?", g_gl_is_es3);

    if (!g_gles_dl) {
        g_gles_dl = dlopen(g_gl_is_es3 ? "libGLESv3.so" : "libGLESv2.so", RTLD_LAZY);
    }

    if (!hw_init_blit()) return 0;
    if (!hw_create_fbo(initW, initH)) return 0;

    pthread_mutex_lock(&g_win_lock);
    g_win_dirty = 1;
    hw_reconcile_surface_locked();
    pthread_mutex_unlock(&g_win_lock);
    return 1;
}

static void hw_shutdown_egl(void) {
    if (g_egl_display != EGL_NO_DISPLAY && g_egl_ctx != EGL_NO_CONTEXT) {
        eglMakeCurrent(g_egl_display, g_egl_pbuf, g_egl_pbuf, g_egl_ctx);
        hw_destroy_fbo();
        hw_destroy_blit();
        eglMakeCurrent(g_egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    }

    pthread_mutex_lock(&g_win_lock);
    if (g_egl_win_surf != EGL_NO_SURFACE && g_egl_display != EGL_NO_DISPLAY) {
        eglDestroySurface(g_egl_display, g_egl_win_surf);
        g_egl_win_surf = EGL_NO_SURFACE;
    }
    if (g_egl_bound_win) {
        ANativeWindow_release(g_egl_bound_win);
        g_egl_bound_win = NULL;
    }
    g_egl_surf_w = 0;
    g_egl_surf_h = 0;
    pthread_cond_broadcast(&g_win_cond);
    pthread_mutex_unlock(&g_win_lock);

    if (g_egl_display != EGL_NO_DISPLAY) {
        if (g_egl_pbuf != EGL_NO_SURFACE) {
            eglDestroySurface(g_egl_display, g_egl_pbuf);
            g_egl_pbuf = EGL_NO_SURFACE;
        }
        if (g_egl_ctx != EGL_NO_CONTEXT) {
            eglDestroyContext(g_egl_display, g_egl_ctx);
            g_egl_ctx = EGL_NO_CONTEXT;
        }
        eglTerminate(g_egl_display);
        g_egl_display = EGL_NO_DISPLAY;
    }
    g_egl_config = NULL;
    g_gl_is_es3 = 0;
    if (g_gles_dl) {
        dlclose(g_gles_dl);
        g_gles_dl = NULL;
    }
}

static void hw_blit_and_swap(unsigned width, unsigned height) {
    if (!g_hw_fbo || !g_hw_tex || !g_blit_prog) return;

    pthread_mutex_lock(&g_win_lock);
    hw_reconcile_surface_locked();
    if (g_egl_win_surf == EGL_NO_SURFACE) {
        pthread_mutex_unlock(&g_win_lock);
        return;
    }

    EGLint sw = 0, sh = 0;
    eglQuerySurface(g_egl_display, g_egl_win_surf, EGL_WIDTH, &sw);
    eglQuerySurface(g_egl_display, g_egl_win_surf, EGL_HEIGHT, &sh);
    if (sw <= 0 || sh <= 0) {
        pthread_mutex_unlock(&g_win_lock);
        return;
    }

    /* Luu trang thai GL cua core de khong lam hong cache cua PPSSPP */
    GLint oldDrawFbo = 0, oldReadFbo = 0, oldProg = 0, oldVao = 0, oldVbo = 0;
    GLint oldActiveTex = GL_TEXTURE0, oldTex2d = 0;
    GLint oldViewport[4] = {0, 0, 0, 0};
    GLboolean oldColorMask[4] = {GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE};
    GLboolean oldScissor = glIsEnabled(GL_SCISSOR_TEST);
    GLboolean oldDepth = glIsEnabled(GL_DEPTH_TEST);
    GLboolean oldStencil = glIsEnabled(GL_STENCIL_TEST);
    GLboolean oldBlend = glIsEnabled(GL_BLEND);
    GLboolean oldCull = glIsEnabled(GL_CULL_FACE);

    if (g_gl_is_es3) {
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &oldDrawFbo);
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &oldReadFbo);
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &oldVao);
    } else {
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &oldDrawFbo);
        oldReadFbo = oldDrawFbo;
    }
    glGetIntegerv(GL_CURRENT_PROGRAM, &oldProg);
    glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &oldVbo);
    glGetIntegerv(GL_ACTIVE_TEXTURE, &oldActiveTex);
    glActiveTexture(GL_TEXTURE0);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &oldTex2d);
    glGetIntegerv(GL_VIEWPORT, oldViewport);
    glGetBooleanv(GL_COLOR_WRITEMASK, oldColorMask);

    float uMax = (g_fbo_w > 0) ? ((float)width / (float)g_fbo_w) : 1.0f;
    float vMax = (g_fbo_h > 0) ? ((float)height / (float)g_fbo_h) : 1.0f;
    if (uMax > 1.0f) uMax = 1.0f;
    if (vMax > 1.0f) vMax = 1.0f;

    float vBot = g_hw_cb.bottom_left_origin ? 0.0f : vMax;
    float vTop = g_hw_cb.bottom_left_origin ? vMax : 0.0f;
    const GLfloat verts[16] = {
        -1.0f, -1.0f, 0.0f, vBot,
         1.0f, -1.0f, uMax, vBot,
        -1.0f,  1.0f, 0.0f, vTop,
         1.0f,  1.0f, uMax, vTop
    };

    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glViewport(0, 0, sw, sh);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);

    glUseProgram(g_blit_prog);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, g_hw_tex);
    if (g_blit_u_tex >= 0) glUniform1i(g_blit_u_tex, 0);

    if (g_gl_is_es3) {
        glBindVertexArray(g_blit_vao);
        glBindBuffer(GL_ARRAY_BUFFER, g_blit_vbo);
        glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_DYNAMIC_DRAW);
    } else {
        glBindBuffer(GL_ARRAY_BUFFER, g_blit_vbo);
        glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_DYNAMIC_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), (const void *)0);
        glEnableVertexAttribArray(1);
        glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), (const void *)(2 * sizeof(GLfloat)));
    }
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    eglSwapBuffers(g_egl_display, g_egl_win_surf);

    /* Khoi phuc trang thai GL */
    if (!g_gl_is_es3) {
        glDisableVertexAttribArray(0);
        glDisableVertexAttribArray(1);
    }
    glBindBuffer(GL_ARRAY_BUFFER, (GLuint)oldVbo);
    if (g_gl_is_es3) {
        glBindVertexArray((GLuint)oldVao);
    }
    glUseProgram((GLuint)oldProg);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, (GLuint)oldTex2d);
    glActiveTexture((GLenum)oldActiveTex);
    glColorMask(oldColorMask[0], oldColorMask[1], oldColorMask[2], oldColorMask[3]);
    if (oldScissor) glEnable(GL_SCISSOR_TEST);
    if (oldDepth) glEnable(GL_DEPTH_TEST);
    if (oldStencil) glEnable(GL_STENCIL_TEST);
    if (oldBlend) glEnable(GL_BLEND);
    if (oldCull) glEnable(GL_CULL_FACE);
    glViewport(oldViewport[0], oldViewport[1], oldViewport[2], oldViewport[3]);

    if (g_gl_is_es3) {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, (GLuint)oldDrawFbo);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)oldReadFbo);
    } else {
        glBindFramebuffer(GL_FRAMEBUFFER, (GLuint)oldDrawFbo);
    }

    pthread_mutex_unlock(&g_win_lock);

    /* Neu nguoi dung nang do phan giai giua tran -> noi rong FBO cho frame sau */
    if ((int)width > g_fbo_w || (int)height > g_fbo_h) {
        int newW = ((int)width > g_fbo_w) ? (int)width : g_fbo_w;
        int newH = ((int)height > g_fbo_h) ? (int)height : g_fbo_h;
        hw_create_fbo(newW, newH);
    }
}

/* ===== Tuy chon PPSSPP (khong anh huong PCSX-ReARMed) ===== */
static const char *lookup_ppsspp_var(const char *key) {
    if (!key || strncmp(key, "ppsspp_", 7) != 0) return NULL;
    if (strcmp(key, "ppsspp_internal_resolution") == 0) {
        int s = __atomic_load_n(&g_psp_res_scale, __ATOMIC_ACQUIRE);
        if (s <= 1) return "480x272";
        if (s == 2) return "960x544";
        return "1440x816";
    }
    if (strcmp(key, "ppsspp_frameskip") == 0) {
        int fs = __atomic_load_n(&g_psp_frameskip, __ATOMIC_ACQUIRE);
        if (fs <= 0) return "0";
        if (fs == 1) return "1";
        return "2";
    }
    if (strcmp(key, "ppsspp_auto_frameskip") == 0) {
        return __atomic_load_n(&g_psp_auto_frameskip, __ATOMIC_ACQUIRE) ? "enabled" : "disabled";
    }
    if (strcmp(key, "ppsspp_software_rendering") == 0) {
        return "disabled";
    }
    return NULL;
}

static bool env_cb(unsigned cmd, void *data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            if (!data) return false;
            *(bool *)data = true;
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
        case RETRO_ENVIRONMENT_GET_LIBRETRO_PATH:
            if (!data) return false;
            *(const char **)data = g_core_dir;
            return true;
        case RETRO_ENVIRONMENT_GET_USERNAME:
            if (!data) return false;
            *(const char **)data = "HinaPlayer";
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
            if (cb->context_type != RETRO_HW_CONTEXT_OPENGLES2 &&
                cb->context_type != RETRO_HW_CONTEXT_OPENGLES3 &&
                cb->context_type != RETRO_HW_CONTEXT_OPENGLES_VERSION) {
                __android_log_print(ANDROID_LOG_WARN, RETRO_TAG, "Unsupported HW context_type=%d", cb->context_type);
                return false;
            }
            cb->get_current_framebuffer = hw_get_current_framebuffer;
            cb->get_proc_address = hw_get_proc_address;
            g_hw_cb = *cb;
            g_hw_enabled = 1;
            __android_log_print(ANDROID_LOG_INFO, RETRO_TAG,
                                "HW render enabled (type=%d, ver=%u.%u, depth=%d, stencil=%d, bottomLeft=%d)",
                                cb->context_type, cb->version_major, cb->version_minor,
                                cb->depth ? 1 : 0, cb->stencil ? 1 : 0, cb->bottom_left_origin ? 1 : 0);
            return true;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            if (!data) return false;
            struct retro_variable *var = (struct retro_variable *)data;
            const char *val = lookup_ppsspp_var(var->key);
            if (!val) return false;
            var->value = val;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_VARIABLES:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY:
            return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            if (!data) return false;
            *(unsigned *)data = 0;
            return true;
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
            if (!data) return false;
            *(bool *)data = (__atomic_exchange_n(&g_var_updated, 0, __ATOMIC_ACQ_REL) != 0);
            return true;
        case RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES:
            if (!data) return false;
            *(uint64_t *)data = (1ULL << RETRO_DEVICE_JOYPAD) | (1ULL << RETRO_DEVICE_ANALOG);
            return true;
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
            if (!data) return false;
            ((struct retro_log_callback *)data)->log = retro_log_cb;
            return true;
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
            if (!data) return false;
            const struct retro_system_av_info *av = (const struct retro_system_av_info *)data;
            if (av->timing.fps >= 20.0 && av->timing.fps <= 120.0) g_fps = av->timing.fps;
            if (av->timing.sample_rate >= 8000.0 && av->timing.sample_rate <= 96000.0) g_sample_rate = av->timing.sample_rate;
            notify_av_info();
            return true;
        }
        case RETRO_ENVIRONMENT_SET_GEOMETRY:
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

    if (g_hw_enabled) {
        if (data == RETRO_HW_FRAME_BUFFER_VALID) {
            hw_blit_and_swap(width, height);
        }
        return;
    }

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
            if (id == RETRO_DEVICE_ID_ANALOG_X)
                return (int16_t)__atomic_load_n(&g_analog_lx, __ATOMIC_ACQUIRE);
            if (id == RETRO_DEVICE_ID_ANALOG_Y)
                return (int16_t)__atomic_load_n(&g_analog_ly, __ATOMIC_ACQUIRE);
        } else if (index == RETRO_DEVICE_INDEX_ANALOG_RIGHT) {
            if (id == RETRO_DEVICE_ID_ANALOG_X)
                return (int16_t)__atomic_load_n(&g_analog_rx, __ATOMIC_ACQUIRE);
            if (id == RETRO_DEVICE_ID_ANALOG_Y)
                return (int16_t)__atomic_load_n(&g_analog_ry, __ATOMIC_ACQUIRE);
        }
        return 0;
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
    if (sz == 0 || sz > 256u * 1024u * 1024u) {
        notify_status("Save State không hợp lệ!");
        return;
    }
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
            notify_status(wn == sz ? "Đã lưu nhanh (Save State)!" : "Ghi Save State không đủ dữ liệu!");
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
    if (fsz <= 0 || (unsigned long)fsz > 256UL * 1024UL * 1024UL) {
        fclose(fp);
        notify_status("Tệp Save State trống hoặc lỗi!");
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

/* ===== JNI exports cho com.hinalauncher.RetroBridge (giu nguyen chu ky cho PS1) ===== */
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
    g_win_dirty = 1;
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
    g_win_dirty = 1;

    if (g_hw_enabled && g_running && g_egl_win_surf != EGL_NO_SURFACE) {
        struct timespec ts;
        clock_gettime(CLOCK_REALTIME, &ts);
        ts.tv_nsec += 400000000L;
        if (ts.tv_nsec >= 1000000000L) {
            ts.tv_sec += 1;
            ts.tv_nsec -= 1000000000L;
        }
        while (g_hw_enabled && g_running && g_egl_win_surf != EGL_NO_SURFACE) {
            if (pthread_cond_timedwait(&g_win_cond, &g_win_lock, &ts) != 0) break;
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

JNIEXPORT void JNICALL Java_com_hinalauncher_RetroBridge_nativeSetPaused(
    JNIEnv *env, jclass cls, jboolean paused
) {
    (void)env; (void)cls;
    __atomic_store_n(&g_paused, paused ? 1 : 0, __ATOMIC_RELEASE);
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

    const char *slash = strrchr(corePath, '/');
    if (slash && slash > corePath) {
        size_t len = (size_t)(slash - corePath);
        if (len >= sizeof(g_core_dir)) len = sizeof(g_core_dir) - 1;
        memcpy(g_core_dir, corePath, len);
        g_core_dir[len] = '\0';
    } else {
        snprintf(g_core_dir, sizeof(g_core_dir), ".");
    }

    snprintf(g_system_dir, sizeof(g_system_dir), "%s", sysDir);
    snprintf(g_save_dir, sizeof(g_save_dir), "%s", saveDir);
    snprintf(g_state_path, sizeof(g_state_path), "%s", stateP);
    make_srm_path(g_save_dir, romPath, g_srm_path, sizeof(g_srm_path));
    mkdir(g_system_dir, 0755);
    mkdir(g_save_dir, 0755);

    g_emu_env = env;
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
    g_audio_len = 0;
    g_hw_enabled = 0;
    memset(&g_hw_cb, 0, sizeof(g_hw_cb));
    __atomic_store_n(&g_pad_mask, 0u, __ATOMIC_RELEASE);
    __atomic_store_n(&g_analog_lx, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_analog_ly, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_analog_rx, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_analog_ry, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_paused, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_pending_action, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_var_updated, 0, __ATOMIC_RELEASE);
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
    fn_

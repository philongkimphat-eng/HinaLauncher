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

static int want_gles3(void) {
    const char *esEnv = getenv("LIBGL_ES");
    return (esEnv && esEnv[0] >= '3') ? 1 : 0;
}

/* ===== Dong bo kich thuoc cua so vao CallbackBridge / GLFW ben trong JVM ===== */
void hina_sync_glfw_window_size(JNIEnv *env) {
    if (!env || g_width <= 0 || g_height <= 0) return;
    if (g_synced_w == g_width && g_synced_h == g_height) return;

    int w = g_width;
    int h = g_height;
    int updated = 0;

    jclass cb = (*env)->FindClass(env, "org/lwjgl/glfw/CallbackBridge");
    if (cb) {
        const char *fnames[4] = { "windowWidth", "physicalWidth", "windowHeight", "physicalHeight" };
        int fvals[4] = { w, w, h, h };
        for (int i = 0; i < 4; i++) {
            jfieldID fid = (*env)->GetStaticFieldID(env, cb, fnames[i], "I");
            if (fid) {
                (*env)->SetStaticIntField(env, cb, fid, (jint)fvals[i]);
                updated++;
            } else {
                (*env)->ExceptionClear(env);
            }
        }
        jmethodID updMid = (*env)->GetStaticMethodID(env, cb, "sendUpdateWindowSize", "(II)V");
        if (updMid) {
            (*env)->CallStaticVoidMethod(env, cb, updMid, (jint)w, (jint)h);
            (*env)->ExceptionClear(env);
            updated++;
        } else {
            (*env)->ExceptionClear(env);
        }
        (*env)->DeleteLocalRef(env, cb);
    } else {
        (*env)->ExceptionClear(env);
    }

    jclass glfw = (*env)->FindClass(env, "org/lwjgl/glfw/GLFW");
    if (glfw) {
        const char *gnames[2] = { "mGLFWWindowWidth", "mGLFWWindowHeight" };
        int gvals[2] = { w, h };
        for (int i = 0; i < 2; i++) {
            jfieldID fid = (*env)->GetStaticFieldID(env, glfw, gnames[i], "I");
            if (fid) {
                (*env)->SetStaticIntField(env, glfw, fid, (jint)gvals[i]);
                updated++;
            } else {
                (*env)->ExceptionClear(env);
            }
        }
        (*env)->DeleteLocalRef(env, glfw);
    } else {
        (*env)->ExceptionClear(env);
    }

    if (updated > 0) {
        g_synced_w = w;
        g_synced_h = h;
        char msg[128];
        snprintf(msg, sizeof(msg), "[EGL] Da bom kich thuoc %dx%d vao CallbackBridge/GLFW (%d truong)!", w, h, updated);
        hina_log_line(msg);
    }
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
    if (pw) *pw = g_width > 0 ? g_width : 1280;
    if (ph) *ph = g_height > 0 ? g_height : 720;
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
    void *glDl = hina_get_gl_dl();
    if (glDl) {
        void *sym = dlsym(glDl, name);
        if (sym) return sym;
    }
    void *sym = dlsym(RTLD_DEFAULT, name);
    if (sym) return sym;
    return (void *)eglGetProcAddress(name);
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
    g_cursor_x = (double)x;
    g_cursor_y = (double)y;
    HinaInputEvent ev = { EV_CURSOR_POS, 0, 0, 0, 0, (double)x, (double)y };
    push_ev(&ev);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeSendMouseButton(
    JNIEnv *env, jclass cls, jint button, jboolean down
) {
    (void)env; (void)cls;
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
        if (want_gles3()) {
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
            const EGLint cfg24[] = {
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                EGL_DEPTH_SIZE, 24, EGL_NONE
            };
            const EGLint cfg16[] = {
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                EGL_DEPTH_SIZE, 16, EGL_NONE
            };
            eglChooseConfig(g_display, cfg24, &g_config, 1, &num);
            if (num == 0) {
                eglChooseConfig(g_display, cfg16, &g_config, 1, &num);
            }
        }
        if (num == 0 || !g_config) return 0;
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
            hina_log_line("[EGL] Da tao ngu canh OpenGL ES 2.0");
        }
    }
    pthread_mutex_unlock(&g_egl_lock);
    return ctx == EGL_NO_CONTEXT ? NULL : (void *)ctx;
}

__attribute__((visibility("default"))) void *pojavCreateContextV2(void *contextSrc) {
    return pojavCreateContext(contextSrc);
}

__attribute__((visibility("default"))) void pojavMakeCurrent(void *window) {
    hina_sync_glfw_from_c();
    pthread_mutex_lock(&g_egl_lock);
    if (g_display == EGL_NO_DISPLAY) { pthread_mutex_unlock(&g_egl_lock); return; }
    if (!window) {
        eglMakeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    } else if (ensure_egl_surface_locked()) {
        if (eglMakeCurrent(g_display, g_surface, g_surface, (EGLContext)window) && !g_first_make_current) {
            g_first_make_current = 1;
            hina_log_line("[EGL] Da kich hoat ngu canh ve len man hinh!");
        }
    }
    pthread_mutex_unlock(&g_egl_lock);
}

__attribute__((visibility("default"))) void pojavSwapBuffers(void) {
    if (g_display != EGL_NO_DISPLAY && g_surface != EGL_NO_SURFACE) {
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

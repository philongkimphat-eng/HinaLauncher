#include <jni.h>
#include <EGL/egl.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <pthread.h>
#include <unistd.h>
#include <stdio.h>
#include <stdint.h>

extern void hina_log_line(const char *msg);

static pthread_mutex_t g_egl_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow *g_window = NULL;
static int g_width = 1280;
static int g_height = 720;

static EGLDisplay g_display = EGL_NO_DISPLAY;
static EGLConfig g_config = NULL;
static EGLSurface g_surface = EGL_NO_SURFACE;
static int g_first_make_current = 0;
static int g_frame_count = 0;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)vm;
    (void)reserved;
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeSetSurface(
    JNIEnv *env, jclass cls, jobject surface, jint width, jint height
) {
    (void)cls;
    pthread_mutex_lock(&g_egl_lock);
    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = NULL;
    }
    if (surface) {
        g_window = ANativeWindow_fromSurface(env, surface);
    }
    if (width > 0) g_width = (int)width;
    if (height > 0) g_height = (int)height;
    pthread_mutex_unlock(&g_egl_lock);
}

JNIEXPORT void JNICALL Java_com_hinalauncher_GameBridge_nativeClearSurface(
    JNIEnv *env, jclass cls
) {
    (void)env;
    (void)cls;
    pthread_mutex_lock(&g_egl_lock);
    if (g_surface != EGL_NO_SURFACE && g_display != EGL_NO_DISPLAY) {
        eglDestroySurface(g_display, g_surface);
        g_surface = EGL_NO_SURFACE;
    }
    if (g_window) {
        ANativeWindow_release(g_window);
        g_window = NULL;
    }
    pthread_mutex_unlock(&g_egl_lock);
}

static int ensure_egl_surface_locked(void) {
    if (g_display == EGL_NO_DISPLAY) {
        g_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (g_display == EGL_NO_DISPLAY) {
            hina_log_line("[EGL-ERR] eglGetDisplay that bai");
            return 0;
        }
        EGLint maj = 0, min = 0;
        if (!eglInitialize(g_display, &maj, &min)) {
            hina_log_line("[EGL-ERR] eglInitialize that bai");
            return 0;
        }
        const EGLint cfg24[] = {
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, 24, EGL_NONE
        };
        const EGLint cfg16[] = {
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, 16, EGL_NONE
        };
        EGLint num = 0;
        if (!eglChooseConfig(g_display, cfg24, &g_config, 1, &num) || num == 0) {
            eglChooseConfig(g_display, cfg16, &g_config, 1, &num);
        }
        if (num == 0 || !g_config) {
            hina_log_line("[EGL-ERR] Khong chon duoc EGLConfig");
            return 0;
        }
        char msg[128];
        snprintf(msg, sizeof(msg), "[EGL] Khoi tao EGL %d.%d thanh cong (%dx%d)", maj, min, g_width, g_height);
        hina_log_line(msg);
    }

    if (g_surface == EGL_NO_SURFACE && g_window) {
        EGLint fmt = 0;
        if (eglGetConfigAttrib(g_display, g_config, EGL_NATIVE_VISUAL_ID, &fmt)) {
            ANativeWindow_setBuffersGeometry(g_window, 0, 0, fmt);
        }
        g_surface = eglCreateWindowSurface(g_display, g_config, g_window, NULL);
        if (g_surface == EGL_NO_SURFACE) {
            char msg[128];
            snprintf(msg, sizeof(msg), "[EGL-ERR] eglCreateWindowSurface loi: 0x%x", eglGetError());
            hina_log_line(msg);
            return 0;
        }
        hina_log_line("[EGL] Da gan SurfaceView vao EGLSurface!");
    }
    return g_surface != EGL_NO_SURFACE;
}

__attribute__((visibility("default"))) int pojavInit(void) {
    hina_log_line("[EGL] pojavInit() OK");
    return 1;
}

__attribute__((visibility("default"))) int pojavInitOpenGL(void) {
    for (int i = 0; i < 100 && !g_window; i++) usleep(50000);
    pthread_mutex_lock(&g_egl_lock);
    int ok = ensure_egl_surface_locked();
    pthread_mutex_unlock(&g_egl_lock);
    return ok;
}

__attribute__((visibility("default"))) int pojavInitContexts(void) {
    return pojavInitOpenGL();
}

__attribute__((visibility("default"))) void *pojavCreateContext(void *contextSrc) {
    if (!pojavInitOpenGL()) return NULL;
    pthread_mutex_lock(&g_egl_lock);
    const EGLint ctxAttribs[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
    EGLContext share = contextSrc ? (EGLContext)contextSrc : EGL_NO_CONTEXT;
    EGLContext ctx = eglCreateContext(g_display, g_config, share, ctxAttribs);
    pthread_mutex_unlock(&g_egl_lock);
    if (ctx == EGL_NO_CONTEXT) {
        char msg[128];
        snprintf(msg, sizeof(msg), "[EGL-ERR] eglCreateContext loi: 0x%x", eglGetError());
        hina_log_line(msg);
        return NULL;
    }
    hina_log_line("[EGL] Tao ngu canh OpenGL ES 2.0 thanh cong!");
    return (void *)ctx;
}

__attribute__((visibility("default"))) void *pojavCreateContextV2(void *contextSrc) {
    return pojavCreateContext(contextSrc);
}

__attribute__((visibility("default"))) void pojavMakeCurrent(void *window) {
    pthread_mutex_lock(&g_egl_lock);
    if (g_display == EGL_NO_DISPLAY) {
        pthread_mutex_unlock(&g_egl_lock);
        return;
    }
    if (!window) {
        eglMakeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    } else if (ensure_egl_surface_locked()) {
        EGLBoolean ok = eglMakeCurrent(g_display, g_surface, g_surface, (EGLContext)window);
        if (ok && !g_first_make_current) {
            g_first_make_current = 1;
            hina_log_line("[EGL] Da kich hoat ngu canh ve len man hinh!");
        }
    }
    pthread_mutex_unlock(&g_egl_lock);
}

__attribute__((visibility("default"))) void pojavSwapBuffers(void) {
    if (g_display != EGL_NO_DISPLAY && g_surface != EGL_NO_SURFACE) {
        if (eglSwapBuffers(g_display, g_surface)) {
            if (++g_frame_count == 1) {
                hina_log_line("[EGL] FIRST_FRAME Khung hinh dau tien cua Minecraft da ve len man hinh!");
            }
        }
    }
}

__attribute__((visibility("default"))) void pojavSwapInterval(int interval) {
    if (g_display != EGL_NO_DISPLAY) eglSwapInterval(g_display, interval);
}

__attribute__((visibility("default"))) void pojavDestroyContext(void *window) {
    if (window && g_display != EGL_NO_DISPLAY) {
        eglDestroyContext(g_display, (EGLContext)window);
    }
}

__attribute__((visibility("default"))) void pojavTerminate(void) {
    pthread_mutex_lock(&g_egl_lock);
    if (g_display != EGL_NO_DISPLAY) {
        eglMakeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_surface != EGL_NO_SURFACE) {
            eglDestroySurface(g_display, g_surface);
            g_surface = EGL_NO_SURFACE;
        }
        eglTerminate(g_display);
        g_display = EGL_NO_DISPLAY;
    }
    pthread_mutex_unlock(&g_egl_lock);
}

__attribute__((visibility("default"))) void *pojavGetCurrentContext(void) {
    EGLContext ctx = eglGetCurrentContext();
    return ctx == EGL_NO_CONTEXT ? NULL : (void *)ctx;
}

__attribute__((visibility("default"))) void pojavSetWindowHint(int hint, int value) {
    (void)hint;
    (void)value;
}

__attribute__((visibility("default"))) void pojavPumpEvents(void *callback) {
    (void)callback;
}

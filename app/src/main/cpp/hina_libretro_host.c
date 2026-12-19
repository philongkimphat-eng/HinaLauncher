#include <jni.h>
#include <dlfcn.h>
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

/* ===== Hang so & kieu ABI chuan cua libretro.h ===== */
#define RETRO_PIXEL_FORMAT_0RGB1555 0
#define RETRO_PIXEL_FORMAT_XRGB8888 1
#define RETRO_PIXEL_FORMAT_RGB565   2

#define RETRO_DEVICE_JOYPAD         1
#define RETRO_DEVICE_ID_JOYPAD_MASK 256
#define RETRO_MEMORY_SAVE_RAM       0

#define RETRO_ENVIRONMENT_GET_CAN_DUPE                  3
#define RETRO_ENVIRONMENT_SHUTDOWN                      7
#define RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL         8
#define RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY          9
#define RETRO_ENVIRONMENT_SET_PIXEL_FORMAT              10
#define RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS         11
#define RETRO_ENVIRONMENT_GET_VARIABLE                  15
#define RETRO_ENVIRONMENT_SET_VARIABLES                 16
#define RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE           17
#define RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES 24
#define RETRO_ENVIRONMENT_GET_LOG_INTERFACE             27
#define RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY     30
#define RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY            31
#define RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO            32
#define RETRO_ENVIRONMENT_SET_GEOMETRY                  37
#define RETRO_ENVIRONMENT_GET_LANGUAGE                  39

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

typedef void (*retro_log_printf_t)(int level, const char *fmt, ...);
struct retro_log_callback {
    retro_log_printf_t log;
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

/* Trang thai host */
static pthread_mutex_t g_win_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow *g_window = NULL;
static int g_buf_w = 0;
static int g_buf_h = 0;

static volatile int g_running = 0;
static volatile int g_paused = 0;
static volatile int g_pending_action = 0;
static volatile uint32_t g_pad_mask = 0;

static int g_pixel_fmt = RETRO_PIXEL_FORMAT_0RGB1555;
static double g_fps = 60.0;
static double g_sample_rate = 44100.0;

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
        case RETRO_ENVIRONMENT_GET_VARIABLE:
            return false;
        case RETRO_ENVIRONMENT_SET_VARIABLES:
            return true;
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
            if (data) *(bool *)data = false;
            return true;
        case RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES:
            if (!data) return false;
            *(uint64_t *)data = (1ULL << RETRO_DEVICE_JOYPAD);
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
    (void)index;
    if (port != 0 || device != RETRO_DEVICE_JOYPAD) return 0;
    uint32_t mask = __atomic_load_n(&g_pad_mask, __ATOMIC_ACQUIRE);
    if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t)(mask & 0xFFFFu);
    if (id < 16) return ((mask >> id) & 1u) ? 1 : 0;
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
    if (!buf) return;
    bool ok = fn_serialize(buf, sz);
    if (ok) {
        FILE *fp = fopen(g_state_path, "wb");
        if (fp) {
            fwrite(buf, 1, sz, fp);
            fclose(fp);
            notify_status("Đã lưu nhanh (Save State)!");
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
    __atomic_store_n(&g_paused, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_pending_action, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_running, 1, __ATOMIC_RELEASE);

    int rc = 0;
    void *coreDl = dlopen(corePath, RTLD_LAZY);
    if (!coreDl) {
        char err[512];
        snprintf(err, sizeof(err), "Lỗi nạp core PS1: %s", dlerror());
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
        notify_status("Không mở được ROM PS1 (thử định dạng .chd / .pbp / .cue)!");
        fn_deinit();
        rc = -3;
        goto cleanup;
    }

    if (fn_set_controller_port_device) {
        fn_set_controller_port_device(0, RETRO_DEVICE_JOYPAD);
    }

    if (fn_get_system_av_info) {
        struct retro_system_av_info av;
        memset(&av, 0, sizeof(av));
        fn_get_system_av_info(&av);
        if (av.timing.fps >= 20.0 && av.timing.fps <= 120.0) g_fps = av.timing.fps;
        if (av.timing.sample_rate >= 8000.0 && av.timing.sample_rate <= 96000.0) g_sample_rate = av.timing.sample_rate;
    }

    load_srm();
    notify_av_info();

    int64_t nextNs = now_ns();
    while (__atomic_load_n(&g_running, __ATOMIC_ACQUIRE)) {
        int act = __atomic_exchange_n(&g_pending_action, 0, __ATOMIC_ACQ_REL);
        if (act == RETRO_ACTION_SAVE_STATE) do_save_state();
        else if (act == RETRO_ACTION_LOAD_STATE) do_load_state();
        else if (act == RETRO_ACTION_RESET && fn_reset) {
            fn_reset();
            notify_status("Đã khởi động lại game!");
        } else if (act == RETRO_ACTION_SAVE_SRM) {
            save_srm();
            notify_status("Đã lưu Memory Card!");
        }

        if (__atomic_load_n(&g_paused, __ATOMIC_ACQUIRE)) {
            usleep(16000);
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
    fn_unload_game();
    fn_deinit();

cleanup:
    if (coreDl) dlclose(coreDl);
    reset_core_ptrs();
    __atomic_store_n(&g_running, 0, __ATOMIC_RELEASE);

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

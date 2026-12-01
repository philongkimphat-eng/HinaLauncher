#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <unistd.h>

#define SDL_API __attribute__((visibility("default")))

extern void hina_log_line(const char *msg);
extern int pojavInit(void);
extern int pojavInitOpenGL(void);
extern void *pojavCreateContext(void *contextSrc);
extern void pojavMakeCurrent(void *window);
extern void pojavSwapBuffers(void);
extern void pojavSwapInterval(int interval);
extern void pojavDestroyContext(void *window);
extern void pojavTerminate(void);
extern void *pojavGetCurrentContext(void);
extern void hina_get_window_size(int *pw, int *ph);
extern void hina_get_cursor_pos(double *px, double *py);
extern void *hina_get_proc_address(const char *name);
extern void hina_set_grabbing(int grabbing);
extern int hina_is_grabbing(void);
extern uint64_t hina_get_timer_value(void);

/* Khop ABI SDL_DisplayMode cua SDL3 tren arm64 */
typedef struct {
    uint32_t displayID;
    uint32_t format;
    int w;
    int h;
    float pixel_density;
    float refresh_rate;
    int refresh_rate_numerator;
    int refresh_rate_denominator;
    void *internal;
} HinaSDL_DisplayMode;

static HinaSDL_DisplayMode g_sdl_mode = {
    1u,
    0x16161804u, /* SDL_PIXELFORMAT_XRGB8888 */
    1280,
    720,
    1.0f,
    60.0f,
    60,
    1,
    NULL
};

static int g_gl_attrs[32];
static int g_swap_interval = 0;
static bool g_kbd_state[512];
static bool g_sdl_inited = false;
static void *g_sdl_window = (void *)(intptr_t)0x1;

static void refresh_display_mode(void) {
    int w = 1280, h = 720;
    hina_get_window_size(&w, &h);
    g_sdl_mode.displayID = 1u;
    g_sdl_mode.w = w > 0 ? w : 1280;
    g_sdl_mode.h = h > 0 ? h : 720;
    g_sdl_mode.pixel_density = 1.0f;
    g_sdl_mode.refresh_rate = 60.0f;
    g_sdl_mode.refresh_rate_numerator = 60;
    g_sdl_mode.refresh_rate_denominator = 1;
}

/* ===== Init / Version / Error / Hints / Memory ===== */
SDL_API int SDL_GetVersion(void) { return 3004000; }
SDL_API const char *SDL_GetRevision(void) { return "HinaSDL3-Bridge"; }
SDL_API const char *SDL_GetPlatform(void) { return "Linux"; }

SDL_API bool SDL_Init(uint32_t flags) {
    (void)flags;
    if (!g_sdl_inited) {
        g_sdl_inited = true;
        pojavInit();
        hina_log_line("[SDL3] SDL_Init thanh cong (Hina SDL3 Bridge)!");
    }
    return true;
}

SDL_API bool SDL_InitSubSystem(uint32_t flags) { return SDL_Init(flags); }
SDL_API void SDL_QuitSubSystem(uint32_t flags) { (void)flags; }
SDL_API uint32_t SDL_WasInit(uint32_t flags) { return g_sdl_inited ? (flags ? flags : 0x20u) : 0u; }

SDL_API void SDL_Quit(void) {
    g_sdl_inited = false;
    pojavTerminate();
}

SDL_API const char *SDL_GetError(void) { return ""; }
SDL_API bool SDL_SetError(const char *fmt, ...) { (void)fmt; return false; }
SDL_API bool SDL_ClearError(void) { return true; }

SDL_API bool SDL_SetHint(const char *name, const char *value) { (void)name; (void)value; return true; }
SDL_API bool SDL_SetHintWithPriority(const char *name, const char *value, int priority) {
    (void)name; (void)value; (void)priority; return true;
}
SDL_API const char *SDL_GetHint(const char *name) { (void)name; return NULL; }
SDL_API bool SDL_GetHintBoolean(const char *name, bool defval) { (void)name; return defval; }

SDL_API bool SDL_SetAppMetadata(const char *a, const char *b, const char *c) {
    (void)a; (void)b; (void)c; return true;
}
SDL_API bool SDL_SetAppMetadataProperty(const char *n, const char *v) { (void)n; (void)v; return true; }

SDL_API void *SDL_malloc(size_t size) { return malloc(size ? size : 1); }
SDL_API void *SDL_calloc(size_t nmemb, size_t size) { return calloc(nmemb ? nmemb : 1, size ? size : 1); }
SDL_API void *SDL_realloc(void *mem, size_t size) { return realloc(mem, size ? size : 1); }
SDL_API void SDL_free(void *mem) { free(mem); }

SDL_API void SDL_SetLogPriority(int cat, int prio) { (void)cat; (void)prio; }
SDL_API void SDL_SetLogPriorities(int prio) { (void)prio; }
SDL_API void SDL_SetLogOutputFunction(void *cb, void *userdata) { (void)cb; (void)userdata; }

/* ===== Properties ===== */
SDL_API uint32_t SDL_CreateProperties(void) { return 1u; }
SDL_API void SDL_DestroyProperties(uint32_t props) { (void)props; }
SDL_API bool SDL_SetPointerProperty(uint32_t p, const char *n, void *v) { (void)p; (void)n; (void)v; return true; }
SDL_API bool SDL_SetStringProperty(uint32_t p, const char *n, const char *v) { (void)p; (void)n; (void)v; return true; }
SDL_API bool SDL_SetNumberProperty(uint32_t p, const char *n, int64_t v) { (void)p; (void)n; (void)v; return true; }
SDL_API bool SDL_SetFloatProperty(uint32_t p, const char *n, float v) { (void)p; (void)n; (void)v; return true; }
SDL_API bool SDL_SetBooleanProperty(uint32_t p, const char *n, bool v) { (void)p; (void)n; (void)v; return true; }
SDL_API void *SDL_GetPointerProperty(uint32_t p, const char *n, void *d) { (void)p; (void)n; return d; }
SDL_API const char *SDL_GetStringProperty(uint32_t p, const char *n, const char *d) { (void)p; (void)n; return d; }
SDL_API int64_t SDL_GetNumberProperty(uint32_t p, const char *n, int64_t d) { (void)p; (void)n; return d; }
SDL_API float SDL_GetFloatProperty(uint32_t p, const char *n, float d) { (void)p; (void)n; return d; }
SDL_API bool SDL_GetBooleanProperty(uint32_t p, const char *n, bool d) { (void)p; (void)n; return d; }
SDL_API bool SDL_HasProperty(uint32_t p, const char *n) { (void)p; (void)n; return false; }

/* ===== Video & Displays ===== */
SDL_API int SDL_GetNumVideoDrivers(void) { return 1; }
SDL_API const char *SDL_GetVideoDriver(int idx) { (void)idx; return "hina_egl"; }
SDL_API const char *SDL_GetCurrentVideoDriver(void) { return "hina_egl"; }

SDL_API uint32_t *SDL_GetDisplays(int *count) {
    uint32_t *arr = (uint32_t *)malloc(2 * sizeof(uint32_t));
    if (arr) { arr[0] = 1u; arr[1] = 0u; }
    if (count) *count = arr ? 1 : 0;
    return arr;
}
SDL_API uint32_t SDL_GetPrimaryDisplay(void) { return 1u; }
SDL_API uint32_t SDL_GetDisplayForWindow(void *w) { (void)w; return 1u; }
SDL_API uint32_t SDL_GetDisplayForPoint(const void *pt) { (void)pt; return 1u; }
SDL_API uint32_t SDL_GetDisplayForRect(const void *rc) { (void)rc; return 1u; }
SDL_API const char *SDL_GetDisplayName(uint32_t id) { (void)id; return "Hina Android Display"; }
SDL_API uint32_t SDL_GetDisplayProperties(uint32_t id) { (void)id; return 1u; }
SDL_API float SDL_GetDisplayContentScale(uint32_t id) { (void)id; return 1.0f; }
SDL_API int SDL_GetSystemTheme(void) { return 2; /* DARK */ }

SDL_API bool SDL_GetDisplayBounds(uint32_t id, int *rect) {
    (void)id;
    refresh_display_mode();
    if (rect) { rect[0] = 0; rect[1] = 0; rect[2] = g_sdl_mode.w; rect[3] = g_sdl_mode.h; }
    return true;
}
SDL_API bool SDL_GetDisplayUsableBounds(uint32_t id, int *rect) {
    return SDL_GetDisplayBounds(id, rect);
}

SDL_API const HinaSDL_DisplayMode *SDL_GetDesktopDisplayMode(uint32_t id) {
    (void)id;
    refresh_display_mode();
    return &g_sdl_mode;
}
SDL_API const HinaSDL_DisplayMode *SDL_GetCurrentDisplayMode(uint32_t id) {
    return SDL_GetDesktopDisplayMode(id);
}
SDL_API HinaSDL_DisplayMode **SDL_GetFullscreenDisplayModes(uint32_t id, int *count) {
    (void)id;
    refresh_display_mode();
    HinaSDL_DisplayMode **arr = (HinaSDL_DisplayMode **)malloc(2 * sizeof(HinaSDL_DisplayMode *));
    if (arr) { arr[0] = &g_sdl_mode; arr[1] = NULL; }
    if (count) *count = arr ? 1 : 0;
    return arr;
}
SDL_API bool SDL_GetClosestFullscreenDisplayMode(
    uint32_t id, int w, int h, float rate, bool high_density, HinaSDL_DisplayMode *closest
) {
    (void)id; (void)w; (void)h; (void)rate; (void)high_density;
    refresh_display_mode();
    if (closest) *closest = g_sdl_mode;
    return true;
}

SDL_API bool SDL_DisableScreenSaver(void) { return true; }
SDL_API bool SDL_EnableScreenSaver(void) { return true; }
SDL_API bool SDL_ScreenSaverEnabled(void) { return false; }

/* ===== Window ===== */
SDL_API void *SDL_CreateWindow(const char *title, int w, int h, uint64_t flags) {
    (void)title; (void)w; (void)h; (void)flags;
    pojavInitOpenGL();
    refresh_display_mode();
    char msg[128];
    snprintf(msg, sizeof(msg), "[SDL3] SDL_CreateWindow (%dx%d)!", g_sdl_mode.w, g_sdl_mode.h);
    hina_log_line(msg);
    return g_sdl_window;
}
SDL_API void *SDL_CreateWindowWithProperties(uint32_t props) {
    (void)props;
    return SDL_CreateWindow("Minecraft", 0, 0, 0);
}
SDL_API void SDL_DestroyWindow(void *w) { (void)w; }
SDL_API uint32_t SDL_GetWindowID(void *w) { (void)w; return 1u; }
SDL_API void *SDL_GetWindowFromID(uint32_t id) { (void)id; return g_sdl_window; }
SDL_API uint64_t SDL_GetWindowFlags(void *w) {
    (void)w;
    return 0x0000000000000002ULL | 0x0000000000000020ULL | 0x0000000000000200ULL;
}
SDL_API bool SDL_SetWindowTitle(void *w, const char *t) { (void)w; (void)t; return true; }
SDL_API const char *SDL_GetWindowTitle(void *w) { (void)w; return "Minecraft"; }
SDL_API bool SDL_SetWindowIcon(void *w, void *surf) { (void)w; (void)surf; return true; }
SDL_API bool SDL_SetWindowPosition(void *w, int x, int y) { (void)w; (void)x; (void)y; return true; }
SDL_API bool SDL_GetWindowPosition(void *w, int *x, int *y) {
    (void)w; if (x) *x = 0; if (y) *y = 0; return true;
}
SDL_API bool SDL_SetWindowSize(void *w, int width, int height) { (void)w; (void)width; (void)height; return true; }
SDL_API bool SDL_GetWindowSize(void *w, int *width, int *height) {
    (void)w; hina_get_window_size(width, height); return true;
}
SDL_API bool SDL_GetWindowSizeInPixels(void *w, int *width, int *height) {
    (void)w; hina_get_window_size(width, height); return true;
}
SDL_API bool SDL_GetWindowSafeArea(void *w, int *rect) {
    (void)w; return SDL_GetDisplayBounds(1u, rect);
}
SDL_API bool SDL_SetWindowMinimumSize(void *w, int a, int b) { (void)w; (void)a; (void)b; return true; }
SDL_API bool SDL_SetWindowMaximumSize(void *w, int a, int b) { (void)w; (void)a; (void)b; return true; }
SDL_API bool SDL_SetWindowBordered(void *w, bool b) { (void)w; (void)b; return true; }
SDL_API bool SDL_SetWindowResizable(void *w, bool b) { (void)w; (void)b; return true; }
SDL_API bool SDL_SetWindowAlwaysOnTop(void *w, bool b) { (void)w; (void)b; return true; }
SDL_API bool SDL_ShowWindow(void *w) { (void)w; return true; }
SDL_API bool SDL_HideWindow(void *w) { (void)w; return true; }
SDL_API bool SDL_RaiseWindow(void *w) { (void)w; return true; }
SDL_API bool SDL_MaximizeWindow(void *w) { (void)w; return true; }
SDL_API bool SDL_MinimizeWindow(void *w) { (void)w; return true; }
SDL_API bool SDL_RestoreWindow(void *w) { (void)w; return true; }
SDL_API bool SDL_SetWindowFullscreen(void *w, bool fs) { (void)w; (void)fs; return true; }
SDL_API bool SDL_SetWindowFullscreenMode(void *w, const void *m) { (void)w; (void)m; return true; }
SDL_API const HinaSDL_DisplayMode *SDL_GetWindowFullscreenMode(void *w) { (void)w; return NULL; }
SDL_API bool SDL_SyncWindow(void *w) { (void)w; return true; }
SDL_API float SDL_GetWindowDisplayScale(void *w) { (void)w; return 1.0f; }
SDL_API float SDL_GetWindowPixelDensity(void *w) { (void)w; return 1.0f; }
SDL_API uint32_t SDL_GetWindowProperties(void *w) { (void)w; return 1u; }
SDL_API bool SDL_FlashWindow(void *w, int op) { (void)w; (void)op; return true; }
SDL_API bool SDL_SetWindowMouseGrab(void *w, bool g) { (void)w; (void)g; return true; }
SDL_API bool SDL_GetWindowMouseGrab(void *w) { (void)w; return false; }
SDL_API bool SDL_SetWindowKeyboardGrab(void *w, bool g) { (void)w; (void)g; return true; }
SDL_API bool SDL_GetWindowKeyboardGrab(void *w) { (void)w; return false; }
SDL_API bool SDL_SetWindowMouseRect(void *w, const void *r) { (void)w; (void)r; return true; }

/* Surface stub cho icon cua so */
SDL_API void *SDL_CreateSurface(int w, int h, uint32_t fmt) {
    (void)w; (void)h; (void)fmt; return calloc(1, 64);
}
SDL_API void *SDL_CreateSurfaceFrom(int w, int h, uint32_t fmt, void *pixels, int pitch) {
    (void)w; (void)h; (void)fmt; (void)pixels; (void)pitch; return calloc(1, 64);
}
SDL_API void SDL_DestroySurface(void *surf) { free(surf); }

/* ===== OpenGL (chuyen thang vao Hina EGL + MobileGlues) ===== */
SDL_API bool SDL_GL_LoadLibrary(const char *path) { (void)path; return true; }
SDL_API void *SDL_GL_GetProcAddress(const char *proc) { return hina_get_proc_address(proc); }
SDL_API void SDL_GL_UnloadLibrary(void) {}
SDL_API bool SDL_GL_ExtensionSupported(const char *ext) { (void)ext; return false; }
SDL_API void SDL_GL_ResetAttributes(void) { memset(g_gl_attrs, 0, sizeof(g_gl_attrs)); }
SDL_API bool SDL_GL_SetAttribute(int attr, int value) {
    if (attr >= 0 && attr < 32) g_gl_attrs[attr] = value;
    return true;
}
SDL_API bool SDL_GL_GetAttribute(int attr, int *value) {
    if (value) *value = (attr >= 0 && attr < 32) ? g_gl_attrs[attr] : 0;
    return true;
}
SDL_API void *SDL_GL_CreateContext(void *w) {
    (void)w;
    void *ctx = pojavCreateContext(NULL);
    if (ctx) {
        pojavMakeCurrent(ctx);
        hina_log_line("[SDL3] SDL_GL_CreateContext thanh cong!");
    } else {
        hina_log_line("[SDL3-ERR] SDL_GL_CreateContext that bai!");
    }
    return ctx;
}
SDL_API bool SDL_GL_MakeCurrent(void *w, void *ctx) { (void)w; pojavMakeCurrent(ctx); return true; }
SDL_API void *SDL_GL_GetCurrentWindow(void) { return g_sdl_window; }
SDL_API void *SDL_GL_GetCurrentContext(void) { return pojavGetCurrentContext(); }
SDL_API bool SDL_GL_SetSwapInterval(int interval) {
    g_swap_interval = interval;
    pojavSwapInterval(interval);
    return true;
}
SDL_API bool SDL_GL_GetSwapInterval(int *interval) {
    if (interval) *interval = g_swap_interval;
    return true;
}
SDL_API bool SDL_GL_SwapWindow(void *w) { (void)w; pojavSwapBuffers(); return true; }
SDL_API bool SDL_GL_DestroyContext(void *ctx) { pojavDestroyContext(ctx); return true; }

/* Bao khong co Vulkan de 26.3 chay bang OpenGL / MobileGlues */
SDL_API bool SDL_Vulkan_LoadLibrary(const char *path) { (void)path; return false; }
SDL_API void *SDL_Vulkan_GetVkGetInstanceProcAddr(void) { return NULL; }
SDL_API const char *const *SDL_Vulkan_GetInstanceExtensions(uint32_t *count) {
    if (count) *count = 0; return NULL;
}
SDL_API bool SDL_Vulkan_CreateSurface(void *w, void *inst, const void *alloc, void *surf) {
    (void)w; (void)inst; (void)alloc; (void)surf; return false;
}
SDL_API void SDL_Vulkan_DestroySurface(void *inst, uint64_t surf, const void *alloc) {
    (void)inst; (void)surf; (void)alloc;
}
SDL_API void SDL_Vulkan_UnloadLibrary(void) {}

/* ===== Events / Mouse / Keyboard / Clipboard / Timer ===== */
SDL_API void SDL_PumpEvents(void) {}
SDL_API bool SDL_PollEvent(void *ev) { (void)ev; return false; }
SDL_API bool SDL_WaitEvent(void *ev) { (void)ev; return false; }
SDL_API bool SDL_WaitEventTimeout(void *ev, int32_t ms) { (void)ev; (void)ms; return false; }
SDL_API int SDL_PeepEvents(void *evs, int num, int action, uint32_t minT, uint32_t maxT) {
    (void)evs; (void)num; (void)action; (void)minT; (void)maxT; return 0;
}
SDL_API bool SDL_HasEvent(uint32_t type) { (void)type; return false; }
SDL_API bool SDL_HasEvents(uint32_t a, uint32_t b) { (void)a; (void)b; return false; }
SDL_API void SDL_FlushEvent(uint32_t type) { (void)type; }
SDL_API void SDL_FlushEvents(uint32_t a, uint32_t b) { (void)a; (void)b; }
SDL_API bool SDL_PushEvent(void *ev) { (void)ev; return true; }
SDL_API void SDL_SetEventEnabled(uint32_t type, bool enabled) { (void)type; (void)enabled; }
SDL_API bool SDL_EventEnabled(uint32_t type) { (void)type; return true; }

SDL_API bool SDL_SetWindowRelativeMouseMode(void *w, bool enabled) {
    (void)w; hina_set_grabbing(enabled ? 1 : 0); return true;
}
SDL_API bool SDL_GetWindowRelativeMouseMode(void *w) { (void)w; return hina_is_grabbing() != 0; }
SDL_API void SDL_WarpMouseInWindow(void *w, float x, float y) { (void)w; (void)x; (void)y; }
SDL_API uint32_t SDL_GetMouseState(float *x, float *y) {
    double dx = 0.0, dy = 0.0;
    hina_get_cursor_pos(&dx, &dy);
    if (x) *x = (float)dx;
    if (y) *y = (float)dy;
    return 0u;
}
SDL_API uint32_t SDL_GetGlobalMouseState(float *x, float *y) { return SDL_GetMouseState(x, y); }
SDL_API uint32_t SDL_GetRelativeMouseState(float *x, float *y) {
    if (x) *x = 0.0f; if (y) *y = 0.0f; return 0u;
}

SDL_API bool SDL_ShowCursor(void) { return true; }
SDL_API bool SDL_HideCursor(void) { return true; }
SDL_API bool SDL_CursorVisible(void) { return true; }
SDL_API void *SDL_CreateCursor(const void *d, const void *m, int w, int h, int hx, int hy) {
    (void)d; (void)m; (void)w; (void)h; (void)hx; (void)hy; return (void *)(intptr_t)0x1;
}
SDL_API void *SDL_CreateColorCursor(void *s, int hx, int hy) {
    (void)s; (void)hx; (void)hy; return (void *)(intptr_t)0x1;
}
SDL_API void *SDL_CreateSystemCursor(int id) { (void)id; return (void *)(intptr_t)0x1; }
SDL_API bool SDL_SetCursor(void *c) { (void)c; return true; }
SDL_API void *SDL_GetCursor(void) { return (void *)(intptr_t)0x1; }
SDL_API void *SDL_GetDefaultCursor(void) { return (void *)(intptr_t)0x1; }
SDL_API void SDL_DestroyCursor(void *c) { (void)c; }

SDL_API void *SDL_GetKeyboardFocus(void) { return g_sdl_window; }
SDL_API const bool *SDL_GetKeyboardState(int *numkeys) {
    if (numkeys) *numkeys = 512;
    return g_kbd_state;
}
SDL_API uint16_t SDL_GetModState(void) { return 0; }
SDL_API void SDL_SetModState(uint16_t mod) { (void)mod; }
SDL_API uint32_t SDL_GetKeyFromScancode(int sc, uint16_t mod, bool ev) { (void)mod; (void)ev; return (uint32_t)sc; }
SDL_API int SDL_GetScancodeFromKey(uint32_t key, uint16_t *mod) { if (mod) *mod = 0; return (int)key; }
SDL_API const char *SDL_GetScancodeName(int sc) { (void)sc; return ""; }
SDL_API int SDL_GetScancodeFromName(const char *n) { (void)n; return 0; }
SDL_API const char *SDL_GetKeyName(uint32_t k) { (void)k; return ""; }
SDL_API uint32_t SDL_GetKeyFromName(const char *n) { (void)n; return 0u; }

SDL_API bool SDL_StartTextInput(void *w) { (void)w; return true; }
SDL_API bool SDL_StopTextInput(void *w) { (void)w; return true; }
SDL_API bool SDL_TextInputActive(void *w) { (void)w; return false; }
SDL_API bool SDL_SetTextInputArea(void *w, const void *r, int cur) { (void)w; (void)r; (void)cur; return true; }

SDL_API bool SDL_HasClipboardText(void) { return false; }
SDL_API char *SDL_GetClipboardText(void) { return strdup(""); }
SDL_API bool SDL_SetClipboardText(const char *t) { (void)t; return true; }

SDL_API uint64_t SDL_GetTicksNS(void) { return hina_get_timer_value(); }
SDL_API uint64_t SDL_GetTicks(void) { return hina_get_timer_value() / 1000000ULL; }
SDL_API uint64_t SDL_GetPerformanceCounter(void) { return hina_get_timer_value(); }
SDL_API uint64_t SDL_GetPerformanceFrequency(void) { return 1000000000ULL; }
SDL_API void SDL_Delay(uint32_t ms) { usleep((useconds_t)ms * 1000u); }
SDL_API void SDL_DelayNS(uint64_t ns) { usleep((useconds_t)(ns / 1000ULL)); }

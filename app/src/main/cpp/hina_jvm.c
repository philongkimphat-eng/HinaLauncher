#include <jni.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <pthread.h>
#include <fcntl.h>
#include <stdint.h>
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

static void log_line(const char *msg) {
    __android_log_print(ANDROID_LOG_INFO, "HinaJVM", "%s", msg);
    if (g_log_fd >= 0) {
        write(g_log_fd, msg, strlen(msg));
        write(g_log_fd, "\n", 1);
    }
}

static void *log_pump(void *arg) {
    int fd = (int)(intptr_t)arg;
    char buf[1024];
    ssize_t n;
    while ((n = read(fd, buf, sizeof(buf) - 1)) > 0) {
        buf[n] = '\0';
        __android_log_print(ANDROID_LOG_INFO, "HinaJVM", "%s", buf);
        if (g_log_fd >= 0) write(g_log_fd, buf, (size_t)n);
    }
    close(fd);
    return NULL;
}

static void preload_so(const char *dir, const char *sub) {
    char path[1024];
    snprintf(path, sizeof(path), "%s/%s", dir, sub);
    if (access(path, R_OK) != 0) return;
    if (!dlopen(path, RTLD_GLOBAL | RTLD_LAZY)) {
        char err[1024];
        snprintf(err, sizeof(err), "[JNI-WARN] %s: %s", sub, dlerror());
        log_line(err);
    }
}

JNIEXPORT jint JNICALL Java_com_hinalauncher_JvmBridge_launchJvm(
    JNIEnv *env, jclass clazz,
    jstring jJreHome, jstring jArchDir,
    jstring jJliPath, jstring jJvmPath,
    jstring jGameDir, jstring jTmpDir,
    jstring jLogPath, jobjectArray jArgs
) {
    const char *jreHome = (*env)->GetStringUTFChars(env, jJreHome, NULL);
    const char *archDir = (*env)->GetStringUTFChars(env, jArchDir, NULL);
    const char *jliPath = (*env)->GetStringUTFChars(env, jJliPath, NULL);
    const char *jvmPath = (*env)->GetStringUTFChars(env, jJvmPath, NULL);
    const char *gameDir = (*env)->GetStringUTFChars(env, jGameDir, NULL);
    const char *tmpDir  = (*env)->GetStringUTFChars(env, jTmpDir, NULL);
    const char *logPath = (*env)->GetStringUTFChars(env, jLogPath, NULL);

    g_log_fd = open(logPath, O_WRONLY | O_CREAT | O_APPEND, 0644);
    log_line("[JNI] Da vao cau noi C/NDK!");

    int pfd[2];
    if (pipe(pfd) == 0) {
        dup2(pfd[1], STDOUT_FILENO);
        dup2(pfd[1], STDERR_FILENO);
        setvbuf(stdout, NULL, _IONBF, 0);
        setvbuf(stderr, NULL, _IONBF, 0);
        pthread_t tid;
        if (pthread_create(&tid, NULL, log_pump, (void *)(intptr_t)pfd[0]) == 0) {
            pthread_detach(tid);
        }
    }

    setenv("JAVA_HOME", jreHome, 1);
    setenv("HOME", gameDir, 1);
    setenv("TMPDIR", tmpDir, 1);

    const char *oldLd = getenv("LD_LIBRARY_PATH");
    char ldBuf[4096];
    snprintf(ldBuf, sizeof(ldBuf), "%s/server:%s/client:%s/jli:%s:%s",
             archDir, archDir, archDir, archDir, oldLd ? oldLd : "");
    setenv("LD_LIBRARY_PATH", ldBuf, 1);
    chdir(gameDir);

    if (!dlopen(jvmPath, RTLD_GLOBAL | RTLD_LAZY)) {
        char err[1024];
        snprintf(err, sizeof(err), "[JNI-ERR] Khong nap duoc libjvm.so: %s", dlerror());
        log_line(err);
        return -1;
    }
    preload_so(archDir, "libverify.so");
    preload_so(archDir, "libjava.so");
    preload_so(archDir, "libnet.so");
    preload_so(archDir, "libnio.so");
    preload_so(archDir, "libzip.so");

    void *jli = dlopen(jliPath, RTLD_GLOBAL | RTLD_LAZY);
    if (!jli) {
        char err[1024];
        snprintf(err, sizeof(err), "[JNI-ERR] Khong nap duoc libjli.so: %s", dlerror());
        log_line(err);
        return -2;
    }

    JLI_Launch_func jli_launch = (JLI_Launch_func)dlsym(jli, "JLI_Launch");
    if (!jli_launch) {
        char err[1024];
        snprintf(err, sizeof(err), "[JNI-ERR] Khong tim thay ham JLI_Launch: %s", dlerror());
        log_line(err);
        return -3;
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

    log_line("[JNI] Da nap libjvm.so & libjli.so -> Dang kich hoat OpenJDK 8...");
    int rc = jli_launch(
        (int)argc, argv,
        0, NULL, 0, NULL,
        "1.8.0-hina", "1.8", "java", "java",
        JNI_FALSE, JNI_FALSE, JNI_FALSE, 0
    );

    char endMsg[128];
    snprintf(endMsg, sizeof(endMsg), "[JNI] OpenJDK ket thuc voi ma: %d", rc);
    log_line(endMsg);
    return rc;
}

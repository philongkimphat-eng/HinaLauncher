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

typedef jint (*CreateJavaVM_func)(JavaVM **pvm, void **penv, void *args);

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

static int run_via_create_jvm(void *jvmHandle, int argc, char **argv) {
    CreateJavaVM_func create_vm = (CreateJavaVM_func)dlsym(jvmHandle, "JNI_CreateJavaVM");
    if (!create_vm) {
        log_line("[JNI-ERR] Khong tim thay ham JNI_CreateJavaVM trong libjvm.so");
        return -4;
    }

    JavaVMOption *opts = (JavaVMOption *)calloc((size_t)argc + 2, sizeof(JavaVMOption));
    int nOpts = 0;
    int mainIdx = -1;
    for (int i = 1; i < argc; i++) {
        if (strcmp(argv[i], "-showversion") == 0) continue;
        if ((strcmp(argv[i], "-cp") == 0 || strcmp(argv[i], "-classpath") == 0) && i + 1 < argc) {
            size_t len = strlen(argv[i + 1]) + 24;
            char *cpOpt = (char *)malloc(len);
            snprintf(cpOpt, len, "-Djava.class.path=%s", argv[i + 1]);
            opts[nOpts++].optionString = cpOpt;
            i++;
            continue;
        }
        if (argv[i][0] == '-') {
            opts[nOpts++].optionString = argv[i];
            continue;
        }
        mainIdx = i;
        break;
    }

    if (mainIdx < 0) {
        log_line("[JNI-ERR] Khong xac dinh duoc MainClass");
        return -5;
    }

    JavaVMInitArgs vmArgs;
    memset(&vmArgs, 0, sizeof(vmArgs));
    vmArgs.version = JNI_VERSION_1_6;
    vmArgs.nOptions = nOpts;
    vmArgs.options = opts;
    vmArgs.ignoreUnrecognized = JNI_TRUE;

    JavaVM *vm = NULL;
    JNIEnv *jvmEnv = NULL;
    log_line("[JNI] Dang khoi tao may ao OpenJDK 8 qua JNI_CreateJavaVM...");
    jint rc = create_vm(&vm, (void **)&jvmEnv, &vmArgs);
    if (rc != JNI_OK || !jvmEnv) {
        char err[128];
        snprintf(err, sizeof(err), "[JNI-ERR] JNI_CreateJavaVM that bai, ma: %d", (int)rc);
        log_line(err);
        return (int)rc;
    }

    char *clsName = strdup(argv[mainIdx]);
    for (char *p = clsName; *p; p++) {
        if (*p == '.') *p = '/';
    }

    log_line("[JNI] OpenJDK 8 da bat! Dang goi ham main cua Minecraft...");
    jclass mainCls = (*jvmEnv)->FindClass(jvmEnv, clsName);
    if (!mainCls) {
        if ((*jvmEnv)->ExceptionCheck(jvmEnv)) (*jvmEnv)->ExceptionDescribe(jvmEnv);
        log_line("[JNI-ERR] Khong tim thay MainClass trong Classpath");
        (*vm)->DestroyJavaVM(vm);
        return -6;
    }

    jmethodID mid = (*jvmEnv)->GetStaticMethodID(jvmEnv, mainCls, "main", "([Ljava/lang/String;)V");
    if (!mid) {
        log_line("[JNI-ERR] Khong tim thay ham main(String[])");
        (*vm)->DestroyJavaVM(vm);
        return -7;
    }

    int appCount = argc - mainIdx - 1;
    jclass strCls = (*jvmEnv)->FindClass(jvmEnv, "java/lang/String");
    jobjectArray appArgs = (*jvmEnv)->NewObjectArray(jvmEnv, appCount, strCls, NULL);
    for (int i = 0; i < appCount; i++) {
        jstring s = (*jvmEnv)->NewStringUTF(jvmEnv, argv[mainIdx + 1 + i]);
        (*jvmEnv)->SetObjectArrayElement(jvmEnv, appArgs, i, s);
    }

    (*jvmEnv)->CallStaticVoidMethod(jvmEnv, mainCls, mid, appArgs);
    if ((*jvmEnv)->ExceptionCheck(jvmEnv)) {
        (*jvmEnv)->ExceptionDescribe(jvmEnv);
    }
    (*vm)->DestroyJavaVM(vm);
    return 0;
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

    void *jvmHandle = dlopen(jvmPath, RTLD_GLOBAL | RTLD_LAZY);
    if (!jvmHandle) {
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

    jsize argc = (*env)->GetArrayLength(env, jArgs);
    char **argv = (char **)calloc((size_t)argc + 1, sizeof(char *));
    for (jsize i = 0; i < argc; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, jArgs, i);
        const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
        argv[i] = strdup(utf);
        (*env)->ReleaseStringUTFChars(env, s, utf);
        (*env)->DeleteLocalRef(env, s);
    }

    int rc = 0;
    void *jli = (jliPath[0] != '\0') ? dlopen(jliPath, RTLD_GLOBAL | RTLD_LAZY) : NULL;
    JLI_Launch_func jli_launch = jli ? (JLI_Launch_func)dlsym(jli, "JLI_Launch") : NULL;
    if (jli_launch) {
        log_line("[JNI] Da nap libjvm.so & libjli.so -> Dang kich hoat OpenJDK 8...");
        rc = jli_launch(
            (int)argc, argv,
            0, NULL, 0, NULL,
            "1.8.0-hina", "1.8", "java", "java",
            JNI_FALSE, JNI_FALSE, JNI_FALSE, 0
        );
    } else {
        log_line("[JNI] Khong dung libjli.so -> chuyen sang JNI_CreateJavaVM...");
        rc = run_via_create_jvm(jvmHandle, (int)argc, argv);
    }

    fflush(stdout);
    fflush(stderr);
    usleep(300000);
    char endMsg[128];
    snprintf(endMsg, sizeof(endMsg), "[JNI] OpenJDK ket thuc voi ma: %d", rc);
    log_line(endMsg);
    return rc;
}

package com.hinalauncher.vn

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import org.libsdl.app.SDLActivity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class VnOnsActivity : SDLActivity() {

    private val logTag = "HinaVN"
    private var engineLib: String = "onsyuri"
    private var loadLibs: Array<String> = emptyArray()
    private var launchArgs: Array<String> = emptyArray()
    private var mainSoPath: String = "libonsyuri.so"
    private var earlyError: Boolean = false
    private var startTimeMs: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        startTimeMs = System.currentTimeMillis()
        installCrashLogger()

        val dirPath = intent?.getStringExtra(VnNativeCore.EXTRA_GAME_DIR)
        val gameDir = dirPath?.let { File(it) }
        val fontPath = intent?.getStringExtra(VnNativeCore.EXTRA_FONT_PATH)

        engineLib = intent?.getStringExtra(VnNativeCore.EXTRA_ENGINE_LIB)
            ?.takeIf { it.isNotBlank() } ?: "onsyuri"
        loadLibs = intent?.getStringArrayExtra(VnNativeCore.EXTRA_LOAD_LIBS)
            ?.takeIf { it.isNotEmpty() }
            ?: VnNativeCore.defaultLoadLibs(this, engineLib).toTypedArray()

        val candidateSo = File(applicationInfo.nativeLibraryDir, "lib$engineLib.so")
        mainSoPath = if (candidateSo.exists()) candidateSo.absolutePath else "lib$engineLib.so"

        launchArgs = if (gameDir != null && gameDir.isDirectory) {
            buildLaunchArgs(gameDir, fontPath)
        } else {
            emptyArray()
        }

        writeLaunchReport(gameDir, fontPath, candidateSo)

        if (gameDir == null || !gameDir.isDirectory) {
            earlyError = true
            appendLog("ERROR: gameDir missing or not a directory: $dirPath")
            super.onCreate(savedInstanceState)
            Toast.makeText(this, "Không tìm thấy thư mục game VN.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        appendLog("BEFORE super.onCreate()")
        super.onCreate(savedInstanceState)
        val broken = readBrokenLibrariesFlag()
        appendLog("AFTER super.onCreate() OK (mBrokenLibraries=$broken)")

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()
    }

    override fun getLibraries(): Array<String> {
        appendLog("getLibraries() -> ${loadLibs.joinToString(", ")}")
        return loadLibs
    }

    override fun loadLibraries() {
        val libs = getLibraries()
        appendLog("loadLibraries() start (count=${libs.size})")
        for (lib in libs) {
            appendLog("BEFORE loadLibrary: lib$lib.so")
            try {
                System.loadLibrary(lib)
                appendLog("AFTER loadLibrary: lib$lib.so OK")
            } catch (t: Throwable) {
                val sw = StringWriter()
                t.printStackTrace(PrintWriter(sw))
                appendLog("FAILED loadLibrary: lib$lib.so -> ${t.javaClass.name}: ${t.message}\n$sw")
                throw t
            }
        }
        appendLog("loadLibraries() DONE (all ${libs.size} libs loaded)")
    }

    override fun getMainSharedObject(): String {
        appendLog("getMainSharedObject() -> $mainSoPath")
        return mainSoPath
    }

    override fun getMainFunction(): String {
        appendLog("getMainFunction() -> SDL_main")
        return "SDL_main"
    }

    override fun getArguments(): Array<String> {
        appendLog("getArguments() -> ${launchArgs.joinToString(" ")}")
        return launchArgs
    }

    override fun onResume() {
        super.onResume()
        applyImmersive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    override fun onDestroy() {
        val exiting = isFinishing
        val elapsed = System.currentTimeMillis() - startTimeMs
        appendLog("onDestroy(isFinishing=$exiting, earlyError=$earlyError, elapsedMs=$elapsed)")
        super.onDestroy()
        if (exiting && !earlyError) {
            Process.killProcess(Process.myPid())
        }
    }

    private fun dumpExitReasons(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return "exitReasons=unsupported(sdk=${Build.VERSION.SDK_INT})"
        }
        return runCatching {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching "exitReasons=no_activity_manager"
            val reasons = am.getHistoricalProcessExitReasons(packageName, 0, 10)
            if (reasons.isEmpty()) return@runCatching "exitReasons=empty"

            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            val sb = StringBuilder()
            sb.appendLine("--- Historical Process Exit Reasons (${reasons.size}) ---")
            for (info in reasons) {
                val ts = fmt.format(Date(info.timestamp))
                val reasonName = exitReasonName(info.reason)
                val statusStr = if (
                    info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                    info.reason == ApplicationExitInfo.REASON_SIGNALED
                ) {
                    "${info.status} (${signalName(info.status)})"
                } else {
                    info.status.toString()
                }
                sb.appendLine(
                    "[$ts] proc=${info.processName} pid=${info.pid} reason=$reasonName(${info.reason}) status=$statusStr desc=${info.description}"
                )
                if (info.processName.endsWith(":vn") || info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    val traceSummary = runCatching { extractTraceHints(info) }.getOrNull()
                    if (!traceSummary.isNullOrBlank()) {
                        sb.appendLine("  traceHints:")
                        sb.appendLine(traceSummary)
                    }
                }
            }
            sb.toString().trimEnd()
        }.getOrElse { "exitReasons=error(${it.javaClass.simpleName}: ${it.message})" }
    }

    private fun exitReasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH_JAVA"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAIL"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERM_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RES"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQ"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEP_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        else -> "UNKNOWN_$reason"
    }

    private fun signalName(sig: Int): String = when (sig) {
        4 -> "SIGILL"
        6 -> "SIGABRT"
        7 -> "SIGBUS"
        8 -> "SIGFPE"
        9 -> "SIGKILL"
        11 -> "SIGSEGV"
        13 -> "SIGPIPE"
        15 -> "SIGTERM"
        31 -> "SIGSYS"
        else -> "SIG_$sig"
    }

    private fun extractTraceHints(info: ApplicationExitInfo): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        val stream = info.traceInputStream ?: return "    (traceInputStream=null)"
        val buf = ByteArray(8192)
        val out = ByteArrayOutputStream()
        val maxBytes = 256 * 1024
        stream.use { inp ->
            while (out.size() < maxBytes) {
                val left = maxBytes - out.size()
                val n = inp.read(buf, 0, minOf(buf.size, left))
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        val data = out.toByteArray()
        if (data.isEmpty()) return "    (traceBytes=0)"

        val tokens = mutableListOf<String>()
        val cur = StringBuilder()
        for (b in data) {
            val c = b.toInt() and 0xFF
            if (c in 0x20..0x7E) {
                cur.append(c.toChar())
            } else {
                if (cur.length >= 5) tokens.add(cur.toString().trim())
                cur.setLength(0)
            }
        }
        if (cur.length >= 5) tokens.add(cur.toString().trim())

        val keywords = listOf(
            "abort", "fatal", "signal", "sigsegv", "sigabrt", "sigill", "sigbus", "sigsys",
            "fault", "sdl", "onsyuri", "jni", "checkjni", "dlopen", "linker", "register",
            "pending", "exception", "error", "not found", "cannot", "failed", "missing",
            "denied", "align", "page", "lib", "class", "method", "main", "backtrace"
        )
        val filtered = tokens
            .filter { it.length >= 5 }
            .filter { s ->
                val low = s.lowercase(Locale.US)
                keywords.any { kw -> low.contains(kw) }
            }
            .distinct()
            .take(60)

        val chosen = if (filtered.isNotEmpty()) filtered else tokens.distinct().take(40)
        return buildString {
            appendLine("    (traceBytes=${data.size}, matched=${filtered.size}/${tokens.size})")
            for (s in chosen) {
                appendLine("    $s")
            }
        }.trimEnd()
    }

    private fun readBrokenLibrariesFlag(): Boolean? = runCatching {
        val field = SDLActivity::class.java.getDeclaredField("mBrokenLibraries")
        field.isAccessible = true
        if (Modifier.isStatic(field.modifiers)) field.getBoolean(null) else field.getBoolean(this)
    }.getOrNull()

    private fun buildLaunchArgs(gameDir: File, fontPath: String?): Array<String> {
        val customFile = File(gameDir, "hina_ons_args.txt")
        if (customFile.isFile && customFile.canRead()) {
            val custom = mutableListOf<String>()
            runCatching {
                customFile.forEachLine { raw ->
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEachLine
                    if (line.contains("{FONT_PATH}") && fontPath.isNullOrBlank()) return@forEachLine
                    val expanded = line
                        .replace("{GAME_DIR}", gameDir.absolutePath)
                        .replace("{FONT_PATH}", fontPath.orEmpty())
                    if (expanded.startsWith("-") && expanded.contains(' ')) {
                        val idx = expanded.indexOf(' ')
                        val flag = expanded.substring(0, idx).trim()
                        val value = expanded.substring(idx + 1).trim().trim('"')
                        if (flag.isNotEmpty()) custom.add(flag)
                        if (value.isNotEmpty()) custom.add(value)
                    } else {
                        custom.add(expanded.trim('"'))
                    }
                }
            }
            if (custom.isNotEmpty()) return custom.toTypedArray()
        }

        val args = mutableListOf("--root", gameDir.absolutePath)
        if (!fontPath.isNullOrBlank() && File(fontPath).isFile) {
            args.add("--font")
            args.add(fontPath)
        }
        val hasUtfScript = listOf("0.utf", "00.utf", "0.txt.utf", "script.utf").any {
            File(gameDir, it).isFile
        }
        if (hasUtfScript) {
            args.add("--enc:utf8")
        }
        return args.toTypedArray()
    }

    private fun logFile(): File {
        val base = getExternalFilesDir(null) ?: filesDir
        base.mkdirs()
        return File(base, "vn_last_launch.log")
    }

    private fun writeLaunchReport(gameDir: File?, fontPath: String?, candidateSo: File) {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val sb = StringBuilder()
        sb.appendLine("=== Hina VN Launch Report ($ts) ===")
        sb.appendLine("sdk=${Build.VERSION.SDK_INT} abis=${Build.SUPPORTED_ABIS.joinToString(",")}")
        sb.appendLine("pid=${Process.myPid()} engineLib=$engineLib")
        sb.appendLine("nativeLibraryDir=${applicationInfo.nativeLibraryDir}")
        val nativeDir = File(applicationInfo.nativeLibraryDir)
        val soFiles = nativeDir.listFiles()?.sortedBy { it.name.lowercase(Locale.US) }.orEmpty()
        sb.appendLine("nativeDirCount=${soFiles.size}")
        soFiles.forEach { f ->
            sb.appendLine("  .so: ${f.name} (${f.length()} B)")
        }
        sb.appendLine("candidateSo=${candidateSo.absolutePath} exists=${candidateSo.exists()}")
        sb.appendLine("mainSoPath=$mainSoPath")
        sb.appendLine("loadLibs=${loadLibs.joinToString(", ")}")
        sb.appendLine("fontPath=$fontPath fontExists=${!fontPath.isNullOrBlank() && File(fontPath).isFile}")
        sb.appendLine("launchArgs=${launchArgs.joinToString(" | ")}")
        if (gameDir != null) {
            sb.appendLine("gameDir=${gameDir.absolutePath} exists=${gameDir.exists()} isDir=${gameDir.isDirectory}")
            val children = gameDir.listFiles()?.sortedBy { it.name.lowercase(Locale.US) }.orEmpty()
            sb.appendLine("gameDirCount=${children.size}")
            children.forEach { f ->
                sb.appendLine("  - ${f.name} (${if (f.isDirectory) "DIR" else "${f.length()} B"})")
            }
        } else {
            sb.appendLine("gameDir=NULL")
        }
        sb.appendLine(dumpExitReasons())
        val text = sb.toString()
        runCatching {
            FileOutputStream(logFile(), false).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
        }
        Log.i(logTag, text)
    }

    private fun appendLog(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val msg = "[$ts] $line\n"
        Log.i(logTag, msg.trimEnd())
        runCatching {
            FileOutputStream(logFile(), true).use { out ->
                out.write(msg.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
        }
    }

    private fun installCrashLogger() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            appendLog("UNCAUGHT EXCEPTION on ${thread.name}:\n$sw")
            prev?.uncaughtException(thread, throwable)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyImmersive() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }
}

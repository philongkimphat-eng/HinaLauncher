package com.hinalauncher.vn

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import org.libsdl.app.SDLActivity
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import com.yuri.onscripter.ONScripter

class VnOnsActivity : ONScripter() {

    private val logTag = "HinaVN"
    private var engineLib: String = "onsyuri"
    private var loadLibs: Array<String> = emptyArray()
    private var launchArgs: Array<String> = emptyArray()
    private var mainSoPath: String = "libonsyuri.so"
    private var earlyError: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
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

        writeLaunchReport(gameDir)

        if (gameDir == null || !gameDir.isDirectory) {
            earlyError = true
            super.onCreate(savedInstanceState)
            Toast.makeText(this, "Không tìm thấy thư mục game VN.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        super.onCreate(savedInstanceState)
        nativeInitJavaCallbacks()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()
    }

    override fun getLibraries(): Array<String> = loadLibs

    override fun loadLibraries() {
        for (lib in getLibraries()) {
            try {
                System.loadLibrary(lib)
            } catch (t: Throwable) {
                appendLog("FAILED lib$lib.so: ${t.javaClass.name}: ${t.message}")
                throw t
            }
        }
    }

    override fun getMainSharedObject(): String = mainSoPath

    override fun getMainFunction(): String = "SDL_main"

    override fun getArguments(): Array<String> = launchArgs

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
        super.onDestroy()
        if (exiting && !earlyError) {
            Process.killProcess(Process.myPid())
        }
    }

    private fun dumpExitSummary(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "exit=unsupported"
        return runCatching {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return@runCatching "exit=no_am"
            val info = am.getHistoricalProcessExitReasons(packageName, 0, 10)
                .firstOrNull { it.processName.endsWith(":vn") }
                ?: return@runCatching "exit=none"
            val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(info.timestamp))
            val reason = when (info.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
                ApplicationExitInfo.REASON_CRASH -> "CRASH_JAVA"
                ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
                ApplicationExitInfo.REASON_ANR -> "ANR"
                else -> "REASON_${info.reason}"
            }
            "[$ts] pid=${info.pid} reason=$reason status=${info.status} desc=${info.description}"
        }.getOrElse { "exit=err(${it.message})" }
    }

    private fun dumpOwnLogcat(): String = runCatching {
        val proc = ProcessBuilder(
            "logcat", "-d", "-v", "time", "-b", "main", "-b", "crash", "-t", "1500"
        ).redirectErrorStream(true).start()
        val text = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!proc.waitFor(2, TimeUnit.SECONDS)) proc.destroyForcibly()
        } else {
            proc.waitFor()
        }
        val keep = Regex(
            "(?i)(JNI DETECTED|Abort|Fatal|SIGSEGV|SIGABRT|signal |backtrace|#[0-9]{2} pc|SDL|onsyuri|AndroidRuntime|Exception|Error|dlopen|dlsym|EGL|OpenGL|Audio|Window|Title|NoSuch|ClassNotFound|libSDL2|libonsyuri)"
        )
        val skip = Regex("I/HinaVN|BEFORE loadLibrary|AFTER loadLibrary|static native")
        val lines = text.lineSequence()
            .filter { keep.containsMatchIn(it) && !skip.containsMatchIn(it) }
            .toList()
            .takeLast(120)
        if (lines.isEmpty()) "(empty, rawLen=${text.length})" else lines.joinToString("\n")
    }.getOrElse { "(logcat error: ${it.javaClass.simpleName}: ${it.message})" }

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

    private fun writeLaunchReport(gameDir: File?) {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val report = buildString {
            appendLine("=== Hina VN Launch Report ($ts) ===")
            appendLine("sdk=${Build.VERSION.SDK_INT} debuggable=$isDebuggable pid=${Process.myPid()}")
            appendLine("args=${launchArgs.joinToString(" | ")} gameDirOk=${gameDir?.isDirectory == true}")
            appendLine("lastExit=${dumpExitSummary()}")
            appendLine("--- Logcat (own UID, main+crash) ---")
            appendLine(dumpOwnLogcat())
        }
        runCatching {
            FileOutputStream(logFile(), false).use { out ->
                out.write(report.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
        }
        Log.i(logTag, "launch report written (${report.length} chars)")
    }

    private fun appendLog(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val msg = "[$ts] $line\n"
        Log.e(logTag, msg.trimEnd())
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
            appendLog("UNCAUGHT ${thread.name}:\n$sw")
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

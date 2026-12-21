package com.hinalauncher.vn

import android.os.Bundle
import android.os.Process
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import org.libsdl.app.SDLActivity
import java.io.File

class VnOnsActivity : SDLActivity() {

    private var engineLib: String = "onsyuri"
    private var loadLibs: Array<String> = emptyArray()
    private var launchArgs: Array<String> = emptyArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        val dirPath = intent?.getStringExtra(VnNativeCore.EXTRA_GAME_DIR)
        val gameDir = dirPath?.let { File(it) }
        val fontPath = intent?.getStringExtra(VnNativeCore.EXTRA_FONT_PATH)

        engineLib = intent?.getStringExtra(VnNativeCore.EXTRA_ENGINE_LIB)
            ?.takeIf { it.isNotBlank() } ?: "onsyuri"
        loadLibs = intent?.getStringArrayExtra(VnNativeCore.EXTRA_LOAD_LIBS)
            ?.takeIf { it.isNotEmpty() }
            ?: VnNativeCore.defaultLoadLibs(this, engineLib).toTypedArray()
        launchArgs = if (gameDir != null && gameDir.isDirectory) {
            buildLaunchArgs(gameDir, fontPath)
        } else {
            emptyArray()
        }

        // SDLActivity.onCreate() gọi loadLibraries() bên trong super.onCreate(),
        // nên các biến trên phải khởi tạo xong trước dòng này.
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()

        if (gameDir == null || !gameDir.isDirectory) {
            Toast.makeText(this, "Không tìm thấy thư mục game VN.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun getLibraries(): Array<String> = loadLibs

    override fun getMainSharedObject(): String {
        val candidate = File(applicationInfo.nativeLibraryDir, "lib$engineLib.so")
        return if (candidate.exists()) {
            candidate.absolutePath
        } else {
            "lib$engineLib.so"
        }
    }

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
        // Giải phóng sạch state tĩnh C++ của libonsyuri khi đóng game (:vn tách riêng khỏi main)
        if (exiting) {
            Process.killProcess(Process.myPid())
        }
    }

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

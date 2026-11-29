package com.hinalauncher

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.system.exitProcess

internal object GameBridge {
    init {
        System.loadLibrary("pojavexec")
    }

    @JvmStatic external fun nativeSetSurface(surface: Surface?, width: Int, height: Int)
    @JvmStatic external fun nativeClearSurface()
    @JvmStatic external fun nativeSendCursorPos(x: Double, y: Double)
    @JvmStatic external fun nativeSendMouseButton(button: Int, down: Boolean)
    @JvmStatic external fun nativeSendKey(key: Int, scancode: Int, down: Boolean)
    @JvmStatic external fun nativeSendChar(codepoint: Int)
    @JvmStatic external fun nativeSendScroll(dx: Double, dy: Double)
    @JvmStatic external fun nativeIsGrabbing(): Boolean
    @JvmStatic external fun launchJvm(
        jreHome: String, archDir: String, jliPath: String, jvmPath: String,
        nativeDir: String, gl4esPath: String, openalPath: String,
        gameDir: String, tmpDir: String, logPath: String, args: Array<String>
    ): Int
}

class GameActivity : AppCompatActivity(), SurfaceHolder.Callback {

    private var started = false
    private var logOverlayVisible = true
    private var activeGameDir: File? = null
    private var activeLogFile: File? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var touchControls: TouchControlsView
    private lateinit var customButtons: CustomButtonsManager
    private lateinit var topBar: LinearLayout
    private lateinit var logOverlay: ScrollView
    private lateinit var logText: TextView
    private lateinit var toggleLogBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableImmersiveMode()

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        val surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@GameActivity)
        }
        root.addView(surfaceView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        touchControls = TouchControlsView(this).apply {
            onChatPressed = { showKeyboardDialog() }
        }
        root.addView(touchControls, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        customButtons = CustomButtonsManager(
            ctx = this,
            root = root,
            anchorView = touchControls,
            onImmersiveRestore = { enableImmersiveMode() }
        )

        logText = TextView(this).apply {
            text = "Đang khởi tạo bề mặt đồ họa Holy GL4ES + Cảm ứng đa điểm...\n"
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        logOverlay = ScrollView(this).apply {
            background = roundedBg("#B305080F", 10f, "#8038BDF8")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            addView(logText)
        }
        root.addView(logOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply { setMargins(dp(12), dp(46), dp(12), dp(12)) })

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        lateinit var hideBtn: Button
        hideBtn = makeHudBtn("ẨN NÚT", "#9914532D") {
            val shown = touchControls.toggleButtons()
            customButtons.setPlayButtonsVisible(shown)
            hideBtn.text = if (shown) "ẨN NÚT" else "HIỆN NÚT"
        }
        topBar.addView(hideBtn)
        topBar.addView(makeHudBtn("CÀI ĐẶT", "#990F4C5C") { openButtonEditor() })
        topBar.addView(makeHudBtn("F3", "#99334155") { tapKey(292) })
        toggleLogBtn = makeHudBtn("ẨN LOG", "#991E3A5F") { setLogVisible(!logOverlayVisible) }
        topBar.addView(toggleLogBtn)
        topBar.addView(makeHudBtn("THOÁT", "#B3991B1B") { shutdownGame() })

        root.addView(topBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ))

        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                customButtons.setViewportSize(v.width, v.height)
            }
        }

        setContentView(root)
    }

    private fun openButtonEditor() {
        val pausedByEditor = GameBridge.nativeIsGrabbing()
        if (pausedByEditor) {
            tapKey(256, 50L)
        }
        topBar.visibility = View.GONE
        customButtons.openEditor {
            topBar.visibility = View.VISIBLE
            enableImmersiveMode()
            if (pausedByEditor) {
                uiHandler.postDelayed({ tapKey(256, 50L) }, 60L)
            }
        }
    }

    private fun showKeyboardDialog() {
        val input = EditText(this).apply {
            hint = "Nhập chat, lệnh (/gamemode 1...) hoặc tên"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Nhập chữ / Lệnh Minecraft")
            .setView(input)
            .setPositiveButton("GỬI (ENTER)") { _, _ ->
                submitText(input.text.toString(), pressEnter = true)
            }
            .setNeutralButton("CHỈ GÕ") { _, _ ->
                submitText(input.text.toString(), pressEnter = false)
            }
            .setNegativeButton("XÓA (BKSP)") { _, _ ->
                tapKey(259, 60L)
            }
            .setOnDismissListener { enableImmersiveMode() }
            .create()

        input.setOnEditorActionListener { _, actionId, event ->
            val isSend = actionId == EditorInfo.IME_ACTION_SEND ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isSend) {
                submitText(input.text.toString(), pressEnter = true)
                dialog.dismiss()
                true
            } else {
                false
            }
        }

        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun submitText(raw: String, pressEnter: Boolean) {
        val txt = raw.replace("\r", "").replace("\n", "")
        for (ch in txt) {
            GameBridge.nativeSendChar(ch.code)
        }
        if (pressEnter) {
            val delay = if (txt.isEmpty()) 50L else (120L + (txt.length / 40) * 40L)
            uiHandler.postDelayed({ tapKey(257, 80L) }, delay)
        }
    }

    private fun tapKey(glfwKey: Int, holdMs: Long = 60L) {
        GameBridge.nativeSendKey(glfwKey, 0, true)
        uiHandler.postDelayed({ GameBridge.nativeSendKey(glfwKey, 0, false) }, holdMs)
    }

    private fun makeHudBtn(label: String, bgHex: String, onClick: () -> Unit) = Button(this).apply {
        text = label; textSize = 10f; setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = roundedBg(bgHex, 8f, "#4DFFFFFF"); backgroundTintList = null
        minWidth = 0; minimumWidth = 0
        setPadding(dp(7), 0, dp(7), 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)
        ).apply { marginStart = dp(4) }
        setOnClickListener { onClick() }
    }

    private fun setLogVisible(show: Boolean) {
        logOverlayVisible = show
        logOverlay.visibility = if (show) View.VISIBLE else View.GONE
        toggleLogBtn.text = if (show) "ẨN LOG" else "LOG"
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        touchControls.setGameSize(width, height)
        customButtons.setViewportSize(width, height)
        GameBridge.nativeSetSurface(holder.surface, width, height)
        if (!started && width > 0 && height > 0) {
            started = true
            startMinecraft(width, height)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        GameBridge.nativeClearSurface()
    }

    private fun startMinecraft(width: Int, height: Int) {
        val versionId = intent.getStringExtra("version_id") ?: "1.8.8"
        val player = intent.getStringExtra("player") ?: "Steve"
        val ramMb = intent.getIntExtra("ram_mb", 1024)
        val logFile = File(filesDir, "jvm_latest.log")
        logFile.writeText("")
        activeLogFile = logFile

        Thread { tailLogLoop(logFile) }.start()

        Thread(null, {
            fun append(s: String) = logFile.appendText("$s\n")
            try {
                val javaMajor = RuntimeManager.requiredJavaMajor(filesDir, versionId)
                val jreDir = File(filesDir, if (javaMajor >= 17) "runtimes/jre17" else "runtimes/jre8")
                val jre = RuntimeManager.findJreInfo(jreDir)
                    ?: throw IllegalStateException("Chưa có OpenJDK $javaMajor ARM64 trong bộ nhớ!")

                val lwjglJars = ensureLwjglJars()
                if (lwjglJars.isEmpty()) throw IllegalStateException("APK thiếu assets/lwjgl3/*.jar!")

                val nativeDir = File(applicationInfo.nativeLibraryDir)
                val allSos = nativeDir.listFiles { f -> f.name.endsWith(".so") } ?: emptyArray()
                val gl4es = allSos.firstOrNull { it.name.lowercase().startsWith("libgl4es") }
                    ?: throw IllegalStateException("APK thiếu libgl4es*.so!")
                val hasJnaSo = File(nativeDir, "libjnidispatch.so").exists()
                append("[GAME] Renderer: ${gl4es.name} (${if (javaMajor >= 17) "GL 3.2" else "GL 2.1"}) | JNA Android: ${if (hasJnaSo) "OK" else "MISSING"}")

                val openal = allSos.firstOrNull { it.name.lowercase().startsWith("libopenal") }

                val verDir = File(filesDir, "versions/$versionId")
                val vanillaCp = File(verDir, "classpath.txt").readLines()
                    .filter { it.isNotBlank() }
                    .filterNot { path ->
                        val n = File(path).name.lowercase()
                        (n.startsWith("lwjgl-") && !n.startsWith("lwjgl_util")) ||
                            n.startsWith("lwjgl-platform") ||
                            n.contains("-natives-")
                    }

                val cp = (lwjglJars.map { it.absolutePath } + vanillaCp).joinToString(File.pathSeparator)
                val root = JSONObject(File(verDir, "$versionId.json").readText())
                val mainClass = root.optString("mainClass", "net.minecraft.client.main.Main")
                val assetIndex = root.optJSONObject("assetIndex")?.optString("id", "legacy") ?: "legacy"

                val gameDir = GamePrep.gameDirFor(filesDir, versionId)
                activeGameDir = gameDir
                val assetsDir = File(filesDir, "assets").apply { mkdirs() }
                val tmpDir = File(cacheDir, "jvm_tmp").apply { mkdirs() }
                val uuid = UUID.nameUUIDFromBytes("OfflinePlayer:$player".toByteArray(Charsets.UTF_8)).toString()

                val isForge = versionId.contains("forge", ignoreCase = true) ||
                    mainClass.contains("launchwrapper", ignoreCase = true)
                val isFabric = versionId.contains("fabric", ignoreCase = true) ||
                    mainClass.contains("fabricmc", ignoreCase = true)

                if (isForge) {
                    ForgeInstaller.ensureSplashDisabled(gameDir)
                }

                val extraGameArgs = mutableListOf<String>()
                val mcArgsStr = root.optString("minecraftArguments", "")
                if (mcArgsStr.isNotBlank()) {
                    val tokens = mcArgsStr.trim().split(Regex("\\s+"))
                    var i = 0
                    while (i < tokens.size) {
                        val tok = tokens[i]
                        if ((tok == "--tweakClass" || tok == "--versionType") && i + 1 < tokens.size) {
                            extraGameArgs.add(tok)
                            extraGameArgs.add(tokens[i + 1])
                            i += 2
                            continue
                        }
                        i++
                    }
                }

                append("[GAME] Phiên bản: $versionId | Java $javaMajor | Main: $mainClass")
                append("[GAME] Màn hình: ${width}x${height} | RAM: ${ramMb}MB | Dir: ${gameDir.name}")
                if (isForge) {
                    append("[FORGE] Đã tắt splash screen đa luồng. Lần đầu nạp mod có thể mất 25-50 giây...")
                } else if (isFabric) {
                    append("[FABRIC] Đang khởi động Fabric Loader 1.20.1 + OpenJDK 17...")
                }

                val argsList = mutableListOf(
                    "java",
                    "-Xms256m", "-Xmx${ramMb}m",
                    "-XX:+IgnoreUnrecognizedVMOptions"
                )

                if (javaMajor >= 17) {
                    argsList.addAll(
                        listOf(
                            "-XX:+ErrorFileToStderr",
                            "-XX:+UseSerialGC",
                            "-XX:-UseCompressedOops",
                            "-XX:-UseCompressedClassPointers",
                            "-XX:-UseBlockZeroing",
                            "-XX:-UseAES", "-XX:-UseSHA", "-XX:-UseCRC32", "-XX:-UseLSE",
                            "-XX:ReservedCodeCacheSize=128m",
                            "-Dsodium.checks.issue2561=false"
                        )
                    )
                    if (isFabric) {
                        argsList.add("-DFabricMcEmu= net.minecraft.client.main.Main ")
                    }
                } else {
                    argsList.addAll(
                        listOf(
                            "-XX:-UseCompressedOops",
                            "-XX:-UseBlockZeroing",
                            "-XX:-UseAES", "-XX:-UseSHA", "-XX:-UseCRC32", "-XX:-UseLSE",
                            "-XX:ReservedCodeCacheSize=64m",
                            "-Dfml.ignoreInvalidMinecraftCertificates=true",
                            "-Dfml.ignorePatchDiscrepancies=true",
                            "-Dforge.forceNoStencil=true"
                        )
                    )
                }

                argsList.addAll(
                    listOf(
                        "-Djava.home=${jre.jreHome}",
                        "-Djava.io.tmpdir=${tmpDir.absolutePath}",
                        "-Duser.home=${gameDir.absolutePath}",
                        "-Duser.language=en",
                        "-Djava.awt.headless=true",
                        "-Djava.net.preferIPv4Stack=true",
                        "-Djava.library.path=${nativeDir.absolutePath}:${jre.archDir}",
                        "-Djna.boot.library.path=${nativeDir.absolutePath}",
                        "-Djna.boot.library.name=jnidispatch",
                        "-Djna.nosys=false",
                        "-Djna.nounpack=true",
                        "-Dminecraft.launcher.brand=PojavLauncher",
                        "-Dminecraft.launcher.version=20240922",
                        "-Dpojav.path.minecraft=${gameDir.absolutePath}",
                        "-Dpojav.path.private.account=${gameDir.absolutePath}",
                        "-Dorg.lwjgl.librarypath=${nativeDir.absolutePath}",
                        "-Dorg.lwjgl.opengl.libname=${gl4es.name}",
                        "-Dorg.lwjgl.openal.libname=${openal?.name ?: "libopenal.so"}",
                        "-Dorg.lwjgl.system.allocator=system",
                        "-Dglfwstub.windowWidth=$width",
                        "-Dglfwstub.windowHeight=$height",
                        "-Dglfwstub.initEgl=true",
                        "-cp", cp,
                        mainClass,
                        "--username", player,
                        "--version", versionId,
                        "--gameDir", gameDir.absolutePath,
                        "--assetsDir", assetsDir.absolutePath,
                        "--assetIndex", assetIndex,
                        "--uuid", uuid,
                        "--accessToken", "0",
                        "--userType", "legacy",
                        "--width", width.toString(),
                        "--height", height.toString()
                    )
                )

                if (javaMajor < 17) {
                    argsList.add("--userProperties")
                    argsList.add("{}")
                    argsList.addAll(extraGameArgs)
                } else {
                    argsList.add("--versionType")
                    argsList.add(if (isFabric) "fabric" else "release")
                }

                GameBridge.launchJvm(
                    jre.jreHome, jre.archDir, jre.jliPath, jre.jvmPath,
                    nativeDir.absolutePath, gl4es.absolutePath, openal?.absolutePath ?: "",
                    gameDir.absolutePath, tmpDir.absolutePath, logFile.absolutePath,
                    argsList.toTypedArray()
                )
            } catch (t: Throwable) {
                append("[GAME-ERR] ${t.javaClass.simpleName}: ${t.message}")
            }
        }, "HinaGameJvm", 4L * 1024L * 1024L).start()
    }

    private fun appendYsmDiagnostics() {
        val logFile = activeLogFile ?: return
        val gameDir = activeGameDir ?: return
        try {
            val latest = File(gameDir, "logs/latest.log")
            val src = if (latest.exists()) latest else logFile
            val hits = src.readLines().filter { ln ->
                val low = ln.lowercase()
                low.contains("ysm") || low.contains("yes_steve") ||
                    low.contains("yesstevemodel") || low.contains("jna") ||
                    low.contains("launcher") || low.contains("libysm")
            }.takeLast(35)
            if (hits.isNotEmpty()) {
                logFile.appendText("\n=== YSM DIAGNOSTICS ===\n${hits.joinToString("\n")}\n=== END YSM ===\n")
            }
        } catch (_: Exception) {}
    }

    private fun ensureLwjglJars(): List<File> {
        val dir = File(filesDir, "runtimes/lwjgl3").apply { mkdirs() }
        val names = assets.list("lwjgl3")?.filter { it.endsWith(".jar") }?.sorted() ?: emptyList()
        val out = mutableListOf<File>()
        for (name in names) {
            val f = File(dir, name)
            assets.open("lwjgl3/$name").use { inp ->
                FileOutputStream(f).use { fos -> inp.copyTo(fos) }
            }
            out.add(f)
        }
        return out.sortedBy { if (it.name == "lwjgl-glfw-classes.jar") 0 else 1 }
    }

    private fun tailLogLoop(logFile: File) {
        var lastLen = -1L
        var autoHidden = false
        while (!isFinishing) {
            Thread.sleep(250)
            if (!logFile.exists()) continue
            val len = logFile.length()
            if (len != lastLen) {
                lastLen = len
                val text = logFile.readLines().takeLast(140).joinToString("\n")
                val sawFrame = !autoHidden && text.contains("FIRST_FRAME")
                if (sawFrame) autoHidden = true
                runOnUiThread {
                    logText.text = text
                    logOverlay.post { logOverlay.fullScroll(ScrollView.FOCUS_DOWN) }
                    if (sawFrame) setLogVisible(false)
                }
            }
        }
    }

    override fun onPause() {
        customButtons.releaseAllPressedKeys()
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customButtons.isEditing) {
            customButtons.finishEditor()
            return
        }
        tapKey(256)
    }

    private fun shutdownGame() {
        customButtons.releaseAllPressedKeys()
        appendYsmDiagnostics()
        GameBridge.nativeClearSurface()
        finish()
        exitProcess(0)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }
}

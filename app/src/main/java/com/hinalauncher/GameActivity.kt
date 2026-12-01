package com.hinalauncher

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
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
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var touchControls: TouchControlsView
    private lateinit var customButtons: CustomButtonsManager
    private lateinit var floatingMenu: HinaFloatingMenu
    private lateinit var logOverlay: ScrollView
    private lateinit var logText: TextView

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
            text = "Đang khởi tạo...\n"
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
        ).apply { setMargins(dp(12), dp(12), dp(12), dp(12)) })

        floatingMenu = HinaFloatingMenu(
            ctx = this,
            root = root,
            onToggleButtons = {
                val shown = touchControls.toggleButtons()
                customButtons.setPlayButtonsVisible(shown)
                shown
            },
            onOpenEditor = { openButtonEditor() },
            onPressF3 = { tapKey(292) },
            onToggleLog = {
                setLogVisible(!logOverlayVisible)
                logOverlayVisible
            },
            onExitGame = { shutdownGame() }
        )
        floatingMenu.syncLogVisible(logOverlayVisible)

        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                customButtons.setViewportSize(v.width, v.height)
                floatingMenu.setViewportSize(v.width, v.height)
            }
        }

        setContentView(root)
    }

    private fun openButtonEditor() {
        val pausedByEditor = GameBridge.nativeIsGrabbing()
        if (pausedByEditor) {
            tapKey(256, 50L)
        }
        floatingMenu.setMenuVisible(false)
        customButtons.openEditor {
            floatingMenu.setMenuVisible(true)
            enableImmersiveMode()
            if (pausedByEditor) {
                uiHandler.postDelayed({ tapKey(256, 50L) }, 60L)
            }
        }
    }

    private fun showKeyboardDialog() {
        val input = EditText(this).apply {
            hint = "Nhập chữ hoặc lệnh"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Nhập chữ / Lệnh")
            .setView(input)
            .setPositiveButton("Gửi") { _, _ ->
                submitText(input.text.toString(), pressEnter = true)
            }
            .setNeutralButton("Chỉ gõ") { _, _ ->
                submitText(input.text.toString(), pressEnter = false)
            }
            .setNegativeButton("Xóa") { _, _ ->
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

    private fun setLogVisible(show: Boolean) {
        logOverlayVisible = show
        logOverlay.visibility = if (show) View.VISIBLE else View.GONE
        floatingMenu.syncLogVisible(show)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        touchControls.setGameSize(width, height)
        customButtons.setViewportSize(width, height)
        floatingMenu.setViewportSize(width, height)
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

        Thread { tailLogLoop(logFile) }.start()

        Thread(null, {
            fun append(s: String) = logFile.appendText("$s\n")
            try {
                val javaMajor = RuntimeManager.requiredJavaMajor(filesDir, versionId)
                val jreSlot = RuntimeManager.jreSlotForMajor(javaMajor)
                val jreDir = RuntimeManager.jreDirForMajor(filesDir, javaMajor)
                val jre = RuntimeManager.findJreInfo(jreDir)
                    ?: throw IllegalStateException("Chưa có OpenJDK $jreSlot ARM64 trong bộ nhớ!")

                val nativeDir = File(applicationInfo.nativeLibraryDir)
                val allSos = nativeDir.listFiles { f -> f.name.endsWith(".so") } ?: emptyArray()
                val gl4es = allSos.firstOrNull { it.name.lowercase().startsWith("libgl4es") }
                val mobileGlues = allSos.firstOrNull { it.name.lowercase().contains("mobileglues") }

                val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
                val rendererPref = prefs.getString("renderer_mode", "auto") ?: "auto"
                val preferMg = when (rendererPref) {
                    "mobileglues" -> true
                    "gl4es" -> false
                    else -> javaMajor >= 21 || GamePrep.is26Series(versionId)
                }
                val chosenGl = when {
                    preferMg && mobileGlues != null -> mobileGlues
                    gl4es != null -> gl4es
                    mobileGlues != null -> mobileGlues
                    else -> throw IllegalStateException("APK thiếu thư viện đồ họa (libgl4es / libmobileglues)!")
                }
                val usingMg = chosenGl.name.lowercase().contains("mobileglues")

                val hasJnaSo = File(nativeDir, "libjnidispatch.so").exists()
                val hasFtSo = File(nativeDir, "liblwjgl_freetype.so").exists()
                val hasSdlSo = allSos.any { it.name.equals("libSDL3.so", ignoreCase = true) }
                val glModeTag = when {
                    usingMg -> "MobileGlues GLES3 / GL 4.0"
                    javaMajor >= 17 -> "GL4ES GL 3.2"
                    else -> "GL4ES GL 2.1"
                }

                val openal = allSos.firstOrNull { it.name.lowercase().startsWith("libopenal") }

                val verDir = File(filesDir, "versions/$versionId")
                val rawCp = File(verDir, "classpath.txt").readLines().filter { it.isNotBlank() }
                val usesSdl3 = rawCp.any { File(it).name.lowercase().startsWith("lwjgl-sdl") }

                append(
                    "[GAME] Renderer: ${chosenGl.name} ($glModeTag) | " +
                        "Backend=${if (usesSdl3) "SDL3" else "GLFW"} | " +
                        "JNA=${if (hasJnaSo) "OK" else "NO"} | FT=${if (hasFtSo) "OK" else "NO"} | SDL3_SO=${if (hasSdlSo) "OK" else "NO"}"
                )

                val cp = if (usesSdl3) {
                    rawCp.filterNot { File(it).name.lowercase().contains("-natives-") }
                        .joinToString(File.pathSeparator)
                } else {
                    val lwjglJars = ensureLwjglJars()
                    if (lwjglJars.isEmpty()) throw IllegalStateException("APK thiếu assets/lwjgl3/*.jar!")
                    val vanillaCp = rawCp.filterNot { path ->
                        val n = File(path).name.lowercase()
                        val keepExtraLwjgl = n.startsWith("lwjgl_util") || n.startsWith("lwjgl-freetype")
                        (n.startsWith("lwjgl-") && !keepExtraLwjgl) ||
                            n.startsWith("lwjgl-platform") ||
                            n.contains("-natives-")
                    }
                    (lwjglJars.map { it.absolutePath } + vanillaCp).joinToString(File.pathSeparator)
                }

                val root = JSONObject(File(verDir, "$versionId.json").readText())
                val mainClass = root.optString("mainClass", "net.minecraft.client.main.Main")
                val assetIndex = root.optJSONObject("assetIndex")?.optString("id", "legacy") ?: "legacy"

                val gameDir = GamePrep.gameDirFor(filesDir, versionId)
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

                append("[GAME] Phiên bản: $versionId | Java $jreSlot (req $javaMajor) | Main: $mainClass")
                append("[GAME] Màn hình: ${width}x${height} | RAM: ${ramMb}MB | Dir: ${gameDir.name}")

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
                    if (javaMajor >= 21) {
                        argsList.add("--enable-native-access=ALL-UNNAMED")
                    }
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
                        "-Dorg.lwjgl.opengl.libname=${chosenGl.name}",
                        "-Dorg.lwjgl.sdl.libname=libpojavexec.so",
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
                    nativeDir.absolutePath, chosenGl.absolutePath, openal?.absolutePath ?: "",
                    gameDir.absolutePath, tmpDir.absolutePath, logFile.absolutePath,
                    argsList.toTypedArray()
                )
            } catch (t: Throwable) {
                append("[GAME-ERR] ${t.javaClass.simpleName}: ${t.message}")
            }
        }, "HinaGameJvm", 4L * 1024L * 1024L).start()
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

    override fun onDestroy() {
        floatingMenu.release()
        super.onDestroy()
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
        floatingMenu.release()
        GameBridge.nativeClearSurface()
        finish()
        exitProcess(0)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }
}

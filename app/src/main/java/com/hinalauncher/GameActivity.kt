package com.hinalauncher

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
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
import kotlin.math.hypot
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
    private var controlsVisible = false
    private var gameW = 1280
    private var gameH = 720

    private val uiHandler = Handler(Looper.getMainLooper())
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var moved = false
    private var miningHeld = false
    private var downInGrab = false
    private var virtX = 640.0
    private var virtY = 360.0

    private val longPressMine = Runnable {
        if (activePointerId != MotionEvent.INVALID_POINTER_ID && !moved && downInGrab) {
            miningHeld = true
            GameBridge.nativeSendMouseButton(0, true)
        }
    }

    private lateinit var logOverlay: ScrollView
    private lateinit var logText: TextView
    private lateinit var toggleLogBtn: Button
    private lateinit var controlsLayer: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableImmersiveMode()

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        val surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@GameActivity)
            setOnTouchListener { v, ev -> handleSurfaceTouch(v, ev) }
        }
        root.addView(surfaceView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        controlsLayer = buildTempControls().apply { visibility = View.GONE }
        root.addView(controlsLayer, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        logText = TextView(this).apply {
            text = "Đang khởi tạo bề mặt đồ họa GL4ES + Cảm ứng...\n"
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

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        topBar.addView(makeHudBtn("PHÍM", "#B314532D") {
            controlsVisible = !controlsVisible
            controlsLayer.visibility = if (controlsVisible) View.VISIBLE else View.GONE
        })
        topBar.addView(makeHudBtn("KB", "#B3334155") { showKeyboardDialog() })
        topBar.addView(makeHudBtn("ESC", "#B3334155") { tapKey(256) })
        toggleLogBtn = makeHudBtn("ẨN LOG", "#B31E3A5F") { setLogVisible(!logOverlayVisible) }
        topBar.addView(toggleLogBtn)
        topBar.addView(makeHudBtn("THOÁT", "#CC991B1B") { shutdownGame() })

        root.addView(topBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ))

        setContentView(root)
    }

    private fun handleSurfaceTouch(v: View, ev: MotionEvent): Boolean {
        val vw = v.width.coerceAtLeast(1)
        val vh = v.height.coerceAtLeast(1)
        fun toGameX(x: Float) = x.toDouble() * gameW / vw
        fun toGameY(y: Float) = y.toDouble() * gameH / vh

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = ev.getPointerId(0)
                downX = ev.x; downY = ev.y
                lastX = ev.x; lastY = ev.y
                downTime = SystemClock.uptimeMillis()
                moved = false; miningHeld = false
                downInGrab = GameBridge.nativeIsGrabbing()

                if (downInGrab) {
                    uiHandler.removeCallbacks(longPressMine)
                    uiHandler.postDelayed(longPressMine, 220L)
                } else {
                    GameBridge.nativeSendCursorPos(toGameX(ev.x), toGameY(ev.y))
                    GameBridge.nativeSendMouseButton(0, true)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val x = ev.getX(idx); val y = ev.getY(idx)
                val dx = x - lastX; val dy = y - lastY
                lastX = x; lastY = y

                if (downInGrab) {
                    if (!moved && hypot((x - downX).toDouble(), (y - downY).toDouble()) > dp(10)) {
                        moved = true
                        if (!miningHeld) uiHandler.removeCallbacks(longPressMine)
                    }
                    virtX += dx * 0.65
                    virtY += dy * 0.65
                    GameBridge.nativeSendCursorPos(virtX, virtY)
                } else {
                    GameBridge.nativeSendCursorPos(toGameX(x), toGameY(y))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val idx = ev.findPointerIndex(activePointerId)
                val x = if (idx >= 0) ev.getX(idx) else lastX
                val y = if (idx >= 0) ev.getY(idx) else lastY
                uiHandler.removeCallbacks(longPressMine)

                if (downInGrab) {
                    if (miningHeld) {
                        GameBridge.nativeSendMouseButton(0, false)
                    } else if (!moved && (SystemClock.uptimeMillis() - downTime) < 250L) {
                        GameBridge.nativeSendMouseButton(1, true)
                        uiHandler.postDelayed({ GameBridge.nativeSendMouseButton(1, false) }, 60L)
                    }
                } else {
                    GameBridge.nativeSendCursorPos(toGameX(x), toGameY(y))
                    GameBridge.nativeSendMouseButton(0, false)
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
                miningHeld = false
            }
        }
        return true
    }

    private fun buildTempControls(): FrameLayout {
        val box = FrameLayout(this)
        val sz = dp(46)
        val gap = dp(4)

        fun keyBtn(label: String, key: Int, mouseBtn: Int = -1) = Button(this).apply {
            text = label; textSize = 11f; setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = roundedBg("#80111827", 10f, "#99CBD5E1"); backgroundTintList = null
            setPadding(0, 0, 0, 0)
            setOnTouchListener { view, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.alpha = 0.6f
                        if (mouseBtn >= 0) GameBridge.nativeSendMouseButton(mouseBtn, true)
                        else GameBridge.nativeSendKey(key, 0, true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.alpha = 1f
                        if (mouseBtn >= 0) GameBridge.nativeSendMouseButton(mouseBtn, false)
                        else GameBridge.nativeSendKey(key, 0, false)
                    }
                }
                true
            }
        }

        val leftPad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(keyBtn("W", 87), LinearLayout.LayoutParams(sz, sz).apply { bottomMargin = gap })
        }
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(keyBtn("A", 65), LinearLayout.LayoutParams(sz, sz).apply { marginEnd = gap })
            addView(keyBtn("S", 83), LinearLayout.LayoutParams(sz, sz).apply { marginEnd = gap })
            addView(keyBtn("D", 68), LinearLayout.LayoutParams(sz, sz))
        }
        val row3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(keyBtn("NGỒI", 340), LinearLayout.LayoutParams(dp(72), dp(36)).apply { topMargin = gap })
        }
        leftPad.addView(row1); leftPad.addView(row2); leftPad.addView(row3)
        box.addView(leftPad, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ).apply { setMargins(dp(18), 0, 0, dp(18)) })

        val rightPad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(keyBtn("ĐÁNH", 0, mouseBtn = 0), LinearLayout.LayoutParams(dp(56), dp(42)).apply { marginEnd = gap })
            addView(keyBtn("ĐẶT", 0, mouseBtn = 1), LinearLayout.LayoutParams(dp(56), dp(42)))
        }
        val jumpRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(keyBtn("E", 69), LinearLayout.LayoutParams(sz, sz).apply { marginEnd = gap; topMargin = gap })
            addView(keyBtn("NHẢY", 32), LinearLayout.LayoutParams(dp(66), sz).apply { topMargin = gap })
        }
        rightPad.addView(actRow); rightPad.addView(jumpRow)
        box.addView(rightPad, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply { setMargins(0, 0, dp(18), dp(18)) })

        return box
    }

    private fun showKeyboardDialog() {
        val input = EditText(this).apply {
            hint = "Nhập chữ (tên thế giới, chat...)"
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("Gửi chữ vào Minecraft")
            .setView(input)
            .setPositiveButton("GỬI") { _, _ ->
                val txt = input.text.toString()
                for (ch in txt) GameBridge.nativeSendChar(ch.code)
                enableImmersiveMode()
            }
            .setNeutralButton("ENTER") { _, _ ->
                tapKey(257); enableImmersiveMode()
            }
            .setNegativeButton("XÓA (BKSP)") { _, _ ->
                tapKey(259); enableImmersiveMode()
            }
            .setOnDismissListener { enableImmersiveMode() }
            .show()
    }

    private fun tapKey(glfwKey: Int) {
        GameBridge.nativeSendKey(glfwKey, 0, true)
        uiHandler.postDelayed({ GameBridge.nativeSendKey(glfwKey, 0, false) }, 60L)
    }

    private fun makeHudBtn(label: String, bgHex: String, onClick: () -> Unit) = Button(this).apply {
        text = label; textSize = 11f; setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = roundedBg(bgHex, 8f, "#66FFFFFF"); backgroundTintList = null
        setPadding(dp(8), 0, dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)
        ).apply { marginStart = dp(5) }
        setOnClickListener { onClick() }
    }

    private fun setLogVisible(show: Boolean) {
        logOverlayVisible = show
        logOverlay.visibility = if (show) View.VISIBLE else View.GONE
        toggleLogBtn.text = if (show) "ẨN LOG" else "LOG"
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        gameW = width.coerceAtLeast(1)
        gameH = height.coerceAtLeast(1)
        GameBridge.nativeSetSurface(holder.surface, width, height)
        if (!started && width > 0 && height > 0) {
            started = true
            virtX = width / 2.0
            virtY = height / 2.0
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
                val jre = RuntimeManager.findJreInfo(File(filesDir, "runtimes/jre8"))
                    ?: throw IllegalStateException("Chưa có OpenJDK 8 ARM64!")

                val lwjglJars = ensureLwjglJars()
                if (lwjglJars.isEmpty()) throw IllegalStateException("APK thiếu assets/lwjgl3/*.jar!")

                val nativeDir = File(applicationInfo.nativeLibraryDir)
                val gl4es = nativeDir.listFiles { f -> f.name.startsWith("libgl4es") && f.name.endsWith(".so") }
                    ?.firstOrNull() ?: throw IllegalStateException("APK thiếu libgl4es*.so!")
                val openal = nativeDir.listFiles { f -> f.name.startsWith("libopenal") && f.name.endsWith(".so") }
                    ?.firstOrNull()

                val verDir = File(filesDir, "versions/$versionId")
                val vanillaCp = File(verDir, "classpath.txt").readLines()
                    .filter { it.isNotBlank() }
                    .filterNot { path ->
                        val n = File(path).name.lowercase()
                        (n.startsWith("lwjgl-") && !n.startsWith("lwjgl_util")) || n.startsWith("lwjgl-platform")
                    }

                val cp = (lwjglJars.map { it.absolutePath } + vanillaCp).joinToString(File.pathSeparator)
                val root = JSONObject(File(verDir, "$versionId.json").readText())
                val mainClass = root.optString("mainClass", "net.minecraft.client.main.Main")
                val assetIndex = root.optJSONObject("assetIndex")?.optString("id", "legacy") ?: "legacy"

                val gameDir = File(filesDir, "minecraft").apply { mkdirs() }
                val assetsDir = File(filesDir, "assets").apply { mkdirs() }
                val tmpDir = File(cacheDir, "jvm_tmp").apply { mkdirs() }
                val uuid = UUID.nameUUIDFromBytes("OfflinePlayer:$player".toByteArray(Charsets.UTF_8)).toString()

                append("[GAME] Màn hình: ${width}x${height} | Renderer: ${gl4es.name} | LWJGL jars: ${lwjglJars.size}")

                val args = arrayOf(
                    "java",
                    "-Xms256m", "-Xmx${ramMb}m",
                    "-XX:+IgnoreUnrecognizedVMOptions",
                    "-XX:-UseCompressedOops",
                    "-XX:-UseBlockZeroing",
                    "-XX:-UseAES", "-XX:-UseSHA", "-XX:-UseCRC32", "-XX:-UseLSE",
                    "-XX:ReservedCodeCacheSize=64m",
                    "-Djava.home=${jre.jreHome}",
                    "-Djava.io.tmpdir=${tmpDir.absolutePath}",
                    "-Duser.home=${gameDir.absolutePath}",
                    "-Duser.language=en",
                    "-Djava.awt.headless=true",
                    "-Djava.library.path=${nativeDir.absolutePath}:${jre.archDir}",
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
                    "--userProperties", "{}",
                    "--userType", "legacy",
                    "--width", width.toString(),
                    "--height", height.toString()
                )

                GameBridge.launchJvm(
                    jre.jreHome, jre.archDir, jre.jliPath, jre.jvmPath,
                    nativeDir.absolutePath, gl4es.absolutePath, openal?.absolutePath ?: "",
                    gameDir.absolutePath, tmpDir.absolutePath, logFile.absolutePath, args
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
            if (!f.exists() || f.length() == 0L) {
                assets.open("lwjgl3/$name").use { inp ->
                    FileOutputStream(f).use { fos -> inp.copyTo(fos) }
                }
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
                val text = logFile.readLines().takeLast(80).joinToString("\n")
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
    
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        tapKey(256)
    }
    private fun shutdownGame() {
        GameBridge.nativeClearSurface()
        finish()
        exitProcess(0)
    }
    
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }
}

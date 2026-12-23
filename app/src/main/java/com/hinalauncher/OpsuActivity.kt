package com.hinalauncher

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.abs

class OpsuActivity : AppCompatActivity(), SurfaceHolder.Callback {

    companion object {
        private const val REQ_IMPORT_JAR = 4201
        private const val REQ_IMPORT_OSZ = 4202
        private const val REQ_EXPORT_LOG = 4203
        private const val DEFAULT_MAIN_CLASS = "itdelatrisu.opsu.Opsu"

        private const val GLFW_KEY_ESCAPE = 256
        private const val MAIN_LOG_PREVIEW_BYTES = 64 * 1024
        private const val MAIN_LOG_CLIP_BYTES = 128 * 1024
        private const val MAIN_LOG_FILE_BYTES = 4 * 1024 * 1024
        private const val EXTRA_LOG_PREVIEW_BYTES = 24 * 1024
        private const val EXTRA_LOG_FULL_BYTES = 64 * 1024
        private const val EXTRA_LOG_FILE_BYTES = 256 * 1024
        private const val CLIPBOARD_MAX_CHARS = 180_000

        private val LWJGL2_METHOD_RENAMES = mapOf(
            // GL11
            "org/lwjgl/opengl/GL11.glGetInteger(ILjava/nio/IntBuffer;)V" to "glGetIntegerv",
            "org/lwjgl/opengl/GL11.glGetFloat(ILjava/nio/FloatBuffer;)V" to "glGetFloatv",
            "org/lwjgl/opengl/GL11.glGetDouble(ILjava/nio/DoubleBuffer;)V" to "glGetDoublev",
            "org/lwjgl/opengl/GL11.glGetBoolean(ILjava/nio/ByteBuffer;)V" to "glGetBooleanv",
            "org/lwjgl/opengl/GL11.glGetTexLevelParameter(IIILjava/nio/IntBuffer;)V" to "glGetTexLevelParameteriv",
            "org/lwjgl/opengl/GL11.glGetTexLevelParameter(IIILjava/nio/FloatBuffer;)V" to "glGetTexLevelParameterfv",
            "org/lwjgl/opengl/GL11.glGetTexParameter(IILjava/nio/IntBuffer;)V" to "glGetTexParameteriv",
            "org/lwjgl/opengl/GL11.glGetTexParameter(IILjava/nio/FloatBuffer;)V" to "glGetTexParameterfv",
            "org/lwjgl/opengl/GL11.glTexParameter(IILjava/nio/IntBuffer;)V" to "glTexParameteriv",
            "org/lwjgl/opengl/GL11.glTexParameter(IILjava/nio/FloatBuffer;)V" to "glTexParameterfv",
            "org/lwjgl/opengl/GL11.glTexEnv(IILjava/nio/IntBuffer;)V" to "glTexEnviv",
            "org/lwjgl/opengl/GL11.glTexEnv(IILjava/nio/FloatBuffer;)V" to "glTexEnvfv",
            "org/lwjgl/opengl/GL11.glTexGen(IILjava/nio/IntBuffer;)V" to "glTexGeniv",
            "org/lwjgl/opengl/GL11.glTexGen(IILjava/nio/FloatBuffer;)V" to "glTexGenfv",
            "org/lwjgl/opengl/GL11.glTexGen(IILjava/nio/DoubleBuffer;)V" to "glTexGendv",
            "org/lwjgl/opengl/GL11.glFog(ILjava/nio/IntBuffer;)V" to "glFogiv",
            "org/lwjgl/opengl/GL11.glFog(ILjava/nio/FloatBuffer;)V" to "glFogfv",
            "org/lwjgl/opengl/GL11.glLight(IILjava/nio/IntBuffer;)V" to "glLightiv",
            "org/lwjgl/opengl/GL11.glLight(IILjava/nio/FloatBuffer;)V" to "glLightfv",
            "org/lwjgl/opengl/GL11.glLightModel(ILjava/nio/IntBuffer;)V" to "glLightModeliv",
            "org/lwjgl/opengl/GL11.glLightModel(ILjava/nio/FloatBuffer;)V" to "glLightModelfv",
            "org/lwjgl/opengl/GL11.glMaterial(IILjava/nio/IntBuffer;)V" to "glMaterialiv",
            "org/lwjgl/opengl/GL11.glMaterial(IILjava/nio/FloatBuffer;)V" to "glMaterialfv",
            "org/lwjgl/opengl/GL11.glLoadMatrix(Ljava/nio/FloatBuffer;)V" to "glLoadMatrixf",
            "org/lwjgl/opengl/GL11.glLoadMatrix(Ljava/nio/DoubleBuffer;)V" to "glLoadMatrixd",
            "org/lwjgl/opengl/GL11.glMultMatrix(Ljava/nio/FloatBuffer;)V" to "glMultMatrixf",
            "org/lwjgl/opengl/GL11.glMultMatrix(Ljava/nio/DoubleBuffer;)V" to "glMultMatrixd",
            // GL15
            "org/lwjgl/opengl/GL15.glGetBufferParameter(IILjava/nio/IntBuffer;)V" to "glGetBufferParameteriv",
            // GL20
            "org/lwjgl/opengl/GL20.glGetShader(II)I" to "glGetShaderi",
            "org/lwjgl/opengl/GL20.glGetShader(IILjava/nio/IntBuffer;)V" to "glGetShaderiv",
            "org/lwjgl/opengl/GL20.glGetProgram(II)I" to "glGetProgrami",
            "org/lwjgl/opengl/GL20.glGetProgram(IILjava/nio/IntBuffer;)V" to "glGetProgramiv",
            "org/lwjgl/opengl/GL20.glUniform1(ILjava/nio/FloatBuffer;)V" to "glUniform1fv",
            "org/lwjgl/opengl/GL20.glUniform1(ILjava/nio/IntBuffer;)V" to "glUniform1iv",
            "org/lwjgl/opengl/GL20.glUniform2(ILjava/nio/FloatBuffer;)V" to "glUniform2fv",
            "org/lwjgl/opengl/GL20.glUniform2(ILjava/nio/IntBuffer;)V" to "glUniform2iv",
            "org/lwjgl/opengl/GL20.glUniform3(ILjava/nio/FloatBuffer;)V" to "glUniform3fv",
            "org/lwjgl/opengl/GL20.glUniform3(ILjava/nio/IntBuffer;)V" to "glUniform3iv",
            "org/lwjgl/opengl/GL20.glUniform4(ILjava/nio/FloatBuffer;)V" to "glUniform4fv",
            "org/lwjgl/opengl/GL20.glUniform4(ILjava/nio/IntBuffer;)V" to "glUniform4iv",
            "org/lwjgl/opengl/GL20.glUniformMatrix2(IZLjava/nio/FloatBuffer;)V" to "glUniformMatrix2fv",
            "org/lwjgl/opengl/GL20.glUniformMatrix3(IZLjava/nio/FloatBuffer;)V" to "glUniformMatrix3fv",
            "org/lwjgl/opengl/GL20.glUniformMatrix4(IZLjava/nio/FloatBuffer;)V" to "glUniformMatrix4fv",
            "org/lwjgl/opengl/GL20.glGetUniform(IILjava/nio/FloatBuffer;)V" to "glGetUniformfv",
            "org/lwjgl/opengl/GL20.glGetUniform(IILjava/nio/IntBuffer;)V" to "glGetUniformiv",
            // OpenAL AL10 (chỉ kích hoạt nếu AL10 có trong lwjgl-glfw-classes.jar)
            "org/lwjgl/openal/AL10.alGetListener(ILjava/nio/FloatBuffer;)V" to "alGetListenerfv",
            "org/lwjgl/openal/AL10.alListener(ILjava/nio/FloatBuffer;)V" to "alListenerfv",
            "org/lwjgl/openal/AL10.alGetSource(IILjava/nio/FloatBuffer;)V" to "alGetSourcefv",
            "org/lwjgl/openal/AL10.alSource(IILjava/nio/FloatBuffer;)V" to "alSourcefv"
        )

        private val GL1D_REDIRECTS = setOf(
            "org/lwjgl/opengl/GL11.glTexImage1D(IIIIIIILjava/nio/ByteBuffer;)V",
            "org/lwjgl/opengl/GL11.glBindTexture(II)V",
            "org/lwjgl/opengl/GL11.glTexParameteri(III)V",
            "org/lwjgl/opengl/GL11.glTexParameterf(IIF)V",
            "org/lwjgl/opengl/GL11.glEnable(I)V",
            "org/lwjgl/opengl/GL11.glDisable(I)V"
        )
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val d: Float get() = resources.displayMetrics.density
    private fun px(v: Int): Int = (v * d).toInt()

    private lateinit var opsuDir: File
    private lateinit var songsDir: File
    private lateinit var tmpDir: File
    private lateinit var opsuJarFile: File
    private lateinit var logFile: File

    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var menuPill: TextView
    private lateinit var statusBanner: TextView
    private lateinit var managerOverlay: LinearLayout
    private lateinit var infoText: TextView
    private lateinit var songListContainer: LinearLayout

    private var surfaceReady = false
    private var surfaceW = 1280
    private var surfaceH = 720
    private var isTwoFingerScroll = false
    private var lastTwoFingerY = 0f
    private var touchLogCount = 0
    private val jvmStarted = AtomicBoolean(false)

    private val hideStatusRunnable = Runnable {
        if (::statusBanner.isInitialized) statusBanner.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()

        opsuDir = File(filesDir, "opsu").apply { mkdirs() }
        songsDir = File(opsuDir, "Songs").apply { mkdirs() }
        tmpDir = File(cacheDir, "opsu_tmp").apply { mkdirs() }
        opsuJarFile = File(opsuDir, "opsu.jar")
        logFile = File(filesDir, "opsu_latest.log")

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        surfaceView = buildTouchSurface()
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        menuPill = TextView(this).apply {
            text = "||  MENU"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#B80F172A", 14f, "#F472B6", 1.2f)
            setPadding(px(14), px(6), px(14), px(6))
            visibility = View.GONE
            setOnClickListener { openGameMenu() }
        }
        root.addView(
            menuPill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = px(10)
                marginEnd = px(12)
            }
        )

        statusBanner = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FCE7F3"))
            background = cardBg("#D90F172A", 10f, "#F472B6", 1f)
            setPadding(px(12), px(5), px(12), px(5))
            visibility = View.GONE
        }
        root.addView(
            statusBanner,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = px(10)
            }
        )

        managerOverlay = buildManagerOverlay()
        root.addView(
            managerOverlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        setContentView(root)
        refreshManagerUi()
    }

    private fun sendCursor(x: Float, y: Float, action: String = "") {
        val vw = surfaceView.width
        val vh = surfaceView.height
        val sx = if (vw > 0) x * (surfaceW.toDouble() / vw) else x.toDouble()
        val sy = if (vh > 0) y * (surfaceH.toDouble() / vh) else y.toDouble()
        if (action.isNotEmpty() && touchLogCount < 15) {
            touchLogCount++
            val loc = IntArray(2)
            surfaceView.getLocationOnScreen(loc)
            appendLog(
                "[TOUCH] $action ev=(${"%.1f".format(Locale.US, x)},${"%.1f".format(Locale.US, y)})" +
                    " -> send=(${"%.1f".format(Locale.US, sx)},${"%.1f".format(Locale.US, sy)})" +
                    " view=${vw}x${vh} surf=${surfaceW}x${surfaceH} loc=${loc[0]},${loc[1]}"
            )
        }
        GameBridge.nativeSendCursorPos(sx, sy)
    }

    private fun sendMouse(button: Int, down: Boolean) {
        GameBridge.nativeSendMouseButton(button, down)
    }

    private fun sendKey(key: Int, down: Boolean) {
        GameBridge.nativeSendKey(key, 0, down)
    }

    private fun sendScroll(dx: Double, dy: Double) {
        GameBridge.nativeSendScroll(dx, dy)
    }

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float = 1.2f) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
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

    @SuppressLint("ClickableViewAccessibility")
    private fun buildTouchSurface(): SurfaceView {
        return SurfaceView(this).apply {
            holder.addCallback(this@OpsuActivity)
            setOnTouchListener { _, ev ->
                if (managerOverlay.visibility == View.VISIBLE) return@setOnTouchListener false

                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        isTwoFingerScroll = false
                        sendCursor(ev.x, ev.y, "DOWN")
                        sendMouse(0, true)
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        if (ev.pointerCount >= 2) {
                            isTwoFingerScroll = true
                            lastTwoFingerY = (ev.getY(0) + ev.getY(1)) * 0.5f
                            sendMouse(0, false)
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (ev.pointerCount >= 2) {
                            val midY = (ev.getY(0) + ev.getY(1)) * 0.5f
                            val delta = midY - lastTwoFingerY
                            if (abs(delta) >= 4f * d) {
                                sendScroll(0.0, (delta / (22f * d)).toDouble())
                                lastTwoFingerY = midY
                            }
                        } else if (!isTwoFingerScroll) {
                            sendCursor(ev.x, ev.y, "MOVE")
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!isTwoFingerScroll) sendMouse(0, false)
                        isTwoFingerScroll = false
                    }
                }
                true
            }
        }
    }

    private fun buildManagerOverlay(): LinearLayout {
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#E60B1120"))
            setPadding(px(20), px(14), px(20), px(14))
            isClickable = true
            isFocusable = true
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL

            addView(TextView(this@OpsuActivity).apply {
                text = "HINA opsu!"
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            addView(TextView(this@OpsuActivity).apply {
                text = "JAVA / LWJGL"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#F9A8D4"))
                background = cardBg("#1E293B", 6f, "#F472B6", 1f)
                setPadding(px(8), px(3), px(8), px(3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(10) }
            })
            addView(View(this@OpsuActivity).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
            addView(makeActionBtn("LOG", "#1E293B", "#86EFAC") {
                showLogDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = px(8) }
            })
            addView(makeActionBtn("THOÁT", "#475569", "#CBD5E1") { finish() })
        }
        overlay.addView(header)

        infoText = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#FBCFE8"))
            setPadding(0, px(6), 0, px(10))
        }
        overlay.addView(infoText)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL

            addView(makeActionBtn("CHẠY opsu!", "#DB2777", "#FBCFE8") {
                tryStartOpsu()
            })
            addView(makeActionBtn("+ NHẬP opsu.jar", "#0284C7", "#7DD3FC") {
                openFilePicker(REQ_IMPORT_JAR, allowMultiple = false)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(8) }
            })
            addView(makeActionBtn("+ NHẬP .OSZ", "#7C3AED", "#DDD6FE") {
                openFilePicker(REQ_IMPORT_OSZ, allowMultiple = true)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(8) }
            })
            addView(makeActionBtn("QUÉT LẠI", "#1E293B", "#64748B") {
                refreshManagerUi()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(8) }
            })
        }
        overlay.addView(btnRow)

        val scroll = ScrollView(this).apply {
            background = cardBg("#B30F172A", 12f, "#334155", 1.2f)
            setPadding(px(12), px(10), px(12), px(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = px(12)
            }
        }
        songListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(songListContainer)
        overlay.addView(scroll)

        overlay.addView(TextView(this).apply {
            text = "Điều khiển thuần cảm ứng: chạm và kéo để chơi, vuốt 2 ngón dọc để cuộn danh sách bài hát, bấm || MENU (hoặc phím Back) để xem/lưu log hoặc thoát."
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, px(8), 0, 0)
        })

        return overlay
    }

    private fun makeActionBtn(label: String, fillHex: String, strokeHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = cardBg(fillHex, 8f, strokeHex, 1.2f)
            setPadding(px(12), px(7), px(12), px(7))
            setOnClickListener { onClick() }
        }
    }

    private fun refreshManagerUi() {
        val jarState = if (opsuJarFile.exists()) {
            "JAR: sẵn sàng (${"%.1f".format(opsuJarFile.length() / 1048576.0)} MB)"
        } else {
            "JAR: chưa có opsu.jar"
        }
        val jreReady = RuntimeManager.findJreInfo(File(filesDir, "runtimes/jre8")) != null
        val jreBundled = try {
            assets.list("jre8")?.any { it.endsWith(".tar.xz", true) } == true
        } catch (_: Exception) {
            false
        }
        val jreState = when {
            jreReady -> "JRE8: OK"
            jreBundled -> "JRE8: sẽ tự bung từ APK"
            else -> "JRE8: chưa tìm thấy"
        }
        val songs = songsDir.listFiles()?.filter { it.isDirectory || it.extension.equals("osz", true) }
            ?.sortedBy { it.name.lowercase(Locale.US) } ?: emptyList()

        infoText.text = "$jarState  |  $jreState  |  Beatmap: ${songs.size} bài"

        songListContainer.removeAllViews()
        if (songs.isEmpty()) {
            songListContainer.addView(TextView(this).apply {
                text = "Chưa có beatmap trong:\n${songsDir.absolutePath}\n\nBấm \"+ NHẬP .OSZ\" để thêm nhạc (hoặc thả file .osz vào thư mục trên). Nhấn giữ tên bài để xóa."
                textSize = 12f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(px(8), px(18), px(8), px(18))
                gravity = Gravity.CENTER
            })
            return
        }

        for (entry in songs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg("#1E293B", 9f, "#EC4899", 1f)
                setPadding(px(12), px(8), px(12), px(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(7) }

                addView(TextView(this@OpsuActivity).apply {
                    text = entry.nameWithoutExtension.ifBlank { entry.name }
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(TextView(this@OpsuActivity).apply {
                    text = if (entry.isDirectory) "FOLDER" else "OSZ"
                    textSize = 10f
                    setTextColor(Color.parseColor("#F9A8D4"))
                })
                setOnLongClickListener {
                    AlertDialog.Builder(this@OpsuActivity)
                        .setTitle("Xóa beatmap?")
                        .setMessage("Xóa \"${entry.name}\" khỏi opsu/Songs?")
                        .setPositiveButton("Xóa") { _, _ ->
                            entry.deleteRecursively()
                            refreshManagerUi()
                        }
                        .setNegativeButton("Hủy", null)
                        .setOnDismissListener { applyImmersive() }
                        .show()
                    true
                }
            }
            songListContainer.addView(row)
        }
    }

    @Suppress("DEPRECATION")
    private fun openFilePicker(reqCode: Int, allowMultiple: Boolean) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
        }
        try {
            startActivityForResult(intent, reqCode)
        } catch (e: Exception) {
            Toast.makeText(this, "Không mở được trình chọn tệp: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun openExportLogPicker() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "hina_opsu_log_$stamp.txt"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        try {
            startActivityForResult(intent, REQ_EXPORT_LOG)
        } catch (_: Exception) {
            Thread {
                try {
                    val content = collectOpsuDiagnostics(full = true, forFile = true)
                    val dstDir = getExternalFilesDir(null) ?: filesDir
                    val outFile = File(dstDir, fileName)
                    outFile.writeText(content, Charsets.UTF_8)
                    runOnUiThread {
                        AlertDialog.Builder(this@OpsuActivity)
                            .setTitle("Đã lưu file log")
                            .setMessage("Không mở được trình chọn tệp. Đã lưu tại:\n${outFile.absolutePath}")
                            .setPositiveButton("Đóng", null)
                            .setOnDismissListener { applyImmersive() }
                            .show()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this, "Lưu log lỗi: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        applyImmersive()
        if (resultCode != RESULT_OK || data == null) return

        if (requestCode == REQ_EXPORT_LOG) {
            val uri = data.data ?: return
            Thread {
                try {
                    val content = collectOpsuDiagnostics(full = true, forFile = true)
                    val os = try {
                        contentResolver.openOutputStream(uri, "wt")
                    } catch (_: Exception) {
                        contentResolver.openOutputStream(uri)
                    } ?: throw IllegalStateException("Không mở được luồng ghi tệp")
                    os.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                        out.flush()
                    }
                    val sizeKb = "%.1f".format(Locale.US, content.toByteArray(Charsets.UTF_8).size / 1024.0)
                    runOnUiThread {
                        Toast.makeText(this, "Đã lưu file log ($sizeKb KB)!", Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        Toast.makeText(this, "Lưu log lỗi: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
            return
        }

        val uris = mutableListOf<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i)?.uri?.let { uris.add(it) }
        } ?: data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return

        infoText.text = "Đang nhập ${uris.size} tệp... vui lòng chờ"
        Thread {
            var okCount = 0
            var errMsg: String? = null
            for (uri in uris) {
                try {
                    val name = queryDisplayName(uri) ?: "item_${System.currentTimeMillis()}"
                    if (requestCode == REQ_IMPORT_JAR) {
                        copyUriToFile(uri, opsuJarFile)
                    } else {
                        extractOsz(uri, name)
                    }
                    okCount++
                } catch (e: Exception) {
                    errMsg = e.message
                }
            }
            runOnUiThread {
                val msg = if (errMsg == null) "Đã nhập $okCount tệp!" else "Nhập $okCount tệp (lỗi: $errMsg)"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                refreshManagerUi()
            }
        }.start()
    }

    private fun copyUriToFile(uri: Uri, dst: File) {
        contentResolver.openInputStream(uri)?.use { inp ->
            FileOutputStream(dst).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val r = inp.read(buf)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                }
            }
        } ?: throw IllegalStateException("Không mở được luồng dữ liệu")
    }

    private fun extractOsz(uri: Uri, rawName: String) {
        val stem = rawName.substringBeforeLast(".")
            .replace(Regex("[/\\\\:*?\"<>|]"), "_")
            .ifBlank { "beatmap_${System.currentTimeMillis()}" }
        val targetDir = File(songsDir, stem).apply { mkdirs() }
        val dirCanonical = targetDir.canonicalPath + File.separator

        contentResolver.openInputStream(uri)?.use { inp ->
            ZipInputStream(inp).use { zis ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val outFile = File(targetDir, entry.name)
                    if (!outFile.canonicalPath.startsWith(dirCanonical)) {
                        zis.closeEntry()
                        continue
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { out ->
                            while (true) {
                                val r = zis.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        } ?: throw IllegalStateException("Không đọc được file .osz")
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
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

    private fun ensureBootstrapJar(): File? {
        return try {
            val dir = File(filesDir, "runtimes").apply { mkdirs() }
            val out = File(dir, "hina_bootstrap.jar")
            assets.open("hina_bootstrap.jar").use { inp ->
                FileOutputStream(out).use { fos -> inp.copyTo(fos) }
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    private fun syncOpsuCfgResolution(cfgFile: File, w: Int, h: Int) {
        if (!cfgFile.exists() || !cfgFile.isFile) {
            appendLog("[OPSU-CFG] Chưa có .opsu.cfg để đồng bộ")
            return
        }
        try {
            val supported = listOf(
                800 to 600, 1024 to 600, 1024 to 768, 1280 to 720, 1280 to 800,
                1280 to 960, 1280 to 1024, 1366 to 768, 1440 to 900, 1600 to 900,
                1600 to 1200, 1680 to 1050, 1920 to 1080, 1920 to 1200,
                2560 to 1440, 2560 to 1600, 3840 to 2160
            )
            val (cfgW, cfgH) = supported
                .filter { it.first < w && it.second < h }
                .maxByOrNull { it.first * it.second } ?: (800 to 600)
            val fs = true

            val lines = cfgFile.readLines(Charsets.UTF_8).toMutableList()
            var foundRes = false
            var foundFs = false
            var oldRes = "(none)"
            for (i in lines.indices) {
                val t = lines[i].trim()
                if (t.startsWith("ScreenResolution", ignoreCase = true) && t.contains('=')) {
                    oldRes = t
                    lines[i] = "ScreenResolution = ${cfgW}x${cfgH}"
                    foundRes = true
                } else if (t.startsWith("Fullscreen", ignoreCase = true) && t.contains('=')) {
                    lines[i] = "Fullscreen = $fs"
                    foundFs = true
                }
            }
            if (!foundRes) lines.add("ScreenResolution = ${cfgW}x${cfgH}")
            if (!foundFs) lines.add("Fullscreen = $fs")
            cfgFile.writeText(lines.joinToString("\n") + "\n", Charsets.UTF_8)
            appendLog("[OPSU-CFG] Đã đồng bộ $oldRes -> ScreenResolution = ${cfgW}x${cfgH}, Fullscreen = $fs")
        } catch (e: Exception) {
            appendLog("[OPSU-CFG] Lỗi cập nhật .opsu.cfg: ${e.message}")
        }
    }

    private fun inspectOpsuJar(jar: File): Triple<String, Boolean, String> {
        if (!jar.exists() || !jar.canRead()) {
            throw IllegalStateException("Không đọc được opsu.jar (exists=${jar.exists()}, canRead=${jar.canRead()})")
        }
        JarFile(jar).use { jf ->
            val manifest = jf.manifest
            val mfMain = manifest?.mainAttributes?.getValue("Main-Class")?.trim()
            val mfCp = manifest?.mainAttributes?.getValue("Class-Path")?.trim()
            val mainClass = mfMain?.takeIf { it.isNotEmpty() } ?: DEFAULT_MAIN_CLASS
            val mainEntry = mainClass.replace('.', '/') + ".class"
            val hasMain = jf.getEntry(mainEntry) != null
            val hasLwjgl2Display = jf.getEntry("org/lwjgl/opengl/Display.class") != null
            val hasSlick = jf.getEntry("org/newdawn/slick/AppGameContainer.class") != null

            val allNames = jf.entries().toList().map { it.name }
            val nestedJars = allNames.filter { it.endsWith(".jar", ignoreCase = true) }
            val bundledSos = allNames.filter { it.endsWith(".so", ignoreCase = true) }
            val sample = allNames.take(10).joinToString(", ")

            val report = buildString {
                appendLine("[JAR-CHK] size=${jar.length()} | entries=${allNames.size} | hasManifest=${manifest != null}")
                appendLine("[JAR-CHK] manifestMain=${mfMain ?: "NULL"} | manifestCP=${mfCp ?: "NONE"}")
                appendLine("[JAR-CHK] entry=$mainEntry | exists=$hasMain | lwjgl2Display=$hasLwjgl2Display | slick2d=$hasSlick")
                if (nestedJars.isNotEmpty()) {
                    appendLine("[JAR-CHK] nestedJars=${nestedJars.take(8).joinToString(", ")}")
                }
                if (bundledSos.isNotEmpty()) {
                    appendLine("[JAR-CHK] bundledSo=${bundledSos.take(10).joinToString(", ")}")
                }
                append("[JAR-CHK] sample=[$sample]")
            }
            return Triple(mainClass, hasMain, report)
        }
    }

    private fun readU2(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun writeU2(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun formatShaderHit(label: String, text: String): String {
        val lines = text.replace("\r", "").lines()
        // NewCurveStyleState: in toàn bộ shader, không chỉ các dòng có 1D
        val fullDump = label.endsWith("itdelatrisu/opsu/render/CurveRenderState\$NewCurveStyleState.class")
        val matched = lines.mapIndexedNotNull { idx, line ->
            if (fullDump || line.contains("sampler1D") || line.contains("texture1D") || line.contains("GL_TEXTURE_1D")) {
                "L${idx + 1}: ${line.trim().take(140)}"
            } else {
                null
            }
        }
        val body = if (matched.isNotEmpty()) {
            (if (fullDump) matched else matched.take(8)).joinToString(" || ")
        } else {
            text.replace("\r", "").replace("\n", " | ").take(200)
        }
        return "[$label] (totalLines=${lines.size}) $body"
    }

    private fun patchGlsl1DTo2D(src: String): Pair<String, Int> {
        var hits = 0
        var out = Regex("""\bsampler1D\b""").replace(src) {
            hits++
            "sampler2D"
        }

        if (out.contains("texture1D")) {
            val sb = StringBuilder(out.length + 32)
            var i = 0
            val token = "texture1D"
            while (i < out.length) {
                val idx = out.indexOf(token, i)
                if (idx < 0) {
                    sb.append(out, i, out.length)
                    break
                }
                val prevOk = idx == 0 || !(out[idx - 1].isLetterOrDigit() || out[idx - 1] == '_')
                var openIdx = idx + token.length
                while (openIdx < out.length && out[openIdx].isWhitespace()) openIdx++
                if (!prevOk || openIdx >= out.length || out[openIdx] != '(') {
                    sb.append(out, i, idx + token.length)
                    i = idx + token.length
                    continue
                }
                var depth = 1
                var commaIdx = -1
                var comma2Idx = -1
                var closeIdx = -1
                var j = openIdx + 1
                while (j < out.length) {
                    when (out[j]) {
                        '(' -> depth++
                        ')' -> {
                            depth--
                            if (depth == 0) {
                                closeIdx = j
                                break
                            }
                        }
                        ',' -> if (depth == 1) {
                            if (commaIdx < 0) commaIdx = j
                            else if (comma2Idx < 0) comma2Idx = j
                        }
                    }
                    j++
                }
                if (commaIdx > openIdx && closeIdx > commaIdx) {
                    val arg1 = out.substring(openIdx + 1, commaIdx).trim()
                    val arg2End = if (comma2Idx > commaIdx) comma2Idx else closeIdx
                    val arg2Raw = out.substring(commaIdx + 1, arg2End).trim()
                    val (arg2, subHits) = patchGlsl1DTo2D(arg2Raw)
                    sb.append(out, i, idx)
                    if (comma2Idx > commaIdx) {
                        val arg3Raw = out.substring(comma2Idx + 1, closeIdx).trim()
                        val (arg3, subHits3) = patchGlsl1DTo2D(arg3Raw)
                        sb.append("texture2D(").append(arg1).append(", vec2(").append(arg2).append(", 0.5), ").append(arg3).append(")")
                        hits += 1 + subHits + subHits3
                    } else {
                        sb.append("texture2D(").append(arg1).append(", vec2(").append(arg2).append(", 0.5))")
                        hits += 1 + subHits
                    }
                    i = closeIdx + 1
                } else {
                    sb.append(out, i, openIdx + 1)
                    i = openIdx + 1
                }
            }
            out = sb.toString()
        }
        return out to hits
    }

    private fun patchClassLwjgl2Refs(
        bytes: ByteArray,
        lwjglClasses: Set<String>,
        entryName: String,
        enableGl1DFix: Boolean,
        shaderLogs: MutableList<String>
    ): Pair<ByteArray, IntArray> {
        val zero = intArrayOf(0, 0, 0)
        if (bytes.size < 10) return bytes to zero
        if ((bytes[0].toInt() and 0xFF) != 0xCA ||
            (bytes[1].toInt() and 0xFF) != 0xFE ||
            (bytes[2].toInt() and 0xFF) != 0xBA ||
            (bytes[3].toInt() and 0xFF) != 0xBE
        ) return bytes to zero

        val cpCount = readU2(bytes, 8)
        if (cpCount <= 1) return bytes to zero

        val tags = IntArray(cpCount)
        val offsets = IntArray(cpCount)
        val utf8 = arrayOfNulls<String>(cpCount)
        val strUtf8Idx = IntArray(cpCount)
        val classNameIdx = IntArray(cpCount)
        val refClassIdx = IntArray(cpCount)
        val refNatIdx = IntArray(cpCount)
        val natNameIdx = IntArray(cpCount)
        val natDescIdx = IntArray(cpCount)

        var pos = 10
        var i = 1
        while (i < cpCount) {
            if (pos >= bytes.size) return bytes to zero
            val tag = bytes[pos].toInt() and 0xFF
            tags[i] = tag
            offsets[i] = pos
            when (tag) {
                1 -> {
                    if (pos + 3 > bytes.size) return bytes to zero
                    val len = readU2(bytes, pos + 1)
                    if (pos + 3 + len > bytes.size) return bytes to zero
                    utf8[i] = String(bytes, pos + 3, len, Charsets.ISO_8859_1)
                    pos += 3 + len
                }
                3, 4 -> { if (pos + 5 > bytes.size) return bytes to zero; pos += 5 }
                5, 6 -> { if (pos + 9 > bytes.size) return bytes to zero; pos += 9; i++ }
                7 -> { if (pos + 3 > bytes.size) return bytes to zero; classNameIdx[i] = readU2(bytes, pos + 1); pos += 3 }
                8 -> { if (pos + 3 > bytes.size) return bytes to zero; strUtf8Idx[i] = readU2(bytes, pos + 1); pos += 3 }
                16, 19, 20 -> { if (pos + 3 > bytes.size) return bytes to zero; pos += 3 }
                9, 10, 11 -> {
                    if (pos + 5 > bytes.size) return bytes to zero
                    refClassIdx[i] = readU2(bytes, pos + 1)
                    refNatIdx[i] = readU2(bytes, pos + 3)
                    pos += 5
                }
                12 -> {
                    if (pos + 5 > bytes.size) return bytes to zero
                    natNameIdx[i] = readU2(bytes, pos + 1)
                    natDescIdx[i] = readU2(bytes, pos + 3)
                    pos += 5
                }
                15 -> { if (pos + 4 > bytes.size) return bytes to zero; pos += 4 }
                17, 18 -> { if (pos + 5 > bytes.size) return bytes to zero; pos += 5 }
                else -> return bytes to zero
            }
            i++
        }
        val cpEnd = pos

        var nextIdx = cpCount
        val extra = ByteArrayOutputStream()
        val appendedNatCache = HashMap<String, Int>()
        val appendedStrUtf8Cache = HashMap<Int, Int>()
        var trapClassIdx = -1
        var patchedBytes: ByteArray? = null
        var patchedCount = 0
        var shaderPatchedCount = 0
        var gl1dPatchedCount = 0

        for (idx in 1 until cpCount) {
            when (tags[idx]) {
                8 -> {
                    val uIdx = strUtf8Idx[idx]
                    if (uIdx <= 0 || uIdx >= cpCount) continue
                    val rawStr = utf8[uIdx] ?: continue
                    if (!rawStr.contains("sampler1D") && !rawStr.contains("texture1D")) continue
                    if (shaderLogs.size < 220) {
                        shaderLogs.add(formatShaderHit("JAR-SHADER-CLS $entryName", rawStr))
                    }
                    val (newStr, sHits) = patchGlsl1DTo2D(rawStr)
                    if (sHits <= 0 || newStr == rawStr) continue
                    var newUtf8Idx = appendedStrUtf8Cache[uIdx]
                    if (newUtf8Idx == null) {
                        val newBytes = newStr.toByteArray(Charsets.ISO_8859_1)
                        if (nextIdx + 1 > 65535 || newBytes.size > 65535) continue
                        newUtf8Idx = nextIdx++
                        extra.write(1)
                        writeU2(extra, newBytes.size)
                        extra.write(newBytes)
                        appendedStrUtf8Cache[uIdx] = newUtf8Idx
                    }
                    val buf = patchedBytes ?: bytes.copyOf().also { patchedBytes = it }
                    val entryOff = offsets[idx]
                    buf[entryOff + 1] = ((newUtf8Idx ushr 8) and 0xFF).toByte()
                    buf[entryOff + 2] = (newUtf8Idx and 0xFF).toByte()
                    shaderPatchedCount += sHits
                }
                10 -> {
                    val ci = refClassIdx[idx]
                    val ni = refNatIdx[idx]
                    if (ci <= 0 || ci >= cpCount || ni <= 0 || ni >= cpCount) continue
                    if (tags[ci] != 7 || tags[ni] != 12) continue
                    val cNameI = classNameIdx[ci]
                    val mNameI = natNameIdx[ni]
                    val mDescI = natDescIdx[ni]
                    if (cNameI <= 0 || cNameI >= cpCount || mNameI <= 0 || mNameI >= cpCount || mDescI <= 0 || mDescI >= cpCount) continue

                    val owner = utf8[cNameI] ?: continue
                    val mName = utf8[mNameI] ?: continue
                    val mDesc = utf8[mDescI] ?: continue
                    val sig = "$owner.$mName$mDesc"

                    if (mName == "glTexImage1D" || mName == "glTexSubImage1D" ||
                        mName == "glCompressedTexImage1D" || mName == "glCopyTexImage1D"
                    ) {
                        if (shaderLogs.size < 220) shaderLogs.add("[JAR-1D-CALL] $entryName -> $sig")
                    }

                    val inspectCalls = entryName == "itdelatrisu/opsu/render/Rendertarget.class" ||
                        entryName == "itdelatrisu/opsu/render/CurveRenderState.class" ||
                        entryName == "itdelatrisu/opsu/render/CurveRenderState\$NewCurveStyleState.class" ||
                        entryName == "itdelatrisu/opsu/audio/MusicController.class" ||
                        entryName == "org/newdawn/slick/openal/OpenALStreamPlayer.class"
                    if (inspectCalls && shaderLogs.size < 220) {
                        val interesting = sig.contains("Framebuffer") || sig.contains("Renderbuffer") ||
                            sig.contains("glClear") || sig.contains("glBlend") || sig.contains("glColorMask") ||
                            sig.contains("glDepth") || sig.contains("glTexImage") || sig.contains("glViewport") ||
                            sig.contains("destroyOpenAL") || sig.contains("alcMakeContextCurrent") ||
                            sig.contains("alcDestroyContext") || sig.contains("alDeleteSources") ||
                            sig.contains("alSource") || sig.contains("pauseLoop")
                        if (interesting) {
                            shaderLogs.add("[JAR-CALL] $entryName -> $sig")
                        }
                    }

                    val inspectAudioRender = entryName == "itdelatrisu/opsu/audio/MusicController.class" ||
                        entryName == "org/newdawn/slick/openal/SoundStore.class" ||
                        entryName == "org/newdawn/slick/openal/OpenALStreamPlayer.class" ||
                        entryName == "itdelatrisu/opsu/render/LegacyCurveRenderState.class"
                    if (shaderLogs.size < 220) {
                        if (sig.contains("destroyOpenAL") || sig.startsWith("org/lwjgl/openal/AL.") || sig.startsWith("org/lwjgl/openal/ALC")) {
                            shaderLogs.add("[JAR-AL-GLOBAL] $entryName -> $sig")
                        } else if (inspectAudioRender && (
                            sig.contains("openal") || sig.contains("SoundStore") || sig.contains("alGen") ||
                            sig.contains("alDelete") || sig.contains("glViewport") || sig.contains("glTexImage2D") ||
                            sig.contains("Framebuffer") || sig.contains("Renderbuffer") || sig.contains("glGenerateMipmap")
                        )) {
                            shaderLogs.add("[JAR-CALL2] $entryName -> $sig")
                        }
                    }

                    val redirectGl1D = entryName.startsWith("itdelatrisu/opsu/render/") && GL1D_REDIRECTS.contains(sig)
                    val redirectScissor = (sig == "org/lwjgl/opengl/GL11.glScissor(IIII)V")
                    val redirectRenderClear = entryName.startsWith("itdelatrisu/opsu/render/") &&
                        (sig == "org/lwjgl/opengl/GL11.glClear(I)V" || sig == "org/lwjgl/opengl/GL11.glClearColor(FFFF)V")
                    val redirectFbo = entryName.startsWith("itdelatrisu/opsu/render/") && (
                        sig == "org/lwjgl/opengl/GL11.glTexImage2D(IIIIIIIILjava/nio/ByteBuffer;)V" ||
                        sig == "org/lwjgl/opengl/EXTFramebufferObject.glRenderbufferStorageEXT(IIII)V" ||
                        sig == "org/lwjgl/opengl/EXTFramebufferObject.glFramebufferRenderbufferEXT(IIII)V" ||
                        sig == "org/lwjgl/opengl/EXTFramebufferObject.glFramebufferTexture2DEXT(IIIII)V" ||
                        sig == "org/lwjgl/opengl/GL11.glViewport(IIII)V"
                    )
                    val redirectAlDiag = (
                        sig == "org/lwjgl/openal/AL.destroy()V" ||
                        sig == "org/lwjgl/openal/ALC10.alcMakeContextCurrent(J)Z" ||
                        sig == "org/lwjgl/openal/ALC10.alcDestroyContext(J)V" ||
                        sig == "org/lwjgl/openal/ALC10.alcCloseDevice(J)Z" ||
                        sig == "org/lwjgl/openal/AL10.alGenBuffers(Ljava/nio/IntBuffer;)V"
                    )
                    if (enableGl1DFix && (redirectGl1D || redirectScissor || redirectRenderClear || redirectFbo || redirectAlDiag)) {
                        if (trapClassIdx < 0) {
                            val trapNameBytes = "com/hinalauncher/HinaOpsuTrap".toByteArray(Charsets.UTF_8)
                            if (nextIdx + 2 <= 65535) {
                                val utfIdx = nextIdx++
                                extra.write(1)
                                writeU2(extra, trapNameBytes.size)
                                extra.write(trapNameBytes)
                                val clsIdx = nextIdx++
                                extra.write(7)
                                writeU2(extra, utfIdx)
                                trapClassIdx = clsIdx
                            }
                        }
                        if (trapClassIdx > 0) {
                            val targetName = if (sig == "org/lwjgl/openal/AL.destroy()V") "alDestroyTrap" else mName
                            // Đổi tên hàm đích cần thêm NameAndType mới (giữ nguyên descriptor)
                            var renamedNatIdx = -1
                            if (targetName != mName) {
                                val natKey = "$targetName\u0000$mDescI"
                                var natIdx = appendedNatCache[natKey]
                                if (natIdx == null) {
                                    val nameBytes = targetName.toByteArray(Charsets.UTF_8)
                                    if (nextIdx + 2 > 65535) return bytes to zero
                                    val nameIdx = nextIdx++
                                    extra.write(1)
                                    writeU2(extra, nameBytes.size)
                                    extra.write(nameBytes)
                                    natIdx = nextIdx++
                                    extra.write(12)
                                    writeU2(extra, nameIdx)
                                    writeU2(extra, mDescI)
                                    appendedNatCache[natKey] = natIdx
                                }
                                renamedNatIdx = natIdx
                            }
                            val buf = patchedBytes ?: bytes.copyOf().also { patchedBytes = it }
                            val entryOff = offsets[idx]
                            buf[entryOff + 1] = ((trapClassIdx ushr 8) and 0xFF).toByte()
                            buf[entryOff + 2] = (trapClassIdx and 0xFF).toByte()
                            if (renamedNatIdx > 0) {
                                buf[entryOff + 3] = ((renamedNatIdx ushr 8) and 0xFF).toByte()
                                buf[entryOff + 4] = (renamedNatIdx and 0xFF).toByte()
                            }
                            gl1dPatchedCount++
                            if (shaderLogs.size < 220) {
                                val tag = when {
                                    redirectScissor -> "JAR-SCIS-FIX"
                                    redirectRenderClear -> "JAR-CLR-DIAG"
                                    redirectFbo -> "JAR-FBO-FIX"
                                    redirectAlDiag -> "JAR-AL-TRAP"
                                    else -> "JAR-1D-FIX"
                                }
                                shaderLogs.add("[$tag] $entryName -> HinaOpsuTrap.$targetName$mDesc")
                            }
                            continue
                        }
                    }

                    if (!lwjglClasses.contains(owner)) continue
                    val newName = LWJGL2_METHOD_RENAMES[sig] ?: continue
                    val cacheKey = "$newName\u0000$mDescI"
                    var targetNatIdx = appendedNatCache[cacheKey]
                    if (targetNatIdx == null) {
                        val nameBytes = newName.toByteArray(Charsets.UTF_8)
                        if (nextIdx + 2 > 65535 || nameBytes.size > 65535) return bytes to zero
                        val newUtf8Idx = nextIdx++
                        extra.write(1)
                        writeU2(extra, nameBytes.size)
                        extra.write(nameBytes)

                        val newNatIdx = nextIdx++
                        extra.write(12)
                        writeU2(extra, newUtf8Idx)
                        writeU2(extra, mDescI)

                        appendedNatCache[cacheKey] = newNatIdx
                        targetNatIdx = newNatIdx
                    }

                    val buf = patchedBytes ?: bytes.copyOf().also { patchedBytes = it }
                    val entryOff = offsets[idx]
                    buf[entryOff + 3] = ((targetNatIdx ushr 8) and 0xFF).toByte()
                    buf[entryOff + 4] = (targetNatIdx and 0xFF).toByte()
                    patchedCount++
                }
            }
        }

        val finalBuf = patchedBytes
        if ((patchedCount == 0 && shaderPatchedCount == 0 && gl1dPatchedCount == 0) || finalBuf == null) {
            return bytes to zero
        }

        val out = ByteArrayOutputStream(bytes.size + extra.size())
        out.write(finalBuf, 0, 8)
        writeU2(out, nextIdx)
        out.write(finalBuf, 10, cpEnd - 10)
        extra.writeTo(out)
        out.write(finalBuf, cpEnd, bytes.size - cpEnd)
        return out.toByteArray() to intArrayOf(patchedCount, shaderPatchedCount, gl1dPatchedCount)
    }

    private fun prepareRuntimeJar(
        srcJar: File,
        nativeDir: File,
        openalSo: File?,
        lwjglJars: List<File>,
        enableGl1DFix: Boolean
    ): File {
        val lwjglSo = File(nativeDir, "liblwjgl.so").takeIf { it.exists() }
        if (lwjglSo == null) {
            appendLog("[JAR-PATCH] Không thấy liblwjgl.so trong nativeDir!")
            return srcJar
        }

        val outJar = File(cacheDir, "opsu_runtime.jar")
        val stampFile = File(cacheDir, "opsu_runtime.stamp")
        val lwjglSig = lwjglJars.joinToString(",") { "${it.name}:${it.length()}" }
        val stamp = "${srcJar.length()}|${srcJar.lastModified()}|${nativeDir.absolutePath}|${lwjglSo.length()}|${openalSo?.length() ?: 0}|$lwjglSig|cpv6|gl1d=${if (enableGl1DFix) 1 else 0}"

        if (outJar.exists() && stampFile.exists() && runCatching { stampFile.readText() }.getOrNull() == stamp) {
            appendLog("[JAR-PATCH] Dùng cache opsu_runtime.jar (${outJar.length()} B)")
            return outJar
        }

        val lwjglClasses = HashSet<String>()
        for (jar in lwjglJars) {
            if (!jar.exists()) continue
            runCatching {
                ZipFile(jar).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val name = entries.nextElement().name
                        if (name.startsWith("org/lwjgl/") && name.endsWith(".class")) {
                            lwjglClasses.add(name.removeSuffix(".class"))
                        }
                    }
                }
            }
        }

        val replacements = mutableMapOf("liblwjgl.so" to lwjglSo, "liblwjgl64.so" to lwjglSo)
        if (openalSo != null && openalSo.exists()) {
            replacements["libopenal.so"] = openalSo
            replacements["libopenal64.so"] = openalSo
        }

        val shaderExts = setOf("frag", "vert", "glsl", "fs", "vs", "fsh", "vsh", "shader")
        val skipScanExts = setOf(
            "png", "jpg", "jpeg", "gif", "bmp", "ico", "webp",
            "wav", "mp3", "ogg", "flac", "ttf", "otf",
            "so", "dll", "dylib", "db", "zip", "jar", "class"
        )
        val tmpOut = File(cacheDir, "opsu_runtime.jar.tmp")
        val replacedNames = mutableListOf<String>()
        val shaderLogs = mutableListOf<String>()
        val seenEntries = HashSet<String>()
        var skippedSigs = 0
        var cpPatchedRefs = 0
        var cpPatchedClasses = 0
        var shaderPatchedHits = 0
        var shaderPatchedFiles = 0
        var gl1dPatchedCalls = 0

        ZipFile(srcJar).use { zf ->
            ZipOutputStream(FileOutputStream(tmpOut).buffered(64 * 1024)).use { zos ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!seenEntries.add(entry.name)) continue

                    val upper = entry.name.uppercase(Locale.US)
                    if (upper.startsWith("META-INF/") &&
                        (upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA") || upper.endsWith(".EC"))
                    ) {
                        skippedSigs++
                        continue
                    }

                    val baseName = entry.name.substringAfterLast('/').lowercase(Locale.US)
                    val ext = entry.name.substringAfterLast('.', "").lowercase(Locale.US)
                    val replacement = if (!entry.isDirectory) replacements[baseName] else null
                    val shouldPatchClass = !entry.isDirectory &&
                        replacement == null &&
                        entry.name.endsWith(".class") &&
                        !entry.name.startsWith("org/lwjgl/") &&
                        lwjglClasses.isNotEmpty()
                    val isShaderFile = !entry.isDirectory && replacement == null && ext in shaderExts
                    val shouldScanText = !entry.isDirectory && replacement == null && !shouldPatchClass &&
                        !isShaderFile && ext !in skipScanExts && entry.size in 1..131_072L

                    zos.putNextEntry(ZipEntry(entry.name))
                    if (!entry.isDirectory) {
                        if (replacement != null) {
                            replacement.inputStream().use { inp -> inp.copyTo(zos) }
                            replacedNames.add(entry.name)
                        } else if (shouldPatchClass) {
                            val raw = zf.getInputStream(entry).use { inp -> inp.readBytes() }
                            val (patched, stats) = patchClassLwjgl2Refs(raw, lwjglClasses, entry.name, enableGl1DFix, shaderLogs)
                            zos.write(patched)
                            if (stats[0] > 0) {
                                cpPatchedRefs += stats[0]
                                cpPatchedClasses++
                            }
                            if (stats[1] > 0) {
                                shaderPatchedHits += stats[1]
                                shaderPatchedFiles++
                            }
                            gl1dPatchedCalls += stats[2]
                        } else if (isShaderFile) {
                            val raw = zf.getInputStream(entry).use { inp -> inp.readBytes() }
                            val src = String(raw, Charsets.UTF_8)
                            if (src.contains("sampler1D") || src.contains("texture1D") || src.contains("GL_TEXTURE_1D")) {
                                if (shaderLogs.size < 220) shaderLogs.add(formatShaderHit("JAR-SHADER-FILE ${entry.name}", src))
                                val (patchedSrc, sHits) = patchGlsl1DTo2D(src)
                                if (sHits > 0 && patchedSrc != src) {
                                    zos.write(patchedSrc.toByteArray(Charsets.UTF_8))
                                    shaderPatchedHits += sHits
                                    shaderPatchedFiles++
                                } else {
                                    zos.write(raw)
                                }
                            } else {
                                zos.write(raw)
                            }
                        } else if (shouldScanText) {
                            val raw = zf.getInputStream(entry).use { inp -> inp.readBytes() }
                            val src = String(raw, Charsets.UTF_8)
                            if (src.contains("sampler1D") || src.contains("texture1D") || src.contains("GL_TEXTURE_1D")) {
                                if (shaderLogs.size < 220) shaderLogs.add(formatShaderHit("JAR-TEXT-HIT ${entry.name}", src))
                            }
                            zos.write(raw)
                        } else {
                            zf.getInputStream(entry).use { inp -> inp.copyTo(zos) }
                        }
                    }
                    zos.closeEntry()
                }
            }
        }

        if (replacedNames.isEmpty() && cpPatchedRefs == 0 && shaderPatchedHits == 0 && gl1dPatchedCalls == 0) {
            tmpOut.delete()
            appendLog("[JAR-PATCH] Không thấy liblwjgl*.so/libopenal*.so, lời gọi LWJGL2 hay shader 1D cần đổi")
            return srcJar
        }

        if (outJar.exists()) outJar.delete()
        if (!tmpOut.renameTo(outJar)) {
            tmpOut.copyTo(outJar, overwrite = true)
            tmpOut.delete()
        }
        stampFile.writeText(stamp)
        appendLog("[JAR-PATCH] Đã thay ${replacedNames.size} file native (bỏ $skippedSigs sig): ${replacedNames.joinToString(", ")}")
        appendLog("[JAR-PATCH] CP-LWJGL2 (classes trong lwjgl3=${lwjglClasses.size}): đã chuyển $cpPatchedRefs lời gọi trong $cpPatchedClasses class")
        appendLog("[JAR-PATCH] SHADER-1D: đã vá $shaderPatchedHits chỗ trong $shaderPatchedFiles tệp/class | GL1D-FIX: chuyển hướng $gl1dPatchedCalls lời gọi")
        shaderLogs.forEach { appendLog(it) }
        return outJar
    }

    private fun appendLog(line: String) {
        try {
            logFile.appendText("$line\n")
        } catch (_: Exception) {
        }
    }

    private fun tryStartOpsu() {
        if (!opsuJarFile.exists() || opsuJarFile.length() == 0L) {
            Toast.makeText(this, "Hãy nhập tệp opsu.jar trước!", Toast.LENGTH_LONG).show()
            return
        }
        if (!surfaceReady) {
            showStatus("Đang chờ bề mặt đồ họa...")
            return
        }
        if (!jvmStarted.compareAndSet(false, true)) {
            showStatus("opsu! đang chạy trong tiến trình này rồi.")
            return
        }

        val w = surfaceW
        val h = surfaceH
        touchLogCount = 0
        managerOverlay.visibility = View.GONE
        menuPill.visibility = View.VISIBLE
        showStatus("Đang khởi chạy opsu!...", autoHide = false)

        try {
            logFile.writeText("")
            File(opsuDir, ".opsu.log").delete()
            File(opsuDir, "hina_trap.log").delete()
            tmpDir.listFiles()?.forEach { it.deleteRecursively() }
            File(opsuDir, "Natives").listFiles()
                ?.filter { it.isFile && it.name.endsWith(".so", ignoreCase = true) }
                ?.forEach { it.delete() }
        } catch (_: Exception) {
        }

        Thread(null, {
            try {
                appendLog("[OPSU] Khởi chạy opsu! (${w}x$h)")
                syncOpsuCfgResolution(File(opsuDir, ".opsu.cfg"), w, h)

                val jre = RuntimeManager.ensureJre8(
                    assets = assets,
                    filesDir = filesDir,
                    onStatus = { msg ->
                        appendLog("[JRE8] $msg")
                        runOnUiThread { showStatus(msg, autoHide = false) }
                    },
                    onProgress = {}
                )
                appendLog("[OPSU] JRE home=${jre.jreHome} | arch=${jre.archDir} | jli=${jre.jliPath} | jvm=${jre.jvmPath}")

                val nativeDir = File(applicationInfo.nativeLibraryDir)
                val allSos = nativeDir.listFiles { f -> f.isFile && f.name.endsWith(".so") }
                    ?.sortedBy { it.name.lowercase(Locale.US) } ?: emptyList()
                val gl4esSo = allSos.firstOrNull { it.name.lowercase(Locale.US).startsWith("libgl4es") }
                val mobileGluesSo = allSos.firstOrNull { it.name.lowercase(Locale.US).contains("mobileglues") }
                val chosenGl = gl4esSo ?: mobileGluesSo
                    ?: throw IllegalStateException("APK thiếu thư viện đồ họa (libgl4es / libmobileglues)!")
                val openalSo = allSos.firstOrNull { it.name.lowercase(Locale.US).startsWith("libopenal") }
                val sqliteSo = allSos.firstOrNull { it.name.equals("libsqlitejdbc.so", ignoreCase = true) }
                    ?: File(jre.archDir, "libsqlitejdbc.so").takeIf { it.exists() }

                val ftInNative = listOf("libfreetype.so", "liblwjgl_freetype.so")
                    .map { File(nativeDir, it) }
                    .firstOrNull { it.exists() }
                val ftInJre = File(jre.archDir, "libfreetype.so").takeIf { it.exists() }
                val freetypePropValue = ftInNative?.name ?: ftInJre?.absolutePath

                val lwjglJars = ensureLwjglJars()
                if (lwjglJars.isEmpty()) {
                    throw IllegalStateException("APK thiếu assets/lwjgl3/*.jar!")
                }

                val (mainClass, hasMain, jarReport) = inspectOpsuJar(opsuJarFile)
                appendLog(jarReport)
                if (!hasMain) {
                    throw IllegalStateException("opsu.jar không chứa $mainClass (xem [JAR-CHK] trong LOG)")
                }

                val bootstrapJar = ensureBootstrapJar()
                val runtimeJar = prepareRuntimeJar(opsuJarFile, nativeDir, openalSo, lwjglJars, bootstrapJar != null)
                val trapLogFile = File(opsuDir, "hina_trap.log")
                val cp = (listOfNotNull(bootstrapJar?.absolutePath) +
                    lwjglJars.map { it.absolutePath } +
                    listOf(runtimeJar.absolutePath))
                    .distinct()
                    .joinToString(File.pathSeparator)

                appendLog("[OPSU] APK native .so (${allSos.size}): ${allSos.joinToString { it.name }}")
                appendLog("[OPSU] Renderer: ${chosenGl.name} | OpenAL: ${openalSo?.name ?: "NO"} | FT: ${freetypePropValue ?: "NO"} | SQLite: ${sqliteSo?.absolutePath ?: "NO"}")
                appendLog("[OPSU] Main: $mainClass | LWJGL jars (${lwjglJars.size}): ${lwjglJars.joinToString { "${it.name}(${it.length()}B)" }}")
                appendLog("[OPSU] CP: $cp")

                val argsList = mutableListOf(
                    "java",
                    "-Xms256m",
                    "-Xmx1024m",
                    "-XX:+IgnoreUnrecognizedVMOptions",
                    "-XX:-UseCompressedOops",
                    "-XX:-UseBlockZeroing",
                    "-XX:-UseAES",
                    "-XX:-UseSHA",
                    "-XX:-UseCRC32",
                    "-XX:-UseLSE",
                    "-XX:ReservedCodeCacheSize=64m",
                    "-Djava.home=${jre.jreHome}",
                    "-Djava.io.tmpdir=${tmpDir.absolutePath}",
                    "-Duser.dir=${opsuDir.absolutePath}",
                    "-Duser.home=${opsuDir.absolutePath}",
                    "-Duser.language=en",
                    "-Djava.awt.headless=true",
                    "-Djava.net.preferIPv4Stack=true",
                    "-Djava.library.path=${nativeDir.absolutePath}:${jre.archDir}",
                    "-Djna.boot.library.path=${nativeDir.absolutePath}",
                    "-Djna.boot.library.name=jnidispatch",
                    "-Djna.nosys=false",
                    "-Djna.nounpack=true",
                    "-Dorg.lwjgl.librarypath=${nativeDir.absolutePath}",
                    "-Dorg.lwjgl.system.SharedLibraryExtractPath=${tmpDir.absolutePath}",
                    "-Dorg.lwjgl.opengl.libname=${chosenGl.name}",
                    "-Dorg.lwjgl.sdl.libname=libpojavexec.so",
                    "-Dorg.lwjgl.openal.libname=${openalSo?.name ?: "libopenal.so"}",
                    "-Dorg.lwjgl.system.allocator=system",
                    "-Dorg.lwjgl.util.Debug=true",
                    "-Dorg.lwjgl.util.DebugLoader=true",
                    "-Dglfwstub.windowWidth=$w",
                    "-Dglfwstub.windowHeight=$h",
                    "-Dglfwstub.initEgl=true"
                )
                if (freetypePropValue != null) {
                    argsList.add("-Dorg.lwjgl.freetype.libname=$freetypePropValue")
                }
                sqliteSo?.parentFile?.absolutePath?.let { dir ->
                    argsList.add("-Dorg.sqlite.lib.path=$dir")
                    argsList.add("-Dorg.sqlite.lib.name=${sqliteSo.name}")
                }
                argsList.add("-Dorg.sqlite.tmpdir=${tmpDir.absolutePath}")
                argsList.add("-Dhina.trap.log=${trapLogFile.absolutePath}")
                argsList.add("-Dhina.opsu.jar=${runtimeJar.absolutePath}")
                argsList.add("-cp")
                argsList.add(cp)
                if (bootstrapJar != null) {
                    argsList.add("com.hinalauncher.HinaOpsuTrap")
                }
                argsList.add(mainClass)

                appendLog("[OPSU] JVM args:\n${argsList.joinToString("\n")}")
                runOnUiThread { showStatus("Đang mở $mainClass...") }

                listOf("liblwjgl.so", "liblwjgl64.so", "libopenal.so", "libopenal64.so").forEach { name ->
                    File(tmpDir, name).delete()
                }

                val exitCode = GameBridge.launchJvm(
                    jre.jreHome,
                    jre.archDir,
                    jre.jliPath,
                    jre.jvmPath,
                    nativeDir.absolutePath,
                    chosenGl.absolutePath,
                    openalSo?.absolutePath ?: "",
                    opsuDir.absolutePath,
                    tmpDir.absolutePath,
                    logFile.absolutePath,
                    argsList.toTypedArray()
                )
                appendLog("[OPSU] JVM kết thúc với mã: $exitCode")
                runOnUiThread {
                    jvmStarted.set(false)
                    managerOverlay.visibility = View.VISIBLE
                    menuPill.visibility = View.GONE
                    showStatus("opsu! đã dừng (mã $exitCode)")
                    refreshManagerUi()
                }
            } catch (t: Throwable) {
                val msg = "${t.javaClass.simpleName}: ${t.message}"
                appendLog("[OPSU-ERR] $msg")
                runOnUiThread {
                    jvmStarted.set(false)
                    managerOverlay.visibility = View.VISIBLE
                    menuPill.visibility = View.GONE
                    statusBanner.visibility = View.GONE
                    refreshManagerUi()
                    AlertDialog.Builder(this@OpsuActivity)
                        .setTitle("Lỗi khởi chạy opsu!")
                        .setMessage(msg)
                        .setPositiveButton("Xem log") { _, _ -> showLogDialog() }
                        .setNegativeButton("Đóng", null)
                        .setOnDismissListener { applyImmersive() }
                        .show()
                }
            }
        }, "HinaOpsuJvm", 4L * 1024L * 1024L).start()
    }

    private fun readFileSafely(file: File, maxBytes: Int): String {
        if (!file.exists() || !file.isFile) return "(không tồn tại)"
        val len = file.length()
        if (len <= 0L) return "(trống)"
        return RandomAccessFile(file, "r").use { raf ->
            val toRead = minOf(len, maxBytes.toLong()).toInt()
            val skipped = len > toRead.toLong()
            if (skipped) raf.seek(len - toRead.toLong())
            val buf = ByteArray(toRead)
            raf.readFully(buf)
            val body = String(buf, Charsets.UTF_8).replace("\u0000", "")
            if (skipped) "...(đã cắt phần đầu, hiện ${toRead / 1024} KB cuối)...\n$body" else body
        }
    }

    private fun collectOpsuDiagnostics(full: Boolean, forFile: Boolean = false): String {
        val maxMainBytes = when {
            forFile -> MAIN_LOG_FILE_BYTES
            full -> MAIN_LOG_CLIP_BYTES
            else -> MAIN_LOG_PREVIEW_BYTES
        }
        val maxExtraBytes = when {
            forFile -> EXTRA_LOG_FILE_BYTES
            full -> EXTRA_LOG_FULL_BYTES
            else -> EXTRA_LOG_PREVIEW_BYTES
        }
        val sb = StringBuilder()

        sb.appendLine("=== opsu_latest.log ===")
        try {
            if (logFile.exists() && logFile.length() > 0L) {
                val raw = readFileSafely(logFile, maxMainBytes)
                val content = if (full || forFile) raw else raw.lines().takeLast(220).joinToString("\n")
                sb.appendLine(content)
            } else {
                sb.appendLine("(chưa có log — hãy thử bấm CHẠY opsu! trước)")
            }
        } catch (e: Exception) {
            sb.appendLine("Lỗi đọc opsu_latest.log: ${e.message}")
        }

        val songCount = try {
            songsDir.listFiles()?.count { it.isDirectory || it.extension.equals("osz", true) } ?: 0
        } catch (_: Exception) {
            0
        }

        sb.appendLine("\n=== Files trong opsuDir (Songs: $songCount mục) ===")
        val allFiles = try {
            opsuDir.walkTopDown()
                .onEnter { it != songsDir }
                .maxDepth(3)
                .filter { it != opsuDir && it != songsDir }
                .sortedBy { it.relativeTo(opsuDir).path.lowercase(Locale.US) }
                .take(60)
                .toList()
        } catch (_: Exception) {
            emptyList()
        }
        if (allFiles.isEmpty()) {
            sb.appendLine("(không có tệp nào)")
        } else {
            for (f in allFiles) {
                val rel = f.relativeTo(opsuDir).path
                val meta = if (f.isDirectory) "DIR" else "${f.length()} B"
                sb.appendLine("- $rel ($meta)")
            }
        }

        val binaryExts = listOf(
            ".db", ".db-wal", ".db-shm", ".db-journal",
            ".sqlite", ".sqlite-wal", ".sqlite-shm",
            ".jar", ".osz", ".zip", ".png", ".jpg", ".jpeg",
            ".ogg", ".mp3", ".wav", ".so", ".tmp"
        )
        val extraLogs = allFiles.filter { f ->
            val n = f.name.lowercase(Locale.US)
            f.isFile &&
                f.length() > 0L &&
                binaryExts.none { n.endsWith(it) } &&
                (n.endsWith(".log") || n.endsWith(".txt") || n.endsWith(".err") ||
                    n.endsWith(".cfg") || n.endsWith(".properties") ||
                    n.startsWith("hs_err") || n == ".opsu.log" || n == ".opsu.cfg")
        }
        for (lf in extraLogs) {
            sb.appendLine("\n=== ${lf.relativeTo(opsuDir).path} ===")
            try {
                val raw = readFileSafely(lf, maxExtraBytes)
                val content = if (full || forFile) raw else raw.lines().takeLast(140).joinToString("\n")
                sb.appendLine(content)
            } catch (e: Exception) {
                sb.appendLine("Không đọc được: ${e.message}")
            }
        }

        sb.appendLine("\n=== Files trong opsu_tmp ===")
        val tmpFiles = try {
            tmpDir.listFiles()?.sortedBy { it.name.lowercase(Locale.US) }?.take(30) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (tmpFiles.isEmpty()) {
            sb.appendLine("(trống)")
        } else {
            for (f in tmpFiles) {
                sb.appendLine("- ${f.name} (${if (f.isDirectory) "DIR" else "${f.length()} B"})")
            }
        }

        sb.appendLine("\n=== Files trong runtimes/lwjgl3 ===")
        val lwjglDir = File(filesDir, "runtimes/lwjgl3")
        val lwjglFiles = try {
            lwjglDir.listFiles()?.sortedBy { it.name.lowercase(Locale.US) }?.take(20) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (lwjglFiles.isEmpty()) {
            sb.appendLine("(trống)")
        } else {
            for (f in lwjglFiles) {
                sb.appendLine("- ${f.name} (${if (f.isDirectory) "DIR" else "${f.length()} B"})")
            }
        }

        val out = sb.toString()
        return if (!forFile && full && out.length > CLIPBOARD_MAX_CHARS) {
            "...(đã cắt bớt để vừa bộ nhớ tạm)...\n" + out.takeLast(CLIPBOARD_MAX_CHARS)
        } else {
            out
        }
    }

    private fun showLogDialog() {
        val text = collectOpsuDiagnostics(full = false, forFile = false)

        val tv = TextView(this).apply {
            this.text = text
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextIsSelectable(true)
            setPadding(px(12), px(10), px(12), px(10))
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            addView(tv)
        }

        AlertDialog.Builder(this)
            .setTitle("Nhật ký opsu! (kèm log ẩn)")
            .setView(scroll)
            .setPositiveButton("Lưu .txt") { _, _ ->
                openExportLogPicker()
            }
            .setNeutralButton("Chép") { _, _ ->
                val full = collectOpsuDiagnostics(full = true, forFile = false)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("HinaOpsuLog", full))
                Toast.makeText(this, "Đã chép toàn bộ log!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Đóng", null)
            .setOnDismissListener { applyImmersive() }
            .show()
    }

    private fun openGameMenu() {
        sendMouse(0, false)
        val items = arrayOf(
            "Gửi phím ESC (Quay lại trong game)",
            "Xem / Lưu log (.txt)",
            "Thoát về sảnh chính"
        )
        AlertDialog.Builder(this)
            .setTitle("Hina opsu!")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        sendKey(GLFW_KEY_ESCAPE, true)
                        uiHandler.postDelayed({ sendKey(GLFW_KEY_ESCAPE, false) }, 60L)
                    }
                    1 -> showLogDialog()
                    2 -> {
                        GameBridge.nativeClearSurface()
                        finish()
                        if (jvmStarted.get()) {
                            // JVM don tien trinh trong Android nen thoat sach tien trinh game sau khi finish
                            android.os.Process.killProcess(android.os.Process.myPid())
                        }
                    }
                }
            }
            .setOnDismissListener { applyImmersive() }
            .show()
    }

    private fun showStatus(message: String, autoHide: Boolean = true) {
        uiHandler.removeCallbacks(hideStatusRunnable)
        statusBanner.text = message
        statusBanner.visibility = View.VISIBLE
        if (autoHide) uiHandler.postDelayed(hideStatusRunnable, 2400L)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceReady = true
        surfaceW = if (width > 0) width else 1280
        surfaceH = if (height > 0) height else 720
        GameBridge.nativeSetSurface(holder.surface, surfaceW, surfaceH)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        GameBridge.nativeClearSurface()
    }

    override fun onPause() {
        sendMouse(0, false)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        applyImmersive()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (managerOverlay.visibility == View.VISIBLE) {
            finish()
        } else {
            openGameMenu()
        }
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }
}

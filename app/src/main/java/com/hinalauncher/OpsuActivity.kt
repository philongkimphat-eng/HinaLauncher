package com.hinalauncher

import android.annotation.SuppressLint
import android.app.AlertDialog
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
import android.view.Surface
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
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import java.util.jar.JarFile
import java.util.zip.ZipInputStream
import kotlin.math.abs

class OpsuActivity : AppCompatActivity(), SurfaceHolder.Callback {

    companion object {
        private const val REQ_IMPORT_JAR = 4201
        private const val REQ_IMPORT_OSZ = 4202
        private const val DEFAULT_MAIN_CLASS = "itdelatrisu.opsu.Opsu"

        // Ma phim GLFW chuan
        private const val GLFW_KEY_SPACE = 32
        private const val GLFW_KEY_X = 88
        private const val GLFW_KEY_Z = 90
        private const val GLFW_KEY_ESCAPE = 256
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val d: Float get() = resources.displayMetrics.density
    private fun px(v: Int): Int = (v * d).toInt()

    private lateinit var opsuDir: File
    private lateinit var songsDir: File
    private lateinit var tmpDir: File
    private lateinit var opsuJarFile: File

    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var playOverlay: FrameLayout
    private lateinit var menuPill: TextView
    private lateinit var statusBanner: TextView
    private lateinit var managerOverlay: LinearLayout
    private lateinit var infoText: TextView
    private lateinit var songListContainer: LinearLayout
    private lateinit var rightClickBtn: TextView

    private var surfaceReady = false
    private var surfaceW = 1280
    private var surfaceH = 720
    private var controlsVisible = true
    private var rightClickMode = false
    private var activeButton = 0
    private var lastTwoFingerY = 0f
    private val jvmStarted = AtomicBoolean(false)

    // Goi GameBridge an toan de tranh loi lech chu ky compile khi chua noi truc tiep
    private var bridgeClass: Class<*>? = null
    private var mSetSurface: Method? = null
    private var mClearSurface: Method? = null
    private var mSendCursor: Method? = null
    private var mSendMouse: Method? = null
    private var mSendKey: Method? = null
    private var mSendScroll: Method? = null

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

        initGameBridgeReflection()

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        surfaceView = buildTouchSurface()
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        playOverlay = buildPlayOverlay()
        root.addView(
            playOverlay,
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

    private fun initGameBridgeReflection() {
        try {
            val cls = Class.forName("com.hinalauncher.GameBridge")
            bridgeClass = cls
            mSetSurface = findStaticMethod(
                cls, "nativeSetSurface",
                arrayOf(Surface::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            )
            mClearSurface = findStaticMethod(cls, "nativeClearSurface", emptyArray())
            mSendCursor = findStaticMethod(
                cls, "nativeSendCursorPos",
                arrayOf(Double::class.javaPrimitiveType, Double::class.javaPrimitiveType)
            )
            mSendMouse = findStaticMethod(
                cls, "nativeSendMouseButton",
                arrayOf(Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            )
            mSendKey = findStaticMethod(
                cls, "nativeSendKey",
                arrayOf(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            )
            mSendScroll = findStaticMethod(
                cls, "nativeSendScroll",
                arrayOf(Double::class.javaPrimitiveType, Double::class.javaPrimitiveType)
            )
        } catch (_: Throwable) {
            bridgeClass = null
        }
    }

    private fun findStaticMethod(cls: Class<*>, name: String, params: Array<Class<*>?>): Method? {
        return try {
            cls.getDeclaredMethod(name, *params).apply { isAccessible = true }
        } catch (_: NoSuchMethodException) {
            try {
                cls.getMethod(name, *params)
            } catch (_: NoSuchMethodException) {
                null
            }
        }
    }

    private fun sendCursor(x: Float, y: Float) {
        val m = mSendCursor ?: return
        val sx = if (surfaceView.width > 0) x * (surfaceW.toDouble() / surfaceView.width) else x.toDouble()
        val sy = if (surfaceView.height > 0) y * (surfaceH.toDouble() / surfaceView.height) else y.toDouble()
        try { m.invoke(null, sx, sy) } catch (_: Throwable) {}
    }

    private fun sendMouse(button: Int, down: Boolean) {
        val m = mSendMouse ?: return
        try { m.invoke(null, button, down) } catch (_: Throwable) {}
    }

    private fun sendKey(key: Int, down: Boolean) {
        val m = mSendKey ?: return
        try { m.invoke(null, key, 0, down) } catch (_: Throwable) {}
    }

    private fun sendScroll(dx: Double, dy: Double) {
        val m = mSendScroll ?: return
        try { m.invoke(null, dx, dy) } catch (_: Throwable) {}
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
                        activeButton = if (rightClickMode) 1 else 0
                        sendCursor(ev.x, ev.y)
                        sendMouse(activeButton, true)
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        if (ev.pointerCount == 2) {
                            lastTwoFingerY = (ev.getY(0) + ev.getY(1)) * 0.5f
                            sendMouse(activeButton, false)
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
                        } else {
                            sendCursor(ev.x, ev.y)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        sendMouse(activeButton, false)
                    }
                }
                true
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makeHoldKeyBtn(label: String, keyCode: Int, accentHex: String, sizeDp: Int = 58): TextView {
        return TextView(this).apply {
            text = label
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = cardBg("#880F172A", (sizeDp / 2).toFloat(), accentHex, 1.5f)
            layoutParams = LinearLayout.LayoutParams(px(sizeDp), px(sizeDp)).apply {
                bottomMargin = px(10)
            }
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.background = cardBg(accentHex, (sizeDp / 2).toFloat(), "#FFFFFF", 1.8f)
                        sendKey(keyCode, true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.background = cardBg("#880F172A", (sizeDp / 2).toFloat(), accentHex, 1.5f)
                        sendKey(keyCode, false)
                    }
                }
                true
            }
        }
    }

    private fun makeTapPill(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = cardBg("#990F172A", 10f, "#94A3B8", 1.2f)
            setPadding(px(12), px(7), px(12), px(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
            setOnClickListener { onClick() }
        }
    }

    private fun buildPlayOverlay(): FrameLayout {
        val layer = FrameLayout(this).apply { visibility = View.GONE }

        // Cum phim Z / X ben trai cho kieu tap 2 ngon + cham tron bang tay phai
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(makeHoldKeyBtn("Z", GLFW_KEY_Z, "#EC4899"))
            addView(makeHoldKeyBtn("X", GLFW_KEY_X, "#38BDF8"))
        }
        layer.addView(
            leftCol,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                marginStart = px(16)
                bottomMargin = px(18)
            }
        )

        // Cum nut phu ben phai: cuon danh sach bai hat, chuot phai, ESC, SPACE
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(makeTapPill("▲") { sendScroll(0.0, 2.0) })
            addView(makeTapPill("▼") { sendScroll(0.0, -2.0) })
            rightClickBtn = makeTapPill("RC: OFF") {
                rightClickMode = !rightClickMode
                rightClickBtn.text = if (rightClickMode) "RC: ON" else "RC: OFF"
                rightClickBtn.background = cardBg(
                    if (rightClickMode) "#DB2777" else "#990F172A",
                    10f,
                    if (rightClickMode) "#FCE7F3" else "#94A3B8",
                    1.2f
                )
            }
            addView(rightClickBtn)
            addView(makeHoldKeyBtn("SPC", GLFW_KEY_SPACE, "#A78BFA", 48))
            addView(makeHoldKeyBtn("ESC", GLFW_KEY_ESCAPE, "#F59E0B", 48))
        }
        layer.addView(
            rightCol,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                marginEnd = px(12)
            }
        )

        return layer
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
            text = "Lưu ý: bản opsu! gốc dùng Slick2D (LWJGL 2). Khi chạm vào màn hình chơi sẽ gửi click trực tiếp; vuốt 2 ngón dọc để cuộn danh sách bài."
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
        val jreState = if (findJre8Dir() != null) "JRE8: OK" else "JRE8: chưa tìm thấy"
        val songs = songsDir.listFiles()?.filter { it.isDirectory || it.extension.equals("osz", true) }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()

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
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        applyImmersive()
        if (resultCode != RESULT_OK || data == null) return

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

    private fun findJre8Dir(): File? {
        val runtimes = File(filesDir, "runtimes")
        val direct = File(runtimes, "jre8")
        if (findJvmArchDir(direct) != null) return direct
        runtimes.listFiles()?.forEach { f ->
            if (f.isDirectory && f.name.contains("8") && findJvmArchDir(f) != null) return f
        }
        return null
    }

    private fun findJvmArchDir(jreDir: File): File? {
        if (!jreDir.isDirectory) return null
        val candidates = listOf(
            File(jreDir, "lib/aarch64"),
            File(jreDir, "jre/lib/aarch64"),
            File(jreDir, "lib")
        )
        return candidates.firstOrNull { dir ->
            File(dir, "server/libjvm.so").exists() || File(dir, "libjvm.so").exists()
        }
    }

    private fun readManifestMainClass(jar: File): String {
        return try {
            JarFile(jar).use { jf ->
                jf.manifest?.mainAttributes?.getValue("Main-Class")?.takeIf { it.isNotBlank() }
                    ?: DEFAULT_MAIN_CLASS
            }
        } catch (_: Exception) {
            DEFAULT_MAIN_CLASS
        }
    }

    private fun buildOpsuJvmArgs(jreArchDir: File, w: Int, h: Int): Array<String> {
        val nativeDir = File(applicationInfo.nativeLibraryDir)
        val glSo = nativeDir.listFiles()?.firstOrNull {
            it.isFile && it.name.startsWith("libgl4es") && it.name.endsWith(".so")
        }
        val openalSo = nativeDir.listFiles()?.firstOrNull {
            it.isFile && it.name.startsWith("libopenal") && it.name.endsWith(".so")
        }
        val lwjglDir = listOf(
            File(filesDir, "lwjgl3"),
            File(filesDir, "lwjgl"),
            nativeDir
        ).firstOrNull { it.isDirectory } ?: nativeDir

        val cpFiles = mutableListOf(opsuJarFile)
        File(filesDir, "lwjgl3").listFiles { f -> f.isFile && f.extension.equals("jar", true) }
            ?.forEach { cpFiles.add(it) }
        val cp = cpFiles.distinctBy { it.absolutePath }.joinToString(File.pathSeparator) { it.absolutePath }
        val mainClass = readManifestMainClass(opsuJarFile)

        return arrayOf(
            "-Xmx1024M",
            "-Duser.dir=${opsuDir.absolutePath}",
            "-Duser.home=${opsuDir.absolutePath}",
            "-Djava.net.preferIPv4Stack=true",
            "-Djava.library.path=${lwjglDir.absolutePath}:${jreArchDir.absolutePath}",
            "-Djna.boot.library.path=${nativeDir.absolutePath}",
            "-Djna.nosys=false",
            "-Djna.nounpack=true",
            "-Dorg.lwjgl.librarypath=${lwjglDir.absolutePath}",
            "-Dorg.lwjgl.system.SharedLibraryExtractPath=${tmpDir.absolutePath}",
            "-Dorg.lwjgl.opengl.libname=${glSo?.name ?: "libgl4es_114.so"}",
            "-Dorg.lwjgl.sdl.libname=libpojavexec.so",
            "-Dorg.lwjgl.openal.libname=${openalSo?.name ?: "libopenal.so"}",
            "-Dorg.lwjgl.system.allocator=system",
            "-Dglfwstub.windowWidth=$w",
            "-Dglfwstub.windowHeight=$h",
            "-Dglfwstub.initEgl=true",
            "-cp", cp,
            mainClass
        )
    }

    private fun tryStartOpsu() {
        if (!opsuJarFile.exists()) {
            Toast.makeText(this, "Hãy nhập tệp opsu.jar trước!", Toast.LENGTH_LONG).show()
            return
        }
        val jreDir = findJre8Dir()
        val archDir = jreDir?.let { findJvmArchDir(it) }
        if (jreDir == null || archDir == null) {
            AlertDialog.Builder(this)
                .setTitle("Chưa thấy OpenJDK 8")
                .setMessage("Không tìm thấy thư mục runtime JRE8 trong:\n${filesDir.absolutePath}/runtimes/\n\nMở 1 bản Minecraft 1.12 trở xuống (hoặc giải nén JRE8) trước rồi thử lại.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val cls = bridgeClass
        val launchCandidates = cls?.methods?.filter {
            it.name == "launchJvm" || it.name == "nativeLaunchJvm" || it.name == "startJvm"
        } ?: emptyList()

        if (cls == null || launchCandidates.isEmpty()) {
            val found = cls?.methods?.joinToString(", ") { it.name } ?: "không tìm thấy lớp GameBridge"
            AlertDialog.Builder(this)
                .setTitle("Cần nối chữ ký GameBridge.launchJvm")
                .setMessage("Đã chuẩn bị sẵn opsu.jar, JRE8 và Beatmap.\nHãy gửi GameBridge.kt + GameActivity.kt để nối trực tiếp hàm khởi chạy JVM.\n\n(Phát hiện: $found)")
                .setPositiveButton("OK", null)
                .show()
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

        managerOverlay.visibility = View.GONE
        playOverlay.visibility = View.VISIBLE
        menuPill.visibility = View.VISIBLE
        showStatus("Đang khởi chạy opsu!...")

        val args = buildOpsuJvmArgs(archDir, surfaceW, surfaceH)
        val libJvm = File(archDir, "server/libjvm.so").takeIf { it.exists() }
            ?: File(archDir, "libjvm.so")

        Thread({
            try {
                // Ho tro tu dong cac chu ky pho bien (String, Array<String>) hoac (Array<String>)
                val m2 = launchCandidates.firstOrNull {
                    it.parameterTypes.size == 2 &&
                        it.parameterTypes[0] == String::class.java &&
                        it.parameterTypes[1] == Array<String>::class.java
                }
                val m1 = launchCandidates.firstOrNull {
                    it.parameterTypes.size == 1 && it.parameterTypes[0] == Array<String>::class.java
                }
                when {
                    m2 != null -> m2.invoke(null, libJvm.absolutePath, args)
                    m1 != null -> m1.invoke(null, args)
                    else -> {
                        val sigs = launchCandidates.joinToString("\n") { m ->
                            "${m.name}(${m.parameterTypes.joinToString { it.simpleName }})"
                        }
                        runOnUiThread {
                            jvmStarted.set(false)
                            managerOverlay.visibility = View.VISIBLE
                            playOverlay.visibility = View.GONE
                            menuPill.visibility = View.GONE
                            AlertDialog.Builder(this)
                                .setTitle("Chữ ký launchJvm khác dự kiến")
                                .setMessage("Các hàm tìm thấy:\n$sigs\n\nGửi GameBridge.kt để mình nối đúng 100% nhé.")
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    }
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    jvmStarted.set(false)
                    managerOverlay.visibility = View.VISIBLE
                    playOverlay.visibility = View.GONE
                    menuPill.visibility = View.GONE
                    Toast.makeText(this, "Lỗi chạy opsu!: ${t.cause?.message ?: t.message}", Toast.LENGTH_LONG).show()
                }
            }
        }, "HinaOpsuJvm").start()
    }

    private fun openGameMenu() {
        val items = arrayOf(
            if (controlsVisible) "Ẩn nút Z/X/SPACE/ESC" else "Hiện nút Z/X/SPACE/ESC",
            "Gửi phím ESC (Back trong game)",
            "Thoát về sảnh chính"
        )
        AlertDialog.Builder(this)
            .setTitle("Hina opsu!")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        controlsVisible = !controlsVisible
                        playOverlay.visibility = if (controlsVisible) View.VISIBLE else View.GONE
                    }
                    1 -> {
                        sendKey(GLFW_KEY_ESCAPE, true)
                        uiHandler.postDelayed({ sendKey(GLFW_KEY_ESCAPE, false) }, 60L)
                    }
                    2 -> {
                        finish()
                        if (jvmStarted.get()) {
                            // JVM don tiến trình trong Android nen thoat sach tien trinh game sau khi finish
                            android.os.Process.killProcess(android.os.Process.myPid())
                        }
                    }
                }
            }
            .setOnDismissListener { applyImmersive() }
            .show()
    }

    private fun showStatus(message: String) {
        uiHandler.removeCallbacks(hideStatusRunnable)
        statusBanner.text = message
        statusBanner.visibility = View.VISIBLE
        uiHandler.postDelayed(hideStatusRunnable, 2400L)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceReady = true
        surfaceW = if (width > 0) width else 1280
        surfaceH = if (height > 0) height else 720
        try { mSetSurface?.invoke(null, holder.surface, surfaceW, surfaceH) } catch (_: Throwable) {}
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        try { mClearSurface?.invoke(null) } catch (_: Throwable) {}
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

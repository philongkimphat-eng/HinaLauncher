package com.hinalauncher

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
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

internal object RetroBridge {
    const val ACTION_SAVE_STATE = 1
    const val ACTION_LOAD_STATE = 2
    const val ACTION_RESET = 3
    const val ACTION_SAVE_SRM = 4

    init {
        System.loadLibrary("hina_retro")
    }

    var listener: Listener? = null

    interface Listener {
        fun onAvInfo(sampleRate: Double, fps: Double)
        fun onAudioSamples(samples: ShortArray, count: Int)
        fun onStatus(message: String)
    }

    @JvmStatic fun onAvInfo(sampleRate: Double, fps: Double) {
        listener?.onAvInfo(sampleRate, fps)
    }

    @JvmStatic fun onAudioSamples(samples: ShortArray, count: Int) {
        listener?.onAudioSamples(samples, count)
    }

    @JvmStatic fun onStatus(message: String) {
        listener?.onStatus(message)
    }

    @JvmStatic external fun nativeSetSurface(surface: Surface?)
    @JvmStatic external fun nativeClearSurface()
    @JvmStatic external fun nativeSetPadMask(mask: Int)
    @JvmStatic external fun nativeSetPaused(paused: Boolean)
    @JvmStatic external fun nativeRequestAction(action: Int)
    @JvmStatic external fun nativeStop()
    @JvmStatic external fun nativeRunCore(
        corePath: String,
        romPath: String,
        sysDir: String,
        saveDir: String,
        statePath: String
    ): Int
}

class RetroActivity : AppCompatActivity(), SurfaceHolder.Callback, RetroBridge.Listener {

    companion object {
        private const val REQ_IMPORT_ROM = 4101
        private const val REQ_IMPORT_BIOS = 4102
        private const val CORE_SO_NAME = "libpcsx_rearmed_libretro_android.so"
        private val ROM_EXTS = setOf("chd", "pbp", "cue", "iso", "img", "bin", "mdf")
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val d: Float get() = resources.displayMetrics.density
    private fun px(v: Int): Int = (v * d).toInt()

    private lateinit var baseDir: File
    private lateinit var romsDir: File
    private lateinit var sysDir: File
    private lateinit var savesDir: File
    private lateinit var statesDir: File

    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var padView: Ps1PadView
    private lateinit var menuPill: TextView
    private lateinit var statusBanner: TextView
    private lateinit var pickerOverlay: LinearLayout
    private lateinit var romListContainer: LinearLayout
    private lateinit var coreStatusText: TextView

    private var surfaceReady = false
    private var pendingRom: File? = null
    private var activeRom: File? = null
    private var emuThread: Thread? = null
    private var padVisible = true
    private var isPaused = false

    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var audioActive = false
    @Volatile private var currentSampleRate = 0

    private val hideStatusRunnable = Runnable {
        if (::statusBanner.isInitialized) statusBanner.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()

        baseDir = File(filesDir, "retro/ps1").apply { mkdirs() }
        romsDir = File(baseDir, "roms").apply { mkdirs() }
        sysDir = File(baseDir, "system").apply { mkdirs() }
        savesDir = File(baseDir, "saves").apply { mkdirs() }
        statesDir = File(baseDir, "states").apply { mkdirs() }

        RetroBridge.listener = this

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@RetroActivity)
        }
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        )

        padView = Ps1PadView(this).apply {
            onMaskChanged = { mask -> RetroBridge.nativeSetPadMask(mask) }
        }
        root.addView(
            padView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        menuPill = TextView(this).apply {
            text = "||  MENU"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#B80F172A", 14f, "#38BDF8", 1.2f)
            setPadding(px(14), px(6), px(14), px(6))
            setOnClickListener { openPauseMenu() }
        }
        root.addView(
            menuPill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = px(10)
            }
        )

        statusBanner = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E0F2FE"))
            background = cardBg("#D90F172A", 10f, "#7DD3FC", 1f)
            setPadding(px(12), px(5), px(12), px(5))
            visibility = View.GONE
        }
        root.addView(
            statusBanner,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = px(48)
            }
        )

        pickerOverlay = buildPickerOverlay()
        root.addView(
            pickerOverlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) fitSurface4By3(v.width, v.height)
        }

        setContentView(root)

        val directPath = intent.getStringExtra("rom_path")?.let { File(it) }?.takeIf { it.exists() }
        if (directPath != null) {
            pickerOverlay.visibility = View.GONE
            startRom(directPath)
        } else {
            showPickerOverlay()
        }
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

    private fun fitSurface4By3(vw: Int, vh: Int) {
        val targetW: Int
        val targetH: Int
        if (vw * 3 > vh * 4) {
            targetH = vh
            targetW = (vh * 4) / 3
        } else {
            targetW = vw
            targetH = (vw * 3) / 4
        }
        val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
        if (lp.width != targetW || lp.height != targetH) {
            lp.width = targetW
            lp.height = targetH
            lp.gravity = Gravity.CENTER
            surfaceView.layoutParams = lp
        }
    }

    private fun buildPickerOverlay(): LinearLayout {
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

            addView(TextView(this@RetroActivity).apply {
                text = "HINA PS1 CORE"
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })

            addView(TextView(this@RetroActivity).apply {
                text = "PCSX-ReARMed"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#FDE047"))
                background = cardBg("#1E293B", 6f, "#38BDF8", 1f)
                setPadding(px(8), px(3), px(8), px(3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(10) }
            })

            addView(View(this@RetroActivity).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })

            addView(makeActionBtn("THOÁT", "#475569", "#CBD5E1") {
                finish()
            })
        }
        overlay.addView(header)

        coreStatusText = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, px(6), 0, px(10))
        }
        overlay.addView(coreStatusText)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL

            addView(makeActionBtn("+ NHẬP ROM (.CHD / .PBP / .CUE+.BIN)", "#0284C7", "#7DD3FC") {
                openImportPicker(REQ_IMPORT_ROM, allowMultiple = true)
            })
            addView(makeActionBtn("NHẬP BIOS", "#334155", "#94A3B8") {
                openImportPicker(REQ_IMPORT_BIOS, allowMultiple = false)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(8) }
            })
            addView(makeActionBtn("QUÉT LẠI", "#1E293B", "#64748B") {
                refreshRomList()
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
        romListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(romListContainer)
        overlay.addView(scroll)

        overlay.addView(TextView(this).apply {
            text = "Mẹo: Chọn tệp .chd hoặc .pbp (1 tệp duy nhất) gọn nhất; nếu dùng .bin/.cue hãy chọn cả 2 tệp cùng lúc. Nhấn giữ tên game để xóa."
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

    private fun showPickerOverlay() {
        padView.clearAll()
        menuPill.visibility = View.GONE
        pickerOverlay.visibility = View.VISIBLE
        refreshRomList()
    }

    private fun refreshRomList() {
        val coreFile = File(applicationInfo.nativeLibraryDir, CORE_SO_NAME)
        val biosFiles = sysDir.listFiles { f ->
            f.isFile && f.name.lowercase().let { it.startsWith("scph") || it.endsWith(".bin") }
        } ?: emptyArray()

        val coreLabel = if (coreFile.exists()) "Core: Sẵn sàng" else "Core: THIẾU $CORE_SO_NAME"
        val biosLabel = if (biosFiles.isNotEmpty()) {
            "BIOS: ${biosFiles.joinToString(", ") { it.name }}"
        } else {
            "BIOS: Đang dùng HLE tích hợp (chưa nạp scph)"
        }
        coreStatusText.text = "$coreLabel  |  $biosLabel"

        romListContainer.removeAllViews()
        val roms = scanRoms()
        if (roms.isEmpty()) {
            romListContainer.addView(TextView(this).apply {
                text = "Chưa có game PS1 nào trong:\n${romsDir.absolutePath}\n\nBấm \"+ NHẬP ROM\" ở trên để chọn tệp game hợp pháp của bạn (Bloody Roar 2, Tekken 3, ...)."
                textSize = 12.5f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(px(8), px(18), px(8), px(18))
                gravity = Gravity.CENTER
            })
            return
        }

        for (rom in roms) {
            val sizeMb = rom.length() / (1024.0 * 1024.0)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg("#1E293B", 10f, "#38BDF8", 1f)
                setPadding(px(14), px(10), px(14), px(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(8) }

                addView(LinearLayout(this@RetroActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

                    addView(TextView(this@RetroActivity).apply {
                        text = rom.nameWithoutExtension
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.WHITE)
                    })
                    addView(TextView(this@RetroActivity).apply {
                        text = "${rom.extension.uppercase()}  •  ${"%.1f".format(sizeMb)} MB"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#7DD3FC"))
                    })
                })

                addView(TextView(this@RetroActivity).apply {
                    text = "CHƠI"
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#0F172A"))
                    background = cardBg("#38BDF8", 8f, "#E0F2FE", 1f)
                    setPadding(px(16), px(6), px(16), px(6))
                })

                setOnClickListener {
                    startRom(rom)
                }
                setOnLongClickListener {
                    AlertDialog.Builder(this@RetroActivity)
                        .setTitle("Xóa tệp ROM?")
                        .setMessage("Xóa \"${rom.name}\" khỏi bộ nhớ ứng dụng?")
                        .setPositiveButton("Xóa") { _, _ ->
                            rom.delete()
                            refreshRomList()
                        }
                        .setNegativeButton("Hủy", null)
                        .setOnDismissListener { applyImmersive() }
                        .show()
                    true
                }
            }
            romListContainer.addView(row)
        }
    }

    private fun scanRoms(): List<File> {
        val all = romsDir.listFiles { f ->
            f.isFile && f.extension.lowercase() in ROM_EXTS
        }?.toList() ?: return emptyList()

        val cueStems = all.filter { it.extension.equals("cue", ignoreCase = true) }
            .map { it.nameWithoutExtension.lowercase() }
            .toSet()

        return all
            .filterNot { it.extension.equals("bin", ignoreCase = true) && it.nameWithoutExtension.lowercase() in cueStems }
            .sortedBy { it.name.lowercase() }
    }

    @Suppress("DEPRECATION")
    private fun openImportPicker(reqCode: Int, allowMultiple: Boolean) {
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
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        } ?: data.data?.let { uris.add(it) }

        if (uris.isEmpty()) return

        val targetDir = if (requestCode == REQ_IMPORT_BIOS) sysDir else romsDir
        coreStatusText.text = "Đang nhập ${uris.size} tệp... vui lòng chờ"

        Thread {
            var copied = 0
            var lastError: String? = null
            for (uri in uris) {
                try {
                    val rawName = queryDisplayName(uri) ?: "imported_${System.currentTimeMillis()}"
                    val safeName = rawName.replace(Regex("[/\\\\:*?\"<>|]"), "_")
                    val dst = File(targetDir, safeName)
                    contentResolver.openInputStream(uri)?.use { inp ->
                        FileOutputStream(dst).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val r = inp.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                            }
                        }
                    } ?: throw IllegalStateException("Không đọc được luồng dữ liệu")
                    copied++
                } catch (e: Exception) {
                    lastError = e.message
                }
            }
            runOnUiThread {
                val msg = if (lastError == null) {
                    "Đã nhập xong $copied tệp!"
                } else {
                    "Nhập được $copied tệp (lỗi: $lastError)"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                refreshRomList()
            }
        }.start()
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

    private fun startRom(rom: File) {
        val coreFile = File(applicationInfo.nativeLibraryDir, CORE_SO_NAME)
        if (!coreFile.exists()) {
            Toast.makeText(this, "APK thiếu $CORE_SO_NAME!", Toast.LENGTH_LONG).show()
            return
        }
        if (!surfaceReady) {
            pendingRom = rom
            pickerOverlay.visibility = View.GONE
            menuPill.visibility = View.VISIBLE
            return
        }

        pendingRom = null
        activeRom = rom
        isPaused = false
        pickerOverlay.visibility = View.GONE
        menuPill.visibility = View.VISIBLE
        padView.setPadVisible(padVisible)

        val prev = emuThread
        if (prev != null && prev.isAlive) {
            showStatus("Đang đóng game cũ...")
            Thread {
                stopCoreAndJoin()
                runOnUiThread { launchCoreThread(coreFile, rom) }
            }.start()
        } else {
            launchCoreThread(coreFile, rom)
        }
    }

    private fun launchCoreThread(coreFile: File, rom: File) {
        val statePath = File(statesDir, "${rom.nameWithoutExtension}.state").absolutePath
        showStatus("Đang nạp ${rom.nameWithoutExtension}...")

        val t = Thread({
            val rc = RetroBridge.nativeRunCore(
                coreFile.absolutePath,
                rom.absolutePath,
                sysDir.absolutePath,
                savesDir.absolutePath,
                statePath
            )
            stopAudio()
            if (rc != 0 && !isFinishing) {
                runOnUiThread {
                    Toast.makeText(this, "Không chạy được ROM (mã lỗi $rc)", Toast.LENGTH_LONG).show()
                    showPickerOverlay()
                }
            }
        }, "HinaRetroCore")
        emuThread = t
        t.start()
    }

    private fun stopCoreAndJoin() {
        RetroBridge.nativeStop()
        RetroBridge.nativeSetPaused(false)
        stopAudio()
        try {
            emuThread?.join(2000)
        } catch (_: InterruptedException) {
        }
        emuThread = null
    }

    private fun openPauseMenu() {
        if (pickerOverlay.visibility == View.VISIBLE) return
        val running = emuThread?.isAlive == true
        if (!running) {
            showPickerOverlay()
            return
        }

        isPaused = true
        padView.clearAll()
        RetroBridge.nativeSetPaused(true)

        val items = arrayOf(
            "Tiếp tục chơi",
            "Lưu nhanh (Save State)",
            "Nạp nhanh (Load State)",
            "Lưu Memory Card (.srm)",
            "Khởi động lại game (Reset)",
            if (padVisible) "Ẩn tay cầm ảo" else "Hiện tay cầm ảo",
            "Đổi game PS1 khác",
            "Thoát về sảnh chính"
        )

        AlertDialog.Builder(this)
            .setTitle(activeRom?.nameWithoutExtension ?: "PS1 Menu")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> resumeGame()
                    1 -> {
                        RetroBridge.nativeRequestAction(RetroBridge.ACTION_SAVE_STATE)
                        resumeGame()
                    }
                    2 -> {
                        RetroBridge.nativeRequestAction(RetroBridge.ACTION_LOAD_STATE)
                        resumeGame()
                    }
                    3 -> {
                        RetroBridge.nativeRequestAction(RetroBridge.ACTION_SAVE_SRM)
                        resumeGame()
                    }
                    4 -> {
                        RetroBridge.nativeRequestAction(RetroBridge.ACTION_RESET)
                        resumeGame()
                    }
                    5 -> {
                        padVisible = !padVisible
                        padView.setPadVisible(padVisible)
                        resumeGame()
                    }
                    6 -> {
                        Thread {
                            stopCoreAndJoin()
                            runOnUiThread { showPickerOverlay() }
                        }.start()
                    }
                    7 -> {
                        stopCoreAndJoin()
                        finish()
                    }
                }
            }
            .setOnCancelListener { resumeGame() }
            .setOnDismissListener { applyImmersive() }
            .show()
    }

    private fun resumeGame() {
        isPaused = false
        RetroBridge.nativeSetPaused(false)
        applyImmersive()
    }

    private fun showStatus(message: String) {
        uiHandler.removeCallbacks(hideStatusRunnable)
        statusBanner.text = message
        statusBanner.visibility = View.VISIBLE
        uiHandler.postDelayed(hideStatusRunnable, 2200L)
    }

    // ===== RetroBridge.Listener (goi tu luong emuThread) =====
    override fun onAvInfo(sampleRate: Double, fps: Double) {
        val sr = sampleRate.toInt().coerceIn(8000, 96000)
        if (audioTrack != null && kotlin.math.abs(sr - currentSampleRate) < 50) return
        stopAudio()

        val minBuf = AudioTrack.getMinBufferSize(
            sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufBytes = if (minBuf > 0) maxOf(minBuf * 2, 8192) else 8192

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sr)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        currentSampleRate = sr
        audioTrack = track
        audioActive = true
        track.play()
    }

    override fun onAudioSamples(samples: ShortArray, count: Int) {
        val track = audioTrack ?: return
        if (!audioActive || isPaused || count <= 0) return
        try {
            track.write(samples, 0, count, AudioTrack.WRITE_BLOCKING)
        } catch (_: IllegalStateException) {
        }
    }

    override fun onStatus(message: String) {
        runOnUiThread { showStatus(message) }
    }

    private fun stopAudio() {
        audioActive = false
        val t = audioTrack
        audioTrack = null
        currentSampleRate = 0
        if (t != null) {
            try {
                t.pause()
                t.flush()
                t.stop()
            } catch (_: IllegalStateException) {
            }
            t.release()
        }
    }

    // ===== SurfaceHolder.Callback =====
    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceReady = true
        RetroBridge.nativeSetSurface(holder.surface)
        val queued = pendingRom
        if (queued != null) {
            startRom(queued)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        RetroBridge.nativeClearSurface()
    }

    override fun onPause() {
        padView.clearAll()
        if (emuThread?.isAlive == true) {
            RetroBridge.nativeSetPaused(true)
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        applyImmersive()
        if (!isPaused && pickerOverlay.visibility != View.VISIBLE && emuThread?.isAlive == true) {
            RetroBridge.nativeSetPaused(false)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (pickerOverlay.visibility == View.VISIBLE) {
            finish()
        } else {
            openPauseMenu()
        }
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        RetroBridge.listener = null
        stopCoreAndJoin()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }
}

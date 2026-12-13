package com.hinalauncher

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RemotePcActivity : AppCompatActivity() {

    private val uiHandler = Handler(Looper.getMainLooper())
    private lateinit var pcClient: RemotePcClient
    private lateinit var screenView: PcScreenCanvasView
    private lateinit var touchView: RemoteTouchView
    private lateinit var customButtons: CustomButtonsManager
    private lateinit var floatingMenu: HinaFloatingMenu

    private lateinit var logPanel: LinearLayout
    private lateinit var logText: TextView
    private var logVisible = false
    private var buttonsVisible = true

    private var streamQuality = 65
    private var streamScale = 0.75f
    private var streamFps = 30

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableImmersiveMode()

        val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
        val host = intent.getStringExtra("pc_host") ?: prefs.getString("pc_host", "192.168.1.10") ?: "192.168.1.10"
        val port = intent.getIntExtra("pc_port", prefs.getInt("pc_port", 8765))
        val pin = intent.getStringExtra("pc_pin") ?: prefs.getString("pc_pin", "1234") ?: "1234"
        streamQuality = prefs.getInt("pc_quality", 65)
        streamScale = prefs.getFloat("pc_scale", 0.75f)
        streamFps = prefs.getInt("pc_fps", 30)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        screenView = PcScreenCanvasView(this)
        root.addView(screenView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        pcClient = RemotePcClient(
            host = host,
            port = port,
            pin = pin,
            onFrame = { bmp -> screenView.updateFrame(bmp) },
            onStatus = { connected, info ->
                runOnUiThread {
                    appendLog("[STATUS] $info")
                    if (connected) {
                        pcClient.sendStreamConfig(streamQuality, streamScale, streamFps)
                    }
                }
            },
            onLog = { line -> runOnUiThread { appendLog(line) } }
        )

        touchView = RemoteTouchView(this, pcClient).apply {
            mouseSensitivity = prefs.getFloat("pc_mouse_sens", 1.35f)
            directTouchMode = prefs.getBoolean("pc_direct_touch", false)
            videoBoundsProvider = { screenView.drawnRect }
        }
        root.addView(touchView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        customButtons = CustomButtonsManager(
            ctx = this,
            root = root,
            anchorView = touchView,
            onImmersiveRestore = { enableImmersiveMode() },
            onKeyEvent = { glfwKey, down ->
                pcClient.sendGlfwKey(glfwKey, down)
            }
        )

        logPanel = buildStatusLogPanel().apply { visibility = View.GONE }
        root.addView(logPanel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply { setMargins(dp(18), dp(14), dp(18), dp(14)) })

        floatingMenu = HinaFloatingMenu(
            ctx = this,
            root = root,
            onToggleButtons = {
                buttonsVisible = !buttonsVisible
                customButtons.setPlayButtonsVisible(buttonsVisible)
                buttonsVisible
            },
            onOpenEditor = {
                floatingMenu.setMenuVisible(false)
                customButtons.openEditor {
                    floatingMenu.setMenuVisible(true)
                    enableImmersiveMode()
                }
            },
            onPressF3 = { showPcTextInputDialog() },
            onToggleLog = {
                logVisible = !logVisible
                logPanel.visibility = if (logVisible) View.VISIBLE else View.GONE
                logVisible
            },
            onExitGame = {
                pcClient.close()
                finish()
            },
            thirdTileLabel = "Gõ chữ",
            thirdTileGlyph = "⌨",
            extraTileLabel = "PC Touch",
            extraTileGlyph = "🖱",
            onExtraTileClick = { showPcControlTuningDialog() }
        )
        floatingMenu.syncLogVisible(logVisible)

        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) {
                customButtons.setViewportSize(v.width, v.height)
                floatingMenu.setViewportSize(v.width, v.height)
            }
        }

        setContentView(root)
        pcClient.connect()
    }

    private fun showPcTextInputDialog() {
        val input = EditText(this).apply {
            hint = "Nhập chữ gửi sang máy tính..."
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Bàn phím PC")
            .setView(input)
            .setPositiveButton("Gửi + Enter") { _, _ ->
                pcClient.sendText(input.text.toString(), pressEnter = true)
            }
            .setNeutralButton("Chỉ gõ") { _, _ ->
                pcClient.sendText(input.text.toString(), pressEnter = false)
            }
            .setNegativeButton("Alt+Tab") { _, _ ->
                pcClient.sendGlfwKey(342, true)
                pcClient.sendGlfwKey(258, true)
                uiHandler.postDelayed({
                    pcClient.sendGlfwKey(258, false)
                    pcClient.sendGlfwKey(342, false)
                }, 60L)
            }
            .setOnDismissListener { enableImmersiveMode() }
            .create()

        input.setOnEditorActionListener { _, actionId, event ->
            val isSend = actionId == EditorInfo.IME_ACTION_SEND ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isSend) {
                pcClient.sendText(input.text.toString(), pressEnter = true)
                dialog.dismiss()
                true
            } else false
        }

        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun showPcControlTuningDialog() {
        val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(10))
        }

        val modeSwitch = Switch(this).apply {
            text = "Chế độ Chạm trực tiếp (Tắt = Trackpad)"
            isChecked = touchView.directTouchMode
        }
        box.addView(modeSwitch)

        val sensLabel = TextView(this).apply {
            text = String.format(Locale.US, "Tốc độ chuột Trackpad: %.2fx", touchView.mouseSensitivity)
            setPadding(0, dp(10), 0, dp(4))
        }
        val sensSeek = SeekBar(this).apply {
            max = 250
            progress = ((touchView.mouseSensitivity - 0.5f) * 100f).toInt().coerceIn(0, 250)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = 0.5f + p / 100f
                    sensLabel.text = String.format(Locale.US, "Tốc độ chuột Trackpad: %.2fx", v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(sensLabel)
        box.addView(sensSeek)

        val qualLabel = TextView(this).apply {
            text = "Chất lượng nén JPEG: $streamQuality% (FPS: ${pcClient.currentFps})"
            setPadding(0, dp(10), 0, dp(4))
        }
        val qualSeek = SeekBar(this).apply {
            max = 65
            progress = (streamQuality - 30).coerceIn(0, 65)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    qualLabel.text = "Chất lượng nén JPEG: ${30 + p}%"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(qualLabel)
        box.addView(qualSeek)

        val scalePctInit = (streamScale * 100).toInt().coerceIn(40, 100)
        val scaleLabel = TextView(this).apply {
            text = "Độ phân giải truyền: $scalePctInit%"
            setPadding(0, dp(10), 0, dp(4))
        }
        val scaleSeek = SeekBar(this).apply {
            max = 60
            progress = scalePctInit - 40
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    scaleLabel.text = "Độ phân giải truyền: ${40 + p}%"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(scaleLabel)
        box.addView(scaleSeek)

        AlertDialog.Builder(this)
            .setTitle("Tinh chỉnh PC Remote")
            .setView(box)
            .setPositiveButton("Áp dụng") { _, _ ->
                touchView.directTouchMode = modeSwitch.isChecked
                touchView.mouseSensitivity = 0.5f + sensSeek.progress / 100f
                streamQuality = 30 + qualSeek.progress
                streamScale = (40 + scaleSeek.progress) / 100f
                prefs.edit()
                    .putBoolean("pc_direct_touch", touchView.directTouchMode)
                    .putFloat("pc_mouse_sens", touchView.mouseSensitivity)
                    .putInt("pc_quality", streamQuality)
                    .putFloat("pc_scale", streamScale)
                    .apply()
                pcClient.sendStreamConfig(streamQuality, streamScale, streamFps)
                Toast.makeText(this, "Đã cập nhật cấu hình PC Remote", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Đóng", null)
            .setOnDismissListener { enableImmersiveMode() }
            .show()
    }

    private fun buildStatusLogPanel(): LinearLayout {
        val d = resources.displayMetrics.density
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EBFAFCFF"))
                cornerRadius = 14f * d
                setStroke((1.5f * d).toInt(), Color.parseColor("#38BDF8"))
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val title = TextView(this).apply {
            text = "HINA PC REMOTE • NHẬT KÝ KẾT NỐI"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0284C7"))
            setPadding(0, 0, 0, dp(6))
        }
        logText = TextView(this).apply {
            text = "Đang khởi tạo luồng kết nối PC...\n"
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#0F172A"))
        }
        panel.addView(title)
        panel.addView(ScrollView(this).apply { addView(logText) })
        return panel
    }

    private fun appendLog(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        logText.append("[$ts] $line\n")
    }

    override fun onPause() {
        customButtons.releaseAllPressedKeys()
        super.onPause()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        customButtons.releaseAllPressedKeys()
        floatingMenu.release()
        pcClient.close()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customButtons.isEditing) {
            customButtons.finishEditor()
            return
        }
        pcClient.sendGlfwKey(256, true)
        uiHandler.postDelayed({ pcClient.sendGlfwKey(256, false) }, 50L)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    private class PcScreenCanvasView(context: Context) : View(context) {
        @Volatile
        private var currentBitmap: Bitmap? = null
        val drawnRect = RectF()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        fun updateFrame(bmp: Bitmap) {
            post {
                val old = currentBitmap
                currentBitmap = bmp
                invalidate()
                if (old != null && old !== bmp && !old.isRecycled) {
                    old.recycle()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            val bmp = currentBitmap ?: return
            if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return

            val vw = width.toFloat()
            val vh = height.toFloat()
            val scale = minOf(vw / bmp.width, vh / bmp.height)
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = (vw - dw) / 2f
            val top = (vh - dh) / 2f
            drawnRect.set(left, top, left + dw, top + dh)
            canvas.drawBitmap(bmp, null, drawnRect, paint)
        }
    }
}

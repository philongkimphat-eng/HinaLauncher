package com.hinalauncher.indie2d

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.hinalauncher.HinaFloatingMenu
import com.hinalauncher.ScreenTranslatorOverlay
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

class IndieHudController(
    private val activity: Activity,
    private val root: FrameLayout,
    private val gameKey: String,
    private val gameTitle: String,
    private val host: Host
) {

    interface Host {
        fun onSendKey(keyCode: Int, down: Boolean)
        fun onExitConfirmed()
        fun onApplyImmersive()
    }

    companion object {
        private const val PREF_NAME = "hina_indie_hud"
        private const val KEY_KEEP_SCREEN = "keep_screen_on"
        private const val KEY_BUTTONS_VISIBLE = "buttons_visible"
        private const val KEY_HAPTIC = "haptic_enabled"
        private const val KEY_DPAD_8WAY = "dpad_8way"
        private const val KEY_DPAD_SIZE = "dpad_size_dp"
        private const val KEY_DPAD_ALPHA = "dpad_alpha"
        private const val KEY_DPAD_X = "dpad_x_ratio"
        private const val KEY_DPAD_Y = "dpad_y_ratio"
    }

    data class KeyOption(val code: Int, val name: String, val defaultLabel: String)

    data class IndieButtonConfig(
        val id: String,
        val label: String,
        val keyCode: Int,
        val xRatio: Float,
        val yRatio: Float,
        val sizeDp: Int = 54,
        val alpha: Float = 0.80f,
        val toggleMode: Boolean = false,
        val primary: Boolean = false
    )

    private val prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private val density = activity.resources.displayMetrics.density
    private fun px(dp: Int): Int = (dp * density + 0.5f).toInt()
    private fun dpF(dp: Float): Float = dp * density

    private val safeGameKey = gameKey.ifBlank { "default" }
        .replace(Regex("[^A-Za-z0-9_.-]"), "_")
    private val translatorOverlay = ScreenTranslatorOverlay(
        activity = activity,
        root = root,
        gameKey = safeGameKey,
        onApplyImmersive = { host.onApplyImmersive() }
    )
    private val buttonsPrefKey = "buttons_$safeGameKey"
    private val dpadXKey = "${KEY_DPAD_X}_$safeGameKey"
    private val dpadYKey = "${KEY_DPAD_Y}_$safeGameKey"

    private val buttonsLayer = FrameLayout(activity)
    private val dpadView: SlideDpadView
    private val statusPill: TextView
    private val editBanner: LinearLayout
    private val floatingMenu: HinaFloatingMenu

    private var viewportW = 0
    private var viewportH = 0

    private val buttonConfigs = mutableListOf<IndieButtonConfig>()
    private val buttonViews = mutableMapOf<String, TextView>()
    private val heldToggleIds = mutableSetOf<String>()
    private val pressedKeyCounts = mutableMapOf<Int, Int>()

    private var buttonsVisible: Boolean = prefs.getBoolean(KEY_BUTTONS_VISIBLE, true)
    private var editMode: Boolean = false
    private var keepScreenOn: Boolean = prefs.getBoolean(KEY_KEEP_SCREEN, true)
    private var hapticEnabled: Boolean = prefs.getBoolean(KEY_HAPTIC, true)
    private var dpad8Way: Boolean = prefs.getBoolean(KEY_DPAD_8WAY, false)
    private var dpadSizeDp: Int = prefs.getInt(KEY_DPAD_SIZE, 136).coerceIn(104, 176)
    private var dpadAlpha: Float = prefs.getFloat(KEY_DPAD_ALPHA, 0.80f).coerceIn(0.30f, 1f)
    private var dpadXRatio: Float = prefs.getFloat(dpadXKey, 0.03f).coerceIn(0f, 1f)
    private var dpadYRatio: Float = prefs.getFloat(dpadYKey, 0.88f).coerceIn(0f, 1f)

    private var sprintHeld = false
    private var isMuted = false
    private var savedVolume = -1

    private val keyOptions: List<KeyOption> = buildList {
        add(KeyOption(KeyEvent.KEYCODE_Z, "Z (Xác nhận / OK)", "Z"))
        add(KeyOption(KeyEvent.KEYCODE_X, "X (Hủy / Menu)", "X"))
        add(KeyOption(KeyEvent.KEYCODE_SHIFT_LEFT, "Shift (Chạy nhanh)", "SHFT"))
        add(KeyOption(KeyEvent.KEYCODE_ESCAPE, "ESC (Menu / Hủy)", "ESC"))
        add(KeyOption(KeyEvent.KEYCODE_ENTER, "Enter (OK)", "ENT"))
        add(KeyOption(KeyEvent.KEYCODE_SPACE, "Space (OK)", "SPC"))
        add(KeyOption(KeyEvent.KEYCODE_Q, "Q (Trang trước / L)", "Q"))
        add(KeyOption(KeyEvent.KEYCODE_W, "W (Trang sau / R)", "W"))
        add(KeyOption(KeyEvent.KEYCODE_C, "C (Phụ / OK)", "C"))
        add(KeyOption(KeyEvent.KEYCODE_A, "A", "A"))
        add(KeyOption(KeyEvent.KEYCODE_S, "S", "S"))
        add(KeyOption(KeyEvent.KEYCODE_D, "D", "D"))
        add(KeyOption(KeyEvent.KEYCODE_CTRL_LEFT, "Ctrl trái (Xuyên tường/Debug)", "CTRL"))
        add(KeyOption(KeyEvent.KEYCODE_F12, "F12 (Reset về Title)", "F12"))
        add(KeyOption(KeyEvent.KEYCODE_F1, "F1 (Cấu hình MKXP)", "F1"))
        add(KeyOption(KeyEvent.KEYCODE_DPAD_UP, "Mũi tên Lên (↑)", "↑"))
        add(KeyOption(KeyEvent.KEYCODE_DPAD_DOWN, "Mũi tên Xuống (↓)", "↓"))
        add(KeyOption(KeyEvent.KEYCODE_DPAD_LEFT, "Mũi tên Trái (←)", "←"))
        add(KeyOption(KeyEvent.KEYCODE_DPAD_RIGHT, "Mũi tên Phải (→)", "→"))
        for (c in 'B'..'Y') {
            val code = KeyEvent.KEYCODE_A + (c - 'A')
            if (none { it.code == code }) add(KeyOption(code, "Phím $c", c.toString()))
        }
        for (n in 0..9) {
            add(KeyOption(KeyEvent.KEYCODE_0 + n, "Phím số $n", n.toString()))
        }
    }

    init {
        root.addView(
            buttonsLayer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        dpadView = SlideDpadView(activity)
        attachDpadEditDrag(dpadView)

        statusPill = TextView(activity).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(px(10), px(4), px(10), px(4))
            visibility = View.GONE
            elevation = px(7).toFloat()
            setOnClickListener { setSprintHeld(false) }
        }
        root.addView(
            statusPill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = px(10)
                marginStart = px(12)
            }
        )

        editBanner = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg("#E60F172A", 14f, "#38BDF8", 1.5f)
            setPadding(px(12), px(5), px(8), px(5))
            visibility = View.GONE
            elevation = px(9).toFloat()

            addView(TextView(activity).apply {
                text = "Kéo D-Pad / nút để đặt vị trí • Chạm nút để Sửa/Xóa"
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, 0, px(10), 0)
            })
            addView(TextView(activity).apply {
                text = "XONG"
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = cardBg("#0EA5E9", 9f, "#BAE6FD", 1f)
                setPadding(px(10), px(4), px(10), px(4))
                setOnClickListener { setEditMode(false) }
            })
        }
        root.addView(
            editBanner,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = px(10) }
        )

        floatingMenu = HinaFloatingMenu(
            ctx = activity,
            root = root,
            onToggleButtons = { toggleButtonsVisible() },
            onOpenEditor = { openSettingsDialog() },
            onPressF3 = { tapKey(KeyEvent.KEYCODE_ESCAPE, 80L) },
            onToggleLog = { toggleSprint() },
            onExitGame = { openExitConfirm() },
            thirdTileLabel = "Menu",
            thirdTileGlyph = "ESC",
            extraTileLabel = "Reset",
            extraTileGlyph = "F12",
            onExtraTileClick = { confirmResetGame() },
            hideTileLabelOn = "Ẩn nút",
            hideTileLabelOff = "Hiện nút",
            initialButtonsShown = buttonsVisible,
            logTileLabelOn = "Chạy ON",
            logTileLabelOff = "Chạy",
            logTileGlyph = "»",
            initialLogShown = false,
            logDotWhenOn = true,
            closeOnToggleButtons = true,
            closeOnToggleLog = true,
            closeOnThirdTile = true,
            closeOnExtraTile = true
        )

        loadButtons()
        applyKeepScreenOn()
        renderControls()

        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            onViewportChanged(r - l, b - t)
        }
        root.post { onViewportChanged(root.width, root.height) }
    }

    private fun onViewportChanged(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == viewportW && h == viewportH) return
        viewportW = w
        viewportH = h
        floatingMenu.setViewportSize(w, h)
        layoutControls()
    }

    fun pauseAutomation() {
        translatorOverlay.pause()
        setSprintHeld(false)
        releaseAllKeys()
    }

    fun release() {
        pauseAutomation()
        handler.removeCallbacksAndMessages(null)
        restoreVolumeIfMuted()
        translatorOverlay.release()
        floatingMenu.release()
    }

    private fun pressKey(code: Int) {
        val prev = pressedKeyCounts[code] ?: 0
        pressedKeyCounts[code] = prev + 1
        if (prev == 0) host.onSendKey(code, true)
    }

    private fun releaseKey(code: Int) {
        val prev = pressedKeyCounts[code] ?: return
        if (prev <= 1) {
            pressedKeyCounts.remove(code)
            host.onSendKey(code, false)
        } else {
            pressedKeyCounts[code] = prev - 1
        }
    }

    private fun releaseAllKeys() {
        dpadView.resetDirectionsWithoutEmit()
        val activeCodes = pressedKeyCounts.keys.toList()
        pressedKeyCounts.clear()
        heldToggleIds.clear()
        sprintHeld = false
        for (c in activeCodes) {
            host.onSendKey(c, false)
        }
        floatingMenu.syncLogVisible(false)
        refreshStatusPill()
        buttonViews.forEach { (id, v) ->
            styleOverlayButton(v, buttonConfigs.firstOrNull { it.id == id }, active = false)
        }
    }

    private fun tapKey(code: Int, holdMs: Long) {
        pressKey(code)
        handler.postDelayed({ releaseKey(code) }, holdMs)
    }

    private fun toggleSprint(): Boolean {
        setSprintHeld(!sprintHeld)
        return sprintHeld
    }

    private fun setSprintHeld(enable: Boolean) {
        if (enable == sprintHeld) return
        sprintHeld = enable
        if (enable) pressKey(KeyEvent.KEYCODE_SHIFT_LEFT) else releaseKey(KeyEvent.KEYCODE_SHIFT_LEFT)
        floatingMenu.syncLogVisible(sprintHeld)
        refreshStatusPill()
    }

    private fun refreshStatusPill() {
        if (sprintHeld) {
            statusPill.text = "» ĐANG CHẠY (SHIFT)  ✕"
            statusPill.background = cardBg("#D90284C7", 12f, "#BAE6FD", 1.2f)
            statusPill.visibility = View.VISIBLE
        } else {
            statusPill.visibility = View.GONE
        }
    }

    fun openExitConfirm() {
        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(16), px(14), px(16), px(14))
        }
        shell.addView(TextView(activity).apply {
            text = "Thoát game?"
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
        })
        shell.addView(TextView(activity).apply {
            text = "$gameTitle — nhớ lưu game trước khi thoát nhé."
            textSize = 11f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, px(4), 0, px(12))
        })

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        lateinit var dialog: AlertDialog
        row.addView(dialogPill("Ở lại", "#E0F2FE", "#0369A1", "#7DD3FC") {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) }
        })
        row.addView(dialogPill("Thoát game", "#FEE2E2", "#B91C1C", "#FCA5A5") {
            dialog.dismiss()
            pauseAutomation()
            restoreVolumeIfMuted()
            host.onExitConfirmed()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginStart = px(6) }
        })
        shell.addView(row)
        dialog = showModal(shell, maxWidthDp = 310)
    }

    private fun confirmResetGame() {
        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(16), px(14), px(16), px(14))
        }
        shell.addView(TextView(activity).apply {
            text = "Reset về màn hình Title (F12)?"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
        })
        shell.addView(TextView(activity).apply {
            text = "Tiến trình chưa Save sẽ bị mất."
            textSize = 11f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, px(4), 0, px(12))
        })

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        lateinit var dialog: AlertDialog
        row.addView(dialogPill("Hủy", "#E0F2FE", "#0369A1", "#7DD3FC") {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) }
        })
        row.addView(dialogPill("Reset", "#FEF3C7", "#92400E", "#FCD34D") {
            dialog.dismiss()
            tapKey(KeyEvent.KEYCODE_F12, 120L)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginStart = px(6) }
        })
        shell.addView(row)
        dialog = showModal(shell, maxWidthDp = 310)
    }

    private fun openSettingsDialog() {
        val scroll = ScrollView(activity).apply { isVerticalScrollBarEnabled = true }
        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(14), px(12), px(14), px(12))
        }
        scroll.addView(shell)
        lateinit var dialog: AlertDialog

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, px(8))
        }
        header.addView(TextView(activity).apply {
            text = "Cài đặt Indie 2D & Phím ảo"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(activity).apply {
            text = "✕"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#64748B"))
            setPadding(px(8), px(2), px(4), px(2))
            setOnClickListener { dialog.dismiss() }
        })
        shell.addView(header)

        // D-Pad mode
        shell.addView(sectionLabel("D-Pad trượt ngón tay"))
        val dirRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(6) }
        }
        lateinit var d4Chip: TextView
        lateinit var d8Chip: TextView
        d4Chip = chipView("4 hướng (Chuẩn RPG)", !dpad8Way) {
            dpad8Way = false
            prefs.edit().putBoolean(KEY_DPAD_8WAY, false).apply()
            styleChip(d4Chip, true)
            styleChip(d8Chip, false)
        }
        d8Chip = chipView("8 hướng (Chéo)", dpad8Way) {
            dpad8Way = true
            prefs.edit().putBoolean(KEY_DPAD_8WAY, true).apply()
            styleChip(d4Chip, false)
            styleChip(d8Chip, true)
        }
        dirRow.addView(d4Chip, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginEnd = px(4) })
        dirRow.addView(d8Chip, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginStart = px(4) })
        shell.addView(dirRow)

        val sizeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(6) }
        }
        val dpadSizes = listOf(116 to "D-Pad nhỏ", 136 to "D-Pad vừa", 158 to "D-Pad lớn")
        val sizeChips = mutableListOf<Pair<Int, TextView>>()
        dpadSizes.forEachIndexed { idx, (dp, label) ->
            val tv = chipView(label, dpadSizeDp == dp) {
                dpadSizeDp = dp
                prefs.edit().putInt(KEY_DPAD_SIZE, dp).apply()
                sizeChips.forEach { (s, v) -> styleChip(v, s == dpadSizeDp) }
                renderControls()
            }
            sizeChips.add(dp to tv)
            sizeRow.addView(tv, LinearLayout.LayoutParams(0, px(28), 1f).apply {
                if (idx < dpadSizes.lastIndex) marginEnd = px(4)
            })
        }
        shell.addView(sizeRow)

        // API 24-safe alpha SeekBar (0..70 offset +30 => 30%..100%)
        val dpadPct = (dpadAlpha * 100f).toInt().coerceIn(30, 100)
        val alphaLabel = sectionLabel("Độ mờ D-Pad: $dpadPct%")
        shell.addView(alphaLabel)
        shell.addView(SeekBar(activity).apply {
            max = 70
            progress = dpadPct - 30
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    val pct = p + 30
                    dpadAlpha = pct / 100f
                    alphaLabel.text = "Độ mờ D-Pad: $pct%"
                    dpadView.alpha = if (editMode) 1f else dpadAlpha
                    prefs.edit().putFloat(KEY_DPAD_ALPHA, dpadAlpha).apply()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        })

        // Ô dịch màn hình
        shell.addView(dialogPill(
            if (translatorOverlay.isVisible) "Tắt ô dịch màn hình" else "Bật ô dịch màn hình (Offline)",
            if (translatorOverlay.isVisible) "#059669" else "#0EA5E9",
            "#FFFFFF",
            "#BAE6FD"
        ) {
            translatorOverlay.toggle()
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(34)
            ).apply { bottomMargin = px(8) }
        })

        // Tiện ích
        shell.addView(sectionLabel("Tiện ích chơi"))
        val utilRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        lateinit var hapBtn: TextView
        hapBtn = chipView(if (hapticEnabled) "Rung: Bật" else "Rung: Tắt", hapticEnabled) {
            hapticEnabled = !hapticEnabled
            prefs.edit().putBoolean(KEY_HAPTIC, hapticEnabled).apply()
            hapBtn.text = if (hapticEnabled) "Rung: Bật" else "Rung: Tắt"
            styleChip(hapBtn, hapticEnabled)
        }
        lateinit var muteBtn: TextView
        muteBtn = chipView(if (isMuted) "Đã tắt tiếng" else "Âm: Bật", isMuted) {
            toggleMute()
            muteBtn.text = if (isMuted) "Đã tắt tiếng" else "Âm: Bật"
            styleChip(muteBtn, isMuted)
        }
        lateinit var scrBtn: TextView
        scrBtn = chipView(if (keepScreenOn) "Sáng: Bật" else "Sáng: Tắt", keepScreenOn) {
            keepScreenOn = !keepScreenOn
            prefs.edit().putBoolean(KEY_KEEP_SCREEN, keepScreenOn).apply()
            applyKeepScreenOn()
            scrBtn.text = if (keepScreenOn) "Sáng: Bật" else "Sáng: Tắt"
            styleChip(scrBtn, keepScreenOn)
        }
        utilRow.addView(hapBtn, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginEnd = px(4) })
        utilRow.addView(muteBtn, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginEnd = px(4) })
        utilRow.addView(scrBtn, LinearLayout.LayoutParams(0, px(30), 1f))
        shell.addView(utilRow)

        // Nút phím ảo
        shell.addView(sectionLabel("Nút hành động (${buttonConfigs.size} nút)"))
        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(6) }
        }
        btnRow.addView(dialogPill("+ Thêm nút", "#0EA5E9", "#FFFFFF", "#0284C7") {
            dialog.dismiss()
            openButtonEditorDialog(null)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(4) }
        })
        btnRow.addView(dialogPill("Sắp xếp / Sửa", "#E0F2FE", "#0369A1", "#7DD3FC") {
            dialog.dismiss()
            if (!buttonsVisible) {
                buttonsVisible = true
                prefs.edit().putBoolean(KEY_BUTTONS_VISIBLE, true).apply()
                floatingMenu.syncButtonsVisible(true)
            }
            setEditMode(true)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginStart = px(4) }
        })
        shell.addView(btnRow)

        val presetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        presetRow.addView(dialogPill("+ Nút phụ Q / W", "#F0F9FF", "#0369A1", "#BAE6FD") {
            addExtraQwButtons()
            dialog.dismiss()
            Toast.makeText(activity, "Đã thêm Q và W (kéo thả để chỉnh vị trí).", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(32), 1.15f).apply { marginEnd = px(4) }
        })
        presetRow.addView(dialogPill("Khôi phục mặc định", "#FEF2F2", "#B91C1C", "#FECACA") {
            resetLayoutToDefaults()
            dialog.dismiss()
            Toast.makeText(activity, "Đã khôi phục bố cục nút mặc định.", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(32), 1f).apply { marginStart = px(4) }
        })
        shell.addView(presetRow)

        dialog = showModal(scroll, maxWidthDp = 420)
    }

    private fun openButtonEditorDialog(existing: IndieButtonConfig?) {
        var selectedKey = keyOptions.firstOrNull { it.code == existing?.keyCode } ?: keyOptions.first()
        var sizeDp = existing?.sizeDp ?: 54
        var alphaPct = ((existing?.alpha ?: 0.80f) * 100f).toInt().coerceIn(30, 100)
        var toggleMode = existing?.toggleMode ?: false

        val scroll = ScrollView(activity)
        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(14), px(12), px(14), px(12))
        }
        scroll.addView(shell)

        shell.addView(TextView(activity).apply {
            text = if (existing == null) "Thêm nút phím ảo" else "Sửa nút: ${existing.label}"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            setPadding(0, 0, 0, px(8))
        })

        shell.addView(sectionLabel("Chữ hiển thị"))
        val labelInput = EditText(activity).apply {
            setText(existing?.label ?: selectedKey.defaultLabel)
            textSize = 13f
            setTextColor(Color.parseColor("#0F172A"))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            background = cardBg("#F8FAFC", 9f, "#93C5FD", 1.1f)
            setPadding(px(10), px(6), px(10), px(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(36)
            ).apply { bottomMargin = px(8) }
        }
        shell.addView(labelInput)

        shell.addView(sectionLabel("Phím ánh xạ"))
        val keyPicker = TextView(activity).apply {
            text = "${selectedKey.name}  ▾"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0369A1"))
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg("#F0F9FF", 9f, "#7DD3FC", 1.2f)
            setPadding(px(10), px(6), px(10), px(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(36)
            ).apply { bottomMargin = px(8) }
        }
        keyPicker.setOnClickListener {
            val names = keyOptions.map { it.name }.toTypedArray()
            AlertDialog.Builder(activity)
                .setTitle("Chọn phím")
                .setItems(names) { _, which ->
                    val prevDef = selectedKey.defaultLabel
                    selectedKey = keyOptions[which]
                    keyPicker.text = "${selectedKey.name}  ▾"
                    val cur = labelInput.text.toString().trim()
                    if (cur.isEmpty() || cur == prevDef) labelInput.setText(selectedKey.defaultLabel)
                }
                .setOnDismissListener { host.onApplyImmersive() }
                .show()
        }
        shell.addView(keyPicker)

        shell.addView(sectionLabel("Chế độ bấm"))
        val modeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }
        lateinit var holdChip: TextView
        lateinit var toggleChip: TextView
        holdChip = chipView("Nhấn giữ thường", !toggleMode) {
            toggleMode = false
            styleChip(holdChip, true)
            styleChip(toggleChip, false)
        }
        toggleChip = chipView("Bật / Tắt (Toggle)", toggleMode) {
            toggleMode = true
            styleChip(holdChip, false)
            styleChip(toggleChip, true)
        }
        modeRow.addView(holdChip, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginEnd = px(4) })
        modeRow.addView(toggleChip, LinearLayout.LayoutParams(0, px(30), 1f).apply { marginStart = px(4) })
        shell.addView(modeRow)

        shell.addView(sectionLabel("Kích thước"))
        val sizeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }
        val sizes = listOf(42 to "Nhỏ", 54 to "Vừa", 64 to "Lớn")
        val sizeChips = mutableListOf<Pair<Int, TextView>>()
        sizes.forEachIndexed { idx, (dp, name) ->
            val tv = chipView(name, sizeDp == dp) {
                sizeDp = dp
                sizeChips.forEach { (s, v) -> styleChip(v, s == sizeDp) }
            }
            sizeChips.add(dp to tv)
            sizeRow.addView(tv, LinearLayout.LayoutParams(0, px(28), 1f).apply {
                if (idx < sizes.lastIndex) marginEnd = px(4)
            })
        }
        shell.addView(sizeRow)

        val alphaLabel = sectionLabel("Độ mờ: $alphaPct%")
        shell.addView(alphaLabel)
        shell.addView(SeekBar(activity).apply {
            max = 70
            progress = alphaPct - 30
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    alphaPct = p + 30
                    alphaLabel.text = "Độ mờ: $alphaPct%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        })

        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        lateinit var dialog: AlertDialog
        if (existing != null) {
            footer.addView(dialogPill("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
                if (heldToggleIds.remove(existing.id)) releaseKey(existing.keyCode)
                buttonConfigs.removeAll { it.id == existing.id }
                saveButtons()
                renderControls()
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(34), 0.8f).apply { marginEnd = px(4) }
            })
        }
        footer.addView(dialogPill("Hủy", "#F1F5F9", "#334155", "#CBD5E1") {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 0.8f).apply {
                marginStart = if (existing != null) px(2) else 0
                marginEnd = px(4)
            }
        })
        footer.addView(dialogPill("Lưu", "#0EA5E9", "#FFFFFF", "#0284C7") {
            val lbl = labelInput.text.toString().trim().ifEmpty { selectedKey.defaultLabel }.take(6)
            val cfg = IndieButtonConfig(
                id = existing?.id ?: UUID.randomUUID().toString(),
                label = lbl,
                keyCode = selectedKey.code,
                xRatio = existing?.xRatio ?: 0.72f,
                yRatio = existing?.yRatio ?: 0.56f,
                sizeDp = sizeDp,
                alpha = alphaPct / 100f,
                toggleMode = toggleMode,
                primary = existing?.primary ?: (selectedKey.code == KeyEvent.KEYCODE_Z)
            )
            if (existing != null) {
                if (heldToggleIds.remove(existing.id)) releaseKey(existing.keyCode)
                val idx = buttonConfigs.indexOfFirst { it.id == existing.id }
                if (idx >= 0) buttonConfigs[idx] = cfg else buttonConfigs.add(cfg)
            } else {
                buttonConfigs.add(cfg)
                if (!buttonsVisible) {
                    buttonsVisible = true
                    prefs.edit().putBoolean(KEY_BUTTONS_VISIBLE, true).apply()
                    floatingMenu.syncButtonsVisible(true)
                }
            }
            saveButtons()
            renderControls()
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1.2f).apply { marginStart = px(2) }
        })
        shell.addView(footer)
        dialog = showModal(scroll, maxWidthDp = 390)
    }

    private fun defaultButtons(): List<IndieButtonConfig> = listOf(
        IndieButtonConfig("btn_z", "Z", KeyEvent.KEYCODE_Z, 0.94f, 0.86f, 64, 0.86f, false, true),
        IndieButtonConfig("btn_x", "X", KeyEvent.KEYCODE_X, 0.82f, 0.71f, 54, 0.82f, false, false),
        IndieButtonConfig("btn_shift", "SHFT", KeyEvent.KEYCODE_SHIFT_LEFT, 0.04f, 0.40f, 48, 0.78f, false, false)
    )

    private fun addExtraQwButtons() {
        val extras = listOf(
            IndieButtonConfig("btn_q", "Q", KeyEvent.KEYCODE_Q, 0.81f, 0.46f, 44, 0.78f, false, false),
            IndieButtonConfig("btn_w", "W", KeyEvent.KEYCODE_W, 0.91f, 0.46f, 44, 0.78f, false, false)
        )
        extras.forEach { p -> if (buttonConfigs.none { it.id == p.id }) buttonConfigs.add(p) }
        saveButtons()
        renderControls()
    }

    private fun resetLayoutToDefaults() {
        releaseAllKeys()
        dpadXRatio = 0.03f
        dpadYRatio = 0.88f
        dpadSizeDp = 136
        dpadAlpha = 0.80f
        prefs.edit()
            .putFloat(dpadXKey, dpadXRatio)
            .putFloat(dpadYKey, dpadYRatio)
            .putInt(KEY_DPAD_SIZE, dpadSizeDp)
            .putFloat(KEY_DPAD_ALPHA, dpadAlpha)
            .apply()
        buttonConfigs.clear()
        buttonConfigs.addAll(defaultButtons())
        saveButtons()
        renderControls()
    }

    private fun toggleButtonsVisible(): Boolean {
        buttonsVisible = !buttonsVisible
        prefs.edit().putBoolean(KEY_BUTTONS_VISIBLE, buttonsVisible).apply()
        if (!buttonsVisible) {
            releaseAllKeys()
            setEditMode(false)
        }
        buttonsLayer.visibility = if (buttonsVisible) View.VISIBLE else View.GONE
        return buttonsVisible
    }

    private fun setEditMode(enable: Boolean) {
        editMode = enable
        editBanner.visibility = if (enable) View.VISIBLE else View.GONE
        if (enable) releaseAllKeys()
        renderControls()
    }

    private fun renderControls() {
        buttonsLayer.removeAllViews()
        buttonViews.clear()
        buttonsLayer.visibility = if (buttonsVisible) View.VISIBLE else View.GONE

        // D-Pad trượt ngón tay
        val dSizePx = px(dpadSizeDp)
        dpadView.alpha = if (editMode) 1f else dpadAlpha
        dpadView.invalidate()
        buttonsLayer.addView(dpadView, FrameLayout.LayoutParams(dSizePx, dSizePx))

        // Các nút hành động
        for (cfg in buttonConfigs) {
            val sizePx = px(cfg.sizeDp)
            val tv = TextView(activity).apply {
                text = cfg.label
                textSize = when {
                    cfg.label.length >= 5 -> 9f
                    cfg.label.length >= 4 -> 10f
                    cfg.primary -> 16f
                    else -> 14f
                }
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                isSingleLine = true
                alpha = if (editMode) 1f else cfg.alpha
                elevation = px(6).toFloat()
            }
            styleOverlayButton(tv, cfg, active = heldToggleIds.contains(cfg.id))
            attachButtonTouch(tv, cfg)
            buttonsLayer.addView(tv, FrameLayout.LayoutParams(sizePx, sizePx))
            buttonViews[cfg.id] = tv
        }
        layoutControls()
    }

    private fun layoutControls() {
        if (viewportW <= 0 || viewportH <= 0) return

        val dSizePx = px(dpadSizeDp)
        val dMaxX = (viewportW - dSizePx).coerceAtLeast(0)
        val dMaxY = (viewportH - dSizePx).coerceAtLeast(0)
        dpadView.x = dpadXRatio.coerceIn(0f, 1f) * dMaxX
        dpadView.y = dpadYRatio.coerceIn(0f, 1f) * dMaxY

        for (cfg in buttonConfigs) {
            val view = buttonViews[cfg.id] ?: continue
            val sizePx = px(cfg.sizeDp)
            val maxX = (viewportW - sizePx).coerceAtLeast(0)
            val maxY = (viewportH - sizePx).coerceAtLeast(0)
            view.x = cfg.xRatio.coerceIn(0f, 1f) * maxX
            view.y = cfg.yRatio.coerceIn(0f, 1f) * maxY
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDpadEditDrag(view: SlideDpadView) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false

        view.setOnTouchListener { v, ev ->
            if (!editMode) {
                view.handlePlayTouch(ev)
            } else {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startX = v.x
                        startY = v.y
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downRawX
                        val dy = ev.rawY - downRawY
                        if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) moved = true
                        if (moved) {
                            val maxX = (viewportW - v.width).coerceAtLeast(0).toFloat()
                            val maxY = (viewportH - v.height).coerceAtLeast(0).toFloat()
                            v.x = (startX + dx).coerceIn(0f, maxX)
                            v.y = (startY + dy).coerceIn(0f, maxY)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (moved) {
                            val maxX = (viewportW - v.width).coerceAtLeast(1).toFloat()
                            val maxY = (viewportH - v.height).coerceAtLeast(1).toFloat()
                            dpadXRatio = (v.x / maxX).coerceIn(0f, 1f)
                            dpadYRatio = (v.y / maxY).coerceIn(0f, 1f)
                            prefs.edit()
                                .putFloat(dpadXKey, dpadXRatio)
                                .putFloat(dpadYKey, dpadYRatio)
                                .apply()
                        } else if (ev.actionMasked == MotionEvent.ACTION_UP) {
                            Toast.makeText(activity, "Kéo D-Pad để đổi chỗ • Chỉnh cỡ/hướng trong Cài đặt.", Toast.LENGTH_SHORT).show()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachButtonTouch(view: TextView, cfg: IndieButtonConfig) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false

        view.setOnTouchListener { v, ev ->
            if (editMode) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startX = v.x
                        startY = v.y
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downRawX
                        val dy = ev.rawY - downRawY
                        if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) moved = true
                        if (moved) {
                            val maxX = (viewportW - v.width).coerceAtLeast(0).toFloat()
                            val maxY = (viewportH - v.height).coerceAtLeast(0).toFloat()
                            v.x = (startX + dx).coerceIn(0f, maxX)
                            v.y = (startY + dy).coerceIn(0f, maxY)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (moved) {
                            val maxX = (viewportW - v.width).coerceAtLeast(1).toFloat()
                            val maxY = (viewportH - v.height).coerceAtLeast(1).toFloat()
                            val idx = buttonConfigs.indexOfFirst { it.id == cfg.id }
                            if (idx >= 0) {
                                buttonConfigs[idx] = buttonConfigs[idx].copy(
                                    xRatio = (v.x / maxX).coerceIn(0f, 1f),
                                    yRatio = (v.y / maxY).coerceIn(0f, 1f)
                                )
                                saveButtons()
                            }
                        } else if (ev.actionMasked == MotionEvent.ACTION_UP) {
                            openButtonEditorDialog(buttonConfigs.firstOrNull { it.id == cfg.id } ?: cfg)
                        }
                        true
                    }
                    else -> false
                }
            } else {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        if (hapticEnabled) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        if (cfg.toggleMode) {
                            val nextActive = !heldToggleIds.contains(cfg.id)
                            if (nextActive) {
                                heldToggleIds.add(cfg.id)
                                pressKey(cfg.keyCode)
                            } else {
                                heldToggleIds.remove(cfg.id)
                                releaseKey(cfg.keyCode)
                            }
                            styleOverlayButton(view, cfg, active = nextActive)
                        } else {
                            styleOverlayButton(view, cfg, active = true)
                            pressKey(cfg.keyCode)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!cfg.toggleMode) {
                            releaseKey(cfg.keyCode)
                            styleOverlayButton(view, cfg, active = false)
                        }
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun styleOverlayButton(tv: TextView, cfg: IndieButtonConfig?, active: Boolean) {
        val fill = when {
            editMode -> "#B30284C7"
            active -> "#DD38BDF8"
            cfg?.primary == true -> "#CC0284C7"
            else -> "#990F172A"
        }
        val stroke = when {
            editMode -> "#FDE047"
            active -> "#FDE047"
            cfg?.primary == true -> "#E0F2FE"
            else -> "#7DD3FC"
        }
        tv.setTextColor(if (active && !editMode) Color.parseColor("#0F172A") else Color.WHITE)
        val radiusDp = (cfg?.sizeDp ?: 54) * 0.5f
        tv.background = cardBg(fill, radiusDp, stroke, if (active || editMode) 2.2f else 1.5f)
    }

    /** D-Pad tròn trượt mượt đa hướng, vẽ trực tiếp bằng Canvas (tách biệt hoàn toàn khỏi LinearLayout). */
    private inner class SlideDpadView(ctx: Context) : View(ctx) {
        private var activePointerId = MotionEvent.INVALID_POINTER_ID
        private var activeDirs = emptySet<Int>()

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#880F172A")
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dpF(1.6f)
            color = Color.parseColor("#AA7DD3FC")
        }
        private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#33FFFFFF")
        }
        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#CC38BDF8")
        }
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val arrowActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#0F172A")
        }
        private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#660F172A")
        }
        private val rect = RectF()
        private val path = Path()

        fun handlePlayTouch(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    activePointerId = ev.getPointerId(0)
                    updateFromPoint(ev.getX(0), ev.getY(0))
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                        val idx = ev.actionIndex
                        activePointerId = ev.getPointerId(idx)
                        updateFromPoint(ev.getX(idx), ev.getY(idx))
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val idx = ev.findPointerIndex(activePointerId)
                    if (idx >= 0) updateFromPoint(ev.getX(idx), ev.getY(idx))
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val upIdx = ev.actionIndex
                    if (ev.getPointerId(upIdx) == activePointerId) {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        applyDirections(emptySet())
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    applyDirections(emptySet())
                    return true
                }
            }
            return false
        }

        fun resetDirectionsWithoutEmit() {
            activePointerId = MotionEvent.INVALID_POINTER_ID
            activeDirs = emptySet()
            invalidate()
        }

        private fun updateFromPoint(x: Float, y: Float) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val radius = minOf(cx, cy)
            val dx = x - cx
            val dy = y - cy
            val dist = hypot(dx, dy)
            if (dist < radius * 0.19f) {
                applyDirections(emptySet())
                return
            }

            val next = if (dpad8Way) {
                val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
                when {
                    deg >= -22.5 && deg < 22.5 -> setOf(KeyEvent.KEYCODE_DPAD_RIGHT)
                    deg >= 22.5 && deg < 67.5 -> setOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN)
                    deg >= 67.5 && deg < 112.5 -> setOf(KeyEvent.KEYCODE_DPAD_DOWN)
                    deg >= 112.5 && deg < 157.5 -> setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN)
                    deg >= 157.5 || deg < -157.5 -> setOf(KeyEvent.KEYCODE_DPAD_LEFT)
                    deg >= -157.5 && deg < -112.5 -> setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP)
                    deg >= -112.5 && deg < -67.5 -> setOf(KeyEvent.KEYCODE_DPAD_UP)
                    else -> setOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP)
                }
            } else {
                if (abs(dx) >= abs(dy)) {
                    setOf(if (dx >= 0f) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
                } else {
                    setOf(if (dy >= 0f) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP)
                }
            }
            applyDirections(next)
        }

        private fun applyDirections(next: Set<Int>) {
            if (next == activeDirs) return
            val released = activeDirs - next
            val pressed = next - activeDirs
            activeDirs = next
            for (k in released) releaseKey(k)
            for (k in pressed) pressKey(k)
            if (hapticEnabled && pressed.isNotEmpty()) {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = minOf(cx, cy) - dpF(2.5f)

            ringPaint.color = Color.parseColor(if (editMode) "#FDE047" else "#AA7DD3FC")
            ringPaint.strokeWidth = dpF(if (editMode) 2.4f else 1.6f)
            bgPaint.color = Color.parseColor(if (editMode) "#AA0284C7" else "#880F172A")

            canvas.drawCircle(cx, cy, r, bgPaint)
            canvas.drawCircle(cx, cy, r, ringPaint)

            val armHalf = r * 0.30f
            val armPad = r * 0.08f
            val armRad = dpF(8f)

            // 4 nhánh chữ thập rõ ràng (UP, DOWN, LEFT, RIGHT)
            val upOn = KeyEvent.KEYCODE_DPAD_UP in activeDirs
            rect.set(cx - armHalf, cy - r + armPad, cx + armHalf, cy - armHalf * 0.45f)
            canvas.drawRoundRect(rect, armRad, armRad, if (upOn) activePaint else crossPaint)
            drawTriangle(canvas, cx, (rect.top + rect.bottom) * 0.5f, r * 0.11f, 0, upOn)

            val downOn = KeyEvent.KEYCODE_DPAD_DOWN in activeDirs
            rect.set(cx - armHalf, cy + armHalf * 0.45f, cx + armHalf, cy + r - armPad)
            canvas.drawRoundRect(rect, armRad, armRad, if (downOn) activePaint else crossPaint)
            drawTriangle(canvas, cx, (rect.top + rect.bottom) * 0.5f, r * 0.11f, 1, downOn)

            val leftOn = KeyEvent.KEYCODE_DPAD_LEFT in activeDirs
            rect.set(cx - r + armPad, cy - armHalf, cx - armHalf * 0.45f, cy + armHalf)
            canvas.drawRoundRect(rect, armRad, armRad, if (leftOn) activePaint else crossPaint)
            drawTriangle(canvas, (rect.left + rect.right) * 0.5f, cy, r * 0.11f, 2, leftOn)

            val rightOn = KeyEvent.KEYCODE_DPAD_RIGHT in activeDirs
            rect.set(cx + armHalf * 0.45f, cy - armHalf, cx + r - armPad, cy + armHalf)
            canvas.drawRoundRect(rect, armRad, armRad, if (rightOn) activePaint else crossPaint)
            drawTriangle(canvas, (rect.left + rect.right) * 0.5f, cy, r * 0.11f, 3, rightOn)

            canvas.drawCircle(cx, cy, r * 0.17f, centerPaint)
        }

        private fun drawTriangle(canvas: Canvas, x: Float, y: Float, s: Float, dir: Int, active: Boolean) {
            path.reset()
            when (dir) {
                0 -> { path.moveTo(x, y - s * 0.85f); path.lineTo(x - s, y + s * 0.65f); path.lineTo(x + s, y + s * 0.65f) } // Up
                1 -> { path.moveTo(x, y + s * 0.85f); path.lineTo(x - s, y - s * 0.65f); path.lineTo(x + s, y - s * 0.65f) } // Down
                2 -> { path.moveTo(x - s * 0.85f, y); path.lineTo(x + s * 0.65f, y - s); path.lineTo(x + s * 0.65f, y + s) } // Left
                else -> { path.moveTo(x + s * 0.85f, y); path.lineTo(x - s * 0.65f, y - s); path.lineTo(x - s * 0.65f, y + s) } // Right
            }
            path.close()
            canvas.drawPath(path, if (active) arrowActivePaint else arrowPaint)
        }
    }

    private fun toggleMute() {
        val am = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (!isMuted) {
            savedVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            isMuted = true
        } else {
            restoreVolumeIfMuted()
        }
    }

    private fun restoreVolumeIfMuted() {
        if (!isMuted) return
        runCatching {
            val am = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (savedVolume >= 0) am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0)
        }
        isMuted = false
        savedVolume = -1
    }

    private fun applyKeepScreenOn() {
        if (keepScreenOn) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun loadButtons() {
        buttonConfigs.clear()
        val raw = prefs.getString(buttonsPrefKey, null)
        if (raw.isNullOrBlank()) {
            buttonConfigs.addAll(defaultButtons())
            return
        }
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                buttonConfigs.add(
                    IndieButtonConfig(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        label = o.optString("label", "KEY"),
                        keyCode = o.optInt("keyCode", KeyEvent.KEYCODE_Z),
                        xRatio = o.optDouble("xRatio", 0.85).toFloat(),
                        yRatio = o.optDouble("yRatio", 0.70).toFloat(),
                        sizeDp = o.optInt("sizeDp", 54).coerceIn(36, 76),
                        alpha = o.optDouble("alpha", 0.80).toFloat().coerceIn(0.30f, 1f),
                        toggleMode = o.optBoolean("toggleMode", false),
                        primary = o.optBoolean("primary", false)
                    )
                )
            }
        }
        if (buttonConfigs.isEmpty()) buttonConfigs.addAll(defaultButtons())
    }

    private fun saveButtons() {
        val arr = JSONArray()
        for (c in buttonConfigs) {
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("label", c.label)
                put("keyCode", c.keyCode)
                put("xRatio", c.xRatio.toDouble())
                put("yRatio", c.yRatio.toDouble())
                put("sizeDp", c.sizeDp)
                put("alpha", c.alpha.toDouble())
                put("toggleMode", c.toggleMode)
                put("primary", c.primary)
            })
        }
        prefs.edit().putString(buttonsPrefKey, arr.toString()).apply()
    }

    private fun showModal(content: View, maxWidthDp: Int): AlertDialog {
        val dialog = AlertDialog.Builder(activity).setView(content).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener { host.onApplyImmersive() }
        dialog.show()
        val w = minOf((activity.resources.displayMetrics.widthPixels * 0.78f).toInt(), px(maxWidthDp))
        dialog.window?.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        return dialog
    }

    private fun sectionLabel(text: String) = TextView(activity).apply {
        this.text = text
        textSize = 11f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#334155"))
        setPadding(0, px(2), 0, px(4))
    }

    private fun chipView(label: String, selected: Boolean, onClick: () -> Unit) = TextView(activity).apply {
        text = label
        textSize = 10f
        gravity = Gravity.CENTER
        isSingleLine = true
        setTypeface(null, Typeface.BOLD)
        styleChip(this, selected)
        setOnClickListener { onClick() }
    }

    private fun styleChip(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setTextColor(Color.WHITE)
            tv.background = cardBg("#0EA5E9", 8f, "#0284C7", 1.1f)
        } else {
            tv.setTextColor(Color.parseColor("#334155"))
            tv.background = cardBg("#F1F5F9", 8f, "#CBD5E1", 1f)
        }
    }

    private fun dialogPill(label: String, fill: String, fg: String, stroke: String, onClick: () -> Unit) =
        TextView(activity).apply {
            text = label
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(fg))
            background = cardBg(fill, 9f, stroke, 1.1f)
            setOnClickListener { onClick() }
        }

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * density
            setStroke((strokeDp * density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
}

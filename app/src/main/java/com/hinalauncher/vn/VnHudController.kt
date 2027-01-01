package com.hinalauncher.vn

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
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

class VnHudController(
    private val activity: Activity,
    private val root: FrameLayout,
    private val gameKey: String,
    private val gameTitle: String,
    private val onTapCenter: () -> Unit,
    private val onRightClick: () -> Unit,
    private val onSendKey: (keyCode: Int, down: Boolean) -> Unit,
    private val onExitConfirmed: () -> Unit,
    private val onApplyImmersive: () -> Unit,
    private val extraActionLabel: String? = null,
    private val onExtraAction: (() -> Unit)? = null
) {

    companion object {
        const val ACTION_TAP_CENTER = -1
        const val ACTION_RIGHT_CLICK = -2

        private const val PREF_NAME = "hina_vn_hud"
        private const val KEY_AUTO_INTERVAL = "auto_interval_ms"
        private const val KEY_AUTO_MODE = "auto_mode"         // 0=Tap, 1=Enter, 2=Space
        private const val KEY_SKIP_MODE = "skip_mode"         // 0=Hold Ctrl, 1=Rapid Tap
        private const val KEY_KEEP_SCREEN = "keep_screen_on"
        private const val KEY_BUTTONS_VISIBLE = "buttons_visible"

        private val AUTO_INTERVALS_MS = listOf(800L, 1200L, 1800L, 2500L, 3500L, 5000L, 7000L, 10000L)
    }

    data class KeyOption(val code: Int, val name: String, val defaultLabel: String)

    data class VnButtonConfig(
        val id: String,
        val label: String,
        val keyCode: Int,
        val xRatio: Float,
        val yRatio: Float,
        val sizeDp: Int = 46,
        val alpha: Float = 0.78f,
        val toggleMode: Boolean = false
    )

    private val prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private val density = activity.resources.displayMetrics.density
    private fun px(dp: Int): Int = (dp * density + 0.5f).toInt()

    private val safeGameKey = gameKey.ifBlank { "default" }
        .replace(Regex("[^A-Za-z0-9_.-]"), "_")
    private val translatorOverlay = ScreenTranslatorOverlay(
        activity = activity,
        root = root,
        gameKey = safeGameKey,
        onApplyImmersive = { onApplyImmersive() }
    )
    private val buttonsPrefKey = "buttons_$safeGameKey"

    private val buttonsLayer = FrameLayout(activity)
    private val statusPill: TextView
    private val editBanner: LinearLayout
    private val floatingMenu: HinaFloatingMenu

    private var viewportW = 0
    private var viewportH = 0

    private val buttonConfigs = mutableListOf<VnButtonConfig>()
    private val buttonViews = mutableMapOf<String, TextView>()
    private val heldToggleIds = mutableSetOf<String>()

    private var buttonsVisible: Boolean = prefs.getBoolean(KEY_BUTTONS_VISIBLE, true)
    private var editMode: Boolean = false

    private var autoIntervalMs: Long = prefs.getLong(KEY_AUTO_INTERVAL, 2500L)
        .let { if (it in AUTO_INTERVALS_MS) it else 2500L }
    private var autoMode: Int = prefs.getInt(KEY_AUTO_MODE, 0).coerceIn(0, 2)
    private var skipMode: Int = prefs.getInt(KEY_SKIP_MODE, 0).coerceIn(0, 1)
    private var keepScreenOn: Boolean = prefs.getBoolean(KEY_KEEP_SCREEN, true)

    private var autoRunning = false
    private var skipRunning = false
    private var skipCtrlHeld = false
    private var dialogOpenCount = 0

    private var isMuted = false
    private var savedVolume = -1

    private val keyOptions: List<KeyOption> = buildList {
        add(KeyOption(KeyEvent.KEYCODE_ENTER, "Enter (Tiếp thoại)", "ENT"))
        add(KeyOption(KeyEvent.KEYCODE_SPACE, "Space (Tiếp thoại)", "SPC"))
        add(KeyOption(KeyEvent.KEYCODE_ESCAPE, "ESC (Menu / Hủy)", "ESC"))
        add(KeyOption(KeyEvent.KEYCODE_CTRL_LEFT, "Ctrl trái (Skip / Tua nhanh)", "CTRL"))
        add(KeyOption(KeyEvent.KEYCODE_SHIFT_LEFT, "Shift trái", "SHFT"))
        add(KeyOption(KeyEvent.KEYCODE_TAB, "Tab", "TAB"))
        add(KeyOption(KeyEvent.KEYCODE_DEL, "Backspace", "BKSP"))
        add(KeyOption(KeyEvent.KEYCODE_PAGE_UP, "Page Up (Thoại cũ / Backlog)", "PGUP"))
        add(KeyOption(KeyEvent.KEYCODE_PAGE_DOWN, "Page Down", "PGDN"))
        add(KeyOption(KeyEvent.KEYCODE_DPAD_UP, "Mũi tên Lên (↑)", "↑"))
        add(KeyOption(KeyEvent.KEYCODE_DPAD_DOWN, "Mũi tên Xuống (↓)", "↓"))
        add(KeyOption(KeyEvent.KEYCODE_DPAD_LEFT, "Mũi tên Trái (←)", "←"))
        add(KeyOption(KeyEvent.KEYCODE_DPAD_RIGHT, "Mũi tên Phải (→)", "→"))
        add(KeyOption(ACTION_TAP_CENTER, "Chạm giữa màn hình", "TAP"))
        add(KeyOption(ACTION_RIGHT_CLICK, "Chuột phải (R-Click)", "RCLK"))
        for (c in 'A'..'Z') {
            add(KeyOption(KeyEvent.KEYCODE_A + (c - 'A'), "Phím $c", c.toString()))
        }
        for (n in 0..9) {
            add(KeyOption(KeyEvent.KEYCODE_0 + n, "Phím số $n", n.toString()))
        }
        for (f in 1..12) {
            add(KeyOption(KeyEvent.KEYCODE_F1 + (f - 1), "Phím F$f", "F$f"))
        }
    }

    private val autoRunnable = object : Runnable {
        override fun run() {
            if (!autoRunning) return
            if (dialogOpenCount == 0 && !editMode) {
                when (autoMode) {
                    1 -> tapKey(KeyEvent.KEYCODE_ENTER)
                    2 -> tapKey(KeyEvent.KEYCODE_SPACE)
                    else -> onTapCenter()
                }
            }
            handler.postDelayed(this, autoIntervalMs)
        }
    }

    private val rapidSkipRunnable = object : Runnable {
        override fun run() {
            if (!skipRunning || skipMode != 1) return
            if (dialogOpenCount == 0 && !editMode) {
                onTapCenter()
            }
            handler.postDelayed(this, 110L)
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

        // Vien thuoc bao trang thai Auto / Skip o goc tren trai (1 cham de tat ngay)
        statusPill = TextView(activity).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(px(10), px(4), px(10), px(4))
            visibility = View.GONE
            elevation = px(7).toFloat()
            setOnClickListener {
                if (skipRunning) setSkipRunning(false)
                if (autoRunning) setAutoRunning(false)
            }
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

        // Thanh huong dan khi dang keo tha sua vi tri nut ao
        editBanner = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg("#E60F172A", 14f, "#38BDF8", 1.5f)
            setPadding(px(12), px(5), px(8), px(5))
            visibility = View.GONE
            elevation = px(9).toFloat()

            addView(TextView(activity).apply {
                text = "Kéo để đặt vị trí • Chạm nút để Sửa/Xóa"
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

        // Bong bong SCHALE 3x2
        floatingMenu = HinaFloatingMenu(
            ctx = activity,
            root = root,
            onToggleButtons = { toggleButtonsVisible() },
            onOpenEditor = { openSettingsDialog() },
            onPressF3 = { tapKey(KeyEvent.KEYCODE_ESCAPE) },
            onToggleLog = { toggleAuto() },
            onExitGame = { openExitConfirm() },
            thirdTileLabel = "Menu",
            thirdTileGlyph = "ESC",
            extraTileLabel = "Skip",
            extraTileGlyph = "»",
            onExtraTileClick = { toggleSkip() },
            hideTileLabelOn = "Ẩn nút",
            hideTileLabelOff = "Hiện nút",
            initialButtonsShown = buttonsVisible,
            logTileLabelOn = "Auto ON",
            logTileLabelOff = "Auto",
            logTileGlyph = "▶",
            initialLogShown = false,
            logDotWhenOn = true,
            thirdTileIconAsset = "icon_vn_menu",
            logTileIconAsset = "icon_vn_auto",
            extraTileIconAsset = "icon_vn_skip",
            closeOnToggleButtons = true,
            closeOnToggleLog = true,
            closeOnThirdTile = true,
            closeOnExtraTile = true
        )

        loadButtons()
        applyKeepScreenOn()
        renderButtons()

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
        layoutButtons()
    }

    fun pauseAutomation() {
        translatorOverlay.pause()
        setAutoRunning(false)
        setSkipRunning(false)
        releaseAllHeldButtons()
    }

    fun release() {
        pauseAutomation()
        handler.removeCallbacksAndMessages(null)
        restoreVolumeIfMuted()
        translatorOverlay.release()
        floatingMenu.release()
    }

    fun openExitConfirm() {
        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(16), px(14), px(16), px(14))
        }
        shell.addView(TextView(activity).apply {
            text = "Thoát Visual Novel?"
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
        })
        shell.addView(TextView(activity).apply {
            text = "$gameTitle — hãy chắc chắn bạn đã Save đoạn đang đọc trước khi thoát."
            textSize = 11f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, px(4), 0, px(12))
        })

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        lateinit var dialog: AlertDialog

        btnRow.addView(dialogPill("Ở lại", "#E0F2FE", "#0369A1", "#7DD3FC") {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) }
        })
        btnRow.addView(dialogPill("Thoát game", "#FEE2E2", "#B91C1C", "#FCA5A5") {
            dialog.dismiss()
            pauseAutomation()
            restoreVolumeIfMuted()
            onExitConfirmed()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginStart = px(6) }
        })
        shell.addView(btnRow)

        dialog = showModal(shell, maxWidthDp = 310)
    }

    fun openSettingsDialog() {
        val scroll = ScrollView(activity).apply { isVerticalScrollBarEnabled = true }
        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(14), px(12), px(14), px(12))
        }
        scroll.addView(shell)

        lateinit var dialog: AlertDialog

        // Header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, px(8))
        }
        header.addView(TextView(activity).apply {
            text = "Cài đặt VN & Nút phím ảo"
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

        // --- AUTO ---
        shell.addView(sectionLabel("Tự động đọc (Auto)"))
        val intervalRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(6) }
        }
        val intervalChips = mutableListOf<Pair<Long, TextView>>()
        AUTO_INTERVALS_MS.forEachIndexed { idx, ms ->
            val label = formatSec(ms)
            val tv = chipView(label, ms == autoIntervalMs) {
                autoIntervalMs = ms
                prefs.edit().putLong(KEY_AUTO_INTERVAL, ms).apply()
                intervalChips.forEach { (v, view) -> styleChip(view, v == autoIntervalMs) }
                refreshStatusPill()
            }
            intervalChips.add(ms to tv)
            intervalRow.addView(tv, LinearLayout.LayoutParams(0, px(28), 1f).apply {
                if (idx < AUTO_INTERVALS_MS.lastIndex) marginEnd = px(3)
            })
        }
        shell.addView(intervalRow)

        val autoModeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        val autoModeLabels = listOf("Chạm màn hình", "Phím Enter", "Phím Space")
        val autoModeChips = mutableListOf<TextView>()
        autoModeLabels.forEachIndexed { idx, lbl ->
            val tv = chipView(lbl, autoMode == idx) {
                autoMode = idx
                prefs.edit().putInt(KEY_AUTO_MODE, idx).apply()
                autoModeChips.forEachIndexed { i, v -> styleChip(v, i == autoMode) }
            }
            autoModeChips.add(tv)
            autoModeRow.addView(tv, LinearLayout.LayoutParams(0, px(30), 1f).apply {
                if (idx < autoModeLabels.lastIndex) marginEnd = px(4)
            })
        }
        shell.addView(autoModeRow)

        // --- SKIP ---
        shell.addView(sectionLabel("Tua nhanh (Skip)"))
        val skipModeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        val skipLabels = listOf("Giữ phím Ctrl (ONScripter)", "Chạm liên tục")
        val skipChips = mutableListOf<TextView>()
        skipLabels.forEachIndexed { idx, lbl ->
            val tv = chipView(lbl, skipMode == idx) {
                val wasRunning = skipRunning
                if (wasRunning) setSkipRunning(false)
                skipMode = idx
                prefs.edit().putInt(KEY_SKIP_MODE, idx).apply()
                skipChips.forEachIndexed { i, v -> styleChip(v, i == skipMode) }
                if (wasRunning) setSkipRunning(true)
            }
            skipChips.add(tv)
            skipModeRow.addView(tv, LinearLayout.LayoutParams(0, px(30), 1f).apply {
                if (idx < skipLabels.lastIndex) marginEnd = px(4)
            })
        }
        shell.addView(skipModeRow)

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

        // --- TIEN ICH ---
        shell.addView(sectionLabel("Tiện ích đọc"))
        val utilRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        lateinit var muteBtn: TextView
        muteBtn = chipView(if (isMuted) "Đã tắt tiếng" else "Âm thanh: Bật", isMuted) {
            toggleMute()
            muteBtn.text = if (isMuted) "Đã tắt tiếng" else "Âm thanh: Bật"
            styleChip(muteBtn, isMuted)
        }
        lateinit var screenBtn: TextView
        screenBtn = chipView(if (keepScreenOn) "Giữ sáng: Bật" else "Giữ sáng: Tắt", keepScreenOn) {
            keepScreenOn = !keepScreenOn
            prefs.edit().putBoolean(KEY_KEEP_SCREEN, keepScreenOn).apply()
            applyKeepScreenOn()
            screenBtn.text = if (keepScreenOn) "Giữ sáng: Bật" else "Giữ sáng: Tắt"
            styleChip(screenBtn, keepScreenOn)
        }
        utilRow.addView(muteBtn, LinearLayout.LayoutParams(0, px(32), 1f).apply { marginEnd = px(4) })
        utilRow.addView(screenBtn, LinearLayout.LayoutParams(0, px(32), 1f).apply { marginStart = px(4) })
        shell.addView(utilRow)

        // --- NUT PHIM AO ---
        shell.addView(sectionLabel("Nút phím ảo trên màn hình (${buttonConfigs.size} nút)"))
        val btnActionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(6) }
        }
        btnActionRow.addView(dialogPill("+ Thêm nút", "#0EA5E9", "#FFFFFF", "#0284C7") {
            dialog.dismiss()
            openButtonEditorDialog(null)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(4) }
        })
        btnActionRow.addView(dialogPill("Sắp xếp / Sửa", "#E0F2FE", "#0369A1", "#7DD3FC") {
            if (buttonConfigs.isEmpty()) {
                Toast.makeText(activity, "Chưa có nút nào. Bấm '+ Thêm nút' hoặc thêm bộ mẫu.", Toast.LENGTH_SHORT).show()
                return@dialogPill
            }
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
        shell.addView(btnActionRow)

        val presetRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        presetRow.addView(dialogPill("Thêm bộ 4 nút VN mẫu", "#F0F9FF", "#0369A1", "#BAE6FD") {
            addVnPresetButtons()
            dialog.dismiss()
            Toast.makeText(activity, "Đã thêm ESC, PGUP, CTRL, ENT vào dải phải.", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(32), 1.3f).apply { marginEnd = px(4) }
        })
        presetRow.addView(dialogPill("Xóa tất cả nút", "#FEF2F2", "#B91C1C", "#FECACA") {
            if (buttonConfigs.isEmpty()) return@dialogPill
            releaseAllHeldButtons()
            buttonConfigs.clear()
            saveButtons()
            renderButtons()
            dialog.dismiss()
            Toast.makeText(activity, "Đã xóa toàn bộ nút ảo của game này.", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(32), 1f).apply { marginStart = px(4) }
        })
        shell.addView(presetRow)

        if (extraActionLabel != null && onExtraAction != null) {
            shell.addView(dialogPill(extraActionLabel, "#F1F5F9", "#334155", "#CBD5E1") {
                dialog.dismiss()
                onExtraAction.invoke()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, px(32)
                ).apply { topMargin = px(8) }
            })
        }

        dialog = showModal(scroll, maxWidthDp = 420)
    }

    private fun openButtonEditorDialog(existing: VnButtonConfig?) {
        var selectedKey = keyOptions.firstOrNull { it.code == existing?.keyCode } ?: keyOptions.first()
        var sizeDp = existing?.sizeDp ?: 46
        var alphaPct = ((existing?.alpha ?: 0.78f) * 100f).toInt().coerceIn(35, 100)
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

        // Nhãn nút
        shell.addView(sectionLabel("Chữ hiển thị trên nút"))
        val labelInput = EditText(activity).apply {
            setText(existing?.label ?: selectedKey.defaultLabel)
            hint = "VD: ESC, LOG, SKIP..."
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

        // Chọn phím bất kỳ
        shell.addView(sectionLabel("Phím / Hành động"))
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
            dialogOpenCount++
            AlertDialog.Builder(activity)
                .setTitle("Chọn phím")
                .setItems(names) { _, which ->
                    val prevDefault = selectedKey.defaultLabel
                    selectedKey = keyOptions[which]
                    keyPicker.text = "${selectedKey.name}  ▾"
                    val curLabel = labelInput.text.toString().trim()
                    if (curLabel.isEmpty() || curLabel == prevDefault) {
                        labelInput.setText(selectedKey.defaultLabel)
                    }
                }
                .setOnDismissListener {
                    dialogOpenCount = (dialogOpenCount - 1).coerceAtLeast(0)
                    onApplyImmersive()
                }
                .show()
        }
        shell.addView(keyPicker)

        // Chế độ bấm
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

        // Kích thước
        shell.addView(sectionLabel("Kích thước"))
        val sizeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }
        val sizes = listOf(36 to "Nhỏ", 46 to "Vừa", 58 to "Lớn")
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

        // Độ mờ (API 24-safe: range 0..65 offset +35 => 35%..100%)
        val alphaLabel = sectionLabel("Độ mờ: $alphaPct%")
        shell.addView(alphaLabel)
        val alphaSeek = SeekBar(activity).apply {
            max = 65
            progress = (alphaPct - 35).coerceIn(0, 65)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    alphaPct = p + 35
                    alphaLabel.text = "Độ mờ: $alphaPct%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        shell.addView(alphaSeek)

        // Action buttons
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        lateinit var dialog: AlertDialog

        if (existing != null) {
            footer.addView(dialogPill("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
                if (heldToggleIds.remove(existing.id) && existing.keyCode >= 0) {
                    onSendKey(existing.keyCode, false)
                }
                buttonConfigs.removeAll { it.id == existing.id }
                saveButtons()
                renderButtons()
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
            val lbl = labelInput.text.toString().trim().ifEmpty { selectedKey.defaultLabel }.take(8)
            val cfg = VnButtonConfig(
                id = existing?.id ?: UUID.randomUUID().toString(),
                label = lbl,
                keyCode = selectedKey.code,
                xRatio = existing?.xRatio ?: 0.90f,
                yRatio = existing?.yRatio ?: (0.28f + (buttonConfigs.size % 4) * 0.16f).coerceAtMost(0.88f),
                sizeDp = sizeDp,
                alpha = alphaPct / 100f,
                toggleMode = toggleMode
            )
            if (existing != null) {
                if (heldToggleIds.remove(existing.id) && existing.keyCode >= 0) {
                    onSendKey(existing.keyCode, false)
                }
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
            renderButtons()
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1.2f).apply { marginStart = px(2) }
        })
        shell.addView(footer)

        dialog = showModal(scroll, maxWidthDp = 390)
    }

    private fun addVnPresetButtons() {
        val presets = listOf(
            VnButtonConfig("preset_esc", "ESC", KeyEvent.KEYCODE_ESCAPE, 0.96f, 0.28f, 44, 0.78f, false),
            VnButtonConfig("preset_pgup", "PGUP", KeyEvent.KEYCODE_PAGE_UP, 0.96f, 0.46f, 44, 0.78f, false),
            VnButtonConfig("preset_ctrl", "SKIP", KeyEvent.KEYCODE_CTRL_LEFT, 0.96f, 0.64f, 44, 0.78f, true),
            VnButtonConfig("preset_ent", "ENT", KeyEvent.KEYCODE_ENTER, 0.96f, 0.82f, 44, 0.78f, false)
        )
        presets.forEach { p ->
            if (buttonConfigs.none { it.id == p.id }) buttonConfigs.add(p)
        }
        buttonsVisible = true
        prefs.edit().putBoolean(KEY_BUTTONS_VISIBLE, true).apply()
        floatingMenu.syncButtonsVisible(true)
        saveButtons()
        renderButtons()
    }

    private fun toggleButtonsVisible(): Boolean {
        buttonsVisible = !buttonsVisible
        prefs.edit().putBoolean(KEY_BUTTONS_VISIBLE, buttonsVisible).apply()
        if (!buttonsVisible) {
            releaseAllHeldButtons()
            setEditMode(false)
        }
        buttonsLayer.visibility = if (buttonsVisible) View.VISIBLE else View.GONE
        return buttonsVisible
    }

    private fun setEditMode(enable: Boolean) {
        editMode = enable
        editBanner.visibility = if (enable) View.VISIBLE else View.GONE
        if (enable) releaseAllHeldButtons()
        renderButtons()
    }

    private fun toggleAuto(): Boolean {
        setAutoRunning(!autoRunning)
        return autoRunning
    }

    private fun setAutoRunning(enable: Boolean) {
        if (enable == autoRunning) return
        autoRunning = enable
        handler.removeCallbacks(autoRunnable)
        if (enable) {
            if (skipRunning) setSkipRunning(false)
            handler.postDelayed(autoRunnable, autoIntervalMs)
        }
        floatingMenu.syncLogVisible(autoRunning)
        refreshStatusPill()
    }

    private fun toggleSkip() {
        setSkipRunning(!skipRunning)
    }

    private fun setSkipRunning(enable: Boolean) {
        if (enable == skipRunning) return
        skipRunning = enable
        handler.removeCallbacks(rapidSkipRunnable)
        if (enable) {
            if (autoRunning) setAutoRunning(false)
            if (skipMode == 0) {
                skipCtrlHeld = true
                onSendKey(KeyEvent.KEYCODE_CTRL_LEFT, true)
            } else {
                handler.post(rapidSkipRunnable)
            }
        } else if (skipCtrlHeld) {
            skipCtrlHeld = false
            onSendKey(KeyEvent.KEYCODE_CTRL_LEFT, false)
        }
        floatingMenu.syncExtraActive(skipRunning, if (skipRunning) "Skip ON" else null)
        refreshStatusPill()
    }

    private fun refreshStatusPill() {
        when {
            skipRunning -> {
                val modeTxt = if (skipMode == 0) "Ctrl" else "Tap"
                statusPill.text = "» SKIP ($modeTxt)  ✕"
                statusPill.background = cardBg("#D9D97706", 12f, "#FDE68A", 1.2f)
                statusPill.visibility = View.VISIBLE
            }
            autoRunning -> {
                statusPill.text = "▶ AUTO ${formatSec(autoIntervalMs)}  ✕"
                statusPill.background = cardBg("#D90284C7", 12f, "#BAE6FD", 1.2f)
                statusPill.visibility = View.VISIBLE
            }
            else -> {
                statusPill.visibility = View.GONE
            }
        }
    }

    private fun toggleMute() {
        val am = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (!isMuted) {
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            savedVolume = cur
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
            if (savedVolume >= 0) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0)
            }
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

    private fun tapKey(keyCode: Int) {
        onSendKey(keyCode, true)
        handler.postDelayed({ onSendKey(keyCode, false) }, 60L)
    }

    private fun releaseAllHeldButtons() {
        heldToggleIds.toList().forEach { id ->
            val cfg = buttonConfigs.firstOrNull { it.id == id }
            if (cfg != null && cfg.keyCode >= 0) {
                onSendKey(cfg.keyCode, false)
            }
            buttonViews[id]?.let { styleOverlayButton(it, cfg, active = false) }
        }
        heldToggleIds.clear()
    }

    private fun renderButtons() {
        buttonsLayer.removeAllViews()
        buttonViews.clear()
        buttonsLayer.visibility = if (buttonsVisible) View.VISIBLE else View.GONE

        for (cfg in buttonConfigs) {
            val sizePx = px(cfg.sizeDp)
            val tv = TextView(activity).apply {
                text = cfg.label
                textSize = when {
                    cfg.label.length >= 5 -> 9f
                    cfg.label.length >= 4 -> 10f
                    else -> 12f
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
        layoutButtons()
    }

    private fun layoutButtons() {
        if (viewportW <= 0 || viewportH <= 0) return
        for (cfg in buttonConfigs) {
            val view = buttonViews[cfg.id] ?: continue
            val sizePx = px(cfg.sizeDp)
            val maxX = (viewportW - sizePx).coerceAtLeast(0)
            val maxY = (viewportH - sizePx).coerceAtLeast(0)
            view.x = cfg.xRatio.coerceIn(0f, 1f) * maxX
            view.y = cfg.yRatio.coerceIn(0f, 1f) * maxY
        }
    }

    private fun attachButtonTouch(view: TextView, cfg: VnButtonConfig) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false

        view.setOnTouchListener { v, ev ->
            if (editMode) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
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
                        when {
                            cfg.keyCode == ACTION_TAP_CENTER -> {
                                styleOverlayButton(view, cfg, active = true)
                                onTapCenter()
                            }
                            cfg.keyCode == ACTION_RIGHT_CLICK -> {
                                styleOverlayButton(view, cfg, active = true)
                                onRightClick()
                            }
                            cfg.toggleMode -> {
                                val nextActive = !heldToggleIds.contains(cfg.id)
                                if (nextActive) heldToggleIds.add(cfg.id) else heldToggleIds.remove(cfg.id)
                                onSendKey(cfg.keyCode, nextActive)
                                styleOverlayButton(view, cfg, active = nextActive)
                            }
                            else -> {
                                styleOverlayButton(view, cfg, active = true)
                                onSendKey(cfg.keyCode, true)
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!cfg.toggleMode) {
                            if (cfg.keyCode >= 0) onSendKey(cfg.keyCode, false)
                            styleOverlayButton(view, cfg, active = false)
                        }
                        true
                    }
                    else -> false
                }
            }
        }
    }

    private fun styleOverlayButton(tv: TextView, cfg: VnButtonConfig?, active: Boolean) {
        val fill = when {
            editMode -> "#B30284C7"
            active -> "#CC0EA5E9"
            else -> "#990F172A"
        }
        val stroke = when {
            editMode -> "#FDE047"
            active -> "#E0F2FE"
            else -> "#7DD3FC"
        }
        tv.setTextColor(Color.WHITE)
        tv.background = cardBg(fill, 24f, stroke, if (active || editMode) 2f else 1.2f)
    }

    private fun loadButtons() {
        buttonConfigs.clear()
        val raw = prefs.getString(buttonsPrefKey, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                buttonConfigs.add(
                    VnButtonConfig(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        label = o.optString("label", "KEY"),
                        keyCode = o.optInt("keyCode", KeyEvent.KEYCODE_ENTER),
                        xRatio = o.optDouble("xRatio", 0.90).toFloat(),
                        yRatio = o.optDouble("yRatio", 0.50).toFloat(),
                        sizeDp = o.optInt("sizeDp", 46).coerceIn(32, 72),
                        alpha = o.optDouble("alpha", 0.78).toFloat().coerceIn(0.35f, 1f),
                        toggleMode = o.optBoolean("toggleMode", false)
                    )
                )
            }
        }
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
            })
        }
        prefs.edit().putString(buttonsPrefKey, arr.toString()).apply()
    }

    private fun showModal(content: View, maxWidthDp: Int): AlertDialog {
        dialogOpenCount++
        val dialog = AlertDialog.Builder(activity).setView(content).create()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener {
            dialogOpenCount = (dialogOpenCount - 1).coerceAtLeast(0)
            onApplyImmersive()
        }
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

    private fun formatSec(ms: Long): String {
        val sec = ms / 1000f
        return if (sec % 1f == 0f) "${sec.toInt()}s" else "${sec}s"
    }

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * density
            setStroke((strokeDp * density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
}

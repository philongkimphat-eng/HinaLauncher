package com.hinalauncher

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import kotlin.random.Random

/**
 * Bong bóng nổi + Nhạc nền tự chọn từ máy + Tiện ích cho Cờ Trí Tuệ.
 * Tái sử dụng trực tiếp HinaFloatingMenu (không ảnh hưởng các game khác).
 *
 * Icon tùy chọn trong assets/hud_icons/ (thiếu sẽ tự dùng ký tự fallback):
 *  - bubble.png (dùng chung toàn launcher)
 *  - icon_bgm.png, icon_music_pick.png, icon_screen.png, icon_next.png
 *  - icon_settings.png, icon_exit.png (dùng chung)
 */
class BoardGameFloatingSupport(
    private val context: Context,
    private val hostRoot: FrameLayout,
    private val onRequestPickAudio: () -> Unit,
    private val onExitGame: () -> Unit
) {
    companion object {
        private const val PREFS_NAME = "hina_boardgame_support"
        private const val KEY_BGM_ENABLED = "bgm_enabled"
        private const val KEY_BGM_VOLUME = "bgm_volume"
        private const val KEY_BGM_URIS = "bgm_uris"
        private const val KEY_BGM_INDEX = "bgm_index"
        private const val KEY_BGM_SHUFFLE = "bgm_shuffle"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_CONFIRM_EXIT = "confirm_exit"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val menuLayer = FrameLayout(context).apply {
        visibility = View.GONE
        clipChildren = false
        clipToPadding = false
    }

    private var menu: HinaFloatingMenu? = null
    private var mediaPlayer: MediaPlayer? = null
    private var playerPrepared = false
    private var playerGen = 0
    private var consecutiveErrors = 0

    private var isActive = false
    private var isHostPaused = false

    private var bgmEnabled = prefs.getBoolean(KEY_BGM_ENABLED, true)
    private var bgmVolume = prefs.getInt(KEY_BGM_VOLUME, 60).coerceIn(0, 100)
    private var bgmIndex = prefs.getInt(KEY_BGM_INDEX, 0).coerceAtLeast(0)
    private var bgmShuffle = prefs.getBoolean(KEY_BGM_SHUFFLE, false)
    private var keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN_ON, true)
    private var confirmExit = prefs.getBoolean(KEY_CONFIRM_EXIT, true)
    private val playlist = loadPlaylist().toMutableList()

    private val layoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
        val w = right - left
        val h = bottom - top
        if (w > 0 && h > 0) menu?.setViewportSize(w, h)
    }

    init {
        if (bgmIndex >= playlist.size) bgmIndex = 0
    }

    // ────────── VÒNG ĐỜI HIỂN THỊ ──────────

    fun show() {
        ensureAttached()
        isActive = true
        isHostPaused = false

        menuLayer.visibility = View.VISIBLE
        menuLayer.keepScreenOn = keepScreenOn
        menuLayer.bringToFront()
        menu?.let { m ->
            m.syncButtonsVisible(bgmEnabled)
            m.syncLogVisible(keepScreenOn)
            m.setMenuVisible(true)
            menuLayer.post {
                if (menuLayer.width > 0 && menuLayer.height > 0) {
                    m.setViewportSize(menuLayer.width, menuLayer.height)
                }
            }
        }

        if (bgmEnabled && playlist.isNotEmpty()) {
            playTrackAt(bgmIndex, showToast = false)
        }
    }

    fun hide() {
        isActive = false
        stopAndReleasePlayer()
        menuLayer.keepScreenOn = false
        menu?.setMenuVisible(false)
        menuLayer.visibility = View.GONE
    }

    fun onPause() {
        isHostPaused = true
        try {
            val mp = mediaPlayer
            if (mp != null && playerPrepared && mp.isPlaying) mp.pause()
        } catch (_: Exception) {}
    }

    fun onResume() {
        isHostPaused = false
        if (!isActive || !bgmEnabled || playlist.isEmpty()) return
        val mp = mediaPlayer
        if (mp != null && playerPrepared) {
            try {
                if (!mp.isPlaying) mp.start()
            } catch (_: Exception) {}
        } else {
            playTrackAt(bgmIndex, showToast = false)
        }
    }

    fun handleBack(): Boolean {
        if (!isActive) return false
        return menu?.handleBack() == true
    }

    fun release() {
        isActive = false
        stopAndReleasePlayer()
        menuLayer.keepScreenOn = false
        menuLayer.removeOnLayoutChangeListener(layoutListener)
        menu?.release()
        menu = null
        (menuLayer.parent as? ViewGroup)?.removeView(menuLayer)
    }

    // ────────── CHỌN NHẠC NỀN TỪ MÁY (SAF) ──────────

    fun createAudioPickerIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
    }

    fun handleAudioPickerResult(data: Intent?) {
        if (data == null) return
        val picked = mutableListOf<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { picked.add(it) }
            }
        }
        if (picked.isEmpty()) {
            data.data?.let { picked.add(it) }
        }
        if (picked.isEmpty()) return

        var addedCount = 0
        var firstAddedIndex = -1
        for (uri in picked) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}

            val s = uri.toString()
            val existingIdx = playlist.indexOf(s)
            if (existingIdx < 0) {
                playlist.add(s)
                if (firstAddedIndex < 0) firstAddedIndex = playlist.lastIndex
                addedCount++
            } else if (firstAddedIndex < 0) {
                firstAddedIndex = existingIdx
            }
        }

        savePlaylist()
        if (firstAddedIndex >= 0) {
            bgmIndex = firstAddedIndex
            prefs.edit().putInt(KEY_BGM_INDEX, bgmIndex).apply()
        }

        bgmEnabled = true
        prefs.edit().putBoolean(KEY_BGM_ENABLED, true).apply()
        menu?.syncButtonsVisible(true)

        val msg = if (addedCount > 0) "Đã thêm $addedCount bài nhạc nền!" else "Bài nhạc đã có trong danh sách."
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

        if (isActive && !isHostPaused) {
            playTrackAt(bgmIndex, showToast = true)
        }
    }

    // ────────── KHỞI TẠO HINA FLOATING MENU ──────────

    private fun ensureAttached() {
        if (menuLayer.parent == null) {
            hostRoot.addView(
                menuLayer,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            menuLayer.addOnLayoutChangeListener(layoutListener)
        }
        if (menu == null) {
            menu = HinaFloatingMenu(
                ctx = context,
                root = menuLayer,
                onToggleButtons = { toggleBgmEnabled() },
                onOpenEditor = { openSettingsDialog() },
                onPressF3 = { onRequestPickAudio() },
                onToggleLog = { toggleKeepScreenOn() },
                onExitGame = { confirmOrExit() },
                hideTileLabelOn = "Nhạc BẬT",
                hideTileLabelOff = "Nhạc TẮT",
                hideTileGlyph = "♪",
                hideTileIconAsset = "icon_bgm",
                hideDotWhenOn = true,
                initialButtonsShown = bgmEnabled,
                thirdTileLabel = "Thêm nhạc",
                thirdTileGlyph = "♫",
                thirdTileIconAsset = "icon_music_pick",
                logTileLabelOn = "Sáng BẬT",
                logTileLabelOff = "Sáng TẮT",
                logTileGlyph = "☀",
                logTileIconAsset = "icon_screen",
                initialLogShown = keepScreenOn,
                logDotWhenOn = true,
                extraTileLabel = "Bài tiếp",
                extraTileGlyph = "⏭",
                extraTileIconAsset = "icon_next",
                onExtraTileClick = { playNextTrackOrPick() },
                closeOnToggleButtons = false,
                closeOnToggleLog = false,
                closeOnThirdTile = true,
                closeOnExtraTile = false
            )
        }
    }

    // ────────── ĐIỀU KHIỂN NHẠC & TIỆN ÍCH ──────────

    private fun toggleBgmEnabled(): Boolean {
        bgmEnabled = !bgmEnabled
        prefs.edit().putBoolean(KEY_BGM_ENABLED, bgmEnabled).apply()
        if (!bgmEnabled) {
            try {
                val mp = mediaPlayer
                if (mp != null && playerPrepared && mp.isPlaying) mp.pause()
            } catch (_: Exception) {}
            Toast.makeText(context, "Đã tắt nhạc nền", Toast.LENGTH_SHORT).show()
        } else {
            if (playlist.isEmpty()) {
                Toast.makeText(context, "Chưa có bài nhạc — bấm \"Thêm nhạc\" nhé!", Toast.LENGTH_SHORT).show()
            } else {
                val mp = mediaPlayer
                if (mp != null && playerPrepared) {
                    try { mp.start() } catch (_: Exception) {}
                } else {
                    playTrackAt(bgmIndex, showToast = true)
                }
            }
        }
        return bgmEnabled
    }

    private fun toggleKeepScreenOn(): Boolean {
        keepScreenOn = !keepScreenOn
        prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, keepScreenOn).apply()
        if (isActive) menuLayer.keepScreenOn = keepScreenOn
        Toast.makeText(
            context,
            if (keepScreenOn) "Đã bật giữ sáng màn hình" else "Đã tắt giữ sáng màn hình",
            Toast.LENGTH_SHORT
        ).show()
        return keepScreenOn
    }

    private fun playNextTrackOrPick() {
        if (playlist.isEmpty()) {
            Toast.makeText(context, "Chưa có nhạc nền — mở chọn nhạc...", Toast.LENGTH_SHORT).show()
            onRequestPickAudio()
            return
        }
        val nextIdx = pickNextIndex()
        bgmEnabled = true
        prefs.edit().putBoolean(KEY_BGM_ENABLED, true).apply()
        menu?.syncButtonsVisible(true)
        playTrackAt(nextIdx, showToast = true)
    }

    private fun pickNextIndex(): Int {
        if (playlist.size <= 1) return 0
        return if (bgmShuffle) {
            var candidate = Random.nextInt(playlist.size)
            if (candidate == bgmIndex) candidate = (bgmIndex + 1) % playlist.size
            candidate
        } else {
            (bgmIndex + 1) % playlist.size
        }
    }

    private fun playTrackAt(index: Int, showToast: Boolean) {
        if (playlist.isEmpty()) {
            stopAndReleasePlayer()
            return
        }
        val safeIdx = index.coerceIn(0, playlist.lastIndex)
        bgmIndex = safeIdx
        prefs.edit().putInt(KEY_BGM_INDEX, bgmIndex).apply()

        val uri = runCatching { Uri.parse(playlist[safeIdx]) }.getOrNull() ?: return
        stopAndReleasePlayer()
        val gen = ++playerGen
        val gain = volumeGain()

        val mp = MediaPlayer()
        mediaPlayer = mp
        playerPrepared = false

        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(context, uri)
            mp.setVolume(gain, gain)
            mp.isLooping = playlist.size == 1
            mp.setOnPreparedListener { player ->
                if (gen != playerGen || mediaPlayer !== player) return@setOnPreparedListener
                playerPrepared = true
                consecutiveErrors = 0
                if (isActive && !isHostPaused && bgmEnabled) {
                    try { player.start() } catch (_: Exception) {}
                }
                if (showToast) {
                    val name = getDisplayName(uri)
                    Toast.makeText(context, "♪ $name", Toast.LENGTH_SHORT).show()
                }
            }
            mp.setOnCompletionListener { player ->
                if (gen != playerGen || mediaPlayer !== player) return@setOnCompletionListener
                if (playlist.size > 1 && isActive && !isHostPaused && bgmEnabled) {
                    playTrackAt(pickNextIndex(), showToast = false)
                }
            }
            mp.setOnErrorListener { player, _, _ ->
                if (gen != playerGen || mediaPlayer !== player) return@setOnErrorListener true
                consecutiveErrors++
                stopAndReleasePlayer()
                if (consecutiveErrors < playlist.size && isActive && bgmEnabled) {
                    playTrackAt((bgmIndex + 1) % playlist.size, showToast = false)
                } else {
                    consecutiveErrors = 0
                    Toast.makeText(
                        context,
                        "Không đọc được file nhạc trong danh sách — hãy chọn lại!",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                true
            }
            mp.prepareAsync()
        } catch (_: Exception) {
            consecutiveErrors++
            stopAndReleasePlayer()
            if (consecutiveErrors < playlist.size && isActive && bgmEnabled) {
                playTrackAt((bgmIndex + 1) % playlist.size, showToast = false)
            } else {
                consecutiveErrors = 0
                Toast.makeText(context, "Không mở được file nhạc đã chọn.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun stopAndReleasePlayer() {
        playerGen++
        val wasPrepared = playerPrepared
        playerPrepared = false
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            try { if (wasPrepared) mp.stop() } catch (_: Exception) {}
            try { mp.release() } catch (_: Exception) {}
        }
    }

    private fun volumeGain(): Float {
        val f = bgmVolume / 100f
        return f * f
    }

    private fun applyVolume() {
        val g = volumeGain()
        try { mediaPlayer?.setVolume(g, g) } catch (_: Exception) {}
    }

    private fun confirmOrExit() {
        if (!confirmExit) {
            hide()
            onExitGame()
            return
        }
        AlertDialog.Builder(context)
            .setTitle("Thoát bàn cờ?")
            .setMessage("Nếu đang đấu Online, đối thủ sẽ mất kết nối với bạn. Bạn muốn thoát chứ?")
            .setNegativeButton("Ở lại", null)
            .setPositiveButton("Thoát") { _, _ ->
                hide()
                onExitGame()
            }
            .show()
    }

    // ────────── HỘP THOẠI CÀI ĐẶT NHẠC & HỖ TRỢ ──────────

    private fun openSettingsDialog() {
        val pad = dp(16)
        val rootCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(10), pad, dp(8))
        }

        val currentLabel = if (playlist.isEmpty()) {
            "Chưa thêm bài nhạc nào"
        } else {
            val u = runCatching { Uri.parse(playlist[bgmIndex.coerceIn(0, playlist.lastIndex)]) }.getOrNull()
            "Đang chọn (${bgmIndex + 1}/${playlist.size}): ${u?.let { getDisplayName(it) } ?: "Không rõ"}"
        }
        val tvTrack = TextView(context).apply {
            text = currentLabel
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E0F2FE"))
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        rootCol.addView(tvTrack)

        // Thanh kéo âm lượng
        val tvVol = TextView(context).apply {
            text = "Âm lượng nhạc nền: $bgmVolume%"
            textSize = 12f
            setTextColor(Color.parseColor("#334155"))
        }
        rootCol.addView(tvVol)

        val seek = SeekBar(context).apply {
            max = 100
            progress = bgmVolume
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    bgmVolume = progress
                    tvVol.text = "Âm lượng nhạc nền: $progress%"
                    applyVolume()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    prefs.edit().putInt(KEY_BGM_VOLUME, bgmVolume).apply()
                }
            })
        }
        rootCol.addView(seek)

        // Các công tắc
        val chkShuffle = CheckBox(context).apply {
            text = "Phát ngẫu nhiên khi có nhiều bài"
            isChecked = bgmShuffle
            setOnCheckedChangeListener { _, checked ->
                bgmShuffle = checked
                prefs.edit().putBoolean(KEY_BGM_SHUFFLE, checked).apply()
            }
        }
        rootCol.addView(chkShuffle)

        val chkKeepOn = CheckBox(context).apply {
            text = "Giữ sáng màn hình khi đang chơi cờ"
            isChecked = keepScreenOn
            setOnCheckedChangeListener { _, checked ->
                keepScreenOn = checked
                prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, checked).apply()
                if (isActive) menuLayer.keepScreenOn = checked
                menu?.syncLogVisible(checked)
            }
        }
        rootCol.addView(chkKeepOn)

        val chkConfirm = CheckBox(context).apply {
            text = "Hỏi xác nhận trước khi thoát bàn cờ"
            isChecked = confirmExit
            setOnCheckedChangeListener { _, checked ->
                confirmExit = checked
                prefs.edit().putBoolean(KEY_CONFIRM_EXIT, checked).apply()
            }
        }
        rootCol.addView(chkConfirm)

        val dlg = AlertDialog.Builder(context)
            .setTitle("Cài đặt Cờ Trí Tuệ")
            .setView(rootCol)
            .setPositiveButton("Xong", null)
            .setNeutralButton("Thêm nhạc") { _, _ -> onRequestPickAudio() }

        if (playlist.isNotEmpty()) {
            dlg.setNegativeButton("Xóa hết nhạc") { _, _ ->
                playlist.clear()
                bgmIndex = 0
                savePlaylist()
                prefs.edit().putInt(KEY_BGM_INDEX, 0).apply()
                stopAndReleasePlayer()
                Toast.makeText(context, "Đã xóa danh sách nhạc nền", Toast.LENGTH_SHORT).show()
            }
        }
        dlg.show()
    }

    // ────────── LƯU TRỮ & TIỆN ÍCH ──────────

    private fun loadPlaylist(): List<String> {
        val raw = prefs.getString(KEY_BGM_URIS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.getString(i) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun savePlaylist() {
        val arr = JSONArray()
        playlist.forEach { arr.put(it) }
        prefs.edit().putString(KEY_BGM_URIS, arr.toString()).apply()
    }

    private fun getDisplayName(uri: Uri): String {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: uri.lastPathSegment ?: "Nhạc nền"
        } catch (_: Exception) {
            uri.lastPathSegment ?: "Nhạc nền"
        }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
}

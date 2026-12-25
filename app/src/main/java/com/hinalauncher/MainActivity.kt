package com.hinalauncher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PICK_MOD = 2001
        private const val REQ_PICK_PACK = 2002
        private const val REQ_PICK_BG = 2003
        private const val REQ_PICK_MODPACK = 2004
        private const val REQ_PICK_SKIN = 2005
        private const val REQ_IMPORT_WORLD = 2006
        private const val REQ_EXPORT_WORLD = 2007

        private const val ICON_FOLDER = "loppy_icons"
        private const val STATS_TICK_MS = 15_000L
    }

    private val allVersions = mutableListOf<McVersion>()
    private var selectedVersionId: String = "1.8.8"
    private var showSnapshots = false
    private var isBusy = false
    private var uiHidden = false
    private var isTogglingUi = false
    private var selectedRam = 1024
    private var playerName = "Steve"
    private var pendingExportWorldDir: File? = null
    private var pendingModernImport = false

    private var sessionStartMs = 0L
    private var cachedStorageBytes = -1L
    private var isMeasuringStorage = false
    private var cachedPlayMain = "ĐANG TẢI..."
    private var cachedPlaySub = "Đang kết nối máy chủ Mojang"
    private var cachedStateShort = "Đang kết nối"
    private var isLaunchReady = false

    private lateinit var prefs: SharedPreferences
    private lateinit var musicPlayer: LobbyMusicPlayer
    private val uiHandler = Handler(Looper.getMainLooper())
    private val iconCache = HashMap<String, Bitmap>()
    private var startDotPulseAnim: ObjectAnimator? = null
    private var campaignHub: CampaignHubUi? = null
    private var momoTalk: MomoTalkOverlayUi? = null
    private var browserOverlay: HinaBrowserOverlay? = null
    private var boardGameOverlay: BoardGameOverlayUi? = null
    private var bgVideoPausedByBoardGame = false
    private var chartsOverlay: ChartsOverlayUi? = null

    private val chartImagePicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        chartsOverlay?.handleImagePickerResult(result.resultCode, result.data)
    }

    // 1. Khai báo Launcher nhận file nhạc từ máy (dùng API AndroidX sẵn có)
    private val boardBgmPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            boardFloating.handleAudioPickerResult(result.data)
        }
    }

    // 2. Khởi tạo bong bóng hỗ trợ
    private lateinit var boardFloating: BoardGameFloatingSupport

    private val statsTicker = object : Runnable {
        override fun run() {
            flushSessionUsage()
            refreshLevelAndTimeViews()
            uiHandler.postDelayed(this, STATS_TICK_MS)
        }
    }

    private lateinit var rootFrame: FrameLayout
    private lateinit var customBgView: ImageView
    private lateinit var videoBgView: TextureView
    private var bgVideoPlayer: MediaPlayer? = null
    private var bgVideoSurface: Surface? = null
    private var videoW = 0
    private var videoH = 0

    // Lop overlay giao dien gon nhe
    private lateinit var topScrimView: View
    private lateinit var bottomScrimView: View
    private lateinit var topBarView: LinearLayout
    private lateinit var lvCardView: LinearLayout
    private lateinit var statsRowView: LinearLayout
    private val statPillViews = mutableListOf<View>()
    private lateinit var topRightCapsule: LinearLayout
    private lateinit var topRightDiv1: View
    private lateinit var topRightDiv2: View
    private lateinit var logBtnView: View
    private lateinit var hideUiBtnView: FrameLayout
    private lateinit var hideUiIconView: MinimalIconView
    private lateinit var exitBtnView: View
    private lateinit var comingSoonContainer: LinearLayout
    private val comingSoonItems = mutableListOf<View>()
    private lateinit var musicWidget: LobbyMusicWidget
    private lateinit var bottomDockWrap: FrameLayout
    private lateinit var dockBgView: View
    private val dockButtonViews = mutableListOf<View>()
    private lateinit var startBtnView: FrameLayout
    private lateinit var startIconWrap: FrameLayout

    // Views cap nhat dong
    private lateinit var levelNumText: TextView
    private lateinit var cloudDotView: View
    private lateinit var cloudStatusText: TextView
    private lateinit var expProgressBar: ProgressBar
    private lateinit var expRatioText: TextView
    private lateinit var defaultAvatarView: View
    private lateinit var customAvatarView: ImageView

    private lateinit var timePillText: TextView
    private lateinit var storagePillText: TextView
    private lateinit var storageIconView: ImageView
    private lateinit var ramPillText: TextView
    private lateinit var ramPlusView: TextView

    private lateinit var musicToggleIconView: ImageView
    private lateinit var musicToggleLabel: TextView
    private lateinit var musicToggleDot: View
    private lateinit var musicNextIconView: ImageView
    private lateinit var socialCloudDot: View
    private lateinit var modCountBadge: TextView
    private lateinit var startStateDot: View

    private lateinit var progressCard: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar

    private var activeStartDialog: AlertDialog? = null
    private var dialogMcMainText: TextView? = null
    private var dialogMcSubText: TextView? = null
    private var dialogVerPill: TextView? = null
    private var dialogPackPill: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()
        if (savedInstanceState == null) {
            HinaAppStats.recordLaunch(this)
        }

        prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
        playerName = prefs.getString("player", "Steve") ?: "Steve"
        selectedRam = (prefs.getInt("ram_progress", 1) + 1) * 512
        showSnapshots = prefs.getBoolean("show_snapshots", false)
        selectedVersionId = prefs.getString("last_version", "1.8.8") ?: "1.8.8"

        val savedMuted = prefs.getBoolean("bgm_muted", false)
        val savedVol = prefs.getInt("bgm_volume", 60)
        musicPlayer = LobbyMusicPlayer(this, savedMuted, savedVol / 100f)

        rootFrame = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        boardFloating = BoardGameFloatingSupport(
            context = this,
            hostRoot = rootFrame, // FrameLayout gốc chứa WebView bàn cờ
            onRequestPickAudio = {
                runCatching { boardBgmPicker.launch(boardFloating.createAudioPickerIntent()) }
                    .onFailure { Toast.makeText(this, "Máy không có trình chọn âm thanh", Toast.LENGTH_SHORT).show() }
            },
            onExitGame = {
                // Đóng overlay WebView Cờ Vua của bạn ở đây
                // VD: boardGameOverlay.dismiss()
            }
        )

        customBgView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        rootFrame.addView(customBgView, matchParentParams())

        videoBgView = TextureView(this).apply {
            visibility = View.GONE
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    startVideoOnSurface(surface, width, height)
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    applyVideoCenterCrop(width, height, videoW, videoH)
                }
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    releaseVideoPlayer()
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        }
        rootFrame.addView(videoBgView, matchParentParams())

        topScrimView = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#380D1E38"), Color.TRANSPARENT)
            )
        }
        rootFrame.addView(topScrimView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(52), Gravity.TOP
        ))

        bottomScrimView = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.parseColor("#320D1E38"), Color.TRANSPARENT)
            )
        }
        rootFrame.addView(bottomScrimView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(72), Gravity.BOTTOM
        ))

        buildLobbyOverlay()

        musicPlayer.onStateChanged = { name, playing ->
            musicWidget.updateState(name, playing)
            refreshMusicBtnState()
        }
        musicWidget.updateState(musicPlayer.currentTrackName(), musicPlayer.isPlayingNow())

        prepareLobbyOffscreen()

        setContentView(wrapWithMinecraftBg(rootFrame))
        refreshCustomWallpaper()
        refreshLobbyAvatar()
        refreshLevelAndTimeViews()
        refreshCloudStateViews()
        refreshBadges()
        refreshMusicBtnState()
        measureAppStorageAsync()
        loadVersions()

        rootFrame.post {
            playLobbyEntranceAnim()
            startIdlePulse()
        }
    }

    private fun buildLobbyOverlay() {
        // 1. Thanh tren cung gon nhe: [Lv. Hina] -- [3 thanh thong ke] -- [Log | An | Thoat]
        topBarView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            clipChildren = false
            clipToPadding = false
        }

        lvCardView = buildTopLeftLevelCard()
        topBarView.addView(lvCardView, LinearLayout.LayoutParams(dp(182), dp(48)))

        val centerWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
        }
        statsRowView = buildTopCenterStatsRow()
        centerWrap.addView(statsRowView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(29),
            Gravity.CENTER_HORIZONTAL or Gravity.TOP
        ).apply { topMargin = dp(8) })
        topBarView.addView(centerWrap)

        topRightCapsule = buildTopRightUtilityCapsule()
        topBarView.addView(topRightCapsule, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)
        ).apply { topMargin = dp(8); marginEnd = dp(10) })

        rootFrame.addView(topBarView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        // 2. Cum nut MomoTalk, Browser & "Sap toi" nho gon ben trai
        comingSoonContainer = buildComingSoonGrid()
        rootFrame.addView(comingSoonContainer, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply { setMargins(dp(12), dp(56), 0, 0) })

        // 3. Vi tri song nhac gon
        musicWidget = LobbyMusicWidget(this).apply {
            onDiscClick = { toggleLobbyMusic() }
            onSkipClick = { skipLobbyMusic() }
            elevation = 0f
            translationZ = 0f
            stateListAnimator = null
        }
        rootFrame.addView(musicWidget, FrameLayout.LayoutParams(
            dp(176), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START
        ).apply { setMargins(dp(12), 0, 0, dp(64)) })

        // 4. The tien trinh (chi hien khi isBusy = true)
        statusText = TextView(this).apply {
            text = "Đang đồng bộ..."
            textSize = 10.5f
            setTextColor(Color.parseColor("#16325C"))
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(5))
                .apply { topMargin = dp(3) }
        }
        progressCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SkewCardDrawable(
                fillColor = Color.parseColor("#F0F8FBFF"),
                strokeColor = Color.parseColor("#38BDF8"),
                strokePx = dp(1.2f),
                skewPx = dp(7).toFloat(),
                cornerPx = dp(5).toFloat(),
                shadowOffsetY = dp(2f).toFloat()
            )
            setPadding(dp(14), dp(7), dp(14), dp(9))
            visibility = View.GONE
            addView(statusText)
            addView(progressBar)
        }
        rootFrame.addView(progressCard, FrameLayout.LayoutParams(
            dp(228), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END
        ).apply { setMargins(0, 0, dp(12), dp(94)) })

        // 5. Thanh dock 8 nut manh & gon, de nhieu khong gian nen
        bottomDockWrap = buildBottomDock()
        rootFrame.addView(bottomDockWrap, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM
        ).apply { setMargins(dp(10), 0, dp(144), dp(4)) })

        // 6. Nut START (Campaign) gon, thanh START de len vung duoi icon
        startBtnView = buildCampaignStartButton()
        rootFrame.addView(startBtnView, FrameLayout.LayoutParams(
            dp(106), dp(82), Gravity.BOTTOM or Gravity.END
        ).apply { setMargins(0, 0, dp(8), dp(4)) })
    }

    // ────────── TOP-LEFT: Lv. Hina (thu gon) ──────────
    private fun buildTopLeftLevelCard(): LinearLayout {
        levelNumText = TextView(this).apply {
            text = "1"
            textSize = 21f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD_ITALIC)
            includeFontPadding = false
            setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#AA000000"))
        }

        val leftLvCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(1), dp(6), dp(1))
            addView(TextView(this@MainActivity).apply {
                text = "Lv."
                textSize = 8.5f
                setTextColor(Color.parseColor("#7DD3FC"))
                setTypeface(null, Typeface.BOLD_ITALIC)
                includeFontPadding = false
            })
            addView(levelNumText)
        }

        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#557DD3FC"))
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(28)).apply { marginEnd = dp(6) }
        }

        defaultAvatarView = steveIcon()
        customAvatarView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            visibility = View.GONE
        }
        val avatarFrame = FrameLayout(this).apply {
            background = roundedBg("#263F64", 4f, "#7DD3FC")
            setPadding(dp(1), dp(1), dp(1), dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(4) }
            addView(defaultAvatarView, matchParentParams())
            addView(customAvatarView, matchParentParams())
        }

        cloudDotView = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#94A3B8"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(5), dp(5)).apply { marginStart = dp(4) }
        }

        cloudStatusText = TextView(this).apply {
            text = "Local"
            textSize = 8f
            setTextColor(Color.parseColor("#CBD5E1"))
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(3) }
        }

        val nameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(avatarFrame)
            addView(TextView(this@MainActivity).apply {
                text = "Hina"
                textSize = 12f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                setShadowLayer(4f, 0f, 1f, Color.parseColor("#AA000000"))
            })
            addView(cloudDotView)
            addView(cloudStatusText)
        }

        expProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 100
            progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#4DFFFFFF"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
                .apply { topMargin = dp(3); bottomMargin = dp(2) }
        }

        expRatioText = TextView(this).apply {
            text = "0/30"
            textSize = 8f
            setTextColor(Color.parseColor("#E2E8F0"))
            setTypeface(null, Typeface.ITALIC)
            includeFontPadding = false
        }

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(nameRow)
            addView(expProgressBar)
            addView(expRatioText)
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SkewCardDrawable(
                fillColor = Color.parseColor("#ED163156"),
                strokeColor = Color.parseColor("#777DD3FC"),
                strokePx = dp(1f),
                skewPx = dp(10).toFloat(),
                cornerPx = 0f,
                gradientEndColor = Color.parseColor("#D9244A7A"),
                leftEdgeFlat = true,
                shadowOffsetY = dp(2f).toFloat()
            )
            setPadding(dp(5), dp(2), dp(15), dp(4))
            addView(leftLvCol)
            addView(divider)
            addView(rightCol)
            attachInteractivePress(this, onAction = {
                if (!isBusy) {
                    HinaBackupUi.showVaultDialog(
                        activity = this@MainActivity,
                        onRestored = { reloadPrefsFromDisk() },
                        onDismissRestore = { enableImmersiveMode() }
                    )
                }
            })
        }
    }

    // ────────── TOP-CENTER: Thoi gian / Dung luong / RAM (+) gon nhe ──────────
    private fun buildTopCenterStatsRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        statPillViews.clear()

        timePillText = makeStatValueText("0s")
        val timeIcon = makeLoppyIconView("stat_time", 19, "#22C55E")
        val timePill = makeStatPill(timeIcon, timePillText, false, dp(68)) {
            showAppStatsDialog()
        }

        storagePillText = makeStatValueText("...")
        storageIconView = makeLoppyIconView("stat_storage", 19, "#F59E0B")
        val storagePill = makeStatPill(storageIconView, storagePillText, false, dp(86)) {
            storageIconView.animate().cancel()
            storageIconView.rotation = 0f
            storageIconView.animate().rotation(360f).setDuration(520L)
                .setInterpolator(DecelerateInterpolator()).start()
            measureAppStorageAsync(showToast = true)
        }

        ramPillText = makeStatValueText("$selectedRam MB")
        val ramIcon = makeLoppyIconView("stat_ram", 19, "#0EA5E9")
        val ramPill = makeStatPill(ramIcon, ramPillText, true, dp(104)) {
            if (!isBusy) {
                ramPlusView.animate().cancel()
                ramPlusView.rotation = 0f
                ramPlusView.animate().rotation(90f).setDuration(220L)
                    .withEndAction { ramPlusView.rotation = 0f }.start()
                showRamSliderDialog()
            }
        }

        statPillViews.addAll(listOf(timePill, storagePill, ramPill))

        row.addView(timePill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)
        ).apply { marginEnd = dp(7) })
        row.addView(storagePill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)
        ).apply { marginEnd = dp(7) })
        row.addView(ramPill, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)
        ))

        return row
    }

    private fun makeStatValueText(initial: String): TextView = TextView(this).apply {
        text = initial
        textSize = 10.5f
        setTextColor(Color.parseColor("#16325C"))
        setTypeface(null, Typeface.BOLD)
        maxLines = 1
        includeFontPadding = false
    }

    private fun makeStatPill(
        iconView: ImageView,
        valueView: TextView,
        showPlus: Boolean,
        minWidthPx: Int,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = minWidthPx
            background = SkewCardDrawable(
                fillColor = Color.parseColor("#F2FAFDFF"),
                strokeColor = Color.parseColor("#99CBD5E1"),
                strokePx = dp(1f),
                skewPx = dp(7).toFloat(),
                cornerPx = dp(4).toFloat(),
                shadowOffsetY = dp(1.5f).toFloat()
            )
            setPadding(dp(10), 0, if (showPlus) dp(8) else dp(11), dp(2))

            addView(iconView.apply {
                layoutParams = LinearLayout.LayoutParams(dp(19), dp(19)).apply { marginEnd = dp(5) }
            })
            addView(valueView, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ))
            if (showPlus) {
                ramPlusView = TextView(this@MainActivity).apply {
                    text = "+"
                    textSize = 15.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#0EA5E9"))
                    setTypeface(null, Typeface.NORMAL)
                    includeFontPadding = false
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(20)).apply { marginStart = dp(4) }
                }
                addView(ramPlusView)
            }
            attachInteractivePress(this, hopTarget = iconView, onAction = onClick)
        }
    }

    // ────────── TOP-RIGHT: Log | An nut | Thoat (gon) ──────────
    private fun buildTopRightUtilityCapsule(): LinearLayout {
        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SkewCardDrawable(
                fillColor = Color.parseColor("#F2FAFDFF"),
                strokeColor = Color.parseColor("#99CBD5E1"),
                strokePx = dp(1f),
                skewPx = dp(7).toFloat(),
                cornerPx = dp(4).toFloat(),
                shadowOffsetY = dp(1.5f).toFloat()
            )
            setPadding(dp(9), 0, dp(9), dp(2))
        }

        logBtnView = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(25))
            val custom = loadLoppyIconBitmap("ic_log")
            val inner: View = if (custom != null) {
                ImageView(this@MainActivity).apply {
                    setImageBitmap(custom)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
            } else {
                MinimalIconView(this@MainActivity, MinimalIconType.MAIL_LOG)
            }
            addView(inner, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
            attachInteractivePress(this, hopTarget = inner, onAction = {
                val f = File(filesDir, "jvm_latest.log")
                if (f.exists()) f.readLines().takeLast(60).forEach { HinaLogger.log("LAST", it) }
                showConsoleDialog(this@MainActivity)
            })
        }
        capsule.addView(logBtnView)

        topRightDiv1 = makeHairlineDivider()
        capsule.addView(topRightDiv1)

        hideUiIconView = MinimalIconView(this, MinimalIconType.GRID_HIDE)
        hideUiBtnView = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(25))
            val custom = loadLoppyIconBitmap("ic_hide_ui")
            val inner: View = if (custom != null) {
                ImageView(this@MainActivity).apply {
                    setImageBitmap(custom)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
            } else {
                hideUiIconView
            }
            addView(inner, FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER))
            attachInteractivePress(this, hopTarget = inner, onAction = { toggleUiVisibility() })
        }
        capsule.addView(hideUiBtnView)

        topRightDiv2 = makeHairlineDivider()
        capsule.addView(topRightDiv2)

        exitBtnView = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(25))
            val custom = loadLoppyIconBitmap("ic_exit")
            val inner: View = if (custom != null) {
                ImageView(this@MainActivity).apply {
                    setImageBitmap(custom)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
            } else {
                MinimalIconView(this@MainActivity, MinimalIconType.EXIT_POWER)
            }
            addView(inner, FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
            attachInteractivePress(this, hopTarget = inner, onAction = { showExitConfirmDialog() })
        }
        capsule.addView(exitBtnView)

        return capsule
    }

    private fun makeHairlineDivider() = View(this).apply {
        setBackgroundColor(Color.parseColor("#6694A3B8"))
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(13)).apply {
            marginStart = dp(2)
            marginEnd = dp(2)
        }
    }

    private fun toggleUiVisibility() {
        if (isTogglingUi) return
        isTogglingUi = true
        uiHidden = !uiHidden

        if (uiHidden) {
            val outAccel = AccelerateInterpolator(1.6f)
            topScrimView.animate().alpha(0f).setDuration(220L).start()
            bottomScrimView.animate().alpha(0f).setDuration(220L).start()

            lvCardView.animate().cancel()
            lvCardView.animate().translationX(-dp(180).toFloat()).translationY(-dp(54).toFloat()).alpha(0f)
                .setDuration(260L).setInterpolator(outAccel)
                .withEndAction { lvCardView.visibility = View.INVISIBLE }.start()

            statPillViews.forEachIndexed { idx, v ->
                v.animate().cancel()
                v.animate().translationY(-dp(52).toFloat()).alpha(0f)
                    .setStartDelay(idx * 25L).setDuration(220L).setInterpolator(outAccel)
                    .withEndAction { v.visibility = View.INVISIBLE }.start()
            }

            comingSoonItems.forEachIndexed { idx, v ->
                v.animate().cancel()
                v.animate().translationX(-dp(96).toFloat()).alpha(0f)
                    .setStartDelay(idx * 22L).setDuration(220L).setInterpolator(outAccel)
                    .withEndAction { v.visibility = View.INVISIBLE }.start()
            }

            musicWidget.animate().cancel()
            musicWidget.animate().translationX(-dp(160).toFloat()).translationY(dp(52).toFloat()).alpha(0f)
                .setDuration(260L).setInterpolator(outAccel)
                .withEndAction { musicWidget.visibility = View.INVISIBLE }.start()

            bottomDockWrap.animate().cancel()
            bottomDockWrap.animate().translationY(dp(84).toFloat()).alpha(0f)
                .setDuration(250L).setInterpolator(outAccel)
                .withEndAction { bottomDockWrap.visibility = View.INVISIBLE }.start()

            startBtnView.animate().cancel()
            startBtnView.animate().translationX(dp(116).toFloat()).translationY(dp(88).toFloat()).alpha(0f)
                .setDuration(260L).setInterpolator(outAccel)
                .withEndAction { startBtnView.visibility = View.INVISIBLE }.start()

            if (progressCard.visibility == View.VISIBLE) {
                progressCard.animate().alpha(0f).setDuration(180L)
                    .withEndAction { progressCard.visibility = View.GONE }.start()
            }

            stopIdlePulse()
            uiHandler.postDelayed({
                logBtnView.visibility = View.GONE
                topRightDiv1.visibility = View.GONE
                topRightDiv2.visibility = View.GONE
                exitBtnView.visibility = View.GONE
                topRightCapsule.background = SkewCardDrawable(
                    fillColor = Color.parseColor("#A6FAFDFF"),
                    strokeColor = Color.parseColor("#AA7DD3FC"),
                    strokePx = dp(1.1f),
                    skewPx = dp(6).toFloat(),
                    cornerPx = dp(4).toFloat(),
                    shadowOffsetY = dp(1.5f).toFloat()
                )
                topRightCapsule.setPadding(dp(5), 0, dp(5), dp(2))
                hideUiIconView.setType(MinimalIconType.EYE_RESTORE)
                isTogglingUi = false
            }, 260L)
        } else {
            logBtnView.visibility = View.VISIBLE
            topRightDiv1.visibility = View.VISIBLE
            topRightDiv2.visibility = View.VISIBLE
            exitBtnView.visibility = View.VISIBLE
            topRightCapsule.background = SkewCardDrawable(
                fillColor = Color.parseColor("#F2FAFDFF"),
                strokeColor = Color.parseColor("#99CBD5E1"),
                strokePx = dp(1f),
                skewPx = dp(7).toFloat(),
                cornerPx = dp(4).toFloat(),
                shadowOffsetY = dp(1.5f).toFloat()
            )
            topRightCapsule.setPadding(dp(9), 0, dp(9), dp(2))
            hideUiIconView.setType(MinimalIconType.GRID_HIDE)

            topScrimView.animate().alpha(1f).setDuration(240L).start()
            bottomScrimView.animate().alpha(1f).setDuration(240L).start()
            lvCardView.visibility = View.VISIBLE
            statPillViews.forEach { it.visibility = View.VISIBLE }
            comingSoonItems.forEach { it.visibility = View.VISIBLE }
            musicWidget.visibility = View.VISIBLE
            bottomDockWrap.visibility = View.VISIBLE
            startBtnView.visibility = View.VISIBLE
            if (isBusy) {
                progressCard.visibility = View.VISIBLE
                progressCard.alpha = 1f
            }

            prepareLobbyOffscreen(skipTopRight = true)
            playLobbyEntranceAnim(skipTopRight = true)
            startIdlePulse()
            uiHandler.postDelayed({ isTogglingUi = false }, 420L)
        }
    }

    // ────────── LEFT: MomoTalk, Browser (Search) & 4 nut "Sap toi" ──────────
    private fun buildComingSoonGrid(): LinearLayout {
        comingSoonItems.clear()
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        listOf("charts", "momotalk", "browser").forEach { slotId ->
            val item = makeComingSoonItem(slotId)
            comingSoonItems.add(item)
            row1.addView(item)
        }

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
        }
        listOf("attendance", "tasks", "cash_shop").forEach { slotId ->
            val item = makeComingSoonItem(slotId)
            comingSoonItems.add(item)
            row2.addView(item)
        }

        wrap.addView(row1)
        wrap.addView(row2)
        return wrap
    }

    private fun makeComingSoonItem(slotId: String): LinearLayout {
        val (iconKey, label, fallbackHex) = when (slotId) {
            "momotalk" -> Triple("btn_momotalk", "MomoTalk", "#FB7185")
            "browser" -> Triple("btn_search", "Tìm kiếm", "#0EA5E9")
            "charts" -> Triple("btn_charts", "Biểu đồ", "#8B5CF6")
            else -> Triple("coming_soon", "Sắp tới", "#38BDF8")
        }
        val iconView = makeLoppyIconView(iconKey, 38, fallbackHex)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(4) }

            addView(iconView, LinearLayout.LayoutParams(dp(38), dp(38)))
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 9.2f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                setShadowLayer(4f, 0f, 1.2f, Color.parseColor("#E60F172A"))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(1) }
            })

            attachInteractivePress(this, hopTarget = iconView, wiggleOnClick = true, onAction = {
                onComingSoonClicked(slotId)
            })
        }
    }

    private fun onComingSoonClicked(slotId: String) {
        when (slotId) {
            "momotalk" -> {
                if (momoTalk == null) {
                    momoTalk = MomoTalkOverlayUi(this, rootFrame, object : MomoTalkOverlayUi.Callbacks {
                        override fun onDismissed() {
                            enableImmersiveMode()
                        }
                    })
                }
                momoTalk?.show()
            }
            "browser" -> openBrowserOverlay()
            "charts" -> openChartsOverlay()
            else -> Toast.makeText(this, "Tính năng \"$slotId\" đang sắp tới!", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openBrowserOverlay() {
        if (browserOverlay == null) {
            browserOverlay = HinaBrowserOverlay(
                activity = this,
                root = rootFrame,
                onVisibilityChanged = { visible ->
                    if (visible) {
                        musicPlayer.onPause()
                        try { bgVideoPlayer?.takeIf { it.isPlaying }?.pause() } catch (_: Exception) {}
                    } else {
                        if (campaignHub?.isShowing != true || campaignHub?.hasCustomBg != true) {
                            try { bgVideoPlayer?.takeIf { !it.isPlaying }?.start() } catch (_: Exception) {}
                        }
                        musicPlayer.onResume()
                        enableImmersiveMode()
                    }
                },
                onFullscreenChanged = { isFullscreen ->
                    if (!isFullscreen) enableImmersiveMode()
                }
            )
        }
        browserOverlay?.show()
    }

    private fun openChartsOverlay() {
        if (chartsOverlay == null) {
            chartsOverlay = ChartsOverlayUi(
                activity = this,
                hostRoot = rootFrame,
                onPickImage = { intent ->
                    runCatching { chartImagePicker.launch(intent) }
                        .onFailure {
                            chartsOverlay?.handleImagePickerResult(Activity.RESULT_CANCELED, null)
                            Toast.makeText(this, "Máy không có trình chọn ảnh", Toast.LENGTH_SHORT).show()
                        }
                },
                onVisibilityChanged = { visible ->
                    if (visible) {
                        try { bgVideoPlayer?.takeIf { it.isPlaying }?.pause() } catch (_: Exception) {}
                    } else {
                        if (browserOverlay?.isShowing() != true &&
                            (campaignHub?.isShowing != true || campaignHub?.hasCustomBg != true)
                        ) {
                            try { bgVideoPlayer?.takeIf { !it.isPlaying }?.start() } catch (_: Exception) {}
                        }
                        enableImmersiveMode()
                    }
                }
            )
        }
        chartsOverlay?.show()
    }

    // ────────── BOTTOM: Thanh dock 8 nut (manh 28dp, icon 36dp gon thoang) ──────────
    private fun buildBottomDock(): FrameLayout {
        dockButtonViews.clear()
        val wrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        dockBgView = View(this).apply {
            background = SkewCardDrawable(
                fillColor = Color.parseColor("#F5FAFDFF"),
                strokeColor = Color.parseColor("#DDF1F5F9"),
                strokePx = dp(1f),
                skewPx = dp(6).toFloat(),
                cornerPx = dp(4).toFloat(),
                shadowOffsetY = dp(2f).toFloat()
            )
            elevation = 0f
        }
        wrap.addView(dockBgView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(28), Gravity.BOTTOM
        ))

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM or Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            elevation = 0f
            setPadding(dp(8), 0, dp(8), 0)
        }

        val bWall = makeDockButtonWithRef("btn_wallpaper", "Đổi nền", "#38BDF8") {
            if (!isBusy) openBgMediaPicker()
        }
        row.addView(bWall.container)

        val bNext = makeDockButtonWithRef("btn_music_next", "Đổi nhạc", "#0EA5E9") {
            musicWidget.playSkipNudge()
            skipLobbyMusic()
        }
        musicNextIconView = bNext.iconView
        row.addView(bNext.container)

        val bToggle = makeDockButtonWithRef("btn_music_toggle", "Tắt nhạc", "#0284C7") {
            musicWidget.playToggleBounce()
            toggleLobbyMusic()
        }
        musicToggleIconView = bToggle.iconView
        musicToggleLabel = bToggle.labelView
        musicToggleDot = bToggle.dotView
        row.addView(bToggle.container)

        val bSet = makeDockButtonWithRef("btn_settings", "Cài đặt", "#2563EB") {
            if (!isBusy) showSettingsDialog()
        }
        row.addView(bSet.container)

        val bSocial = makeDockButtonWithRef("btn_cloud", "Sao lưu", "#0EA5E9") {
            if (!isBusy) {
                HinaBackupUi.showVaultDialog(
                    activity = this,
                    onRestored = { reloadPrefsFromDisk() },
                    onDismissRestore = { enableImmersiveMode() }
                )
            }
        }
        socialCloudDot = bSocial.dotView
        row.addView(bSocial.container)

        val bFolder = makeDockButtonWithRef("btn_folder", "Thư mục", "#1D4ED8") {
            if (!isBusy) openGameFolder()
        }
        row.addView(bFolder.container)

        val bShop = makeDockButtonWithRef("btn_mod_shop", "Mod Shop", "#0284C7") {
            if (!isBusy) openModShopDialog()
        }
        modCountBadge = TextView(this).apply {
            text = "0"
            textSize = 7.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundedBg("#0284C7", 8f, "#FFFFFF")
            setPadding(dp(3), 0, dp(3), 0)
            visibility = View.GONE
        }
        bShop.iconHolder.addView(modCountBadge, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(13), Gravity.TOP or Gravity.END
        ).apply { setMargins(0, 0, -dp(2), 0) })
        row.addView(bShop.container)

        val bPc = makeDockButtonWithRef("btn_pc", "Kết nối PC", "#0369A1") {
            if (!isBusy) showRemotePcConnectDialog()
        }
        row.addView(bPc.container)

        dockButtonViews.addAll(
            listOf(bWall.container, bNext.container, bToggle.container, bSet.container,
                bSocial.container, bFolder.container, bShop.container, bPc.container)
        )

        wrap.addView(row, matchParentParams())
        row.bringToFront()
        return wrap
    }

    private data class DockButtonRefs(
        val container: LinearLayout,
        val iconHolder: FrameLayout,
        val iconView: ImageView,
        val labelView: TextView,
        val dotView: View
    )

    private fun makeDockButtonWithRef(
        iconKey: String,
        label: String,
        fallbackHex: String,
        onClick: () -> Unit
    ): DockButtonRefs {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setPadding(dp(1), 0, dp(1), 0)
        }

        val iconView = makeLoppyIconView(iconKey, 36, fallbackHex)
        val dotView = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#22C55E"))
                setStroke(dp(1f), Color.WHITE)
            }
            visibility = View.GONE
        }

        val iconHolder = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            addView(iconView, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
            addView(dotView, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(1), 0, 0)
            })
        }

        val labelView = TextView(this).apply {
            text = label
            textSize = 8.5f
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(3) }
        }

        container.addView(iconHolder)
        container.addView(labelView)
        attachInteractivePress(container, hopTarget = iconHolder, onAction = onClick)
        return DockButtonRefs(container, iconHolder, iconView, labelView, dotView)
    }

    // ────────── BOTTOM-RIGHT: Nut START (Campaign) ──────────
    private fun buildCampaignStartButton(): FrameLayout {
        val btn = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        // Folder dat TRUOC de bang ron START de len ~18dp vung day icon
        startIconWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        val folderView = makeLoppyIconView("btn_start", 72, "#38BDF8")
        startIconWrap.addView(folderView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        startStateDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FDE047"))
                setStroke(dp(1.2f), Color.WHITE)
            }
        }
        startIconWrap.addView(startStateDot, FrameLayout.LayoutParams(
            dp(11), dp(11), Gravity.TOP or Gravity.END
        ).apply { setMargins(0, dp(3), dp(2), 0) })

        btn.addView(startIconWrap, FrameLayout.LayoutParams(
            dp(92), dp(72), Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = 0 })

        val banner = FrameLayout(this).apply {
            background = SkewCardDrawable(
                fillColor = Color.parseColor("#16325C"),
                strokeColor = Color.parseColor("#887DD3FC"),
                strokePx = dp(1.2f),
                skewPx = dp(7).toFloat(),
                cornerPx = dp(4).toFloat(),
                gradientEndColor = Color.parseColor("#244E87"),
                shadowOffsetY = dp(2f).toFloat()
            )
            elevation = 0f
        }
        banner.addView(TextView(this).apply {
            text = "START"
            textSize = 13f
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD_ITALIC)
            setTextColor(Color.WHITE)
            setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#AA000000"))
        }, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply { setMargins(dp(4), 0, dp(4), dp(2)) })

        btn.addView(banner, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(28), Gravity.BOTTOM
        ))
        banner.bringToFront()

        attachInteractivePress(btn, hopTarget = startIconWrap, onAction = {
            if (!isBusy) openCampaignScreen()
        })
        return btn
    }

    // ────────── MO MAN HINH CAMPAIGN RIENG (CampaignHubUi.kt) ──────────
    private fun shortMcBadgeLabel(): String = when {
        isLaunchReady -> "Sẵn sàng"
        cachedStateShort.contains("•") -> cachedStateShort.substringBefore("•").trim()
        else -> cachedStateShort
    }

    private fun openCampaignScreen() {
        if (campaignHub == null) {
            campaignHub = CampaignHubUi(this, rootFrame, object : CampaignHubUi.Callbacks {
                override fun onOpenMinecraft() {
                    if (!isBusy) showCampaignHubDialog()
                }
                override fun onOpenOpsu() {
                    musicPlayer.onPause()
                    startActivity(Intent(this@MainActivity, OpsuActivity::class.java))
                }
                override fun onOpenPs1() {
                    musicPlayer.onPause()
                    startActivity(Intent(this@MainActivity, RetroActivity::class.java))
                }
                override fun onLaunchBoardGame(gameId: String): Boolean {
                    if (gameId == "chess") {
                        val overlay = boardGameOverlay ?: BoardGameOverlayUi(
                            context = this@MainActivity,
                            hostRoot = rootFrame,
                            callbacks = object : BoardGameOverlayUi.Callbacks {
                                override fun onDismissed() {
                                    if (bgVideoPausedByBoardGame) {
                                        bgVideoPausedByBoardGame = false
                                        try { bgVideoPlayer?.takeIf { !it.isPlaying }?.start() } catch (_: Exception) {}
                                    }
                                    // Nếu muốn bật lại nhạc nền launcher khi thoát cờ (chỉ mở nếu musicPlayer có hàm onResume()):
                                    // musicPlayer.onResume()
                                    enableImmersiveMode()
                                }
                            }
                        ).also { boardGameOverlay = it }

                        if (!overlay.isShowing) {
                            val wasBgPlaying = try { bgVideoPlayer?.isPlaying == true } catch (_: Exception) { false }
                            bgVideoPausedByBoardGame = wasBgPlaying
                            if (wasBgPlaying) {
                                try { bgVideoPlayer?.pause() } catch (_: Exception) {}
                            }
                            // Nếu muốn tạm dừng nhạc nền launcher khi chơi cờ:
                            // musicPlayer.onPause()
                            overlay.show()
                        }
                        return true
                    }
                    return false
                }
                override fun onOpenStats() {
                    showAppStatsDialog()
                }
                override fun onRefreshStorage() {
                    measureAppStorageAsync(showToast = true)
                }
                override fun onOpenRam() {
                    if (!isBusy) showRamSliderDialog()
                }
                override fun onOpenSettings() {
                    if (!isBusy) showSettingsDialog()
                }
                override fun onWillShow(hasCustomBg: Boolean) {
                    if (hasCustomBg) {
                        try { bgVideoPlayer?.takeIf { it.isPlaying }?.pause() } catch (_: Exception) {}
                    }
                }
                override fun onDismissed() {
                    try { bgVideoPlayer?.takeIf { !it.isPlaying }?.start() } catch (_: Exception) {}
                    enableImmersiveMode()
                }
            })
        }

        val totalSec = HinaAppStats.getTotalSeconds(this)
        val storageTxt = if (cachedStorageBytes >= 0L) HinaAppStats.formatBytes(cachedStorageBytes) else "..."
        campaignHub?.show(
            initialTime = HinaAppStats.formatCompactDuration(totalSec),
            initialStorage = storageTxt,
            initialRam = "$selectedRam MB",
            mcBadgeLabel = shortMcBadgeLabel(),
            mcBadgeReady = isLaunchReady
        )
    }

    // ────────── MO THU MUC AN TOAN ──────────
    private fun openGameFolder() {
        try {
            val rootDir = filesDir.apply { mkdirs() }
            HinaLogger.log("FOLDER", "Mở GameFolderActivity: ${rootDir.absolutePath}")
            startActivity(Intent(this, GameFolderActivity::class.java).apply {
                putExtra(GameFolderActivity.EXTRA_GAME_DIR, rootDir.absolutePath)
            })
        } catch (e: Exception) {
            HinaLogger.log("ERR", "Lỗi mở thư mục: ${e.message}")
            Toast.makeText(this, "Không mở được thư mục: ${e.message}", Toast.LENGTH_LONG).show()
            showConsoleDialog(this)
        }
    }

    // ────────── HOP THOAI MINECRAFT ──────────
    private fun showCampaignHubDialog() {
        val isMod = GamePrep.isModernProfile(selectedVersionId)
        val packs = ModManagerUi.countResourcePacks(filesDir, isMod)
        val worlds = ModManagerUi.countWorlds(filesDir, isMod)

        lateinit var dialog: AlertDialog
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#F5162C4A", 14f, "#7DD3FC")
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        shell.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            addView(TextView(this@MainActivity).apply {
                text = "MINECRAFT JAVA EDITION"
                textSize = 15f
                letterSpacing = 0.06f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#7DD3FC"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@MainActivity).apply {
                text = cachedStateShort
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (isLaunchReady) "#86EFAC" else "#FDE68A"))
            })
        })

        val mcCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#E61E3A5F", 11f, "#4ADE80")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val mcTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(grassIcon().apply {
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(7) }
            })
            addView(TextView(this@MainActivity).apply {
                text = "Minecraft Java Edition"
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            dialogVerPill = TextView(this@MainActivity).apply {
                text = shortVerLabel(selectedVersionId)
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#7DD3FC"))
                background = roundedBg("#990B1220", 6f, "#38BDF8")
                setPadding(dp(7), dp(2), dp(7), dp(2))
            }
            addView(dialogVerPill)
        }
        mcCard.addView(mcTitleRow)

        dialogMcMainText = TextView(this).apply {
            text = cachedPlayMain
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#86EFAC"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        dialogMcSubText = TextView(this).apply {
            text = cachedPlaySub
            textSize = 10.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        mcCard.addView(dialogMcMainText)
        mcCard.addView(dialogMcSubText)

        val mcBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        mcBtns.addView(ModManagerUi.actionBtn(this, "VÀO GAME", "#16A34A", "#86EFAC") {
            dialog.dismiss()
            startPrepareAndLaunch(selectedVersionId, playerName, selectedRam)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 1.2f).apply { marginEnd = dp(6) } })
        mcBtns.addView(ModManagerUi.actionBtn(this, "Phiên bản", "#0F2942", "#38BDF8") {
            showVersionPickerDialog()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 0.9f).apply { marginEnd = dp(6) } })
        mcBtns.addView(ModManagerUi.actionBtn(this, "Tài nguyên & Map", "#3B2F12", "#FBBF24") {
            openPacksAndWorldsDialog()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 1.2f) })
        mcCard.addView(mcBtns)

        dialogPackPill = TextView(this).apply {
            text = "Đang có: $packs gói tài nguyên • $worlds map • $selectedRam MB RAM"
            textSize = 9.5f
            setTextColor(Color.parseColor("#93C5FD"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        mcCard.addView(dialogPackPill)
        shell.addView(mcCard)

        shell.addView(ModManagerUi.actionBtn(this, "ĐÓNG", "#334155", "#94A3B8") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)) })

        val dialogRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                ScrollView(this@MainActivity).apply {
                    isVerticalScrollBarEnabled = false
                    addView(shell)
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        dialog = ModManagerUi.showStyledDialog(this, dialogRoot)
        activeStartDialog = dialog
        dialog.setOnDismissListener {
            activeStartDialog = null
            dialogMcMainText = null
            dialogMcSubText = null
            dialogVerPill = null
            dialogPackPill = null
            enableImmersiveMode()
        }
    }

    // ────────── HOP THOAI RAM / THONG KE / THOAT ──────────
    private fun showRamSliderDialog() {
        val (availMb, totalMb) = HinaAppStats.readDeviceRamMb(this)
        val savedProg = prefs.getInt("ram_progress", 1).coerceAtLeast(0)
        val maxProg = maxOf(savedProg, ((totalMb * 3 / 4) / 512 - 1).coerceIn(3, 15))
        var pendingProg = savedProg

        lateinit var dialog: AlertDialog
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#F5FFFFFF", 14f, "#7DD3FC")
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        shell.addView(TextView(this).apply {
            text = "PHÂN BỔ RAM ỨNG DỤNG"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
        })
        shell.addView(TextView(this).apply {
            text = "Thiết bị: còn trống $availMb MB / tổng $totalMb MB"
            textSize = 11f
            setTextColor(Color.parseColor("#475569"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2); bottomMargin = dp(10) }
        })

        val valLabel = TextView(this).apply {
            text = "${(pendingProg + 1) * 512} MB"
            textSize = 22f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0284C7"))
        }
        val hintLabel = TextView(this).apply {
            text = ramHintText((pendingProg + 1) * 512, totalMb)
            textSize = 10.5f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#64748B"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        shell.addView(valLabel)
        shell.addView(hintLabel)

        val seek = SeekBar(this).apply {
            max = maxProg
            progress = pendingProg
            progressTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#0EA5E9"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    pendingProg = progress
                    val mb = (progress + 1) * 512
                    valLabel.text = "$mb MB"
                    hintLabel.text = ramHintText(mb, totalMb)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        shell.addView(seek)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makeLightBtn("HỦY", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) } })
        btnRow.addView(makeLightBtn("LƯU RAM", "#0284C7", "#FFFFFF", "#7DD3FC") {
            selectedRam = (pendingProg + 1) * 512
            prefs.edit().putInt("ram_progress", pendingProg).apply()
            ramPillText.text = "$selectedRam MB"
            campaignHub?.updateTopStats(ram = "$selectedRam MB")
            ramPillText.animate().cancel()
            ramPillText.scaleX = 1.18f
            ramPillText.scaleY = 1.18f
            ramPillText.animate().scaleX(1f).scaleY(1f).setDuration(260L)
                .setInterpolator(OvershootInterpolator(2.2f)).start()
            updateVersionUI()
            dialog.dismiss()
            Toast.makeText(this, "Đã đặt RAM: $selectedRam MB", Toast.LENGTH_SHORT).show()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 1.3f) })
        shell.addView(btnRow)

        dialog = AlertDialog.Builder(this).setView(shell).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { enableImmersiveMode() }
            show()
        }
    }

    private fun ramHintText(mb: Int, totalMb: Int): String {
        return when {
            mb > totalMb * 0.7 -> "⚠ Khá sát giới hạn máy, dễ bị văng app!"
            mb >= 1536 -> "Khuyến nghị tốt cho Fabric / Forge & mod nặng"
            mb >= 1024 -> "Ổn định cho Minecraft thường & tác vụ nhẹ"
            else -> "Tiết kiệm RAM (nên tăng lên ≥1024 MB nếu chơi mod)"
        }
    }

    private fun showAppStatsDialog() {
        val totalSec = HinaAppStats.getTotalSeconds(this)
        val prog = HinaAppStats.computeLevelProgress(totalSec)
        val (availMb, totalMb) = HinaAppStats.readDeviceRamMb(this)
        val storageText = if (cachedStorageBytes >= 0L) HinaAppStats.formatBytes(cachedStorageBytes) else "Đang đo..."

        lateinit var dialog: AlertDialog
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#F5FFFFFF", 14f, "#7DD3FC")
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        shell.addView(TextView(this).apply {
            text = "THỐNG KÊ HINA STUDIO"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            setPadding(0, 0, 0, dp(8))
        })
        shell.addView(TextView(this).apply {
            text = buildString {
                appendLine("• Cấp độ: Lv. ${prog.level} (EXP ${prog.curExp}/${prog.nextExp})")
                appendLine("• Tổng thời gian dùng: ${HinaAppStats.formatFullDuration(totalSec)}")
                appendLine("• Số lần mở app: ${HinaAppStats.getLaunchCount(this@MainActivity)} lần")
                appendLine("• Dung lượng nội bộ: $storageText")
                append("• RAM app / trống máy: $selectedRam MB / $availMb MB (tổng $totalMb MB)")
            }
            textSize = 11.5f
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, 0, 0, dp(12))
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeLightBtn("Mở thư mục", "#E0F2FE", "#0369A1", "#7DD3FC") {
            dialog.dismiss()
            openGameFolder()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 1.1f).apply { marginEnd = dp(8) } })
        row.addView(makeLightBtn("Đóng", "#2B3E5C", "#FDE047", "#38BDF8") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f) })
        shell.addView(row)

        dialog = AlertDialog.Builder(this).setView(shell).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { enableImmersiveMode() }
            show()
        }
    }

    private fun showExitConfirmDialog() {
        lateinit var dialog: AlertDialog
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#F5FFFFFF", 14f, "#7DD3FC")
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        shell.addView(TextView(this).apply {
            text = "THOÁT HINA STUDIO?"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
            setPadding(0, 0, 0, dp(6))
        })
        shell.addView(TextView(this).apply {
            text = "Bạn muốn đóng hẳn ứng dụng hay tạm ẩn (Chờ)?"
            textSize = 11.5f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, 0, 0, dp(12))
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeLightBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 0.9f).apply { marginEnd = dp(6) } })
        row.addView(makeLightBtn("Chờ", "#E0F2FE", "#0369A1", "#7DD3FC") {
            dialog.dismiss()
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 0.9f).apply { marginEnd = dp(6) } })
        row.addView(makeLightBtn("Thoát hẳn", "#EF4444", "#FFFFFF", "#DC2626") {
            dialog.dismiss()
            finishAffinity()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(36), 1.1f) })
        shell.addView(row)

        dialog = AlertDialog.Builder(this).setView(shell).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { enableImmersiveMode() }
            show()
        }
    }

    // ────────── HOAT ANH TUONG TAC & TRUOT TU GOC ──────────
    private fun attachInteractivePress(
        view: View,
        hopTarget: View? = null,
        wiggleOnClick: Boolean = false,
        onAction: () -> Unit
    ) {
        val pressInterp = DecelerateInterpolator()
        val springInterp = OvershootInterpolator(2.6f)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(0.92f)
                        .scaleY(0.88f)
                        .translationY(dp(2).toFloat())
                        .setDuration(75L)
                        .setInterpolator(pressInterp)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(240L)
                        .setInterpolator(springInterp)
                        .start()
                }
            }
            false
        }
        view.setOnClickListener {
            if (hopTarget != null) {
                hopTarget.animate().cancel()
                hopTarget.translationY = -dp(6).toFloat()
                hopTarget.animate()
                    .translationY(0f)
                    .setDuration(280L)
                    .setInterpolator(OvershootInterpolator(2.8f))
                    .start()
            }
            if (wiggleOnClick) {
                view.animate().cancel()
                view.rotation = -8f
                view.animate().rotation(8f).setDuration(70L).withEndAction {
                    view.animate().rotation(-5f).setDuration(65L).withEndAction {
                        view.animate().rotation(0f).setDuration(120L)
                            .setInterpolator(OvershootInterpolator(2.2f)).start()
                    }.start()
                }.start()
            }
            onAction()
        }
    }

    private fun prepareLobbyOffscreen(skipTopRight: Boolean = false) {
        lvCardView.alpha = 0f
        lvCardView.translationX = -dp(160).toFloat()
        lvCardView.translationY = -dp(52).toFloat()

        statPillViews.forEach {
            it.alpha = 0f
            it.translationY = -dp(44).toFloat()
            it.scaleX = 0.92f
            it.scaleY = 0.92f
        }

        if (!skipTopRight) {
            topRightCapsule.alpha = 0f
            topRightCapsule.translationX = dp(110).toFloat()
            topRightCapsule.translationY = -dp(40).toFloat()
        }

        comingSoonItems.forEach {
            it.alpha = 0f
            it.translationX = -dp(76).toFloat()
            it.translationY = -dp(20).toFloat()
            it.scaleX = 0.85f
            it.scaleY = 0.85f
        }

        musicWidget.alpha = 0f
        musicWidget.translationX = -dp(140).toFloat()
        musicWidget.translationY = dp(52).toFloat()

        bottomDockWrap.alpha = 0f
        bottomDockWrap.translationY = dp(82).toFloat()
        dockButtonViews.forEach {
            it.alpha = 0f
            it.translationX = -dp(18).toFloat()
            it.translationY = dp(32).toFloat()
            it.scaleX = 0.82f
            it.scaleY = 0.82f
        }

        startBtnView.alpha = 0f
        startBtnView.translationX = dp(116).toFloat()
        startBtnView.translationY = dp(88).toFloat()
        startBtnView.scaleX = 0.86f
        startBtnView.scaleY = 0.86f
    }

    private fun playLobbyEntranceAnim(skipTopRight: Boolean = false) {
        val soft = DecelerateInterpolator(2.2f)
        val bounce = OvershootInterpolator(1.35f)
        val pop = OvershootInterpolator(1.9f)

        lvCardView.animate().translationX(0f).translationY(0f).alpha(1f)
            .setDuration(420L).setInterpolator(soft).start()

        statPillViews.forEachIndexed { idx, v ->
            v.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(55L + idx * 55L).setDuration(380L).setInterpolator(bounce).start()
        }

        if (!skipTopRight) {
            topRightCapsule.animate().translationX(0f).translationY(0f).alpha(1f)
                .setStartDelay(95L).setDuration(400L).setInterpolator(soft).start()
        }

        comingSoonItems.forEachIndexed { idx, v ->
            v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(90L + idx * 45L).setDuration(390L).setInterpolator(pop).start()
        }

        musicWidget.animate().translationX(0f).translationY(0f).alpha(1f)
            .setStartDelay(170L).setDuration(430L).setInterpolator(bounce).start()

        bottomDockWrap.animate().translationY(0f).alpha(1f)
            .setStartDelay(70L).setDuration(360L).setInterpolator(soft).start()

        dockButtonViews.forEachIndexed { idx, v ->
            v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                .setStartDelay(120L + idx * 38L).setDuration(380L).setInterpolator(pop).start()
        }

        startBtnView.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
            .setStartDelay(160L).setDuration(430L).setInterpolator(bounce).start()
    }

    private fun startIdlePulse() {
        stopIdlePulse()
        if (!::startStateDot.isInitialized || uiHidden) return
        startDotPulseAnim = ObjectAnimator.ofFloat(startStateDot, View.ALPHA, 1f, 0.45f).apply {
            duration = 950L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopIdlePulse() {
        startDotPulseAnim?.cancel()
        startDotPulseAnim = null
        if (::startStateDot.isInitialized) startStateDot.alpha = 1f
    }

    // ────────── CAC HAM TIEN ICH & ICON LOPPY_ICONS ──────────
    private fun loadLoppyIconBitmap(baseName: String): Bitmap? {
        iconCache[baseName]?.let { return it }
        val exts = arrayOf("png", "webp", "jpg", "jpeg")
        for (ext in exts) {
            val path = "$ICON_FOLDER/$baseName.$ext"
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue

                val maxDim = if (baseName == "btn_start") 400 else 256
                var sample = 1
                while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                    sample *= 2
                }
                assets.open(path).use { inp ->
                    val bmp = BitmapFactory.decodeStream(inp, null, BitmapFactory.Options().apply { inSampleSize = sample })
                    if (bmp != null) {
                        iconCache[baseName] = bmp
                        return bmp
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun makeLoppyIconView(iconKey: String, sizeDp: Int, fallbackHex: String): ImageView {
        val bmp = loadLoppyIconBitmap(iconKey) ?: createFallbackBadgeBitmap(iconKey, fallbackHex)
        return ImageView(this).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }
    }

    private fun createFallbackBadgeBitmap(key: String, accentHex: String): Bitmap {
        val s = 96
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val accent = Color.parseColor(accentHex)

        if (key == "btn_start") {
            p.color = accent
            val path = Path().apply {
                moveTo(30f, 18f)
                lineTo(74f, 48f)
                lineTo(30f, 78f)
                close()
            }
            c.drawPath(path, p)
            return bmp
        }

        p.color = Color.argb(38, Color.red(accent), Color.green(accent), Color.blue(accent))
        c.drawRoundRect(RectF(10f, 10f, 86f, 86f), 22f, 22f, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = 5f
        p.color = accent
        c.drawRoundRect(RectF(12f, 12f, 84f, 84f), 20f, 20f, p)

        val sym = when (key) {
            "btn_wallpaper" -> "BG"
            "btn_music_next" -> "»"
            "btn_music_toggle" -> "♪"
            "btn_settings" -> "⚙"
            "btn_cloud" -> "☁"
            "btn_folder" -> "[]"
            "btn_mod_shop" -> "+"
            "btn_pc" -> "PC"
            "stat_time" -> "⏱"
            "stat_storage" -> "DB"
            "stat_ram" -> "RAM"
            "btn_momotalk" -> "MT"
            "btn_search" -> "WEB"
            "btn_charts" -> "BĐ"
            else -> "★"
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textAlign = Paint.Align.CENTER
            textSize = if (sym.length >= 3) 22f else 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val ty = s * 0.5f - (tp.descent() + tp.ascent()) * 0.5f
        c.drawText(sym, s * 0.5f, ty, tp)
        return bmp
    }

    private fun makeLightBtn(label: String, bgHex: String, fgHex: String, strokeHex: String, onClick: () -> Unit) =
        Button(this).apply {
            text = label
            textSize = 11.5f
            setTextColor(Color.parseColor(fgHex))
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(bgHex, 8f, strokeHex)
            backgroundTintList = null
            minWidth = 0
            minimumWidth = 0
            setOnClickListener { onClick() }
        }

    private fun matchParentParams() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    // ────────── VONG DOI ──────────
    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
        sessionStartMs = System.currentTimeMillis()
        uiHandler.removeCallbacks(statsTicker)
        uiHandler.postDelayed(statsTicker, STATS_TICK_MS)

        val browserOpen = browserOverlay?.isShowing() == true
        val chartsOpen = chartsOverlay?.isShowing == true
        if (!browserOpen) {
            musicPlayer.onResume()
        }
        startIdlePulse()
        campaignHub?.onResume()
        browserOverlay?.onHostResume()
        boardGameOverlay?.onResume()
        chartsOverlay?.onResume()
        if (!browserOpen && !chartsOpen && (campaignHub?.isShowing != true || campaignHub?.hasCustomBg != true)) {
            try {
                val mp = bgVideoPlayer
                if (mp != null && !mp.isPlaying) mp.start()
            } catch (_: Exception) {}
        }
        if (::ramPillText.isInitialized) {
            reloadPrefsFromDisk()
            measureAppStorageAsync()
        }
    }

    override fun onPause() {
        stopIdlePulse()
        uiHandler.removeCallbacks(statsTicker)
        flushSessionUsage()
        musicPlayer.onPause()
        campaignHub?.onPause()
        browserOverlay?.onHostPause()
        boardGameOverlay?.onPause()
        chartsOverlay?.onPause()
        try {
            val mp = bgVideoPlayer
            if (mp != null && mp.isPlaying) mp.pause()
        } catch (_: Exception) {}
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (boardGameOverlay?.isShowing == true) {
            boardGameOverlay?.dispatchBackToWeb()
            return
        }
        if (chartsOverlay?.isShowing == true) {
            chartsOverlay?.handleBack()
            return
        }
        if (campaignHub?.handleBack() == true) {
            return
        }
        if (browserOverlay?.handleBack() == true) {
            return
        }
        if (momoTalk?.isShowing == true) {
            momoTalk?.dismiss()
            return
        }
        if (campaignHub?.isShowing == true) {
            campaignHub?.dismiss()
            return
        }
        super.onBackPressed()
    }

    override fun onDestroy() {
        stopIdlePulse()
        uiHandler.removeCallbacksAndMessages(null)
        flushSessionUsage()
        browserOverlay?.release()
        browserOverlay = null
        boardGameOverlay?.release()
        chartsOverlay?.release()
        chartsOverlay = null
        momoTalk?.release()
        campaignHub?.release()
        musicWidget.release()
        releaseVideoPlayer()
        musicPlayer.release()
        super.onDestroy()
    }

    private fun flushSessionUsage() {
        if (sessionStartMs <= 0L) return
        val now = System.currentTimeMillis()
        val deltaSec = (now - sessionStartMs) / 1000L
        if (deltaSec > 0L) {
            HinaAppStats.addUsageSeconds(this, deltaSec)
            sessionStartMs = now
        }
    }

    private fun reloadPrefsFromDisk() {
        playerName = prefs.getString("player", "Steve") ?: "Steve"
        selectedRam = (prefs.getInt("ram_progress", 1) + 1) * 512
        showSnapshots = prefs.getBoolean("show_snapshots", false)
        selectedVersionId = prefs.getString("last_version", selectedVersionId) ?: selectedVersionId
        if (::ramPillText.isInitialized) ramPillText.text = "$selectedRam MB"
        campaignHub?.updateTopStats(ram = "$selectedRam MB")
        refreshLevelAndTimeViews()
        refreshCloudStateViews()
        refreshLobbyAvatar()
        refreshCustomWallpaper()
        refreshBadges()
        if (::startBtnView.isInitialized && !isBusy) updateVersionUI()
    }

    private fun refreshLevelAndTimeViews() {
        val totalSec = HinaAppStats.getTotalSeconds(this)
        val prog = HinaAppStats.computeLevelProgress(totalSec)
        val compact = HinaAppStats.formatCompactDuration(totalSec)
        if (::levelNumText.isInitialized) levelNumText.text = prog.level.toString()
        if (::expProgressBar.isInitialized) expProgressBar.progress = (prog.ratio * 1000f).toInt()
        if (::expRatioText.isInitialized) expRatioText.text = "${prog.curExp}/${prog.nextExp}"
        if (::timePillText.isInitialized) timePillText.text = compact
        campaignHub?.updateTopStats(time = compact)
    }

    private fun refreshCloudStateViews() {
        val linked = HinaBackupVault.getSession(this) != null
        val dotHex = if (linked) "#4ADE80" else "#94A3B8"
        cloudDotView.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(dotHex))
        }
        cloudStatusText.text = if (linked) "Cloud" else "Local"
        cloudStatusText.setTextColor(Color.parseColor(if (linked) "#86EFAC" else "#CBD5E1"))
        socialCloudDot.visibility = if (linked) View.VISIBLE else View.GONE
    }

    private fun measureAppStorageAsync(showToast: Boolean = false) {
        if (isMeasuringStorage) return
        isMeasuringStorage = true
        Thread {
            val bytes = HinaAppStats.computeAppStorageBytes(filesDir, cacheDir)
            runOnUiThread {
                isMeasuringStorage = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                cachedStorageBytes = bytes
                val formatted = HinaAppStats.formatBytes(bytes)
                storagePillText.text = formatted
                campaignHub?.updateTopStats(storage = formatted)
                if (showToast) {
                    Toast.makeText(this, "Dung lượng ứng dụng: $formatted", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun toggleLobbyMusic() {
        if (!musicPlayer.hasTracks()) {
            Toast.makeText(this, "Chưa có file nhạc trong assets/music/", Toast.LENGTH_SHORT).show()
            return
        }
        val muted = musicPlayer.toggleMute()
        prefs.edit().putBoolean("bgm_muted", muted).apply()
        refreshMusicBtnState()
    }

    private fun skipLobbyMusic() {
        val trackName = musicPlayer.nextTrack()
        if (trackName == null) {
            Toast.makeText(this, "Chưa có file nhạc trong assets/music/", Toast.LENGTH_SHORT).show()
        } else {
            prefs.edit().putBoolean("bgm_muted", false).apply()
            refreshMusicBtnState()
            Toast.makeText(this, "♪ $trackName", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshMusicBtnState() {
        val hasTracks = musicPlayer.hasTracks()
        val muted = musicPlayer.isMuted
        val active = hasTracks && !muted

        musicToggleIconView.alpha = if (active) 1f else 0.5f
        val altMuted = if (muted) loadLoppyIconBitmap("btn_music_muted") else null
        if (altMuted != null) {
            musicToggleIconView.setImageBitmap(altMuted)
        } else {
            val normal = loadLoppyIconBitmap("btn_music_toggle") ?: createFallbackBadgeBitmap("btn_music_toggle", "#0284C7")
            musicToggleIconView.setImageBitmap(normal)
        }
        musicToggleLabel.text = if (muted) "Bật nhạc" else "Tắt nhạc"
        musicToggleDot.visibility = if (hasTracks) View.VISIBLE else View.GONE
        musicToggleDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(if (active) "#22C55E" else "#EF4444"))
            setStroke(dp(1f), Color.WHITE)
        }
        musicNextIconView.alpha = if (hasTracks) 1f else 0.45f
    }

    private fun refreshLobbyAvatar() {
        val headBmp = SkinAndWorldManager.loadLobbyHeadBitmap(filesDir, 96)
        if (headBmp != null) {
            customAvatarView.setImageBitmap(headBmp)
            customAvatarView.visibility = View.VISIBLE
            defaultAvatarView.visibility = View.GONE
        } else {
            customAvatarView.setImageBitmap(null)
            customAvatarView.visibility = View.GONE
            defaultAvatarView.visibility = View.VISIBLE
        }
    }

    // ────────── CAC LUONG CHUC NANG GIU NGUYEN ──────────
    private fun openModShopDialog() {
        val forgeReady = ForgeInstaller.isInstalled(filesDir)
        val fabricReady = FabricInstaller.isInstalled(filesDir)
        val modernNow = GamePrep.isModernProfile(selectedVersionId)
        ModManagerUi.showModsDialog(
            ctx = this,
            filesDir = filesDir,
            isForgeInstalled = forgeReady,
            onOpenModrinth = {
                ModrinthBrowserUi.show(
                    ctx = this,
                    filesDir = filesDir,
                    onModInstalled = {
                        refreshBadges()
                        updateVersionUI()
                    },
                    onDismissed = { enableImmersiveMode() }
                )
            },
            onPickMod = {
                pendingModernImport = modernNow
                openFilePicker("*/*", REQ_PICK_MOD)
            },
            onPickModpack = { openFilePicker("*/*", REQ_PICK_MODPACK) },
            onForgeAction = {
                if (ForgeInstaller.isInstalled(filesDir)) {
                    selectVersion(ForgeInstaller.FORGE_VERSION_ID)
                    Toast.makeText(this, "Đã chuyển sang Forge 1.12.2!", Toast.LENGTH_SHORT).show()
                } else {
                    startInstallForge1122()
                }
            },
            onChanged = {
                refreshBadges()
                updateVersionUI()
            },
            isFabricInstalled = fabricReady,
            initialFabricMode = modernNow,
            onPickModForProfile = { isMod ->
                pendingModernImport = isMod
                openFilePicker("*/*", REQ_PICK_MOD)
            },
            onFabricAction = {
                if (FabricInstaller.isInstalled(filesDir)) {
                    selectVersion(FabricInstaller.FABRIC_VERSION_ID)
                    Toast.makeText(this, "Đã chuyển sang Fabric 1.20.1!", Toast.LENGTH_SHORT).show()
                } else {
                    startInstallFabric1201()
                }
            },
            onDismissed = { enableImmersiveMode() }
        )
    }

    private fun openPacksAndWorldsDialog() {
        val modernNow = GamePrep.isModernProfile(selectedVersionId)
        ModManagerUi.showPacksAndWorldsDialog(
            ctx = this,
            filesDir = filesDir,
            onPickPack = {
                pendingModernImport = modernNow
                openFilePicker("*/*", REQ_PICK_PACK)
            },
            onImportWorld = {
                pendingModernImport = modernNow
                openFilePicker("*/*", REQ_IMPORT_WORLD)
            },
            onExportWorld = { worldDir ->
                pendingExportWorldDir = worldDir
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/zip"
                    putExtra(Intent.EXTRA_TITLE, "${worldDir.name}_backup.zip")
                }
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_EXPORT_WORLD)
            },
            onChanged = { refreshBadges() },
            onDismissed = { enableImmersiveMode() },
            initialModern = modernNow,
            onPickPackForProfile = { isMod ->
                pendingModernImport = isMod
                openFilePicker("*/*", REQ_PICK_PACK)
            },
            onImportWorldForProfile = { isMod ->
                pendingModernImport = isMod
                openFilePicker("*/*", REQ_IMPORT_WORLD)
            }
        )
    }

    private fun shortVerLabel(id: String): String = when (id) {
        ForgeInstaller.FORGE_VERSION_ID -> "Forge 1.12.2"
        FabricInstaller.FABRIC_VERSION_ID -> "Fabric 1.20.1"
        else -> id
    }

    private fun selectVersion(id: String) {
        selectedVersionId = id
        prefs.edit().putString("last_version", id).apply()
        refreshBadges()
        updateVersionUI()
    }

    private fun showRemotePcConnectDialog() {
        lateinit var dialog: AlertDialog
        val savedHost = prefs.getString("pc_host", "192.168.1.10") ?: "192.168.1.10"
        val savedPort = prefs.getInt("pc_port", 8765)
        val savedPin = prefs.getString("pc_pin", "1234") ?: "1234"

        val hostInput = EditText(this).apply {
            setText(savedHost)
            hint = "IP máy tính (VD: 192.168.1.15 hoặc IP Tailscale)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = roundedBg("#1E293B", 8f, "#38BDF8")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isSingleLine = true
        }
        val portInput = EditText(this).apply {
            setText(savedPort.toString())
            hint = "Cổng (8765)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = roundedBg("#1E293B", 8f, "#475569")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isSingleLine = true
        }
        val pinInput = EditText(this).apply {
            setText(savedPin)
            hint = "Mã PIN (1234)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = roundedBg("#1E293B", 8f, "#475569")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isSingleLine = true
        }

        val shell = ModManagerUi.dialogShell(this, "KẾT NỐI MÁY TÍNH TỪ XA", "#38BDF8").apply {
            addView(ModManagerUi.makeLabel(this@MainActivity, "Địa chỉ IP PC (mạng LAN hoặc Tailscale):", 11.5f, "#CBD5E1"))
            addView(hostInput.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(4); bottomMargin = dp(8) }
            })
            val subRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(12) }
                addView(portInput.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
                })
                addView(pinInput.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
            addView(subRow)
            val btnRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(ModManagerUi.actionBtn(this@MainActivity, "KẾT NỐI NGAY", "#0284C7", "#7DD3FC") {
                    val h = hostInput.text.toString().trim()
                    val p = portInput.text.toString().trim().toIntOrNull() ?: 8765
                    val k = pinInput.text.toString().trim().ifEmpty { "1234" }
                    if (h.isEmpty()) {
                        Toast.makeText(this@MainActivity, "Vui lòng nhập IP máy tính!", Toast.LENGTH_SHORT).show()
                        return@actionBtn
                    }
                    prefs.edit().putString("pc_host", h).putInt("pc_port", p).putString("pc_pin", k).apply()
                    dialog.dismiss()
                    musicPlayer.onPause()
                    startActivity(Intent(this@MainActivity, RemotePcActivity::class.java).apply {
                        putExtra("pc_host", h)
                        putExtra("pc_port", p)
                        putExtra("pc_pin", k)
                    })
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1.3f).apply { marginEnd = dp(8) } })
                addView(ModManagerUi.actionBtn(this@MainActivity, "HỦY", "#334155", "#94A3B8") {
                    dialog.dismiss()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 0.7f) })
            }
            addView(btnRow)
        }
        dialog = ModManagerUi.showStyledDialog(this, shell)
        dialog.setOnDismissListener { enableImmersiveMode() }
    }

    private fun showVersionPickerDialog() {
        if (allVersions.isEmpty() && !ForgeInstaller.isInstalled(filesDir) && !FabricInstaller.isInstalled(filesDir)) {
            Toast.makeText(this, "Đang tải danh sách phiên bản từ Mojang...", Toast.LENGTH_SHORT).show()
            return
        }
        GameHubScreens.showVersionHub(
            ctx = this,
            filesDir = filesDir,
            allVersions = allVersions,
            currentVersionId = selectedVersionId,
            initialShowSnapshots = showSnapshots,
            onVersionSelected = { chosenId, snapFlag ->
                showSnapshots = snapFlag
                prefs.edit().putBoolean("show_snapshots", showSnapshots).apply()
                selectVersion(chosenId)
            },
            onDismissed = { enableImmersiveMode() },
            onInstallFabric1201 = {
                activeStartDialog?.dismiss()
                startInstallFabric1201()
            },
            onInstallForge1122 = {
                activeStartDialog?.dismiss()
                startInstallForge1122()
            }
        )
    }

    private fun showSettingsDialog() {
        GameHubScreens.showSettingsHub(
            ctx = this,
            filesDir = filesDir,
            initialPlayerName = playerName,
            initialRamProgress = prefs.getInt("ram_progress", 1),
            initialBgmVolume = prefs.getInt("bgm_volume", 60),
            isBgmMuted = musicPlayer.isMuted,
            hasBgmTracks = musicPlayer.hasTracks(),
            onPreviewVolume = { vol -> musicPlayer.setVolume(vol / 100f) },
            onToggleMute = {
                val muted = musicPlayer.toggleMute()
                prefs.edit().putBoolean("bgm_muted", muted).apply()
                refreshMusicBtnState()
                muted
            },
            onPickSkin = { openFilePicker("image/*", REQ_PICK_SKIN) },
            onResetSkin = {
                SkinAndWorldManager.resetSkin(filesDir)
                refreshLobbyAvatar()
                refreshBadges()
            },
            onPickBg = { openBgMediaPicker() },
            onResetBg = {
                releaseVideoPlayer()
                File(filesDir, "lobby_bg.img").delete()
                File(filesDir, "lobby_bg.vid").delete()
                prefs.edit().remove("bg_type").apply()
                refreshCustomWallpaper()
                Toast.makeText(this, "Đã khôi phục nền mặc định", Toast.LENGTH_SHORT).show()
            },
            onSave = { newName, newRamProg, newVol ->
                playerName = newName
                selectedRam = (newRamProg + 1) * 512
                prefs.edit()
                    .putString("player", playerName)
                    .putInt("ram_progress", newRamProg)
                    .putInt("bgm_volume", newVol)
                    .apply()
                ramPillText.text = "$selectedRam MB"
                campaignHub?.updateTopStats(ram = "$selectedRam MB")
                updateVersionUI()
            },
            onDismissed = { enableImmersiveMode() }
        )
    }

    private fun showModpackImportConfirm(uri: Uri) {
        lateinit var dialog: AlertDialog
        val existingCount = ModManagerUi.countTotalMods(filesDir, isModern = false)
        val desc = if (existingCount > 0) {
            "Hiện đang có $existingCount mod. Bạn muốn xóa mod cũ để tránh xung đột hay gộp thêm?"
        } else {
            "Sẵn sàng nhập modpack (.mrpack / .zip)."
        }
        val root = ModManagerUi.dialogShell(this, "NHẬP MODPACK", "#FB923C").apply {
            addView(ModManagerUi.makeLabel(this@MainActivity, desc, 12f, "#E2E8F0").apply {
                setPadding(0, dp(2), 0, dp(12))
            })
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(ModManagerUi.actionBtn(this@MainActivity, "CÀI SẠCH", "#2E7D32", "#4ADE80") {
                    dialog.dismiss()
                    startImportModpack(uri, clearOldMods = true)
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1.2f).apply { marginEnd = dp(6) } })
                addView(ModManagerUi.actionBtn(this@MainActivity, "GỘP THÊM", "#1E3A5F", "#60A5FA") {
                    dialog.dismiss()
                    startImportModpack(uri, clearOldMods = false)
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 0.9f) })
            }
            addView(row)
            addView(ModManagerUi.actionBtn(this@MainActivity, "HỦY", "#334155", "#94A3B8") {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34))
                    .apply { topMargin = dp(8) }
            })
        }
        dialog = ModManagerUi.showStyledDialog(this, root)
        dialog.setOnDismissListener { enableImmersiveMode() }
    }

    private fun startImportModpack(uri: Uri, clearOldMods: Boolean) {
        isBusy = true
        setPlayEnabled(false)
        if (!uiHidden) progressCard.visibility = View.VISIBLE
        progressBar.progress = 0
        statusText.text = "Đang xử lý tệp Modpack..."
        Thread {
            try {
                val res = ModpackImporter.importModpack(
                    this@MainActivity, filesDir, uri, clearOldMods,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = pct } }
                )
                runOnUiThread {
                    if (ForgeInstaller.isInstalled(filesDir) && selectedVersionId != ForgeInstaller.FORGE_VERSION_ID) {
                        selectVersion(ForgeInstaller.FORGE_VERSION_ID)
                    }
                    finishRun(hideProgress = true)
                    showModpackResultDialog(res)
                }
            } catch (e: Exception) {
                HinaLogger.log("MODPACK", "Lỗi nhập modpack: ${e.message}")
                runOnUiThread {
                    statusText.text = "Lỗi nhập modpack: ${e.message}"
                    finishRun(hideProgress = false)
                    showConsoleDialog(this@MainActivity)
                }
            }
        }.start()
    }

    private fun startImportWorld(uri: Uri, isModern: Boolean) {
        isBusy = true
        setPlayEnabled(false)
        if (!uiHidden) progressCard.visibility = View.VISIBLE
        progressBar.progress = 0
        statusText.text = "Đang nhập thế giới (.zip)..."
        Thread {
            try {
                val (name, count) = SkinAndWorldManager.importWorldFromUri(
                    this@MainActivity, filesDir, uri,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = pct } },
                    isModern = isModern
                )
                runOnUiThread {
                    finishRun(hideProgress = true)
                    val tag = if (isModern) "1.20.1 Fabric" else "1.12.2"
                    Toast.makeText(this@MainActivity, "Đã nhập thế giới \"$name\" ($count tệp) vào $tag!", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                HinaLogger.log("WORLD", "Lỗi nhập thế giới: ${e.message}")
                runOnUiThread {
                    statusText.text = "Lỗi nhập map: ${e.message}"
                    finishRun(hideProgress = false)
                    Toast.makeText(this@MainActivity, "Lỗi: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun startExportWorld(worldDir: File, destUri: Uri) {
        isBusy = true
        setPlayEnabled(false)
        if (!uiHidden) progressCard.visibility = View.VISIBLE
        progressBar.progress = 0
        statusText.text = "Đang sao lưu thế giới ${worldDir.name}..."
        Thread {
            try {
                val count = SkinAndWorldManager.exportWorldToUri(
                    this@MainActivity, worldDir, destUri,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = pct } }
                )
                runOnUiThread {
                    finishRun(hideProgress = true)
                    Toast.makeText(this@MainActivity, "Đã sao lưu \"${worldDir.name}\" ($count tệp) thành công!", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                HinaLogger.log("WORLD", "Lỗi sao lưu thế giới: ${e.message}")
                runOnUiThread {
                    statusText.text = "Lỗi sao lưu: ${e.message}"
                    finishRun(hideProgress = false)
                    Toast.makeText(this@MainActivity, "Lỗi sao lưu: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun showModpackResultDialog(res: ModpackImporter.ImportResult) {
        lateinit var dialog: AlertDialog
        val sb = StringBuilder()
        sb.append("Gói: ${res.packName}\n")
        if (!res.mcVersion.isNullOrBlank()) sb.append("Phiên bản gói: Minecraft ${res.mcVersion}\n")
        sb.append("• Mod (.jar) đã cài: ${res.installedMods}\n")
        sb.append("• Tệp cấu hình / tài nguyên: ${res.extractedFiles}\n")
        if (res.failedCount > 0) sb.append("• Tệp lỗi / bị chặn: ${res.failedCount}\n")
        if (!res.mcVersion.isNullOrBlank() && res.mcVersion != "1.12.2") {
            sb.append("\n⚠ Gói này dành cho Minecraft ${res.mcVersion}, có thể không tương thích với Forge 1.12.2.\n")
        }
        if (!res.note.isNullOrBlank()) sb.append("\n${res.note}\n")

        val root = ModManagerUi.dialogShell(this, "NHẬP MODPACK HOÀN TẤT", "#4ADE80").apply {
            addView(ScrollView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(ModManagerUi.makeLabel(this@MainActivity, sb.toString().trim(), 12f, "#E2E8F0").apply {
                    setPadding(0, dp(2), 0, dp(10))
                })
            })
            addView(ModManagerUi.actionBtn(this@MainActivity, "OK, ĐÓNG", "#2E7D32", "#4ADE80") {
                dialog.dismiss()
            }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)) })
        }
        dialog = ModManagerUi.showStyledDialog(this, root)
        dialog.setOnDismissListener { enableImmersiveMode() }
    }

    private fun openFilePicker(mimeType: String, reqCode: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, reqCode)
    }

    private fun openBgMediaPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PICK_BG)
    }

    private fun isVideoUri(uri: Uri): Boolean {
        val mime = contentResolver.getType(uri)?.lowercase(Locale.US).orEmpty()
        if (mime.startsWith("video/")) return true
        val name = try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            } ?: ""
        } catch (_: Exception) {
            ""
        }.lowercase(Locale.US)
        return name.endsWith(".mp4") || name.endsWith(".webm") || name.endsWith(".mkv") || name.endsWith(".mov") || name.endsWith(".m4v")
    }

    private fun importBackgroundMedia(uri: Uri) {
        val isVid = isVideoUri(uri)
        Toast.makeText(
            this,
            if (isVid) "Đang lưu video làm nền động..." else "Đang áp dụng ảnh nền...",
            Toast.LENGTH_SHORT
        ).show()

        Thread {
            try {
                val imgFile = File(filesDir, "lobby_bg.img")
                val vidFile = File(filesDir, "lobby_bg.vid")
                val target = if (isVid) vidFile else imgFile
                val tmp = File(filesDir, "lobby_bg.tmp")
                contentResolver.openInputStream(uri)?.use { inp ->
                    FileOutputStream(tmp).use { out -> inp.copyTo(out) }
                } ?: throw IllegalStateException("Không đọc được tệp nền từ máy.")

                runOnUiThread {
                    releaseVideoPlayer()
                    if (isVid) imgFile.delete() else vidFile.delete()
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    prefs.edit().putString("bg_type", if (isVid) "video" else "image").apply()
                    refreshCustomWallpaper()
                    measureAppStorageAsync()
                    Toast.makeText(
                        this@MainActivity,
                        if (isVid) "Đã bật hình nền Video động!" else "Đã đổi ảnh nền sảnh!",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Lỗi đổi nền: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (boardGameOverlay?.handleActivityResult(requestCode, resultCode, data) == true) {
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
        enableImmersiveMode()
        if (HinaBackupUi.handleActivityResult(this, requestCode, resultCode, data)) return
        if (momoTalk?.handleActivityResult(requestCode, resultCode, data) == true) return
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_EXPORT_WORLD) pendingExportWorldDir = null
            return
        }
        val uri = data?.data ?: return
        try {
            when (requestCode) {
                REQ_PICK_MOD -> {
                    val isMod = pendingModernImport
                    val saved = ModManagerUi.importFileFromUri(this, uri, ModManagerUi.modsDir(filesDir, isMod), ".jar", "mod")
                    HinaLogger.log("MOD", "Đã thêm mod (${if (isMod) "1.20.1 Fabric" else "1.12.2 Forge"}): ${saved.name}")
                    refreshBadges()
                    updateVersionUI()
                    measureAppStorageAsync()
                    Toast.makeText(this, "Đã cài mod (${if (isMod) "Fabric 1.20.1" else "Forge 1.12.2"}): ${saved.name}", Toast.LENGTH_SHORT).show()
                }
                REQ_PICK_MODPACK -> showModpackImportConfirm(uri)
                REQ_PICK_PACK -> {
                    val isMod = pendingModernImport
                    val saved = ModManagerUi.importFileFromUri(this, uri, ModManagerUi.packsDir(filesDir, isMod), ".zip", "pack")
                    HinaLogger.log("PACK", "Đã thêm Resource Pack: ${saved.name}")
                    refreshBadges()
                    measureAppStorageAsync()
                    Toast.makeText(this, "Đã thêm gói tài nguyên: ${saved.name}", Toast.LENGTH_SHORT).show()
                }
                REQ_PICK_BG -> importBackgroundMedia(uri)
                REQ_PICK_SKIN -> {
                    SkinAndWorldManager.installSkinFromUri(this, filesDir, uri)
                    refreshLobbyAvatar()
                    refreshBadges()
                    Toast.makeText(this, "Đã đổi Skin Offline cho cả 1.12.2 & 1.20.1!", Toast.LENGTH_LONG).show()
                }
                REQ_IMPORT_WORLD -> startImportWorld(uri, pendingModernImport)
                REQ_EXPORT_WORLD -> {
                    val wDir = pendingExportWorldDir
                    pendingExportWorldDir = null
                    if (wDir != null) startExportWorld(wDir, uri)
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Lỗi: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshCustomWallpaper() {
        val vidFile = File(filesDir, "lobby_bg.vid")
        val imgFile = File(filesDir, "lobby_bg.img")
        val bgType = prefs.getString("bg_type", null)

        if (vidFile.exists() && vidFile.length() > 0L && (bgType == "video" || !imgFile.exists())) {
            customBgView.setImageBitmap(null)
            customBgView.visibility = View.GONE
            videoBgView.visibility = View.VISIBLE
            if (videoBgView.isAvailable && videoBgView.surfaceTexture != null) {
                startVideoOnSurface(videoBgView.surfaceTexture!!, videoBgView.width, videoBgView.height)
            }
            return
        }

        releaseVideoPlayer()
        videoBgView.visibility = View.GONE

        val bmp = loadScaledBitmap(imgFile, 1600, 900)
        if (bmp != null) {
            customBgView.setImageBitmap(bmp)
            customBgView.visibility = View.VISIBLE
        } else {
            customBgView.setImageBitmap(null)
            customBgView.visibility = View.GONE
        }
    }

    private fun startVideoOnSurface(surfaceTexture: SurfaceTexture, viewW: Int, viewH: Int) {
        val vidFile = File(filesDir, "lobby_bg.vid")
        if (!vidFile.exists() || vidFile.length() == 0L) return
        releaseVideoPlayer()
        try {
            val surf = Surface(surfaceTexture)
            bgVideoSurface = surf
            val mp = MediaPlayer().apply {
                setDataSource(vidFile.absolutePath)
                setSurface(surf)
                isLooping = true
                setVolume(0f, 0f)
                setOnVideoSizeChangedListener { _, w, h ->
                    videoW = w
                    videoH = h
                    applyVideoCenterCrop(videoBgView.width, videoBgView.height, w, h)
                }
                setOnPreparedListener { player ->
                    videoW = player.videoWidth
                    videoH = player.videoHeight
                    applyVideoCenterCrop(
                        if (videoBgView.width > 0) videoBgView.width else viewW,
                        if (videoBgView.height > 0) videoBgView.height else viewH,
                        videoW,
                        videoH
                    )
                    if (browserOverlay?.isShowing() != true && chartsOverlay?.isShowing != true && (campaignHub?.isShowing != true || campaignHub?.hasCustomBg != true)) {
                        player.start()
                    }
                }
                setOnErrorListener { _, _, _ ->
                    HinaLogger.log("BG", "Không phát được video nền (định dạng không hỗ trợ).")
                    true
                }
                prepareAsync()
            }
            bgVideoPlayer = mp
        } catch (e: Exception) {
            HinaLogger.log("BG", "Lỗi mở video nền: ${e.message}")
            releaseVideoPlayer()
        }
    }

    private fun applyVideoCenterCrop(viewW: Int, viewH: Int, vW: Int, vH: Int) {
        if (viewW <= 0 || viewH <= 0 || vW <= 0 || vH <= 0) return
        val sx = viewW.toFloat() / vW.toFloat()
        val sy = viewH.toFloat() / vH.toFloat()
        val maxScale = maxOf(sx, sy)
        val matrix = Matrix()
        matrix.setScale((vW * maxScale) / viewW.toFloat(), (vH * maxScale) / viewH.toFloat(), viewW / 2f, viewH / 2f)
        videoBgView.setTransform(matrix)
    }

    private fun releaseVideoPlayer() {
        val mp = bgVideoPlayer
        bgVideoPlayer = null
        if (mp != null) {
            try { mp.stop() } catch (_: Exception) {}
            try { mp.release() } catch (_: Exception) {}
        }
        val surf = bgVideoSurface
        bgVideoSurface = null
        if (surf != null) {
            try { surf.release() } catch (_: Exception) {}
        }
    }

    private fun loadScaledBitmap(file: File, reqW: Int, reqH: Int): Bitmap? {
        if (!file.exists()) return null
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            var sample = 1
            while (opts.outWidth / sample > reqW * 2 || opts.outHeight / sample > reqH * 2) sample *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) {
            null
        }
    }

    private fun refreshBadges() {
        val isMod = GamePrep.isModernProfile(selectedVersionId)
        val activeMods = ModManagerUi.countActiveMods(filesDir, isMod)
        modCountBadge.text = if (activeMods > 99) "99+" else activeMods.toString()
        modCountBadge.visibility = if (activeMods > 0) View.VISIBLE else View.GONE

        val packs = ModManagerUi.countResourcePacks(filesDir, isMod)
        val worlds = ModManagerUi.countWorlds(filesDir, isMod)
        dialogPackPill?.text = "Đang có: $packs gói tài nguyên • $worlds map • $selectedRam MB RAM"
    }

    private fun loadVersions() {
        Thread {
            try {
                val loaded = LauncherNet.fetchVersions()
                HinaLogger.log("NET", "Đã đồng bộ ${loaded.size} phiên bản từ Mojang.")
                runOnUiThread {
                    allVersions.clear()
                    allVersions.addAll(loaded)
                    val isForgeSel = selectedVersionId == ForgeInstaller.FORGE_VERSION_ID && ForgeInstaller.isInstalled(filesDir)
                    val isFabricSel = selectedVersionId == FabricInstaller.FABRIC_VERSION_ID && FabricInstaller.isInstalled(filesDir)
                    if (!isForgeSel && !isFabricSel && allVersions.none { it.id == selectedVersionId }) {
                        selectedVersionId = allVersions.firstOrNull { it.id == "1.8.8" }?.id
                            ?: allVersions.firstOrNull()?.id ?: "1.8.8"
                    }
                    setPlayEnabled(true)
                    refreshBadges()
                    updateVersionUI()
                }
            } catch (e: Exception) {
                HinaLogger.log("ERR", "Lỗi tải danh sách Mojang: ${e.message}")
                runOnUiThread {
                    val offlineReady = GamePrep.readyLibCount(filesDir, selectedVersionId) > 0 ||
                        (selectedVersionId == ForgeInstaller.FORGE_VERSION_ID && ForgeInstaller.isInstalled(filesDir)) ||
                        (selectedVersionId == FabricInstaller.FABRIC_VERSION_ID && FabricInstaller.isInstalled(filesDir))
                    if (offlineReady) {
                        setPlayEnabled(true)
                        refreshBadges()
                        updateVersionUI()
                        cachedStateShort = "Offline • ${shortVerLabel(selectedVersionId)}"
                    } else {
                        isLaunchReady = false
                        cachedStateShort = "Mất mạng"
                        cachedPlayMain = "LỖI MẠNG"
                        cachedPlaySub = "Kiểm tra Internet rồi mở lại app"
                        syncStartDialogAndDot("#FCA5A5")
                    }
                }
            }
        }.start()
    }

    private fun updateVersionUI() {
        val id = selectedVersionId
        val label = shortVerLabel(id)
        val isForge = id == ForgeInstaller.FORGE_VERSION_ID
        val isFabric = id == FabricInstaller.FABRIC_VERSION_ID
        val isModProfile = GamePrep.isModernProfile(id)
        val javaMajor = RuntimeManager.requiredJavaMajor(filesDir, id)
        val jreSlot = RuntimeManager.jreSlotForMajor(javaMajor)
        val readyLibs = when {
            isForge -> if (ForgeInstaller.isInstalled(filesDir)) 1 else 0
            isFabric -> if (FabricInstaller.isInstalled(filesDir)) 1 else 0
            else -> GamePrep.readyLibCount(filesDir, id)
        }
        val hasJre = RuntimeManager.hasJreForVersion(filesDir, id)
        val hasAssets = AssetDownloader.isReadyMarker(filesDir, id)
        val jar = File(filesDir, "versions/$id/$id.jar")

        val dotHex: String
        when {
            readyLibs > 0 && hasJre && hasAssets -> {
                isLaunchReady = true
                cachedPlayMain = "▶ VÀO GAME"
                cachedPlaySub = when {
                    isFabric -> "$label • ${ModManagerUi.countActiveMods(filesDir, true)} mod • Java 17"
                    isForge -> "$label • ${ModManagerUi.countActiveMods(filesDir, false)} mod • Java 8"
                    else -> "Minecraft $id • Java $jreSlot • Đủ âm thanh"
                }
                cachedStateShort = "Sẵn sàng • $label"
                dotHex = "#4ADE80"
            }
            readyLibs > 0 && hasJre -> {
                isLaunchReady = false
                cachedPlayMain = "⬇ TẢI ASSETS & CHƠI"
                cachedPlaySub = "$label • Cần tải âm thanh & ngôn ngữ"
                cachedStateShort = "Thiếu Assets • $label"
                dotHex = "#38BDF8"
            }
            readyLibs > 0 -> {
                isLaunchReady = false
                cachedPlayMain = "⚙ CÀI JAVA $jreSlot & CHƠI"
                cachedPlaySub = if (jreSlot >= 17) {
                    "$label • Tự tải OpenJDK $jreSlot ARM64 (1 lần đầu)"
                } else {
                    "$label • Sẵn sàng bung OpenJDK 8"
                }
                cachedStateShort = "Cần JRE $jreSlot • $label"
                dotHex = "#38BDF8"
            }
            !isForge && !isFabric && jar.exists() && jar.length() > 1048576L -> {
                isLaunchReady = false
                val mb = String.format(Locale.US, "%.1f", jar.length() / 1048576.0)
                cachedPlayMain = "⬇ TẢI & CHƠI"
                cachedPlaySub = "Minecraft $id • Đã có lõi ($mb MB) • Java $jreSlot"
                cachedStateShort = "Thiếu thư viện • $id"
                dotHex = "#38BDF8"
            }
            else -> {
                isLaunchReady = false
                cachedPlayMain = "⬇ TẢI & CHƠI"
                cachedPlaySub = "$label • Chưa tải về máy (Java $jreSlot)"
                cachedStateShort = "Chưa tải • $label"
                dotHex = "#FDE047"
            }
        }
        if (isModProfile && selectedRam < 1536) {
            cachedPlaySub = "$cachedPlaySub • Nên đặt RAM ≥ 1536MB"
        }
        syncStartDialogAndDot(dotHex)
    }

    private fun syncStartDialogAndDot(dotHex: String) {
        startStateDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(dotHex))
            setStroke(dp(1.2f), Color.WHITE)
        }
        dialogVerPill?.text = shortVerLabel(selectedVersionId)
        dialogMcMainText?.text = cachedPlayMain
        dialogMcSubText?.text = cachedPlaySub
        val isMod = GamePrep.isModernProfile(selectedVersionId)
        dialogPackPill?.text = "Đang có: ${ModManagerUi.countResourcePacks(filesDir, isMod)} gói tài nguyên • ${ModManagerUi.countWorlds(filesDir, isMod)} map • $selectedRam MB RAM"
        campaignHub?.updateMinecraftBadge(shortMcBadgeLabel(), isLaunchReady)
    }

    private fun startInstallForge1122() {
        val vanilla1122 = allVersions.firstOrNull { it.id == ForgeInstaller.FORGE_MC_VERSION }
        if (vanilla1122 == null) {
            Toast.makeText(this, "Đợi đồng bộ danh sách Mojang xong rồi bấm lại nhé!", Toast.LENGTH_SHORT).show()
            return
        }
        isBusy = true
        setPlayEnabled(false)
        if (!uiHidden) progressCard.visibility = View.VISIBLE
        progressBar.progress = 0
        statusText.text = "Bắt đầu cài đặt Forge 1.12.2..."
        Thread {
            try {
                ForgeInstaller.installForge1122(
                    filesDir, vanilla1122, playerName, selectedRam,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = pct } }
                )
                runOnUiThread {
                    selectVersion(ForgeInstaller.FORGE_VERSION_ID)
                    finishRun(hideProgress = true)
                    Toast.makeText(this@MainActivity, "Đã cài xong Forge 1.12.2!", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                HinaLogger.log("ERR", "Lỗi cài Forge 1.12.2: ${e.message}")
                runOnUiThread {
                    statusText.text = "Lỗi cài Forge: ${e.message}"
                    finishRun(hideProgress = false)
                    showConsoleDialog(this@MainActivity)
                }
            }
        }.start()
    }

    private fun startInstallFabric1201() {
        val vanilla1201 = allVersions.firstOrNull { it.id == FabricInstaller.FABRIC_MC_VERSION }
        if (vanilla1201 == null) {
            Toast.makeText(this, "Đợi đồng bộ danh sách Mojang xong rồi bấm lại nhé!", Toast.LENGTH_SHORT).show()
            return
        }
        isBusy = true
        setPlayEnabled(false)
        if (!uiHidden) progressCard.visibility = View.VISIBLE
        progressBar.progress = 0
        statusText.text = "Bắt đầu cài đặt Fabric 1.20.1..."
        Thread {
            try {
                FabricInstaller.installFabric1201(
                    filesDir, vanilla1201, playerName, selectedRam,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = pct } }
                )
                runOnUiThread {
                    selectVersion(FabricInstaller.FABRIC_VERSION_ID)
                    finishRun(hideProgress = true)
                    Toast.makeText(this@MainActivity, "Đã cài xong Fabric 1.20.1!", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                HinaLogger.log("ERR", "Lỗi cài Fabric 1.20.1: ${e.message}")
                runOnUiThread {
                    statusText.text = "Lỗi cài Fabric: ${e.message}"
                    finishRun(hideProgress = false)
                    showConsoleDialog(this@MainActivity)
                }
            }
        }.start()
    }

    private fun startPrepareAndLaunch(versionId: String, player: String, ramMb: Int) {
        isBusy = true
        setPlayEnabled(false)
        if (!uiHidden) progressCard.visibility = View.VISIBLE
        progressBar.progress = 0
        statusText.text = "Đang chuẩn bị ${shortVerLabel(versionId)}..."
        Thread {
            try {
                when (versionId) {
                    FabricInstaller.FABRIC_VERSION_ID -> {
                        if (!FabricInstaller.isInstalled(filesDir)) {
                            val vanilla1201 = allVersions.firstOrNull { it.id == FabricInstaller.FABRIC_MC_VERSION }
                                ?: throw IllegalStateException("Chưa có thông tin Minecraft 1.20.1 từ Mojang!")
                            FabricInstaller.installFabric1201(
                                filesDir, vanilla1201, player, ramMb,
                                onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                                onProgress = { pct -> runOnUiThread { progressBar.progress = pct / 4 } }
                            )
                        } else {
                            runOnUiThread { progressBar.progress = 25 }
                        }
                    }
                    ForgeInstaller.FORGE_VERSION_ID -> {
                        if (!ForgeInstaller.isInstalled(filesDir)) {
                            val vanilla1122 = allVersions.firstOrNull { it.id == ForgeInstaller.FORGE_MC_VERSION }
                                ?: throw IllegalStateException("Chưa có thông tin Minecraft 1.12.2 từ Mojang!")
                            ForgeInstaller.installForge1122(
                                filesDir, vanilla1122, player, ramMb,
                                onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                                onProgress = { pct -> runOnUiThread { progressBar.progress = pct / 4 } }
                            )
                        } else {
                            runOnUiThread { progressBar.progress = 25 }
                        }
                    }
                    else -> {
                        val ver = allVersions.firstOrNull { it.id == versionId }
                            ?: throw IllegalStateException("Không tìm thấy phiên bản $versionId!")
                        GamePrep.prepareAll(
                            filesDir, ver, player, ramMb,
                            onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                            onProgress = { pct -> runOnUiThread { progressBar.progress = pct / 4 } }
                        )
                    }
                }
                RuntimeManager.ensureJreForVersion(
                    assets, filesDir, versionId,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = 25 + (pct * 25) / 100 } }
                )
                AssetDownloader.ensureAssets(
                    filesDir, versionId,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = 50 + (pct * 50) / 100 } }
                )
                SkinAndWorldManager.ensureSkinPackSynced(filesDir, versionId)

                runOnUiThread {
                    statusText.text = "Đang mở ${shortVerLabel(versionId)}..."
                    finishRun(hideProgress = true)
                    musicPlayer.onPause()
                    startActivity(Intent(this@MainActivity, GameActivity::class.java).apply {
                        putExtra("version_id", versionId)
                        putExtra("player", player)
                        putExtra("ram_mb", ramMb)
                    })
                }
            } catch (e: Exception) {
                HinaLogger.log("ERR", "Thất bại: ${e.message}")
                runOnUiThread {
                    statusText.text = "Lỗi: ${e.message}"
                    finishRun(hideProgress = false)
                    showConsoleDialog(this@MainActivity)
                }
            }
        }.start()
    }

    private fun finishRun(hideProgress: Boolean) {
        isBusy = false
        setPlayEnabled(true)
        if (hideProgress) progressCard.visibility = View.GONE
        refreshBadges()
        updateVersionUI()
        measureAppStorageAsync()
    }

    private fun setPlayEnabled(enabled: Boolean) {
        startBtnView.isEnabled = enabled
        startBtnView.alpha = if (enabled) 1f else 0.65f
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    // ────────── DRAWABLE NGHIENG CO BONG DO NOI BO ──────────
    private class SkewCardDrawable(
        private val fillColor: Int,
        private val strokeColor: Int,
        private val strokePx: Int,
        private val skewPx: Float,
        private val cornerPx: Float,
        private val gradientEndColor: Int? = null,
        private val leftEdgeFlat: Boolean = false,
        private val shadowOffsetY: Float = 0f
    ) : Drawable() {
        private val cornerEffect = if (cornerPx > 0f) CornerPathEffect(cornerPx) else null
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#330F172A")
            pathEffect = cornerEffect
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            pathEffect = cornerEffect
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokePx.toFloat()
            pathEffect = cornerEffect
        }
        private val path = Path()
        private val shadowPath = Path()
        private var lastW = 0f
        private var lastL = 0f

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 4f || h <= 4f) return

            val inset = strokePx * 0.6f
            val sk = skewPx.coerceAtMost(w * 0.28f)
            val l = if (leftEdgeFlat) b.left.toFloat() else b.left + inset
            val t = if (leftEdgeFlat) b.top.toFloat() else b.top + inset
            val r = b.right - inset
            val bt = b.bottom - inset - shadowOffsetY

            path.reset()
            path.moveTo(if (leftEdgeFlat) l else l + sk, t)
            path.lineTo(r, t)
            path.lineTo(r - sk, bt)
            path.lineTo(l, bt)
            path.close()

            if (shadowOffsetY > 0f) {
                shadowPath.set(path)
                shadowPath.offset(0f, shadowOffsetY)
                canvas.drawPath(shadowPath, shadowPaint)
            }

            if (gradientEndColor != null && (w != lastW || l != lastL)) {
                lastW = w
                lastL = l
                fillPaint.shader = LinearGradient(
                    l, t, r, bt,
                    fillColor, gradientEndColor,
                    Shader.TileMode.CLAMP
                )
            } else if (gradientEndColor == null) {
                fillPaint.shader = null
                fillPaint.color = fillColor
            }

            canvas.drawPath(path, fillPaint)
            if (strokePx > 0) canvas.drawPath(path, strokePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
            shadowPaint.alpha = (alpha * 0.2f).toInt()
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            strokePaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // ────────── 3 ICON TOI GIAN GOC TREN PHAI ──────────
    private enum class MinimalIconType {
        MAIL_LOG, GRID_HIDE, EYE_RESTORE, EXIT_POWER
    }

    private class MinimalIconView(context: Context, private var type: MinimalIconType) : View(context) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private val path = Path()

        fun setType(newType: MinimalIconType) {
            type = newType
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 2f || h <= 2f) return
            val s = minOf(w, h)
            val navy = Color.parseColor("#2B466F")
            val red = Color.parseColor("#DC2626")

            when (type) {
                MinimalIconType.MAIL_LOG -> {
                    strokePaint.color = navy
                    strokePaint.strokeWidth = s * 0.1f
                    rect.set(s * 0.1f, s * 0.22f, s * 0.9f, s * 0.78f)
                    canvas.drawRoundRect(rect, s * 0.08f, s * 0.08f, strokePaint)
                    path.reset()
                    path.moveTo(s * 0.12f, s * 0.26f)
                    path.lineTo(s * 0.5f, s * 0.55f)
                    path.lineTo(s * 0.88f, s * 0.26f)
                    canvas.drawPath(path, strokePaint)
                }
                MinimalIconType.GRID_HIDE -> {
                    fillPaint.color = navy
                    val cell = s * 0.18f
                    val gap = s * 0.09f
                    val start = (s - (cell * 3 + gap * 2)) * 0.5f
                    for (r in 0..2) {
                        for (c in 0..2) {
                            val x = start + c * (cell + gap)
                            val y = start + r * (cell + gap)
                            rect.set(x, y, x + cell, y + cell)
                            canvas.drawRoundRect(rect, s * 0.04f, s * 0.04f, fillPaint)
                        }
                    }
                }
                MinimalIconType.EYE_RESTORE -> {
                    strokePaint.color = Color.parseColor("#0284C7")
                    strokePaint.strokeWidth = s * 0.1f
                    path.reset()
                    path.moveTo(s * 0.08f, s * 0.5f)
                    path.quadTo(s * 0.5f, s * 0.14f, s * 0.92f, s * 0.5f)
                    path.quadTo(s * 0.5f, s * 0.86f, s * 0.08f, s * 0.5f)
                    canvas.drawPath(path, strokePaint)
                    fillPaint.color = Color.parseColor("#0284C7")
                    canvas.drawCircle(s * 0.5f, s * 0.5f, s * 0.14f, fillPaint)
                }
                MinimalIconType.EXIT_POWER -> {
                    strokePaint.color = red
                    strokePaint.strokeWidth = s * 0.11f
                    rect.set(s * 0.18f, s * 0.2f, s * 0.82f, s * 0.84f)
                    canvas.drawArc(rect, -52f, 284f, false, strokePaint)
                    canvas.drawLine(s * 0.5f, s * 0.12f, s * 0.5f, s * 0.46f, strokePaint)
                }
            }
        }
    }
}

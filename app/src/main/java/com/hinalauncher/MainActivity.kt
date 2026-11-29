package com.hinalauncher

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.*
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

        private var introPlayedThisLaunch = false
    }

    private val allVersions = mutableListOf<McVersion>()
    private var selectedVersionId: String = "1.8.8"
    private var showSnapshots = false
    private var isBusy = false
    private var uiHidden = false
    private var selectedRam = 1024
    private var playerName = "Steve"
    private var pendingExportWorldDir: File? = null
    private lateinit var prefs: SharedPreferences
    private lateinit var musicPlayer: LobbyMusicPlayer
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var rootFrame: FrameLayout
    private lateinit var customBgView: ImageView
    private lateinit var videoBgView: TextureView
    private var bgVideoPlayer: MediaPlayer? = null
    private var bgVideoSurface: Surface? = null
    private var videoW = 0
    private var videoH = 0

    private lateinit var leftSidebar: LinearLayout
    private lateinit var profileStripView: LinearLayout
    private val menuRowViews = mutableListOf<View>()
    private lateinit var footerRowView: LinearLayout
    private lateinit var rightTitleGroup: LinearLayout
    private lateinit var musicWidget: LobbyMusicWidget
    private lateinit var topRightCornerView: LinearLayout
    private lateinit var musicBtn: TextView
    private lateinit var nextTrackBtn: TextView
    private lateinit var hideUiBtn: TextView

    private lateinit var defaultAvatarView: View
    private lateinit var customAvatarView: ImageView
    private lateinit var profileNameText: TextView
    private lateinit var profileMetaText: TextView
    private lateinit var playMainText: TextView
    private lateinit var playSubText: TextView
    private lateinit var playBox: LinearLayout
    private lateinit var verBadgeText: TextView
    private lateinit var modBadgeText: TextView
    private lateinit var packBadgeText: TextView

    private lateinit var topStateBadge: TextView
    private lateinit var progressCard: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()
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
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        customBgView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        rootFrame.addView(customBgView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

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
        rootFrame.addView(videoBgView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        val splitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            addView(buildLeftSidebar())
            addView(buildRightShowcase())
        }
        rootFrame.addView(splitRow)

        musicPlayer.onStateChanged = { name, playing ->
            musicWidget.updateState(name, playing)
            refreshMusicBtnState()
        }
        musicWidget.updateState(musicPlayer.currentTrackName(), musicPlayer.isPlayingNow())

        topRightCornerView = buildTopRightCorner()
        rootFrame.addView(topRightCornerView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply { setMargins(0, dp(10), dp(14), 0) })

        val shouldRunIntro = !introPlayedThisLaunch
        if (shouldRunIntro) {
            introPlayedThisLaunch = true
            prepareLobbyOffscreen()
            attachMiyanIntroOverlay()
        }

        setContentView(wrapWithMinecraftBg(rootFrame))
        refreshCustomWallpaper()
        refreshLobbyAvatar()
        refreshBadges()
        refreshMusicBtnState()
        loadVersions()
    }

    private fun prepareLobbyOffscreen() {
        val leftOffset = -dp(72).toFloat()
        profileStripView.alpha = 0f
        profileStripView.translationX = leftOffset
        playBox.alpha = 0f
        playBox.translationX = leftOffset
        for (row in menuRowViews) {
            row.alpha = 0f
            row.translationX = leftOffset
        }
        footerRowView.alpha = 0f
        footerRowView.translationY = dp(24).toFloat()

        rightTitleGroup.alpha = 0f
        rightTitleGroup.translationX = dp(56).toFloat()

        topRightCornerView.alpha = 0f
        topRightCornerView.translationY = -dp(32).toFloat()
    }

    private fun playLobbyEntranceAnim() {
        val interp = DecelerateInterpolator(2.3f)
        val leftItems = mutableListOf<View>(profileStripView, playBox)
        leftItems.addAll(menuRowViews)

        for ((i, v) in leftItems.withIndex()) {
            val targetAlpha = if (v === playBox && !playBox.isEnabled) 0.55f else 1f
            v.animate()
                .translationX(0f)
                .alpha(targetAlpha)
                .setStartDelay(i * 75L)
                .setDuration(420L)
                .setInterpolator(interp)
                .start()
        }

        footerRowView.animate()
            .translationY(0f)
            .alpha(1f)
            .setStartDelay(leftItems.size * 70L)
            .setDuration(380L)
            .setInterpolator(interp)
            .start()

        rightTitleGroup.animate()
            .translationX(0f)
            .alpha(1f)
            .setStartDelay(160L)
            .setDuration(480L)
            .setInterpolator(interp)
            .start()

        topRightCornerView.animate()
            .translationY(0f)
            .alpha(1f)
            .setStartDelay(120L)
            .setDuration(420L)
            .setInterpolator(interp)
            .start()
    }

    private fun attachMiyanIntroOverlay() {
        val introOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            isFocusable = true
        }

        val titleView = TextView(this).apply {
            text = "Miyan YHina"
            textSize = 31f
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = null
            setTextColor(Color.WHITE)
            setTypeface(Typeface.SERIF, Typeface.BOLD)
            setShadowLayer(12f, 0f, 0f, Color.parseColor("#CC38BDF8"))
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            setPadding(dp(24), dp(8), dp(24), dp(8))
            alpha = 0f
            scaleX = 0.93f
            scaleY = 0.93f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val glowLine = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.parseColor("#CC7DD3FC"),
                    Color.parseColor("#CCFFFFFF"),
                    Color.parseColor("#CC7DD3FC"),
                    Color.TRANSPARENT
                )
            )
            alpha = 0f
            scaleX = 0.25f
            layoutParams = LinearLayout.LayoutParams(dp(230), dp(2)).apply {
                topMargin = dp(4)
            }
        }

        val centerStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(titleView)
            addView(glowLine)
        }

        introOverlay.addView(centerStack, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))

        rootFrame.addView(introOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        uiHandler.postDelayed({
            titleView.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(1300L)
                .setInterpolator(DecelerateInterpolator(1.8f))
                .start()
            glowLine.animate()
                .alpha(1f)
                .scaleX(1f)
                .setDuration(1350L)
                .setInterpolator(DecelerateInterpolator(2f))
                .start()
        }, 350L)

        uiHandler.postDelayed({
            titleView.animate()
                .alpha(0f)
                .scaleX(1.04f)
                .scaleY(1.04f)
                .setDuration(900L)
                .start()
            glowLine.animate()
                .alpha(0f)
                .setDuration(800L)
                .start()
            introOverlay.animate()
                .alpha(0f)
                .setStartDelay(250L)
                .setDuration(1050L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    rootFrame.removeView(introOverlay)
                }
                .start()
        }, 3150L)

        uiHandler.postDelayed({
            playLobbyEntranceAnim()
        }, 3550L)
    }

    override fun onResume() {
        super.onResume()
        musicPlayer.onResume()
        try {
            val mp = bgVideoPlayer
            if (mp != null && !mp.isPlaying) mp.start()
        } catch (_: Exception) {}
    }

    override fun onPause() {
        musicPlayer.onPause()
        try {
            val mp = bgVideoPlayer
            if (mp != null && mp.isPlaying) mp.pause()
        } catch (_: Exception) {}
        super.onPause()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        musicWidget.release()
        releaseVideoPlayer()
        musicPlayer.release()
        super.onDestroy()
    }

    private fun buildLeftSidebar(): LinearLayout {
        val scrim = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.parseColor("#CC060B14"),
                Color.parseColor("#A609111E"),
                Color.parseColor("#0009111E")
            )
        )
        leftSidebar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = scrim
            setPadding(dp(20), dp(14), dp(22), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.37f)
        }

        defaultAvatarView = steveIcon()
        customAvatarView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            visibility = View.GONE
        }
        val avatarBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) }
            addView(defaultAvatarView, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            addView(customAvatarView, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        profileNameText = mkText(playerName, 13.5f, "#FFFFFF", true)
        profileMetaText = mkText("OFFLINE • $selectedRam MB RAM", 10f, "#86EFAC", true)
        profileStripView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#550A1322", 10f, "#4D4ADE80")
            setPadding(dp(8), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            addView(avatarBox)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(profileNameText)
                addView(profileMetaText)
            })
            ModManagerUi.attachPressAnim(this)
            setOnClickListener { if (!isBusy) showSettingsDialog() }
        }
        leftSidebar.addView(profileStripView)

        playMainText = mkText("ĐANG TẢI...", 15.5f, "#FFFFFF", true).apply {
            letterSpacing = 0.05f
            setShadowLayer(5f, 0f, 2f, Color.parseColor("#DD000000"))
        }
        playSubText = mkText("Đang kết nối máy chủ Mojang", 10.5f, "#E2FBE8").apply {
            setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"))
        }
        playBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#33FFFFFF")),
                gradientBg(arrayOf("#5422C55E", "#4214532D"), 10f, GradientDrawable.Orientation.TOP_BOTTOM, "#7386EFAC"),
                null
            )
            alpha = 0.55f
            isEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            addView(playMainText)
            addView(playSubText)
            ModManagerUi.attachPressAnim(this)
            setOnClickListener {
                if (isBusy) return@setOnClickListener
                startPrepareAndLaunch(selectedVersionId, playerName, selectedRam)
            }
        }
        leftSidebar.addView(playBox)

        val menuScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
        }
        val menuCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        verBadgeText = makeSmallPill(shortVerLabel(selectedVersionId), "#38BDF8")
        modBadgeText = makeSmallPill("0 mod", "#4ADE80")
        packBadgeText = makeSmallPill("0 gói", "#FBBF24")

        menuRowViews.clear()
        val rowVer = makeMenuRow("Phiên bản", verBadgeText) {
            if (!isBusy) showVersionPickerDialog()
        }
        val rowMod = makeMenuRow("Cài & Quản lý Mod", modBadgeText) {
            if (!isBusy) {
                val installed = ForgeInstaller.isInstalled(filesDir)
                ModManagerUi.showModsDialog(
                    this, filesDir,
                    isForgeInstalled = installed,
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
                    onPickMod = { openFilePicker("*/*", REQ_PICK_MOD) },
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
                    }
                )
            }
        }
        val rowPack = makeMenuRow("Tài nguyên & Map", packBadgeText) {
            if (!isBusy) {
                ModManagerUi.showPacksAndWorldsDialog(
                    this, filesDir,
                    onPickPack = { openFilePicker("*/*", REQ_PICK_PACK) },
                    onImportWorld = { openFilePicker("*/*", REQ_IMPORT_WORLD) },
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
                    onChanged = { refreshBadges() }
                )
           }
        }
        val rowSet = makeMenuRow("Cài đặt & Skin", null) {
            if (!isBusy) showSettingsDialog()
        }

        menuRowViews.addAll(listOf(rowVer, rowMod, rowPack, rowSet))
        for (r in menuRowViews) menuCol.addView(r)

        menuScroll.addView(menuCol)
        leftSidebar.addView(menuScroll)

        footerRowView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), 0, 0)
            addView(makeFooterLink("Nhật ký (LOG)") {
                val f = File(filesDir, "jvm_latest.log")
                if (f.exists()) f.readLines().takeLast(60).forEach { HinaLogger.log("LAST", it) }
                showConsoleDialog(this@MainActivity)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            addView(makeFooterLink("Thoát", "#FCA5A5") { finishAffinity() })
        }
        leftSidebar.addView(footerRowView)

        return leftSidebar
    }

    private fun buildRightShowcase(): FrameLayout {
        val rightArea = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.63f)
            setPadding(dp(12), dp(14), dp(16), dp(12))
        }

        musicWidget = LobbyMusicWidget(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(205), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7)
            }
            onDiscClick = {
                if (!musicPlayer.hasTracks()) {
                    Toast.makeText(this@MainActivity, "Chưa có file nhạc trong assets/music/", Toast.LENGTH_SHORT).show()
                } else {
                    val muted = musicPlayer.toggleMute()
                    prefs.edit().putBoolean("bgm_muted", muted).apply()
                    refreshMusicBtnState()
                }
            }
            onSkipClick = {
                val trackName = musicPlayer.nextTrack()
                if (trackName == null) {
                    Toast.makeText(this@MainActivity, "Chưa có file nhạc trong assets/music/", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.edit().putBoolean("bgm_muted", false).apply()
                    refreshMusicBtnState()
                }
            }
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(grassIcon().apply {
                layoutParams = LinearLayout.LayoutParams(dp(19), dp(19)).apply { marginEnd = dp(7) }
            })
            addView(TextView(this@MainActivity).apply {
                text = "Minecraft Java Edition"
                textSize = 16.5f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                setShadowLayer(8f, 0f, 2f, Color.parseColor("#EE000000"))
            })
        }

        val accentBar = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#994ADE80"))
            )
            layoutParams = LinearLayout.LayoutParams(dp(205), dp(2)).apply {
                topMargin = dp(3); bottomMargin = dp(3)
            }
        }

        // Khoa cung chieu rong dia nhac + song dung bang chieu rong hang "Minecraft Java Edition"
        titleRow.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val tw = v.width
            if (tw > 0) {
                v.post {
                    val mwLp = musicWidget.layoutParams
                    if (mwLp != null && mwLp.width != tw) {
                        mwLp.width = tw
                        musicWidget.layoutParams = mwLp
                    }
                    val abLp = accentBar.layoutParams
                    if (abLp != null && abLp.width != tw) {
                        abLp.width = tw
                        accentBar.layoutParams = abLp
                    }
                }
            }
        }

        val subStamp = TextView(this).apply {
            text = "HinaLauncher 2.3 • OpenJDK 8"
            textSize = 11f
            setTextColor(Color.parseColor("#FDE047"))
            setTypeface(null, Typeface.BOLD)
            setShadowLayer(6f, 0f, 1.5f, Color.parseColor("#EE000000"))
        }

        rightTitleGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            clipChildren = false
            addView(musicWidget)
            addView(titleRow)
            addView(accentBar)
            addView(subStamp)
        }
        rightArea.addView(rightTitleGroup, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ))

        statusText = mkText("Đang đồng bộ phiên bản...", 11.5f, "#E0F2FE").apply { maxLines = 1 }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            progressTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#661E293B"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6))
                .apply { topMargin = dp(5) }
        }
        progressCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#B8070D19", 12f, "#664ADE80")
            setPadding(dp(12), dp(8), dp(12), dp(9))
            visibility = View.GONE
            addView(statusText)
            addView(progressBar)
        }
        rightArea.addView(progressCard, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply { setMargins(dp(16), 0, 0, dp(106)) })

        return rightArea
    }

    private fun buildTopRightCorner(): LinearLayout {
        musicBtn = makeTinySymbolBtn("♪") {
            if (!musicPlayer.hasTracks()) {
                Toast.makeText(this, "Chưa có file nhạc trong assets/music/", Toast.LENGTH_SHORT).show()
                return@makeTinySymbolBtn
            }
            val muted = musicPlayer.toggleMute()
            prefs.edit().putBoolean("bgm_muted", muted).apply()
            refreshMusicBtnState()
        }
        nextTrackBtn = makeTinySymbolBtn("»") {
            val trackName = musicPlayer.nextTrack()
            if (trackName == null) {
                Toast.makeText(this, "Chưa có file nhạc trong assets/music/", Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit().putBoolean("bgm_muted", false).apply()
                refreshMusicBtnState()
                Toast.makeText(this, "♪ $trackName", Toast.LENGTH_SHORT).show()
            }
        }
        val bgBtn = makeTinySymbolBtn("◇") {
            if (!isBusy) openBgMediaPicker()
        }
        hideUiBtn = makeTinySymbolBtn("−") {
            uiHidden = !uiHidden
            val vis = if (uiHidden) View.GONE else View.VISIBLE
            leftSidebar.visibility = vis
            rightTitleGroup.visibility = vis
            topStateBadge.visibility = vis
            bgBtn.visibility = vis
            musicBtn.visibility = vis
            nextTrackBtn.visibility = vis
            hideUiBtn.text = if (uiHidden) "+" else "−"
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(musicBtn)
            addView(nextTrackBtn)
            addView(bgBtn)
            addView(hideUiBtn)
        }

        topStateBadge = TextView(this).apply {
            text = "○ Đang kết nối..."
            textSize = 11f
            setTextColor(Color.parseColor("#FDE68A"))
            setTypeface(null, Typeface.BOLD)
            setShadowLayer(6f, 0f, 1.5f, Color.parseColor("#EE000000"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5) }
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(btnRow)
            addView(topStateBadge)
        }
    }

    private fun refreshMusicBtnState() {
        val active = musicPlayer.hasTracks() && !musicPlayer.isMuted
        musicBtn.alpha = if (active) 1f else 0.45f
        musicBtn.setTextColor(Color.parseColor(if (active) "#86EFAC" else "#94A3B8"))
        nextTrackBtn.alpha = if (musicPlayer.hasTracks()) 0.9f else 0.4f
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

    private fun makeTinySymbolBtn(symbol: String, onClick: () -> Unit) = TextView(this).apply {
        text = symbol
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor("#E2E8F0"))
        setTypeface(null, Typeface.BOLD)
        background = RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#44FFFFFF")),
            roundedBg("#660B1220", 7f, "#4DCBD5E1"),
            null
        )
        layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(5) }
        ModManagerUi.attachPressAnim(this)
        setOnClickListener { onClick() }
    }

    private fun makeMenuRow(title: String, pill: TextView?, onClick: () -> Unit): LinearLayout {
        val bar = View(this).apply {
            background = roundedBg("#4ADE80", 2f, "#4ADE80")
            layoutParams = LinearLayout.LayoutParams(dp(3), dp(16)).apply { marginEnd = dp(10) }
        }
        val tv = TextView(this).apply {
            text = title
            textSize = 14.5f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setShadowLayer(6f, 0f, 2f, Color.parseColor("#DD000000"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(9), dp(8), dp(9))
            background = RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#33FFFFFF")),
                roundedBg("#00000000", 8f, "#00000000"),
                roundedBg("#44FFFFFF", 8f, "#00000000")
            )
            addView(bar)
            addView(tv)
            if (pill != null) addView(pill)
            ModManagerUi.attachPressAnim(this)
            setOnClickListener { onClick() }
        }
    }

    private fun makeSmallPill(text: String, strokeHex: String) = TextView(this).apply {
        this.text = text
        textSize = 10f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = roundedBg("#730B1220", 7f, strokeHex)
        setPadding(dp(7), dp(2), dp(7), dp(2))
    }

    private fun makeFooterLink(text: String, colorHex: String = "#E2E8F0", onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(Color.parseColor(colorHex))
        setTypeface(null, Typeface.BOLD)
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        ModManagerUi.attachPressAnim(this)
        setOnClickListener { onClick() }
    }

    private fun shortVerLabel(id: String): String {
        return if (id == ForgeInstaller.FORGE_VERSION_ID) "Forge 1.12.2" else id
    }

    private fun selectVersion(id: String) {
        selectedVersionId = id
        prefs.edit().putString("last_version", id).apply()
        updateVersionUI()
    }

    private fun showVersionPickerDialog() {
        if (allVersions.isEmpty() && !ForgeInstaller.isInstalled(filesDir)) {
            Toast.makeText(this, "Đang tải danh sách phiên bản từ Mojang...", Toast.LENGTH_SHORT).show()
            return
        }
        lateinit var dialog: android.app.AlertDialog
        val spinner = Spinner(this).apply {
            background = roundedBg("#99070C16", 10f, "#7394A3B8")
            setPopupBackgroundDrawable(roundedBg("#F2111927", 10f, "#73CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
                .apply { topMargin = dp(6); bottomMargin = dp(10) }
        }
        val snapCheck = CheckBox(this).apply {
            text = "Hiện cả bản Snapshot / Thử nghiệm"
            textSize = 12f
            setTextColor(Color.WHITE)
            isChecked = showSnapshots
            buttonTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
        }

        val displayIds = mutableListOf<String>()
        fun fillSpinner() {
            displayIds.clear()
            val labels = mutableListOf<String>()
            if (ForgeInstaller.isInstalled(filesDir)) {
                displayIds.add(ForgeInstaller.FORGE_VERSION_ID)
                labels.add("Forge 1.12.2  (14.23.5.2860 • Mod)")
            }
            val list = if (snapCheck.isChecked) allVersions else allVersions.filter { it.type == "release" }
            for (v in list) {
                displayIds.add(v.id)
                labels.add(if (v.type == "release") "${v.id}  (Chính thức)" else "${v.id}  (${v.type})")
            }
            spinner.adapter = mkSpinnerAdapter(labels)
            val idx = displayIds.indexOfFirst { it == selectedVersionId }.takeIf { it >= 0 } ?: 0
            if (displayIds.isNotEmpty()) spinner.setSelection(idx)
        }

        snapCheck.setOnCheckedChangeListener { _, _ -> fillSpinner() }
        fillSpinner()

        val root = ModManagerUi.dialogShell(this, "CHỌN PHIÊN BẢN MINECRAFT", "#38BDF8").apply {
            addView(ModManagerUi.makeLabel(this@MainActivity, "OpenJDK 8 hỗ trợ tốt: Forge 1.12.2 • 1.8.8 • 1.8.9 • 1.12.2", 11.5f, "#BAE6FD"))
            addView(snapCheck)
            addView(spinner)
            val btnRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(ModManagerUi.actionBtn(this@MainActivity, "HỦY", "#334155", "#94A3B8") {
                    dialog.dismiss()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) } })
                addView(ModManagerUi.actionBtn(this@MainActivity, "CHỌN", "#2E7D32", "#4ADE80") {
                    val pos = spinner.selectedItemPosition
                    if (pos in displayIds.indices) {
                        showSnapshots = snapCheck.isChecked
                        prefs.edit().putBoolean("show_snapshots", showSnapshots).apply()
                        selectVersion(displayIds[pos])
                    }
                    dialog.dismiss()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) })
            }
            addView(btnRow)
        }

        dialog = ModManagerUi.showStyledDialog(this, root)
        dialog.setOnDismissListener { enableImmersiveMode() }
    }

    private fun showSettingsDialog() {
        lateinit var dialog: android.app.AlertDialog
        var savedFlag = false
        val origVol = prefs.getInt("bgm_volume", 60)
        var tempVol = origVol

        val nameBox = EditText(this).apply {
            setText(playerName)
            hint = "Nhập tên nhân vật..."
            textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#94A3B8"))
            background = roundedBg("#99070C16", 10f, "#7394A3B8")
            setPadding(dp(12), dp(9), dp(12), dp(9))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }

        var tempProgress = prefs.getInt("ram_progress", 1)
        val ramLabel = ModManagerUi.makeLabel(this, "Bộ nhớ RAM: ${(tempProgress + 1) * 512} MB", 12.5f, "#86EFAC", true)
        val ramSeek = SeekBar(this).apply {
            max = 7; progress = tempProgress
            progressTintList = ColorStateList.valueOf(Color.parseColor("#22C55E"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#80334155"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    tempProgress = p
                    ramLabel.text = "Bộ nhớ RAM: ${(p + 1) * 512} MB"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        val volLabel = ModManagerUi.makeLabel(this, "Âm lượng nhạc nền sảnh: $tempVol%", 12.5f, "#BAE6FD", true)
        val volSeek = SeekBar(this).apply {
            max = 100; progress = tempVol
            progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#7DD3FC"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#80334155"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    tempVol = p
                    volLabel.text = "Âm lượng nhạc nền sảnh: $p%"
                    musicPlayer.setVolume(p / 100f)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        val skinStateText = if (SkinAndWorldManager.hasCustomSkin(filesDir)) {
            "Skin nhân vật Offline: Đang dùng ảnh tự chọn (.png)"
        } else {
            "Skin nhân vật Offline: Mặc định (Steve)"
        }
        val skinLabel = ModManagerUi.makeLabel(this, skinStateText, 11.5f, "#FDE68A", true)

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ModManagerUi.makeLabel(this@MainActivity, "Tên nhân vật (Chế độ Offline)", 11.5f, "#CBD5E1")
                .apply { setPadding(0, 0, 0, dp(4)) })
            addView(nameBox.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(10) }
            })
            addView(ramLabel)
            addView(ramSeek.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(4); bottomMargin = dp(10) }
            })
            addView(volLabel)
            addView(volSeek.apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(4); bottomMargin = dp(10) }
            })

            addView(skinLabel.apply { setPadding(0, 0, 0, dp(5)) })
            val skinRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(10) }
                addView(ModManagerUi.actionBtn(this@MainActivity, "ĐỔI SKIN (.PNG)", "#6D28D9", "#C4B5FD") {
                    dialog.dismiss()
                    openFilePicker("image/*", REQ_PICK_SKIN)
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(35), 1f).apply { marginEnd = dp(6) } })
                addView(ModManagerUi.actionBtn(this@MainActivity, "SKIN MẶC ĐỊNH", "#334155", "#94A3B8") {
                    SkinAndWorldManager.resetSkin(filesDir)
                    refreshLobbyAvatar()
                    refreshBadges()
                    skinLabel.text = "Skin nhân vật Offline: Mặc định (Steve)"
                    Toast.makeText(this@MainActivity, "Đã khôi phục skin Steve mặc định", Toast.LENGTH_SHORT).show()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(35), 1f) })
            }
            addView(skinRow)

            val bgRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(6) }
                addView(ModManagerUi.actionBtn(this@MainActivity, "ĐỔI NỀN (ẢNH/VIDEO)", "#1E3A5F", "#60A5FA") {
                    dialog.dismiss()
                    openBgMediaPicker()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(35), 1.25f).apply { marginEnd = dp(6) } })
                addView(ModManagerUi.actionBtn(this@MainActivity, "NỀN MẶC ĐỊNH", "#334155", "#94A3B8") {
                    releaseVideoPlayer()
                    File(filesDir, "lobby_bg.img").delete()
                    File(filesDir, "lobby_bg.vid").delete()
                    prefs.edit().remove("bg_type").apply()
                    refreshCustomWallpaper()
                    Toast.makeText(this@MainActivity, "Đã khôi phục nền mặc định", Toast.LENGTH_SHORT).show()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(35), 0.9f) })
            }
            addView(bgRow)
        }

        val root = ModManagerUi.dialogShell(this, "CÀI ĐẶT • SKIN & GIAO DIỆN", "#4ADE80").apply {
            addView(ScrollView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(195))
                addView(inner)
            })

            val saveRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8) }
                addView(ModManagerUi.actionBtn(this@MainActivity, "ĐÓNG", "#334155", "#94A3B8") {
                    dialog.dismiss()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) } })
                addView(ModManagerUi.actionBtn(this@MainActivity, "LƯU CÀI ĐẶT", "#2E7D32", "#4ADE80") {
                    savedFlag = true
                    playerName = nameBox.text.toString().trim().ifBlank { "Steve" }
                    selectedRam = (tempProgress + 1) * 512
                    prefs.edit()
                        .putString("player", playerName)
                        .putInt("ram_progress", tempProgress)
                        .putInt("bgm_volume", tempVol)
                        .apply()
                    profileNameText.text = playerName
                    profileMetaText.text = "OFFLINE • $selectedRam MB RAM"
                    dialog.dismiss()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) })
            }
            addView(saveRow)
        }

        dialog = ModManagerUi.showStyledDialog(this, root)
        dialog.setOnDismissListener {
            if (!savedFlag) musicPlayer.setVolume(origVol / 100f)
            enableImmersiveMode()
        }
    }

    private fun showModpackImportConfirm(uri: Uri) {
        lateinit var dialog: android.app.AlertDialog
        val existingCount = ModManagerUi.countTotalMods(filesDir)
        val desc = if (existingCount > 0) {
            "Hiện đang có $existingCount mod trong kho. Bạn muốn xóa mod cũ để tránh xung đột hay gộp thêm?\n(Thế giới trong saves luôn được giữ nguyên.)"
        } else {
            "Sẵn sàng nhập modpack vào Forge 1.12.2!\nHỗ trợ gói .mrpack (Modrinth) và .zip (CurseForge / Server Pack)."
        }

        val root = ModManagerUi.dialogShell(this, "NHẬP MODPACK TỰ ĐỘNG", "#FB923C").apply {
            addView(ModManagerUi.makeLabel(this@MainActivity, desc, 12f, "#E2E8F0").apply {
                setPadding(0, dp(2), 0, dp(12))
            })
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(ModManagerUi.actionBtn(this@MainActivity, "CÀI SẠCH (KHUYÊN DÙNG)", "#2E7D32", "#4ADE80") {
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
        progressCard.visibility = View.VISIBLE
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

    private fun startImportWorld(uri: Uri) {
        isBusy = true
        setPlayEnabled(false)
        progressCard.visibility = View.VISIBLE
        progressBar.progress = 0
        statusText.text = "Đang nhập thế giới (.zip)..."

        Thread {
            try {
                val (name, count) = SkinAndWorldManager.importWorldFromUri(
                    this@MainActivity, filesDir, uri,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = pct } }
                )
                runOnUiThread {
                    finishRun(hideProgress = true)
                    Toast.makeText(this@MainActivity, "Đã nhập thế giới \"$name\" ($count tệp)!", Toast.LENGTH_LONG).show()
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
        progressCard.visibility = View.VISIBLE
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
        lateinit var dialog: android.app.AlertDialog
        val sb = StringBuilder()
        sb.append("Gói: ${res.packName}\n")
        if (!res.mcVersion.isNullOrBlank()) sb.append("Phiên bản gói: Minecraft ${res.mcVersion}\n")
        sb.append("• Mod (.jar) đã cài: ${res.installedMods}\n")
        sb.append("• Tệp cấu hình / tài nguyên: ${res.extractedFiles}\n")
        if (res.failedCount > 0) sb.append("• Tệp lỗi / bị chặn: ${res.failedCount}\n")
        if (!res.mcVersion.isNullOrBlank() && res.mcVersion != "1.12.2") {
            sb.append("\n⚠ Lưu ý: Gói này dành cho Minecraft ${res.mcVersion}, có thể không tương thích với Forge 1.12.2.\n")
        }
        if (!res.note.isNullOrBlank()) {
            sb.append("\n${res.note}\n")
        }
        if (selectedRam < 1536) {
            sb.append("\nMẹo: Kéo RAM lên 1536 - 2048 MB trong Cài đặt & Skin để chạy modpack mượt hơn.")
        }

        val root = ModManagerUi.dialogShell(this, "NHẬP MODPACK HOÀN TẤT", "#4ADE80").apply {
            addView(ScrollView(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                addView(ModManagerUi.makeLabel(this@MainActivity, sb.toString().trim(), 12f, "#E2E8F0").apply {
                    setPadding(0, dp(2), 0, dp(10))
                })
            })
            addView(ModManagerUi.actionBtn(this@MainActivity, "OK, ĐÓNG", "#2E7D32", "#4ADE80") {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36))
            })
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
                    if (isVid) {
                        imgFile.delete()
                    } else {
                        vidFile.delete()
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    prefs.edit().putString("bg_type", if (isVid) "video" else "image").apply()
                    refreshCustomWallpaper()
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
        super.onActivityResult(requestCode, resultCode, data)
        enableImmersiveMode()
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_EXPORT_WORLD) pendingExportWorldDir = null
            return
        }
        val uri = data?.data ?: return
        try {
            when (requestCode) {
                REQ_PICK_MOD -> {
                    val saved = ModManagerUi.importFileFromUri(this, uri, ModManagerUi.modsDir(filesDir), ".jar", "mod")
                    HinaLogger.log("MOD", "Đã thêm mod: ${saved.name}")
                    refreshBadges()
                    updateVersionUI()
                    Toast.makeText(this, "Đã cài mod: ${saved.name}", Toast.LENGTH_SHORT).show()
                }
                REQ_PICK_MODPACK -> {
                    showModpackImportConfirm(uri)
                }
                REQ_PICK_PACK -> {
                    val saved = ModManagerUi.importFileFromUri(this, uri, ModManagerUi.packsDir(filesDir), ".zip", "pack")
                    HinaLogger.log("PACK", "Đã thêm Resource Pack: ${saved.name}")
                    refreshBadges()
                    Toast.makeText(this, "Đã thêm gói tài nguyên: ${saved.name}", Toast.LENGTH_SHORT).show()
                }
                REQ_PICK_BG -> {
                    importBackgroundMedia(uri)
                }
                REQ_PICK_SKIN -> {
                    SkinAndWorldManager.installSkinFromUri(this, filesDir, uri)
                    refreshLobbyAvatar()
                    refreshBadges()
                    Toast.makeText(this, "Đã đổi Skin Offline! Vào game sẽ tự áp dụng.", Toast.LENGTH_LONG).show()
                }
                REQ_IMPORT_WORLD -> {
                    startImportWorld(uri)
                }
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
                    player.start()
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
        val scaleX = (vW * maxScale) / viewW.toFloat()
        val scaleY = (vH * maxScale) / viewH.toFloat()
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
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
            while (opts.outWidth / sample > reqW * 2 || opts.outHeight / sample > reqH * 2) {
                sample *= 2
            }
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) {
            null
        }
    }

    private fun refreshBadges() {
        val activeMods = ModManagerUi.countActiveMods(filesDir)
        val totalMods = ModManagerUi.countTotalMods(filesDir)
        modBadgeText.text = if (totalMods == activeMods) "$activeMods mod" else "$activeMods/$totalMods mod"

        val packs = ModManagerUi.countResourcePacks(filesDir)
        val worlds = ModManagerUi.countWorlds(filesDir)
        packBadgeText.text = "${packs} gói • ${worlds} map"
    }

    private fun loadVersions() {
        Thread {
            try {
                val loaded = LauncherNet.fetchVersions()
                HinaLogger.log("NET", "Đã đồng bộ ${loaded.size} phiên bản từ Mojang.")
                runOnUiThread {
                    allVersions.clear(); allVersions.addAll(loaded)
                    val isForgeSel = selectedVersionId == ForgeInstaller.FORGE_VERSION_ID && ForgeInstaller.isInstalled(filesDir)
                    if (!isForgeSel && allVersions.none { it.id == selectedVersionId }) {
                        selectedVersionId = allVersions.firstOrNull { it.id == "1.8.8" }?.id
                            ?: allVersions.firstOrNull()?.id ?: "1.8.8"
                    }
                    setPlayEnabled(true)
                    updateVersionUI()
                }
            } catch (e: Exception) {
                HinaLogger.log("ERR", "Lỗi tải danh sách Mojang: ${e.message}")
                runOnUiThread {
                    val offlineReady = GamePrep.readyLibCount(filesDir, selectedVersionId) > 0
                    if (offlineReady) {
                        setPlayEnabled(true)
                        updateVersionUI()
                        topStateBadge.text = "● Offline • ${shortVerLabel(selectedVersionId)}"
                    } else {
                        topStateBadge.text = "✕ Mất kết nối mạng"
                        topStateBadge.setTextColor(Color.parseColor("#FCA5A5"))
                        playMainText.text = "LỖI MẠNG"
                        playSubText.text = "Kiểm tra Internet rồi mở lại app"
                    }
                }
            }
        }.start()
    }

    private fun updateVersionUI() {
        val id = selectedVersionId
        val label = shortVerLabel(id)
        verBadgeText.text = label
        val isForge = id == ForgeInstaller.FORGE_VERSION_ID
        val readyLibs = if (isForge) {
            if (ForgeInstaller.isInstalled(filesDir)) 1 else 0
        } else {
            GamePrep.readyLibCount(filesDir, id)
        }
        val hasJre = RuntimeManager.findJreInfo(File(filesDir, "runtimes/jre8")) != null
        val hasAssets = AssetDownloader.isReadyMarker(filesDir, id)
        val jar = File(filesDir, "versions/$id/$id.jar")

        when {
            readyLibs > 0 && hasJre && hasAssets -> {
                playMainText.text = "▶ VÀO GAME"
                playSubText.text = if (isForge) {
                    "$label • ${ModManagerUi.countActiveMods(filesDir)} mod đang bật"
                } else {
                    "Minecraft $id • Đủ âm thanh & Tiếng Việt"
                }
                topStateBadge.text = "● Sẵn sàng • $label"
                topStateBadge.setTextColor(Color.parseColor("#86EFAC"))
            }
            readyLibs > 0 && hasJre -> {
                playMainText.text = "⬇ TẢI ASSETS & CHƠI"
                playSubText.text = "$label • Cần tải âm thanh & ngôn ngữ"
                topStateBadge.text = "◐ Thiếu Assets • $label"
                topStateBadge.setTextColor(Color.parseColor("#93C5FD"))
            }
            readyLibs > 0 -> {
                playMainText.text = "⚙ CÀI JAVA & CHƠI"
                playSubText.text = "$label • Sẵn sàng bung OpenJDK 8"
                topStateBadge.text = "◐ Cần bung JRE 8 • $label"
                topStateBadge.setTextColor(Color.parseColor("#93C5FD"))
            }
            !isForge && jar.exists() && jar.length() > 1048576L -> {
                val mb = String.format(Locale.US, "%.1f", jar.length() / 1048576.0)
                playMainText.text = "⬇ TẢI & CHƠI"
                playSubText.text = "Minecraft $id • Đã có lõi ($mb MB)"
                topStateBadge.text = "◐ Thiếu thư viện • $id"
                topStateBadge.setTextColor(Color.parseColor("#93C5FD"))
            }
            else -> {
                playMainText.text = "⬇ TẢI & CHƠI"
                playSubText.text = "$label • Chưa tải về máy"
                topStateBadge.text = "○ Chưa tải • $label"
                topStateBadge.setTextColor(Color.parseColor("#FDE68A"))
            }
        }
    }

    private fun startInstallForge1122() {
        val vanilla1122 = allVersions.firstOrNull { it.id == ForgeInstaller.FORGE_MC_VERSION }
        if (vanilla1122 == null) {
            Toast.makeText(this, "Đợi đồng bộ danh sách Mojang xong rồi bấm lại nhé!", Toast.LENGTH_SHORT).show()
            return
        }
        isBusy = true
        setPlayEnabled(false)
        progressCard.visibility = View.VISIBLE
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
                    Toast.makeText(this@MainActivity, "Đã cài xong Forge 1.12.2! Bấm VÀO GAME để chạy.", Toast.LENGTH_LONG).show()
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

    private fun startPrepareAndLaunch(versionId: String, player: String, ramMb: Int) {
        isBusy = true
        setPlayEnabled(false)
        progressCard.visibility = View.VISIBLE
        progressBar.progress = 0
        statusText.text = "Đang chuẩn bị ${shortVerLabel(versionId)}..."

        Thread {
            try {
                if (versionId == ForgeInstaller.FORGE_VERSION_ID) {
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
                } else {
                    val ver = allVersions.firstOrNull { it.id == versionId }
                        ?: throw IllegalStateException("Không tìm thấy phiên bản $versionId!")
                    GamePrep.prepareAll(
                        filesDir, ver, player, ramMb,
                        onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                        onProgress = { pct -> runOnUiThread { progressBar.progress = pct / 4 } }
                    )
                }

                RuntimeManager.ensureJre8(
                    assets, filesDir,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = 25 + (pct * 15) / 100 } }
                )
                AssetDownloader.ensureAssets(
                    filesDir, versionId,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = 40 + (pct * 60) / 100 } }
                )
                SkinAndWorldManager.ensureSkinPackSynced(filesDir)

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
        updateVersionUI()
        refreshBadges()
    }

    private fun setPlayEnabled(enabled: Boolean) {
        playBox.isEnabled = enabled
        playBox.alpha = if (enabled) 1f else 0.55f
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }
}

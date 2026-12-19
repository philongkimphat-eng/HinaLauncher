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
import android.text.InputType
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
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
    }

    private val allVersions = mutableListOf<McVersion>()
    private var selectedVersionId: String = "1.8.8"
    private var showSnapshots = false
    private var isBusy = false
    private var uiHidden = false
    private var selectedRam = 1024
    private var playerName = "Steve"
    private var pendingExportWorldDir: File? = null
    private var pendingModernImport = false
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
    private lateinit var vaultBadgeText: TextView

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

        prepareLobbyOffscreen()

        setContentView(wrapWithMinecraftBg(rootFrame))
        refreshCustomWallpaper()
        refreshLobbyAvatar()
        refreshBadges()
        refreshMusicBtnState()
        loadVersions()

        rootFrame.post { playLobbyEntranceAnim() }
    }

    private fun reloadPrefsFromDisk() {
        playerName = prefs.getString("player", "Steve") ?: "Steve"
        selectedRam = (prefs.getInt("ram_progress", 1) + 1) * 512
        showSnapshots = prefs.getBoolean("show_snapshots", false)
        selectedVersionId = prefs.getString("last_version", selectedVersionId) ?: selectedVersionId
        if (::profileNameText.isInitialized) {
            profileNameText.text = playerName
            profileMetaText.text = "OFFLINE • $selectedRam MB RAM"
        }
        if (::vaultBadgeText.isInitialized) {
            val session = HinaBackupVault.getSession(this)
            vaultBadgeText.text = if (session != null) "Cloud" else "Két sắt"
        }
        refreshLobbyAvatar()
        refreshCustomWallpaper()
        refreshBadges()
        if (::playBox.isInitialized && playBox.isEnabled) updateVersionUI()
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
                .setStartDelay(i * 65L)
                .setDuration(400L)
                .setInterpolator(interp)
                .start()
        }

        footerRowView.animate()
            .translationY(0f)
            .alpha(1f)
            .setStartDelay(leftItems.size * 60L)
            .setDuration(360L)
            .setInterpolator(interp)
            .start()

        rightTitleGroup.animate()
            .translationX(0f)
            .alpha(1f)
            .setStartDelay(130L)
            .setDuration(460L)
            .setInterpolator(interp)
            .start()

        topRightCornerView.animate()
            .translationY(0f)
            .alpha(1f)
            .setStartDelay(100L)
            .setDuration(400L)
            .setInterpolator(interp)
            .start()
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
        musicPlayer.onResume()
        try {
            val mp = bgVideoPlayer
            if (mp != null && !mp.isPlaying) mp.start()
        } catch (_: Exception) {}
        if (::modBadgeText.isInitialized) {
            reloadPrefsFromDisk()
        }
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
        vaultBadgeText = makeSmallPill(
            if (HinaBackupVault.getSession(this) != null) "Cloud" else "Két sắt",
            "#7DD3FC"
        )

        menuRowViews.clear()
        val rowVer = makeMenuRow("Phiên bản", verBadgeText) {
            if (!isBusy) showVersionPickerDialog()
        }
        val rowPc = makeMenuRow("Kết nối PC", makeSmallPill("Remote", "#38BDF8")) {
            if (!isBusy) showRemotePcConnectDialog()
        }
        val rowPs1 = makeMenuRow("Giả lập PS1", makeSmallPill("PCSX", "#38BDF8")) {
            if (!isBusy) {
                musicPlayer.onPause()
                startActivity(Intent(this, RetroActivity::class.java))
            }
        }
        val rowOpsu = makeMenuRow("Chơi opsu!", makeSmallPill("LWJGL", "#F472B6")) {
            if (!isBusy) {
                musicPlayer.onPause()
                startActivity(Intent(this, OpsuActivity::class.java))
            }
        }
        val rowMod = makeMenuRow("Hina Mod Shop", modBadgeText) {
            if (!isBusy) {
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
        }
        val rowPack = makeMenuRow("Tài nguyên & Map", packBadgeText) {
            if (!isBusy) {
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
        }
        val rowFolder = makeMenuRow("Thư mục Game", makeSmallPill("Mở", "#38BDF8")) {
            if (!isBusy) {
                val targetDir = GamePrep.gameDirFor(filesDir, selectedVersionId).apply { mkdirs() }
                startActivity(Intent(this, GameFolderActivity::class.java).apply {
                    putExtra(GameFolderActivity.EXTRA_GAME_DIR, targetDir.absolutePath)
                })
            }
        }
        val rowVault = makeMenuRow("Sao lưu & Cloud", vaultBadgeText) {
            if (!isBusy) {
                HinaBackupUi.showVaultDialog(
                    activity = this,
                    onRestored = { reloadPrefsFromDisk() },
                    onDismissRestore = { enableImmersiveMode() }
                )
            }
        }
        val rowSet = makeMenuRow("Cài đặt", null) {
            if (!isBusy) showSettingsDialog()
        }

        menuRowViews.addAll(listOf(rowVer, rowPc, rowPs1, rowOpsu, rowMod, rowPack, rowFolder, rowVault, rowSet))
        for (r in menuRowViews) menuCol.addView(r)

        menuScroll.addView(menuCol)
        leftSidebar.addView(menuScroll)

        footerRowView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), 0, 0)
            addView(makeFooterLink("LOG") {
                val f = File(filesDir, "jvm_latest.log")
                if (f.exists()) f.readLines().takeLast(60).forEach { HinaLogger.log("LAST", it) }
                showConsoleDialog(this@MainActivity)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            addView(makeFooterLink("Chờ", "#7DD3FC") {
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }.apply { setPadding(dp(4), dp(4), dp(10), dp(4)) })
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
            text = "HinaLauncher 4.0 • Java 8 / 17 / 21 / 25"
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
            setPadding(dp(6), dp(8), dp(8), dp(8))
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
        return when (id) {
            ForgeInstaller.FORGE_VERSION_ID -> "Forge 1.12.2"
            FabricInstaller.FABRIC_VERSION_ID -> "Fabric 1.20.1"
            else -> id
        }
    }

    private fun selectVersion(id: String) {
        selectedVersionId = id
        prefs.edit().putString("last_version", id).apply()
        refreshBadges()
        updateVersionUI()
    }

    private fun showRemotePcConnectDialog() {
        lateinit var dialog: android.app.AlertDialog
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
            onInstallFabric1201 = { startInstallFabric1201() },
            onInstallForge1122 = { startInstallForge1122() }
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
                profileNameText.text = playerName
                profileMetaText.text = "OFFLINE • $selectedRam MB RAM"
            },
            onDismissed = { enableImmersiveMode() }
        )
    }

    private fun showModpackImportConfirm(uri: Uri) {
        lateinit var dialog: android.app.AlertDialog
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

    private fun startImportWorld(uri: Uri, isModern: Boolean) {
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
            sb.append("\n⚠ Gói này dành cho Minecraft ${res.mcVersion}, có thể không tương thích với Forge 1.12.2.\n")
        }
        if (!res.note.isNullOrBlank()) {
            sb.append("\n${res.note}\n")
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
                    if (isVid) imgFile.delete() else vidFile.delete()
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
        if (HinaBackupUi.handleActivityResult(this, requestCode, resultCode, data)) return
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
                    Toast.makeText(this, "Đã cài mod (${if (isMod) "Fabric 1.20.1" else "Forge 1.12.2"}): ${saved.name}", Toast.LENGTH_SHORT).show()
                }
                REQ_PICK_MODPACK -> {
                    showModpackImportConfirm(uri)
                }
                REQ_PICK_PACK -> {
                    val isMod = pendingModernImport
                    val saved = ModManagerUi.importFileFromUri(this, uri, ModManagerUi.packsDir(filesDir, isMod), ".zip", "pack")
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
                    Toast.makeText(this, "Đã đổi Skin Offline cho cả 1.12.2 & 1.20.1!", Toast.LENGTH_LONG).show()
                }
                REQ_IMPORT_WORLD -> {
                    startImportWorld(uri, pendingModernImport)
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
        val isMod = GamePrep.isModernProfile(selectedVersionId)
        val activeMods = ModManagerUi.countActiveMods(filesDir, isMod)
        val totalMods = ModManagerUi.countTotalMods(filesDir, isMod)
        modBadgeText.text = if (totalMods == activeMods) "$activeMods mod" else "$activeMods/$totalMods mod"

        val packs = ModManagerUi.countResourcePacks(filesDir, isMod)
        val worlds = ModManagerUi.countWorlds(filesDir, isMod)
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

        when {
            readyLibs > 0 && hasJre && hasAssets -> {
                playMainText.text = "▶ VÀO GAME"
                playSubText.text = when {
                    isFabric -> "$label • ${ModManagerUi.countActiveMods(filesDir, true)} mod • Java 17"
                    isForge -> "$label • ${ModManagerUi.countActiveMods(filesDir, false)} mod • Java 8"
                    else -> "Minecraft $id • Java $jreSlot • Đủ âm thanh"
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
                playMainText.text = "⚙ CÀI JAVA $jreSlot & CHƠI"
                playSubText.text = if (jreSlot >= 17) {
                    "$label • Tự tải OpenJDK $jreSlot ARM64 (1 lần đầu)"
                } else {
                    "$label • Sẵn sàng bung OpenJDK 8"
                }
                topStateBadge.text = "◐ Cần JRE $jreSlot • $label"
                topStateBadge.setTextColor(Color.parseColor("#93C5FD"))
            }
            !isForge && !isFabric && jar.exists() && jar.length() > 1048576L -> {
                val mb = String.format(Locale.US, "%.1f", jar.length() / 1048576.0)
                playMainText.text = "⬇ TẢI & CHƠI"
                playSubText.text = "Minecraft $id • Đã có lõi ($mb MB) • Java $jreSlot"
                topStateBadge.text = "◐ Thiếu thư viện • $id"
                topStateBadge.setTextColor(Color.parseColor("#93C5FD"))
            }
            else -> {
                playMainText.text = "⬇ TẢI & CHƠI"
                playSubText.text = "$label • Chưa tải về máy (Java $jreSlot)"
                topStateBadge.text = "○ Chưa tải • $label"
                topStateBadge.setTextColor(Color.parseColor("#FDE68A"))
            }
        }
        if (isModProfile && selectedRam < 1536) {
            playSubText.text = "${playSubText.text} • Nên đặt RAM ≥ 1536MB"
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
        progressCard.visibility = View.VISIBLE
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
        progressCard.visibility = View.VISIBLE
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

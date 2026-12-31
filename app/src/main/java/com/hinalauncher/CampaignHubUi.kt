package com.hinalauncher

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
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
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.hatkid.mkxpz.MainActivity as RgssMainActivity
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class CampaignHubUi(
    private val context: Context,
    private val hostRoot: FrameLayout,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onOpenMinecraft()
        fun onOpenOpsu()
        fun onOpenPs1()
        fun onOpenVn(): Boolean = false
        fun onOpenBoardGame(): Boolean = false
        fun onLaunchBoardGame(gameId: String): Boolean = false
        fun onOpenStats()
        fun onRefreshStorage()
        fun onOpenRam()
        fun onOpenSettings()
        fun onWillShow(hasCustomBg: Boolean)
        fun onDismissed()
    }

    companion object {
        private const val ICON_FOLDER = "loppy_icons"
        private const val BG_KEY = "campaign_bg"
        private const val VN_LIBRARY_ACTIVITY_CLASS = "com.hinalauncher.vn.VnLibraryActivity"
        private const val INDIE2D_FOLDER = "indie2d"
        private const val TAN_ANGLE = 0.088f // ~5.0 do nghieng song song sat anh mau
        private const val MAX_BG_DIM = 1920
        private const val MAX_CARD_DIM = 512
        private const val MAX_ICON_DIM = 128

        private val VIDEO_EXTS = arrayOf("mp4", "webm", "mkv", "mov", "m4v")
        private val IMAGE_EXTS = arrayOf("png", "webp", "jpg", "jpeg")
    }

    var isShowing: Boolean = false
        private set

    var hasCustomBg: Boolean = false
        private set

    private var isClosing = false
    private var isHostPaused = false
    private val density = context.resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cardBitmapCache = HashMap<String, Bitmap>()

    private var bgBitmap: Bitmap? = null
    private var bgVideoView: TextureView? = null
    private var bgVideoPlayer: MediaPlayer? = null
    private var bgVideoSurface: Surface? = null
    private var isVideoPrepared = false
    private var videoGen = 0
    private var videoW = 0
    private var videoH = 0

    private var overlayRoot: FrameLayout? = null
    private var intellectualHub: IntellectualGamesHubUi? = null
    private var bgImageView: ImageView? = null
    private var scrimView: View? = null
    private var topBarWrap: FrameLayout? = null
    private var gridCanvas: FrameLayout? = null
    private val animatedCards = mutableListOf<View>()

    private var timeText: TextView? = null
    private var storageText: TextView? = null
    private var storageIconView: ImageView? = null
    private var ramText: TextView? = null
    private var mcBadgeText: TextView? = null

    fun show(
        initialTime: String,
        initialStorage: String,
        initialRam: String,
        mcBadgeLabel: String,
        mcBadgeReady: Boolean
    ) {
        if (isShowing) return
        isShowing = true
        isClosing = false
        isHostPaused = false
        animatedCards.clear()

        // Uu tien tim video campaign_bg.* truoc, neu khong co moi lui ve anh tinh
        val (videoFileName, imageFileName) = resolveBgAssets()
        val loadedBg = if (videoFileName == null && imageFileName != null) {
            loadBitmapByPath("$ICON_FOLDER/$imageFileName", MAX_BG_DIM)
        } else {
            null
        }
        bgBitmap = loadedBg
        hasCustomBg = videoFileName != null || loadedBg != null
        callbacks.onWillShow(hasCustomBg = hasCustomBg)

        val screenW = if (hostRoot.width > 0) hostRoot.width else context.resources.displayMetrics.widthPixels
        val screenH = if (hostRoot.height > 0) hostRoot.height else context.resources.displayMetrics.heightPixels

        val root = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    handleBack()
                } else false
            }
        }
        overlayRoot = root

        // 0a. Nen video rieng cho man Campaign (campaign_bg.mp4/.webm/... trong loppy_icons)
        if (videoFileName != null) {
            val tv = TextureView(context).apply {
                alpha = 0f
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        startVideoOnSurface(videoFileName, surface, width, height)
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
            bgVideoView = tv
            root.addView(tv, matchParent())
        }

        // 0b. Nen anh tinh du phong (neu khong co file video)
        val bgIv = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            if (loadedBg != null) {
                setImageBitmap(loadedBg)
                alpha = 0f
            } else {
                visibility = View.GONE
            }
        }
        bgImageView = bgIv
        root.addView(bgIv, matchParent())

        // Lop phu sang rat nhe o nua phai de cum nut noi ro tren nen video/anh
        val scrim = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.parseColor("#00FFFFFF"),
                    Color.parseColor("#1CE0F2FE"),
                    Color.parseColor("#47E0F2FE")
                )
            )
            alpha = 0f
        }
        scrimView = scrim
        root.addView(scrim, matchParent())

        // 1. Thanh tren cung manh: [<- Campaign]   [Time / DB / RAM + / Gear / Home]
        val topBar = buildTopBar(initialTime, initialStorage, initialRam)
        topBarWrap = topBar
        root.addView(topBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dpI(46), Gravity.TOP
        ))

        // 2. Luoi Campaign nho gon ben phai (~43.5% be ngang man hinh)
        val grid = buildRightCampaignGrid(screenW, screenH, mcBadgeLabel, mcBadgeReady)
        gridCanvas = grid

        val rightMargin = (screenW * 0.028f).toInt().coerceIn(dpI(14), dpI(28))
        val topAreaY = dpI(44)
        val availH = (screenH - topAreaY).coerceAtLeast(dpI(230))
        val gridH = grid.layoutParams.height
        val gridTop = (topAreaY + ((availH - gridH) * 0.30f).toInt()).coerceAtLeast(dpI(38))

        root.addView(grid, FrameLayout.LayoutParams(
            grid.layoutParams.width,
            grid.layoutParams.height,
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = gridTop
            marginEnd = rightMargin
        })

        hostRoot.addView(root, matchParent())
        root.requestFocus()
        playEnterAnim()
    }

    fun handleBack(): Boolean {
        if (!isShowing) return false
        if (intellectualHub?.handleBack() == true) return true
        dismiss()
        return true
    }

    fun onPause() {
        isHostPaused = true
        pauseBgVideo()
    }

    fun onResume() {
        isHostPaused = false
        resumeBgVideoIfAllowed()
    }

    private fun pauseBgVideo() {
        try {
            val mp = bgVideoPlayer
            if (mp != null && isVideoPrepared && mp.isPlaying) mp.pause()
        } catch (_: Exception) {}
    }

    private fun resumeBgVideoIfAllowed() {
        if (isHostPaused || !isShowing || isClosing) return
        if (intellectualHub?.isShowing() == true) return
        try {
            val mp = bgVideoPlayer
            if (mp != null && isVideoPrepared && !mp.isPlaying) mp.start()
        } catch (_: Exception) {}
    }

    fun dismiss() {
        val root = overlayRoot ?: return
        if (!isShowing || isClosing) return
        isClosing = true

        if (intellectualHub?.isShowing() == true) {
            intellectualHub?.dismiss(notifyClose = false)
        }

        val accel = AccelerateInterpolator(1.5f)
        bgVideoView?.animate()?.alpha(0f)?.setDuration(190L)?.start()
        bgImageView?.animate()?.alpha(0f)?.setDuration(190L)?.start()
        scrimView?.animate()?.alpha(0f)?.setDuration(180L)?.start()
        topBarWrap?.animate()?.translationY(-dpF(48f))?.alpha(0f)
            ?.setDuration(190L)?.setInterpolator(accel)?.start()
        gridCanvas?.animate()?.translationX(dpF(52f))?.alpha(0f)
            ?.setDuration(190L)?.setInterpolator(accel)
            ?.withEndAction {
                intellectualHub?.destroy()
                intellectualHub = null
                releaseVideoPlayer()
                bgImageView?.setImageBitmap(null)
                hostRoot.removeView(root)
                bgBitmap?.let { if (!it.isRecycled) it.recycle() }
                bgBitmap = null
                bgVideoView = null
                overlayRoot = null
                bgImageView = null
                scrimView = null
                topBarWrap = null
                gridCanvas = null
                timeText = null
                storageText = null
                storageIconView = null
                ramText = null
                mcBadgeText = null
                animatedCards.clear()
                isShowing = false
                isClosing = false
                hasCustomBg = false
                callbacks.onDismissed()
            }?.start()
    }

    fun release() {
        intellectualHub?.destroy()
        intellectualHub = null
        releaseVideoPlayer()
        overlayRoot?.let {
            bgImageView?.setImageBitmap(null)
            hostRoot.removeView(it)
        }
        overlayRoot = null
        bgVideoView = null
        bgImageView = null
        bgBitmap?.let { if (!it.isRecycled) it.recycle() }
        bgBitmap = null
        cardBitmapCache.values.forEach { if (!it.isRecycled) it.recycle() }
        cardBitmapCache.clear()
        isShowing = false
        isClosing = false
        hasCustomBg = false
    }

    fun updateTopStats(time: String? = null, storage: String? = null, ram: String? = null) {
        if (!isShowing) return
        time?.let { timeText?.text = it }
        storage?.let { storageText?.text = it }
        ram?.let { ramText?.text = it }
    }

    fun updateMinecraftBadge(label: String, isReady: Boolean) {
        if (!isShowing) return
        mcBadgeText?.apply {
            text = label
            setTextColor(Color.parseColor(if (isReady) "#0284C7" else "#C026D3"))
            background = SkewPillDrawable(
                fillColor = Color.parseColor(if (isReady) "#F2E0F2FE" else "#F2FCE7F3"),
                strokeColor = Color.parseColor(if (isReady) "#7DD3FC" else "#F9A8D4"),
                strokePx = dpF(1f),
                skewPx = dpF(4f)
            )
        }
    }

    // ────────── HUB CO TRI TUE (BLUE ARCHIVE) ──────────
    private fun openIntellectualHub() {
        if (isClosing) return
        val hub = intellectualHub ?: IntellectualGamesHubUi(
            context = context,
            onLaunchGame = { gameId ->
                if (!callbacks.onLaunchBoardGame(gameId)) {
                    resumeBgVideoIfAllowed()
                    Toast.makeText(
                        context,
                        "Đã chọn $gameId — hãy nối callbacks.onLaunchBoardGame(\"$gameId\") tới bàn cờ!",
                        Toast.LENGTH_SHORT
                    ).show()
                    overlayRoot?.requestFocus()
                }
            },
            onClose = {
                resumeBgVideoIfAllowed()
                overlayRoot?.requestFocus()
            }
        ).also { intellectualHub = it }

        pauseBgVideo()
        hub.show(hostRoot)
    }

    // ────────── VIDEO BACKGROUND TU ASSETS/LOPPY_ICONS ──────────
    private fun resolveBgAssets(): Pair<String?, String?> {
        val files = try {
            context.assets.list(ICON_FOLDER) ?: return Pair(null, null)
        } catch (_: Exception) {
            return Pair(null, null)
        }
        val videoFile = VIDEO_EXTS.firstNotNullOfOrNull { ext ->
            files.firstOrNull { it.equals("$BG_KEY.$ext", ignoreCase = true) }
        }
        if (videoFile != null) return Pair(videoFile, null)

        val imageFile = IMAGE_EXTS.firstNotNullOfOrNull { ext ->
            files.firstOrNull { it.equals("$BG_KEY.$ext", ignoreCase = true) }
        }
        return Pair(null, imageFile)
    }

    private fun startVideoOnSurface(
        assetFileName: String,
        surfaceTexture: SurfaceTexture,
        viewW: Int,
        viewH: Int
    ) {
        releaseVideoPlayer()
        val gen = ++videoGen
        val assetPath = "$ICON_FOLDER/$assetFileName"

        val afd: AssetFileDescriptor? = try {
            context.assets.openFd(assetPath)
        } catch (_: Exception) {
            null
        }
        if (afd != null) {
            val started = try {
                setupMediaPlayer(gen, surfaceTexture, viewW, viewH) { mp ->
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
            } finally {
                try { afd.close() } catch (_: Exception) {}
            }
            if (started) return
        }

        // Du phong neu file video bi nen trong APK hoac openFd that bai -> chep tam 1 lan ra cacheDir
        Thread {
            val cached = copyAssetVideoToCache(assetPath, assetFileName) ?: return@Thread
            mainHandler.post {
                if (gen != videoGen || !isShowing || isClosing) return@post
                val currentTex = bgVideoView?.surfaceTexture ?: surfaceTexture
                val w = bgVideoView?.width?.takeIf { it > 0 } ?: viewW
                val h = bgVideoView?.height?.takeIf { it > 0 } ?: viewH
                setupMediaPlayer(gen, currentTex, w, h) { mp ->
                    mp.setDataSource(cached.absolutePath)
                }
            }
        }.start()
    }

    private fun setupMediaPlayer(
        gen: Int,
        surfaceTexture: SurfaceTexture,
        viewW: Int,
        viewH: Int,
        setSource: (MediaPlayer) -> Unit
    ): Boolean {
        val surf = Surface(surfaceTexture)
        val mp = MediaPlayer()
        bgVideoSurface = surf
        bgVideoPlayer = mp
        isVideoPrepared = false

        return try {
            setSource(mp)
            mp.setSurface(surf)
            mp.isLooping = true
            mp.setVolume(0f, 0f)
            mp.setOnVideoSizeChangedListener { player, w, h ->
                if (gen != videoGen || bgVideoPlayer !== player) return@setOnVideoSizeChangedListener
                videoW = w
                videoH = h
                applyVideoCenterCrop(
                    bgVideoView?.width?.takeIf { it > 0 } ?: viewW,
                    bgVideoView?.height?.takeIf { it > 0 } ?: viewH,
                    w,
                    h
                )
            }
            mp.setOnPreparedListener { player ->
                if (gen != videoGen || bgVideoPlayer !== player || !isShowing || isClosing) {
                    return@setOnPreparedListener
                }
                isVideoPrepared = true
                videoW = player.videoWidth
                videoH = player.videoHeight
                applyVideoCenterCrop(
                    bgVideoView?.width?.takeIf { it > 0 } ?: viewW,
                    bgVideoView?.height?.takeIf { it > 0 } ?: viewH,
                    videoW,
                    videoH
                )
                if (!isHostPaused && intellectualHub?.isShowing() != true) {
                    try { player.start() } catch (_: Exception) {}
                }
                bgVideoView?.let { tv ->
                    tv.animate().cancel()
                    tv.animate().alpha(1f).setDuration(220L).start()
                }
            }
            mp.setOnErrorListener { player, _, _ ->
                if (bgVideoPlayer === player) releaseVideoPlayer()
                true
            }
            mp.prepareAsync()
            true
        } catch (_: Exception) {
            releaseVideoPlayer()
            false
        }
    }

    private fun copyAssetVideoToCache(assetPath: String, fileName: String): File? {
        return try {
            val safeName = "campaign_bg_cache_${fileName.lowercase(Locale.US)}"
            val outFile = File(context.cacheDir, safeName)
            val stampFile = File(context.cacheDir, "$safeName.stamp")
            val apkStamp = readApkLastUpdateStamp()
            if (outFile.exists() && outFile.length() > 0L &&
                stampFile.exists() && stampFile.readText() == apkStamp
            ) {
                return outFile
            }
            val tmpFile = File(context.cacheDir, "$safeName.tmp")
            context.assets.open(assetPath).use { inp ->
                FileOutputStream(tmpFile).use { out -> inp.copyTo(out) }
            }
            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            stampFile.writeText(apkStamp)
            outFile
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun readApkLastUpdateStamp(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
    } catch (_: Exception) {
        "0"
    }

    private fun applyVideoCenterCrop(viewW: Int, viewH: Int, vW: Int, vH: Int) {
        val tv = bgVideoView ?: return
        if (viewW <= 0 || viewH <= 0 || vW <= 0 || vH <= 0) return
        val sx = viewW.toFloat() / vW.toFloat()
        val sy = viewH.toFloat() / vH.toFloat()
        val maxScale = maxOf(sx, sy)
        val matrix = Matrix()
        matrix.setScale(
            (vW * maxScale) / viewW.toFloat(),
            (vH * maxScale) / viewH.toFloat(),
            viewW * 0.5f,
            viewH * 0.5f
        )
        tv.setTransform(matrix)
    }

    private fun releaseVideoPlayer() {
        videoGen++
        val wasPrepared = isVideoPrepared
        isVideoPrepared = false
        videoW = 0
        videoH = 0
        bgVideoView?.animate()?.cancel()

        val mp = bgVideoPlayer
        bgVideoPlayer = null
        if (mp != null) {
            try { if (wasPrepared) mp.stop() } catch (_: Exception) {}
            try { mp.release() } catch (_: Exception) {}
        }
        val surf = bgVideoSurface
        bgVideoSurface = null
        if (surf != null) {
            try { surf.release() } catch (_: Exception) {}
        }
    }

    // ────────── THANH TREN CUNG ──────────
    private fun buildTopBar(timeVal: String, storageVal: String, ramVal: String): FrameLayout {
        val wrap = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        val ribbon = View(context).apply {
            background = TopRibbonDrawable(
                fillColor = Color.parseColor("#F5FAFDFF"),
                borderColor = Color.parseColor("#99CBD5E1"),
                shadowPx = dpF(2.5f)
            )
        }
        wrap.addView(ribbon, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dpI(35), Gravity.TOP
        ))

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            setPadding(dpI(18), 0, dpI(14), dpI(2))
        }

        val backBtn = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#35527C"))
                setStroke(dpI(1), Color.parseColor("#66FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dpI(36), dpI(36)).apply {
                topMargin = dpI(4)
                marginEnd = dpI(10)
            }
            addView(VectorIconView(context, VectorIcon.BACK_ARROW, Color.WHITE),
                FrameLayout.LayoutParams(dpI(19), dpI(19), Gravity.CENTER))
            attachPress(this) { dismiss() }
        }
        row.addView(backBtn)

        row.addView(TextView(context).apply {
            text = "Campaign"
            textSize = 15f
            setTextColor(Color.parseColor("#16325C"))
            setTypeface(null, Typeface.BOLD)
            includeFontPadding = false
        })

        row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        timeText = makeTopStatValue(timeVal)
        val tIcon = makeTopIcon("stat_time", 18, "#22C55E")
        row.addView(makeTopStatGroup(tIcon, timeText!!, showPlus = false) {
            callbacks.onOpenStats()
        })

        row.addView(SlashDividerView(context))

        storageText = makeTopStatValue(storageVal)
        val dbIcon = makeTopIcon("stat_storage", 18, "#F59E0B")
        storageIconView = dbIcon
        row.addView(makeTopStatGroup(dbIcon, storageText!!, showPlus = false) {
            storageIconView?.let { iv ->
                iv.animate().cancel()
                iv.rotation = 0f
                iv.animate().rotation(360f).setDuration(520L)
                    .setInterpolator(DecelerateInterpolator()).start()
            }
            callbacks.onRefreshStorage()
        })

        row.addView(SlashDividerView(context))

        ramText = makeTopStatValue(ramVal)
        val rIcon = makeTopIcon("stat_ram", 18, "#0EA5E9")
        row.addView(makeTopStatGroup(rIcon, ramText!!, showPlus = true) {
            callbacks.onOpenRam()
        })

        row.addView(SlashDividerView(context))

        val gearBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpI(28), dpI(28))
            addView(VectorIconView(context, VectorIcon.GEAR, Color.parseColor("#35527C")),
                FrameLayout.LayoutParams(dpI(18), dpI(18), Gravity.CENTER))
            attachPress(this) { callbacks.onOpenSettings() }
        }
        row.addView(gearBtn)

        row.addView(SlashDividerView(context))

        val homeBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpI(28), dpI(28))
            addView(VectorIconView(context, VectorIcon.HOME, Color.parseColor("#35527C")),
                FrameLayout.LayoutParams(dpI(18), dpI(18), Gravity.CENTER))
            attachPress(this) { dismiss() }
        }
        row.addView(homeBtn)

        wrap.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dpI(40), Gravity.TOP
        ))
        return wrap
    }

    private fun makeTopStatValue(value: String) = TextView(context).apply {
        text = value
        textSize = 11f
        setTextColor(Color.parseColor("#16325C"))
        setTypeface(null, Typeface.BOLD)
        includeFontPadding = false
        maxLines = 1
    }

    private fun makeTopStatGroup(
        iconView: ImageView,
        valueView: TextView,
        showPlus: Boolean,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpI(6), dpI(3), dpI(6), dpI(3))
            addView(iconView, LinearLayout.LayoutParams(dpI(18), dpI(18)).apply { marginEnd = dpI(4) })
            addView(valueView)
            if (showPlus) {
                addView(TextView(context).apply {
                    text = "+"
                    textSize = 16.5f
                    setTextColor(Color.parseColor("#0284C7"))
                    includeFontPadding = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dpI(5) }
                })
            }
            attachPress(this, hopTarget = iconView, onAction = onClick)
        }
    }

    // ────────── LUOI CAMPAIGN NHO GON BEN PHAI ──────────
    private fun buildRightCampaignGrid(
        screenW: Int,
        screenH: Int,
        mcBadgeLabel: String,
        mcBadgeReady: Boolean
    ): FrameLayout {
        val topAreaY = dpI(44)
        val availH = (screenH - topAreaY).coerceAtLeast(dpI(230))
        val gridH = (availH * 0.89f).toInt().coerceIn(dpI(242), dpI(316)).toFloat()
        val sliceW = (screenW * 0.435f).toInt()
            .coerceIn(dpI(322), dpI(396))
            .coerceAtMost(screenW - dpI(60))
            .toFloat()
        val fullSkew = gridH * TAN_ANGLE
        val badgeOverhang = dpF(8f)

        val canvas = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = ViewGroup.LayoutParams(
                (sliceW + fullSkew).toInt(),
                (gridH + badgeOverhang).toInt()
            )
        }

        fun placeSlanted(view: View, xSlice: Float, yTop: Float, wSlice: Float, h: Float) {
            val sk = h * TAN_ANGLE
            val leftPx = ((gridH - (yTop + h)) * TAN_ANGLE + xSlice).toInt()
            val widthPx = (wSlice + sk).toInt().coerceAtLeast(1)
            canvas.addView(view, FrameLayout.LayoutParams(widthPx, h.toInt().coerceAtLeast(1)).apply {
                leftMargin = leftPx
                topMargin = (yTop + badgeOverhang).toInt()
            })
        }

        // ── HANG TREN: 3 the (Minecraft | Khoa | opsu!) ──
        val topRowH = gridH * 0.34f
        val topGap = dpF(6.5f)
        val topCardW = (sliceW - topGap * 2f) / 3f

        val mcCard = buildFooterCard(
            iconKey = "campaign_minecraft",
            title = "Minecraft",
            subtitle = "Java Edition",
            heightPx = topRowH,
            footerRatio = 0.35f,
            locked = false,
            fallbackStart = "#38BDF8",
            fallbackEnd = "#1E40AF",
            titleSizeSp = 11.5f,
            subSizeSp = 8.2f,
            showDot = false
        ) {
            callbacks.onOpenMinecraft()
        }
        placeSlanted(mcCard, 0f, 0f, topCardW, topRowH)
        animatedCards.add(mcCard)

        val badge = TextView(context).apply {
            text = mcBadgeLabel
            textSize = 8f
            setTypeface(null, Typeface.BOLD_ITALIC)
            setTextColor(Color.parseColor(if (mcBadgeReady) "#0284C7" else "#C026D3"))
            background = SkewPillDrawable(
                fillColor = Color.parseColor(if (mcBadgeReady) "#F2E0F2FE" else "#F2FCE7F3"),
                strokeColor = Color.parseColor(if (mcBadgeReady) "#7DD3FC" else "#F9A8D4"),
                strokePx = dpF(1f),
                skewPx = dpF(4f)
            )
            setPadding(dpI(7), dpI(2), dpI(7), dpI(2))
            maxLines = 1
        }
        mcBadgeText = badge
        canvas.addView(badge, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply {
            marginEnd = (sliceW - topCardW + dpF(3f)).toInt()
            topMargin = 0
        })
        animatedCards.add(badge)

        val lockTopCard = buildFooterCard(
            iconKey = "campaign_locked_top",
            title = "Sắp tới",
            subtitle = "Đang khóa",
            heightPx = topRowH,
            footerRatio = 0.35f,
            locked = true,
            fallbackStart = "#475569",
            fallbackEnd = "#1E293B",
            titleSizeSp = 10.5f,
            subSizeSp = 7.8f,
            showDot = false
        ) { view -> onLockedClick(view) }
        placeSlanted(lockTopCard, topCardW + topGap, 0f, topCardW, topRowH)
        animatedCards.add(lockTopCard)

        val opsuCard = buildFooterCard(
            iconKey = "campaign_opsu",
            title = "opsu!",
            subtitle = "Rhythm Game",
            heightPx = topRowH,
            footerRatio = 0.35f,
            locked = false,
            fallbackStart = "#F472B6",
            fallbackEnd = "#7E22CE",
            titleSizeSp = 11.5f,
            subSizeSp = 8.2f,
            showDot = false
        ) {
            callbacks.onOpenOpsu()
        }
        placeSlanted(opsuCard, (topCardW + topGap) * 2f, 0f, topCardW, topRowH)
        animatedCards.add(opsuCard)

        // ── KHU VUC DUOI: 2 panel kinh xanh nhat ──
        val midGap = dpF(9f)
        val botY = topRowH + midGap
        val botH = gridH - botY
        val panelGap = dpF(7.5f)
        val leftPanelW = (sliceW - panelGap) * 0.32f
        val rightPanelW = sliceW - panelGap - leftPanelW

        val leftPanel = View(context).apply {
            background = SkewPanelDrawable(
                fillColor = Color.parseColor("#6BD8ECFC"),
                strokeColor = Color.parseColor("#99FFFFFF"),
                strokePx = dpF(1f),
                skewPx = botH * TAN_ANGLE,
                cornerPx = dpF(5.5f)
            )
        }
        placeSlanted(leftPanel, 0f, botY, leftPanelW, botH)

        val rightPanel = View(context).apply {
            background = SkewPanelDrawable(
                fillColor = Color.parseColor("#6BD8ECFC"),
                strokeColor = Color.parseColor("#99FFFFFF"),
                strokePx = dpF(1f),
                skewPx = botH * TAN_ANGLE,
                cornerPx = dpF(5.5f)
            )
        }
        placeSlanted(rightPanel, leftPanelW + panelGap, botY, rightPanelW, botH)

        val padX = dpF(5f)
        val padY = dpF(5.5f)
        val innerH = botH - padY * 2f

        // ── DUOI TRAI: 3 nut ngang mong (Bounty -> Co Tri Tue, 2 o con lai Khoa) ──
        val slimGap = dpF(5f)
        val slimH = (innerH - slimGap * 2f) / 3f
        val slimW = leftPanelW - padX * 2f

        val boardGameCard = buildSlimRowCard(
            iconKey = "campaign_boardgame",
            label = "Cờ Trí Tuệ",
            heightPx = slimH,
            locked = false,
            fallbackStart = "#0EA5E9",
            fallbackEnd = "#1E3A8A"
        ) {
            if (!callbacks.onOpenBoardGame()) {
                openIntellectualHub()
            }
        }
        placeSlanted(boardGameCard, padX, botY + padY, slimW, slimH)
        animatedCards.add(boardGameCard)

        val lockComm = buildSlimRowCard(
            iconKey = "campaign_locked_commissions",
            label = "Đang khóa",
            heightPx = slimH,
            locked = true,
            fallbackStart = "#64748B",
            fallbackEnd = "#334155"
        ) { view -> onLockedClick(view) }
        placeSlanted(lockComm, padX, botY + padY + slimH + slimGap, slimW, slimH)
        animatedCards.add(lockComm)

        val lockScrim = buildSlimRowCard(
            iconKey = "campaign_locked_scrimmage",
            label = "Đang khóa",
            heightPx = slimH,
            locked = true,
            fallbackStart = "#64748B",
            fallbackEnd = "#334155"
        ) { view -> onLockedClick(view) }
        placeSlanted(lockScrim, padX, botY + padY + (slimH + slimGap) * 2f, slimW, slimH)
        animatedCards.add(lockScrim)

        // ── DUOI PHAI: Hang 1 (3 the doc: Retro PS1 | Visual Novel | Indie 2D) ──
        val rightX0 = leftPanelW + panelGap + padX
        val rightInnerW = rightPanelW - padX * 2f
        val rGapY = dpF(5.5f)
        val r1H = (innerH - rGapY) * 0.60f
        val r2H = innerH - rGapY - r1H

        val r1GapX = dpF(4.5f)
        val r1CardW = (rightInnerW - r1GapX * 2f) / 3f

        val ps1Card = buildFooterCard(
            iconKey = "campaign_ps1",
            title = "Retro PS1",
            subtitle = null,
            heightPx = r1H,
            footerRatio = 0.27f,
            locked = false,
            fallbackStart = "#0284C7",
            fallbackEnd = "#172554",
            titleSizeSp = 9.2f,
            subSizeSp = 0f,
            showDot = true
        ) {
            callbacks.onOpenPs1()
        }
        placeSlanted(ps1Card, rightX0, botY + padY, r1CardW, r1H)
        animatedCards.add(ps1Card)

        val vnCard = buildFooterCard(
            iconKey = "campaign_vn",
            title = "Visual Novel",
            subtitle = null,
            heightPx = r1H,
            footerRatio = 0.27f,
            locked = false,
            fallbackStart = "#EC4899",
            fallbackEnd = "#4C1D95",
            titleSizeSp = 8.2f,
            subSizeSp = 0f,
            showDot = true
        ) {
            if (!callbacks.onOpenVn()) {
                openVnHub()
            }
        }
        placeSlanted(vnCard, rightX0 + r1CardW + r1GapX, botY + padY, r1CardW, r1H)
        animatedCards.add(vnCard)

        val indie2dCard = buildFooterCard(
            iconKey = "campaign_indie2d",
            title = "Indie 2D",
            subtitle = null,
            heightPx = r1H,
            footerRatio = 0.27f,
            locked = false,
            fallbackStart = "#10B981",
            fallbackEnd = "#064E3B",
            titleSizeSp = 8.8f,
            subSizeSp = 0f,
            showDot = true
        ) {
            openIndie2d()
        }
        placeSlanted(indie2dCard, rightX0 + (r1CardW + r1GapX) * 2f, botY + padY, r1CardW, r1H)
        animatedCards.add(indie2dCard)

        // ── DUOI PHAI: Hang 2 (2 the ngang: Khoa | Khoa) ──
        val r2GapX = dpF(5.5f)
        val r2CardW = (rightInnerW - r2GapX) / 2f
        val r2Y = botY + padY + r1H + rGapY

        val lockTactical = buildFooterCard(
            iconKey = "campaign_locked_tactical",
            title = "Đang khóa",
            subtitle = null,
            heightPx = r2H,
            footerRatio = 0.34f,
            locked = true,
            fallbackStart = "#64748B",
            fallbackEnd = "#1E293B",
            titleSizeSp = 8.8f,
            subSizeSp = 0f,
            showDot = false
        ) { view -> onLockedClick(view) }
        placeSlanted(lockTactical, rightX0, r2Y, r2CardW, r2H)
        animatedCards.add(lockTactical)

        val lockFinal = buildFooterCard(
            iconKey = "campaign_locked_final",
            title = "Đang khóa",
            subtitle = null,
            heightPx = r2H,
            footerRatio = 0.34f,
            locked = true,
            fallbackStart = "#64748B",
            fallbackEnd = "#1E293B",
            titleSizeSp = 8.8f,
            subSizeSp = 0f,
            showDot = false
        ) { view -> onLockedClick(view) }
        placeSlanted(lockFinal, rightX0 + r2CardW + r2GapX, r2Y, r2CardW, r2H)
        animatedCards.add(lockFinal)

        badge.bringToFront()
        return canvas
    }

    // ────────── CAC MAU THE ──────────
    private fun buildFooterCard(
        iconKey: String,
        title: String,
        subtitle: String?,
        heightPx: Float,
        footerRatio: Float,
        locked: Boolean,
        fallbackStart: String,
        fallbackEnd: String,
        titleSizeSp: Float,
        subSizeSp: Float,
        showDot: Boolean,
        onClick: (View) -> Unit
    ): FrameLayout {
        val sk = heightPx * TAN_ANGLE
        val bmp = loadCardBitmap(iconKey)
        val footerH = (heightPx * footerRatio).coerceAtLeast(dpF(18f))

        val wrap = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        val bg = SkewCampaignCardView(
            context = context,
            bitmap = bmp,
            fallbackStart = Color.parseColor(fallbackStart),
            fallbackEnd = Color.parseColor(fallbackEnd),
            skewPx = sk,
            cornerPx = dpF(4.5f),
            shadowPx = dpF(2.0f),
            mode = SkewCardMode.FOOTER_BOTTOM,
            footerRatio = footerRatio,
            locked = locked
        )
        wrap.addView(bg, matchParent())

        if (locked) {
            val upperH = (heightPx - footerH).coerceAtLeast(dpF(20f))
            val lockSize = if (heightPx < dpF(76f)) dpI(16) else dpI(21)
            val lockIcon = VectorIconView(context, VectorIcon.LOCK, Color.parseColor("#E6FFFFFF")).apply {
                translationX = footerH * TAN_ANGLE * 0.45f
            }
            wrap.addView(lockIcon, FrameLayout.LayoutParams(
                lockSize, lockSize, Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = ((upperH - lockSize) * 0.5f).toInt().coerceAtLeast(dpI(3))
            })
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (footerH * TAN_ANGLE * 0.55f + dpF(6f)).toInt(),
                0,
                (sk * 0.65f + dpF(4f)).toInt(),
                dpI(2)
            )
        }

        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = title
                textSize = titleSizeSp
                setTextColor(Color.parseColor(if (locked) "#CBD5E1" else "#16325C"))
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                includeFontPadding = false
                ellipsize = TextUtils.TruncateAt.END
            })
            if (showDot && !locked) {
                addView(View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#F59E0B"))
                    }
                    layoutParams = LinearLayout.LayoutParams(dpI(4), dpI(4)).apply {
                        marginStart = dpI(3)
                        bottomMargin = dpI(4)
                    }
                })
            }
        }
        textCol.addView(titleRow)

        if (!subtitle.isNullOrEmpty() && subSizeSp > 0f) {
            textCol.addView(TextView(context).apply {
                text = subtitle
                textSize = subSizeSp
                setTextColor(Color.parseColor(if (locked) "#94A3B8" else "#475569"))
                maxLines = 1
                includeFontPadding = false
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpI(1) }
            })
        }

        wrap.addView(textCol, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, footerH.toInt(), Gravity.BOTTOM
        ))

        attachPress(wrap, onAction = { onClick(wrap) })
        return wrap
    }

    private fun buildSlimRowCard(
        iconKey: String,
        label: String,
        heightPx: Float,
        locked: Boolean,
        fallbackStart: String,
        fallbackEnd: String,
        onClick: (View) -> Unit
    ): FrameLayout {
        val sk = heightPx * TAN_ANGLE
        val bmp = loadCardBitmap(iconKey)

        val wrap = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        val bg = SkewCampaignCardView(
            context = context,
            bitmap = bmp,
            fallbackStart = Color.parseColor(fallbackStart),
            fallbackEnd = Color.parseColor(fallbackEnd),
            skewPx = sk,
            cornerPx = dpF(4f),
            shadowPx = dpF(1.6f),
            mode = SkewCardMode.SIDE_GRADIENT_LEFT,
            footerRatio = 0f,
            locked = locked
        )
        wrap.addView(bg, matchParent())

        if (locked) {
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            col.addView(VectorIconView(context, VectorIcon.LOCK, Color.parseColor("#E6FFFFFF")),
                LinearLayout.LayoutParams(dpI(16), dpI(16)))
            col.addView(TextView(context).apply {
                text = label
                textSize = 7.8f
                setTextColor(Color.parseColor("#CBD5E1"))
                setTypeface(null, Typeface.BOLD)
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dpI(2) }
            })
            wrap.addView(col, matchParent())
        } else {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    (sk * 0.5f + dpF(7f)).toInt(),
                    0,
                    (sk * 0.5f + dpF(6f)).toInt(),
                    dpI(1)
                )
            }
            row.addView(TextView(context).apply {
                text = label
                textSize = 10f
                setTextColor(Color.parseColor("#16325C"))
                setTypeface(null, Typeface.BOLD)
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#F59E0B"))
                }
                layoutParams = LinearLayout.LayoutParams(dpI(4), dpI(4)).apply {
                    marginStart = dpI(3)
                    bottomMargin = dpI(4)
                }
            })
            row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            row.addView(TextView(context).apply {
                text = "›"
                textSize = 15f
                setTextColor(Color.parseColor("#475569"))
                includeFontPadding = false
            })
            wrap.addView(row, matchParent())
        }

        attachPress(wrap, onAction = { onClick(wrap) })
        return wrap
    }

    private fun openVnHub() {
        val intent = Intent().apply {
            setClassName(context, VN_LIBRARY_ACTIVITY_CLASS)
        }
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(
                context,
                "Không mở được Visual Novel (${it.javaClass.simpleName}) — kiểm tra khai báo VnLibraryActivity trong AndroidManifest.xml.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // ────────── INDIE 2D (MKXP-Z) ──────────
    private fun openIndie2d() {
        if (isClosing) return
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val gamesDir = File(baseDir, INDIE2D_FOLDER).apply { mkdirs() }
        val games = gamesDir.listFiles { file ->
            file.isDirectory && !file.name.equals("RTP", ignoreCase = true)
        }
            ?.sortedBy { it.name.lowercase(Locale.US) }
            .orEmpty()

        when (games.size) {
            0 -> Toast.makeText(
                context,
                "Chưa có game. Chép thư mục game vào: ${gamesDir.absolutePath}",
                Toast.LENGTH_LONG
            ).show()
            1 -> launchIndie2d(games[0], gamesDir)
            else -> AlertDialog.Builder(context)
                .setTitle("Indie 2D")
                .setItems(games.map { it.name }.toTypedArray()) { _, which ->
                    launchIndie2d(games[which], gamesDir)
                }
                .show()
        }
    }

    private fun launchIndie2d(gameDir: File, gamesDir: File) {
        runCatching {
            val rtpDir = File(gamesDir, "RTP")
            val intent = Intent(context, RgssMainActivity::class.java).apply {
                putExtra(RgssMainActivity.EXTRA_GAME_PATH, gameDir.absolutePath)
                putExtra(RgssMainActivity.EXTRA_GAME_TITLE, gameDir.name)
                putExtra(RgssMainActivity.EXTRA_GAME_ID, gameDir.name)
                if (rtpDir.isDirectory) {
                    putExtra(RgssMainActivity.EXTRA_RTP_DIR, rtpDir.absolutePath)
                }
            }
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(
                context,
                "Không mở được Indie 2D (${it.javaClass.simpleName})",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun onLockedClick(view: View) {
        view.animate().cancel()
        view.translationX = -dpF(4f)
        view.animate().translationX(dpF(4f)).setDuration(55L).withEndAction {
            view.animate().translationX(-dpF(3f)).setDuration(50L).withEndAction {
                view.animate().translationX(0f).setDuration(90L)
                    .setInterpolator(OvershootInterpolator(2f)).start()
            }.start()
        }.start()
        Toast.makeText(context, "Khu vực này đang bị khóa, sẽ cập nhật sau!", Toast.LENGTH_SHORT).show()
    }

    // ────────── HOAT ANH ──────────
    private fun playEnterAnim() {
        bgImageView?.let {
            if (it.visibility == View.VISIBLE) {
                it.animate().alpha(1f).setDuration(220L).start()
            }
        }
        scrimView?.animate()?.alpha(1f)?.setDuration(220L)?.start()

        topBarWrap?.apply {
            translationY = -dpF(44f)
            alpha = 0f
            animate().translationY(0f).alpha(1f)
                .setDuration(260L).setInterpolator(DecelerateInterpolator(2f)).start()
        }

        val pop = OvershootInterpolator(1.12f)
        animatedCards.forEachIndexed { idx, v ->
            v.alpha = 0f
            v.translationX = dpF(24f)
            v.translationY = dpF(8f)
            v.animate()
                .translationX(0f)
                .translationY(0f)
                .alpha(1f)
                .setStartDelay(45L + idx * 22L)
                .setDuration(260L)
                .setInterpolator(pop)
                .start()
        }
    }

    private fun attachPress(view: View, hopTarget: View? = null, onAction: () -> Unit) {
        val press = DecelerateInterpolator()
        val spring = OvershootInterpolator(2.4f)
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(0.94f).scaleY(0.92f)
                        .setDuration(70L).setInterpolator(press).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(210L).setInterpolator(spring).start()
                }
            }
            false
        }
        view.setOnClickListener {
            hopTarget?.let { target ->
                target.animate().cancel()
                target.translationY = -dpF(4f)
                target.animate().translationY(0f)
                    .setDuration(220L).setInterpolator(spring).start()
            }
            onAction()
        }
    }

    // ────────── DOC ANH TU ASSETS/LOPPY_ICONS ──────────
    private fun loadCardBitmap(baseName: String): Bitmap? {
        cardBitmapCache[baseName]?.let { if (!it.isRecycled) return it }
        return loadBitmap(baseName, MAX_CARD_DIM)?.also { cardBitmapCache[baseName] = it }
    }

    private fun loadBitmap(baseName: String, maxDim: Int): Bitmap? {
        for (ext in IMAGE_EXTS) {
            val bmp = loadBitmapByPath("$ICON_FOLDER/$baseName.$ext", maxDim)
            if (bmp != null) return bmp
        }
        return null
    }

    private fun loadBitmapByPath(path: String, maxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                sample *= 2
            }
            context.assets.open(path).use { inp ->
                BitmapFactory.decodeStream(
                    inp, null, BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun makeTopIcon(key: String, sizeDp: Int, fallbackHex: String): ImageView {
        val bmp = cardBitmapCache[key]?.takeIf { !it.isRecycled }
            ?: loadBitmap(key, MAX_ICON_DIM)?.also { cardBitmapCache[key] = it }
            ?: createMiniFallback(key, fallbackHex)
        return ImageView(context).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dpI(sizeDp), dpI(sizeDp))
        }
    }

    private fun createMiniFallback(key: String, accentHex: String): Bitmap {
        val s = 64
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val accent = Color.parseColor(accentHex)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        c.drawCircle(s * 0.5f, s * 0.5f, s * 0.42f, p)
        val sym = when (key) {
            "stat_time" -> "T"
            "stat_storage" -> "D"
            else -> "R"
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
        }
        c.drawText(sym, s * 0.5f, s * 0.5f - (tp.descent() + tp.ascent()) * 0.5f, tp)
        return bmp
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun dpF(v: Float): Float = v * density
    private fun dpI(v: Int): Int = (v * density + 0.5f).toInt()

    // ────────── CAC VIEW & DRAWABLE NGHIENG ──────────
    private enum class SkewCardMode {
        FOOTER_BOTTOM,
        SIDE_GRADIENT_LEFT
    }

    private class SkewCampaignCardView(
        context: Context,
        private val bitmap: Bitmap?,
        private val fallbackStart: Int,
        private val fallbackEnd: Int,
        private val skewPx: Float,
        cornerPx: Float,
        private val shadowPx: Float,
        private val mode: SkewCardMode,
        private val footerRatio: Float,
        private val locked: Boolean
    ) : View(context) {
        private val cornerEffect = CornerPathEffect(cornerPx)
        private val path = Path()
        private val shadowPath = Path()
        private val shaderMatrix = Matrix()

        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#2E0F172A")
            pathEffect = cornerEffect
        }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            isFilterBitmap = true
            pathEffect = cornerEffect
        }
        private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 0.9f
            color = Color.parseColor(if (locked) "#44FFFFFF" else "#DDE2E8F0")
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 1.15f
            color = Color.parseColor(if (locked) "#66FFFFFF" else "#E6FFFFFF")
            pathEffect = cornerEffect
        }

        private val bmpShader = bitmap?.takeIf { !it.isRecycled }?.let {
            BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }

        private var lastW = 0f
        private var lastH = 0f

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            val inset = strokePaint.strokeWidth * 0.6f
            val l = inset
            val t = inset
            val r = w - inset
            val bt = h - inset - shadowPx
            val sk = skewPx.coerceAtMost((r - l) * 0.45f)

            if (w != lastW || h != lastH) {
                lastW = w
                lastH = h

                path.reset()
                path.moveTo(l + sk, t)
                path.lineTo(r, t)
                path.lineTo(r - sk, bt)
                path.lineTo(l, bt)
                path.close()

                shadowPath.set(path)
                shadowPath.offset(0f, shadowPx)

                if (bmpShader != null && bitmap != null && !bitmap.isRecycled) {
                    val bw = bitmap.width.toFloat()
                    val bh = bitmap.height.toFloat()
                    val boxW = r - l
                    val boxH = bt - t
                    val scale = maxOf(boxW / bw, boxH / bh)
                    val dx = l + (boxW - bw * scale) * 0.5f
                    val dy = t + (boxH - bh * scale) * 0.5f
                    shaderMatrix.setScale(scale, scale)
                    shaderMatrix.postTranslate(dx, dy)
                    bmpShader.setLocalMatrix(shaderMatrix)
                    bgPaint.shader = bmpShader
                } else {
                    bgPaint.shader = LinearGradient(
                        l, t, r, bt,
                        fallbackStart, fallbackEnd,
                        Shader.TileMode.CLAMP
                    )
                }

                if (mode == SkewCardMode.SIDE_GRADIENT_LEFT && !locked) {
                    overlayPaint.shader = LinearGradient(
                        l, 0f, r, 0f,
                        intArrayOf(
                            Color.parseColor("#FAFCFEFF"),
                            Color.parseColor("#ECFCFEFF"),
                            Color.parseColor("#00FCFEFF")
                        ),
                        floatArrayOf(0f, 0.46f, 0.88f),
                        Shader.TileMode.CLAMP
                    )
                } else {
                    overlayPaint.shader = null
                }
            }

            canvas.drawPath(shadowPath, shadowPaint)
            canvas.drawPath(path, bgPaint)

            canvas.save()
            canvas.clipPath(path)

            when (mode) {
                SkewCardMode.FOOTER_BOTTOM -> {
                    val yCut = bt - (bt - t) * footerRatio
                    if (locked) {
                        overlayPaint.color = Color.parseColor("#991E293B")
                        canvas.drawRect(l, t, r, yCut, overlayPaint)
                        overlayPaint.color = Color.parseColor("#EB2B3A4F")
                        canvas.drawRect(l, yCut, r, bt, overlayPaint)
                    } else {
                        overlayPaint.color = Color.parseColor("#FAFBFDFF")
                        canvas.drawRect(l, yCut, r, bt, overlayPaint)
                    }
                    canvas.drawLine(l, yCut, r, yCut, dividerPaint)
                }
                SkewCardMode.SIDE_GRADIENT_LEFT -> {
                    if (locked) {
                        overlayPaint.shader = null
                        overlayPaint.color = Color.parseColor("#A31E293B")
                    }
                    canvas.drawRect(l, t, r, bt, overlayPaint)
                }
            }

            canvas.restore()
            canvas.drawPath(path, strokePaint)
        }
    }

    private class SkewPanelDrawable(
        fillColor: Int,
        strokeColor: Int,
        strokePx: Float,
        private val skewPx: Float,
        cornerPx: Float
    ) : Drawable() {
        private val corner = CornerPathEffect(cornerPx)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
            pathEffect = corner
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokePx
            pathEffect = corner
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = strokePaint.strokeWidth * 0.6f
            val l = b.left + inset
            val t = b.top + inset
            val r = b.right - inset
            val bt = b.bottom - inset
            val sk = skewPx.coerceAtMost((r - l) * 0.4f)

            path.reset()
            path.moveTo(l + sk, t)
            path.lineTo(r, t)
            path.lineTo(r - sk, bt)
            path.lineTo(l, bt)
            path.close()

            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, strokePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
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

    private class SkewPillDrawable(
        fillColor: Int,
        strokeColor: Int,
        strokePx: Float,
        private val skewPx: Float
    ) : Drawable() {
        private val corner = CornerPathEffect(strokePx * 3f)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
            pathEffect = corner
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokePx
            pathEffect = corner
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val inset = strokePaint.strokeWidth * 0.6f
            val l = b.left + inset
            val t = b.top + inset
            val r = b.right - inset
            val bt = b.bottom - inset
            val sk = skewPx.coerceAtMost((r - l) * 0.25f)

            path.reset()
            path.moveTo(l + sk, t)
            path.lineTo(r, t)
            path.lineTo(r - sk, bt)
            path.lineTo(l, bt)
            path.close()

            canvas.drawPath(path, fillPaint)
            canvas.drawPath(path, strokePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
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

    private class TopRibbonDrawable(
        fillColor: Int,
        borderColor: Int,
        private val shadowPx: Float
    ) : Drawable() {
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#240F172A")
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            strokeWidth = 2f
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val bt = b.bottom - shadowPx
            canvas.drawRect(b.left.toFloat(), bt, b.right.toFloat(), b.bottom.toFloat(), shadowPaint)
            canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), bt, fillPaint)
            canvas.drawLine(b.left.toFloat(), bt, b.right.toFloat(), bt, linePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            linePaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class SlashDividerView(context: Context) : View(context) {
        private val d = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6694A3B8")
            strokeWidth = d * 1.1f
            strokeCap = Paint.Cap.ROUND
        }

        init {
            layoutParams = LinearLayout.LayoutParams((d * 10f).toInt(), (d * 18f).toInt()).apply {
                marginStart = (d * 2f).toInt()
                marginEnd = (d * 2f).toInt()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawLine(w * 0.65f, h * 0.14f, w * 0.35f, h * 0.86f, paint)
        }
    }

    private enum class VectorIcon { BACK_ARROW, GEAR, HOME, LOCK }

    private class VectorIconView(
        context: Context,
        private val icon: VectorIcon,
        private val color: Int
    ) : View(context) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = this@VectorIconView.color
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = this@VectorIconView.color
        }
        private val rect = RectF()
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = minOf(width, height).toFloat()
            if (s <= 2f) return
            val cx = width * 0.5f
            val cy = height * 0.5f

            when (icon) {
                VectorIcon.BACK_ARROW -> {
                    stroke.strokeWidth = s * 0.11f
                    canvas.drawLine(cx - s * 0.28f, cy, cx + s * 0.32f, cy, stroke)
                    path.reset()
                    path.moveTo(cx - s * 0.04f, cy - s * 0.24f)
                    path.lineTo(cx - s * 0.30f, cy)
                    path.lineTo(cx - s * 0.04f, cy + s * 0.24f)
                    canvas.drawPath(path, stroke)
                }
                VectorIcon.GEAR -> {
                    fill.color = color
                    for (i in 0 until 8) {
                        canvas.save()
                        canvas.rotate(i * 45f, cx, cy)
                        rect.set(cx - s * 0.09f, cy - s * 0.44f, cx + s * 0.09f, cy - s * 0.26f)
                        canvas.drawRoundRect(rect, s * 0.03f, s * 0.03f, fill)
                        canvas.restore()
                    }
                    stroke.strokeWidth = s * 0.14f
                    canvas.drawCircle(cx, cy, s * 0.23f, stroke)
                }
                VectorIcon.HOME -> {
                    path.reset()
                    path.moveTo(cx, cy - s * 0.38f)
                    path.lineTo(cx + s * 0.40f, cy - s * 0.02f)
                    path.lineTo(cx + s * 0.29f, cy - s * 0.02f)
                    path.lineTo(cx + s * 0.29f, cy + s * 0.36f)
                    path.lineTo(cx + s * 0.09f, cy + s * 0.36f)
                    path.lineTo(cx + s * 0.09f, cy + s * 0.12f)
                    path.lineTo(cx - s * 0.09f, cy + s * 0.12f)
                    path.lineTo(cx - s * 0.09f, cy + s * 0.36f)
                    path.lineTo(cx - s * 0.29f, cy + s * 0.36f)
                    path.lineTo(cx - s * 0.29f, cy - s * 0.02f)
                    path.lineTo(cx - s * 0.40f, cy - s * 0.02f)
                    path.close()
                    canvas.drawPath(path, fill)
                }
                VectorIcon.LOCK -> {
                    stroke.strokeWidth = s * 0.11f
                    rect.set(cx - s * 0.19f, cy - s * 0.38f, cx + s * 0.19f, cy + s * 0.02f)
                    canvas.drawArc(rect, 180f, 180f, false, stroke)
                    rect.set(cx - s * 0.29f, cy - s * 0.10f, cx + s * 0.29f, cy + s * 0.38f)
                    canvas.drawRoundRect(rect, s * 0.09f, s * 0.09f, fill)
                    fill.color = Color.parseColor("#CC1E293B")
                    canvas.drawCircle(cx, cy + s * 0.11f, s * 0.065f, fill)
                    canvas.drawRect(cx - s * 0.03f, cy + s * 0.13f, cx + s * 0.03f, cy + s * 0.26f, fill)
                    fill.color = color
                }
            }
        }
    }
}

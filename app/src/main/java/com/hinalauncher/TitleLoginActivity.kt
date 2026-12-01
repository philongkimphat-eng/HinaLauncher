package com.hinalauncher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream

class TitleLoginActivity : AppCompatActivity(), TextureView.SurfaceTextureListener {

    companion object {
        private var introPlayedThisLaunch = false
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var videoSurface: Surface? = null
    private var startPulseAnim: ObjectAnimator? = null
    private var videoW = 0
    private var videoH = 0
    private var isMuted = false
    private var isTransitioning = false
    private var introFinished = false

    private lateinit var rootFrame: FrameLayout
    private lateinit var videoView: TextureView
    private lateinit var topBar: LinearLayout
    private lateinit var brandBadge: LinearLayout
    private lateinit var startBarContainer: FrameLayout
    private lateinit var startText: TextView
    private lateinit var accountLabel: TextView
    private lateinit var accountDot: View
    private lateinit var audioBtn: TextView
    private lateinit var rippleOverlay: BaTapRippleView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        enableImmersiveMode()

        isMuted = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
            .getBoolean("title_video_muted", false)

        rootFrame = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#CFE8FA"),
                    Color.parseColor("#EDF6FD"),
                    Color.parseColor("#CBE4F9")
                )
            )
        }

        // 1. Video nen chay lap toan man hinh
        videoView = TextureView(this).apply {
            surfaceTextureListener = this@TitleLoginActivity
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(videoView)

        // Lop gradient nhe tren/duoi de thanh START va nut goc tren luon doc ro
        rootFrame.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#260F2942"),
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    Color.parseColor("#330F2942")
                )
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        })

        // 2. Cham bat ky dau de vao giao dien chinh (kieu Blue Archive)
        val tapAnywhereLayer = View(this).apply {
            setOnTouchListener { _, ev ->
                if (ev.action == MotionEvent.ACTION_UP && introFinished && !isTransitioning) {
                    rippleOverlay.spawnRipple(ev.x, ev.y)
                    launchMainWithAnim()
                    true
                } else {
                    ev.action == MotionEvent.ACTION_DOWN
                }
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(tapAnywhereLayer)

        // 3. Nhan gon gang goc tren trai
        brandBadge = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg("#D9FFFFFF", "#99BAE6FD")
            setPadding(px(12), px(5), px(12), px(5))
            alpha = 0f
            translationY = -px(18).toFloat()

            addView(View(this@TitleLoginActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#0284C7"))
                }
                layoutParams = LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(7) }
            })
            addView(TextView(this@TitleLoginActivity).apply {
                text = "HINA LAUNCHER"
                textSize = 11.5f
                letterSpacing = 0.08f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#1E3A5F"))
            })
        }
        rootFrame.addView(
            brandBadge,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(px(16), px(14), 0, 0) }
        )

        // 4. Cum nut Account / Ket sat / Am thanh / Cai dat o goc tren phai
        topBar = buildTopRightControls().apply {
            alpha = 0f
            translationY = -px(18).toFloat()
        }
        rootFrame.addView(
            topBar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(0, px(14), px(16), 0) }
        )

        // 5. Thanh trang mo ngang co chu START o duoi man hinh
        startBarContainer = buildStartStrip().apply {
            alpha = 0f
            translationY = px(24).toFloat()
        }
        rootFrame.addView(
            startBarContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            ).apply { bottomMargin = px(28) }
        )

        // 6. Hieu ung vong sang khi cham man hinh
        rippleOverlay = BaTapRippleView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(rippleOverlay)

        // 7. Giu nguyen ban goc man hinh intro Miyan YHina (chay 1 lan luc mo app)
        if (!introPlayedThisLaunch) {
            introPlayedThisLaunch = true
            introFinished = false
            attachMiyanIntroOverlay()
        } else {
            introFinished = true
            rootFrame.post { revealTitleHud() }
        }

        setContentView(rootFrame)
        refreshAccountChip()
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
            setPadding(px(24), px(8), px(24), px(8))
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
            layoutParams = LinearLayout.LayoutParams(px(230), px(2)).apply {
                topMargin = px(4)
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
            if (isFinishing || isDestroyed) return@postDelayed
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
            if (isFinishing || isDestroyed) return@postDelayed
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
                .setDuration(950L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    rootFrame.removeView(introOverlay)
                    introFinished = true
                    applyVideoAudioState()
                }
                .start()
        }, 3050L)

        uiHandler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            introFinished = true
            applyVideoAudioState()
            revealTitleHud()
        }, 3450L)
    }

    private fun buildTopRightControls(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val accountPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg("#E6FFFFFF", "#997DD3FC")
            elevation = px(3).toFloat()
            setPadding(px(11), px(6), px(12), px(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, px(34)
            ).apply { marginEnd = px(8) }
            setOnClickListener {
                HinaBackupUi.showAccountDialog(
                    activity = this@TitleLoginActivity,
                    onSessionChanged = { refreshAccountChip() },
                    onDismissRestore = { enableImmersiveMode() }
                )
            }
            HinaAnim.attachPressBounce(this)
        }
        accountDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(6) }
        }
        accountLabel = TextView(this).apply {
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1E3A5F"))
        }
        accountPill.addView(accountDot)
        accountPill.addView(accountLabel)
        row.addView(accountPill)

        row.addView(makeTopIconPill("☁") {
            HinaBackupUi.showVaultDialog(
                activity = this,
                onRestored = { refreshAccountChip() },
                onDismissRestore = { enableImmersiveMode() }
            )
        })

        audioBtn = makeTopIconPill(if (isMuted) "🔇" else "🔊") {
            isMuted = !isMuted
            getSharedPreferences("hina_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("title_video_muted", isMuted)
                .apply()
            audioBtn.text = if (isMuted) "🔇" else "🔊"
            applyVideoAudioState()
        }
        row.addView(audioBtn)

        row.addView(makeTopIconPill("⚙") {
            showQuickSettingsDialog()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        })

        return row
    }

    private fun makeTopIconPill(symbol: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = symbol
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#1E3A5F"))
            background = pillBg("#E6FFFFFF", "#997DD3FC")
            elevation = px(3).toFloat()
            layoutParams = LinearLayout.LayoutParams(px(36), px(34)).apply { marginEnd = px(8) }
            setOnClickListener { onClick() }
            HinaAnim.attachPressBounce(this, 0.88f)
        }
    }

    private fun buildStartStrip(): FrameLayout {
        val wrap = FrameLayout(this)

        val frostedBand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.parseColor("#00FFFFFF"),
                    Color.parseColor("#D9FFFFFF"),
                    Color.parseColor("#EBF8FCFF"),
                    Color.parseColor("#D9FFFFFF"),
                    Color.parseColor("#00FFFFFF")
                )
            )
            setPadding(px(24), px(10), px(24), px(10))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val topLine = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#8038BDF8"), Color.TRANSPARENT)
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(1).coerceAtLeast(1), Gravity.TOP
            )
        }
        val bottomLine = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#8038BDF8"), Color.TRANSPARENT)
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(1).coerceAtLeast(1), Gravity.BOTTOM
            )
        }

        startText = TextView(this).apply {
            text = "TOUCH TO START"
            textSize = 16.5f
            letterSpacing = 0.22f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1E3A5F"))
        }

        val subText = TextView(this).apply {
            text = "Chạm bất kỳ đâu để vào sảnh chính"
            textSize = 10.5f
            letterSpacing = 0.05f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0284C7"))
            setPadding(0, px(2), 0, 0)
        }

        frostedBand.addView(startText)
        frostedBand.addView(subText)
        wrap.addView(frostedBand)
        wrap.addView(topLine)
        wrap.addView(bottomLine)
        return wrap
    }

    private fun revealTitleHud() {
        brandBadge.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(420L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        topBar.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(80L)
            .setDuration(450L)
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()

        startBarContainer.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(160L)
            .setDuration(480L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        startPulseAnim?.cancel()
        startPulseAnim = ObjectAnimator.ofFloat(startText, View.ALPHA, 1f, 0.42f).apply {
            duration = 1150L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun launchMainWithAnim() {
        isTransitioning = true
        startBarContainer.animate()
            .scaleX(1.04f)
            .scaleY(1.04f)
            .alpha(0.35f)
            .setDuration(190L)
            .start()

        uiHandler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            val intent = Intent(this, MainActivity::class.java)
            startActivity(intent)
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }, 210L)
    }

    private fun refreshAccountChip() {
        val session = HinaBackupVault.getSession(this)
        val localPlayer = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
            .getString("player", "Steve") ?: "Steve"
        accountLabel.text = session?.username ?: localPlayer
        accountDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(if (session != null) "#22C55E" else "#38BDF8"))
        }
    }

    private fun showQuickSettingsDialog() {
        val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)
        var ramProg = prefs.getInt("ram_progress", 1).coerceIn(0, 7)
        var currentRam = (ramProg + 1) * 512
        var currentRenderer = prefs.getString("renderer_mode", "auto") ?: "auto"
        val currentPlayer = prefs.getString("player", "Steve") ?: "Steve"

        val d = resources.displayMetrics.density
        val topRadii = floatArrayOf(13f * d, 13f * d, 13f * d, 13f * d, 0f, 0f, 0f, 0f)
        lateinit var dialog: AlertDialog

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FAFCFF", 14f, "#7DD3FC", 1.6f)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2B3E5C"))
                cornerRadii = topRadii
            }
            setPadding(px(12), px(7), px(10), px(7))
            addView(TextView(this@TitleLoginActivity).apply {
                text = "CÀI ĐẶT NHANH"
                textSize = 12.5f
                letterSpacing = 0.06f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@TitleLoginActivity).apply {
                text = "✕"
                textSize = 12f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = cardBg("#EF4444", 7f, "#FCA5A5", 1f)
                layoutParams = LinearLayout.LayoutParams(px(28), px(24))
                setOnClickListener { dialog.dismiss() }
                HinaAnim.attachPressBounce(this)
            })
        }
        root.addView(header)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(14))
        }

        body.addView(TextView(this).apply {
            text = "Tên nhân vật Minecraft (Offline)"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, 0, 0, px(4))
        })
        val nameInput = EditText(this).apply {
            setText(currentPlayer)
            textSize = 13f
            setTextColor(Color.parseColor("#0F172A"))
            background = cardBg("#FFFFFF", 9f, "#93C5FD", 1.2f)
            setPadding(px(10), px(7), px(10), px(7))
            isSingleLine = true
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        body.addView(nameInput)

        val ramLabel = TextView(this).apply {
            text = "RAM cấp cho game: $currentRam MB"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
        }
        body.addView(ramLabel)

        val ramBar = SeekBar(this).apply {
            max = 7
            progress = ramProg
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    ramProg = p.coerceIn(0, 7)
                    currentRam = (ramProg + 1) * 512
                    ramLabel.text = "RAM cấp cho game: $currentRam MB"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        body.addView(ramBar)

        body.addView(TextView(this).apply {
            text = "Bộ dựng hình đồ họa (Renderer)"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, 0, 0, px(5))
        })

        val rendRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(12) }
        }
        val modes = listOf("auto" to "Tự động", "gl4es" to "GL4ES", "mobileglues" to "MobileGlues")
        val modeBtns = mutableListOf<Pair<String, Button>>()
        fun paintModes() {
            for ((code, btn) in modeBtns) {
                val active = code == currentRenderer
                btn.background = cardBg(
                    if (active) "#2B3E5C" else "#FFFFFF",
                    8f,
                    if (active) "#38BDF8" else "#CBD5E1",
                    1.2f
                )
                btn.setTextColor(Color.parseColor(if (active) "#FDE047" else "#334155"))
            }
        }
        for ((idx, pair) in modes.withIndex()) {
            val btn = Button(this).apply {
                text = pair.second
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                backgroundTintList = null
                minWidth = 0
                minimumWidth = 0
                layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply {
                    if (idx < modes.lastIndex) marginEnd = px(6)
                }
                setOnClickListener {
                    currentRenderer = pair.first
                    paintModes()
                }
                HinaAnim.attachPressBounce(this)
            }
            modeBtns.add(pair.first to btn)
            rendRow.addView(btn)
        }
        paintModes()
        body.addView(rendRow)

        val saveBtn = Button(this).apply {
            text = "Lưu cài đặt"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0F2942"))
            background = cardBg("#5CD2FA", 9f, "#0284C7", 1.2f)
            backgroundTintList = null
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(38))
            setOnClickListener {
                val cleanName = nameInput.text.toString().trim().ifEmpty { "Steve" }
                prefs.edit()
                    .putString("player", cleanName)
                    .putInt("ram_progress", ramProg)
                    .putString("renderer_mode", currentRenderer)
                    .apply()
                refreshAccountChip()
                Toast.makeText(this@TitleLoginActivity, "Đã lưu cài đặt!", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
            HinaAnim.attachPressBounce(this)
        }
        body.addView(saveBtn)

        root.addView(body)
        dialog = AlertDialog.Builder(this).setView(root).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { enableImmersiveMode() }
            show()
        }
    }

    // =========================================================================
    // VIDEO BACKGROUND PLAYER (CENTER-CROP, FIX RELEASE SURFACE TRUOC KHI GAN)
    // =========================================================================
    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        startTitleVideo(surface, width, height)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        updateVideoTransform(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        releaseVideoPlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}

    private fun applyVideoAudioState() {
        val vol = if (!introFinished || isMuted) 0f else 1f
        try { mediaPlayer?.setVolume(vol, vol) } catch (_: Exception) {}
    }

    private fun startTitleVideo(surfaceTexture: SurfaceTexture, viewW: Int, viewH: Int) {
        val assetPath = findTitleVideoAsset() ?: return
        releaseVideoPlayer()
        try {
            val surf = Surface(surfaceTexture)
            videoSurface = surf

            val mp = MediaPlayer()
            var bound = false
            try {
                assets.openFd(assetPath).use { afd ->
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    bound = true
                }
            } catch (_: Exception) {}

            if (!bound) {
                val verStamp = try {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(packageName, 0).lastUpdateTime
                } catch (_: Exception) {
                    0L
                }
                val cached = File(cacheDir, "hina_title_bg_${verStamp}_${assetPath.substringAfterLast('/')}")
                if (!cached.exists() || cached.length() == 0L) {
                    cacheDir.listFiles { f -> f.name.startsWith("hina_title_bg_") }?.forEach { it.delete() }
                    assets.open(assetPath).use { inp ->
                        FileOutputStream(cached).use { fos -> inp.copyTo(fos) }
                    }
                }
                mp.setDataSource(cached.absolutePath)
            }

            mp.setSurface(surf)
            mp.isLooping = true
            val vol = if (!introFinished || isMuted) 0f else 1f
            mp.setVolume(vol, vol)
            mp.setOnVideoSizeChangedListener { _, vw, vh ->
                videoW = vw
                videoH = vh
                updateVideoTransform(videoView.width.coerceAtLeast(viewW), videoView.height.coerceAtLeast(viewH))
            }
            mp.setOnPreparedListener { player ->
                videoW = player.videoWidth
                videoH = player.videoHeight
                player.isLooping = true
                updateVideoTransform(videoView.width.coerceAtLeast(viewW), videoView.height.coerceAtLeast(viewH))
                applyVideoAudioState()
                player.start()
            }
            mp.setOnErrorListener { _, what, extra ->
                HinaLogger.log("TITLE", "Lỗi phát video nền ($assetPath): what=$what extra=$extra")
                runOnUiThread {
                    Toast.makeText(
                        this@TitleLoginActivity,
                        "Không phát được video chờ ($what/$extra) — hãy thử chuyển sang MP4 H.264",
                        Toast.LENGTH_LONG
                    ).show()
                }
                true
            }
            mp.prepareAsync()
            mediaPlayer = mp
        } catch (e: Exception) {
            HinaLogger.log("TITLE", "Lỗi mở video chờ: ${e.message}")
            releaseVideoPlayer()
        }
    }

    private fun findTitleVideoAsset(): String? {
        val list = try { assets.list("title_screen") } catch (_: Exception) { null } ?: return null
        val hit = list.firstOrNull { n ->
            val low = n.lowercase()
            low.endsWith(".mp4") || low.endsWith(".webm")
        } ?: return null
        return "title_screen/$hit"
    }

    private fun updateVideoTransform(viewW: Int, viewH: Int) {
        if (videoW <= 0 || videoH <= 0 || viewW <= 0 || viewH <= 0) return
        val viewRatio = viewW.toFloat() / viewH.toFloat()
        val videoRatio = videoW.toFloat() / videoH.toFloat()
        var scaleX = 1f
        var scaleY = 1f
        if (videoRatio > viewRatio) {
            scaleX = videoRatio / viewRatio
        } else {
            scaleY = viewRatio / videoRatio
        }
        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, viewW / 2f, viewH / 2f)
        videoView.setTransform(matrix)
    }

    private fun releaseVideoPlayer() {
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            try { mp.stop() } catch (_: Exception) {}
            try { mp.release() } catch (_: Exception) {}
        }
        val surf = videoSurface
        videoSurface = null
        if (surf != null) {
            try { surf.release() } catch (_: Exception) {}
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        enableImmersiveMode()
        HinaBackupUi.handleActivityResult(this, requestCode, resultCode, data)
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
        isTransitioning = false
        if (introFinished) {
            startBarContainer.scaleX = 1f
            startBarContainer.scaleY = 1f
            startBarContainer.alpha = 1f
        }
        refreshAccountChip()
        applyVideoAudioState()
        try {
            if (mediaPlayer != null && mediaPlayer?.isPlaying == false) {
                mediaPlayer?.start()
            } else if (mediaPlayer == null && videoView.isAvailable && videoView.surfaceTexture != null) {
                startTitleVideo(videoView.surfaceTexture!!, videoView.width, videoView.height)
            }
        } catch (_: Exception) {}
    }

    override fun onPause() {
        try {
            if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
        } catch (_: Exception) {}
        super.onPause()
    }

    override fun onDestroy() {
        startPulseAnim?.cancel()
        uiHandler.removeCallbacksAndMessages(null)
        releaseVideoPlayer()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    private fun pillBg(fillHex: String, strokeHex: String) = GradientDrawable().apply {
        val d = resources.displayMetrics.density
        setColor(Color.parseColor(fillHex))
        cornerRadius = 18f * d
        setStroke((1.1f * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
    }

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            val d = resources.displayMetrics.density
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }

    private fun px(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private class BaTapRippleView(ctx: Context) : View(ctx) {
        private data class Ripple(val x: Float, val y: Float, var progress: Float)

        private val ripples = mutableListOf<Ripple>()
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#38BDF8")
        }
        private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
        }

        fun spawnRipple(x: Float, y: Float) {
            val r = Ripple(x, y, 0f)
            ripples.add(r)
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 460L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    r.progress = anim.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        ripples.remove(r)
                        invalidate()
                    }
                })
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            for (r in ripples) {
                val p = r.progress
                val alpha = ((1f - p) * 235f).toInt().coerceIn(0, 255)
                ringPaint.alpha = alpha
                ringPaint.strokeWidth = (3.5f - 2.2f * p).coerceAtLeast(1f) * d
                canvas.drawCircle(r.x, r.y, (14f + 56f * p) * d, ringPaint)

                innerPaint.alpha = alpha
                innerPaint.strokeWidth = 2f * d
                canvas.drawCircle(r.x, r.y, (6f + 32f * p) * d, innerPaint)
            }
        }
    }
}

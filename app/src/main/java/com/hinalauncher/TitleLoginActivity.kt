package com.hinalauncher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

class TitleLoginActivity : AppCompatActivity(), TextureView.SurfaceTextureListener {

    companion object {
        private var introPlayedThisLaunch = false
        private const val BUTTON_REST_ALPHA = 0.48f
        private const val START_PULSE_MAX_ALPHA = 0.72f
        private const val START_PULSE_MIN_ALPHA = 0.26f
        private const val ENTER_TRANSITION_MS = 3000L
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var videoSurface: Surface? = null
    private var videoPrepared = false

    private var bgmPlayer: MediaPlayer? = null
    private var bgmPrepared = false
    private var hasDedicatedBgm = false
    private var currentAudioGain = 0f
    private var audioFadeAnim: ValueAnimator? = null
    private var startPulseAnim: ObjectAnimator? = null
    private var pendingEnterRunnable: Runnable? = null

    private var videoW = 0
    private var videoH = 0
    private var isMuted = false
    private var isTransitioning = false
    private var introFinished = false
    private var isActivityResumed = false

    private lateinit var rootFrame: FrameLayout
    private lateinit var videoView: TextureView
    private lateinit var topRightGroup: LinearLayout
    private lateinit var brandLogoText: TextView
    private lateinit var startBarContainer: FrameLayout
    private lateinit var startText: TextView
    private lateinit var footerCopyView: OutlinedCreditView
    private lateinit var accountLabel: TextView
    private lateinit var accountDot: View
    private lateinit var audioIconView: ImageView
    private lateinit var transitionBlackOverlay: View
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
        hasDedicatedBgm = findTitleMusicAsset() != null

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

        // Lop phu rat mong giup chu goc tren va duoi ro tren moi khung hinh sang/toi
        rootFrame.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#1A0F2942"),
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    Color.parseColor("#240F2942")
                )
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        })

        // 2. Cham bat ky dau de vao giao dien chinh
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

        // 3. Logo chu thanh manh goc tren trai kieu Blue Archive
        brandLogoText = buildBrandTitle().apply {
            alpha = 0f
            translationY = -px(12).toFloat()
        }
        rootFrame.addView(
            brandLogoText,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(px(16), px(10), 0, 0) }
        )

        // 4. Cum nut sieu gon mo ~48% goc tren phai + dong thong tin phien ban
        topRightGroup = buildTopRightControls().apply {
            alpha = 0f
            translationY = -px(12).toFloat()
        }
        rootFrame.addView(
            topRightGroup,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(0, px(10), px(16), 0) }
        )

        // Tu dong ne camera not ruoi / tai tho tren man hinh ngang
        rootFrame.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val cutout = insets.displayCutout
                val safeL = cutout?.safeInsetLeft ?: 0
                val safeR = cutout?.safeInsetRight ?: 0
                val safeT = cutout?.safeInsetTop ?: 0
                (brandLogoText.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                    lp.setMargins(px(16) + safeL, px(10) + safeT, 0, 0)
                    brandLogoText.layoutParams = lp
                }
                (topRightGroup.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                    lp.setMargins(0, px(10) + safeT, px(16) + safeR, 0)
                    topRightGroup.layoutParams = lp
                }
            }
            insets
        }

        // 5. Thanh TOUCH TO START nho gon o giua day man hinh
        val stripWidth = (resources.displayMetrics.widthPixels * 0.48f).toInt()
            .coerceIn(px(230), px(360))
        startBarContainer = buildStartStrip().apply {
            alpha = 0f
            translationY = px(14).toFloat()
        }
        rootFrame.addView(
            startBarContainer,
            FrameLayout.LayoutParams(
                stripWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = px(22) }
        )

        // 6. Dong chu den vien trang nho giong goc duoi Blue Archive
        footerCopyView = OutlinedCreditView(
            ctx = this,
            label = "made by Miyan Hina - Aka Nguyen Nhat Cuong",
            textSp = 9f
        ).apply {
            alpha = 0f
        }
        rootFrame.addView(
            footerCopyView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = px(4) }
        )

        // 7. Lop phu den chuyen canh 3 giay khi bam vao sanh chinh
        transitionBlackOverlay = View(this).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(transitionBlackOverlay)

        // 8. Hieu ung vong sang khi cham man hinh
        rippleOverlay = BaTapRippleView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(rippleOverlay)

        // 9. Khoi tao nhac nen rieng cho man hinh cho (neu co trong assets/title_screen/)
        initTitleMusic()

        // 10. Giu nguyen intro Miyan YHina (chay 1 lan khi mo app)
        if (!introPlayedThisLaunch) {
            introPlayedThisLaunch = true
            introFinished = false
            attachMiyanIntroOverlay()
        } else {
            introFinished = true
            rootFrame.post {
                revealTitleHud()
                fadeAudioTo(1f, 750L)
            }
        }

        setContentView(rootFrame)
        refreshAccountChip()
    }

    private fun buildBrandTitle(): TextView {
        val text = SpannableString("Hina Launcher")
        text.setSpan(ForegroundColorSpan(Color.parseColor("#38BDF8")), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(ForegroundColorSpan(Color.WHITE), 5, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return TextView(this).apply {
            this.text = text
            textSize = 18.5f
            letterSpacing = 0.03f
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            setShadowLayer(6f, 0f, 1.5f, Color.parseColor("#B30F2942"))
        }
    }

    private fun buildTopRightControls(): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val accountChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = slimChipBg("#E6FFFFFF", "#99BAE6FD")
            alpha = BUTTON_REST_ALPHA
            setPadding(px(8), 0, px(9), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, px(24)
            ).apply { marginEnd = px(5) }
            setOnClickListener {
                if (isTransitioning) return@setOnClickListener
                HinaBackupUi.showAccountDialog(
                    activity = this@TitleLoginActivity,
                    onSessionChanged = { refreshAccountChip() },
                    onDismissRestore = { enableImmersiveMode() }
                )
            }
            HinaAnim.attachPressBounce(this, 0.92f)
        }
        accountDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(px(6), px(6)).apply { marginEnd = px(5) }
        }
        accountLabel = TextView(this).apply {
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1E3A5F"))
            maxLines = 1
        }
        accountChip.addView(accountDot)
        accountChip.addView(accountLabel)
        btnRow.addView(accountChip)

        btnRow.addView(makeCompactIconBtn(drawCloudIcon()) {
            if (isTransitioning) return@makeCompactIconBtn
            HinaBackupUi.showVaultDialog(
                activity = this,
                onRestored = { refreshAccountChip() },
                onDismissRestore = { enableImmersiveMode() }
            )
        })

        val audioBtnWrap = makeCompactIconBtn(drawAudioIcon(isMuted)) {
            if (isTransitioning) return@makeCompactIconBtn
            isMuted = !isMuted
            getSharedPreferences("hina_prefs", Context.MODE_PRIVATE).edit()
                .putBoolean("title_video_muted", isMuted)
                .apply()
            audioIconView.setImageBitmap(drawAudioIcon(isMuted))
            applyAudioVolume()
        }
        audioIconView = audioBtnWrap.getChildAt(0) as ImageView
        btnRow.addView(audioBtnWrap)

        btnRow.addView(makeCompactIconBtn(drawGearIcon()) {
            if (isTransitioning) return@makeCompactIconBtn
            showQuickSettingsDialog()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        })

        col.addView(btnRow)

        val verName = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "0.6.0"
        } catch (_: Exception) {
            "0.6.0"
        }
        col.addView(TextView(this).apply {
            text = "Ver : $verName"
            textSize = 8.5f
            gravity = Gravity.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#CCFFFFFF"))
            setShadowLayer(4f, 0f, 1f, Color.parseColor("#B30F172A"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = px(3) }
        })

        return col
    }

    private fun makeCompactIconBtn(iconBmp: Bitmap, onClick: () -> Unit): FrameLayout {
        val box = FrameLayout(this).apply {
            background = slimChipBg("#E6FFFFFF", "#99BAE6FD")
            alpha = BUTTON_REST_ALPHA
            layoutParams = LinearLayout.LayoutParams(px(26), px(24)).apply { marginEnd = px(5) }
            setOnClickListener { onClick() }
            HinaAnim.attachPressBounce(this, 0.88f)
        }
        val iv = ImageView(this).apply {
            setImageBitmap(iconBmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(px(14), px(14), Gravity.CENTER)
        }
        box.addView(iv)
        return box
    }

    private fun buildStartStrip(): FrameLayout {
        val wrap = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.parseColor("#00FFFFFF"),
                    Color.parseColor("#99FFFFFF"),
                    Color.parseColor("#C4FFFFFF"),
                    Color.parseColor("#99FFFFFF"),
                    Color.parseColor("#00FFFFFF")
                )
            )
            setPadding(px(18), px(4), px(18), px(4))
        }

        startText = TextView(this).apply {
            text = "TOUCH TO START"
            textSize = 11.5f
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#2E578C"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        wrap.addView(startText)
        return wrap
    }

    private fun startSlowStartBarPulse() {
        startPulseAnim?.cancel()
        startPulseAnim = ObjectAnimator.ofFloat(
            startBarContainer,
            View.ALPHA,
            START_PULSE_MAX_ALPHA,
            START_PULSE_MIN_ALPHA
        ).apply {
            duration = 2100L
            interpolator = AccelerateDecelerateInterpolator()
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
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
                }
                .start()
        }, 3050L)

        uiHandler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            introFinished = true
            revealTitleHud()
            fadeAudioTo(1f, 900L)
        }, 3450L)
    }

    private fun revealTitleHud() {
        brandLogoText.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(380L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        topRightGroup.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(70L)
            .setDuration(420L)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()

        startPulseAnim?.cancel()
        startBarContainer.animate()
            .alpha(START_PULSE_MAX_ALPHA)
            .translationY(0f)
            .setStartDelay(140L)
            .setDuration(550L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (!isFinishing && !isDestroyed && !isTransitioning) {
                    startSlowStartBarPulse()
                }
            }
            .start()

        footerCopyView.animate()
            .alpha(1f)
            .setStartDelay(200L)
            .setDuration(420L)
            .start()
    }

    // Chuyen canh 3 giay: man hinh toi dan sang den + nhac nho dan ve 0 roi vao sanh chinh
    private fun launchMainWithAnim() {
        isTransitioning = true
        startPulseAnim?.cancel()

        startBarContainer.animate()
            .scaleX(1.05f)
            .scaleY(1.05f)
            .alpha(0f)
            .setDuration(350L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        transitionBlackOverlay.animate().cancel()
        transitionBlackOverlay.visibility = View.VISIBLE
        transitionBlackOverlay.alpha = 0f
        transitionBlackOverlay.animate()
            .alpha(1f)
            .setDuration(2400L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()

        fadeAudioTo(0f, 2750L)

        pendingEnterRunnable?.let { uiHandler.removeCallbacks(it) }
        val enterTask = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            try {
                if (bgmPrepared && bgmPlayer?.isPlaying == true) bgmPlayer?.pause()
                if (videoPrepared && mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
            } catch (_: Exception) {}

            val intent = Intent(this, MainActivity::class.java)
            startActivity(intent)
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
        pendingEnterRunnable = enterTask
        uiHandler.postDelayed(enterTask, ENTER_TRANSITION_MS)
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
    // NHAC NEN MAN HINH CHO (assets/title_screen/*.mp3|.ogg|.wav|.m4a)
    // =========================================================================
    private fun findTitleMusicAsset(): String? {
        val folders = arrayOf("title_screen", "title_music")
        for (folder in folders) {
            val list = try { assets.list(folder) } catch (_: Exception) { null } ?: continue
            val hit = list.sorted().firstOrNull { n ->
                val low = n.lowercase()
                low.endsWith(".mp3") || low.endsWith(".ogg") || low.endsWith(".wav") ||
                    low.endsWith(".m4a") || low.endsWith(".aac") || low.endsWith(".flac")
            }
            if (hit != null) return "$folder/$hit"
        }
        return null
    }

    private fun initTitleMusic() {
        val assetPath = findTitleMusicAsset() ?: return
        releaseBgmPlayer()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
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
                val ext = assetPath.substringAfterLast('.', "mp3").lowercase()
                val cached = File(cacheDir, "hina_title_bgm_${verStamp}.$ext")
                if (!cached.exists() || cached.length() == 0L) {
                    cacheDir.listFiles { f -> f.name.startsWith("hina_title_bgm_") }?.forEach { it.delete() }
                    assets.open(assetPath).use { inp ->
                        FileOutputStream(cached).use { fos -> inp.copyTo(fos) }
                    }
                }
                mp.setDataSource(cached.absolutePath)
            }

            mp.isLooping = true
            mp.setOnPreparedListener { player ->
                if (bgmPlayer !== player) return@setOnPreparedListener
                bgmPrepared = true
                player.isLooping = true
                applyAudioVolume()
                if (isActivityResumed && !isTransitioning) {
                    try { player.start() } catch (_: Exception) {}
                }
            }
            mp.setOnErrorListener { player, what, extra ->
                if (bgmPlayer === player) bgmPrepared = false
                HinaLogger.log("TITLE", "Lỗi phát nhạc chờ ($assetPath): what=$what extra=$extra")
                true
            }
            bgmPrepared = false
            bgmPlayer = mp
            mp.prepareAsync()
        } catch (e: Exception) {
            HinaLogger.log("TITLE", "Lỗi mở nhạc chờ: ${e.message}")
            releaseBgmPlayer()
        }
    }

    private fun applyAudioVolume() {
        val effective = if (!introFinished || isMuted) 0f else currentAudioGain.coerceIn(0f, 1f)
        try {
            if (hasDedicatedBgm && bgmPlayer != null) {
                if (videoPrepared) mediaPlayer?.setVolume(0f, 0f)
                if (bgmPrepared) bgmPlayer?.setVolume(effective, effective)
            } else {
                if (videoPrepared) mediaPlayer?.setVolume(effective, effective)
            }
        } catch (_: Exception) {}
    }

    private fun fadeAudioTo(targetGain: Float, durationMs: Long) {
        audioFadeAnim?.cancel()
        val startGain = currentAudioGain.coerceIn(0f, 1f)
        val endGain = targetGain.coerceIn(0f, 1f)
        if (durationMs <= 0L) {
            currentAudioGain = endGain
            applyAudioVolume()
            return
        }
        audioFadeAnim = ValueAnimator.ofFloat(startGain, endGain).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                currentAudioGain = anim.animatedValue as Float
                applyAudioVolume()
            }
            start()
        }
    }

    private fun releaseBgmPlayer() {
        val wasPrepared = bgmPrepared
        bgmPrepared = false
        val mp = bgmPlayer
        bgmPlayer = null
        if (mp != null) {
            if (wasPrepared) {
                try { mp.stop() } catch (_: Exception) {}
            }
            try { mp.release() } catch (_: Exception) {}
        }
    }

    // =========================================================================
    // ICON VECTOR VE NET MANH DONG BO MAU XANH NAVY BLUE ARCHIVE
    // =========================================================================
    private fun drawCloudIcon(): Bitmap {
        val s = 64
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2B4C7E")
            style = Paint.Style.FILL
        }
        c.drawCircle(24f, 34f, 11f, p)
        c.drawCircle(37f, 28f, 13f, p)
        c.drawCircle(47f, 36f, 9f, p)
        c.drawRoundRect(RectF(17f, 33f, 51f, 45f), 6f, 6f, p)
        return bmp
    }

    private fun drawAudioIcon(muted: Boolean): Bitmap {
        val s = 64
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (muted) "#94A3B8" else "#2B4C7E")
            style = Paint.Style.FILL
        }
        val speaker = Path().apply {
            moveTo(12f, 25f)
            lineTo(22f, 25f)
            lineTo(35f, 14f)
            lineTo(35f, 50f)
            lineTo(22f, 39f)
            lineTo(12f, 39f)
            close()
        }
        c.drawPath(speaker, p)

        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = 4.5f
        if (muted) {
            p.color = Color.parseColor("#EF4444")
            c.drawLine(42f, 23f, 54f, 41f, p)
            c.drawLine(54f, 23f, 42f, 41f, p)
        } else {
            c.drawArc(RectF(31f, 21f, 47f, 43f), -45f, 90f, false, p)
            c.drawArc(RectF(36f, 14f, 56f, 50f), -45f, 90f, false, p)
        }
        return bmp
    }

    private fun drawGearIcon(): Bitmap {
        val s = 64
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = 32f
        val cy = 32f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2B4C7E")
            style = Paint.Style.STROKE
            strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 8) {
            val rad = Math.toRadians(i * 45.0)
            val x1 = (cx + cos(rad) * 16f).toFloat()
            val y1 = (cy + sin(rad) * 16f).toFloat()
            val x2 = (cx + cos(rad) * 23f).toFloat()
            val y2 = (cy + sin(rad) * 23f).toFloat()
            c.drawLine(x1, y1, x2, y2, p)
        }
        p.strokeWidth = 6.5f
        c.drawCircle(cx, cy, 13.5f, p)
        return bmp
    }

    // =========================================================================
    // VIDEO BACKGROUND PLAYER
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
                val ext = assetPath.substringAfterLast('.', "mp4").lowercase()
                val cached = File(cacheDir, "hina_title_bg_${verStamp}.$ext")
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
            mp.setOnVideoSizeChangedListener { _, vw, vh ->
                videoW = vw
                videoH = vh
                updateVideoTransform(videoView.width.coerceAtLeast(viewW), videoView.height.coerceAtLeast(viewH))
            }
            mp.setOnPreparedListener { player ->
                if (mediaPlayer !== player) return@setOnPreparedListener
                videoPrepared = true
                videoW = player.videoWidth
                videoH = player.videoHeight
                player.isLooping = true
                updateVideoTransform(videoView.width.coerceAtLeast(viewW), videoView.height.coerceAtLeast(viewH))
                applyAudioVolume()
                if (isActivityResumed && !isTransitioning) {
                    try { player.start() } catch (_: Exception) {}
                }
            }
            mp.setOnErrorListener { player, what, extra ->
                if (mediaPlayer === player) videoPrepared = false
                HinaLogger.log("TITLE", "Lỗi phát video nền ($assetPath): what=$what extra=$extra")
                true
            }
            videoPrepared = false
            mediaPlayer = mp
            mp.prepareAsync()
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
        val wasPrepared = videoPrepared
        videoPrepared = false
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            if (wasPrepared) {
                try { mp.stop() } catch (_: Exception) {}
            }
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
        isActivityResumed = true
        enableImmersiveMode()
        pendingEnterRunnable?.let { uiHandler.removeCallbacks(it) }
        pendingEnterRunnable = null
        isTransitioning = false

        if (transitionBlackOverlay.visibility == View.VISIBLE) {
            transitionBlackOverlay.animate().cancel()
            transitionBlackOverlay.animate()
                .alpha(0f)
                .setDuration(420L)
                .withEndAction { transitionBlackOverlay.visibility = View.GONE }
                .start()
        }

        if (introFinished) {
            startBarContainer.scaleX = 1f
            startBarContainer.scaleY = 1f
            startBarContainer.alpha = START_PULSE_MAX_ALPHA
            startSlowStartBarPulse()
        }
        refreshAccountChip()

        try {
            if (videoPrepared && mediaPlayer?.isPlaying == false) {
                mediaPlayer?.start()
            } else if (mediaPlayer == null && videoView.isAvailable && videoView.surfaceTexture != null) {
                startTitleVideo(videoView.surfaceTexture!!, videoView.width, videoView.height)
            }
            if (hasDedicatedBgm) {
                if (bgmPlayer == null) {
                    initTitleMusic()
                } else if (bgmPrepared && bgmPlayer?.isPlaying == false) {
                    bgmPlayer?.start()
                }
            }
        } catch (_: Exception) {}

        if (introFinished) {
            fadeAudioTo(1f, 700L)
        } else {
            applyAudioVolume()
        }
    }

    override fun onPause() {
        isActivityResumed = false
        pendingEnterRunnable?.let { uiHandler.removeCallbacks(it) }
        pendingEnterRunnable = null
        startPulseAnim?.cancel()
        audioFadeAnim?.cancel()
        try {
            if (videoPrepared && mediaPlayer?.isPlaying == true) mediaPlayer?.pause()
            if (bgmPrepared && bgmPlayer?.isPlaying == true) bgmPlayer?.pause()
        } catch (_: Exception) {}
        super.onPause()
    }

    override fun onDestroy() {
        isActivityResumed = false
        pendingEnterRunnable?.let { uiHandler.removeCallbacks(it) }
        startPulseAnim?.cancel()
        audioFadeAnim?.cancel()
        uiHandler.removeCallbacksAndMessages(null)
        releaseVideoPlayer()
        releaseBgmPlayer()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    private fun slimChipBg(fillHex: String, strokeHex: String) = GradientDrawable().apply {
        val d = resources.displayMetrics.density
        setColor(Color.parseColor(fillHex))
        cornerRadius = 6f * d
        setStroke((0.9f * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
    }

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            val d = resources.displayMetrics.density
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }

    private fun px(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // Dong chu den vien trang sac net giong credit duoi day man hinh Blue Archive
    private class OutlinedCreditView(
        ctx: Context,
        private val label: String,
        textSp: Float
    ) : View(ctx) {
        private val density = resources.displayMetrics.density
        private val scaledDensity = resources.displayMetrics.scaledDensity
        private val padPx = (4f * density)

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * density
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            textSize = textSp * scaledDensity
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.02f
        }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            style = Paint.Style.FILL
            textSize = textSp * scaledDensity
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.02f
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val textW = fillPaint.measureText(label)
            val fm = fillPaint.fontMetrics
            val textH = fm.descent - fm.ascent
            val w = ceil(textW + strokePaint.strokeWidth * 2f + padPx * 2f).toInt()
            val h = ceil(textH + strokePaint.strokeWidth * 2f + padPx).toInt()
            setMeasuredDimension(
                resolveSize(w, widthMeasureSpec),
                resolveSize(h, heightMeasureSpec)
            )
        }

        override fun onDraw(canvas: Canvas) {
            val fm = fillPaint.fontMetrics
            val cx = width / 2f
            val cy = (height - fm.ascent - fm.descent) / 2f
            canvas.drawText(label, cx, cy, strokePaint)
            canvas.drawText(label, cx, cy, fillPaint)
        }
    }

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

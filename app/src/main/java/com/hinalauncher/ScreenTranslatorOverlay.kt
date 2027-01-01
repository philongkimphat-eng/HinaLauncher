package com.hinalauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ScreenTranslatorOverlay(
    private val activity: Activity,
    private val root: FrameLayout,
    gameKey: String,
    private val onApplyImmersive: () -> Unit = {}
) {

    enum class SourceLang(val shortLabel: String, val fullLabel: String, val mlKitCode: String) {
        JP("JP", "Tiếng Nhật → Việt", TranslateLanguage.JAPANESE),
        EN("EN", "Tiếng Anh → Việt", TranslateLanguage.ENGLISH)
    }

    enum class Mode(val label: String) {
        MANUAL("Bấm"),
        AUTO("Tự")
    }

    private enum class CaptureKind(val badge: String) {
        SURFACE_VIEW("SV"),
        TEXTURE_VIEW("TV"),
        WEB_VIEW("WV"),
        VIEW("VW")
    }

    private data class TargetView(val view: View, val kind: CaptureKind)

    companion object {
        private const val PREF_NAME = "hina_screen_translator"
        private const val AUTO_POLL_MS = 350L
        private const val CAPTURE_TIMEOUT_MS = 8_000L
        private const val MODEL_DOWNLOAD_TIMEOUT_MS = 120_000L
        private const val MIN_WIDTH_DP = 216
        private const val MIN_HEIGHT_DP = 96
        private const val STRIP_HEIGHT_DP = 34
        private const val CRASH_LOG_FILE = "hina_crash.log"
        private const val TRACE_LOG_FILE = "translator_trace.log"
        private const val MAX_TRACE_BYTES = 16_384L

        @Volatile
        private var crashHandlerInstalled = false

        private fun installCrashHandlerIfNeeded(ctx: Context) {
            if (crashHandlerInstalled) return
            synchronized(ScreenTranslatorOverlay::class.java) {
                if (crashHandlerInstalled) return
                val crashFile = File(ctx.applicationContext.filesDir, CRASH_LOG_FILE)
                val prev = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    runCatching {
                        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                        val sw = StringWriter()
                        throwable.printStackTrace(PrintWriter(sw))
                        crashFile.writeText(
                            "[$ts] Thread=${thread.name}\n${throwable.javaClass.name}: ${throwable.message}\n$sw\n",
                            Charsets.UTF_8
                        )
                    }
                    prev?.uncaughtException(thread, throwable)
                }
                crashHandlerInstalled = true
            }
        }
    }

    private val prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val safeKey = gameKey.ifBlank { "default" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
    private val density = activity.resources.displayMetrics.density
    private fun px(dp: Int): Int = (dp * density + 0.5f).toInt()

    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgThread = HandlerThread("HinaTranslator").apply { start() }
    private val bgHandler = Handler(bgThread.looper)
    private val traceFile = File(activity.applicationContext.filesDir, TRACE_LOG_FILE)
    private val crashFile = File(activity.applicationContext.filesDir, CRASH_LOG_FILE)
    private val logLock = Any()

    @Volatile private var released = false
    private val inFlight = AtomicBoolean(false)
    private val captureGen = AtomicLong(0L)
    private var timeoutRunnable: Runnable? = null

    // UI
    private val container: LinearLayout
    private val toolbarStrip: LinearLayout
    private val sourceBadgeBtn: TextView
    private val langBtn: TextView
    private val modeBtn: TextView
    private val actionBtn: TextView
    private val clearBtn: TextView
    private val captureBox: FrameLayout
    private val resultTv: TextView
    private val resizeGrip: TextView

    // Viewport & Saved Geometry
    private var viewportW = 0
    private var viewportH = 0
    private var boxXRatio: Float = prefs.getFloat("x_$safeKey", 0.14f).coerceIn(0f, 1f)
    private var boxYRatio: Float = prefs.getFloat("y_$safeKey", 0.72f).coerceIn(0f, 1f)
    private var boxWRatio: Float = prefs.getFloat("w_$safeKey", 0.72f).coerceIn(0.25f, 1f)
    private var boxHRatio: Float = prefs.getFloat("h_$safeKey", 0.25f).coerceIn(0.14f, 0.85f)

    // State
    var isVisible: Boolean = false
        private set
    private var sourceLang: SourceLang = runCatching {
        SourceLang.valueOf(prefs.getString("lang_$safeKey", SourceLang.JP.name) ?: SourceLang.JP.name)
    }.getOrDefault(SourceLang.JP)
    private var mode: Mode = runCatching {
        Mode.valueOf(prefs.getString("mode_$safeKey", Mode.MANUAL.name) ?: Mode.MANUAL.name)
    }.getOrDefault(Mode.MANUAL)

    private var hasTranslationText = false
    private var lastSignature: IntArray? = null
    private var lastOcrText: String = ""
    private var cachedTarget: TargetView? = null

    // ML Kit clients (lazy + locked + closed safely on bgHandler)
    private val mlKitLock = Any()
    private var latinRecognizer: TextRecognizer? = null
    private var jpRecognizer: TextRecognizer? = null
    private val translators = mutableMapOf<SourceLang, Translator>()
    private val readyModels = mutableSetOf<SourceLang>()

    private val autoPollRunnable = object : Runnable {
        override fun run() {
            if (released || !isVisible || mode != Mode.AUTO) return
            if (!inFlight.get()) {
                triggerCapture(force = false)
            }
            mainHandler.postDelayed(this, AUTO_POLL_MS)
        }
    }

    init {
        installCrashHandlerIfNeeded(activity)
        logStep("init key=$safeKey lang=${sourceLang.shortLabel} mode=${mode.name} sdk=${Build.VERSION.SDK_INT}")

        container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            elevation = px(8).toFloat()
        }

        toolbarStrip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg("#EB0F172A", 9f, "#7DD3FC", 1f)
            setPadding(px(5), px(3), px(5), px(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(STRIP_HEIGHT_DP)
            ).apply { bottomMargin = px(2) }
        }

        sourceBadgeBtn = makeChip("..", "#334155", "#FDE047") {
            showViewInspectorDialog()
        }
        langBtn = makeChip(sourceLang.shortLabel, "#1E3A5F", "#BAE6FD") {
            cycleLanguage()
        }
        modeBtn = makeChip(mode.label, "#0369A1", "#FFFFFF") {
            toggleMode()
        }
        actionBtn = makeChip("Dịch", "#0EA5E9", "#FFFFFF", horizPadDp = 12) {
            triggerCapture(force = true)
        }.apply {
            minWidth = px(52)
        }
        clearBtn = makeChip("⌫", "#334155", "#E2E8F0") {
            clearResult()
        }
        val closeBtn = makeChip("✕", "#7F1D1D", "#FECACA", horizPadDp = 9) {
            hide()
        }

        toolbarStrip.addView(sourceBadgeBtn, chipLp(endMarginDp = 4))
        toolbarStrip.addView(langBtn, chipLp(endMarginDp = 4))
        toolbarStrip.addView(modeBtn, chipLp(endMarginDp = 4))
        // Vùng đệm kéo thả ở giữa
        toolbarStrip.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        toolbarStrip.addView(actionBtn, chipLp(endMarginDp = 5))
        toolbarStrip.addView(clearBtn, chipLp(endMarginDp = 5))
        toolbarStrip.addView(closeBtn, chipLp(endMarginDp = 0))
        container.addView(toolbarStrip)

        captureBox = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            setPadding(px(8), px(6), px(22), px(6))
        }

        resultTv = TextView(activity).apply {
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
            movementMethod = ScrollingMovementMethod()
            setLineSpacing(px(2).toFloat(), 1.05f)
            gravity = Gravity.TOP or Gravity.START
            setOnClickListener {
                triggerCapture(force = true)
            }
        }
        captureBox.addView(
            resultTv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        resizeGrip = TextView(activity).apply {
            text = "◢"
            textSize = 14f
            gravity = Gravity.BOTTOM or Gravity.END
            setTextColor(Color.parseColor("#CC7DD3FC"))
            setPadding(px(4), px(4), px(3), px(1))
        }
        captureBox.addView(
            resizeGrip,
            FrameLayout.LayoutParams(px(28), px(28), Gravity.BOTTOM or Gravity.END)
        )
        container.addView(captureBox)

        root.addView(container, FrameLayout.LayoutParams(px(300), px(116)))

        attachDragListener(toolbarStrip)
        attachResizeListener(resizeGrip)
        updateVisualState()

        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            onViewportChanged(r - l, b - t)
        }
        root.post { onViewportChanged(root.width, root.height) }
    }

    fun toggle(): Boolean {
        if (isVisible) hide() else show()
        return isVisible
    }

    fun show() {
        if (released) return
        logStep("show key=$safeKey")
        isVisible = true
        container.visibility = View.VISIBLE
        container.bringToFront()
        applyGeometry()
        refreshSourceBadge()
        lastSignature = null
        lastOcrText = ""
        updateVisualState()
        restartAutoLoopIfNeeded()
    }

    fun hide() {
        logStep("hide")
        isVisible = false
        container.visibility = View.GONE
        mainHandler.removeCallbacks(autoPollRunnable)
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
        setBusyUi(false)
    }

    fun pause() {
        mainHandler.removeCallbacks(autoPollRunnable)
    }

    fun resume() {
        if (isVisible) restartAutoLoopIfNeeded()
    }

    fun release() {
        if (released) return
        released = true
        logStep("release")
        captureGen.incrementAndGet()
        inFlight.set(false)
        mainHandler.removeCallbacksAndMessages(null)
        timeoutRunnable = null
        bgHandler.removeCallbacksAndMessages(null)

        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching { root.removeView(container) }
        } else {
            root.post { runCatching { root.removeView(container) } }
        }

        val closeTask = Runnable { closeMlKitClients() }
        val posted = runCatching { bgHandler.post(closeTask) }.getOrDefault(false)
        if (posted) {
            runCatching { bgThread.quitSafely() }
        } else {
            closeMlKitClients()
            runCatching { bgThread.quitSafely() }
        }
    }

    private fun closeMlKitClients() {
        synchronized(mlKitLock) {
            runCatching { latinRecognizer?.close() }
            runCatching { jpRecognizer?.close() }
            translators.values.forEach { runCatching { it.close() } }
            translators.clear()
            readyModels.clear()
            latinRecognizer = null
            jpRecognizer = null
        }
    }

    private fun onViewportChanged(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == viewportW && h == viewportH) return
        viewportW = w
        viewportH = h
        applyGeometry()
    }

    private fun applyGeometry() {
        if (viewportW <= 0 || viewportH <= 0) return
        val minW = px(MIN_WIDTH_DP).coerceAtMost(viewportW)
        val minH = px(MIN_HEIGHT_DP).coerceAtMost(viewportH)
        val targetW = (viewportW * boxWRatio).roundToInt().coerceIn(minW, viewportW)
        val targetH = (viewportH * boxHRatio).roundToInt().coerceIn(minH, viewportH)
        val lp = container.layoutParams
        lp.width = targetW
        lp.height = targetH
        container.layoutParams = lp
        val maxX = (viewportW - targetW).coerceAtLeast(0).toFloat()
        val maxY = (viewportH - targetH).coerceAtLeast(0).toFloat()
        container.x = (boxXRatio * maxX).coerceIn(0f, maxX)
        container.y = (boxYRatio * maxY).coerceIn(0f, maxY)
    }

    private fun saveGeometryFromView() {
        if (viewportW <= 0 || viewportH <= 0) return
        val w = container.width.coerceAtLeast(1)
        val h = container.height.coerceAtLeast(1)
        val maxX = (viewportW - w).coerceAtLeast(1).toFloat()
        val maxY = (viewportH - h).coerceAtLeast(1).toFloat()
        boxWRatio = (w.toFloat() / viewportW).coerceIn(0.25f, 1f)
        boxHRatio = (h.toFloat() / viewportH).coerceIn(0.14f, 0.85f)
        boxXRatio = (container.x / maxX).coerceIn(0f, 1f)
        boxYRatio = (container.y / maxY).coerceIn(0f, 1f)
        prefs.edit()
            .putFloat("x_$safeKey", boxXRatio)
            .putFloat("y_$safeKey", boxYRatio)
            .putFloat("w_$safeKey", boxWRatio)
            .putFloat("h_$safeKey", boxHRatio)
            .apply()
    }

    private fun cycleLanguage() {
        sourceLang = if (sourceLang == SourceLang.JP) SourceLang.EN else SourceLang.JP
        prefs.edit().putString("lang_$safeKey", sourceLang.name).apply()
        langBtn.text = sourceLang.shortLabel
        lastSignature = null
        lastOcrText = ""
        logStep("lang=${sourceLang.shortLabel}")
        if (mode == Mode.AUTO && isVisible) triggerCapture(force = true)
    }

    private fun toggleMode() {
        mode = if (mode == Mode.MANUAL) Mode.AUTO else Mode.MANUAL
        prefs.edit().putString("mode_$safeKey", mode.name).apply()
        modeBtn.text = mode.label
        lastSignature = null
        lastOcrText = ""
        logStep("mode=${mode.name}")
        updateVisualState()
        restartAutoLoopIfNeeded()
    }

    private fun clearResult() {
        hasTranslationText = false
        lastOcrText = ""
        lastSignature = null
        resultTv.text = if (mode == Mode.MANUAL) {
            "Chờ chữ hiện xong → bấm Dịch"
        } else {
            "Đang canh chữ tự động..."
        }
        updateVisualState()
    }

    private fun restartAutoLoopIfNeeded() {
        mainHandler.removeCallbacks(autoPollRunnable)
        if (!released && isVisible && mode == Mode.AUTO) {
            mainHandler.post(autoPollRunnable)
        }
    }

    private fun updateVisualState() {
        val isAuto = mode == Mode.AUTO
        modeBtn.background = roundBg(if (isAuto) "#059669" else "#0369A1", 6f, "#BAE6FD", 0.7f)
        modeBtn.text = mode.label
        langBtn.text = sourceLang.shortLabel
        clearBtn.visibility = if (hasTranslationText) View.VISIBLE else View.GONE

        val boxFill = when {
            hasTranslationText -> "#D10B1220"
            isAuto -> "#8C0B1220"
            else -> "#380B1220"
        }
        val boxStroke = if (isAuto) "#34D399" else "#38BDF8"
        captureBox.background = roundBg(boxFill, 10f, boxStroke, 1.3f)

        if (!hasTranslationText) {
            resultTv.textSize = 11.5f
            resultTv.setTextColor(Color.parseColor("#CBD5E1"))
            if (resultTv.text.isNullOrBlank()) {
                resultTv.text = if (isAuto) "Đang canh chữ tự động..." else "Chờ chữ hiện xong → bấm Dịch"
            }
        } else {
            resultTv.textSize = 13.5f
            resultTv.setTextColor(Color.WHITE)
        }
    }

    private fun setBusyUi(busy: Boolean) {
        val apply = Runnable {
            if (!released) {
                actionBtn.text = if (busy) "..." else "Dịch"
                actionBtn.alpha = if (busy) 0.65f else 1f
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply.run() else mainHandler.post(apply)
    }

    private fun scheduleTimeout(gen: Long, timeoutMs: Long = CAPTURE_TIMEOUT_MS) {
        val run = Runnable {
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable {
                if (!released && captureGen.get() == gen && inFlight.compareAndSet(true, false)) {
                    captureGen.incrementAndGet()
                    logStep("TIMEOUT gen=$gen")
                    setBusyUi(false)
                    showStatus("Quá giờ chờ (chạm SV → Copy log).")
                }
            }
            timeoutRunnable = r
            mainHandler.postDelayed(r, timeoutMs)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else mainHandler.post(run)
    }

    private fun finishCapture(gen: Long) {
        if (captureGen.get() != gen) return
        inFlight.set(false)
        mainHandler.post {
            if (captureGen.get() != gen) return@post
            timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
            timeoutRunnable = null
            setBusyUi(false)
        }
    }

    // ─────────────────── CHỤP VÙNG CHỮ (TỰ NHẬN LOẠI VIEW) ───────────────────
    private fun triggerCapture(force: Boolean) {
        if (released || !isVisible) return
        if (!inFlight.compareAndSet(false, true)) return

        val gen = captureGen.incrementAndGet()
        setBusyUi(true)
        scheduleTimeout(gen)

        try {
            if (force) {
                logStep("tap_dich gen=$gen lang=${sourceLang.shortLabel}")
                showStatus("Đang chụp vùng chữ...")
            }

            val target = resolveTargetView()
            if (target == null) {
                sourceBadgeBtn.text = "??"
                logStep("no_target")
                if (force) showStatus("Không tìm thấy vùng hiển thị game.")
                finishCapture(gen)
                return
            }
            sourceBadgeBtn.text = target.kind.badge

            if (captureBox.width < 12 || captureBox.height < 12) {
                finishCapture(gen)
                return
            }

            val boxLoc = IntArray(2)
            val tLoc = IntArray(2)
            captureBox.getLocationInWindow(boxLoc)
            target.view.getLocationInWindow(tLoc)

            val interL = max(boxLoc[0], tLoc[0])
            val interT = max(boxLoc[1], tLoc[1])
            val interR = min(boxLoc[0] + captureBox.width, tLoc[0] + target.view.width)
            val interB = min(boxLoc[1] + captureBox.height, tLoc[1] + target.view.height)
            if (interR - interL < 12 || interB - interT < 12) {
                if (force) showStatus("Hãy kéo ô đè lên vùng màn hình game.")
                finishCapture(gen)
                return
            }

            val localL = interL - tLoc[0]
            val localT = interT - tLoc[1]
            val localR = interR - tLoc[0]
            val localB = interB - tLoc[1]

            when (target.kind) {
                CaptureKind.SURFACE_VIEW -> captureFromSurfaceView(
                    target.view as SurfaceView, localL, localT, localR, localB, force, gen
                )
                CaptureKind.TEXTURE_VIEW -> captureFromTextureView(
                    target.view as TextureView, localL, localT, localR, localB, force, gen
                )
                CaptureKind.WEB_VIEW, CaptureKind.VIEW -> captureFromCanvasDraw(
                    target.view, localL, localT, localR, localB, force, gen
                )
            }
        } catch (t: Throwable) {
            logError("triggerCapture", t)
            showStatus("Lỗi khởi tạo chụp: ${shortErr(t)}")
            finishCapture(gen)
        }
    }

    private fun captureFromSurfaceView(
        sv: SurfaceView,
        localL: Int, localT: Int, localR: Int, localB: Int,
        force: Boolean,
        gen: Long
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !sv.isAttachedToWindow || !sv.holder.surface.isValid) {
            logStep("surface_invalid sdk=${Build.VERSION.SDK_INT} valid=${sv.holder.surface?.isValid}")
            if (force) showStatus("Surface chưa sẵn sàng để chụp.")
            finishCapture(gen)
            return
        }

        val sf = sv.holder.surfaceFrame
        val bufW = if (sf.width() > 0) sf.width() else sv.width
        val bufH = if (sf.height() > 0) sf.height() else sv.height
        if (bufW < 2 || bufH < 2 || sv.width < 2 || sv.height < 2) {
            logStep("surface_size_bad buf=${bufW}x${bufH} view=${sv.width}x${sv.height}")
            if (force) showStatus("Kích thước Surface chưa hợp lệ.")
            finishCapture(gen)
            return
        }

        val scaleX = bufW.toFloat() / sv.width
        val scaleY = bufH.toFloat() / sv.height
        val sL = (localL * scaleX).roundToInt().coerceIn(0, bufW - 2)
        val sT = (localT * scaleY).roundToInt().coerceIn(0, bufH - 2)
        val sR = (localR * scaleX).roundToInt().coerceIn(sL + 1, bufW)
        val sB = (localB * scaleY).roundToInt().coerceIn(sT + 1, bufH)

        val rawW = (sR - sL).coerceAtLeast(1)
        val rawH = (sB - sT).coerceAtLeast(1)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val down = if (rawW > 1280) 1280f / rawW else 1f
            val dstW = (rawW * down).roundToInt().coerceAtLeast(1)
            val dstH = (rawH * down).roundToInt().coerceAtLeast(1)
            val dstBmp = try {
                Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
            } catch (t: Throwable) {
                logError("create_dst_bmp", t)
                showStatus("Lỗi bộ nhớ ảnh: ${shortErr(t)}")
                finishCapture(gen)
                return
            }

            val srcRect = Rect(sL, sT, sR, sB)
            if (force) logStep("pixelcopy_req rect=$sL,$sT,$sR,$sB buf=${bufW}x${bufH} dst=${dstW}x${dstH}")

            try {
                PixelCopy.request(sv, srcRect, dstBmp, { res ->
                    try {
                        if (released || captureGen.get() != gen) {
                            if (!dstBmp.isRecycled) dstBmp.recycle()
                            return@request
                        }
                        if (force) logStep("pixelcopy_res=$res")
                        if (res == PixelCopy.SUCCESS) {
                            val posted = runCatching {
                                bgHandler.post { processCapturedBitmap(dstBmp, force, gen) }
                            }.getOrDefault(false)
                            if (!posted) {
                                if (!dstBmp.isRecycled) dstBmp.recycle()
                                showStatus("Luồng dịch đã dừng.")
                                finishCapture(gen)
                            }
                        } else {
                            if (!dstBmp.isRecycled) dstBmp.recycle()
                            if (force) showStatus("PixelCopy lỗi (mã $res).")
                            finishCapture(gen)
                        }
                    } catch (t: Throwable) {
                        if (!dstBmp.isRecycled) dstBmp.recycle()
                        logError("pixelcopy_cb", t)
                        showStatus("Lỗi sau chụp: ${shortErr(t)}")
                        finishCapture(gen)
                    }
                }, mainHandler)
            } catch (t: Throwable) {
                if (!dstBmp.isRecycled) dstBmp.recycle()
                logError("pixelcopy_req", t)
                showStatus("Lỗi gọi PixelCopy: ${shortErr(t)}")
                finishCapture(gen)
            }
        } else {
            // API 24–25 fallback: copy toàn Surface rồi cắt
            val fullBmp = try {
                Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
            } catch (t: Throwable) {
                logError("create_full_bmp", t)
                showStatus("Lỗi bộ nhớ ảnh: ${shortErr(t)}")
                finishCapture(gen)
                return
            }
            try {
                PixelCopy.request(sv, fullBmp, { res ->
                    try {
                        if (released || captureGen.get() != gen || res != PixelCopy.SUCCESS) {
                            if (!fullBmp.isRecycled) fullBmp.recycle()
                            if (res != PixelCopy.SUCCESS && force) showStatus("PixelCopy lỗi (mã $res).")
                            finishCapture(gen)
                            return@request
                        }
                        val crop = try {
                            Bitmap.createBitmap(fullBmp, sL, sT, rawW, rawH)
                        } catch (t: Throwable) {
                            logError("crop_full_bmp", t)
                            null
                        }
                        if (crop !== fullBmp && !fullBmp.isRecycled) fullBmp.recycle()
                        if (crop == null) {
                            showStatus("Không cắt được vùng ảnh.")
                            finishCapture(gen)
                            return@request
                        }
                        val posted = runCatching {
                            bgHandler.post { processCapturedBitmap(crop, force, gen) }
                        }.getOrDefault(false)
                        if (!posted) {
                            if (!crop.isRecycled) crop.recycle()
                            finishCapture(gen)
                        }
                    } catch (t: Throwable) {
                        if (!fullBmp.isRecycled) fullBmp.recycle()
                        logError("pixelcopy_n_cb", t)
                        showStatus("Lỗi sau chụp: ${shortErr(t)}")
                        finishCapture(gen)
                    }
                }, mainHandler)
            } catch (t: Throwable) {
                if (!fullBmp.isRecycled) fullBmp.recycle()
                logError("pixelcopy_n_req", t)
                showStatus("Lỗi gọi PixelCopy: ${shortErr(t)}")
                finishCapture(gen)
            }
        }
    }

    private fun captureFromTextureView(
        tv: TextureView,
        localL: Int, localT: Int, localR: Int, localB: Int,
        force: Boolean,
        gen: Long
    ) {
        if (!tv.isAvailable) {
            finishCapture(gen)
            return
        }
        val full = try {
            tv.getBitmap(tv.width, tv.height)
        } catch (t: Throwable) {
            logError("texture_getBitmap", t)
            null
        }
        if (full == null) {
            if (force) showStatus("Không chụp được TextureView.")
            finishCapture(gen)
            return
        }
        val posted = runCatching {
            bgHandler.post {
                try {
                    val l = localL.coerceIn(0, full.width - 1)
                    val t = localT.coerceIn(0, full.height - 1)
                    val w = (localR - localL).coerceIn(1, full.width - l)
                    val h = (localB - localT).coerceIn(1, full.height - t)
                    val crop = Bitmap.createBitmap(full, l, t, w, h)
                    if (crop !== full && !full.isRecycled) full.recycle()
                    if (!released && captureGen.get() == gen) {
                        processCapturedBitmap(crop, force, gen)
                    } else {
                        if (!crop.isRecycled) crop.recycle()
                        finishCapture(gen)
                    }
                } catch (t: Throwable) {
                    if (!full.isRecycled) full.recycle()
                    logError("texture_crop", t)
                    showStatus("Lỗi cắt ảnh: ${shortErr(t)}")
                    finishCapture(gen)
                }
            }
        }.getOrDefault(false)
        if (!posted) {
            if (!full.isRecycled) full.recycle()
            finishCapture(gen)
        }
    }

    private fun captureFromCanvasDraw(
        view: View,
        localL: Int, localT: Int, localR: Int, localB: Int,
        force: Boolean,
        gen: Long
    ) {
        val w = (localR - localL).coerceAtLeast(1)
        val h = (localB - localT).coerceAtLeast(1)
        val bmp = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (t: Throwable) {
            logError("canvas_bmp", t)
            showStatus("Lỗi bộ nhớ ảnh: ${shortErr(t)}")
            finishCapture(gen)
            return
        }
        try {
            val canvas = Canvas(bmp)
            canvas.translate(-localL.toFloat(), -localT.toFloat())
            view.draw(canvas)
        } catch (t: Throwable) {
            if (!bmp.isRecycled) bmp.recycle()
            logError("canvas_draw", t)
            if (force) showStatus("Không vẽ lại được view nguồn.")
            finishCapture(gen)
            return
        }
        val posted = runCatching {
            bgHandler.post { processCapturedBitmap(bmp, force, gen) }
        }.getOrDefault(false)
        if (!posted) {
            if (!bmp.isRecycled) bmp.recycle()
            finishCapture(gen)
        }
    }

    // ─────────────────── KIỂM TRA THAY ĐỔI + OCR + DỊCH OFFLINE ───────────────────
    private fun processCapturedBitmap(rawBmp: Bitmap, force: Boolean, gen: Long) {
        try {
            if (released || captureGen.get() != gen) {
                if (!rawBmp.isRecycled) rawBmp.recycle()
                finishCapture(gen)
                return
            }

            val sig = computeSignature(rawBmp)
            if (!force && !hasFrameChanged(lastSignature, sig)) {
                if (!rawBmp.isRecycled) rawBmp.recycle()
                finishCapture(gen)
                return
            }
            lastSignature = sig

            val ocrBmp = if (rawBmp.width < 560 || rawBmp.height < 110) {
                val scale = min(
                    2.5f,
                    max(560f / rawBmp.width.coerceAtLeast(1), 110f / rawBmp.height.coerceAtLeast(1))
                )
                val nw = (rawBmp.width * scale).roundToInt().coerceAtMost(1280)
                val nh = (rawBmp.height * scale).roundToInt().coerceAtMost(720)
                Bitmap.createScaledBitmap(rawBmp, nw, nh, true).also {
                    if (it !== rawBmp && !rawBmp.isRecycled) rawBmp.recycle()
                }
            } else {
                rawBmp
            }

            if (force) {
                showStatus("Đang nhận diện (${sourceLang.shortLabel})...")
                logStep("ocr_init lang=${sourceLang.shortLabel} bmp=${ocrBmp.width}x${ocrBmp.height}")
            }

            val recognizer = getRecognizer(sourceLang)
            if (recognizer == null) {
                showStatus("Không khởi tạo được OCR (xem SV → Copy log).")
                finishCapture(gen)
                return
            }

            if (force) logStep("ocr_process_start")
            val inputImage = InputImage.fromBitmap(ocrBmp, 0)
            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    try {
                        if (released || captureGen.get() != gen) {
                            finishCapture(gen)
                            return@addOnSuccessListener
                        }
                        val cleaned = normalizeOcrText(visionText.text, sourceLang)
                        if (force) logStep("ocr_ok len=${cleaned.length}")
                        if (cleaned.length < 2) {
                            if (force) showStatus("Không đọc thấy chữ rõ trong ô.")
                            finishCapture(gen)
                            return@addOnSuccessListener
                        }
                        if (!force && cleaned == lastOcrText) {
                            finishCapture(gen)
                            return@addOnSuccessListener
                        }
                        lastOcrText = cleaned
                        translateOffline(cleaned, sourceLang, gen)
                    } catch (t: Throwable) {
                        logError("ocr_success_cb", t)
                        showStatus("Lỗi xử lý OCR: ${shortErr(t)}")
                        finishCapture(gen)
                    }
                }
                .addOnFailureListener { e ->
                    logError("ocr_fail", e)
                    if (force) showStatus("Lỗi OCR: ${shortErr(e)}")
                    finishCapture(gen)
                }
                .addOnCanceledListener {
                    finishCapture(gen)
                }
        } catch (t: Throwable) {
            logError("processCapturedBitmap", t)
            showStatus("Lỗi OCR: ${shortErr(t)}")
            finishCapture(gen)
        }
    }

    private fun translateOffline(text: String, lang: SourceLang, gen: Long) {
        try {
            logStep("tr_init lang=${lang.shortLabel}")
            val translator = getTranslator(lang)
            if (translator == null) {
                showStatus("Không khởi tạo được bộ dịch (xem SV → Copy log).")
                finishCapture(gen)
                return
            }

            val doTranslate = {
                try {
                    if (released || captureGen.get() != gen) {
                        finishCapture(gen)
                    } else {
                        logStep("tr_start")
                        translator.translate(text)
                            .addOnSuccessListener { viText ->
                                if (!released && captureGen.get() == gen) {
                                    logStep("tr_ok len=${viText.length}")
                                    hasTranslationText = true
                                    resultTv.text = viText
                                    resultTv.scrollTo(0, 0)
                                    updateVisualState()
                                }
                                finishCapture(gen)
                            }
                            .addOnFailureListener { e ->
                                logError("tr_fail", e)
                                showStatus("Lỗi dịch: ${shortErr(e)}")
                                finishCapture(gen)
                            }
                            .addOnCanceledListener {
                                finishCapture(gen)
                            }
                    }
                } catch (t: Throwable) {
                    logError("tr_call", t)
                    showStatus("Lỗi dịch: ${shortErr(t)}")
                    finishCapture(gen)
                }
            }

            if (lang in readyModels) {
                doTranslate()
            } else {
                scheduleTimeout(gen, MODEL_DOWNLOAD_TIMEOUT_MS)
                showStatus("Đang tải gói offline ${lang.fullLabel} (~30MB, chỉ lần đầu)...")
                logStep("tr_download_start lang=${lang.shortLabel}")
                val conditions = DownloadConditions.Builder().build()
                translator.downloadModelIfNeeded(conditions)
                    .addOnSuccessListener {
                        synchronized(mlKitLock) { readyModels.add(lang) }
                        logStep("tr_download_ok lang=${lang.shortLabel}")
                        if (!released && captureGen.get() == gen) {
                            doTranslate()
                        } else {
                            finishCapture(gen)
                        }
                    }
                    .addOnFailureListener { e ->
                        logError("tr_download_fail", e)
                        showStatus("Cần mạng 1 lần đầu để tải gói dịch (${shortErr(e)}).")
                        finishCapture(gen)
                    }
                    .addOnCanceledListener {
                        finishCapture(gen)
                    }
            }
        } catch (t: Throwable) {
            logError("translateOffline", t)
            showStatus("Lỗi dịch: ${shortErr(t)}")
            finishCapture(gen)
        }
    }

    @SuppressLint("RestrictedApi")
    private fun ensureMlKitInitialized(): Boolean {
        return try {
            val ctx = activity.applicationContext
            val ready = runCatching {
                MlKitContext.getInstance()
                true
            }.getOrDefault(false)
            if (!ready) {
                logStep("mlkit_manual_init pkg=${ctx.packageName}")
                MlKitContext.initializeIfNeeded(ctx)
                logStep("mlkit_manual_init_ok")
            }
            true
        } catch (t: Throwable) {
            logError("mlkit_init", t)
            false
        }
    }

    private fun getRecognizer(lang: SourceLang): TextRecognizer? {
        return try {
            synchronized(mlKitLock) {
                if (released) return null
                if (!ensureMlKitInitialized()) return null
                when (lang) {
                    SourceLang.JP -> jpRecognizer ?: TextRecognition.getClient(
                        JapaneseTextRecognizerOptions.Builder().build()
                    ).also { jpRecognizer = it }
                    SourceLang.EN -> latinRecognizer ?: TextRecognition.getClient(
                        TextRecognizerOptions.DEFAULT_OPTIONS
                    ).also { latinRecognizer = it }
                }
            }
        } catch (t: Throwable) {
            logError("getRecognizer_${lang.shortLabel}", t)
            null
        }
    }

    private fun getTranslator(lang: SourceLang): Translator? {
        return try {
            synchronized(mlKitLock) {
                if (released) return null
                if (!ensureMlKitInitialized()) return null
                translators[lang] ?: Translation.getClient(
                    TranslatorOptions.Builder()
                        .setSourceLanguage(lang.mlKitCode)
                        .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                        .build()
                ).also { translators[lang] = it }
            }
        } catch (t: Throwable) {
            logError("getTranslator_${lang.shortLabel}", t)
            null
        }
    }

    private fun normalizeOcrText(raw: String, lang: SourceLang): String {
        val stripped = raw
            .replace(Regex("[▼▽►▶▸■□]+"), "")
            .replace("\r", "\n")
            .trim()
        if (stripped.isEmpty()) return ""
        val paragraphs = stripped.split(Regex("\\n{2,}"))
            .map { p ->
                val joined = if (lang == SourceLang.JP) {
                    p.replace("\n", "").replace(Regex("[ \\t]{2,}"), " ")
                } else {
                    p.replace("\n", " ").replace(Regex("[ \\t]{2,}"), " ")
                }
                joined.trim()
            }
            .filter { it.isNotEmpty() }
        return paragraphs.joinToString("\n")
    }

    private fun computeSignature(bmp: Bitmap): IntArray {
        val cols = 32
        val rows = 12
        val sig = IntArray(cols * rows)
        val bw = bmp.width.coerceAtLeast(1)
        val bh = bmp.height.coerceAtLeast(1)
        var idx = 0
        for (r in 0 until rows) {
            val y = ((r + 0.5f) * bh / rows).toInt().coerceIn(0, bh - 1)
            for (c in 0 until cols) {
                val x = ((c + 0.5f) * bw / cols).toInt().coerceIn(0, bw - 1)
                val p = bmp.getPixel(x, y)
                sig[idx++] = ((p shr 16 and 0xFF) * 77 + (p shr 8 and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
            }
        }
        return sig
    }

    private fun hasFrameChanged(prev: IntArray?, cur: IntArray): Boolean {
        if (prev == null || prev.size != cur.size) return true
        var diffCount = 0
        for (i in cur.indices) {
            if (abs(cur[i] - prev[i]) > 22) diffCount++
        }
        return diffCount >= 5
    }

    // ─────────────────── LOG KHÔNG CẦN CÁP & INSPECTOR ───────────────────
    private fun logStep(msg: String) {
        synchronized(logLock) {
            runCatching {
                if (traceFile.exists() && traceFile.length() > MAX_TRACE_BYTES) {
                    val kept = traceFile.readText(Charsets.UTF_8).takeLast(6000)
                    traceFile.writeText(kept, Charsets.UTF_8)
                }
                val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
                FileOutputStream(traceFile, true).use { fos ->
                    fos.write("[$ts] $msg\n".toByteArray(Charsets.UTF_8))
                    fos.flush()
                }
            }
        }
    }

    private fun logError(stage: String, t: Throwable) {
        synchronized(logLock) {
            runCatching {
                val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
                val sw = StringWriter()
                t.printStackTrace(PrintWriter(sw))
                val shortStack = sw.toString().lines().take(12).joinToString("\n")
                FileOutputStream(traceFile, true).use { fos ->
                    fos.write("[$ts] ERR[$stage] ${t.javaClass.name}: ${t.message}\n$shortStack\n".toByteArray(Charsets.UTF_8))
                    fos.flush()
                }
            }
        }
    }

    private fun shortErr(t: Throwable): String {
        val m = t.localizedMessage ?: t.message
        return if (m.isNullOrBlank()) t.javaClass.simpleName else "${t.javaClass.simpleName}: ${m.take(90)}"
    }

    private fun buildDiagnosticsReport(full: Boolean): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        val found = mutableListOf<TargetView>()
        collectSpecialViews(activity.window.decorView, found)
        val current = resolveTargetView()

        return buildString {
            appendLine("=== HINA TRANSLATOR DIAGNOSTICS ===")
            appendLine("Activity: ${activity.javaClass.simpleName} | Key: $safeKey")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Lang: ${sourceLang.shortLabel} | Mode: ${mode.name}")
            appendLine("Nguồn chụp: ${current?.let { "${it.kind.badge} (${it.view.javaClass.simpleName})" } ?: "Không thấy"}")
            appendLine()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                appendLine("── Lần thoát process gần đây ──")
                val exits = runCatching {
                    val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    am.getHistoricalProcessExitReasons(activity.packageName, 0, 3)
                }.getOrNull()
                if (exits.isNullOrEmpty()) {
                    appendLine("(Không có bản ghi)")
                } else {
                    exits.forEach { info ->
                        val reasonStr = when (info.reason) {
                            ApplicationExitInfo.REASON_CRASH -> "CRASH (Java/Kotlin)"
                            ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE (SIGSEGV/SO)"
                            ApplicationExitInfo.REASON_ANR -> "ANR"
                            ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
                            ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_CLOSED"
                            ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
                            ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
                            else -> "CODE_${info.reason}"
                        }
                        appendLine("• ${fmt.format(Date(info.timestamp))} | $reasonStr | status=${info.status}")
                        if (!info.description.isNullOrBlank()) {
                            appendLine("  desc: ${info.description}")
                        }
                    }
                }
                appendLine()
            }

            appendLine("── Crash Java/Kotlin (hina_crash.log) ──")
            val crashText = runCatching {
                if (crashFile.exists()) crashFile.readText(Charsets.UTF_8) else ""
            }.getOrDefault("")
            if (crashText.isBlank()) {
                appendLine("(Trống)")
            } else {
                appendLine(if (full) crashText.take(6000) else crashText.take(1800))
            }
            appendLine()

            appendLine("── Dấu vết bước chạy (translator_trace.log) ──")
            val traceText = runCatching {
                if (traceFile.exists()) traceFile.readText(Charsets.UTF_8) else ""
            }.getOrDefault("")
            if (traceText.isBlank()) {
                appendLine("(Trống)")
            } else {
                val lines = traceText.lines().filter { it.isNotBlank() }
                appendLine(lines.takeLast(if (full) 50 else 25).joinToString("\n"))
            }
            appendLine()

            appendLine("── Danh sách View (${found.size}) ──")
            found.forEachIndexed { i, tv ->
                val vis = when (tv.view.visibility) {
                    View.VISIBLE -> "VISIBLE"
                    View.INVISIBLE -> "INVISIBLE"
                    else -> "GONE"
                }
                val mark = if (tv.view === current?.view) " ★" else ""
                appendLine("${i + 1}. [${tv.kind.badge}] ${tv.view.javaClass.name}$mark (${tv.view.width}x${tv.view.height}, $vis)")
            }
        }
    }

    // ─────────────────── DÒ TÌM VIEW & INSPECTOR ───────────────────
    private fun refreshSourceBadge() {
        val t = resolveTargetView()
        sourceBadgeBtn.text = t?.kind?.badge ?: "??"
    }

    private fun resolveTargetView(): TargetView? {
        cachedTarget?.let { c ->
            if (c.view.isAttachedToWindow && c.view.isShown && c.view.width > 16 && c.view.height > 16) {
                return c
            }
        }
        val candidates = mutableListOf<TargetView>()
        collectSpecialViews(activity.window.decorView, candidates)
        val best = candidates
            .filter { it.view.isShown && it.view.width > 16 && it.view.height > 16 }
            .maxByOrNull { it.view.width.toLong() * it.view.height.toLong() }

        val chosen = best ?: run {
            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            val fallback = (0 until (content?.childCount ?: 0))
                .map { content.getChildAt(it) }
                .firstOrNull { it !== root && it !== container && it.isShown && it.width > 16 }
            fallback?.let { TargetView(it, CaptureKind.VIEW) }
        }
        cachedTarget = chosen
        return chosen
    }

    private fun collectSpecialViews(node: View, out: MutableList<TargetView>) {
        if (node === container) return
        when (node) {
            is WebView -> out.add(TargetView(node, CaptureKind.WEB_VIEW))
            is SurfaceView -> out.add(TargetView(node, CaptureKind.SURFACE_VIEW))
            is TextureView -> out.add(TargetView(node, CaptureKind.TEXTURE_VIEW))
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                collectSpecialViews(node.getChildAt(i), out)
            }
        }
    }

    private fun showViewInspectorDialog() {
        val previewMsg = buildDiagnosticsReport(full = false)
        val tv = TextView(activity).apply {
            text = previewMsg
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#0F172A"))
            setTextIsSelectable(true)
            setPadding(px(14), px(10), px(14), px(10))
        }
        val scroll = ScrollView(activity).apply { addView(tv) }

        AlertDialog.Builder(activity)
            .setTitle("Kiểm tra & Log chẩn đoán")
            .setView(scroll)
            .setPositiveButton("Copy log") { _, _ ->
                val fullReport = buildDiagnosticsReport(full = true)
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("hina_translator_log", fullReport))
                Toast.makeText(activity, "Đã copy log chẩn đoán!", Toast.LENGTH_SHORT).show()
                onApplyImmersive()
            }
            .setNeutralButton("Xóa log") { _, _ ->
                synchronized(logLock) {
                    runCatching { crashFile.delete() }
                    runCatching { traceFile.delete() }
                }
                Toast.makeText(activity, "Đã xóa log.", Toast.LENGTH_SHORT).show()
                onApplyImmersive()
            }
            .setNegativeButton("Đóng") { _, _ -> onApplyImmersive() }
            .setOnDismissListener { onApplyImmersive() }
            .show()
    }

    // ─────────────────── KÉO THẢ & CO GIÃN Ô ───────────────────
    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(handle: View) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false

        handle.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = container.x
                    startY = container.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) moved = true
                    if (moved) {
                        val maxX = (viewportW - container.width).coerceAtLeast(0).toFloat()
                        val maxY = (viewportH - container.height).coerceAtLeast(0).toFloat()
                        container.x = (startX + dx).coerceIn(0f, maxX)
                        container.y = (startY + dy).coerceIn(0f, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) saveGeometryFromView()
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachResizeListener(grip: View) {
        var downRawX = 0f
        var downRawY = 0f
        var startW = 0
        var startH = 0

        grip.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startW = container.width
                    startH = container.height
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downRawX).roundToInt()
                    val dy = (ev.rawY - downRawY).roundToInt()
                    val maxW = (viewportW - container.x).roundToInt().coerceAtLeast(px(MIN_WIDTH_DP))
                    val maxH = (viewportH - container.y).roundToInt().coerceAtLeast(px(MIN_HEIGHT_DP))
                    val lp = container.layoutParams
                    lp.width = (startW + dx).coerceIn(px(MIN_WIDTH_DP), maxW)
                    lp.height = (startH + dy).coerceIn(px(MIN_HEIGHT_DP), maxH)
                    container.layoutParams = lp
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveGeometryFromView()
                    true
                }
                else -> false
            }
        }
    }

    private fun showStatus(msg: String) {
        mainHandler.post {
            if (released) return@post
            val isImportant = msg.startsWith("Cần mạng") ||
                msg.startsWith("Lỗi") ||
                msg.startsWith("Quá giờ") ||
                msg.startsWith("PixelCopy") ||
                msg.startsWith("Không khởi tạo")
            if (!hasTranslationText || isImportant) {
                resultTv.text = msg
            }
        }
    }

    private fun makeChip(
        label: String,
        fill: String,
        fg: String,
        horizPadDp: Int = 8,
        onClick: () -> Unit
    ) = TextView(activity).apply {
        text = label
        textSize = 10.5f
        gravity = Gravity.CENTER
        isSingleLine = true
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor(fg))
        background = roundBg(fill, 6f, "#66FFFFFF", 0.8f)
        setPadding(px(horizPadDp), px(2), px(horizPadDp), px(2))
        setOnClickListener { onClick() }
    }

    private fun chipLp(endMarginDp: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, px(27)
    ).apply { marginEnd = px(endMarginDp) }

    private fun roundBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * density
            setStroke((strokeDp * density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
}

package com.hinalauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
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
import android.widget.TextView
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean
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
        private const val MIN_WIDTH_DP = 196
        private const val MIN_HEIGHT_DP = 88
        private const val STRIP_HEIGHT_DP = 26
    }

    private val prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val safeKey = gameKey.ifBlank { "default" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
    private val density = activity.resources.displayMetrics.density
    private fun px(dp: Int): Int = (dp * density + 0.5f).toInt()

    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgThread = HandlerThread("HinaTranslator").apply { start() }
    private val bgHandler = Handler(bgThread.looper)

    @Volatile private var released = false
    private val inFlight = AtomicBoolean(false)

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

    // ML Kit clients (lazy + closed on release)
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
        container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            elevation = px(8).toFloat()
        }

        // Thanh công cụ mảnh phía trên khung chụp
        toolbarStrip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg("#EB0F172A", 8f, "#7DD3FC", 1f)
            setPadding(px(4), px(2), px(4), px(2))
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
        actionBtn = makeChip("Dịch", "#0EA5E9", "#FFFFFF") {
            triggerCapture(force = true)
        }
        clearBtn = makeChip("⌫", "#334155", "#E2E8F0") {
            clearResult()
        }
        val closeBtn = makeChip("✕", "#7F1D1D", "#FECACA") {
            hide()
        }

        toolbarStrip.addView(sourceBadgeBtn, chipLp(endMarginDp = 3))
        toolbarStrip.addView(langBtn, chipLp(endMarginDp = 3))
        toolbarStrip.addView(modeBtn, chipLp(endMarginDp = 3))
        // Vùng đệm kéo thả ở giữa
        toolbarStrip.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        toolbarStrip.addView(actionBtn, chipLp(endMarginDp = 3))
        toolbarStrip.addView(clearBtn, chipLp(endMarginDp = 3))
        toolbarStrip.addView(closeBtn, chipLp(endMarginDp = 0))
        container.addView(toolbarStrip)

        // Khung chữ nhật mờ (chính là vùng sẽ chụp & hiển thị bản dịch)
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
                // Ở chế độ Bấm: chạm vào ô sẽ chụp & dịch ngay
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
            textSize = 13f
            gravity = Gravity.BOTTOM or Gravity.END
            setTextColor(Color.parseColor("#CC7DD3FC"))
            setPadding(px(4), px(4), px(3), px(1))
        }
        captureBox.addView(
            resizeGrip,
            FrameLayout.LayoutParams(px(26), px(26), Gravity.BOTTOM or Gravity.END)
        )
        container.addView(captureBox)

        root.addView(container, FrameLayout.LayoutParams(px(300), px(110)))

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
        isVisible = false
        container.visibility = View.GONE
        mainHandler.removeCallbacks(autoPollRunnable)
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
        mainHandler.removeCallbacksAndMessages(null)
        bgHandler.removeCallbacksAndMessages(null)
        bgThread.quitSafely()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching { root.removeView(container) }
        } else {
            root.post { runCatching { root.removeView(container) } }
        }
        runCatching { latinRecognizer?.close() }
        runCatching { jpRecognizer?.close() }
        translators.values.forEach { runCatching { it.close() } }
        translators.clear()
        latinRecognizer = null
        jpRecognizer = null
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
        if (mode == Mode.AUTO && isVisible) triggerCapture(force = true)
    }

    private fun toggleMode() {
        mode = if (mode == Mode.MANUAL) Mode.AUTO else Mode.MANUAL
        prefs.edit().putString("mode_$safeKey", mode.name).apply()
        modeBtn.text = mode.label
        lastSignature = null
        lastOcrText = ""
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

        // Chế độ Bấm khi chưa dịch -> nền mờ nhẹ để đọc rõ chữ đang chạy bên dưới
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

    // ─────────────────── CHỤP VÙNG CHỮ (TỰ NHẬN LOẠI VIEW) ───────────────────
    private fun triggerCapture(force: Boolean) {
        if (released || !isVisible) return
        if (!inFlight.compareAndSet(false, true)) return

        val target = resolveTargetView()
        if (target == null) {
            sourceBadgeBtn.text = "??"
            if (force) showStatus("Không tìm thấy vùng hiển thị game.")
            inFlight.set(false)
            return
        }
        sourceBadgeBtn.text = target.kind.badge

        if (captureBox.width < 12 || captureBox.height < 12) {
            inFlight.set(false)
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
            inFlight.set(false)
            return
        }

        val localL = interL - tLoc[0]
        val localT = interT - tLoc[1]
        val localR = interR - tLoc[0]
        val localB = interB - tLoc[1]

        when (target.kind) {
            CaptureKind.SURFACE_VIEW -> captureFromSurfaceView(
                target.view as SurfaceView, localL, localT, localR, localB, force
            )
            CaptureKind.TEXTURE_VIEW -> captureFromTextureView(
                target.view as TextureView, localL, localT, localR, localB, force
            )
            CaptureKind.WEB_VIEW, CaptureKind.VIEW -> captureFromCanvasDraw(
                target.view, localL, localT, localR, localB, force
            )
        }
    }

    private fun captureFromSurfaceView(
        sv: SurfaceView,
        localL: Int, localT: Int, localR: Int, localB: Int,
        force: Boolean
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !sv.holder.surface.isValid) {
            if (force) showStatus("Surface chưa sẵn sàng để chụp.")
            inFlight.set(false)
            return
        }
        val sf = sv.holder.surfaceFrame
        val bufW = if (sf.width() > 0) sf.width() else sv.width
        val bufH = if (sf.height() > 0) sf.height() else sv.height
        val viewW = sv.width.coerceAtLeast(1)
        val viewH = sv.height.coerceAtLeast(1)
        val scaleX = bufW.toFloat() / viewW
        val scaleY = bufH.toFloat() / viewH

        val sL = (localL * scaleX).roundToInt().coerceIn(0, bufW - 1)
        val sT = (localT * scaleY).roundToInt().coerceIn(0, bufH - 1)
        val sR = (localR * scaleX).roundToInt().coerceIn(sL + 1, bufW)
        val sB = (localB * scaleY).roundToInt().coerceIn(sT + 1, bufH)

        val rawW = (sR - sL).coerceAtLeast(1)
        val rawH = (sB - sT).coerceAtLeast(1)
        val down = if (rawW > 1280) 1280f / rawW else 1f
        val dstW = (rawW * down).roundToInt().coerceAtLeast(1)
        val dstH = (rawH * down).roundToInt().coerceAtLeast(1)

        val dstBmp = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val srcRect = Rect(sL, sT, sR, sB)

        val started = runCatching {
            PixelCopy.request(sv, srcRect, dstBmp, { res ->
                if (res == PixelCopy.SUCCESS && !released) {
                    processCapturedBitmap(dstBmp, force)
                } else {
                    if (!dstBmp.isRecycled) dstBmp.recycle()
                    if (force) mainHandler.post { showStatus("PixelCopy lỗi (mã $res).") }
                    inFlight.set(false)
                }
            }, bgHandler)
        }.isSuccess
        if (!started) {
            if (!dstBmp.isRecycled) dstBmp.recycle()
            inFlight.set(false)
        }
    }

    private fun captureFromTextureView(
        tv: TextureView,
        localL: Int, localT: Int, localR: Int, localB: Int,
        force: Boolean
    ) {
        if (!tv.isAvailable) {
            inFlight.set(false)
            return
        }
        val full = runCatching { tv.getBitmap(tv.width, tv.height) }.getOrNull()
        if (full == null) {
            inFlight.set(false)
            return
        }
        bgHandler.post {
            val l = localL.coerceIn(0, full.width - 1)
            val t = localT.coerceIn(0, full.height - 1)
            val w = (localR - localL).coerceIn(1, full.width - l)
            val h = (localB - localT).coerceIn(1, full.height - t)
            val crop = runCatching { Bitmap.createBitmap(full, l, t, w, h) }.getOrNull()
            if (crop !== full && !full.isRecycled) full.recycle()
            if (crop != null && !released) {
                processCapturedBitmap(crop, force)
            } else {
                inFlight.set(false)
            }
        }
    }

    private fun captureFromCanvasDraw(
        view: View,
        localL: Int, localT: Int, localR: Int, localB: Int,
        force: Boolean
    ) {
        val w = (localR - localL).coerceAtLeast(1)
        val h = (localB - localT).coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val drawOk = runCatching {
            val canvas = Canvas(bmp)
            canvas.translate(-localL.toFloat(), -localT.toFloat())
            view.draw(canvas)
        }.isSuccess
        if (!drawOk) {
            if (!bmp.isRecycled) bmp.recycle()
            if (force) showStatus("Không vẽ lại được view nguồn.")
            inFlight.set(false)
            return
        }
        bgHandler.post { processCapturedBitmap(bmp, force) }
    }

    // ─────────────────── KIỂM TRA THAY ĐỔI + OCR + DỊCH OFFLINE ───────────────────
    private fun processCapturedBitmap(rawBmp: Bitmap, force: Boolean) {
        if (released) {
            if (!rawBmp.isRecycled) rawBmp.recycle()
            inFlight.set(false)
            return
        }

        val sig = computeSignature(rawBmp)
        if (!force && !hasFrameChanged(lastSignature, sig)) {
            if (!rawBmp.isRecycled) rawBmp.recycle()
            inFlight.set(false)
            return
        }
        lastSignature = sig

        // Phóng nhẹ ảnh chữ nhỏ để OCR đọc game pixel (RPG Maker) rõ hơn
        val ocrBmp = if (rawBmp.width < 560 || rawBmp.height < 110) {
            val scale = min(2.5f, max(560f / rawBmp.width.coerceAtLeast(1), 110f / rawBmp.height.coerceAtLeast(1)))
            val nw = (rawBmp.width * scale).roundToInt().coerceAtMost(1280)
            val nh = (rawBmp.height * scale).roundToInt().coerceAtMost(720)
            Bitmap.createScaledBitmap(rawBmp, nw, nh, true).also {
                if (it !== rawBmp && !rawBmp.isRecycled) rawBmp.recycle()
            }
        } else {
            rawBmp
        }

        if (force) {
            mainHandler.post { showStatus("Đang nhận diện...") }
        }

        val recognizer = getRecognizer(sourceLang)
        recognizer.process(InputImage.fromBitmap(ocrBmp, 0))
            .addOnSuccessListener { visionText ->
                if (released) {
                    inFlight.set(false)
                    return@addOnSuccessListener
                }
                val cleaned = normalizeOcrText(visionText.text, sourceLang)
                if (cleaned.length < 2) {
                    if (force) showStatus("Không đọc thấy chữ rõ trong ô.")
                    inFlight.set(false)
                    return@addOnSuccessListener
                }
                if (!force && cleaned == lastOcrText) {
                    inFlight.set(false)
                    return@addOnSuccessListener
                }
                lastOcrText = cleaned
                translateOffline(cleaned, sourceLang)
            }
            .addOnFailureListener { e ->
                if (force) showStatus("Lỗi OCR: ${e.localizedMessage ?: "không rõ"}")
                inFlight.set(false)
            }
            .addOnCompleteListener {
                if (!ocrBmp.isRecycled) ocrBmp.recycle()
            }
    }

    private fun translateOffline(text: String, lang: SourceLang) {
        val translator = getTranslator(lang)
        val doTranslate = {
            translator.translate(text)
                .addOnSuccessListener { viText ->
                    if (!released) {
                        hasTranslationText = true
                        resultTv.text = viText
                        resultTv.scrollTo(0, 0)
                        updateVisualState()
                    }
                    inFlight.set(false)
                }
                .addOnFailureListener { e ->
                    showStatus("Lỗi dịch: ${e.localizedMessage ?: "không rõ"}")
                    inFlight.set(false)
                }
        }

        if (lang in readyModels) {
            doTranslate()
        } else {
            showStatus("Đang tải gói offline ${lang.fullLabel} (~30MB, chỉ lần đầu)...")
            val conditions = DownloadConditions.Builder().build()
            translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener {
                    readyModels.add(lang)
                    if (!released) doTranslate() else inFlight.set(false)
                }
                .addOnFailureListener { e ->
                    showStatus("Cần mạng 1 lần đầu để tải gói dịch offline (${e.localizedMessage ?: "lỗi tải"}).")
                    inFlight.set(false)
                }
        }
    }

    private fun getRecognizer(lang: SourceLang): TextRecognizer {
        return when (lang) {
            SourceLang.JP -> jpRecognizer ?: TextRecognition.getClient(
                JapaneseTextRecognizerOptions.Builder().build()
            ).also { jpRecognizer = it }
            SourceLang.EN -> latinRecognizer ?: TextRecognition.getClient(
                TextRecognizerOptions.DEFAULT_OPTIONS
            ).also { latinRecognizer = it }
        }
    }

    private fun getTranslator(lang: SourceLang): Translator {
        return translators[lang] ?: Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(lang.mlKitCode)
                .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                .build()
        ).also { translators[lang] = it }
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
        val bw = bmp.width
        val bh = bmp.height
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

    // ─────────────────── DÒ TÌM VIEW & INSPECTOR KIỂM TRA WEBVIEW ───────────────────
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
        val found = mutableListOf<TargetView>()
        collectSpecialViews(activity.window.decorView, found)
        val current = resolveTargetView()
        val msg = buildString {
            appendLine("Activity: ${activity.javaClass.simpleName}")
            appendLine("Nguồn đang chụp: ${current?.let { "${it.kind.badge} (${it.view.javaClass.simpleName})" } ?: "Không thấy"}")
            appendLine()
            if (found.isEmpty()) {
                append("Không thấy WebView, SurfaceView hay TextureView nào trong cây View (đang dùng fallback View.draw).")
            } else {
                appendLine("Danh sách phát hiện (${found.size}):")
                found.forEachIndexed { i, tv ->
                    val vis = when (tv.view.visibility) {
                        View.VISIBLE -> "VISIBLE"
                        View.INVISIBLE -> "INVISIBLE"
                        else -> "GONE"
                    }
                    val mark = if (tv.view === current?.view) " ★" else ""
                    appendLine("${i + 1}. [${tv.kind.badge}] ${tv.view.javaClass.name}$mark")
                    appendLine("   ${tv.view.width}×${tv.view.height}px • $vis")
                }
            }
        }
        AlertDialog.Builder(activity)
            .setTitle("Kiểm tra lớp hiển thị")
            .setMessage(msg)
            .setPositiveButton("Đóng") { _, _ -> onApplyImmersive() }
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
            if (!hasTranslationText) {
                resultTv.text = msg
            } else {
                // Đang giữ bản dịch cũ thì chỉ đổi khi lỗi nghiêm trọng hoặc force
                if (msg.startsWith("Cần mạng") || msg.startsWith("Lỗi")) {
                    resultTv.text = msg
                }
            }
        }
    }

    private fun makeChip(label: String, fill: String, fg: String, onClick: () -> Unit) =
        TextView(activity).apply {
            text = label
            textSize = 9.8f
            gravity = Gravity.CENTER
            isSingleLine = true
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(fg))
            background = roundBg(fill, 6f, "#66FFFFFF", 0.7f)
            setPadding(px(7), px(2), px(7), px(2))
            setOnClickListener { onClick() }
        }

    private fun chipLp(endMarginDp: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, px(21)
    ).apply { marginEnd = px(endMarginDp) }

    private fun roundBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * density
            setStroke((strokeDp * density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
}

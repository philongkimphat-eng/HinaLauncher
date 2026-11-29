package com.hinalauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.sin

internal class LobbyMusicWidget(context: Context) : LinearLayout(context) {

    var onDiscClick: (() -> Unit)? = null
    var onSkipClick: (() -> Unit)? = null

    private val discView: VinylDiscView
    private val titleText: TextView
    private val waveView: SoundWaveView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            val d = resources.displayMetrics.density
            setColor(Color.parseColor("#78070E1A"))
            cornerRadius = 11f * d
            setStroke((1f * d).toInt().coerceAtLeast(1), Color.parseColor("#557DD3FC"))
        }
        setPadding(px(6), px(5), px(8), px(5))

        discView = VinylDiscView(context).apply {
            layoutParams = LayoutParams(px(32), px(32)).apply { marginEnd = px(7) }
            ModManagerUi.attachPressAnim(this)
            setOnClickListener { onDiscClick?.invoke() }
        }
        addView(discView)

        val rightCol = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            ModManagerUi.attachPressAnim(this)
            setOnClickListener { onSkipClick?.invoke() }
        }

        titleText = TextView(context).apply {
            text = "♪ Chưa có nhạc sảnh"
            textSize = 10.5f
            setTextColor(Color.parseColor("#F1F5F9"))
            setTypeface(null, Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            isFocusable = true
            isFocusableInTouchMode = false
            setShadowLayer(4f, 0f, 1f, Color.parseColor("#DD000000"))
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = px(3) }
        }
        rightCol.addView(titleText)

        waveView = SoundWaveView(context).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(13))
        }
        rightCol.addView(waveView)

        addView(rightCol)
    }

    fun updateState(trackName: String?, isPlaying: Boolean) {
        val clean = trackName?.trim().orEmpty()
        titleText.text = when {
            clean.isEmpty() -> "♪ Chưa có nhạc sảnh"
            isPlaying -> "♪ $clean"
            else -> "❚❚ $clean"
        }
        titleText.isSelected = true
        discView.setPlaying(isPlaying)
        waveView.setPlaying(isPlaying, clean.hashCode())
    }

    fun release() {
        discView.stopAnim()
        waveView.stopAnim()
    }

    private fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

    private class VinylDiscView(context: Context) : View(context) {
        private var playing = false
        private var angle = 0f
        private var speed = 0f
        private var lastMs = System.currentTimeMillis()
        private var attached = false

        private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#0F172A")
        }
        private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * resources.displayMetrics.density
            color = Color.parseColor("#38CBD5E1")
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * resources.displayMetrics.density
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val accentArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.2f * resources.displayMetrics.density
            color = Color.parseColor("#CC7DD3FC")
        }
        private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#090E1A")
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 1.6f * resources.displayMetrics.density
            color = Color.parseColor("#4DFFFFFF")
        }
        private val arcRect = RectF()
        private val shineRect = RectF()

        fun setPlaying(isPlaying: Boolean) {
            playing = isPlaying
            lastMs = System.currentTimeMillis()
            if (attached) postInvalidateOnAnimation()
        }

        fun stopAnim() {
            playing = false
            speed = 0f
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            attached = true
            lastMs = System.currentTimeMillis()
            postInvalidateOnAnimation()
        }

        override fun onDetachedFromWindow() {
            attached = false
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            val now = System.currentTimeMillis()
            val dt = ((now - lastMs).coerceIn(0L, 60L)) / 1000f
            lastMs = now

            val targetSpeed = if (playing) 82f else 0f
            speed += (targetSpeed - speed) * (dt * 6f).coerceAtMost(1f)
            if (!playing && speed < 0.8f) speed = 0f
            angle = (angle + speed * dt) % 360f

            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = (minOf(w, h) * 0.5f) - borderPaint.strokeWidth

            // Nen dia than + ranh dia
            canvas.drawCircle(cx, cy, r, discPaint)
            canvas.drawCircle(cx, cy, r * 0.78f, groovePaint)
            canvas.drawCircle(cx, cy, r * 0.60f, groovePaint)

            // Phan xoay theo goc angle
            canvas.save()
            canvas.rotate(angle, cx, cy)

            arcRect.set(cx - r * 0.70f, cy - r * 0.70f, cx + r * 0.70f, cy + r * 0.70f)
            canvas.drawArc(arcRect, -25f, 65f, false, accentArcPaint)
            canvas.drawArc(arcRect, 155f, 45f, false, accentArcPaint)

            // Nhan mau o tam dia
            labelPaint.shader = LinearGradient(
                cx - r * 0.42f, cy - r * 0.42f, cx + r * 0.42f, cy + r * 0.42f,
                Color.parseColor("#38BDF8"), Color.parseColor("#4ADE80"),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 0.42f, labelPaint)
            canvas.drawCircle(cx + r * 0.22f, cy, r * 0.08f, dotPaint)
            canvas.drawCircle(cx, cy, r * 0.14f, holePaint)
            canvas.restore()

            // Anh phan chieu co dinh + vien sang khi dang phat
            shineRect.set(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f)
            canvas.drawArc(shineRect, -135f, 52f, false, shinePaint)

            borderPaint.color = Color.parseColor(if (playing) "#CC4ADE80" else "#6694A3B8")
            canvas.drawCircle(cx, cy, r, borderPaint)

            if (attached && (playing || speed > 0f)) {
                postInvalidateDelayed(24L)
            }
        }
    }

    private class SoundWaveView(context: Context) : View(context) {
        private val barCount = 18
        private val levels = FloatArray(barCount) { 0.14f }
        private var playing = false
        private var seed = 7
        private var phase = 0f
        private var lastMs = System.currentTimeMillis()
        private var attached = false

        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val barRect = RectF()
        private var cachedW = 0f

        fun setPlaying(isPlaying: Boolean, trackSeed: Int) {
            playing = isPlaying
            seed = abs(trackSeed % 97) + 3
            lastMs = System.currentTimeMillis()
            if (attached) postInvalidateOnAnimation()
        }

        fun stopAnim() {
            playing = false
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            attached = true
            lastMs = System.currentTimeMillis()
            postInvalidateOnAnimation()
        }

        override fun onDetachedFromWindow() {
            attached = false
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 2f) return

            if (w != cachedW) {
                cachedW = w
                barPaint.shader = LinearGradient(
                    0f, h, w, 0f,
                    intArrayOf(
                        Color.parseColor("#38BDF8"),
                        Color.parseColor("#4ADE80"),
                        Color.parseColor("#FDE047")
                    ),
                    floatArrayOf(0f, 0.58f, 1f),
                    Shader.TileMode.CLAMP
                )
            }

            val now = System.currentTimeMillis()
            val dt = ((now - lastMs).coerceIn(0L, 60L)) / 1000f
            lastMs = now
            if (playing) phase += dt * 4.4f

            var stillSettling = false
            val gap = (w * 0.022f).coerceAtLeast(1.5f * resources.displayMetrics.density)
            val barW = ((w - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
            val radius = barW * 0.5f

            val beatPulse = 0.65f + 0.35f * sin(phase * 1.45f + seed * 0.1f).toFloat()

            for (i in 0 until barCount) {
                val target = if (playing) {
                    val pos = i.toFloat() / (barCount - 1)
                    val envelope = 0.55f + 0.45f * sin(pos * Math.PI).toFloat()
                    val w1 = abs(sin(phase * (1.15f + (i % 5) * 0.22f) + i * 0.72f + seed)).toFloat()
                    val w2 = abs(sin(phase * 2.35f - i * 0.48f + seed * 0.3f)).toFloat()
                    (0.18f + (w1 * 0.55f + w2 * 0.45f) * envelope * beatPulse).coerceIn(0.16f, 1f)
                } else {
                    0.14f
                }

                val factor = if (target > levels[i]) 0.42f else 0.18f
                levels[i] += (target - levels[i]) * factor
                if (!playing && abs(levels[i] - 0.14f) > 0.015f) {
                    stillSettling = true
                }

                val barH = (levels[i] * h).coerceAtLeast(2.2f * resources.displayMetrics.density)
                val left = i * (barW + gap)
                barRect.set(left, h - barH, left + barW, h)
                canvas.drawRoundRect(barRect, radius, radius, barPaint)
            }

            if (attached && (playing || stillSettling)) {
                postInvalidateDelayed(26L)
            }
        }
    }
}

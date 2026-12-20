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
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.sin

internal class LobbyMusicWidget(context: Context) : LinearLayout(context) {

    var onDiscClick: (() -> Unit)? = null
    var onSkipClick: (() -> Unit)? = null

    private val discView: VinylDiscView
    private val statusChip: TextView
    private val titleText: TextView
    private val waveView: SoundWaveView

    init {
        val d = resources.displayMetrics.density
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#ECFAFDFF"))
            cornerRadius = 10f * d
            setStroke((1.4f * d).toInt().coerceAtLeast(1), Color.parseColor("#D97DD3FC"))
        }
        elevation = 4f * d
        setPadding(px(7), px(5), px(8), px(5))

        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = px(3) }
        }

        discView = VinylDiscView(context).apply {
            layoutParams = LayoutParams(px(26), px(26)).apply { marginEnd = px(6) }
            setOnClickListener {
                playToggleBounce()
                onDiscClick?.invoke()
            }
        }
        topRow.addView(discView)

        val metaCol = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                playSkipNudge()
                onSkipClick?.invoke()
            }
        }

        statusChip = TextView(context).apply {
            text = "♪ BGM"
            textSize = 7.2f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0284C7"))
                cornerRadius = 4f * d
            }
            setPadding(px(5), px(1), px(5), px(1))
        }
        metaCol.addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(statusChip)
        })

        titleText = TextView(context).apply {
            text = "Chưa có nhạc sảnh"
            textSize = 9.8f
            setTextColor(Color.parseColor("#16325C"))
            setTypeface(null, Typeface.BOLD)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSelected = true
            isFocusable = true
            isFocusableInTouchMode = false
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = px(1) }
        }
        metaCol.addView(titleText)

        topRow.addView(metaCol)
        addView(topRow)

        waveView = SoundWaveView(context).apply {
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(17))
            setOnClickListener {
                playSkipNudge()
                onSkipClick?.invoke()
            }
        }
        addView(waveView)
    }

    fun updateState(trackName: String?, isPlaying: Boolean) {
        val d = resources.displayMetrics.density
        val clean = trackName?.trim().orEmpty()
        titleText.text = if (clean.isEmpty()) "Chưa có nhạc sảnh" else clean
        titleText.isSelected = true

        statusChip.text = when {
            clean.isEmpty() -> "NO AUDIO"
            isPlaying -> "♪ BGM"
            else -> "❚❚ TẮT"
        }
        statusChip.background = GradientDrawable().apply {
            setColor(
                Color.parseColor(
                    when {
                        clean.isEmpty() -> "#64748B"
                        isPlaying -> "#0284C7"
                        else -> "#94A3B8"
                    }
                )
            )
            cornerRadius = 4f * d
        }
        discView.setPlaying(isPlaying)
        waveView.setPlaying(isPlaying, clean.hashCode())
    }

    fun playToggleBounce() {
        discView.animate().cancel()
        discView.scaleX = 0.8f
        discView.scaleY = 0.8f
        discView.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(2.8f))
            .start()

        animate().cancel()
        scaleX = 0.96f
        scaleY = 0.95f
        animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(240L)
            .setInterpolator(OvershootInterpolator(2.0f))
            .start()
    }

    fun playSkipNudge() {
        animate().cancel()
        val nudge = px(9).toFloat()
        animate()
            .translationX(nudge)
            .alpha(0.86f)
            .setDuration(85L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(240L)
                    .setInterpolator(OvershootInterpolator(2.4f))
                    .start()
            }
            .start()
    }

    fun release() {
        animate().cancel()
        discView.animate().cancel()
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
            color = Color.parseColor("#16325C")
        }
        private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * resources.displayMetrics.density
            color = Color.parseColor("#44CBD5E1")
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
            strokeWidth = 2f * resources.displayMetrics.density
            color = Color.parseColor("#D97DD3FC")
        }
        private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#F8FBFF")
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val arcRect = RectF()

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

            val targetSpeed = if (playing) 88f else 0f
            speed += (targetSpeed - speed) * (dt * 6f).coerceAtMost(1f)
            if (!playing && speed < 0.8f) speed = 0f
            angle = (angle + speed * dt) % 360f

            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = (minOf(w, h) * 0.5f) - borderPaint.strokeWidth

            canvas.drawCircle(cx, cy, r, discPaint)
            canvas.drawCircle(cx, cy, r * 0.78f, groovePaint)
            canvas.drawCircle(cx, cy, r * 0.60f, groovePaint)

            canvas.save()
            canvas.rotate(angle, cx, cy)
            arcRect.set(cx - r * 0.70f, cy - r * 0.70f, cx + r * 0.70f, cy + r * 0.70f)
            canvas.drawArc(arcRect, -25f, 65f, false, accentArcPaint)
            canvas.drawArc(arcRect, 155f, 45f, false, accentArcPaint)

            labelPaint.shader = LinearGradient(
                cx - r * 0.44f, cy - r * 0.44f, cx + r * 0.44f, cy + r * 0.44f,
                Color.parseColor("#0284C7"), Color.parseColor("#38BDF8"),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 0.44f, labelPaint)
            canvas.drawCircle(cx + r * 0.22f, cy, r * 0.08f, dotPaint)
            canvas.drawCircle(cx, cy, r * 0.14f, holePaint)
            canvas.restore()

            borderPaint.color = Color.parseColor(if (playing) "#CC0284C7" else "#8094A3B8")
            canvas.drawCircle(cx, cy, r, borderPaint)

            if (attached && (playing || speed > 0f)) {
                postInvalidateDelayed(24L)
            }
        }
    }

    private class SoundWaveView(context: Context) : View(context) {
        private val barCount = 18
        private val levels = FloatArray(barCount) { 0.16f }
        private var playing = false
        private var seed = 7
        private var phase = 0f
        private var lastMs = System.currentTimeMillis()
        private var attached = false

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#180284C7")
        }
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
                        Color.parseColor("#0284C7"),
                        Color.parseColor("#38BDF8"),
                        Color.parseColor("#22C55E"),
                        Color.parseColor("#F59E0B")
                    ),
                    floatArrayOf(0f, 0.45f, 0.78f, 1f),
                    Shader.TileMode.CLAMP
                )
            }

            val now = System.currentTimeMillis()
            val dt = ((now - lastMs).coerceIn(0L, 60L)) / 1000f
            lastMs = now
            if (playing) phase += dt * 4.5f

            var stillSettling = false
            val gap = (w * 0.022f).coerceAtLeast(1.8f * resources.displayMetrics.density)
            val barW = ((w - gap * (barCount - 1)) / barCount).coerceAtLeast(2.2f)
            val radius = barW * 0.5f
            val beatPulse = 0.65f + 0.35f * sin(phase * 1.45f + seed * 0.1f).toFloat()

            for (i in 0 until barCount) {
                val left = i * (barW + gap)
                barRect.set(left, 0f, left + barW, h)
                canvas.drawRoundRect(barRect, radius, radius, trackPaint)

                val target = if (playing) {
                    val pos = i.toFloat() / (barCount - 1)
                    val envelope = 0.52f + 0.48f * sin(pos * Math.PI).toFloat()
                    val w1 = abs(sin(phase * (1.15f + (i % 5) * 0.22f) + i * 0.72f + seed)).toFloat()
                    val w2 = abs(sin(phase * 2.35f - i * 0.48f + seed * 0.3f)).toFloat()
                    (0.18f + (w1 * 0.55f + w2 * 0.45f) * envelope * beatPulse).coerceIn(0.16f, 1f)
                } else {
                    0.16f
                }

                val factor = if (target > levels[i]) 0.42f else 0.18f
                levels[i] += (target - levels[i]) * factor
                if (!playing && abs(levels[i] - 0.16f) > 0.015f) {
                    stillSettling = true
                }

                val barH = (levels[i] * h).coerceAtLeast(2.4f * resources.displayMetrics.density)
                barRect.set(left, h - barH, left + barW, h)
                canvas.drawRoundRect(barRect, radius, radius, barPaint)
            }

            if (attached && (playing || stillSettling)) {
                postInvalidateDelayed(26L)
            }
        }
    }
}

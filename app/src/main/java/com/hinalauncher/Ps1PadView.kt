package com.hinalauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

class Ps1PadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        // Khop bitmask RETRO_DEVICE_ID_JOYPAD_* trong hina_libretro_host.c
        const val BTN_CROSS = 0    // B
        const val BTN_SQUARE = 1   // Y
        const val BTN_SELECT = 2
        const val BTN_START = 3
        const val BTN_UP = 4
        const val BTN_DOWN = 5
        const val BTN_LEFT = 6
        const val BTN_RIGHT = 7
        const val BTN_CIRCLE = 8   // A
        const val BTN_TRIANGLE = 9 // X
        const val BTN_L1 = 10      // L
        const val BTN_R1 = 11      // R
        const val BTN_L2 = 12
        const val BTN_R2 = 13
    }

    var onMaskChanged: ((Int) -> Unit)? = null

    private data class CircleBtn(
        val bit: Int,
        val symbol: String,
        val accent: Int,
        var cx: Float = 0f,
        var cy: Float = 0f,
        var r: Float = 0f
    )

    private data class PillBtn(
        val bit: Int,
        val label: String,
        val rect: RectF = RectF()
    )

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private var padMask = 0
    private var dpadCx = 0f
    private var dpadCy = 0f
    private var dpadR = 0f

    private val faceButtons = listOf(
        CircleBtn(BTN_TRIANGLE, "△", Color.parseColor("#4ADE80")),
        CircleBtn(BTN_CIRCLE, "○", Color.parseColor("#FB7185")),
        CircleBtn(BTN_CROSS, "✕", Color.parseColor("#38BDF8")),
        CircleBtn(BTN_SQUARE, "□", Color.parseColor("#F472B6"))
    )

    private val shoulderButtons = listOf(
        PillBtn(BTN_L2, "L2"),
        PillBtn(BTN_L1, "L1"),
        PillBtn(BTN_R1, "R1"),
        PillBtn(BTN_R2, "R2")
    )

    private val centerButtons = listOf(
        PillBtn(BTN_SELECT, "SELECT"),
        PillBtn(BTN_START, "START")
    )

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.8f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val arrowPath = Path()
    private val tempRect = RectF()

    // Tong xanh navy kinh trong kieu Blue Archive de nut noi gon tren nen game
    private val colorIdleFill = Color.argb(132, 22, 50, 92)
    private val colorIdleStroke = Color.argb(192, 125, 211, 252)
    private val colorActiveFill = Color.argb(225, 56, 189, 248)
    private val colorActiveStroke = Color.argb(250, 255, 255, 255)

    fun setPadVisible(visible: Boolean) {
        if (!visible) clearAll()
        visibility = if (visible) VISIBLE else GONE
    }

    fun clearAll() {
        if (padMask != 0) {
            padMask = 0
            onMaskChanged?.invoke(0)
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val unit = min(w.toFloat(), h.toFloat())
        val sidePad = dp(20f)
        val bottomPad = dp(22f)
        val topPad = dp(12f)

        // Cum D-Pad ben trai
        dpadR = (unit * 0.19f).coerceIn(dp(64f), dp(92f))
        dpadCx = sidePad + dpadR
        dpadCy = h - bottomPad - dpadR

        // Cum 4 nut mat ben phai
        val btnR = (unit * 0.080f).coerceIn(dp(26f), dp(38f))
        val spread = (btnR * 1.92f).coerceAtLeast(dp(50f))
        val faceCx = w - sidePad - spread - btnR
        val faceCy = h - bottomPad - spread - btnR

        faceButtons[0].apply { cx = faceCx; cy = faceCy - spread; r = btnR } // △
        faceButtons[1].apply { cx = faceCx + spread; cy = faceCy; r = btnR } // ○
        faceButtons[2].apply { cx = faceCx; cy = faceCy + spread; r = btnR } // ✕
        faceButtons[3].apply { cx = faceCx - spread; cy = faceCy; r = btnR } // □

        // Nut vai L2 / L1 va R1 / R2 o goc tren
        val shW = (unit * 0.165f).coerceIn(dp(58f), dp(80f))
        val shH = dp(38f)
        val shGap = dp(10f)
        shoulderButtons[0].rect.set(sidePad, topPad, sidePad + shW, topPad + shH)
        shoulderButtons[1].rect.set(sidePad + shW + shGap, topPad, sidePad + shW * 2f + shGap, topPad + shH)
        shoulderButtons[2].rect.set(w - sidePad - shW * 2f - shGap, topPad, w - sidePad - shW - shGap, topPad + shH)
        shoulderButtons[3].rect.set(w - sidePad - shW, topPad, w - sidePad, topPad + shH)

        // Nut SELECT / START o giua canh duoi
        val selW = dp(76f)
        val selH = dp(28f)
        val selGap = dp(26f)
        val selY = h - dp(16f) - selH
        val midX = w * 0.5f
        centerButtons[0].rect.set(midX - selGap * 0.5f - selW, selY, midX - selGap * 0.5f, selY + selH)
        centerButtons[1].rect.set(midX + selGap * 0.5f, selY, midX + selGap * 0.5f + selW, selY + selH)
    }

    private fun isPressed(bit: Int): Boolean = ((padMask ushr bit) and 1) != 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            clearAll()
            return true
        }

        val skipIndex = if (action == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        var newMask = 0
        var handledAny = false

        for (i in 0 until event.pointerCount) {
            if (i == skipIndex) continue
            val x = event.getX(i)
            val y = event.getY(i)
            val pointerMask = hitTestPoint(x, y)
            if (pointerMask != 0) {
                handledAny = true
                newMask = newMask or pointerMask
            }
        }

        if (action == MotionEvent.ACTION_DOWN && !handledAny) {
            return false
        }

        if (newMask != padMask) {
            padMask = newMask
            onMaskChanged?.invoke(newMask)
            invalidate()
        }
        return true
    }

    private fun hitTestPoint(x: Float, y: Float): Int {
        var mask = 0

        val dx = x - dpadCx
        val dy = y - dpadCy
        val dist = hypot(dx, dy)
        if (dist <= dpadR * 1.38f) {
            if (dist >= dpadR * 0.20f) {
                val nx = dx / dist
                val ny = dy / dist
                if (nx <= -0.38f) mask = mask or (1 shl BTN_LEFT)
                if (nx >= 0.38f) mask = mask or (1 shl BTN_RIGHT)
                if (ny <= -0.38f) mask = mask or (1 shl BTN_UP)
                if (ny >= 0.38f) mask = mask or (1 shl BTN_DOWN)
            }
            return mask
        }

        for (btn in faceButtons) {
            if (hypot(x - btn.cx, y - btn.cy) <= btn.r * 1.28f) {
                mask = mask or (1 shl btn.bit)
            }
        }
        if (mask != 0) return mask

        val shPad = dp(8f)
        for (btn in shoulderButtons) {
            tempRect.set(btn.rect)
            tempRect.inset(-shPad, -shPad)
            if (tempRect.contains(x, y)) {
                return 1 shl btn.bit
            }
        }

        val cPad = dp(10f)
        for (btn in centerButtons) {
            tempRect.set(btn.rect)
            tempRect.inset(-cPad, -cPad)
            if (tempRect.contains(x, y)) {
                return 1 shl btn.bit
            }
        }

        return 0
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        drawDpad(canvas)

        for (btn in faceButtons) {
            val active = isPressed(btn.bit)
            bgPaint.color = if (active) {
                Color.argb(225, Color.red(btn.accent), Color.green(btn.accent), Color.blue(btn.accent))
            } else colorIdleFill
            strokePaint.color = if (active) Color.WHITE else btn.accent
            strokePaint.alpha = if (active) 250 else 210
            canvas.drawCircle(btn.cx, btn.cy, btn.r, bgPaint)
            canvas.drawCircle(btn.cx, btn.cy, btn.r, strokePaint)

            textPaint.color = if (active) Color.parseColor("#0F2942") else btn.accent
            textPaint.textSize = btn.r * 1.05f
            val baseY = btn.cy - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(btn.symbol, btn.cx, baseY, textPaint)
        }

        for (btn in shoulderButtons) {
            drawPill(canvas, btn, dp(10f), dp(13f))
        }

        for (btn in centerButtons) {
            drawPill(canvas, btn, dp(14f), dp(10.5f))
        }
    }

    private fun drawDpad(canvas: Canvas) {
        bgPaint.color = Color.argb(102, 22, 50, 92)
        strokePaint.color = Color.argb(150, 186, 230, 253)
        canvas.drawCircle(dpadCx, dpadCy, dpadR * 1.08f, bgPaint)
        canvas.drawCircle(dpadCx, dpadCy, dpadR * 1.08f, strokePaint)

        val armW = dpadR * 0.56f
        val armLen = dpadR * 0.94f
        val corner = dp(8f)

        drawDpadArm(canvas, BTN_UP, RectF(dpadCx - armW * 0.5f, dpadCy - armLen, dpadCx + armW * 0.5f, dpadCy - armW * 0.2f), corner, 0f, -1f)
        drawDpadArm(canvas, BTN_DOWN, RectF(dpadCx - armW * 0.5f, dpadCy + armW * 0.2f, dpadCx + armW * 0.5f, dpadCy + armLen), corner, 0f, 1f)
        drawDpadArm(canvas, BTN_LEFT, RectF(dpadCx - armLen, dpadCy - armW * 0.5f, dpadCx - armW * 0.2f, dpadCy + armW * 0.5f), corner, -1f, 0f)
        drawDpadArm(canvas, BTN_RIGHT, RectF(dpadCx + armW * 0.2f, dpadCy - armW * 0.5f, dpadCx + armLen, dpadCy + armW * 0.5f), corner, 1f, 0f)

        bgPaint.color = Color.argb(165, 34, 66, 112)
        canvas.drawCircle(dpadCx, dpadCy, armW * 0.36f, bgPaint)
    }

    private fun drawDpadArm(
        canvas: Canvas,
        bit: Int,
        rect: RectF,
        corner: Float,
        dirX: Float,
        dirY: Float
    ) {
        val active = isPressed(bit)
        bgPaint.color = if (active) colorActiveFill else colorIdleFill
        strokePaint.color = if (active) colorActiveStroke else colorIdleStroke
        canvas.drawRoundRect(rect, corner, corner, bgPaint)
        canvas.drawRoundRect(rect, corner, corner, strokePaint)

        val cx = rect.centerX() + dirX * dp(4f)
        val cy = rect.centerY() + dirY * dp(4f)
        val s = dp(6.5f)
        arrowPath.reset()
        arrowPath.moveTo(cx + dirX * s, cy + dirY * s)
        arrowPath.lineTo(cx - dirX * s * 0.65f - dirY * s * 0.78f, cy - dirY * s * 0.65f + dirX * s * 0.78f)
        arrowPath.lineTo(cx - dirX * s * 0.65f + dirY * s * 0.78f, cy - dirY * s * 0.65f - dirX * s * 0.78f)
        arrowPath.close()

        bgPaint.color = if (active) Color.parseColor("#0F2942") else Color.argb(235, 224, 242, 254)
        canvas.drawPath(arrowPath, bgPaint)
    }

    private fun drawPill(canvas: Canvas, btn: PillBtn, radius: Float, textPx: Float) {
        val active = isPressed(btn.bit)
        bgPaint.color = if (active) colorActiveFill else colorIdleFill
        strokePaint.color = if (active) colorActiveStroke else colorIdleStroke
        canvas.drawRoundRect(btn.rect, radius, radius, bgPaint)
        canvas.drawRoundRect(btn.rect, radius, radius, strokePaint)

        textPaint.color = if (active) Color.parseColor("#0F2942") else Color.argb(245, 240, 249, 255)
        textPaint.textSize = textPx
        val baseY = btn.rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(btn.label, btn.rect.centerX(), baseY, textPaint)
    }
}

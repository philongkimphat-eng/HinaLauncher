package com.hinalauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class PspPadView(context: Context) : View(context) {

    companion object {
        // Khop thu tu bit RETRO_DEVICE_ID_JOYPAD_* trong hina_libretro_host.c & PPSSPP
        const val MASK_CROSS = 1 shl 0     // B
        const val MASK_SQUARE = 1 shl 1    // Y
        const val MASK_SELECT = 1 shl 2
        const val MASK_START = 1 shl 3
        const val MASK_UP = 1 shl 4
        const val MASK_DOWN = 1 shl 5
        const val MASK_LEFT = 1 shl 6
        const val MASK_RIGHT = 1 shl 7
        const val MASK_CIRCLE = 1 shl 8    // A
        const val MASK_TRIANGLE = 1 shl 9  // X
        const val MASK_L = 1 shl 10
        const val MASK_R = 1 shl 11

        private const val KIND_FIXED = 1
        private const val KIND_DPAD = 2
        private const val KIND_FACE = 3

        private const val STICK_DEADZONE = 0.10f
        private const val ANALOG_MAX = 32767
    }

    var onMaskChanged: ((Int) -> Unit)? = null
    var onAnalogChanged: ((Int, Int) -> Unit)? = null

    private var padVisible = true
    private var currentMask = 0
    private var currentAnalogX = 0
    private var currentAnalogY = 0

    // Multi-touch state
    private var stickPointerId = -1
    private var stickKnobDx = 0f
    private var stickKnobDy = 0f
    private val pointerKinds = HashMap<Int, Int>()
    private val pointerMasks = HashMap<Int, Int>()

    // Geometry (recomputed on size change)
    private val lRect = RectF()
    private val rRect = RectF()
    private val selectRect = RectF()
    private val startRect = RectF()
    private val drawRect = RectF()

    private var dpadCx = 0f
    private var dpadCy = 0f
    private var dpadR = 0f

    private var stickCx = 0f
    private var stickCy = 0f
    private var stickBaseR = 0f
    private var stickMaxTravel = 0f

    private var faceCx = 0f
    private var faceCy = 0f
    private var faceOffset = 0f
    private var btnR = 0f
    private var triX = 0f; private var triY = 0f
    private var cirX = 0f; private var cirY = 0f
    private var crsX = 0f; private var crsY = 0f
    private var sqrX = 0f; private var sqrY = 0f

    private val d = context.resources.displayMetrics.density

    // Reusable paints & paths
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val dpadPath = Path()
    private val glyphPath = Path()

    // Blue Archive translucent palette matching RetroActivity
    private val colBgIdle = Color.argb(118, 22, 50, 92)
    private val colBgPressed = Color.argb(210, 14, 165, 233)
    private val colStrokeIdle = Color.argb(165, 125, 211, 252)
    private val colStrokePressed = Color.argb(245, 253, 224, 71)
    private val colTextIdle = Color.argb(235, 240, 249, 255)
    private val colTextPressed = Color.parseColor("#0F2942")
    private val colWellBg = Color.argb(86, 15, 34, 62)

    fun setPadVisible(visible: Boolean) {
        if (!visible) clearAll()
        padVisible = visible
        visibility = if (visible) View.VISIBLE else View.GONE
        invalidate()
    }

    fun clearAll() {
        stickPointerId = -1
        stickKnobDx = 0f
        stickKnobDy = 0f
        pointerKinds.clear()
        pointerMasks.clear()
        emitAnalog(0, 0)
        emitMask(0)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        val u = min(w, h).toFloat()
        val marginX = u * 0.055f
        val topY = u * 0.045f
        val shoulderW = u * 0.28f
        val shoulderH = u * 0.115f

        lRect.set(marginX, topY, marginX + shoulderW, topY + shoulderH)
        rRect.set(w - marginX - shoulderW, topY, w - marginX, topY + shoulderH)

        // Left side: D-Pad above, Analog stick below (classic PSP layout)
        dpadCx = marginX + u * 0.20f
        dpadCy = h * 0.42f
        dpadR = u * 0.16f

        stickCx = marginX + u * 0.20f
        stickCy = h * 0.78f
        stickBaseR = u * 0.132f
        stickMaxTravel = stickBaseR * 0.72f

        // Right side: Face buttons diamond
        faceCx = w - marginX - u * 0.22f
        faceCy = h * 0.61f
        faceOffset = u * 0.155f
        btnR = u * 0.082f

        triX = faceCx; triY = faceCy - faceOffset
        cirX = faceCx + faceOffset; cirY = faceCy
        crsX = faceCx; crsY = faceCy + faceOffset
        sqrX = faceCx - faceOffset; sqrY = faceCy

        // Bottom center: SELECT & START
        val pillW = u * 0.165f
        val pillH = u * 0.072f
        val pillGap = u * 0.055f
        val pillTop = h - u * 0.04f - pillH
        selectRect.set(w * 0.5f - pillGap * 0.5f - pillW, pillTop, w * 0.5f - pillGap * 0.5f, pillTop + pillH)
        startRect.set(w * 0.5f + pillGap * 0.5f, pillTop, w * 0.5f + pillGap * 0.5f + pillW, pillTop + pillH)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!padVisible || width == 0 || height == 0) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val pid = event.getPointerId(0)
                val hit = handlePointerDown(pid, event.getX(0), event.getY(0))
                if (hit) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    invalidate()
                }
                return hit
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                if (handlePointerDown(pid, event.getX(idx), event.getY(idx))) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                var dirty = false
                for (i in 0 until event.pointerCount) {
                    val pid = event.getPointerId(i)
                    val x = event.getX(i)
                    val y = event.getY(i)
                    if (pid == stickPointerId) {
                        updateStick(x, y)
                        dirty = true
                    } else {
                        when (pointerKinds[pid]) {
                            KIND_DPAD -> {
                                val m = computeDpadMask(x, y)
                                if (pointerMasks[pid] != m) {
                                    pointerMasks[pid] = m
                                    dirty = true
                                }
                            }
                            KIND_FACE -> {
                                val m = computeFaceMask(x, y)
                                if (pointerMasks[pid] != m) {
                                    pointerMasks[pid] = m
                                    dirty = true
                                }
                            }
                        }
                    }
                }
                if (dirty) {
                    recomputeMask()
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                releasePointer(pid)
                recomputeMask()
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                clearAll()
                return true
            }
        }
        return false
    }

    private fun handlePointerDown(pid: Int, x: Float, y: Float): Boolean {
        // Check analog stick first
        if (stickPointerId == -1 && hypot(x - stickCx, y - stickCy) <= stickBaseR * 1.45f) {
            stickPointerId = pid
            updateStick(x, y)
            return true
        }

        // Fixed shoulder & menu pills (with slight touch padding)
        val pad = d * 6f
        when {
            containsExpanded(lRect, x, y, pad) -> {
                pointerKinds[pid] = KIND_FIXED
                pointerMasks[pid] = MASK_L
                recomputeMask()
                return true
            }
            containsExpanded(rRect, x, y, pad) -> {
                pointerKinds[pid] = KIND_FIXED
                pointerMasks[pid] = MASK_R
                recomputeMask()
                return true
            }
            containsExpanded(selectRect, x, y, pad) -> {
                pointerKinds[pid] = KIND_FIXED
                pointerMasks[pid] = MASK_SELECT
                recomputeMask()
                return true
            }
            containsExpanded(startRect, x, y, pad) -> {
                pointerKinds[pid] = KIND_FIXED
                pointerMasks[pid] = MASK_START
                recomputeMask()
                return true
            }
        }

        // D-Pad zone
        if (hypot(x - dpadCx, y - dpadCy) <= dpadR * 1.25f) {
            pointerKinds[pid] = KIND_DPAD
            pointerMasks[pid] = computeDpadMask(x, y)
            recomputeMask()
            return true
        }

        // Face buttons diamond zone
        val faceMask = computeFaceMask(x, y)
        if (faceMask != 0 || hypot(x - faceCx, y - faceCy) <= faceOffset + btnR * 1.15f) {
            pointerKinds[pid] = KIND_FACE
            pointerMasks[pid] = faceMask
            recomputeMask()
            return true
        }

        return false
    }

    private fun releasePointer(pid: Int) {
        if (pid == stickPointerId) {
            stickPointerId = -1
            stickKnobDx = 0f
            stickKnobDy = 0f
            emitAnalog(0, 0)
        }
        pointerKinds.remove(pid)
        pointerMasks.remove(pid)
    }

    private fun updateStick(x: Float, y: Float) {
        if (stickMaxTravel <= 1f) return
        var dx = x - stickCx
        var dy = y - stickCy
        val dist = hypot(dx, dy)
        if (dist > stickMaxTravel) {
            val s = stickMaxTravel / dist
            dx *= s
            dy *= s
        }
        stickKnobDx = dx
        stickKnobDy = dy

        val nx = dx / stickMaxTravel
        val ny = dy / stickMaxTravel
        val mag = hypot(nx, ny).coerceAtMost(1f)
        if (mag < STICK_DEADZONE) {
            emitAnalog(0, 0)
        } else {
            val scaled = ((mag - STICK_DEADZONE) / (1f - STICK_DEADZONE)).coerceIn(0f, 1f)
            val ux = nx / mag
            val uy = ny / mag
            val ax = (ux * scaled * ANALOG_MAX).toInt().coerceIn(-ANALOG_MAX, ANALOG_MAX)
            val ay = (uy * scaled * ANALOG_MAX).toInt().coerceIn(-ANALOG_MAX, ANALOG_MAX)
            emitAnalog(ax, ay)
        }
    }

    private fun computeDpadMask(x: Float, y: Float): Int {
        val dx = x - dpadCx
        val dy = y - dpadCy
        val dist = hypot(dx, dy)
        if (dist < dpadR * 0.20f || dist > dpadR * 1.70f) return 0

        var mask = 0
        // 8-way octagonal thresholds (tan 67.5 deg ~= 2.414)
        if (dx > 0f && abs(dy) <= dx * 2.414f) mask = mask or MASK_RIGHT
        if (dx < 0f && abs(dy) <= (-dx) * 2.414f) mask = mask or MASK_LEFT
        if (dy > 0f && abs(dx) <= dy * 2.414f) mask = mask or MASK_DOWN
        if (dy < 0f && abs(dx) <= (-dy) * 2.414f) mask = mask or MASK_UP
        return mask
    }

    private fun computeFaceMask(x: Float, y: Float): Int {
        var mask = 0
        val hitR = btnR * 1.28f
        if (hypot(x - triX, y - triY) <= hitR) mask = mask or MASK_TRIANGLE
        if (hypot(x - cirX, y - cirY) <= hitR) mask = mask or MASK_CIRCLE
        if (hypot(x - crsX, y - crsY) <= hitR) mask = mask or MASK_CROSS
        if (hypot(x - sqrX, y - sqrY) <= hitR) mask = mask or MASK_SQUARE
        return mask
    }

    private fun containsExpanded(rect: RectF, x: Float, y: Float, pad: Float): Boolean {
        return x >= rect.left - pad && x <= rect.right + pad && y >= rect.top - pad && y <= rect.bottom + pad
    }

    private fun recomputeMask() {
        var m = 0
        for (v in pointerMasks.values) m = m or v
        emitMask(m)
    }

    private fun emitMask(mask: Int) {
        if (mask != currentMask) {
            currentMask = mask
            onMaskChanged?.invoke(mask)
        }
    }

    private fun emitAnalog(x: Int, y: Int) {
        if (x != currentAnalogX || y != currentAnalogY) {
            currentAnalogX = x
            currentAnalogY = y
            onAnalogChanged?.invoke(x, y)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!padVisible || width == 0 || height == 0) return

        val sw = (1.5f * d).coerceAtLeast(1.5f)
        strokePaint.strokeWidth = sw

        // Shoulder triggers L / R
        drawPill(canvas, lRect, "L", (currentMask and MASK_L) != 0, 14f * d)
        drawPill(canvas, rRect, "R", (currentMask and MASK_R) != 0, 14f * d)

        // SELECT / START
        drawPill(canvas, selectRect, "SELECT", (currentMask and MASK_SELECT) != 0, 9.5f * d)
        drawPill(canvas, startRect, "START", (currentMask and MASK_START) != 0, 9.5f * d)

        // D-Pad
        drawDpad(canvas)

        // Left Analog Stick
        drawAnalogStick(canvas)

        // Face Buttons
        drawFaceButton(canvas, triX, triY, MASK_TRIANGLE, 0)
        drawFaceButton(canvas, cirX, cirY, MASK_CIRCLE, 1)
        drawFaceButton(canvas, crsX, crsY, MASK_CROSS, 2)
        drawFaceButton(canvas, sqrX, sqrY, MASK_SQUARE, 3)
    }

    private fun drawPill(canvas: Canvas, rect: RectF, label: String, pressed: Boolean, textSizePx: Float) {
        val r = rect.height() * 0.45f
        fillPaint.color = if (pressed) colBgPressed else colBgIdle
        canvas.drawRoundRect(rect, r, r, fillPaint)
        strokePaint.color = if (pressed) colStrokePressed else colStrokeIdle
        canvas.drawRoundRect(rect, r, r, strokePaint)

        textPaint.color = if (pressed) colTextPressed else colTextIdle
        textPaint.textSize = textSizePx
        val baseY = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(label, rect.centerX(), baseY, textPaint)
    }

    private fun drawDpad(canvas: Canvas) {
        fillPaint.color = colWellBg
        canvas.drawCircle(dpadCx, dpadCy, dpadR * 1.06f, fillPaint)
        strokePaint.color = Color.argb(100, 125, 211, 252)
        canvas.drawCircle(dpadCx, dpadCy, dpadR * 1.06f, strokePaint)

        val armW = dpadR * 0.36f
        val armL = dpadR * 0.96f
        val inner = dpadR * 0.34f

        // 4 directional petals
        drawDpadArm(canvas, MASK_UP, dpadCx - armW, dpadCy - armL, dpadCx + armW, dpadCy - inner)
        drawDpadArm(canvas, MASK_DOWN, dpadCx - armW, dpadCy + inner, dpadCx + armW, dpadCy + armL)
        drawDpadArm(canvas, MASK_LEFT, dpadCx - armL, dpadCy - armW, dpadCx - inner, dpadCy + armW)
        drawDpadArm(canvas, MASK_RIGHT, dpadCx + inner, dpadCy - armW, dpadCx + armL, dpadCy + armW)

        // Small directional chevrons
        val tip = dpadR * 0.72f
        val w = dpadR * 0.14f
        val h = dpadR * 0.12f
        drawChevron(canvas, dpadCx, dpadCy - tip, 0f, w, h, (currentMask and MASK_UP) != 0)
        drawChevron(canvas, dpadCx, dpadCy + tip, 180f, w, h, (currentMask and MASK_DOWN) != 0)
        drawChevron(canvas, dpadCx - tip, dpadCy, -90f, w, h, (currentMask and MASK_LEFT) != 0)
        drawChevron(canvas, dpadCx + tip, dpadCy, 90f, w, h, (currentMask and MASK_RIGHT) != 0)
    }

    private fun drawDpadArm(canvas: Canvas, bit: Int, l: Float, t: Float, r: Float, b: Float) {
        val pressed = (currentMask and bit) != 0
        drawRect.set(l, t, r, b)
        val corner = min(drawRect.width(), drawRect.height()) * 0.28f
        fillPaint.color = if (pressed) colBgPressed else colBgIdle
        canvas.drawRoundRect(drawRect, corner, corner, fillPaint)
        strokePaint.color = if (pressed) colStrokePressed else colStrokeIdle
        canvas.drawRoundRect(drawRect, corner, corner, strokePaint)
    }

    private fun drawChevron(
        canvas: Canvas, cx: Float, cy: Float, angleDeg: Float, w: Float, h: Float, pressed: Boolean
    ) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(angleDeg)
        dpadPath.reset()
        dpadPath.moveTo(0f, -h * 0.6f)
        dpadPath.lineTo(w, h * 0.6f)
        dpadPath.lineTo(-w, h * 0.6f)
        dpadPath.close()
        fillPaint.color = if (pressed) colTextPressed else colTextIdle
        canvas.drawPath(dpadPath, fillPaint)
        canvas.restore()
    }

    private fun drawAnalogStick(canvas: Canvas) {
        val active = stickPointerId != -1
        fillPaint.color = colWellBg
        canvas.drawCircle(stickCx, stickCy, stickBaseR, fillPaint)
        strokePaint.color = if (active) colStrokePressed else colStrokeIdle
        canvas.drawCircle(stickCx, stickCy, stickBaseR, strokePaint)

        // Subtle inner ring guide
        strokePaint.color = Color.argb(75, 255, 255, 255)
        canvas.drawCircle(stickCx, stickCy, stickBaseR * 0.48f, strokePaint)

        val kx = stickCx + stickKnobDx
        val ky = stickCy + stickKnobDy
        val kr = stickBaseR * 0.50f
        fillPaint.color = if (active) colBgPressed else Color.argb(175, 43, 62, 92)
        canvas.drawCircle(kx, ky, kr, fillPaint)
        strokePaint.color = if (active) colStrokePressed else Color.argb(210, 125, 211, 252)
        canvas.drawCircle(kx, ky, kr, strokePaint)

        // Grip dot center
        fillPaint.color = if (active) colTextPressed else Color.argb(120, 224, 242, 254)
        canvas.drawCircle(kx, ky, kr * 0.24f, fillPaint)
    }

    private fun drawFaceButton(canvas: Canvas, cx: Float, cy: Float, bit: Int, symbolType: Int) {
        val pressed = (currentMask and bit) != 0
        fillPaint.color = if (pressed) colBgPressed else colBgIdle
        canvas.drawCircle(cx, cy, btnR, fillPaint)
        strokePaint.color = if (pressed) colStrokePressed else colStrokeIdle
        canvas.drawCircle(cx, cy, btnR, strokePaint)

        val g = btnR * 0.44f
        val prevW = strokePaint.strokeWidth
        strokePaint.strokeWidth = (2.1f * d).coerceAtLeast(2f)
        strokePaint.color = if (pressed) colTextPressed else when (symbolType) {
            0 -> Color.parseColor("#6EE7B7") // Triangle
            1 -> Color.parseColor("#FCA5A5") // Circle
            2 -> Color.parseColor("#93C5FD") // Cross
            else -> Color.parseColor("#F9A8D4") // Square
        }

        when (symbolType) {
            0 -> {
                glyphPath.reset()
                glyphPath.moveTo(cx, cy - g)
                glyphPath.lineTo(cx + g, cy + g * 0.78f)
                glyphPath.lineTo(cx - g, cy + g * 0.78f)
                glyphPath.close()
                canvas.drawPath(glyphPath, strokePaint)
            }
            1 -> canvas.drawCircle(cx, cy, g * 0.88f, strokePaint)
            2 -> {
                val c = g * 0.80f
                canvas.drawLine(cx - c, cy - c, cx + c, cy + c, strokePaint)
                canvas.drawLine(cx + c, cy - c, cx - c, cy + c, strokePaint)
            }
            else -> {
                val s = g * 0.78f
                canvas.drawRect(cx - s, cy - s, cx + s, cy + s, strokePaint)
            }
        }
        strokePaint.strokeWidth = prevW
    }
}

package com.hinalauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

class TouchControlsView(context: Context) : View(context) {

    private enum class BtnId { JUMP, SNEAK, PLACE, INV, ESC, F5, CHAT }

    var onChatPressed: (() -> Unit)? = null

    private var showButtons = true
    private var gameW = 1280
    private var gameH = 720
    private var isGrabbing = false
    private var sneakToggled = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private var dpadPointerId = MotionEvent.INVALID_POINTER_ID
    private var camPointerId = MotionEvent.INVALID_POINTER_ID
    private var menuPointerId = MotionEvent.INVALID_POINTER_ID
    private var hotbarPointerId = MotionEvent.INVALID_POINTER_ID
    private val btnPointers = mutableMapOf<Int, BtnId>()

    private var dpadUp = false
    private var dpadDown = false
    private var dpadLeft = false
    private var dpadRight = false
    private var lastHotbarSlot = -1
    private var flashHotbarSlot = -1

    private var camDownX = 0f
    private var camDownY = 0f
    private var camLastX = 0f
    private var camLastY = 0f
    private var camDownTime = 0L
    private var camMoved = false
    private var camMining = false
    private var virtX = 640.0
    private var virtY = 360.0

    private var dpadCx = 0f
    private var dpadCy = 0f
    private var dpadBtnSz = 0f
    private val rUp = RectF()
    private val rDown = RectF()
    private val rLeft = RectF()
    private val rRight = RectF()
    private val rDpadZone = RectF()
    private val rHotbar = RectF()
    private val rInv = RectF()
    private val rJump = RectF()
    private val rSneak = RectF()
    private val rPlace = RectF()
    private val rEsc = RectF()
    private val rF5 = RectF()
    private val rChat = RectF()

    private val bmpUp = loadBmp("btn_up.png")
    private val bmpDown = loadBmp("btn_down.png")
    private val bmpLeft = loadBmp("btn_left.png")
    private val bmpRight = loadBmp("btn_right.png")
    private val bmpJump = loadBmp("btn_jump.png")
    private val bmpSneak = loadBmp("btn_sneak.png")
    private val bmpPlace = loadBmp("btn_place.png")
    private val bmpInv = loadBmp("btn_inv.png")
    private val bmpEsc = loadBmp("btn_esc.png")
    private val bmpF5 = loadBmp("btn_f5.png")
    private val bmpChat = loadBmp("btn_chat.png")

    private val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = dpF(1.2f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val slotFlashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(45, 255, 255, 255) }

    private val longPressMine = Runnable {
        if (camPointerId != MotionEvent.INVALID_POINTER_ID && !camMoved && isGrabbing) {
            camMining = true
            GameBridge.nativeSendMouseButton(0, true)
        }
    }

    private val clearFlash = Runnable {
        flashHotbarSlot = -1
        invalidate()
    }

    private val grabWatcher = object : Runnable {
        override fun run() {
            val now = GameBridge.nativeIsGrabbing()
            if (now != isGrabbing) {
                isGrabbing = now
                if (!now) releaseGameplayInputs()
                invalidate()
            }
            uiHandler.postDelayed(this, 100L)
        }
    }

    fun setGameSize(w: Int, h: Int) {
        gameW = w.coerceAtLeast(1)
        gameH = h.coerceAtLeast(1)
        virtX = gameW / 2.0
        virtY = gameH / 2.0
    }

    fun toggleButtons(): Boolean {
        showButtons = !showButtons
        if (!showButtons) releaseAllPointers()
        invalidate()
        return showButtons
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        uiHandler.post(grabWatcher)
    }

    override fun onDetachedFromWindow() {
        uiHandler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        // Cum D-Pad di chuyen (trai duoi)
        dpadBtnSz = dpF(52f)
        val gap = dpF(4f)
        val step = dpadBtnSz + gap
        dpadCx = dpF(18f) + step + dpadBtnSz / 2f
        dpadCy = h - dpF(18f) - step - dpadBtnSz / 2f
        setRectAround(rUp, dpadCx, dpadCy - step, dpadBtnSz)
        setRectAround(rDown, dpadCx, dpadCy + step, dpadBtnSz)
        setRectAround(rLeft, dpadCx - step, dpadCy, dpadBtnSz)
        setRectAround(rRight, dpadCx + step, dpadCy, dpadBtnSz)
        rDpadZone.set(rLeft.left - dpF(10f), rUp.top - dpF(10f), rRight.right + dpF(10f), rDown.bottom + dpF(10f))

        // Nut Nhay chuan vi tri MCPE (phia tren) + Nut Ngoi nho hon, hoi cheo xuong phai
        val jumpSz = dpF(56f)
        val sneakSz = dpF(42f)
        val jumpCx = w - dpF(94f)
        val jumpCy = h - dpF(108f)
        setRectAround(rJump, jumpCx, jumpCy, jumpSz)

        val sneakCx = (jumpCx + dpF(34f)).coerceAtMost(w - dpF(14f) - sneakSz / 2f)
        val sneakCy = (rJump.bottom + dpF(8f) + sneakSz / 2f).coerceAtMost(h - dpF(14f) - sneakSz / 2f)
        setRectAround(rSneak, sneakCx, sneakCy, sneakSz)

        // Nut Dat / An do nam phia tren nut Nhay, giua trung tam nut Nhay va nut THOAT
        val placeSz = dpF(52f)
        val exitCx = w - dpF(38f)
        val exitCy = dpF(20f)
        val placeCx = (jumpCx + exitCx) / 2f
        val placeCy = ((jumpCy + exitCy) / 2f).coerceIn(
            dpF(48f) + placeSz / 2f,
            rJump.top - dpF(10f) - placeSz / 2f
        )
        setRectAround(rPlace, placeCx, placeCy, placeSz)

        // 9 o Hotbar khop ty le GUI Minecraft 1.8.8
        val scale = calcMcScale(w, h)
        val hbW = 180f * scale
        val hbH = maxOf(26f * scale, dpF(40f))
        val hbLeft = (w - hbW) / 2f
        rHotbar.set(hbLeft, h - hbH, hbLeft + hbW, h.toFloat())

        // Nut mo kho do (E) duoi day, sat mep phai thanh do
        val invSz = maxOf(24f * scale, dpF(40f)).coerceAtMost(dpF(50f))
        val invLeft = (rHotbar.right + dpF(8f)).coerceAtMost(rJump.left - invSz - dpF(8f))
        rInv.set(invLeft, h - invSz - dpF(4f), invLeft + invSz, h - dpF(4f))

        // ESC, F5 & Chat (cung hang goc tren trai)
        val topSz = dpF(38f)
        rEsc.set(dpF(12f), dpF(8f), dpF(12f) + topSz, dpF(8f) + topSz)
        rF5.set(rEsc.right + dpF(8f), dpF(8f), rEsc.right + dpF(8f) + topSz, dpF(8f) + topSz)
        rChat.set(rF5.right + dpF(8f), dpF(8f), rF5.right + dpF(8f) + topSz, dpF(8f) + topSz)
    }

    override fun onDraw(canvas: Canvas) {
        if (showButtons) {
            drawBtn(canvas, rEsc, bmpEsc, "ESC", btnPointers.containsValue(BtnId.ESC))
            drawBtn(canvas, rF5, bmpF5, "F5", btnPointers.containsValue(BtnId.F5))
            drawBtn(canvas, rChat, bmpChat, "CHAT", btnPointers.containsValue(BtnId.CHAT))
            drawBtn(canvas, rInv, bmpInv, "E", btnPointers.containsValue(BtnId.INV))

            if (isGrabbing) {
                drawBtn(canvas, rUp, bmpUp, "▲", dpadUp)
                drawBtn(canvas, rDown, bmpDown, "▼", dpadDown)
                drawBtn(canvas, rLeft, bmpLeft, "◀", dpadLeft)
                drawBtn(canvas, rRight, bmpRight, "▶", dpadRight)
                drawBtn(canvas, rJump, bmpJump, "↑", btnPointers.containsValue(BtnId.JUMP))
                drawBtn(canvas, rSneak, bmpSneak, "⏷", sneakToggled || btnPointers.containsValue(BtnId.SNEAK))
                drawBtn(canvas, rPlace, bmpPlace, "ĐẶT", btnPointers.containsValue(BtnId.PLACE))
            }
        }

        if (isGrabbing && flashHotbarSlot in 0..8) {
            val slotW = rHotbar.width() / 9f
            val sx = rHotbar.left + flashHotbarSlot * slotW
            canvas.drawRect(sx, rHotbar.top, sx + slotW, rHotbar.bottom, slotFlashPaint)
        }
    }

    private fun drawBtn(canvas: Canvas, rect: RectF, bmp: Bitmap?, label: String, active: Boolean) {
        val alpha = if (active) 72 else 26 // 26/255 ≈ 10% opacity
        if (bmp != null) {
            imgPaint.alpha = alpha
            canvas.drawBitmap(bmp, null, rect, imgPaint)
        } else {
            bgPaint.alpha = alpha
            strokePaint.alpha = if (active) 110 else 42
            textPaint.alpha = if (active) 170 else 65
            canvas.drawRoundRect(rect, dpF(10f), dpF(10f), bgPaint)
            canvas.drawRoundRect(rect, dpF(10f), dpF(10f), strokePaint)
            textPaint.textSize = rect.height() * (if (label.length >= 3) 0.28f else 0.36f)
            val cy = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(label, rect.centerX(), cy, textPaint)
        }
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = ev.actionIndex
                onPointerDown(ev.getPointerId(idx), ev.getX(idx), ev.getY(idx))
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until ev.pointerCount) {
                    onPointerMove(ev.getPointerId(i), ev.getX(i), ev.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = ev.actionIndex
                onPointerUp(ev.getPointerId(idx), ev.getX(idx), ev.getY(idx), false)
            }
            MotionEvent.ACTION_CANCEL -> {
                releaseAllPointers()
            }
        }
        return true
    }

    private fun onPointerDown(pid: Int, x: Float, y: Float) {
        if (showButtons) {
            when {
                rEsc.contains(x, y) -> {
                    btnPointers[pid] = BtnId.ESC
                    GameBridge.nativeSendKey(256, 0, true)
                    invalidate(); return
                }
                rF5.contains(x, y) -> {
                    btnPointers[pid] = BtnId.F5
                    GameBridge.nativeSendKey(294, 0, true)
                    invalidate(); return
                }
                rChat.contains(x, y) -> {
                    btnPointers[pid] = BtnId.CHAT
                    if (GameBridge.nativeIsGrabbing()) {
                        GameBridge.nativeSendKey(84, 0, true)
                    }
                    invalidate(); return
                }
                rInv.contains(x, y) -> {
                    btnPointers[pid] = BtnId.INV
                    GameBridge.nativeSendKey(69, 0, true)
                    invalidate(); return
                }
            }
        }

        val grabbing = GameBridge.nativeIsGrabbing()
        isGrabbing = grabbing

        if (grabbing) {
            when {
                showButtons && dpadPointerId == MotionEvent.INVALID_POINTER_ID && rDpadZone.contains(x, y) -> {
                    dpadPointerId = pid
                    updateDpadFromPoint(x, y)
                }
                showButtons && rPlace.contains(x, y) -> {
                    btnPointers[pid] = BtnId.PLACE
                    GameBridge.nativeSendMouseButton(1, true)
                    invalidate()
                }
                showButtons && rJump.contains(x, y) -> {
                    btnPointers[pid] = BtnId.JUMP
                    GameBridge.nativeSendKey(32, 0, true)
                    invalidate()
                }
                showButtons && rSneak.contains(x, y) -> {
                    btnPointers[pid] = BtnId.SNEAK
                    sneakToggled = !sneakToggled
                    GameBridge.nativeSendKey(340, 0, sneakToggled)
                    invalidate()
                }
                hotbarPointerId == MotionEvent.INVALID_POINTER_ID && rHotbar.contains(x, y) -> {
                    hotbarPointerId = pid
                    lastHotbarSlot = -1
                    selectHotbarAt(x)
                }
                camPointerId == MotionEvent.INVALID_POINTER_ID -> {
                    camPointerId = pid
                    camDownX = x; camDownY = y; camLastX = x; camLastY = y
                    camDownTime = SystemClock.uptimeMillis()
                    camMoved = false; camMining = false
                    uiHandler.removeCallbacks(longPressMine)
                    uiHandler.postDelayed(longPressMine, 200L)
                }
            }
        } else if (menuPointerId == MotionEvent.INVALID_POINTER_ID) {
            menuPointerId = pid
            GameBridge.nativeSendCursorPos(toGameX(x), toGameY(y))
            GameBridge.nativeSendMouseButton(0, true)
        }
    }

    private fun onPointerMove(pid: Int, x: Float, y: Float) {
        when (pid) {
            dpadPointerId -> updateDpadFromPoint(x, y)
            hotbarPointerId -> selectHotbarAt(x)
            camPointerId -> {
                val dx = x - camLastX
                val dy = y - camLastY
                camLastX = x; camLastY = y
                if (!camMoved && hypot((x - camDownX).toDouble(), (y - camDownY).toDouble()) > dpF(10f)) {
                    camMoved = true
                    if (!camMining) uiHandler.removeCallbacks(longPressMine)
                }
                virtX += dx * 0.65
                virtY += dy * 0.65
                GameBridge.nativeSendCursorPos(virtX, virtY)
            }
            menuPointerId -> {
                GameBridge.nativeSendCursorPos(toGameX(x), toGameY(y))
            }
        }
    }

    private fun onPointerUp(pid: Int, x: Float, y: Float, canceled: Boolean) {
        val btn = btnPointers.remove(pid)
        if (btn != null) {
            when (btn) {
                BtnId.ESC -> GameBridge.nativeSendKey(256, 0, false)
                BtnId.F5 -> GameBridge.nativeSendKey(294, 0, false)
                BtnId.CHAT -> {
                    GameBridge.nativeSendKey(84, 0, false)
                    if (!canceled) {
                        uiHandler.postDelayed({ onChatPressed?.invoke() }, 150L)
                    }
                }
                BtnId.INV -> GameBridge.nativeSendKey(69, 0, false)
                BtnId.JUMP -> if (!btnPointers.containsValue(BtnId.JUMP)) GameBridge.nativeSendKey(32, 0, false)
                BtnId.PLACE -> if (!btnPointers.containsValue(BtnId.PLACE)) GameBridge.nativeSendMouseButton(1, false)
                BtnId.SNEAK -> {}
            }
            invalidate()
            return
        }

        when (pid) {
            dpadPointerId -> {
                dpadPointerId = MotionEvent.INVALID_POINTER_ID
                setDpadState(false, false, false, false)
            }
            hotbarPointerId -> {
                hotbarPointerId = MotionEvent.INVALID_POINTER_ID
                lastHotbarSlot = -1
            }
            camPointerId -> {
                uiHandler.removeCallbacks(longPressMine)
                if (camMining) {
                    GameBridge.nativeSendMouseButton(0, false)
                } else if (!canceled && !camMoved && (SystemClock.uptimeMillis() - camDownTime) < 240L) {
                    fireQuickAttack()
                }
                camPointerId = MotionEvent.INVALID_POINTER_ID
                camMining = false
            }
            menuPointerId -> {
                GameBridge.nativeSendCursorPos(toGameX(x), toGameY(y))
                GameBridge.nativeSendMouseButton(0, false)
                menuPointerId = MotionEvent.INVALID_POINTER_ID
            }
        }
    }

    private fun fireQuickAttack() {
        GameBridge.nativeSendMouseButton(0, true)
        uiHandler.postDelayed({ GameBridge.nativeSendMouseButton(0, false) }, 50L)
    }

    private fun updateDpadFromPoint(x: Float, y: Float) {
        val dx = x - dpadCx
        val dy = y - dpadCy
        val dead = dpadBtnSz * 0.24f
        if (hypot(dx.toDouble(), dy.toDouble()) < dead) {
            setDpadState(false, false, false, false)
            return
        }
        val up = dy < -dead
        val down = dy > dead
        val left = dx < -dead
        val right = dx > dead
        setDpadState(up, down, left, right)
    }

    private fun setDpadState(up: Boolean, down: Boolean, left: Boolean, right: Boolean) {
        var changed = false
        if (up != dpadUp) { dpadUp = up; GameBridge.nativeSendKey(87, 0, up); changed = true }
        if (down != dpadDown) { dpadDown = down; GameBridge.nativeSendKey(83, 0, down); changed = true }
        if (left != dpadLeft) { dpadLeft = left; GameBridge.nativeSendKey(65, 0, left); changed = true }
        if (right != dpadRight) { dpadRight = right; GameBridge.nativeSendKey(68, 0, right); changed = true }
        if (changed) invalidate()
    }

    private fun selectHotbarAt(x: Float) {
        val slot = (((x - rHotbar.left) / rHotbar.width()) * 9f).toInt().coerceIn(0, 8)
        if (slot != lastHotbarSlot) {
            lastHotbarSlot = slot
            flashHotbarSlot = slot
            val key = 49 + slot
            GameBridge.nativeSendKey(key, 0, true)
            uiHandler.postDelayed({ GameBridge.nativeSendKey(key, 0, false) }, 45L)
            uiHandler.removeCallbacks(clearFlash)
            uiHandler.postDelayed(clearFlash, 160L)
            invalidate()
        }
    }

    private fun releaseGameplayInputs() {
        dpadPointerId = MotionEvent.INVALID_POINTER_ID
        hotbarPointerId = MotionEvent.INVALID_POINTER_ID
        lastHotbarSlot = -1
        setDpadState(false, false, false, false)
        if (btnPointers.values.removeAll { it == BtnId.JUMP }) {
            GameBridge.nativeSendKey(32, 0, false)
        }
        if (btnPointers.values.removeAll { it == BtnId.PLACE }) {
            GameBridge.nativeSendMouseButton(1, false)
        }
        btnPointers.values.removeAll { it == BtnId.SNEAK }
        if (sneakToggled) {
            sneakToggled = false
            GameBridge.nativeSendKey(340, 0, false)
        }
        if (camPointerId != MotionEvent.INVALID_POINTER_ID) {
            uiHandler.removeCallbacks(longPressMine)
            if (camMining) GameBridge.nativeSendMouseButton(0, false)
            camPointerId = MotionEvent.INVALID_POINTER_ID
            camMining = false
        }
    }

    private fun releaseAllPointers() {
        releaseGameplayInputs()
        for ((_, b) in btnPointers) {
            when (b) {
                BtnId.ESC -> GameBridge.nativeSendKey(256, 0, false)
                BtnId.F5 -> GameBridge.nativeSendKey(294, 0, false)
                BtnId.CHAT -> GameBridge.nativeSendKey(84, 0, false)
                BtnId.INV -> GameBridge.nativeSendKey(69, 0, false)
                else -> {}
            }
        }
        btnPointers.clear()
        if (menuPointerId != MotionEvent.INVALID_POINTER_ID) {
            GameBridge.nativeSendMouseButton(0, false)
            menuPointerId = MotionEvent.INVALID_POINTER_ID
        }
        invalidate()
    }

    private fun calcMcScale(w: Int, h: Int): Int {
        var s = 1
        while (s < 10 && w / (s + 1) >= 320 && h / (s + 1) >= 240) s++
        return s
    }

    private fun setRectAround(r: RectF, cx: Float, cy: Float, sz: Float) {
        val half = sz / 2f
        r.set(cx - half, cy - half, cx + half, cy + half)
    }

    private fun toGameX(x: Float) = x.toDouble() * gameW / width.coerceAtLeast(1)
    private fun toGameY(y: Float) = y.toDouble() * gameH / height.coerceAtLeast(1)
    private fun dpF(v: Float) = v * resources.displayMetrics.density

    private fun loadBmp(name: String): Bitmap? {
        return try {
            context.assets.open("controls/$name").use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) {
            null
        }
    }
}

package com.hinalauncher

import android.content.Context
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot

internal class RemoteTouchView(
    context: Context,
    private val client: RemotePcClient
) : View(context) {

    var directTouchMode: Boolean = false
    var mouseSensitivity: Float = 1.35f
    var videoBoundsProvider: (() -> RectF)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var primaryId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var moved = false
    private var draggingLeft = false
    private var twoFingerGesture = false
    private var twoFingerMoved = false
    private var lastTwoFingerY = 0f

    private val longPressDrag = Runnable {
        if (primaryId != MotionEvent.INVALID_POINTER_ID && !moved && !twoFingerGesture) {
            if (directTouchMode) {
                mapToNorm(downX, downY)?.let { (nx, ny) ->
                    client.sendMouseMoveAbs(nx, ny)
                    client.sendMouseButton(1, true)
                    handler.postDelayed({ client.sendMouseButton(1, false) }, 45L)
                }
            } else {
                draggingLeft = true
                client.sendMouseButton(0, true)
            }
        }
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                primaryId = ev.getPointerId(0)
                downX = ev.x
                downY = ev.y
                lastX = ev.x
                lastY = ev.y
                downTime = SystemClock.uptimeMillis()
                moved = false
                draggingLeft = false
                twoFingerGesture = false
                twoFingerMoved = false

                if (directTouchMode) {
                    mapToNorm(ev.x, ev.y)?.let { (nx, ny) ->
                        client.sendMouseMoveAbs(nx, ny)
                    }
                }
                handler.removeCallbacks(longPressDrag)
                handler.postDelayed(longPressDrag, 340L)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                handler.removeCallbacks(longPressDrag)
                if (draggingLeft) {
                    client.sendMouseButton(0, false)
                    draggingLeft = false
                }
                if (ev.pointerCount == 2) {
                    twoFingerGesture = true
                    twoFingerMoved = false
                    lastTwoFingerY = (ev.getY(0) + ev.getY(1)) / 2f
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (twoFingerGesture && ev.pointerCount >= 2) {
                    val midY = (ev.getY(0) + ev.getY(1)) / 2f
                    val dy = midY - lastTwoFingerY
                    if (abs(dy) > touchSlop * 0.6f) {
                        twoFingerMoved = true
                        val steps = (dy / (18f * resources.displayMetrics.density)).toInt()
                        if (steps != 0) {
                            client.sendScroll(steps)
                            lastTwoFingerY = midY
                        }
                    }
                    return true
                }

                val idx = ev.findPointerIndex(primaryId)
                if (idx >= 0) {
                    val x = ev.getX(idx)
                    val y = ev.getY(idx)
                    if (!moved && hypot((x - downX).toDouble(), (y - downY).toDouble()) > touchSlop) {
                        moved = true
                        handler.removeCallbacks(longPressDrag)
                    }
                    if (directTouchMode) {
                        mapToNorm(x, y)?.let { (nx, ny) ->
                            client.sendMouseMoveAbs(nx, ny)
                        }
                    } else {
                        val dx = (x - lastX) * mouseSensitivity
                        val dy = (y - lastY) * mouseSensitivity
                        client.sendMouseMoveRel(dx, dy)
                    }
                    lastX = x
                    lastY = y
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (twoFingerGesture && ev.pointerCount == 2 && !twoFingerMoved) {
                    client.sendMouseButton(1, true)
                    handler.postDelayed({ client.sendMouseButton(1, false) }, 45L)
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressDrag)
                if (draggingLeft) {
                    client.sendMouseButton(0, false)
                    draggingLeft = false
                } else if (!twoFingerGesture && !moved && ev.actionMasked == MotionEvent.ACTION_UP) {
                    val elapsed = SystemClock.uptimeMillis() - downTime
                    if (elapsed < 300L) {
                        if (directTouchMode) {
                            mapToNorm(ev.x, ev.y)?.let { (nx, ny) ->
                                client.sendMouseMoveAbs(nx, ny)
                            }
                        }
                        client.sendMouseButton(0, true)
                        handler.postDelayed({ client.sendMouseButton(0, false) }, 45L)
                    }
                }
                primaryId = MotionEvent.INVALID_POINTER_ID
                twoFingerGesture = false
            }
        }
        return true
    }

    private fun mapToNorm(x: Float, y: Float): Pair<Float, Float>? {
        val bounds = videoBoundsProvider?.invoke()
        if (bounds != null && bounds.width() > 1f && bounds.height() > 1f) {
            val nx = ((x - bounds.left) / bounds.width()).coerceIn(0f, 1f)
            val ny = ((y - bounds.top) / bounds.height()).coerceIn(0f, 1f)
            return nx to ny
        }
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        return (x / w).coerceIn(0f, 1f) to (y / h).coerceIn(0f, 1f)
    }
}

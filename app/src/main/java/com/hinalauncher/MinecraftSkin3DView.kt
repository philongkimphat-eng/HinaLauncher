package com.hinalauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import java.io.File
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal class MinecraftSkin3DView(
    context: Context,
    skinFile: File?
) : View(context) {

    var onCharacterTap: (() -> Unit)? = null

    private data class FaceDef(
        val bmp: Bitmap,
        val srcPts: FloatArray,
        val v0: FloatArray,
        val v1: FloatArray,
        val v2: FloatArray,
        val v3: FloatArray,
        val shadeAlpha: Int,
        val isOverlay: Boolean
    )

    private data class PartDef(
        val pivotX: Float,
        val pivotY: Float,
        val pivotZ: Float,
        val kind: Int, // 0=body, 1=head, 2=rArm, 3=lArm, 4=rLeg, 5=lLeg
        val faces: List<FaceDef>
    )

    private class ProjectedQuad(
        val bmp: Bitmap,
        val srcPts: FloatArray,
        val dstPts: FloatArray,
        val avgZ: Float,
        val shadeAlpha: Int,
        val isOverlay: Boolean
    )

    private val parts = mutableListOf<PartDef>()
    private val pixelPaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val drawMatrix = Matrix()
    private val shadePath = Path()
    private val quadBuffer = ArrayList<ProjectedQuad>(72)

    private var yaw = 0.34f
    private var pitch = -0.10f
    private var startTimeMs = System.currentTimeMillis()
    private var waveTimer = 0f
    private var lastFrameMs = System.currentTimeMillis()

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var totalDrag = 0f
    private var running = false

    init {
        val loaded = try {
            if (skinFile != null && skinFile.exists() && skinFile.length() > 0L) {
                BitmapFactory.decodeFile(skinFile.absolutePath)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
        buildCharacterParts(loaded ?: createDefaultSteveSkin())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        lastFrameMs = System.currentTimeMillis()
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        running = false
        super.onDetachedFromWindow()
    }

    fun triggerGreetAnimation() {
        waveTimer = 1.0f
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                totalDrag = 0f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                totalDrag += hypot(dx.toDouble(), dy.toDouble()).toFloat()
                yaw += dx * 0.012f
                pitch = (pitch - dy * 0.008f).coerceIn(-0.65f, 0.55f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (totalDrag < 12f * resources.displayMetrics.density) {
                    triggerGreetAnimation()
                    onCharacterTap?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f || parts.isEmpty()) return

        val now = System.currentTimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(0L, 60L)) / 1000f
        lastFrameMs = now
        if (waveTimer > 0f) {
            waveTimer = (waveTimer - dt * 1.15f).coerceAtLeast(0f)
        }

        val t = (now - startTimeMs) / 1000f
        val hopY = if (waveTimer > 0f) -sin(waveTimer * Math.PI).toFloat() * 3.2f else 0f
        val breatheY = sin(t * 2.2f) * 0.35f + hopY
        val headTurn = sin(t * 1.0f) * 0.10f
        val armSwing = sin(t * 2.0f) * 0.08f
        val waveAngle = if (waveTimer > 0f) {
            -2.15f * sin(waveTimer * Math.PI).toFloat() + sin(waveTimer * 20f) * 0.28f
        } else {
            -armSwing
        }

        // Ve vong sang mem duoi chan nhan vat
        val footY = h * 0.87f
        val shadowRx = (w * 0.32f).coerceAtLeast(16f)
        shadowPaint.shader = RadialGradient(
            w * 0.5f, footY, shadowRx,
            intArrayOf(Color.parseColor("#5538BDF8"), Color.parseColor("#0038BDF8")),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.save()
        canvas.scale(1f, 0.32f, w * 0.5f, footY)
        canvas.drawCircle(w * 0.5f, footY, shadowRx, shadowPaint)
        canvas.restore()

        val camDist = 66f
        val focal = minOf(w * 1.95f, h * 1.48f)
        val cx = w * 0.5f
        val cy = h * 0.47f

        val cosY = cos(yaw)
        val sinY = sin(yaw)
        val cosP = cos(pitch)
        val sinP = sin(pitch)

        quadBuffer.clear()

        for (part in parts) {
            val locRotX: Float
            val locRotY: Float
            val locRotZ: Float
            when (part.kind) {
                1 -> { // Head
                    locRotX = 0f
                    locRotY = headTurn
                    locRotZ = 0f
                }
                2 -> { // Right arm
                    locRotX = waveAngle
                    locRotY = 0f
                    locRotZ = -0.06f
                }
                3 -> { // Left arm
                    locRotX = armSwing
                    locRotY = 0f
                    locRotZ = 0.06f
                }
                4 -> { // Right leg
                    locRotX = sin(t * 1.5f) * 0.03f
                    locRotY = 0f
                    locRotZ = 0f
                }
                5 -> { // Left leg
                    locRotX = -sin(t * 1.5f) * 0.03f
                    locRotY = 0f
                    locRotZ = 0f
                }
                else -> {
                    locRotX = 0f
                    locRotY = 0f
                    locRotZ = 0f
                }
            }

            val cRx = cos(locRotX); val sRx = sin(locRotX)
            val cRy = cos(locRotY); val sRy = sin(locRotY)
            val cRz = cos(locRotZ); val sRz = sin(locRotZ)

            for (face in part.faces) {
                val dst = FloatArray(8)
                var zSum = 0f
                var valid = true
                val verts = arrayOf(face.v0, face.v1, face.v2, face.v3)

                for (i in 0..3) {
                    var lx = verts[i][0]
                    var ly = verts[i][1]
                    var lz = verts[i][2]

                    if (locRotZ != 0f) {
                        val nx = lx * cRz - ly * sRz
                        val ny = lx * sRz + ly * cRz
                        lx = nx; ly = ny
                    }
                    if (locRotX != 0f) {
                        val ny = ly * cRx - lz * sRx
                        val nz = ly * sRx + lz * cRx
                        ly = ny; lz = nz
                    }
                    if (locRotY != 0f) {
                        val nx = lx * cRy + lz * sRy
                        val nz = -lx * sRy + lz * cRy
                        lx = nx; lz = nz
                    }

                    val wx = lx + part.pivotX
                    val wy = ly + part.pivotY + breatheY
                    val wz = lz + part.pivotZ

                    // Xoay camera quanh nhan vat
                    val rx = wx * cosY + wz * sinY
                    val rz1 = -wx * sinY + wz * cosY
                    val ry = wy * cosP - rz1 * sinP
                    val rz = wy * sinP + rz1 * cosP

                    val dz = camDist - rz
                    if (dz <= 4f) {
                        valid = false
                        break
                    }
                    val scale = focal / dz
                    dst[i * 2] = cx + rx * scale
                    dst[i * 2 + 1] = cy + ry * scale
                    zSum += rz
                }
                if (!valid) continue

                val cross = (dst[2] - dst[0]) * (dst[7] - dst[1]) - (dst[3] - dst[1]) * (dst[6] - dst[0])
                if (cross <= 0.5f) continue

                val bias = if (face.isOverlay) 0.18f else 0f
                quadBuffer.add(
                    ProjectedQuad(
                        bmp = face.bmp,
                        srcPts = face.srcPts,
                        dstPts = dst,
                        avgZ = zSum * 0.25f + bias,
                        shadeAlpha = face.shadeAlpha,
                        isOverlay = face.isOverlay
                    )
                )
            }
        }

        quadBuffer.sortBy { it.avgZ }

        for (q in quadBuffer) {
            drawMatrix.reset()
            if (drawMatrix.setPolyToPoly(q.srcPts, 0, q.dstPts, 0, 4)) {
                canvas.drawBitmap(q.bmp, drawMatrix, pixelPaint)
                if (!q.isOverlay && q.shadeAlpha > 0) {
                    shadePaint.alpha = q.shadeAlpha
                    shadePath.reset()
                    shadePath.moveTo(q.dstPts[0], q.dstPts[1])
                    shadePath.lineTo(q.dstPts[2], q.dstPts[3])
                    shadePath.lineTo(q.dstPts[4], q.dstPts[5])
                    shadePath.lineTo(q.dstPts[6], q.dstPts[7])
                    shadePath.close()
                    canvas.drawPath(shadePath, shadePaint)
                }
            }
        }

        if (running) {
            postInvalidateDelayed(28L)
        }
    }

    private fun buildCharacterParts(skin: Bitmap) {
        parts.clear()
        val isLegacy = skin.height * 2 == skin.width
        val sx = skin.width / 64f
        val sy = if (isLegacy) skin.height / 32f else skin.height / 64f

        // Dau + lop toc/mu (pivot tai co y = -6)
        val headFaces = mutableListOf<FaceDef>()
        headFaces.addAll(makeBoxFaces(skin, sx, sy, -4f, -8f, -4f, 4f, 0f, 4f, 8, 8, 8, 0, 0, false))
        headFaces.addAll(makeBoxFaces(skin, sx, sy, -4.45f, -8.45f, -4.45f, 4.45f, 0.45f, 4.45f, 8, 8, 8, 32, 0, true))
        parts.add(PartDef(0f, -6f, 0f, 1, headFaces))

        // Than + ao khoac ngoai (pivot tai tam y = 0)
        val bodyFaces = mutableListOf<FaceDef>()
        bodyFaces.addAll(makeBoxFaces(skin, sx, sy, -4f, -6f, -2f, 4f, 6f, 2f, 8, 12, 4, 16, 16, false))
        if (!isLegacy) {
            bodyFaces.addAll(makeBoxFaces(skin, sx, sy, -4.3f, -6.25f, -2.3f, 4.3f, 6.25f, 2.3f, 8, 12, 4, 16, 32, true))
        }
        parts.add(PartDef(0f, 0f, 0f, 0, bodyFaces))

        // Tay phai (pivot tai vai x = -6, y = -4)
        val rArmFaces = mutableListOf<FaceDef>()
        rArmFaces.addAll(makeBoxFaces(skin, sx, sy, -2f, -2f, -2f, 2f, 10f, 2f, 4, 12, 4, 40, 16, false))
        if (!isLegacy) {
            rArmFaces.addAll(makeBoxFaces(skin, sx, sy, -2.25f, -2.2f, -2.25f, 2.25f, 10.2f, 2.25f, 4, 12, 4, 40, 32, true))
        }
        parts.add(PartDef(-6f, -4f, 0f, 2, rArmFaces))

        // Tay trai (pivot tai vai x = +6, y = -4)
        val lArmFaces = mutableListOf<FaceDef>()
        if (isLegacy) {
            lArmFaces.addAll(makeBoxFaces(skin, sx, sy, -2f, -2f, -2f, 2f, 10f, 2f, 4, 12, 4, 40, 16, false))
        } else {
            lArmFaces.addAll(makeBoxFaces(skin, sx, sy, -2f, -2f, -2f, 2f, 10f, 2f, 4, 12, 4, 32, 48, false))
            lArmFaces.addAll(makeBoxFaces(skin, sx, sy, -2.25f, -2.2f, -2.25f, 2.25f, 10.2f, 2.25f, 4, 12, 4, 48, 48, true))
        }
        parts.add(PartDef(6f, -4f, 0f, 3, lArmFaces))

        // Chan phai (pivot tai hong x = -2, y = 6)
        val rLegFaces = mutableListOf<FaceDef>()
        rLegFaces.addAll(makeBoxFaces(skin, sx, sy, -2f, 0f, -2f, 2f, 12f, 2f, 4, 12, 4, 0, 16, false))
        if (!isLegacy) {
            rLegFaces.addAll(makeBoxFaces(skin, sx, sy, -2.25f, -0.2f, -2.25f, 2.25f, 12.2f, 2.25f, 4, 12, 4, 0, 32, true))
        }
        parts.add(PartDef(-2f, 6f, 0f, 4, rLegFaces))

        // Chan trai (pivot tai hong x = +2, y = 6)
        val lLegFaces = mutableListOf<FaceDef>()
        if (isLegacy) {
            lLegFaces.addAll(makeBoxFaces(skin, sx, sy, -2f, 0f, -2f, 2f, 12f, 2f, 4, 12, 4, 0, 16, false))
        } else {
            lLegFaces.addAll(makeBoxFaces(skin, sx, sy, -2f, 0f, -2f, 2f, 12f, 2f, 4, 12, 4, 16, 48, false))
            lLegFaces.addAll(makeBoxFaces(skin, sx, sy, -2.25f, -0.2f, -2.25f, 2.25f, 12.2f, 2.25f, 4, 12, 4, 0, 48, true))
        }
        parts.add(PartDef(2f, 6f, 0f, 5, lLegFaces))
    }

    private fun makeBoxFaces(
        skin: Bitmap,
        sx: Float,
        sy: Float,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        tw: Int, th: Int, td: Int,
        u: Int, v: Int,
        isOverlay: Boolean
    ): List<FaceDef> {
        val out = mutableListOf<FaceDef>()

        fun addFace(
            tu: Int, tv: Int, fw: Int, fh: Int,
            p0: FloatArray, p1: FloatArray, p2: FloatArray, p3: FloatArray,
            shade: Int
        ) {
            val bmp = cropUv(skin, tu, tv, fw, fh, sx, sy) ?: return
            if (isOverlay && isFullyTransparent(bmp)) return
            val bw = bmp.width.toFloat()
            val bh = bmp.height.toFloat()
            out.add(
                FaceDef(
                    bmp = bmp,
                    srcPts = floatArrayOf(0f, 0f, bw, 0f, bw, bh, 0f, bh),
                    v0 = p0, v1 = p1, v2 = p2, v3 = p3,
                    shadeAlpha = shade,
                    isOverlay = isOverlay
                )
            )
        }

        // Front (+Z)
        addFace(
            u + td, v + td, tw, th,
            floatArrayOf(x0, y0, z1), floatArrayOf(x1, y0, z1),
            floatArrayOf(x1, y1, z1), floatArrayOf(x0, y1, z1),
            0
        )
        // Back (-Z)
        addFace(
            u + td + tw + td, v + td, tw, th,
            floatArrayOf(x1, y0, z0), floatArrayOf(x0, y0, z0),
            floatArrayOf(x0, y1, z0), floatArrayOf(x1, y1, z0),
            38
        )
        // Right side (-X)
        addFace(
            u, v + td, td, th,
            floatArrayOf(x0, y0, z0), floatArrayOf(x0, y0, z1),
            floatArrayOf(x0, y1, z1), floatArrayOf(x0, y1, z0),
            26
        )
        // Left side (+X)
        addFace(
            u + td + tw, v + td, td, th,
            floatArrayOf(x1, y0, z1), floatArrayOf(x1, y0, z0),
            floatArrayOf(x1, y1, z0), floatArrayOf(x1, y1, z1),
            26
        )
        // Top (-Y)
        addFace(
            u + td, v, tw, td,
            floatArrayOf(x0, y0, z0), floatArrayOf(x1, y0, z0),
            floatArrayOf(x1, y0, z1), floatArrayOf(x0, y0, z1),
            0
        )
        // Bottom (+Y)
        addFace(
            u + td + tw, v, tw, td,
            floatArrayOf(x0, y1, z1), floatArrayOf(x1, y1, z1),
            floatArrayOf(x1, y1, z0), floatArrayOf(x0, y1, z0),
            48
        )

        return out
    }

    private fun cropUv(skin: Bitmap, tu: Int, tv: Int, fw: Int, fh: Int, sx: Float, sy: Float): Bitmap? {
        val x = (tu * sx).toInt().coerceIn(0, (skin.width - 1).coerceAtLeast(0))
        val y = (tv * sy).toInt().coerceIn(0, (skin.height - 1).coerceAtLeast(0))
        val w = (fw * sx).toInt().coerceAtLeast(1).coerceAtMost(skin.width - x)
        val h = (fh * sy).toInt().coerceAtLeast(1).coerceAtMost(skin.height - y)
        if (w <= 0 || h <= 0) return null
        return Bitmap.createBitmap(skin, x, y, w, h)
    }

    private fun isFullyTransparent(bmp: Bitmap): Boolean {
        val stepX = (bmp.width / 8).coerceAtLeast(1)
        val stepY = (bmp.height / 8).coerceAtLeast(1)
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                if (Color.alpha(bmp.getPixel(x, y)) > 12) return false
                x += stepX
            }
            y += stepY
        }
        return true
    }

    private fun createDefaultSteveSkin(): Bitmap {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint().apply { isAntiAlias = false }

        fun rect(x: Int, y: Int, w: Int, h: Int, hex: String) {
            p.color = Color.parseColor(hex)
            c.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), p)
        }

        // Head base (da + toc nau)
        rect(0, 0, 32, 16, "#B9886A")
        rect(8, 0, 8, 8, "#3B2719")   // Top hair
        rect(0, 8, 8, 3, "#3B2719")   // Right hair
        rect(16, 8, 8, 3, "#3B2719")  // Left hair
        rect(24, 8, 8, 6, "#3B2719")  // Back hair
        rect(8, 8, 8, 2, "#3B2719")   // Forehead hair
        rect(8, 10, 1, 1, "#3B2719")
        rect(15, 10, 1, 1, "#3B2719")
        // Mat, mui, mieng Steve
        rect(9, 12, 1, 1, "#FFFFFF"); rect(10, 12, 1, 1, "#4C4496")
        rect(13, 12, 1, 1, "#4C4496"); rect(14, 12, 1, 1, "#FFFFFF")
        rect(11, 13, 2, 1, "#9B6A4F")
        rect(10, 14, 4, 2, "#6B4229"); rect(11, 14, 2, 1, "#9B6A4F")

        // Than ao xanh ngoc
        rect(16, 16, 24, 16, "#1CA6B8")
        rect(22, 20, 4, 2, "#B9886A") // Co ao

        // Tay phai + tay trai
        rect(40, 16, 16, 16, "#B9886A")
        rect(40, 16, 16, 8, "#1CA6B8")
        rect(32, 48, 16, 16, "#B9886A")
        rect(32, 48, 16, 8, "#1CA6B8")

        // Quan xanh dam + giay xam
        rect(0, 16, 16, 16, "#3B4A8B")
        rect(0, 29, 16, 3, "#5A5A5A")
        rect(16, 48, 16, 16, "#3B4A8B")
        rect(16, 61, 16, 3, "#5A5A5A")

        return bmp
    }
}

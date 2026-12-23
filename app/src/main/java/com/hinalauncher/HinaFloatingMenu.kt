package com.hinalauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class HinaFloatingMenu(
    private val ctx: Context,
    private val root: FrameLayout,
    private val onToggleButtons: () -> Boolean,
    private val onOpenEditor: () -> Unit,
    private val onPressF3: () -> Unit,
    private val onToggleLog: () -> Boolean,
    private val onExitGame: () -> Unit,
    private val thirdTileLabel: String = "F3",
    private val thirdTileGlyph: String = "F3",
    private val extraTileLabel: String? = null,
    private val extraTileGlyph: String = "🖱",
    private val onExtraTileClick: (() -> Unit)? = null,
    private val hideTileLabelOn: String = "Ẩn nút",
    private val hideTileLabelOff: String = "Hiện nút",
    private val initialButtonsShown: Boolean = true,
    private val logTileLabelOn: String = "Ẩn LOG",
    private val logTileLabelOff: String = "LOG",
    private val logTileGlyph: String = "≡",
    private val initialLogShown: Boolean = true,
    private val logDotWhenOn: Boolean = false,
    private val thirdTileIconAsset: String = "icon_f3",
    private val logTileIconAsset: String = "icon_log",
    private val extraTileIconAsset: String = "icon_pc",
    private val closeOnToggleButtons: Boolean = true,
    private val closeOnToggleLog: Boolean = true,
    private val closeOnThirdTile: Boolean = true,
    private val closeOnExtraTile: Boolean = true,
    private val hideTileGlyph: String = "◎",
    private val hideTileIconAsset: String = "icon_hide",
    private val hideDotWhenOn: Boolean = false
) {

    private val uiHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop

    private var viewportW = 0
    private var viewportH = 0
    private var isOnRightEdge = true
    private var isDocked = false
    private var isPanelOpen = false
    private var menuEnabled = true

    private var buttonsShown = initialButtonsShown
    private var logShown = initialLogShown
    private var extraActive = false
    private var extraActiveLabel: String? = null

    private val bubbleSizePx = px(44)
    private val edgeMarginPx = px(6)
    private val panelW = px(214)
    private val panelH = px(188)

    private val dismissBackdrop: View
    private val bubbleContainer: FrameLayout
    private val arrowPeekView: TextView
    private val phonePanel: LinearLayout

    private lateinit var clockText: TextView
    private lateinit var hideTileLabel: TextView
    private lateinit var hideTileDot: View
    private lateinit var logTileLabel: TextView
    private lateinit var logTileDot: View
    private var extraTileLabelView: TextView? = null
    private var extraTileDot: View? = null

    private val autoDockRunnable = Runnable { dockToEdge() }
    private val clockTickRunnable = object : Runnable {
        override fun run() {
            updateClock()
            if (isPanelOpen) {
                uiHandler.postDelayed(this, 15000L)
            }
        }
    }

    init {
        dismissBackdrop = View(ctx).apply {
            setBackgroundColor(Color.TRANSPARENT)
            visibility = View.GONE
            setOnClickListener { closePanel() }
        }
        root.addView(
            dismissBackdrop,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        phonePanel = buildPhonePanel().apply {
            visibility = View.GONE
            elevation = px(10).toFloat()
        }
        root.addView(phonePanel, FrameLayout.LayoutParams(panelW, panelH))

        bubbleContainer = buildBubbleView().apply {
            elevation = px(8).toFloat()
        }
        root.addView(bubbleContainer, FrameLayout.LayoutParams(bubbleSizePx, bubbleSizePx))

        arrowPeekView = TextView(ctx).apply {
            text = "‹"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            alpha = 0.14f
            visibility = View.GONE
            elevation = px(8).toFloat()
        }
        root.addView(arrowPeekView, FrameLayout.LayoutParams(px(26), px(44)))

        attachBubbleTouch(bubbleContainer, fromArrow = false)
        attachBubbleTouch(arrowPeekView, fromArrow = true)
    }

    private fun buildBubbleView(): FrameLayout {
        val frame = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(px(2), Color.parseColor("#38BDF8"))
            }
            setPadding(px(2), px(2), px(2), px(2))
        }

        val inner = FrameLayout(ctx).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            clipToOutline = true
        }

        val customBmp = loadAssetBitmap("bubble")
        if (customBmp != null) {
            inner.addView(
                ImageView(ctx).apply {
                    setImageBitmap(customBmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        } else {
            inner.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#0284C7"))
            ).apply { shape = GradientDrawable.OVAL }
            inner.addView(
                TextView(ctx).apply {
                    text = "H"
                    textSize = 17f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }

        frame.addView(
            inner,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return frame
    }

    private fun buildPhonePanel(): LinearLayout {
        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F8FBFF"))
                cornerRadius = px(18).toFloat()
                setStroke(px(2), Color.parseColor("#7DD3FC"))
            }
            setPadding(px(9), px(7), px(9), px(7))
            isClickable = true
        }

        // Thanh trang thai dien thoai kieu Blue Archive
        val statusBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#0284C7"), Color.parseColor("#38BDF8"))
            ).apply {
                cornerRadius = px(10).toFloat()
            }
            setPadding(px(8), px(3), px(8), px(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }

        clockText = TextView(ctx).apply {
            text = currentTimeStr()
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        statusBar.addView(clockText)

        val notch = View(ctx).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#4DFFFFFF"))
                cornerRadius = px(3).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(px(30), px(3)).apply {
                marginStart = px(14)
                marginEnd = px(14)
            }
        }
        statusBar.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        statusBar.addView(notch)
        statusBar.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        statusBar.addView(TextView(ctx).apply {
            text = "SCHALE"
            textSize = 8.5f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E0F2FE"))
        })
        body.addView(statusBar)

        // Hang 1: An nut, Cai dat, F3 / Menu
        val row1 = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = px(5) }
        }

        val hideTile = createAppTile(hideTileIconAsset, hideTileLabelOn, hideTileGlyph, "#E0F2FE", "#0284C7") {
            buttonsShown = onToggleButtons()
            refreshTileStates()
            if (closeOnToggleButtons) closePanel()
        }
        hideTileLabel = hideTile.second
        hideTileDot = hideTile.third
        row1.addView(hideTile.first)

        val settingsTile = createAppTile("icon_settings", "Cài đặt", "⚙", "#EFF6FF", "#2563EB") {
            closePanel()
            onOpenEditor()
        }
        row1.addView(settingsTile.first)

        val f3Tile = createAppTile(thirdTileIconAsset, thirdTileLabel, thirdTileGlyph, "#F0F9FF", "#0369A1") {
            onPressF3()
            if (closeOnThirdTile) closePanel()
        }
        row1.addView(f3Tile.first)
        body.addView(row1)

        // Hang 2: LOG / Auto, Thoat, + O tuy chon (PC Touch / Skip)
        val row2 = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val logTile = createAppTile(logTileIconAsset, logTileLabelOff, logTileGlyph, "#F0F9FF", "#0284C7") {
            logShown = onToggleLog()
            refreshTileStates()
            if (closeOnToggleLog) closePanel()
        }
        logTileLabel = logTile.second
        logTileDot = logTile.third
        row2.addView(logTile.first)

        val exitTile = createAppTile("icon_exit", "Thoát", "⏻", "#FEF2F2", "#DC2626") {
            closePanel()
            onExitGame()
        }
        row2.addView(exitTile.first)

        if (extraTileLabel != null && onExtraTileClick != null) {
            val extraTile = createAppTile(extraTileIconAsset, extraTileLabel, extraTileGlyph, "#ECFEFF", "#0891B2") {
                onExtraTileClick.invoke()
                if (closeOnExtraTile) closePanel()
            }
            extraTileLabelView = extraTile.second
            extraTileDot = extraTile.third
            row2.addView(extraTile.first)
        } else {
            row2.addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            })
        }
        body.addView(row2)

        // Thanh home bar day dien thoai
        val homeBar = View(ctx).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CBD5E1"))
                cornerRadius = px(2).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(px(48), px(3)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = px(6)
            }
            setOnClickListener { closePanel() }
        }
        body.addView(homeBar)

        refreshTileStates()
        return body
    }

    private fun createAppTile(
        assetName: String,
        label: String,
        fallbackGlyph: String,
        fallbackBgHex: String,
        fallbackFgHex: String,
        onClick: () -> Unit
    ): Triple<LinearLayout, TextView, View> {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f
            ).apply {
                marginStart = px(2)
                marginEnd = px(2)
            }
            setOnClickListener { onClick() }
        }

        val iconBox = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(px(42), px(42))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(fallbackBgHex))
                cornerRadius = px(12).toFloat()
                setStroke(px(1), Color.parseColor("#BAE6FD"))
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, px(12).toFloat())
                }
            }
            clipToOutline = true
        }

        val bmp = loadAssetBitmap(assetName)
        if (bmp != null) {
            iconBox.addView(
                ImageView(ctx).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        } else {
            iconBox.addView(
                TextView(ctx).apply {
                    text = fallbackGlyph
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(fallbackFgHex))
                    gravity = Gravity.CENTER
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }

        val statusDot = View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#0EA5E9"))
                setStroke(px(1), Color.WHITE)
            }
            visibility = View.GONE
        }
        iconBox.addView(
            statusDot,
            FrameLayout.LayoutParams(px(8), px(8), Gravity.TOP or Gravity.END).apply {
                topMargin = px(3)
                marginEnd = px(3)
            }
        )

        val tv = TextView(ctx).apply {
            text = label
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1E293B"))
            gravity = Gravity.CENTER
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = px(3) }
        }

        col.addView(iconBox)
        col.addView(tv)
        return Triple(col, tv, statusDot)
    }

    private fun refreshTileStates() {
        hideTileLabel.text = if (buttonsShown) hideTileLabelOn else hideTileLabelOff
        val showHideDot = if (hideDotWhenOn) buttonsShown else !buttonsShown
        hideTileDot.visibility = if (showHideDot) View.VISIBLE else View.GONE
        logTileLabel.text = if (logShown) logTileLabelOn else logTileLabelOff
        val showLogDot = if (logDotWhenOn) logShown else !logShown
        logTileDot.visibility = if (showLogDot) View.VISIBLE else View.GONE
        if (extraTileLabel != null) {
            extraTileLabelView?.text = if (extraActive) extraActiveLabel ?: extraTileLabel else extraTileLabel
            extraTileDot?.visibility = if (extraActive) View.VISIBLE else View.GONE
        }
    }

    fun syncButtonsVisible(visible: Boolean) {
        buttonsShown = visible
        refreshTileStates()
    }

    fun syncLogVisible(visible: Boolean) {
        logShown = visible
        refreshTileStates()
    }

    fun syncExtraActive(active: Boolean, activeLabel: String? = null) {
        extraActive = active
        extraActiveLabel = activeLabel
        refreshTileStates()
    }

    fun setViewportSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val firstInit = (viewportW == 0 || viewportH == 0)
        viewportW = w
        viewportH = h
        if (firstInit) {
            isOnRightEdge = true
            bubbleContainer.x = (w - bubbleSizePx - edgeMarginPx).toFloat()
            bubbleContainer.y = px(20).toFloat()
            syncArrowPosition()
            scheduleAutoDock()
        } else {
            val clampedY = bubbleContainer.y.coerceIn(
                edgeMarginPx.toFloat(),
                (h - bubbleSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx).toFloat()
            )
            val targetX = if (isOnRightEdge) {
                (w - bubbleSizePx - edgeMarginPx).toFloat()
            } else {
                edgeMarginPx.toFloat()
            }
            bubbleContainer.x = targetX
            bubbleContainer.y = clampedY
            syncArrowPosition()
            if (isPanelOpen) positionPanelInward()
        }
    }

    fun setMenuVisible(visible: Boolean) {
        menuEnabled = visible
        if (!visible) {
            cancelAutoDock()
            closePanel(immediate = true)
            bubbleContainer.visibility = View.GONE
            arrowPeekView.visibility = View.GONE
        } else {
            if (isDocked) {
                arrowPeekView.visibility = View.VISIBLE
                bubbleContainer.visibility = View.INVISIBLE
            } else {
                bubbleContainer.visibility = View.VISIBLE
                arrowPeekView.visibility = View.GONE
                scheduleAutoDock()
            }
        }
    }

    fun handleBack(): Boolean {
        if (isPanelOpen) {
            closePanel()
            return true
        }
        return false
    }

    fun release() {
        uiHandler.removeCallbacksAndMessages(null)
    }

    private fun attachBubbleTouch(target: View, fromArrow: Boolean) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var moved = false

        target.setOnTouchListener { _, ev ->
            if (!menuEnabled) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelAutoDock()
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    if (fromArrow && isDocked) {
                        bubbleContainer.y = arrowPeekView.y
                        bubbleContainer.x = if (isOnRightEdge) {
                            (viewportW - bubbleSizePx - edgeMarginPx).toFloat()
                        } else {
                            edgeMarginPx.toFloat()
                        }
                    }
                    startX = bubbleContainer.x
                    startY = bubbleContainer.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        moved = true
                        if (isDocked) undockImmediate()
                        if (isPanelOpen) closePanel(immediate = true)
                    }
                    if (moved) {
                        val maxX = (viewportW - bubbleSizePx).coerceAtLeast(0).toFloat()
                        val maxY = (viewportH - bubbleSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx).toFloat()
                        bubbleContainer.x = (startX + dx).coerceIn(0f, maxX)
                        bubbleContainer.y = (startY + dy).coerceIn(edgeMarginPx.toFloat(), maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        snapToNearestEdge()
                        scheduleAutoDock()
                    } else {
                        if (isDocked) {
                            undockAnimated { openPanel() }
                        } else if (isPanelOpen) {
                            closePanel()
                        } else {
                            openPanel()
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun snapToNearestEdge() {
        if (viewportW <= 0) return
        val centerX = bubbleContainer.x + bubbleSizePx / 2f
        isOnRightEdge = centerX >= viewportW / 2f
        val targetX = if (isOnRightEdge) {
            (viewportW - bubbleSizePx - edgeMarginPx).toFloat()
        } else {
            edgeMarginPx.toFloat()
        }
        bubbleContainer.animate()
            .x(targetX)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator(2f))
            .withEndAction { syncArrowPosition() }
            .start()
    }

    private fun syncArrowPosition() {
        if (viewportW <= 0) return
        arrowPeekView.text = if (isOnRightEdge) "‹" else "›"
        arrowPeekView.x = if (isOnRightEdge) {
            (viewportW - arrowPeekView.layoutParams.width).toFloat()
        } else {
            0f
        }
        arrowPeekView.y = bubbleContainer.y
    }

    private fun scheduleAutoDock() {
        cancelAutoDock()
        if (!menuEnabled || isPanelOpen) return
        uiHandler.postDelayed(autoDockRunnable, 5000L)
    }

    private fun cancelAutoDock() {
        uiHandler.removeCallbacks(autoDockRunnable)
    }

    private fun dockToEdge() {
        if (!menuEnabled || isPanelOpen || isDocked || viewportW <= 0) return
        isDocked = true
        syncArrowPosition()
        val offX = if (isOnRightEdge) viewportW.toFloat() else -bubbleSizePx.toFloat()
        bubbleContainer.animate()
            .x(offX)
            .alpha(0f)
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (isDocked && menuEnabled) {
                    bubbleContainer.visibility = View.INVISIBLE
                    arrowPeekView.alpha = 0.14f
                    arrowPeekView.visibility = View.VISIBLE
                }
            }
            .start()
    }

    private fun undockImmediate() {
        isDocked = false
        arrowPeekView.visibility = View.GONE
        bubbleContainer.animate().cancel()
        bubbleContainer.alpha = 1f
        bubbleContainer.visibility = View.VISIBLE
    }

    private fun undockAnimated(onDone: () -> Unit) {
        isDocked = false
        arrowPeekView.visibility = View.GONE
        val startX = if (isOnRightEdge) viewportW.toFloat() else -bubbleSizePx.toFloat()
        val targetX = if (isOnRightEdge) {
            (viewportW - bubbleSizePx - edgeMarginPx).toFloat()
        } else {
            edgeMarginPx.toFloat()
        }
        bubbleContainer.x = startX
        bubbleContainer.y = arrowPeekView.y
        bubbleContainer.alpha = 0f
        bubbleContainer.visibility = View.VISIBLE
        bubbleContainer.animate()
            .x(targetX)
            .alpha(1f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator(2f))
            .withEndAction { onDone() }
            .start()
    }

    private fun openPanel() {
        if (!menuEnabled) return
        cancelAutoDock()
        isPanelOpen = true
        updateClock()
        uiHandler.removeCallbacks(clockTickRunnable)
        uiHandler.postDelayed(clockTickRunnable, 15000L)

        positionPanelInward()
        dismissBackdrop.visibility = View.VISIBLE
        phonePanel.visibility = View.VISIBLE
        phonePanel.pivotX = if (isOnRightEdge) panelW.toFloat() else 0f
        phonePanel.pivotY = (panelH / 2f)
        phonePanel.scaleX = 0.88f
        phonePanel.scaleY = 0.88f
        phonePanel.alpha = 0f
        phonePanel.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator(2f))
            .start()
    }

    private fun closePanel(immediate: Boolean = false) {
        if (!isPanelOpen && phonePanel.visibility != View.VISIBLE) return
        isPanelOpen = false
        uiHandler.removeCallbacks(clockTickRunnable)
        dismissBackdrop.visibility = View.GONE

        if (immediate) {
            phonePanel.animate().cancel()
            phonePanel.visibility = View.GONE
        } else {
            phonePanel.animate()
                .scaleX(0.9f)
                .scaleY(0.9f)
                .alpha(0f)
                .setDuration(140L)
                .withEndAction {
                    if (!isPanelOpen) phonePanel.visibility = View.GONE
                }
                .start()
        }
        if (menuEnabled && !isDocked) scheduleAutoDock()
    }

    private fun positionPanelInward() {
        if (viewportW <= 0 || viewportH <= 0) return
        val gap = px(8)
        val desiredX = if (isOnRightEdge) {
            bubbleContainer.x - panelW - gap
        } else {
            bubbleContainer.x + bubbleSizePx + gap
        }
        val maxX = (viewportW - panelW - gap).coerceAtLeast(gap).toFloat()
        val finalX = desiredX.coerceIn(gap.toFloat(), maxX)

        val bubbleCenterY = bubbleContainer.y + bubbleSizePx / 2f
        val maxY = (viewportH - panelH - gap).coerceAtLeast(gap).toFloat()
        val finalY = (bubbleCenterY - panelH / 2f).coerceIn(gap.toFloat(), maxY)

        phonePanel.x = finalX
        phonePanel.y = finalY
    }

    private fun updateClock() {
        clockText.text = currentTimeStr()
    }

    private fun currentTimeStr(): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    private fun loadAssetBitmap(baseName: String): Bitmap? {
        val exts = arrayOf("png", "webp", "jpg", "jpeg")
        for (ext in exts) {
            try {
                ctx.assets.open("hud_icons/$baseName.$ext").use { inp ->
                    val bmp = BitmapFactory.decodeStream(inp)
                    if (bmp != null) return bmp
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun px(dpVal: Int): Int = (dpVal * ctx.resources.displayMetrics.density).toInt()
}

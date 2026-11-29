package com.hinalauncher

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.hypot

internal data class CustomKeyBtn(
    val id: String,
    var label: String,
    var glfwKey: Int,
    var xRatio: Float,
    var yRatio: Float,
    var sizeDp: Int = 52,
    var opacity: Int = 75
)

internal data class KeyChoice(
    val shortLabel: String,
    val title: String,
    val glfwKey: Int
)

internal class CustomButtonsManager(
    private val ctx: Context,
    private val root: FrameLayout,
    private val anchorView: View,
    private val onImmersiveRestore: () -> Unit
) {
    private val prefs = ctx.getSharedPreferences("hina_custom_buttons", Context.MODE_PRIVATE)
    private val buttons = mutableListOf<CustomKeyBtn>()
    private val playViews = mutableListOf<PlayCircleButton>()

    private var viewW = 0
    private var viewH = 0
    private var playButtonsVisible = true

    var isEditing: Boolean = false
        private set

    private var editorOverlay: FrameLayout? = null
    private var dragCanvas: FrameLayout? = null
    private var editorToolbar: LinearLayout? = null
    private var toolbarAtTop = true
    private var selectedBtnId: String? = null
    private var onEditorDoneCallback: (() -> Unit)? = null

    private var selInfoText: TextView? = null
    private var editKeyBtn: Button? = null
    private var deleteKeyBtn: Button? = null
    private var sizeValueText: TextView? = null
    private var sizeSeek: SeekBar? = null
    private var opacityValueText: TextView? = null
    private var opacitySeek: SeekBar? = null
    private var slidersRow: LinearLayout? = null
    private var hintRow: TextView? = null
    private var updatingSliders = false

    private val keyChoices: List<KeyChoice> = buildKeyChoices()

    init {
        loadButtons()
    }

    fun setViewportSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == viewW && h == viewH && playViews.size == buttons.size) return
        viewW = w
        viewH = h
        if (isEditing) {
            rebuildEditViews()
        } else {
            rebuildPlayViews()
        }
    }

    fun setPlayButtonsVisible(visible: Boolean) {
        playButtonsVisible = visible
        val vis = if (visible && !isEditing) View.VISIBLE else View.GONE
        for (v in playViews) v.visibility = vis
    }

    fun releaseAllPressedKeys() {
        for (v in playViews) v.releaseKey()
    }

    fun openEditor(onDone: () -> Unit) {
        if (isEditing) return
        isEditing = true
        onEditorDoneCallback = onDone
        releaseAllPressedKeys()
        clearPlayViews()

        if (viewW <= 0 || viewH <= 0) {
            viewW = root.width.coerceAtLeast(1)
            viewH = root.height.coerceAtLeast(1)
        }

        val overlay = FrameLayout(ctx).apply {
            setBackgroundColor(Color.parseColor("#8A050914"))
            isClickable = true
            isFocusable = true
        }

        val canvasLayer = FrameLayout(ctx)
        overlay.addView(
            canvasLayer,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        dragCanvas = canvasLayer

        val bar = buildEditorToolbar()
        overlay.addView(bar, makeToolbarParams(toolbarAtTop))
        editorToolbar = bar

        canvasLayer.setOnClickListener {
            selectedBtnId = null
            syncSelectionUi()
        }

        root.addView(
            overlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        editorOverlay = overlay

        selectedBtnId = buttons.firstOrNull()?.id
        rebuildEditViews()
        syncSelectionUi()
    }

    fun finishEditor() {
        if (!isEditing) return
        saveButtons()
        isEditing = false
        editorOverlay?.let { root.removeView(it) }
        editorOverlay = null
        dragCanvas = null
        editorToolbar = null
        selectedBtnId = null
        rebuildPlayViews()
        val cb = onEditorDoneCallback
        onEditorDoneCallback = null
        cb?.invoke()
    }

    private fun buildEditorToolbar(): LinearLayout {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = boxBg("#EB0B1220", 12f, "#994ADE80")
            setPadding(dp(10), dp(7), dp(10), dp(7))
            isClickable = true
        }

        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        selInfoText = TextView(ctx).apply {
            text = "CHỈNH SỬA NÚT"
            textSize = 11.5f
            setTextColor(Color.parseColor("#86EFAC"))
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(selInfoText)

        topRow.addView(barBtn("+ THÊM", "#2E7D32", "#86EFAC") {
            showKeyPickerDialog(existing = null)
        })

        editKeyBtn = barBtn("ĐỔI PHÍM", "#1E3A5F", "#60A5FA") {
            val b = currentSelected() ?: return@barBtn
            showKeyPickerDialog(existing = b)
        }
        topRow.addView(editKeyBtn)

        deleteKeyBtn = barBtn("XÓA", "#991B1B", "#FCA5A5") {
            val b = currentSelected() ?: return@barBtn
            buttons.removeAll { it.id == b.id }
            selectedBtnId = buttons.firstOrNull()?.id
            saveButtons()
            rebuildEditViews()
            syncSelectionUi()
        }
        topRow.addView(deleteKeyBtn)

        topRow.addView(barBtn("↕", "#334155", "#CBD5E1") {
            toolbarAtTop = !toolbarAtTop
            editorToolbar?.layoutParams = makeToolbarParams(toolbarAtTop)
        })

        topRow.addView(barBtn("DONE", "#15803D", "#4ADE80") {
            finishEditor()
        })

        bar.addView(topRow)

        hintRow = TextView(ctx).apply {
            text = "Chạm nút để chỉnh cỡ & độ mờ • Giữ kéo đi bất kỳ đâu • Bấm + THÊM để tạo nút mới"
            textSize = 10.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, dp(5), 0, dp(1))
        }
        bar.addView(hintRow)

        sizeValueText = TextView(ctx).apply {
            text = "Cỡ: 52"
            textSize = 11f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
        }
        sizeSeek = SeekBar(ctx).apply {
            max = 64 // 32dp -> 96dp
            progress = 20
            progressTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#86EFAC"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (updatingSliders) return
                    val b = currentSelected() ?: return
                    b.sizeDp = 32 + p
                    sizeValueText?.text = "Cỡ: ${b.sizeDp}"
                    updateSingleEditView(b)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        opacityValueText = TextView(ctx).apply {
            text = "Mờ: 75%"
            textSize = 11f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        }
        opacitySeek = SeekBar(ctx).apply {
            max = 85 // 15% -> 100%
            progress = 60
            progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#7DD3FC"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (updatingSliders) return
                    val b = currentSelected() ?: return
                    b.opacity = 15 + p
                    opacityValueText?.text = "Mờ: ${b.opacity}%"
                    updateSingleEditView(b)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        slidersRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, 0)
            addView(sizeValueText)
            addView(sizeSeek)
            addView(opacityValueText)
            addView(opacitySeek)
        }
        bar.addView(slidersRow)

        return bar
    }

    private fun makeToolbarParams(atTop: Boolean): FrameLayout.LayoutParams {
        val gravity = if (atTop) (Gravity.TOP or Gravity.CENTER_HORIZONTAL) else (Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        return FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity)
            .apply {
                val m = dp(10)
                setMargins(m, m, m, m)
            }
    }

    private fun showKeyPickerDialog(existing: CustomKeyBtn?) {
        lateinit var dialog: AlertDialog

        val labelInput = EditText(ctx).apply {
            setText(existing?.label ?: "R")
            hint = "Ký tự hiện trên nút (1-4 chữ)"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = boxBg("#99070C16", 9f, "#7394A3B8")
            setPadding(dp(10), dp(7), dp(10), dp(7))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }

        val spinner = Spinner(ctx).apply {
            background = boxBg("#99070C16", 9f, "#7394A3B8")
            setPopupBackgroundDrawable(boxBg("#F5111927", 9f, "#73CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40))
                .apply { topMargin = dp(4); bottomMargin = dp(8) }
        }

        val titles = keyChoices.map { it.title }
        spinner.adapter = object : ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_item, titles) {
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup): View {
                return TextView(ctx).apply {
                    text = titles[pos]
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
            }
            override fun getDropDownView(pos: Int, convertView: View?, parent: ViewGroup): View {
                return TextView(ctx).apply {
                    text = titles[pos]
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                }
            }
        }

        val initIdx = if (existing != null) {
            keyChoices.indexOfFirst { it.glfwKey == existing.glfwKey }.takeIf { it >= 0 } ?: 0
        } else {
            keyChoices.indexOfFirst { it.glfwKey == 82 }.takeIf { it >= 0 } ?: 0 // Mac dinh R
        }
        spinner.setSelection(initIdx)

        var userEditedLabel = existing != null
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!userEditedLabel && pos in keyChoices.indices) {
                    labelInput.setText(keyChoices[pos].shortLabel)
                }
                userEditedLabel = false
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }

        // Hang nut chon nhanh cac phim Mod / Pixelmon hay dung nhat
        val quickKeys = listOf(82, 265, 264, 59, 77, 78, 85, 75, 73, 81, 258, 341, 66, 71, 80, 294)
        val quickRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (code in quickKeys) {
            val choiceIdx = keyChoices.indexOfFirst { it.glfwKey == code }
            if (choiceIdx < 0) continue
            val kc = keyChoices[choiceIdx]
            quickRow.addView(TextView(ctx).apply {
                text = kc.shortLabel
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                background = boxBg("#CC1E293B", 8f, "#804ADE80")
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(5) }
                setOnClickListener {
                    userEditedLabel = false
                    spinner.setSelection(choiceIdx)
                    labelInput.setText(kc.shortLabel)
                }
            })
        }

        val quickScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            addView(quickRow)
        }

        val shell = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = boxBg("#F20B1220", 14f, "#4ADE80")
            setPadding(dp(14), dp(12), dp(14), dp(12))

            addView(TextView(ctx).apply {
                text = if (existing == null) "THÊM NÚT BẤM MỚI" else "ĐỔI PHÍM & TÊN NÚT"
                textSize = 13.5f
                setTextColor(Color.parseColor("#4ADE80"))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, dp(6))
            })

            addView(TextView(ctx).apply {
                text = "Chọn nhanh (Pixelmon & Mod phổ biến):"
                textSize = 11f
                setTextColor(Color.parseColor("#BAE6FD"))
                setPadding(0, 0, 0, dp(4))
            })
            addView(quickScroll)

            addView(TextView(ctx).apply {
                text = "Hoặc chọn từ danh sách đầy đủ:"
                textSize = 11f
                setTextColor(Color.parseColor("#CBD5E1"))
            })
            addView(spinner)

            addView(TextView(ctx).apply {
                text = "Chữ hiển thị trên nút tròn:"
                textSize = 11f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(0, 0, 0, dp(3))
            })
            addView(labelInput.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            })

            val btnRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(dialogBtn("HỦY", "#334155", "#94A3B8") {
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) }
                })
                addView(dialogBtn(if (existing == null) "THÊM NÚT" else "CẬP NHẬT", "#2E7D32", "#4ADE80") {
                    val selPos = spinner.selectedItemPosition.coerceIn(0, keyChoices.lastIndex)
                    val chosen = keyChoices[selPos]
                    val finalLabel = labelInput.text.toString().trim().take(5).ifBlank { chosen.shortLabel }
                    if (existing == null) {
                        val offset = (buttons.size % 5) * 0.04f
                        val newBtn = CustomKeyBtn(
                            id = UUID.randomUUID().toString(),
                            label = finalLabel,
                            glfwKey = chosen.glfwKey,
                            xRatio = (0.5f + offset).coerceIn(0.15f, 0.85f),
                            yRatio = (0.5f + offset * 0.6f).coerceIn(0.22f, 0.78f),
                            sizeDp = 52,
                            opacity = 75
                        )
                        buttons.add(newBtn)
                        selectedBtnId = newBtn.id
                    } else {
                        existing.glfwKey = chosen.glfwKey
                        existing.label = finalLabel
                    }
                    saveButtons()
                    rebuildEditViews()
                    syncSelectionUi()
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
                })
            }
            addView(btnRow)
        }

        dialog = AlertDialog.Builder(ctx).setView(shell).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { onImmersiveRestore() }
            show()
        }
    }

    private fun currentSelected(): CustomKeyBtn? = buttons.firstOrNull { it.id == selectedBtnId }

    private fun syncSelectionUi() {
        val sel = currentSelected()
        val hasSel = sel != null
        editKeyBtn?.isEnabled = hasSel
        editKeyBtn?.alpha = if (hasSel) 1f else 0.4f
        deleteKeyBtn?.isEnabled = hasSel
        deleteKeyBtn?.alpha = if (hasSel) 1f else 0.4f

        if (sel == null) {
            selInfoText?.text = "CHỈNH SỬA NÚT (${buttons.size})"
            slidersRow?.visibility = View.GONE
            hintRow?.visibility = View.VISIBLE
        } else {
            val keyName = keyChoices.firstOrNull { it.glfwKey == sel.glfwKey }?.shortLabel ?: "#${sel.glfwKey}"
            selInfoText?.text = "Nút: ${sel.label} (Phím $keyName)"
            hintRow?.visibility = View.GONE
            slidersRow?.visibility = View.VISIBLE
            updatingSliders = true
            sizeSeek?.progress = (sel.sizeDp - 32).coerceIn(0, 64)
            sizeValueText?.text = "Cỡ: ${sel.sizeDp}"
            opacitySeek?.progress = (sel.opacity - 15).coerceIn(0, 85)
            opacityValueText?.text = "Mờ: ${sel.opacity}%"
            updatingSliders = false
        }

        val canvas = dragCanvas ?: return
        for (i in 0 until canvas.childCount) {
            val child = canvas.getChildAt(i) as? EditCircleButton ?: continue
            child.setSelectedState(child.btn.id == selectedBtnId)
        }
    }

    private fun updateSingleEditView(btn: CustomKeyBtn) {
        val canvas = dragCanvas ?: return
        for (i in 0 until canvas.childCount) {
            val child = canvas.getChildAt(i) as? EditCircleButton ?: continue
            if (child.btn.id == btn.id) {
                applyLayout(child, btn)
                child.refreshVisual()
                break
            }
        }
    }

    private fun rebuildEditViews() {
        val canvas = dragCanvas ?: return
        canvas.removeAllViews()
        if (viewW <= 0 || viewH <= 0) return
        for (btn in buttons) {
            val ev = EditCircleButton(ctx, btn)
            ev.setSelectedState(btn.id == selectedBtnId)
            applyLayout(ev, btn)
            canvas.addView(ev)
        }
    }

    private fun clearPlayViews() {
        for (v in playViews) {
            v.releaseKey()
            root.removeView(v)
        }
        playViews.clear()
    }

    private fun rebuildPlayViews() {
        clearPlayViews()
        if (isEditing || viewW <= 0 || viewH <= 0) return
        val baseIdx = (root.indexOfChild(anchorView) + 1).coerceIn(0, root.childCount)
        for ((offset, btn) in buttons.withIndex()) {
            val pv = PlayCircleButton(ctx, btn)
            pv.visibility = if (playButtonsVisible) View.VISIBLE else View.GONE
            applyLayout(pv, btn)
            root.addView(pv, (baseIdx + offset).coerceAtMost(root.childCount))
            playViews.add(pv)
        }
    }

    private fun applyLayout(v: View, btn: CustomKeyBtn) {
        val sizePx = dp(btn.sizeDp)
        val maxL = (viewW - sizePx).coerceAtLeast(0)
        val maxT = (viewH - sizePx).coerceAtLeast(0)
        val left = (btn.xRatio * viewW - sizePx / 2f).toInt().coerceIn(0, maxL)
        val top = (btn.yRatio * viewH - sizePx / 2f).toInt().coerceIn(0, maxT)
        val lp = (v.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(sizePx, sizePx)
        lp.width = sizePx
        lp.height = sizePx
        lp.gravity = Gravity.TOP or Gravity.START
        lp.leftMargin = left
        lp.topMargin = top
        v.layoutParams = lp
    }

    private fun saveButtons() {
        val arr = JSONArray()
        for (b in buttons) {
            arr.put(JSONObject().apply {
                put("id", b.id)
                put("label", b.label)
                put("key", b.glfwKey)
                put("x", b.xRatio.toDouble())
                put("y", b.yRatio.toDouble())
                put("size", b.sizeDp)
                put("opacity", b.opacity)
            })
        }
        prefs.edit().putString("buttons_json", arr.toString()).apply()
    }

    private fun loadButtons() {
        buttons.clear()
        val raw = prefs.getString("buttons_json", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                buttons.add(
                    CustomKeyBtn(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        label = o.optString("label", "R"),
                        glfwKey = o.optInt("key", 82),
                        xRatio = o.optDouble("x", 0.5).toFloat().coerceIn(0.03f, 0.97f),
                        yRatio = o.optDouble("y", 0.5).toFloat().coerceIn(0.05f, 0.95f),
                        sizeDp = o.optInt("size", 52).coerceIn(32, 96),
                        opacity = o.optInt("opacity", 75).coerceIn(15, 100)
                    )
                )
            }
        } catch (_: Exception) {}
    }

    private inner class PlayCircleButton(context: Context, val btn: CustomKeyBtn) : View(context) {
        private var pressedDown = false
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * context.resources.displayMetrics.density
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }

        init {
            updateAlpha()
        }

        fun releaseKey() {
            if (pressedDown) {
                pressedDown = false
                GameBridge.nativeSendKey(btn.glfwKey, 0, false)
                updateAlpha()
                invalidate()
            }
        }

        private fun updateAlpha() {
            val base = (btn.opacity / 100f).coerceIn(0.15f, 1f)
            alpha = if (pressedDown) (base + 0.25f).coerceAtMost(1f) else base
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = (width.coerceAtMost(height) / 2f) - strokePaint.strokeWidth
            if (r <= 2f) return

            fillPaint.color = Color.parseColor(if (pressedDown) "#CC166534" else "#A60F172A")
            strokePaint.color = Color.parseColor(if (pressedDown) "#FF4ADE80" else "#CCFFFFFF")
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, strokePaint)

            val scale = when {
                btn.label.length <= 1 -> 0.46f
                btn.label.length == 2 -> 0.38f
                btn.label.length == 3 -> 0.30f
                else -> 0.24f
            }
            textPaint.textSize = (width * scale).coerceAtLeast(10f * resources.displayMetrics.density)
            val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(btn.label, cx, textY, textPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val r = width / 2f
                    if (hypot((event.x - r).toDouble(), (event.y - r).toDouble()) > r * 1.15) {
                        return false
                    }
                    if (!pressedDown) {
                        pressedDown = true
                        GameBridge.nativeSendKey(btn.glfwKey, 0, true)
                        updateAlpha()
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> return pressedDown
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    releaseKey()
                    return true
                }
            }
            return false
        }
    }

    private inner class EditCircleButton(context: Context, val btn: CustomKeyBtn) : View(context) {
        private var selected = false
        private var downRawX = 0f
        private var downRawY = 0f
        private var startCx = 0f
        private var startCy = 0f

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }

        init {
            refreshVisual()
        }

        fun setSelectedState(isSel: Boolean) {
            selected = isSel
            invalidate()
        }

        fun refreshVisual() {
            alpha = (btn.opacity / 100f).coerceIn(0.15f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val cx = width / 2f
            val cy = height / 2f
            strokePaint.strokeWidth = (if (selected) 3f else 2f) * d
            val r = (width.coerceAtMost(height) / 2f) - strokePaint.strokeWidth
            if (r <= 2f) return

            fillPaint.color = Color.parseColor(if (selected) "#CC14532D" else "#A60F172A")
            strokePaint.color = Color.parseColor(if (selected) "#FF4ADE80" else "#CCFFFFFF")
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, strokePaint)

            val scale = when {
                btn.label.length <= 1 -> 0.46f
                btn.label.length == 2 -> 0.38f
                btn.label.length == 3 -> 0.30f
                else -> 0.24f
            }
            textPaint.textSize = (width * scale).coerceAtLeast(10f * d)
            val textY = cy - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(btn.label, cx, textY, textPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startCx = btn.xRatio * viewW
                    startCy = btn.yRatio * viewH
                    selectedBtnId = btn.id
                    bringToFront()
                    syncSelectionUi()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val half = dp(btn.sizeDp) / 2f
                    val maxX = (viewW - half).coerceAtLeast(half)
                    val maxY = (viewH - half).coerceAtLeast(half)
                    val newCx = (startCx + (event.rawX - downRawX)).coerceIn(half, maxX)
                    val newCy = (startCy + (event.rawY - downRawY)).coerceIn(half, maxY)
                    if (viewW > 0) btn.xRatio = newCx / viewW
                    if (viewH > 0) btn.yRatio = newCy / viewH
                    applyLayout(this, btn)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
            }
            return false
        }
    }

    private fun barBtn(label: String, fillHex: String, strokeHex: String, onClick: () -> Unit) = Button(ctx).apply {
        text = label
        textSize = 10f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = boxBg(fillHex, 7f, strokeHex)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(8), 0, dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28))
            .apply { marginStart = dp(5) }
        setOnClickListener { onClick() }
    }

    private fun dialogBtn(label: String, fillHex: String, strokeHex: String, onClick: () -> Unit) = Button(ctx).apply {
        text = label
        textSize = 11.5f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = boxBg(fillHex, 9f, strokeHex)
        backgroundTintList = null
        setOnClickListener { onClick() }
    }

    private fun boxBg(fillHex: String, radiusDp: Float, strokeHex: String) = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        cornerRadius = radiusDp * ctx.resources.displayMetrics.density
        setStroke((1.2f * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private fun buildKeyChoices(): List<KeyChoice> {
        val list = mutableListOf(
            KeyChoice("R", "R  (Tung Pokémon / Reload)", 82),
            KeyChoice("↑", "↑  (Mũi tên Lên - Đổi Pokémon)", 265),
            KeyChoice("↓", "↓  (Mũi tên Xuống - Đổi Pokémon)", 264),
            KeyChoice("←", "←  (Mũi tên Trái)", 263),
            KeyChoice("→", "→  (Mũi tên Phải)", 262),
            KeyChoice(";", ";  (Semicolon - Dấu chấm phẩy)", 59),
            KeyChoice("M", "M  (Bản đồ / Menu Mod)", 77),
            KeyChoice("N", "N  (Phím N)", 78),
            KeyChoice("U", "U  (Phím U - Công thức / Mod)", 85),
            KeyChoice("K", "K  (Phím K)", 75),
            KeyChoice("I", "I  (Phím I)", 73),
            KeyChoice("Q", "Q  (Thả vật phẩm)", 81),
            KeyChoice("TAB", "TAB  (Danh sách người chơi)", 258),
            KeyChoice("CTRL", "CTRL  (Chạy nhanh / Kết hợp)", 341),
            KeyChoice("SHIFT", "SHIFT  (Cúi / Chuyển nhanh đồ)", 340),
            KeyChoice("ALT", "ALT  (Phím Alt trái)", 342),
            KeyChoice("B", "B  (Phím B - Waypoint / Battle)", 66),
            KeyChoice("G", "G  (Phím G - Kỹ năng ngoài)", 71),
            KeyChoice("P", "P  (Phím P - Máy ảnh / Mod)", 80),
            KeyChoice("F5", "F5  (Đổi góc nhìn thứ 3)", 294)
        )
        val existingCodes = list.map { it.glfwKey }.toHashSet()
        for (ch in 'A'..'Z') {
            if (ch.code !in existingCodes) {
                list.add(KeyChoice(ch.toString(), "$ch  (Phím $ch)", ch.code))
            }
        }
        for (d in '1'..'9') list.add(KeyChoice(d.toString(), "$d  (Phím số $d)", d.code))
        list.add(KeyChoice("0", "0  (Phím số 0)", 48))
        list.addAll(
            listOf(
                KeyChoice("[", "[  (Ngoặc vuông trái)", 91),
                KeyChoice("]", "]  (Ngoặc vuông phải)", 93),
                KeyChoice("-", "-  (Dấu trừ)", 45),
                KeyChoice("=", "=  (Dấu bằng)", 61),
                KeyChoice(",", ",  (Dấu phẩy)", 44),
                KeyChoice(".", ".  (Dấu chấm)", 46),
                KeyChoice("/", "/  (Dấu gạch chéo / Lệnh)", 47),
                KeyChoice("`", "`  (Phím dấu huyền ~)", 96),
                KeyChoice("SPC", "SPACE  (Phím Cách)", 32),
                KeyChoice("ENT", "ENTER  (Phím Enter)", 257),
                KeyChoice("ESC", "ESC  (Tạm dừng / Thoát menu)", 256)
            )
        )
        for (f in 1..12) {
            val code = 289 + f
            if (code !in existingCodes) {
                list.add(KeyChoice("F$f", "F$f  (Phím chức năng F$f)", code))
            }
        }
        return list
    }
}

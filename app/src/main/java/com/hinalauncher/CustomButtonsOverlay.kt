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
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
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

internal data class ButtonPreset(
    val name: String,
    val buttons: List<CustomKeyBtn>
)

internal data class KeyChoice(
    val shortLabel: String,
    val glfwKey: Int
)

internal class CustomButtonsManager(
    private val ctx: Context,
    private val root: FrameLayout,
    private val anchorView: View,
    private val onImmersiveRestore: () -> Unit,
    private val onKeyEvent: ((glfwKey: Int, down: Boolean) -> Unit)? = null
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
    private var inspectorCard: LinearLayout? = null
    private var selectedBtnId: String? = null
    private var onEditorDoneCallback: (() -> Unit)? = null

    private var inspectorTitle: TextView? = null
    private var sizeValueText: TextView? = null
    private var sizeSeek: SeekBar? = null
    private var opacityValueText: TextView? = null
    private var opacitySeek: SeekBar? = null
    private var updatingSliders = false

    private val keyChoices: List<KeyChoice> = buildKeyChoices()

    init {
        loadButtons()
    }

    fun setViewportSize(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == viewW && h == viewH) return
        viewW = w
        viewH = h
        root.post {
            if (isEditing) {
                rebuildEditViews()
            } else {
                rebuildPlayViews()
            }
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
            setBackgroundColor(Color.parseColor("#4D0F172A"))
            isClickable = true
            isFocusable = true
        }

        val canvasLayer = FrameLayout(ctx)
        overlay.addView(
            canvasLayer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        dragCanvas = canvasLayer

        // Thanh 3 nut gon: Done (dau tich), Them (dau cong), Bo nut da luu (dau gach)
        val topBar = buildTopThreeBar()
        overlay.addView(
            topBar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { topMargin = dp(10) }
        )

        // Bang doi phim / co / do mo — chi hien khi cham vao 1 nut cu the
        val inspector = buildInspectorCard().apply { visibility = View.GONE }
        overlay.addView(inspector, makeInspectorParams(atTop = false))
        inspectorCard = inspector

        canvasLayer.setOnClickListener {
            selectedBtnId = null
            syncSelectionUi()
        }

        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        editorOverlay = overlay

        selectedBtnId = null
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
        inspectorCard = null
        selectedBtnId = null
        rebuildPlayViews()
        val cb = onEditorDoneCallback
        onEditorDoneCallback = null
        cb?.invoke()
    }

    private fun buildTopThreeBar(): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = lightCardBg("#F8FAFC", 24f, "#CBD5E1")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            elevation = dp(6).toFloat()
            isClickable = true

            // Nut Done (dau tich)
            addView(roundIconBtn("✓", "#0284C7", "#FFFFFF", "#0284C7") {
                finishEditor()
            })

            // Nut Them (dau cong)
            addView(roundIconBtn("+", "#E0F2FE", "#0369A1", "#7DD3FC") {
                showKeyPickerDialog(existing = null)
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).marginStart = dp(8)
            })

            // Nut Bo nut da luu (dau gach)
            addView(roundIconBtn("≡", "#FFFFFF", "#334155", "#CBD5E1") {
                showPresetsDialog()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).marginStart = dp(8)
            })
        }
    }

    private fun buildInspectorCard(): LinearLayout {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = lightCardBg("#FAFCFF", 16f, "#CBD5E1")
            setPadding(dp(12), dp(9), dp(12), dp(9))
            elevation = dp(8).toFloat()
            isClickable = true
        }

        val headRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }

        inspectorTitle = TextView(ctx).apply {
            text = "Nút"
            textSize = 12.5f
            setTextColor(Color.parseColor("#0F172A"))
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headRow.addView(inspectorTitle)

        headRow.addView(pillBtn("Đổi phím", "#E0F2FE", "#0369A1", "#7DD3FC") {
            val b = currentSelected() ?: return@pillBtn
            showKeyPickerDialog(existing = b)
        })

        headRow.addView(pillBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
            val b = currentSelected() ?: return@pillBtn
            buttons.removeAll { it.id == b.id }
            selectedBtnId = null
            saveButtons()
            rebuildEditViews()
            syncSelectionUi()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        })
        card.addView(headRow)

        sizeValueText = TextView(ctx).apply {
            text = "Cỡ: 52"
            textSize = 11.5f
            setTextColor(Color.parseColor("#334155"))
            setTypeface(null, Typeface.BOLD)
        }
        sizeSeek = SeekBar(ctx).apply {
            max = 64 // 32dp -> 96dp
            progress = 20
            progressTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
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
                override fun onStopTrackingTouch(s: SeekBar?) { saveButtons() }
            })
        }

        opacityValueText = TextView(ctx).apply {
            text = "Mờ: 75%"
            textSize = 11.5f
            setTextColor(Color.parseColor("#334155"))
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), 0, 0, 0)
        }
        opacitySeek = SeekBar(ctx).apply {
            max = 85 // 15% -> 100%
            progress = 60
            progressTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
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
                override fun onStopTrackingTouch(s: SeekBar?) { saveButtons() }
            })
        }

        val slidersRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(sizeValueText)
            addView(sizeSeek)
            addView(opacityValueText)
            addView(opacitySeek)
        }
        card.addView(slidersRow)

        return card
    }

    private fun makeInspectorParams(atTop: Boolean): FrameLayout.LayoutParams {
        val grav = if (atTop) {
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        } else {
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }
        return FrameLayout.LayoutParams(dp(340), ViewGroup.LayoutParams.WRAP_CONTENT, grav).apply {
            if (atTop) topMargin = dp(60) else bottomMargin = dp(10)
        }
    }

    private fun showKeyPickerDialog(existing: CustomKeyBtn?) {
        lateinit var dialog: AlertDialog

        var chosenKey = if (existing != null) {
            keyChoices.firstOrNull { it.glfwKey == existing.glfwKey } ?: keyChoices.first()
        } else {
            keyChoices.first()
        }

        val labelInput = EditText(ctx).apply {
            setText(existing?.label ?: chosenKey.shortLabel)
            hint = "Ký tự hiện trên nút (1-5 chữ)"
            textSize = 13f
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = lightCardBg("#F8FAFC", 10f, "#CBD5E1")
            setPadding(dp(10), dp(7), dp(10), dp(7))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }

        val keyButtons = mutableListOf<Pair<KeyChoice, Button>>()

        fun refreshKeyHighlight() {
            for ((kc, btn) in keyButtons) {
                val active = kc.glfwKey == chosenKey.glfwKey
                btn.background = lightCardBg(
                    if (active) "#0284C7" else "#F1F5F9",
                    8f,
                    if (active) "#0284C7" else "#CBD5E1"
                )
                btn.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#1E293B"))
            }
        }

        val gridCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val cols = 6
        var idx = 0
        while (idx < keyChoices.size) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) }
            }
            for (c in 0 until cols) {
                if (idx < keyChoices.size) {
                    val kc = keyChoices[idx++]
                    val btn = Button(ctx).apply {
                        text = kc.shortLabel
                        textSize = 11f
                        setTypeface(null, Typeface.BOLD)
                        backgroundTintList = null
                        minWidth = 0
                        minimumWidth = 0
                        setPadding(0, 0, 0, 0)
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            marginStart = dp(2)
                            marginEnd = dp(2)
                        }
                        setOnClickListener {
                            chosenKey = kc
                            labelInput.setText(kc.shortLabel)
                            refreshKeyHighlight()
                        }
                    }
                    keyButtons.add(kc to btn)
                    row.addView(btn)
                } else {
                    row.addView(View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            marginStart = dp(2)
                            marginEnd = dp(2)
                        }
                    })
                }
            }
            gridCol.addView(row)
        }
        refreshKeyHighlight()

        val shell = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = lightCardBg("#FFFFFF", 16f, "#CBD5E1")
            setPadding(dp(14), dp(12), dp(14), dp(12))

            addView(TextView(ctx).apply {
                text = if (existing == null) "Thêm nút mới" else "Đổi phím"
                textSize = 15f
                setTextColor(Color.parseColor("#0F172A"))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 0, 0, dp(8))
            })

            addView(ScrollView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(165)
                ).apply { bottomMargin = dp(8) }
                addView(gridCol)
            })

            addView(TextView(ctx).apply {
                text = "Tên hiển thị trên nút"
                textSize = 11f
                setTextColor(Color.parseColor("#475569"))
                setPadding(0, 0, 0, dp(4))
            })

            addView(labelInput.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            })

            val btnRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(pillBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(8) }
                })
                addView(pillBtn(if (existing == null) "Thêm" else "Cập nhật", "#0284C7", "#FFFFFF", "#0284C7") {
                    val finalLabel = labelInput.text.toString().trim().take(5).ifBlank { chosenKey.shortLabel }
                    if (existing == null) {
                        val offset = (buttons.size % 5) * 0.04f
                        val newBtn = CustomKeyBtn(
                            id = UUID.randomUUID().toString(),
                            label = finalLabel,
                            glfwKey = chosenKey.glfwKey,
                            xRatio = (0.5f + offset).coerceIn(0.15f, 0.85f),
                            yRatio = (0.45f + offset * 0.6f).coerceIn(0.22f, 0.75f),
                            sizeDp = 52,
                            opacity = 75
                        )
                        buttons.add(newBtn)
                        selectedBtnId = newBtn.id
                    } else {
                        existing.glfwKey = chosenKey.glfwKey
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

    private fun showPresetsDialog() {
        lateinit var dialog: AlertDialog
        val listHolder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        fun rebuildPresetRows() {
            listHolder.removeAllViews()
            val presets = loadPresets()
            if (presets.isEmpty()) {
                listHolder.addView(TextView(ctx).apply {
                    text = "Chưa có bộ nút nào được lưu."
                    textSize = 12f
                    setTextColor(Color.parseColor("#64748B"))
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(22), dp(10), dp(22))
                })
                return
            }

            for (preset in presets) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = lightCardBg("#F8FAFC", 10f, "#E2E8F0")
                    setPadding(dp(12), dp(8), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }

                val infoCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        AlertDialog.Builder(ctx)
                            .setTitle("Áp dụng bộ nút")
                            .setMessage("Thay toàn bộ nút tùy chỉnh hiện tại bằng \"${preset.name}\" (${preset.buttons.size} nút)?")
                            .setPositiveButton("Đồng ý") { _, _ ->
                                applyPreset(preset)
                                dialog.dismiss()
                                Toast.makeText(ctx, "Đã áp dụng \"${preset.name}\"", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Hủy", null)
                            .setOnDismissListener { onImmersiveRestore() }
                            .show()
                    }
                }
                infoCol.addView(TextView(ctx).apply {
                    text = preset.name
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#0F172A"))
                })
                infoCol.addView(TextView(ctx).apply {
                    text = "${preset.buttons.size} nút"
                    textSize = 11f
                    setTextColor(Color.parseColor("#64748B"))
                })
                row.addView(infoCol)

                row.addView(pillBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
                    AlertDialog.Builder(ctx)
                        .setTitle("Xóa bộ nút")
                        .setMessage("Bạn có chắc muốn xóa \"${preset.name}\" khỏi danh sách?")
                        .setPositiveButton("Xóa") { _, _ ->
                            deletePreset(preset.name)
                            rebuildPresetRows()
                            Toast.makeText(ctx, "Đã xóa \"${preset.name}\"", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Hủy", null)
                        .setOnDismissListener { onImmersiveRestore() }
                        .show()
                })

                listHolder.addView(row)
            }
        }

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = lightCardBg("#FFFFFF", 16f, "#CBD5E1")
            setPadding(dp(14), dp(12), dp(14), dp(12))

            addView(TextView(ctx).apply {
                text = "Bộ nút đã lưu"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                setPadding(0, 0, 0, dp(10))
            })

            val actionRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }

                addView(pillBtn("Lưu bộ hiện tại", "#0284C7", "#FFFFFF", "#0284C7") {
                    if (buttons.isEmpty()) {
                        Toast.makeText(ctx, "Chưa có nút nào trên màn hình để lưu.", Toast.LENGTH_SHORT).show()
                        return@pillBtn
                    }
                    showSavePresetNameDialog { rebuildPresetRows() }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1.15f).apply { marginEnd = dp(6) }
                })

                addView(pillBtn("Tạo mới", "#F1F5F9", "#334155", "#CBD5E1") {
                    clearAllCustomButtons()
                    dialog.dismiss()
                    Toast.makeText(ctx, "Đã dọn sạch các nút tùy chỉnh hiện tại.", Toast.LENGTH_SHORT).show()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 0.85f)
                })
            }
            addView(actionRow)

            addView(ScrollView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(165)
                )
                addView(listHolder)
            })

            addView(pillBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(36)
                ).apply { topMargin = dp(8) }
            })
        }

        rebuildPresetRows()

        dialog = AlertDialog.Builder(ctx).setView(container).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { onImmersiveRestore() }
            show()
        }
    }

    private fun showSavePresetNameDialog(onSaved: () -> Unit) {
        val input = EditText(ctx).apply {
            hint = "Tên bộ nút"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        AlertDialog.Builder(ctx)
            .setTitle("Lưu bộ nút hiện tại")
            .setView(input)
            .setPositiveButton("Lưu") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(ctx, "Vui lòng nhập tên bộ nút.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                saveCurrentAsPreset(name)
                Toast.makeText(ctx, "Đã lưu \"$name\"", Toast.LENGTH_SHORT).show()
                onSaved()
            }
            .setNegativeButton("Hủy", null)
            .setOnDismissListener { onImmersiveRestore() }
            .show()
    }

    private fun clearAllCustomButtons() {
        buttons.clear()
        selectedBtnId = null
        saveButtons()
        rebuildEditViews()
        syncSelectionUi()
    }

    private fun applyPreset(preset: ButtonPreset) {
        buttons.clear()
        for (b in preset.buttons) {
            buttons.add(b.copy(id = UUID.randomUUID().toString()))
        }
        selectedBtnId = null
        saveButtons()
        rebuildEditViews()
        syncSelectionUi()
    }

    private fun saveCurrentAsPreset(name: String) {
        val list = loadPresets().filterNot { it.name.equals(name, ignoreCase = true) }.toMutableList()
        list.add(0, ButtonPreset(name, buttons.map { it.copy() }))
        writePresets(list)
    }

    private fun deletePreset(name: String) {
        writePresets(loadPresets().filterNot { it.name == name })
    }

    private fun loadPresets(): List<ButtonPreset> {
        val raw = prefs.getString("saved_presets", null) ?: return emptyList()
        val out = mutableListOf<ButtonPreset>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val name = obj.optString("name", "").trim()
                if (name.isEmpty()) continue
                val items = decodeButtonArray(obj.optJSONArray("buttons") ?: JSONArray())
                out.add(ButtonPreset(name, items))
            }
        } catch (_: Exception) {}
        return out
    }

    private fun writePresets(list: List<ButtonPreset>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(JSONObject().apply {
                put("name", p.name)
                put("buttons", encodeButtonArray(p.buttons))
            })
        }
        prefs.edit().putString("saved_presets", arr.toString()).apply()
    }

    private fun currentSelected(): CustomKeyBtn? = buttons.firstOrNull { it.id == selectedBtnId }

    private fun syncSelectionUi() {
        val sel = currentSelected()
        val card = inspectorCard
        if (sel == null) {
            card?.visibility = View.GONE
        } else {
            val keyName = keyChoices.firstOrNull { it.glfwKey == sel.glfwKey }?.shortLabel ?: "#${sel.glfwKey}"
            inspectorTitle?.text = "Nút: ${sel.label} ($keyName)"
            updatingSliders = true
            sizeSeek?.progress = (sel.sizeDp - 32).coerceIn(0, 64)
            sizeValueText?.text = "Cỡ: ${sel.sizeDp}"
            opacitySeek?.progress = (sel.opacity - 15).coerceIn(0, 85)
            opacityValueText?.text = "Mờ: ${sel.opacity}%"
            updatingSliders = false
            if (card != null) {
                card.layoutParams = makeInspectorParams(atTop = sel.yRatio > 0.68f)
                card.visibility = View.VISIBLE
            }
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
        prefs.edit().putString("buttons_json", encodeButtonArray(buttons).toString()).apply()
    }

    private fun loadButtons() {
        buttons.clear()
        val raw = prefs.getString("buttons_json", null) ?: return
        try {
            buttons.addAll(decodeButtonArray(JSONArray(raw)))
        } catch (_: Exception) {}
    }

    private fun encodeButtonArray(list: List<CustomKeyBtn>): JSONArray {
        val arr = JSONArray()
        for (b in list) {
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
        return arr
    }

    private fun decodeButtonArray(arr: JSONArray): List<CustomKeyBtn> {
        val out = mutableListOf<CustomKeyBtn>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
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
        return out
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

        private fun dispatchButtonState(down: Boolean) {
            val customHandler = onKeyEvent
            if (customHandler != null) {
                customHandler(btn.glfwKey, down)
                return
            }
            when (btn.glfwKey) {
                -101 -> GameBridge.nativeSendMouseButton(0, down)
                -102 -> GameBridge.nativeSendMouseButton(1, down)
                -103 -> GameBridge.nativeSendMouseButton(2, down)
                else -> GameBridge.nativeSendKey(btn.glfwKey, 0, down)
            }
        }

        fun releaseKey() {
            if (pressedDown) {
                pressedDown = false
                dispatchButtonState(false)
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

            fillPaint.color = Color.parseColor(if (pressedDown) "#CC0284C7" else "#A60F172A")
            strokePaint.color = Color.parseColor(if (pressedDown) "#FF7DD3FC" else "#CCFFFFFF")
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
                        dispatchButtonState(true)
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

            fillPaint.color = Color.parseColor(if (selected) "#CC0284C7" else "#A60F172A")
            strokePaint.color = Color.parseColor(if (selected) "#FF7DD3FC" else "#CCFFFFFF")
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
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveButtons()
                    syncSelectionUi()
                    return true
                }
            }
            return false
        }
    }

    private fun roundIconBtn(
        symbol: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ) = Button(ctx).apply {
        text = symbol
        textSize = 16f
        setTextColor(Color.parseColor(fgHex))
        setTypeface(null, Typeface.BOLD)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(bgHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(0, 0, 0, 0)
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        setOnClickListener { onClick() }
    }

    private fun pillBtn(
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ) = Button(ctx).apply {
        text = label
        textSize = 11.5f
        setTextColor(Color.parseColor(fgHex))
        setTypeface(null, Typeface.BOLD)
        background = lightCardBg(bgHex, 10f, strokeHex)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(10), 0, dp(10), 0)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32))
        setOnClickListener { onClick() }
    }

    private fun lightCardBg(fillHex: String, radiusDp: Float, strokeHex: String) = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        cornerRadius = radiusDp * ctx.resources.displayMetrics.density
        setStroke(dp(1).coerceAtLeast(1), Color.parseColor(strokeHex))
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private fun buildKeyChoices(): List<KeyChoice> = buildList {
        for (ch in 'A'..'Z') add(KeyChoice(ch.toString(), ch.code))
        for (d in '1'..'9') add(KeyChoice(d.toString(), d.code))
        add(KeyChoice("0", 48))
        add(KeyChoice("↑", 265))
        add(KeyChoice("↓", 264))
        add(KeyChoice("←", 263))
        add(KeyChoice("→", 262))
        add(KeyChoice("TAB", 258))
        add(KeyChoice("SHIFT", 340))
        add(KeyChoice("CTRL", 341))
        add(KeyChoice("ALT", 342))
        add(KeyChoice("WIN", 343))
        add(KeyChoice("SPC", 32))
        add(KeyChoice("ENT", 257))
        add(KeyChoice("ESC", 256))
        add(KeyChoice("BKSP", 259))
        for (f in 1..12) add(KeyChoice("F$f", 289 + f))
        add(KeyChoice("LMB", -101))
        add(KeyChoice("RMB", -102))
        add(KeyChoice("MMB", -103))
        add(KeyChoice(";", 59))
        add(KeyChoice(",", 44))
        add(KeyChoice(".", 46))
        add(KeyChoice("/", 47))
        add(KeyChoice("-", 45))
        add(KeyChoice("=", 61))
        add(KeyChoice("[", 91))
        add(KeyChoice("]", 93))
        add(KeyChoice("`", 96))
    }
}

package com.hinalauncher

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipFile

internal object GameHubScreens {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioPool = Executors.newFixedThreadPool(3)

    private enum class SettingsTab(val label: String) {
        PROFILE("Hồ sơ & Skin"),
        SYSTEM("Hiệu năng & RAM"),
        MEDIA("Âm thanh & Nền")
    }

    private enum class ArchiveTab(val label: String) {
        WORLDS("Thế giới"),
        PACKS("Gói tài nguyên")
    }

    // =========================================================================
    // 1. PHÒNG THAY ĐỒ & CÀI ĐẶT
    // =========================================================================
    fun showSettingsHub(
        ctx: Context,
        filesDir: File,
        initialPlayerName: String,
        initialRamProgress: Int,
        initialBgmVolume: Int,
        isBgmMuted: Boolean,
        hasBgmTracks: Boolean,
        onPreviewVolume: (Int) -> Unit,
        onToggleMute: () -> Boolean,
        onPickSkin: () -> Unit,
        onResetSkin: () -> Unit,
        onPickBg: () -> Unit,
        onResetBg: () -> Unit,
        onSave: (playerName: String, ramProgress: Int, bgmVolume: Int) -> Unit,
        onDismissed: () -> Unit
    ) {
        val dialog = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        var saved = false
        var tempRamProgress = initialRamProgress.coerceIn(0, 7)
        var tempVol = initialBgmVolume.coerceIn(0, 100)
        var mutedState = isBgmMuted
        var currentTab = SettingsTab.PROFILE

        val tabButtons = LinkedHashMap<SettingsTab, TextView>()
        val tabPanels = LinkedHashMap<SettingsTab, View>()

        val charStage = FrameLayout(ctx)
        fun rebuild3DSkin() {
            charStage.removeAllViews()
            val v = MinecraftSkin3DView(ctx, SkinAndWorldManager.skinFile(filesDir))
            charStage.addView(v, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        rebuild3DSkin()

        val namePlateTitle = TextView(ctx).apply {
            text = initialPlayerName
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#1E3A5F"))
            setTypeface(null, Typeface.BOLD)
        }
        val namePlateMeta = TextView(ctx).apply {
            text = "OFFLINE • ${(tempRamProgress + 1) * 512} MB RAM"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#0284C7"))
            setTypeface(null, Typeface.BOLD)
        }
        val namePlate = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = cardBg(ctx, "#FAFFFFFF", 12f, "#93C5FD", 1.3f)
            setPadding(px(ctx, 10), px(ctx, 6), px(ctx, 10), px(ctx, 6))
            addView(namePlateTitle)
            addView(namePlateMeta)
        }

        val nameInput = EditText(ctx).apply {
            setText(initialPlayerName)
            hint = "Nhập tên nhân vật..."
            textSize = 13.5f
            setTextColor(Color.parseColor("#1E293B"))
            setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg(ctx, "#FFFFFFFF", 10f, "#93C5FD", 1.3f)
            setPadding(px(ctx, 12), px(ctx, 8), px(ctx, 12), px(ctx, 8))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    namePlateTitle.text = s?.toString()?.trim().takeIf { !it.isNullOrBlank() } ?: "Steve"
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }

        val skinStatusBadge = TextView(ctx).apply {
            val hasCustom = SkinAndWorldManager.hasCustomSkin(filesDir)
            text = if (hasCustom) "★ Đang dùng Skin tùy chỉnh (.PNG)" else "○ Đang dùng Skin Steve mặc định"
            textSize = 11.5f
            setTextColor(Color.parseColor(if (hasCustom) "#0369A1" else "#475569"))
            setTypeface(null, Typeface.BOLD)
            background = cardBg(ctx, if (hasCustom) "#E0F2FE" else "#F1F5F9", 9f, if (hasCustom) "#7DD3FC" else "#CBD5E1", 1.1f)
            setPadding(px(ctx, 10), px(ctx, 7), px(ctx, 10), px(ctx, 7))
        }

        val profilePanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(sectionCard(ctx, "THẺ NHÂN VẬT OFFLINE", "#0284C7") {
                addView(labelTv(ctx, "Tên hiển thị trong thế giới & mạng LAN:", 11f, "#475569"))
                addView(nameInput.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = px(ctx, 5) }
                })
            })
            addView(sectionCard(ctx, "TRANG PHỤC (SKIN 3D)", "#6D28D9") {
                addView(skinStatusBadge.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 9) }
                })
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(gameBtn(ctx, "CHỌN SKIN (.PNG)", "#5CD2FA", "#0F2942", "#0284C7") {
                        saved = true
                        onSave(nameInput.text.toString().trim().ifBlank { "Steve" }, tempRamProgress, tempVol)
                        dialog.dismiss()
                        onPickSkin()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 1.2f).apply { marginEnd = px(ctx, 7) }
                    })
                    addView(gameBtn(ctx, "SKIN MẶC ĐỊNH", "#F1F5F9", "#334155", "#94A3B8") {
                        onResetSkin()
                        rebuild3DSkin()
                        skinStatusBadge.text = "○ Đang dùng Skin Steve mặc định"
                        skinStatusBadge.setTextColor(Color.parseColor("#475569"))
                        skinStatusBadge.background = cardBg(ctx, "#F1F5F9", 9f, "#CBD5E1", 1.1f)
                        Toast.makeText(ctx, "Đã khôi phục skin Steve mặc định", Toast.LENGTH_SHORT).show()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 0.9f)
                    })
                }
                addView(row)
                addView(labelTv(ctx, "Hỗ trợ ảnh skin Minecraft chuẩn 64x64, 64x32 hoặc HD. Xoay nhân vật bên cạnh để xem trước.", 10.5f, "#64748B")
                    .apply { setPadding(0, px(ctx, 7), 0, 0) })
            })
        }

        val ramValueTv = labelTv(ctx, "${(tempRamProgress + 1) * 512} MB", 18f, "#0F2942", true)
        val ramAdviceTv = labelTv(ctx, "", 11f, "#0369A1", true)
        val ramChipViews = LinkedHashMap<Int, TextView>()

        fun updateRamIndicators(p: Int) {
            val mb = (p + 1) * 512
            ramValueTv.text = "$mb MB"
            namePlateMeta.text = "OFFLINE • $mb MB RAM"
            ramAdviceTv.text = when {
                mb <= 1024 -> "● Phù hợp cho 1.8.8 / 1.12.2 thuần (ít mod)"
                mb <= 2048 -> "★ Tối ưu nhất cho Fabric 1.20.1 (YSM / Sodium) & Forge vừa"
                mb <= 2560 -> "★ Khuyên dùng cho Pixelmon 1.12.2 & Modpack nặng"
                else -> "⚠ Tránh kéo quá cao khi chơi Yes Steve Model để chừa RAM nền"
            }
            val adviceColor = when {
                mb <= 1024 -> "#475569"
                mb <= 2560 -> "#15803D"
                else -> "#B45309"
            }
            ramAdviceTv.setTextColor(Color.parseColor(adviceColor))

            for ((progIdx, chip) in ramChipViews) {
                val active = progIdx == p
                chip.background = cardBg(
                    ctx,
                    if (active) "#2B3E5C" else "#F8FAFC",
                    8f,
                    if (active) "#38BDF8" else "#CBD5E1",
                    if (active) 1.5f else 1f
                )
                chip.setTextColor(Color.parseColor(if (active) "#FDE047" else "#334155"))
            }
        }

        val ramSeek = SeekBar(ctx).apply {
            max = 7
            progress = tempRamProgress
            progressTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#CBD5E1"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    tempRamProgress = p
                    updateRamIndicators(p)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        val ramPresetsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = px(ctx, 8); bottomMargin = px(ctx, 8) }
        }
        val presets = listOf(1 to "1024M", 2 to "1536M", 3 to "2048M", 4 to "2560M", 5 to "3072M")
        for ((i, pair) in presets.withIndex()) {
            val (progIdx, textLabel) = pair
            val chip = TextView(ctx).apply {
                text = textLabel
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setPadding(0, px(ctx, 6), 0, px(ctx, 6))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i < presets.lastIndex) marginEnd = px(ctx, 5)
                }
                ModManagerUi.attachPressAnim(this)
                setOnClickListener {
                    tempRamProgress = progIdx
                    ramSeek.progress = progIdx
                    updateRamIndicators(progIdx)
                }
            }
            ramChipViews[progIdx] = chip
            ramPresetsRow.addView(chip)
        }
        updateRamIndicators(tempRamProgress)

        val systemPanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(sectionCard(ctx, "CẤP PHÁT BỘ NHỚ JAVA (RAM)", "#0284C7") {
                val headRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(labelTv(ctx, "Dung lượng hiện chọn:", 11.5f, "#475569").apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(ramValueTv)
                }
                addView(headRow)
                addView(ramSeek.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = px(ctx, 6) }
                })
                addView(ramPresetsRow)
                addView(ramAdviceTv)
            })
            addView(sectionCard(ctx, "MẸO CHƠI MƯỢT FABRIC 1.20.1 & FORGE 1.12.2", "#15803D") {
                addView(labelTv(
                    ctx,
                    "• Với Fabric 1.20.1: nên cài thêm Sodium + Lithium + FerriteCore trong Mod Shop để tăng FPS gấp 2–3 lần.\n• Khi chơi Yes Steve Model (YSM) 1.20.1: đặt RAM khoảng 1536–2048 MB là ổn định nhất.\n• Trong Video Settings: hạ Mipmap Levels về OFF để giảm khựng trên Android.",
                    11f,
                    "#334155"
                ))
            })
        }

        val volValueTv = labelTv(ctx, "$tempVol%", 15f, "#0F2942", true)
        val volSeek = SeekBar(ctx).apply {
            max = 100
            progress = tempVol
            progressTintList = ColorStateList.valueOf(Color.parseColor("#0284C7"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#38BDF8"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#CBD5E1"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    tempVol = p
                    volValueTv.text = "$p%"
                    onPreviewVolume(p)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        lateinit var muteToggleBtn: Button
        fun styleMuteBtn() {
            val active = hasBgmTracks && !mutedState
            muteToggleBtn.text = when {
                !hasBgmTracks -> "CHƯA CÓ NHẠC"
                active -> "♪ ĐANG PHÁT NHẠC"
                else -> "❚❚ ĐANG TẮT NHẠC"
            }
            muteToggleBtn.setTextColor(Color.parseColor(if (active) "#166534" else "#475569"))
            muteToggleBtn.background = cardBg(
                ctx,
                if (active) "#DCFCE7" else "#F1F5F9",
                9f,
                if (active) "#4ADE80" else "#CBD5E1",
                1.2f
            )
        }
        muteToggleBtn = gameBtn(ctx, "", "#DCFCE7", "#166534", "#4ADE80") {
            if (!hasBgmTracks) {
                Toast.makeText(ctx, "Chưa có file nhạc trong assets/music/", Toast.LENGTH_SHORT).show()
                return@gameBtn
            }
            mutedState = onToggleMute()
            styleMuteBtn()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 34))
                .apply { topMargin = px(ctx, 8) }
        }
        styleMuteBtn()

        val bgStatusTv = labelTv(ctx, "", 11f, "#0369A1", true)
        fun refreshBgStatusText() {
            val vid = File(filesDir, "lobby_bg.vid")
            val img = File(filesDir, "lobby_bg.img")
            bgStatusTv.text = when {
                vid.exists() && vid.length() > 0L -> "★ Nền hiện tại: Video động (.MP4)"
                img.exists() && img.length() > 0L -> "★ Nền hiện tại: Hình ảnh tùy chỉnh"
                else -> "○ Nền hiện tại: Giao diện mặc định"
            }
        }
        refreshBgStatusText()

        val mediaPanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(sectionCard(ctx, "NHẠC NỀN SẢNH (BGM)", "#0284C7") {
                val topRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(labelTv(ctx, "Âm lượng phát ở sảnh:", 11.5f, "#475569").apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(volValueTv)
                }
                addView(topRow)
                addView(volSeek.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = px(ctx, 5) }
                })
                addView(muteToggleBtn)
            })
            addView(sectionCard(ctx, "HÌNH NỀN & VIDEO SẢNH", "#0F766E") {
                addView(bgStatusTv.apply { setPadding(0, 0, 0, px(ctx, 8)) })
                val bgBtns = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(gameBtn(ctx, "ĐỔI NỀN (ẢNH/VIDEO)", "#5CD2FA", "#0F2942", "#0284C7") {
                        saved = true
                        onSave(nameInput.text.toString().trim().ifBlank { "Steve" }, tempRamProgress, tempVol)
                        dialog.dismiss()
                        onPickBg()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 1.3f).apply { marginEnd = px(ctx, 7) }
                    })
                    addView(gameBtn(ctx, "NỀN MẶC ĐỊNH", "#F1F5F9", "#334155", "#94A3B8") {
                        onResetBg()
                        refreshBgStatusText()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 0.9f)
                    })
                }
                addView(bgBtns)
            })
        }

        tabPanels[SettingsTab.PROFILE] = profilePanel
        tabPanels[SettingsTab.SYSTEM] = systemPanel
        tabPanels[SettingsTab.MEDIA] = mediaPanel

        fun selectTab(tab: SettingsTab) {
            currentTab = tab
            for ((t, btn) in tabButtons) {
                val active = t == tab
                btn.background = cardBg(
                    ctx,
                    if (active) "#2B3E5C" else "#F5FFFFFF",
                    8f,
                    if (active) "#38BDF8" else "#CBD5E1",
                    if (active) 1.5f else 1f
                )
                btn.setTextColor(Color.parseColor(if (active) "#FDE047" else "#2B3E5C"))
            }
            for ((t, panel) in tabPanels) {
                if (t == tab) {
                    panel.visibility = View.VISIBLE
                    panel.alpha = 0f
                    panel.translationY = px(ctx, 14).toFloat()
                    panel.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(200L)
                        .setInterpolator(DecelerateInterpolator(2f))
                        .start()
                } else {
                    panel.visibility = View.GONE
                }
            }
        }

        val root = makeHubRoot(ctx)
        root.addView(makeHubHeader(ctx, "PHÒNG CÀI ĐẶT & SKIN", "HinaLauncher 3.0 • Java 8 / 17") { dialog.dismiss() })

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val leftCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.19f)
                .apply { marginEnd = px(ctx, 8) }
        }
        for (tab in SettingsTab.values()) {
            val tv = TextView(ctx).apply {
                text = tab.label
                textSize = 11.5f
                gravity = Gravity.CENTER_VERTICAL
                setTypeface(null, Typeface.BOLD)
                setPadding(px(ctx, 10), px(ctx, 10), px(ctx, 8), px(ctx, 10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 7) }
                ModManagerUi.attachPressAnim(this)
                setOnClickListener { selectTab(tab) }
            }
            tabButtons[tab] = tv
            leftCol.addView(tv)
        }
        leftCol.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })
        leftCol.addView(labelTv(ctx, "Kéo nhân vật ở giữa để xoay 360°", 9.5f, "#475569").apply {
            gravity = Gravity.CENTER
            background = cardBg(ctx, "#CCFFFFFF", 8f, "#CBD5E1", 1f)
            setPadding(px(ctx, 6), px(ctx, 5), px(ctx, 6), px(ctx, 5))
        })
        body.addView(leftCol)

        val centerCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.27f)
                .apply { marginEnd = px(ctx, 8) }
            addView(charStage.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            })
            addView(namePlate.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(ctx, 2) }
            })
        }
        body.addView(centerCol)

        val panelStack = FrameLayout(ctx).apply {
            addView(profilePanel)
            addView(systemPanel)
            addView(mediaPanel)
        }
        val rightCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx, "#A6CBD5E1", 12f, "#B3FFFFFF", 1.5f)
            setPadding(px(ctx, 9), px(ctx, 9), px(ctx, 9), px(ctx, 8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.54f)

            addView(ScrollView(ctx).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                addView(panelStack)
            })

            val footerRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(ctx, 8) }
                addView(gameBtn(ctx, "HỦY", "#F8FAFC", "#334155", "#94A3B8") {
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 0.8f).apply { marginEnd = px(ctx, 7) }
                })
                addView(gameBtn(ctx, "✓ LƯU & ÁP DỤNG", "#2B3E5C", "#FDE047", "#38BDF8") {
                    saved = true
                    val finalName = nameInput.text.toString().trim().ifBlank { "Steve" }
                    onSave(finalName, tempRamProgress, tempVol)
                    Toast.makeText(ctx, "Đã lưu cài đặt!", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 1.4f)
                })
            }
            addView(footerRow)
        }
        body.addView(rightCol)

        root.addView(body)

        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        }
        dialog.setOnDismissListener {
            if (!saved) onPreviewVolume(initialBgmVolume)
            onDismissed()
        }
        dialog.show()

        ModManagerUi.animatePanelSlideUp(ctx, root, 44, 270L)
        selectTab(currentTab)
    }

    // =========================================================================
    // 2. BẢN ĐỒ THẾ GIỚI & KHO TÀI NGUYÊN (Có nút chuyển 1.12.2 <-> 1.20.1)
    // =========================================================================
    fun showWorldsAndPacksHub(
        ctx: Context,
        filesDir: File,
        initialModern: Boolean = false,
        onPickPack: () -> Unit,
        onPickPackForProfile: ((isModern: Boolean) -> Unit)? = null,
        onImportWorld: () -> Unit,
        onImportWorldForProfile: ((isModern: Boolean) -> Unit)? = null,
        onExportWorld: (File) -> Unit,
        onChanged: () -> Unit,
        onDismissed: () -> Unit = {}
    ) {
        val dialog = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        var modernMode = initialModern
        var currentTab = ArchiveTab.WORLDS
        val tabButtons = LinkedHashMap<ArchiveTab, TextView>()
        val gridContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val gridScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(gridContainer)
        }

        val topBadge = TextView(ctx).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#1E3A5F"))
            setTypeface(null, Typeface.BOLD)
            background = cardBg(ctx, "#FFFFFFFF", 10f, "#93C5FD", 1.2f)
            setPadding(px(ctx, 9), px(ctx, 4), px(ctx, 9), px(ctx, 4))
        }
        val storageInfoTv = labelTv(ctx, "Đang tính dung lượng...", 10f, "#334155")
        val footerText = labelTv(ctx, "", 11f, "#355070", true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

        fun refreshStats() {
            val modeSnap = modernMode
            val worlds = ModManagerUi.savesDir(filesDir, modeSnap).listFiles()?.filter { it.isDirectory } ?: emptyList()
            val packs = ModManagerUi.packsDir(filesDir, modeSnap).listFiles()?.toList() ?: emptyList()
            tabButtons[ArchiveTab.WORLDS]?.text = "Thế giới (${worlds.size})"
            tabButtons[ArchiveTab.PACKS]?.text = "Gói tài nguyên (${packs.size})"
            topBadge.text = "${worlds.size} Thế giới  •  ${packs.size} Gói"

            ioPool.execute {
                val wBytes = calcDirSize(ModManagerUi.savesDir(filesDir, modeSnap))
                val pBytes = calcDirSize(ModManagerUi.packsDir(filesDir, modeSnap))
                mainHandler.post {
                    if (dialog.isShowing && modernMode == modeSnap) {
                        storageInfoTv.text = "Bản đồ: ${formatSize(wBytes)}\nTài nguyên: ${formatSize(pBytes)}"
                    }
                }
            }
        }

        fun appendRows(cards: List<View>, cols: Int) {
            var idx = 0
            var rowNum = 0
            while (idx < cards.size) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    isBaselineAligned = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 8) }
                }
                for (c in 0 until cols) {
                    if (idx < cards.size) {
                        val card = cards[idx]
                        card.layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        ).apply { if (c < cols - 1) marginEnd = px(ctx, 8) }
                        row.addView(card)
                        idx++
                    } else {
                        row.addView(View(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                                if (c < cols - 1) marginEnd = px(ctx, 8)
                            }
                        })
                    }
                }
                row.alpha = 0f
                row.translationY = px(ctx, 16).toFloat()
                row.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay((rowNum * 45L).coerceAtMost(200L))
                    .setDuration(210L)
                    .setInterpolator(DecelerateInterpolator(2f))
                    .start()
                gridContainer.addView(row)
                rowNum++
            }
        }

        fun renderWorlds() {
            gridContainer.removeAllViews()
            refreshStats()
            val profTag = if (modernMode) "1.20.1 Fabric" else "1.12.2 / Cũ"
            val worlds = ModManagerUi.savesDir(filesDir, modernMode).listFiles()
                ?.filter { it.isDirectory }
                ?.sortedByDescending {
                    val lvl = File(it, "level.dat")
                    if (lvl.exists()) lvl.lastModified() else it.lastModified()
                }
                ?: emptyList()

            footerText.text = "Kho $profTag: ${worlds.size} thế giới • Nên sao lưu định kỳ ra .ZIP"

            if (worlds.isEmpty()) {
                gridContainer.addView(TextView(ctx).apply {
                    text = "Chưa có thế giới nào trong kho $profTag!\n\nHãy vào Minecraft tạo thế giới mới, hoặc bấm \"+ NHẬP MAP\" ở cột trái để nạp bản đồ (.zip)."
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#334155"))
                    background = cardBg(ctx, "#EBFFFFFF", 12f, "#CBD5E1", 1.2f)
                    setPadding(px(ctx, 18), px(ctx, 32), px(ctx, 18), px(ctx, 32))
                })
                return
            }

            val cards = mutableListOf<View>()
            for (w in worlds) {
                val lvl = File(w, "level.dat")
                val lastMod = if (lvl.exists()) lvl.lastModified() else w.lastModified()
                val dateStr = if (lastMod > 0L) dateFmt.format(Date(lastMod)) else "Chưa rõ"

                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg(ctx, "#FAFFFFFF", 12f, "#93C5FD", 1.5f)
                    setPadding(px(ctx, 8), px(ctx, 8), px(ctx, 8), px(ctx, 7))
                }

                val topPart = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 8) }
                }

                val thumb = ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = cardBg(ctx, "#E2E8F0", 8f, "#94A3B8", 1f)
                    setPadding(px(ctx, 2), px(ctx, 2), px(ctx, 2), px(ctx, 2))
                    setImageBitmap(createWorldFallbackIcon())
                    layoutParams = LinearLayout.LayoutParams(px(ctx, 56), px(ctx, 56))
                        .apply { marginEnd = px(ctx, 9) }
                }
                val sizeLabel = labelTv(ctx, "Đang tính...", 10f, "#0284C7", true)

                ioPool.execute {
                    val iconBmp = loadWorldIcon(w)
                    val bytes = calcDirSize(w)
                    mainHandler.post {
                        if (dialog.isShowing) {
                            if (iconBmp != null) thumb.setImageBitmap(iconBmp)
                            sizeLabel.text = "Dung lượng: ${formatSize(bytes)}"
                        }
                    }
                }

                val metaCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(labelTv(ctx, w.name, 13f, "#1E293B", true).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(sizeLabel.apply { setPadding(0, px(ctx, 2), 0, px(ctx, 2)) })
                    addView(labelTv(ctx, "Lần cuối: $dateStr", 9.5f, "#64748B").apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                topPart.addView(thumb)
                topPart.addView(metaCol)
                card.addView(topPart)

                val btnRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(gameBtn(ctx, "SAO LƯU .ZIP", "#5CD2FA", "#0F2942", "#0284C7") {
                        dialog.dismiss()
                        onExportWorld(w)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, px(ctx, 30), 1.4f).apply { marginEnd = px(ctx, 6) }
                    })
                    addView(gameBtn(ctx, "XÓA", "#FEE2E2", "#B91C1C", "#FCA5A5") {
                        AlertDialog.Builder(ctx)
                            .setTitle("Xóa thế giới \"${w.name}\"?")
                            .setMessage("Thế giới sẽ bị xóa vĩnh viễn. Bạn nên bấm SAO LƯU .ZIP trước nếu muốn giữ lại.")
                            .setPositiveButton("XÓA") { _, _ ->
                                w.deleteRecursively()
                                renderWorlds()
                                onChanged()
                            }
                            .setNegativeButton("HỦY", null)
                            .show()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, px(ctx, 30), 0.7f)
                    })
                }
                card.addView(btnRow)
                cards.add(card)
            }

            appendRows(cards, 2)
            gridScroll.post { gridScroll.scrollTo(0, 0) }
        }

        fun renderPacks() {
            gridContainer.removeAllViews()
            refreshStats()
            val profTag = if (modernMode) "1.20.1 Fabric" else "1.12.2 / Cũ"
            val packs = ModManagerUi.packsDir(filesDir, modernMode).listFiles()
                ?.sortedWith(compareByDescending<File> { it.name == SkinAndWorldManager.SKIN_PACK_NAME }.thenBy { it.name.lowercase(Locale.US) })
                ?: emptyList()

            footerText.text = "Kho Tài nguyên ($profTag): ${packs.size} gói"

            if (packs.isEmpty()) {
                gridContainer.addView(TextView(ctx).apply {
                    text = "Chưa có Resource Pack (.zip) nào trong kho $profTag.\n\nBấm \"+ GÓI TEXTURE\" ở cột trái để thêm từ điện thoại."
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#334155"))
                    background = cardBg(ctx, "#EBFFFFFF", 12f, "#CBD5E1", 1.2f)
                    setPadding(px(ctx, 18), px(ctx, 32), px(ctx, 18), px(ctx, 32))
                })
                return
            }

            val cards = mutableListOf<View>()
            for (p in packs) {
                val isSkinPack = p.name.equals(SkinAndWorldManager.SKIN_PACK_NAME, ignoreCase = true)
                val displayName = if (isSkinPack) "Skin Offline của bạn" else p.name.removeSuffix(".zip")
                val sizeStr = formatSize(if (p.isDirectory) calcDirSize(p) else p.length())

                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg(
                        ctx,
                        "#FAFFFFFF",
                        11f,
                        if (isSkinPack) "#A78BFA" else "#CBD5E1",
                        if (isSkinPack) 1.7f else 1.2f
                    )
                    setPadding(px(ctx, 6), px(ctx, 6), px(ctx, 6), px(ctx, 6))
                }

                card.addView(TextView(ctx).apply {
                    text = if (isSkinPack) "★ SKIN HỆ THỐNG" else "◆ TEXTURE PACK"
                    textSize = 8.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor(if (isSkinPack) "#6D28D9" else "#0369A1"))
                    setTypeface(null, Typeface.BOLD)
                    background = cardBg(ctx, if (isSkinPack) "#EDE9FE" else "#EFF6FF", 6f, if (isSkinPack) "#C4B5FD" else "#DBEAFE", 0.8f)
                    setPadding(px(ctx, 4), px(ctx, 2), px(ctx, 4), px(ctx, 2))
                })

                val iconView = ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = cardBg(ctx, "#F1F5F9", 8f, "#E2E8F0", 1f)
                    setPadding(px(ctx, 2), px(ctx, 2), px(ctx, 2), px(ctx, 2))
                    val initBmp = if (isSkinPack) {
                        SkinAndWorldManager.loadLobbyHeadBitmap(filesDir, 96) ?: createPackFallbackIcon(displayName, true)
                    } else {
                        createPackFallbackIcon(displayName, false)
                    }
                    setImageBitmap(initBmp)
                    layoutParams = LinearLayout.LayoutParams(px(ctx, 50), px(ctx, 50)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = px(ctx, 6)
                        bottomMargin = px(ctx, 4)
                    }
                }
                if (!isSkinPack) {
                    ioPool.execute {
                        val bmp = loadPackIcon(p)
                        if (bmp != null) {
                            mainHandler.post { if (dialog.isShowing) iconView.setImageBitmap(bmp) }
                        }
                    }
                }
                card.addView(iconView)

                card.addView(TextView(ctx).apply {
                    text = displayName
                    textSize = 10.5f
                    gravity = Gravity.CENTER
                    maxLines = 2
                    minLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(Color.parseColor("#1E293B"))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(px(ctx, 2), 0, px(ctx, 2), px(ctx, 4))
                })

                val bottomStrip = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(ctx).apply {
                        text = sizeStr
                        textSize = 9f
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        setTypeface(null, Typeface.BOLD)
                        background = topRoundedBg(ctx, if (isSkinPack) "#5B21B6" else "#2B3E5C", 6f)
                        setPadding(0, px(ctx, 2), 0, px(ctx, 2))
                    })
                    addView(TextView(ctx).apply {
                        text = if (isSkinPack) "Đang tự áp dụng" else "Gỡ bỏ"
                        textSize = 10f
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor(if (isSkinPack) "#5B21B6" else "#B91C1C"))
                        setTypeface(null, Typeface.BOLD)
                        background = bottomRoundedBg(ctx, if (isSkinPack) "#EDE9FE" else "#FEE2E2", 6f)
                        setPadding(0, px(ctx, 4), 0, px(ctx, 4))
                    })
                    ModManagerUi.attachPressAnim(this)
                    setOnClickListener {
                        if (isSkinPack) {
                            Toast.makeText(ctx, "Đổi hoặc tắt Skin này trong mục Cài đặt & Skin nhé!", Toast.LENGTH_SHORT).show()
                        } else {
                            AlertDialog.Builder(ctx)
                                .setTitle("Xóa gói \"${p.name}\"?")
                                .setPositiveButton("XÓA") { _, _ ->
                                    p.deleteRecursively()
                                    renderPacks()
                                    onChanged()
                                }
                                .setNegativeButton("HỦY", null)
                                .show()
                        }
                    }
                }
                card.addView(bottomStrip)
                cards.add(card)
            }

            appendRows(cards, 3)
            gridScroll.post { gridScroll.scrollTo(0, 0) }
        }

        fun selectTab(tab: ArchiveTab) {
            currentTab = tab
            for ((t, btn) in tabButtons) {
                val active = t == tab
                btn.background = cardBg(
                    ctx,
                    if (active) "#2B3E5C" else "#F5FFFFFF",
                    8f,
                    if (active) "#38BDF8" else "#CBD5E1",
                    if (active) 1.5f else 1f
                )
                btn.setTextColor(Color.parseColor(if (active) "#FDE047" else "#2B3E5C"))
            }
            if (tab == ArchiveTab.WORLDS) renderWorlds() else renderPacks()
        }

        lateinit var legacyPill: TextView
        lateinit var modernPill: TextView
        fun styleProfilePills() {
            legacyPill.background = cardBg(ctx, if (!modernMode) "#2B3E5C" else "#F1F5F9", 7f, if (!modernMode) "#7DD3FC" else "#CBD5E1", 1.2f)
            legacyPill.setTextColor(Color.parseColor(if (!modernMode) "#FFFFFF" else "#475569"))
            modernPill.background = cardBg(ctx, if (modernMode) "#0284C7" else "#F1F5F9", 7f, if (modernMode) "#7DD3FC" else "#CBD5E1", 1.2f)
            modernPill.setTextColor(Color.parseColor(if (modernMode) "#FFFFFF" else "#475569"))
        }

        val root = makeHubRoot(ctx)

        val switcher = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = cardBg(ctx, "#E6FFFFFF", 9f, "#93C5FD", 1.1f)
            setPadding(px(ctx, 3), px(ctx, 3), px(ctx, 3), px(ctx, 3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = px(ctx, 8) }
        }
        legacyPill = TextView(ctx).apply {
            text = "1.12.2 / Cũ"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setPadding(px(ctx, 8), px(ctx, 4), px(ctx, 8), px(ctx, 4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = px(ctx, 3) }
            ModManagerUi.attachPressAnim(this)
            setOnClickListener {
                if (modernMode) {
                    modernMode = false
                    styleProfilePills()
                    selectTab(currentTab)
                }
            }
        }
        modernPill = TextView(ctx).apply {
            text = "1.20.1 Fabric"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setPadding(px(ctx, 8), px(ctx, 4), px(ctx, 8), px(ctx, 4))
            ModManagerUi.attachPressAnim(this)
            setOnClickListener {
                if (!modernMode) {
                    modernMode = true
                    styleProfilePills()
                    selectTab(currentTab)
                }
            }
        }
        switcher.addView(legacyPill)
        switcher.addView(modernPill)
        styleProfilePills()

        val headerBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(ctx, 8) }

            addView(makeBackCircle(ctx) { dialog.dismiss() })
            addView(TextView(ctx).apply {
                text = "BẢN ĐỒ & TÀI NGUYÊN"
                textSize = 14f
                setTextColor(Color.parseColor("#1E3A5F"))
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.04f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(switcher)
            addView(topBadge)
        }
        root.addView(headerBar)

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val leftCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.23f)
                .apply { marginEnd = px(ctx, 9) }
        }
        for (tab in ArchiveTab.values()) {
            val tv = TextView(ctx).apply {
                text = tab.label
                textSize = 11.5f
                gravity = Gravity.CENTER_VERTICAL
                setTypeface(null, Typeface.BOLD)
                setPadding(px(ctx, 10), px(ctx, 10), px(ctx, 8), px(ctx, 10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 7) }
                ModManagerUi.attachPressAnim(this)
                setOnClickListener { selectTab(tab) }
            }
            tabButtons[tab] = tv
            leftCol.addView(tv)
        }

        leftCol.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx, "#DCFFFFFF", 10f, "#CBD5E1", 1f)
            setPadding(px(ctx, 9), px(ctx, 7), px(ctx, 9), px(ctx, 7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = px(ctx, 2) }
            addView(labelTv(ctx, "DUNG LƯỢNG KHO", 9.5f, "#0284C7", true).apply {
                setPadding(0, 0, 0, px(ctx, 3))
            })
            addView(storageInfoTv)
        })

        leftCol.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })

        leftCol.addView(gameBtn(ctx, "+ NHẬP MAP (.ZIP)", "#5CD2FA", "#0F2942", "#0284C7") {
            dialog.dismiss()
            if (onImportWorldForProfile != null) onImportWorldForProfile(modernMode) else onImportWorld()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 34))
                .apply { bottomMargin = px(ctx, 6) }
        })
        leftCol.addView(gameBtn(ctx, "+ GÓI TEXTURE", "#FFFFFF", "#1E3A5F", "#60A5FA") {
            dialog.dismiss()
            if (onPickPackForProfile != null) onPickPackForProfile(modernMode) else onPickPack()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 34))
        })
        body.addView(leftCol)

        val rightCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx, "#A6CBD5E1", 12f, "#B3FFFFFF", 1.5f)
            setPadding(px(ctx, 9), px(ctx, 9), px(ctx, 9), px(ctx, 7))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.77f)

            addView(gridScroll)

            val footerBar = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg(ctx, "#E6FFFFFF", 9f, "#CBD5E1", 1f)
                setPadding(px(ctx, 10), px(ctx, 5), px(ctx, 7), px(ctx, 5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(ctx, 6) }

                addView(footerText)
                addView(gameBtn(ctx, "↻ Làm mới", "#FFFFFF", "#1E3A5F", "#94A3B8") {
                    if (currentTab == ArchiveTab.WORLDS) renderWorlds() else renderPacks()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(ctx, 26))
                        .apply { marginStart = px(ctx, 6) }
                })
            }
            addView(footerBar)
        }
        body.addView(rightCol)

        root.addView(body)

        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
        dialog.setOnDismissListener { onDismissed() }
        dialog.show()

        ModManagerUi.animatePanelSlideUp(ctx, root, 44, 270L)
        selectTab(currentTab)
    }

    // =========================================================================
    // 3. BẢNG CHỌN PHIÊN BẢN MINECRAFT (Hỗ trợ cả Java 17 Fabric 1.20.1 & Java 8)
    // =========================================================================
    fun showVersionHub(
        ctx: Context,
        filesDir: File,
        allVersions: List<McVersion>,
        currentVersionId: String,
        initialShowSnapshots: Boolean,
        onVersionSelected: (versionId: String, showSnapshots: Boolean) -> Unit,
        onDismissed: () -> Unit,
        onInstallFabric1201: (() -> Unit)? = null,
        onInstallForge1122: (() -> Unit)? = null
    ) {
        val dialog = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        var showSnaps = initialShowSnapshots
        val forgeInstalled = ForgeInstaller.isInstalled(filesDir)
        val fabricInstalled = FabricInstaller.isInstalled(filesDir)

        val gridContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val gridScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(gridContainer)
        }

        val searchBox = EditText(ctx).apply {
            hint = "Lọc nhanh (vd: 1.20.1, 1.12.2, 1.8.9)..."
            textSize = 12f
            setTextColor(Color.parseColor("#1E293B"))
            setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg(ctx, "#FFFFFFFF", 10f, "#94A3B8", 1.2f)
            setPadding(px(ctx, 10), px(ctx, 5), px(ctx, 10), px(ctx, 5))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 1f)
                .apply { marginStart = px(ctx, 10); marginEnd = px(ctx, 8) }
        }

        lateinit var snapToggleBtn: Button
        fun styleSnapBtn() {
            snapToggleBtn.text = if (showSnaps) "Snapshot: BẬT" else "Snapshot: TẮT"
            snapToggleBtn.setTextColor(Color.parseColor(if (showSnaps) "#FDE047" else "#334155"))
            snapToggleBtn.background = cardBg(
                ctx,
                if (showSnaps) "#2B3E5C" else "#FFFFFF",
                9f,
                if (showSnaps) "#38BDF8" else "#94A3B8",
                1.2f
            )
        }

        fun makeVerCard(id: String, title: String, sub: String, isFeatured: Boolean): View {
            val isSelected = id == currentVersionId
            val isForge = id == ForgeInstaller.FORGE_VERSION_ID
            val isFabric = id == FabricInstaller.FABRIC_VERSION_ID
            val isDownloaded = when {
                isForge -> forgeInstalled
                isFabric -> fabricInstalled
                else -> GamePrep.readyLibCount(filesDir, id) > 0
            }

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg(
                    ctx,
                    if (isSelected) "#E0F2FE" else "#FAFFFFFF",
                    10f,
                    when {
                        isSelected -> "#0284C7"
                        isFabric -> "#38BDF8"
                        isForge -> "#4ADE80"
                        isFeatured -> "#60A5FA"
                        else -> "#CBD5E1"
                    },
                    if (isSelected || isFabric || isForge) 1.8f else 1.1f
                )
                setPadding(px(ctx, 8), px(ctx, 7), px(ctx, 8), px(ctx, 7))
                ModManagerUi.attachPressAnim(this)
                setOnClickListener {
                    when {
                        isFabric && !fabricInstalled && onInstallFabric1201 != null -> {
                            dialog.dismiss()
                            onInstallFabric1201()
                        }
                        isForge && !forgeInstalled && onInstallForge1122 != null -> {
                            dialog.dismiss()
                            onInstallForge1122()
                        }
                        else -> {
                            onVersionSelected(id, showSnaps)
                            dialog.dismiss()
                        }
                    }
                }
            }

            val topRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(labelTv(ctx, title, 12.5f, "#0F2942", true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (isSelected) {
                    addView(TextView(ctx).apply {
                        text = "ĐANG CHỌN"
                        textSize = 8f
                        setTextColor(Color.WHITE)
                        setTypeface(null, Typeface.BOLD)
                        background = cardBg(ctx, "#0284C7", 5f, "#0284C7", 0.5f)
                        setPadding(px(ctx, 5), px(ctx, 1), px(ctx, 5), px(ctx, 1))
                    })
                }
            }
            card.addView(topRow)

            card.addView(labelTv(
                ctx,
                sub,
                9.5f,
                when {
                    isFabric -> "#0284C7"
                    isForge -> "#15803D"
                    else -> "#64748B"
                },
                isFabric || isForge
            ).apply {
                setPadding(0, px(ctx, 2), 0, px(ctx, 4))
                maxLines = 1
            })

            val statusLabel = when {
                isDownloaded -> "● Đã cài sẵn trên máy"
                isFabric -> "⬇ Chạm để cài Fabric"
                isForge -> "⬇ Chạm để cài Forge"
                else -> "○ Tải từ Mojang"
            }
            card.addView(labelTv(
                ctx,
                statusLabel,
                9.5f,
                when {
                    isDownloaded -> "#15803D"
                    isFabric || isForge -> "#0369A1"
                    else -> "#64748B"
                },
                isDownloaded || isFabric || isForge
            ))

            return card
        }

        fun rebuildGrid() {
            gridContainer.removeAllViews()
            val q = searchBox.text.toString().trim().lowercase(Locale.US)

            if (q.isEmpty()) {
                gridContainer.addView(labelTv(ctx, "★ NỔI BẬT • JAVA 17 (1.20.1 FABRIC) & JAVA 8 (1.12.2 FORGE)", 11f, "#1E3A5F", true).apply {
                    setPadding(px(ctx, 2), 0, 0, px(ctx, 6))
                })
                val featuredRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    isBaselineAligned = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 10) }
                }
                val featured = mutableListOf<View>()
                featured.add(makeVerCard(FabricInstaller.FABRIC_VERSION_ID, "Fabric 1.20.1", "Java 17 • Mod hiện đại", true))
                featured.add(makeVerCard(ForgeInstaller.FORGE_VERSION_ID, "Forge 1.12.2", "Java 8 • Pixelmon / Mod cũ", true))
                if (allVersions.any { it.id == "1.20.1" }) {
                    featured.add(makeVerCard("1.20.1", "1.20.1", "Java 17 • Gốc", true))
                }
                if (allVersions.any { it.id == "1.8.9" }) {
                    featured.add(makeVerCard("1.8.9", "1.8.9", "Java 8 • PvP mượt", true))
                }
                for ((i, card) in featured.withIndex()) {
                    card.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (i < featured.lastIndex) marginEnd = px(ctx, 7)
                    }
                    featuredRow.addView(card)
                }
                gridContainer.addView(featuredRow)
            }

            val filtered = allVersions.filter { v ->
                (showSnaps || v.type == "release") && (q.isEmpty() || v.id.lowercase(Locale.US).contains(q))
            }.take(90)

            gridContainer.addView(labelTv(
                ctx,
                if (q.isEmpty()) "DANH SÁCH PHIÊN BẢN MOJANG (${filtered.size})" else "KẾT QUẢ LỌC \"$q\" (${filtered.size})",
                11f,
                "#334155",
                true
            ).apply { setPadding(px(ctx, 2), 0, 0, px(ctx, 6)) })

            val cards = mutableListOf<View>()
            if (q.isNotEmpty() && "fabric 1.20.1".contains(q)) {
                cards.add(makeVerCard(FabricInstaller.FABRIC_VERSION_ID, "Fabric 1.20.1", "Java 17 • Mod hiện đại", true))
            }
            if (q.isNotEmpty() && "forge 1.12.2".contains(q)) {
                cards.add(makeVerCard(ForgeInstaller.FORGE_VERSION_ID, "Forge 1.12.2", "Java 8 • Mod", true))
            }
            for (v in filtered) {
                val sub = if (v.type == "release") "Bản chính thức" else "Thử nghiệm (${v.type})"
                cards.add(makeVerCard(v.id, v.id, sub, false))
            }

            val cols = 4
            var idx = 0
            while (idx < cards.size) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    isBaselineAligned = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 7) }
                }
                for (c in 0 until cols) {
                    if (idx < cards.size) {
                        val card = cards[idx]
                        card.layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        ).apply { if (c < cols - 1) marginEnd = px(ctx, 7) }
                        row.addView(card)
                        idx++
                    } else {
                        row.addView(View(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                                if (c < cols - 1) marginEnd = px(ctx, 7)
                            }
                        })
                    }
                }
                gridContainer.addView(row)
            }
        }

        snapToggleBtn = gameBtn(ctx, "", "#FFFFFF", "#334155", "#94A3B8") {
            showSnaps = !showSnaps
            styleSnapBtn()
            rebuildGrid()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(ctx, 32))
        }
        styleSnapBtn()

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { rebuildGrid() }
            override fun afterTextChanged(s: Editable?) {}
        })

        val root = makeHubRoot(ctx)
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(ctx, 8) }

            addView(makeBackCircle(ctx) { dialog.dismiss() })
            addView(TextView(ctx).apply {
                text = "CHỌN PHIÊN BẢN"
                textSize = 14.5f
                setTextColor(Color.parseColor("#1E3A5F"))
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.04f
            })
            addView(searchBox)
            addView(snapToggleBtn)
        }
        root.addView(header)

        val panelBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx, "#A6CBD5E1", 12f, "#B3FFFFFF", 1.5f)
            setPadding(px(ctx, 9), px(ctx, 9), px(ctx, 9), px(ctx, 8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(gridScroll)
        }
        root.addView(panelBox)

        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        }
        dialog.setOnDismissListener { onDismissed() }
        dialog.show()

        ModManagerUi.animatePanelSlideUp(ctx, root, 44, 260L)
        rebuildGrid()
    }

    private fun makeHubRoot(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#EDF1F7FD"),
                Color.parseColor("#E6E6F0FA"),
                Color.parseColor("#EDF8FAFC")
            )
        )
        setPadding(px(ctx, 12), px(ctx, 8), px(ctx, 12), px(ctx, 8))
    }

    private fun makeHubHeader(ctx: Context, title: String, badgeText: String, onBack: () -> Unit) =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(ctx, 8) }

            addView(makeBackCircle(ctx, onBack))
            addView(TextView(ctx).apply {
                text = title
                textSize = 14.5f
                setTextColor(Color.parseColor("#1E3A5F"))
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.04f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(ctx).apply {
                text = badgeText
                textSize = 11f
                setTextColor(Color.parseColor("#1E3A5F"))
                setTypeface(null, Typeface.BOLD)
                background = cardBg(ctx, "#FFFFFFFF", 10f, "#93C5FD", 1.2f)
                setPadding(px(ctx, 10), px(ctx, 4), px(ctx, 10), px(ctx, 4))
            })
        }

    private fun makeBackCircle(ctx: Context, onClick: () -> Unit) = TextView(ctx).apply {
        text = "‹"
        textSize = 20f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = cardBg(ctx, "#2B3E5C", 16f, "#60A5FA", 1.2f)
        layoutParams = LinearLayout.LayoutParams(px(ctx, 32), px(ctx, 32)).apply { marginEnd = px(ctx, 8) }
        ModManagerUi.attachPressAnim(this)
        setOnClickListener { onClick() }
    }

    private fun sectionCard(ctx: Context, heading: String, accentHex: String, builder: LinearLayout.() -> Unit) =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx, "#FAFFFFFF", 11f, "#CBD5E1", 1.2f)
            setPadding(px(ctx, 12), px(ctx, 9), px(ctx, 12), px(ctx, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(ctx, 8) }

            val titleRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 6) }
                addView(View(ctx).apply {
                    background = cardBg(ctx, accentHex, 2f, accentHex, 0.5f)
                    layoutParams = LinearLayout.LayoutParams(px(ctx, 3), px(ctx, 13)).apply { marginEnd = px(ctx, 7) }
                })
                addView(labelTv(ctx, heading, 11f, accentHex, true).apply { letterSpacing = 0.04f })
            }
            addView(titleRow)
            builder()
        }

    private fun gameBtn(
        ctx: Context,
        label: String,
        fillHex: String,
        textHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ) = Button(ctx).apply {
        text = label
        textSize = 10.5f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Color.parseColor(textHex))
        setTypeface(null, Typeface.BOLD)
        background = cardBg(ctx, fillHex, 8f, strokeHex, 1.2f)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(px(ctx, 9), 0, px(ctx, 9), 0)
        ModManagerUi.attachPressAnim(this)
        setOnClickListener { onClick() }
    }

    private fun labelTv(ctx: Context, text: String, sp: Float, hex: String, bold: Boolean = false) =
        TextView(ctx).apply {
            this.text = text
            textSize = sp
            setTextColor(Color.parseColor(hex))
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    private fun cardBg(ctx: Context, fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            val d = ctx.resources.displayMetrics.density
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }

    private fun topRoundedBg(ctx: Context, fillHex: String, radiusDp: Float) = GradientDrawable().apply {
        val r = radiusDp * ctx.resources.displayMetrics.density
        setColor(Color.parseColor(fillHex))
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun bottomRoundedBg(ctx: Context, fillHex: String, radiusDp: Float) = GradientDrawable().apply {
        val r = radiusDp * ctx.resources.displayMetrics.density
        setColor(Color.parseColor(fillHex))
        cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
    }

    private fun loadWorldIcon(worldDir: File): Bitmap? {
        val f = File(worldDir, "icon.png")
        if (!f.exists() || f.length() == 0L) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Exception) { null }
    }

    private fun loadPackIcon(packFile: File): Bitmap? {
        if (packFile.isDirectory) {
            val f = File(packFile, "pack.png")
            return if (f.exists()) try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Exception) { null } else null
        }
        if (!packFile.name.endsWith(".zip", true)) return null
        var zip: ZipFile? = null
        return try {
            zip = ZipFile(packFile)
            val entry = zip.getEntry("pack.png") ?: return null
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        } finally {
            try { zip?.close() } catch (_: Exception) {}
        }
    }

    private fun createWorldFallbackIcon(): Bitmap {
        val s = 96
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint().apply { isAntiAlias = false }
        p.color = Color.parseColor("#7DD3FC"); c.drawRect(0f, 0f, s.toFloat(), s * 0.56f, p)
        p.color = Color.parseColor("#E0F2FE"); c.drawRect(12f, 14f, 44f, 24f, p); c.drawRect(56f, 22f, 84f, 30f, p)
        p.color = Color.parseColor("#4ADE80"); c.drawRect(0f, s * 0.52f, s.toFloat(), s * 0.68f, p)
        p.color = Color.parseColor("#22C55E"); c.drawRect(0f, s * 0.64f, s * 0.3f, s * 0.72f, p); c.drawRect(s * 0.5f, s * 0.64f, s * 0.8f, s * 0.72f, p)
        p.color = Color.parseColor("#854D0E"); c.drawRect(0f, s * 0.68f, s.toFloat(), s.toFloat(), p)
        p.color = Color.parseColor("#713F12"); c.drawRect(16f, 74f, 32f, 86f, p); c.drawRect(60f, 70f, 78f, 82f, p)
        return bmp
    }

    private fun createPackFallbackIcon(name: String, isSkin: Boolean): Bitmap {
        val s = 96
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(if (isSkin) "#7C3AED" else "#0284C7") }
        c.drawRoundRect(4f, 4f, s - 4f, s - 4f, 16f, 16f, p)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val ch = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "P"
        val y = s / 2f - (tp.descent() + tp.ascent()) / 2f
        c.drawText(ch, s / 2f, y, tp)
        return bmp
    }

    private fun calcDirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        for (f in dir.walkTopDown()) if (f.isFile) total += f.length()
        return total
    }

    private fun formatSize(bytes: Long): String {
        val kb = bytes / 1024.0
        return when {
            kb >= 1024.0 -> String.format(Locale.US, "%.1f MB", kb / 1024.0)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    private fun px(ctx: Context, dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
}

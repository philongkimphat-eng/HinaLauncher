package com.hinalauncher

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

internal object ModrinthBrowserUi {

    private data class ModHit(
        val projectId: String,
        val slug: String,
        val title: String,
        val description: String,
        val author: String,
        val downloads: Long,
        val iconUrl: String?
    )

    private data class InstallSummary(
        val mainFile: String,
        val depCount: Int
    )

    private enum class ShopTab(val label: String, val category: String?) {
        POPULAR("Phổ biến", null),
        OPTIMIZATION("Tối ưu FPS", "optimization"),
        ADVENTURE("Phiêu lưu", "adventure"),
        UTILITY("Tiện ích", "utility"),
        BAG("Túi Mod", null)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val iconPool = Executors.newFixedThreadPool(4)
    private val iconCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val GREET_LINES = listOf(
        "Chào mừng Sensei! Hôm nay muốn rinh mod nào về nào?",
        "Kéo xoay mình 360° ngắm skin mới thử xem!",
        "Tất cả kệ hàng ở đây đều đã lọc chuẩn Forge 1.12.2!",
        "Cài mod từ shop sẽ tự gói kèm mod phụ luôn đó!",
        "Vào tab Túi Mod để Đeo hoặc Tháo mod nhanh nhé!"
    )

    fun show(
        ctx: Context,
        filesDir: File,
        onModInstalled: () -> Unit,
        onDismissed: () -> Unit
    ) {
        showShopHub(
            ctx = ctx,
            filesDir = filesDir,
            isForgeInstalled = ForgeInstaller.isInstalled(filesDir),
            startInBag = false,
            onPickMod = null,
            onPickModpack = null,
            onForgeAction = null,
            onChanged = onModInstalled,
            onDismissed = onDismissed
        )
    }

    fun showShopHub(
        ctx: Context,
        filesDir: File,
        isForgeInstalled: Boolean,
        startInBag: Boolean = false,
        onPickMod: (() -> Unit)? = null,
        onPickModpack: (() -> Unit)? = null,
        onForgeAction: (() -> Unit)? = null,
        onChanged: () -> Unit,
        onDismissed: () -> Unit = {}
    ) {
        val dialog = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        val shopPrefs = ctx.getSharedPreferences("hina_modrinth_map", Context.MODE_PRIVATE)
        var currentTab = if (startInBag) ShopTab.BAG else ShopTab.POPULAR
        var busyDownloading = false
        var lineIndex = 0

        val tabButtons = LinkedHashMap<ShopTab, TextView>()
        val gridContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val gridScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(gridContainer)
        }

        val speechText = TextView(ctx).apply {
            text = if (startInBag) {
                "Đang trang bị ${ModManagerUi.countActiveMods(filesDir)} mod! Chạm thẻ để Đeo hoặc Tháo nhanh nhé!"
            } else {
                GREET_LINES[0]
            }
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#2B3E5C"))
            setTypeface(null, Typeface.BOLD)
            background = cardBg(ctx, "#FAFFFFFF", 18f, "#BFD7EE", 1.5f)
            setPadding(px(ctx, 10), px(ctx, 7), px(ctx, 10), px(ctx, 7))
        }

        val footerStatus = TextView(ctx).apply {
            text = "● Forge 1.12.2 • Tự động lọc mod tương thích"
            textSize = 11f
            setTextColor(Color.parseColor("#355070"))
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val topModCountBadge = TextView(ctx).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#1E3A5F"))
            setTypeface(null, Typeface.BOLD)
            background = cardBg(ctx, "#FFFFFFFF", 10f, "#93C5FD", 1.2f)
            setPadding(px(ctx, 10), px(ctx, 4), px(ctx, 10), px(ctx, 4))
        }

        val searchInput = EditText(ctx).apply {
            hint = "Tìm mod 1.12.2 (JEI, Xaero, Pixelmon...)"
            textSize = 12f
            setTextColor(Color.parseColor("#1E293B"))
            setHintTextColor(Color.parseColor("#64748B"))
            background = cardBg(ctx, "#FFFFFFFF", 10f, "#94A3B8", 1.2f)
            setPadding(px(ctx, 10), px(ctx, 5), px(ctx, 10), px(ctx, 5))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 1f).apply { marginEnd = px(ctx, 6) }
        }

        val searchBarWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = px(ctx, 10); marginEnd = px(ctx, 8) }
            addView(searchInput)
        }

        val skinView = MinecraftSkin3DView(ctx, SkinAndWorldManager.skinFile(filesDir)).apply {
            onCharacterTap = {
                lineIndex = (lineIndex + 1) % GREET_LINES.size
                speechText.text = GREET_LINES[lineIndex]
            }
        }

        fun say(msg: String, greet: Boolean = false) {
            speechText.text = msg
            if (greet) skinView.triggerGreetAnimation()
        }

        fun refreshCounters() {
            val active = ModManagerUi.countActiveMods(filesDir)
            val total = ModManagerUi.countTotalMods(filesDir)
            val forgeTag = if (isForgeInstalled) "Forge 1.12.2 ✓" else "Chưa cài Forge"
            topModCountBadge.text = "$forgeTag  •  Đang đeo: $active/$total"
            tabButtons[ShopTab.BAG]?.text = "Túi Mod ($total)"
        }

        fun isProjectInstalled(hit: ModHit): Boolean {
            val modsDir = ModManagerUi.modsDir(filesDir)
            val mapped = shopPrefs.getString("proj_${hit.projectId}", null)
            if (!mapped.isNullOrBlank() && File(modsDir, mapped).exists()) return true
            val slugClean = hit.slug.lowercase(Locale.US).replace("-", "").replace("_", "")
            val files = modsDir.listFiles() ?: return false
            return files.any { f ->
                val n = f.name.lowercase(Locale.US).replace("-", "").replace("_", "")
                f.isFile && (f.name.endsWith(".jar", true) || f.name.endsWith(".jar.disabled", true)) &&
                    slugClean.length >= 4 && n.contains(slugClean)
            }
        }

        fun addGridRows(cards: List<View>) {
            gridContainer.removeAllViews()
            val cols = 3
            var idx = 0
            while (idx < cards.size) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 7) }
                }
                for (c in 0 until cols) {
                    if (idx < cards.size) {
                        val card = cards[idx]
                        card.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                            if (c < cols - 1) marginEnd = px(ctx, 7)
                        }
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
            gridScroll.post { gridScroll.scrollTo(0, 0) }
        }

        fun showModInfoPopup(hit: ModHit, installed: Boolean, onInstallClick: () -> Unit) {
            lateinit var infoDlg: AlertDialog
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg(ctx, "#FAFFFFFF", 16f, "#60A5FA", 1.8f)
                setPadding(px(ctx, 16), px(ctx, 14), px(ctx, 16), px(ctx, 14))
                addView(TextView(ctx).apply {
                    text = hit.title
                    textSize = 15f
                    setTextColor(Color.parseColor("#1E3A5F"))
                    setTypeface(null, Typeface.BOLD)
                })
                addView(TextView(ctx).apply {
                    text = "Tác giả: ${hit.author}  •  ⬇ ${formatDownloads(hit.downloads)}  •  Forge 1.12.2"
                    textSize = 11f
                    setTextColor(Color.parseColor("#0284C7"))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, px(ctx, 3), 0, px(ctx, 8))
                })
                addView(TextView(ctx).apply {
                    text = hit.description.ifBlank { "Mod tương thích Forge 1.12.2 trên Modrinth." }
                    textSize = 12f
                    setTextColor(Color.parseColor("#334155"))
                    setPadding(0, 0, 0, px(ctx, 12))
                })
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(shopActionBtn(ctx, "ĐÓNG", "#E2E8F0", "#334155", "#94A3B8") {
                        infoDlg.dismiss()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 1f).apply { marginEnd = px(ctx, 8) }
                    })
                    addView(shopActionBtn(
                        ctx,
                        if (installed) "CÀI LẠI" else "CÀI ĐẶT NGAY",
                        "#38BDF8", "#102A43", "#0284C7"
                    ) {
                        infoDlg.dismiss()
                        onInstallClick()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 1.3f)
                    })
                }
                addView(row)
            }
            infoDlg = AlertDialog.Builder(ctx).setView(box).create().apply {
                window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                show()
            }
        }

        fun buildShopCard(hit: ModHit): View {
            var installed = isProjectInstalled(hit)

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg(ctx, "#FAFFFFFF", 10f, if (installed) "#4ADE80" else "#CBD5E1", 1.3f)
                setPadding(px(ctx, 5), px(ctx, 5), px(ctx, 5), px(ctx, 5))
            }

            // Tieu de mod phia tren (nen xanh nhat giong the Angel 24)
            val titleTv = TextView(ctx).apply {
                text = hit.title
                textSize = 10.5f
                gravity = Gravity.CENTER
                maxLines = 2
                minLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.parseColor("#1E293B"))
                setTypeface(null, Typeface.BOLD)
                background = cardBg(ctx, "#EFF6FF", 7f, "#DBEAFE", 0.8f)
                setPadding(px(ctx, 4), px(ctx, 3), px(ctx, 4), px(ctx, 3))
            }
            card.addView(titleTv)

            // Khung anh icon mod o giua + nhan x1 / 1.12.2
            val iconFrame = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 62))
                    .apply { topMargin = px(ctx, 4); bottomMargin = px(ctx, 4) }
            }
            val iconView = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = cardBg(ctx, "#F1F5F9", 8f, "#E2E8F0", 1f)
                setPadding(px(ctx, 2), px(ctx, 2), px(ctx, 2), px(ctx, 2))
                setImageBitmap(createFallbackModIcon(hit.title))
            }
            iconFrame.addView(iconView, FrameLayout.LayoutParams(px(ctx, 52), px(ctx, 52), Gravity.CENTER))
            if (!hit.iconUrl.isNullOrBlank()) {
                loadIconAsync(hit.iconUrl, iconView)
            }

            val verMini = TextView(ctx).apply {
                text = "1.12.2"
                textSize = 8.5f
                setTextColor(Color.parseColor("#1E3A5F"))
                setTypeface(null, Typeface.BOLD)
                background = cardBg(ctx, "#E6FFFFFF", 5f, "#93C5FD", 0.8f)
                setPadding(px(ctx, 4), px(ctx, 1), px(ctx, 4), px(ctx, 1))
            }
            iconFrame.addView(verMini, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, px(ctx, 2), px(ctx, 1)) })
            card.addView(iconFrame)

            // Nut mua / cai dat 2 tang chuan Blue Archive: thanh navy luot tai + nut xanh troi
            val metaStrip = TextView(ctx).apply {
                text = "⬇ ${formatDownloads(hit.downloads)}"
                textSize = 9.5f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                background = topRoundedBg(ctx, "#2B3E5C", 6f)
                setPadding(0, px(ctx, 2), 0, px(ctx, 2))
            }
            val buyBtn = TextView(ctx).apply {
                text = if (installed) "Đã có ✓" else "Cài đặt"
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(if (installed) "#166534" else "#0F2942"))
                setTypeface(null, Typeface.BOLD)
                background = bottomRoundedBg(ctx, if (installed) "#DCFCE7" else "#5CD2FA", 6f)
                setPadding(0, px(ctx, 4), 0, px(ctx, 4))
            }

            fun doInstall() {
                if (busyDownloading) {
                    Toast.makeText(ctx, "Đợi giao xong mod hiện tại đã nhé!", Toast.LENGTH_SHORT).show()
                    return
                }
                busyDownloading = true
                buyBtn.text = "Đang tải..."
                buyBtn.background = bottomRoundedBg(ctx, "#FDE68A", 6f)
                footerStatus.text = "Đang gói hàng ${hit.title} (Forge 1.12.2)..."
                say("Đợi xíu nhé Sensei! Đang tải ${hit.title}...", greet = true)

                Thread {
                    try {
                        val summary = downloadProjectWithDeps(
                            filesDir = filesDir,
                            projectId = hit.projectId,
                            projectTitle = hit.title,
                            onStatus = { msg ->
                                mainHandler.post {
                                    if (dialog.isShowing) footerStatus.text = msg
                                }
                            }
                        )
                        shopPrefs.edit().putString("proj_${hit.projectId}", summary.mainFile).apply()
                        installed = true
                        mainHandler.post {
                            busyDownloading = false
                            if (dialog.isShowing) {
                                buyBtn.text = "Đã có ✓"
                                buyBtn.setTextColor(Color.parseColor("#166534"))
                                buyBtn.background = bottomRoundedBg(ctx, "#DCFCE7", 6f)
                                card.background = cardBg(ctx, "#FAFFFFFF", 10f, "#4ADE80", 1.5f)
                                val depTxt = if (summary.depCount > 0) " (+${summary.depCount} mod phụ)" else ""
                                footerStatus.text = "✓ Đã cài xong ${hit.title}$depTxt!"
                                say("Đã giao ${hit.title}$depTxt vào Túi Mod!", greet = true)
                                refreshCounters()
                            }
                            onChanged()
                        }
                    } catch (e: Exception) {
                        HinaLogger.log("MODRINTH", "Lỗi tải ${hit.title}: ${e.message}")
                        mainHandler.post {
                            busyDownloading = false
                            if (dialog.isShowing) {
                                buyBtn.text = "Thử lại"
                                buyBtn.setTextColor(Color.WHITE)
                                buyBtn.background = bottomRoundedBg(ctx, "#EF4444", 6f)
                                footerStatus.text = "✕ Lỗi tải ${hit.title}: ${e.message}"
                                say("Hic, tải ${hit.title} bị lỗi rồi: ${e.message}")
                            }
                        }
                    }
                }.start()
            }

            val actionBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(metaStrip)
                addView(buyBtn)
                setOnClickListener { doInstall() }
            }
            card.addView(actionBox)

            val openInfo = View.OnClickListener { showModInfoPopup(hit, installed) { doInstall() } }
            titleTv.setOnClickListener(openInfo)
            iconFrame.setOnClickListener(openInfo)

            return card
        }

        fun renderBagTab() {
            gridContainer.removeAllViews()
            val rootDir = ModManagerUi.modsDir(filesDir)
            val files = rootDir.walkTopDown()
                .filter { it.isFile && (it.name.endsWith(".jar", true) || it.name.endsWith(".jar.disabled", true)) }
                .sortedBy { it.name.lowercase(Locale.US) }
                .toList()

            val activeCount = files.count { it.name.endsWith(".jar", true) }
            refreshCounters()
            footerStatus.text = "Túi Mod: Đang đeo $activeCount / ${files.size} mod • Chạm thẻ để Đeo / Tháo"

            // Thanh cong cu nhanh ngay dau Tui Mod (Cài Forge, Nạp file, Dọn túi)
            val bagTools = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 8) }
            }
            if (onForgeAction != null) {
                bagTools.addView(shopActionBtn(
                    ctx,
                    if (isForgeInstalled) "DÙNG FORGE 1.12.2 ✓" else "CÀI FORGE 1.12.2",
                    if (isForgeInstalled) "#DCFCE7" else "#DBEAFE",
                    if (isForgeInstalled) "#166534" else "#1E40AF",
                    if (isForgeInstalled) "#4ADE80" else "#60A5FA"
                ) {
                    dialog.dismiss()
                    onForgeAction()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 1.3f).apply { marginEnd = px(ctx, 5) }
                })
            }
            if (onPickMod != null) {
                bagTools.addView(shopActionBtn(ctx, "+ .JAR", "#FFFFFF", "#1E3A5F", "#94A3B8") {
                    dialog.dismiss()
                    onPickMod()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 0.75f).apply { marginEnd = px(ctx, 5) }
                })
            }
            if (onPickModpack != null) {
                bagTools.addView(shopActionBtn(ctx, "+ MODPACK", "#FFEDD5", "#9A3412", "#FB923C") {
                    dialog.dismiss()
                    onPickModpack()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 0.95f).apply { marginEnd = px(ctx, 5) }
                })
            }
            bagTools.addView(shopActionBtn(ctx, "DỌN TÚI", "#FEE2E2", "#991B1B", "#FCA5A5") {
                AlertDialog.Builder(ctx)
                    .setTitle("Dọn toàn bộ Túi Mod?")
                    .setMessage("Chỉ xóa các tệp mod trong minecraft/mods và giữ nguyên toàn bộ thế giới (saves).")
                    .setPositiveButton("XÓA HẾT") { _, _ ->
                        files.forEach { it.delete() }
                        say("Đã dọn sạch rương mod! Sẵn sàng cài bộ mới!", greet = true)
                        renderBagTab()
                        onChanged()
                    }
                    .setNegativeButton("HỦY", null)
                    .show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 0.85f)
            })
            gridContainer.addView(bagTools)

            if (files.isEmpty()) {
                gridContainer.addView(TextView(ctx).apply {
                    text = "Túi Mod đang trống!\n\nHãy chuyển sang tab \"Phổ biến\" bên trái để sắm mod trực tiếp, hoặc bấm \"+ .JAR\" / \"+ MODPACK\" để nạp từ điện thoại."
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#334155"))
                    background = cardBg(ctx, "#E6FFFFFF", 12f, "#CBD5E1", 1.2f)
                    setPadding(px(ctx, 16), px(ctx, 26), px(ctx, 16), px(ctx, 26))
                })
                return
            }

            val cards = mutableListOf<View>()
            for (f in files) {
                val equipped = f.name.endsWith(".jar", true)
                val cleanName = f.name.removeSuffix(".disabled").removeSuffix(".jar")
                val kb = (f.length() / 1024L).coerceAtLeast(1L)
                val sizeLabel = if (kb >= 1024L) String.format(Locale.US, "%.1f MB", kb / 1024.0) else "$kb KB"

                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cardBg(
                        ctx,
                        if (equipped) "#FAFFFFFF" else "#CCE2E8F0",
                        10f,
                        if (equipped) "#38BDF8" else "#94A3B8",
                        if (equipped) 1.8f else 1.1f
                    )
                    alpha = if (equipped) 1f else 0.78f
                    setPadding(px(ctx, 5), px(ctx, 5), px(ctx, 5), px(ctx, 5))
                }

                // Hang tren: trang thai + nut xoa nhanh x
                val headRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(TextView(ctx).apply {
                        text = if (equipped) "★ ĐANG ĐEO" else "○ TRONG TÚI"
                        textSize = 8.5f
                        setTextColor(Color.parseColor(if (equipped) "#0369A1" else "#475569"))
                        setTypeface(null, Typeface.BOLD)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(TextView(ctx).apply {
                        text = "✕"
                        textSize = 10f
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor("#B91C1C"))
                        setTypeface(null, Typeface.BOLD)
                        background = cardBg(ctx, "#FEE2E2", 5f, "#FCA5A5", 0.8f)
                        layoutParams = LinearLayout.LayoutParams(px(ctx, 20), px(ctx, 18))
                        setOnClickListener {
                            if (f.delete()) {
                                say("Đã bỏ $cleanName khỏi túi!")
                                renderBagTab()
                                onChanged()
                            }
                        }
                    })
                }
                card.addView(headRow)

                // Bieu tuong trang bi + ten mod
                card.addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(createFallbackModIcon(cleanName))
                    layoutParams = LinearLayout.LayoutParams(px(ctx, 40), px(ctx, 40)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = px(ctx, 4)
                        bottomMargin = px(ctx, 3)
                    }
                })
                card.addView(TextView(ctx).apply {
                    text = cleanName
                    textSize = 10f
                    gravity = Gravity.CENTER
                    maxLines = 2
                    minLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(Color.parseColor("#1E293B"))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(px(ctx, 2), 0, px(ctx, 2), px(ctx, 3))
                })

                // Nut Deo / Thao 2 tang
                val actionWrap = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(ctx).apply {
                        text = sizeLabel
                        textSize = 9f
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        setTypeface(null, Typeface.BOLD)
                        background = topRoundedBg(ctx, if (equipped) "#2B3E5C" else "#64748B", 6f)
                        setPadding(0, px(ctx, 1), 0, px(ctx, 1))
                    })
                    addView(TextView(ctx).apply {
                        text = if (equipped) "Tháo ra" else "Trang bị"
                        textSize = 10f
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor(if (equipped) "#334155" else "#0F2942"))
                        setTypeface(null, Typeface.BOLD)
                        background = bottomRoundedBg(ctx, if (equipped) "#E2E8F0" else "#5CD2FA", 6f)
                        setPadding(0, px(ctx, 4), 0, px(ctx, 4))
                    })
                    setOnClickListener {
                        val target = if (equipped) {
                            File(f.parentFile, "${f.name}.disabled")
                        } else {
                            File(f.parentFile, f.name.removeSuffix(".disabled"))
                        }
                        if (f.renameTo(target)) {
                            say(if (equipped) "Đã cất $cleanName vào túi!" else "Đã trang bị $cleanName!", greet = !equipped)
                            renderBagTab()
                            onChanged()
                        }
                    }
                }
                card.addView(actionWrap)
                cards.add(card)
            }

            // Ghep cac the thanh hang 3 cot ngay duoi thanh cong cu
            val cols = 3
            var idx = 0
            while (idx < cards.size) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 7) }
                }
                for (c in 0 until cols) {
                    if (idx < cards.size) {
                        val card = cards[idx]
                        card.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                            if (c < cols - 1) marginEnd = px(ctx, 7)
                        }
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

        fun loadShopTab(query: String) {
            val tabSnap = currentTab
            gridContainer.removeAllViews()
            gridContainer.addView(TextView(ctx).apply {
                text = "Đang bày kệ hàng ${tabSnap.label} (Forge 1.12.2)..."
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#334155"))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, px(ctx, 40), 0, px(ctx, 40))
            })
            footerStatus.text = "Đang tải kệ hàng từ Modrinth..."

            Thread {
                try {
                    val catFilter = if (query.isBlank()) tabSnap.category else null
                    val hits = searchMods1122(query, catFilter)
                    mainHandler.post {
                        if (!dialog.isShowing || currentTab != tabSnap) return@post
                        if (hits.isEmpty()) {
                            gridContainer.removeAllViews()
                            gridContainer.addView(TextView(ctx).apply {
                                text = "Không tìm thấy mod Forge 1.12.2 nào khớp \"$query\"."
                                textSize = 12f
                                gravity = Gravity.CENTER
                                setTextColor(Color.parseColor("#334155"))
                                background = cardBg(ctx, "#E6FFFFFF", 12f, "#CBD5E1", 1.2f)
                                setPadding(px(ctx, 16), px(ctx, 26), px(ctx, 16), px(ctx, 26))
                            })
                            footerStatus.text = "0 kết quả cho \"$query\""
                        } else {
                            addGridRows(hits.map { buildShopCard(it) })
                            footerStatus.text = "Kệ ${tabSnap.label}: ${hits.size} mod chuẩn Forge 1.12.2 • Tự tải mod phụ"
                        }
                    }
                } catch (e: Exception) {
                    HinaLogger.log("MODRINTH", "Lỗi tải kệ hàng: ${e.message}")
                    mainHandler.post {
                        if (!dialog.isShowing) return@post
                        gridContainer.removeAllViews()
                        gridContainer.addView(TextView(ctx).apply {
                            text = "Không kết nối được tới Modrinth.\n(${e.message})"
                            textSize = 12f
                            gravity = Gravity.CENTER
                            setTextColor(Color.parseColor("#B91C1C"))
                            setPadding(px(ctx, 16), px(ctx, 30), px(ctx, 16), px(ctx, 30))
                        })
                        footerStatus.text = "Lỗi mạng: ${e.message}"
                    }
                }
            }.start()
        }

        fun selectTab(tab: ShopTab) {
            currentTab = tab
            for ((t, btn) in tabButtons) {
                val active = t == tab
                btn.background = cardBg(
                    ctx,
                    if (active) "#2B3E5C" else "#F5FFFFFF",
                    7f,
                    if (active) "#38BDF8" else "#CBD5E1",
                    if (active) 1.5f else 1f
                )
                btn.setTextColor(Color.parseColor(if (active) "#FDE047" else "#2B3E5C"))
            }
            if (tab == ShopTab.BAG) {
                searchBarWrap.visibility = View.INVISIBLE
                say("Đang trang bị ${ModManagerUi.countActiveMods(filesDir)} mod! Chạm thẻ để Đeo hoặc Tháo nhé!")
                renderBagTab()
            } else {
                searchBarWrap.visibility = View.VISIBLE
                loadShopTab(searchInput.text.toString())
            }
        }

        val searchBtn = shopActionBtn(ctx, "TÌM", "#2B3E5C", "#FDE047", "#38BDF8") {
            if (currentTab == ShopTab.BAG) currentTab = ShopTab.POPULAR
            selectTab(currentTab)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(ctx, 32))
        }
        searchBarWrap.addView(searchBtn)

        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                if (currentTab == ShopTab.BAG) currentTab = ShopTab.POPULAR
                loadShopTab(searchInput.text.toString())
                true
            } else {
                false
            }
        }

        // === Dựng bố cục toàn màn hình phong cách Shop Blue Archive ===
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#EBF1F7FD"),
                    Color.parseColor("#E3E6F0FA"),
                    Color.parseColor("#EBF8FAFC")
                )
            )
            setPadding(px(ctx, 12), px(ctx, 8), px(ctx, 12), px(ctx, 8))
        }

        // 1. Thanh đỉnh (nút Quay lại + Tiêu đề Shop + Thanh tìm kiếm + Trạng thái)
        val headerBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(ctx, 8) }

            addView(TextView(ctx).apply {
                text = "‹"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                background = cardBg(ctx, "#2B3E5C", 16f, "#60A5FA", 1.2f)
                layoutParams = LinearLayout.LayoutParams(px(ctx, 32), px(ctx, 32)).apply { marginEnd = px(ctx, 8) }
                setOnClickListener { dialog.dismiss() }
            })
            addView(TextView(ctx).apply {
                text = "HINA MOD SHOP"
                textSize = 14.5f
                setTextColor(Color.parseColor("#1E3A5F"))
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.04f
            })
            addView(searchBarWrap)
            addView(topModCountBadge)
        }
        root.addView(headerBar)

        // 2. Thân chính 3 cột: [Tab trái] - [Nhân vật 3D + Bong bóng thoại] - [Kệ hàng / Túi đồ phải]
        val mainBody = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        // Cot 1: Danh muc ben trai
        val leftTabsCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.18f)
                .apply { marginEnd = px(ctx, 8) }
        }
        for (tab in ShopTab.values()) {
            val tv = TextView(ctx).apply {
                text = tab.label
                textSize = 11.5f
                gravity = Gravity.CENTER_VERTICAL
                setTypeface(null, Typeface.BOLD)
                setPadding(px(ctx, 10), px(ctx, 8), px(ctx, 8), px(ctx, 8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 6) }
                setOnClickListener { selectTab(tab) }
            }
            tabButtons[tab] = tv
            leftTabsCol.addView(tv)
        }
        leftTabsCol.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        // Nut nhap file nhanh goc duoi trai (giong goc "Buy Pyroxene")
        if (onPickMod != null || onPickModpack != null) {
            val quickImportRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            if (onPickMod != null) {
                quickImportRow.addView(shopActionBtn(ctx, "+JAR", "#FFFFFF", "#1E3A5F", "#60A5FA") {
                    dialog.dismiss()
                    onPickMod()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 30), 1f).apply { marginEnd = px(ctx, 4) }
                })
            }
            if (onPickModpack != null) {
                quickImportRow.addView(shopActionBtn(ctx, "+PACK", "#FFF7ED", "#9A3412", "#FB923C") {
                    dialog.dismiss()
                    onPickModpack()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 30), 1f)
                })
            }
            leftTabsCol.addView(quickImportRow)
        }
        mainBody.addView(leftTabsCol)

        // Cot 2: Nhan vat Skin 3D + Bong bong thoai
        val charCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.25f)
                .apply { marginEnd = px(ctx, 8) }

            addView(skinView.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            })
            addView(speechText.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(ctx, 2) }
            })
        }
        mainBody.addView(charCol)

        // Cot 3: Ke mod / Tui trang bi + thanh chan trang Refresh
        val rightShopCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx, "#A6CBD5E1", 12f, "#B3FFFFFF", 1.5f)
            setPadding(px(ctx, 8), px(ctx, 8), px(ctx, 8), px(ctx, 7))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.57f)

            addView(gridScroll)

            val bottomBar = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg(ctx, "#E6FFFFFF", 9f, "#CBD5E1", 1f)
                setPadding(px(ctx, 10), px(ctx, 4), px(ctx, 6), px(ctx, 4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(ctx, 6) }

                addView(footerStatus)
                addView(shopActionBtn(ctx, "↻ Làm mới", "#FFFFFF", "#1E3A5F", "#94A3B8") {
                    if (currentTab == ShopTab.BAG) {
                        renderBagTab()
                    } else {
                        loadShopTab(searchInput.text.toString())
                    }
                    say("Đã làm mới kệ hàng cho Sensei!", greet = true)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(ctx, 26))
                        .apply { marginStart = px(ctx, 6) }
                })
            }
            addView(bottomBar)
        }
        mainBody.addView(rightShopCol)

        root.addView(mainBody)

        dialog.setContentView(root)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        }
        dialog.setOnDismissListener { onDismissed() }
        dialog.show()

        refreshCounters()
        selectTab(currentTab)
    }

    private fun loadIconAsync(url: String, target: ImageView) {
        target.tag = url
        val cached = iconCache.get(url)
        if (cached != null) {
            target.setImageBitmap(cached)
            return
        }
        iconPool.execute {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "HinaLauncher/2.1 (Android)")
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 8000
                conn.readTimeout = 10000
                val bytes = try {
                    if (conn.responseCode !in 200..299) null else conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
                if (bytes != null && bytes.isNotEmpty()) {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    var sample = 1
                    while (opts.outWidth / sample > 160 || opts.outHeight / sample > 160) sample *= 2
                    val bmp = BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                    if (bmp != null) {
                        iconCache.put(url, bmp)
                        mainHandler.post {
                            if (target.tag == url) target.setImageBitmap(bmp)
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun createFallbackModIcon(name: String): Bitmap {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val palette = arrayOf("#38BDF8", "#4ADE80", "#F59E0B", "#A78BFA", "#F472B6", "#2DD4BF")
        val col = palette[(name.hashCode() and 0x7fffffff) % palette.size]
        val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(col)
        }
        c.drawRoundRect(4f, 4f, size - 4f, size - 4f, 18f, 18f, bgPaint)
        val txtPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val letter = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "M"
        val y = size / 2f - (txtPaint.descent() + txtPaint.ascent()) / 2f
        c.drawText(letter, size / 2f, y, txtPaint)
        return bmp
    }

    private fun searchMods1122(query: String, category: String?): List<ModHit> {
        val facetsRaw = if (category != null) {
            "[[\"project_type:mod\"],[\"versions:1.12.2\"],[\"categories:forge\"],[\"categories:$category\"]]"
        } else {
            "[[\"project_type:mod\"],[\"versions:1.12.2\"],[\"categories:forge\"]]"
        }
        val facets = URLEncoder.encode(facetsRaw, "UTF-8")
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val url = "https://api.modrinth.com/v2/search?query=$q&facets=$facets&limit=24&index=downloads"
        val json = JSONObject(httpGetText(url))
        val hitsArr = json.optJSONArray("hits") ?: JSONArray()
        val out = mutableListOf<ModHit>()
        for (i in 0 until hitsArr.length()) {
            val h = hitsArr.getJSONObject(i)
            out.add(
                ModHit(
                    projectId = h.optString("project_id", ""),
                    slug = h.optString("slug", ""),
                    title = h.optString("title", "Unknown"),
                    description = h.optString("description", ""),
                    author = h.optString("author", ""),
                    downloads = h.optLong("downloads", 0L),
                    iconUrl = h.optNonNullString("icon_url")
                )
            )
        }
        return out
    }

    private fun downloadProjectWithDeps(
        filesDir: File,
        projectId: String,
        projectTitle: String,
        onStatus: (String) -> Unit
    ): InstallSummary {
        val modsDir = ModManagerUi.modsDir(filesDir)
        val visitedProjects = mutableSetOf<String>()
        val visitedVersions = mutableSetOf<String>()
        val mainVer = fetchBestVersion1122(projectId)
            ?: throw IOException("Không có file .jar tương thích Forge 1.12.2!")

        visitedProjects.add(projectId)
        mainVer.optNonNullString("id")?.let { visitedVersions.add(it) }

        val mainFile = downloadVersionJar(mainVer, modsDir, projectTitle, onStatus)
        val depCount = installRequiredDependencies(mainVer, modsDir, visitedProjects, visitedVersions, 1, onStatus)
        return InstallSummary(mainFile, depCount)
    }

    private fun installRequiredDependencies(
        versionObj: JSONObject,
        modsDir: File,
        visitedProjects: MutableSet<String>,
        visitedVersions: MutableSet<String>,
        depth: Int,
        onStatus: (String) -> Unit
    ): Int {
        if (depth > 3) return 0
        val deps = versionObj.optJSONArray("dependencies") ?: return 0
        var count = 0

        for (i in 0 until deps.length()) {
            val dep = deps.getJSONObject(i)
            if (!dep.optString("dependency_type", "").equals("required", ignoreCase = true)) continue

            val depVerId = dep.optNonNullString("version_id")
            val depProjId = dep.optNonNullString("project_id")

            if (depVerId != null && depVerId in visitedVersions) continue
            if (depProjId != null && depProjId in visitedProjects) continue

            val resolvedVer: JSONObject? = try {
                if (depVerId != null) {
                    JSONObject(httpGetText("https://api.modrinth.com/v2/version/$depVerId"))
                } else if (depProjId != null) {
                    fetchBestVersion1122(depProjId)
                } else {
                    null
                }
            } catch (e: Exception) {
                HinaLogger.log("MODRINTH", "Không tra được mod phụ ($depProjId/$depVerId): ${e.message}")
                null
            }

            if (resolvedVer == null) continue
            resolvedVer.optNonNullString("id")?.let { visitedVersions.add(it) }
            resolvedVer.optNonNullString("project_id")?.let { visitedProjects.add(it) }

            try {
                val depName = resolvedVer.optNonNullString("name") ?: "Mod phụ"
                downloadVersionJar(resolvedVer, modsDir, "Mod phụ: $depName", onStatus)
                count++
                count += installRequiredDependencies(resolvedVer, modsDir, visitedProjects, visitedVersions, depth + 1, onStatus)
            } catch (e: Exception) {
                HinaLogger.log("MODRINTH", "Lỗi tải mod phụ: ${e.message}")
            }
        }
        return count
    }

    private fun fetchBestVersion1122(projectId: String): JSONObject? {
        val loaders = URLEncoder.encode("[\"forge\"]", "UTF-8")
        val gv = URLEncoder.encode("[\"1.12.2\"]", "UTF-8")
        val url = "https://api.modrinth.com/v2/project/$projectId/version?loaders=$loaders&game_versions=$gv"
        val arr = JSONArray(httpGetText(url))
        if (arr.length() == 0) return null
        for (i in 0 until arr.length()) {
            val v = arr.getJSONObject(i)
            if (v.optString("version_type", "").equals("release", ignoreCase = true)) {
                return v
            }
        }
        return arr.getJSONObject(0)
    }

    private fun downloadVersionJar(
        versionObj: JSONObject,
        modsDir: File,
        label: String,
        onStatus: (String) -> Unit
    ): String {
        val files = versionObj.optJSONArray("files") ?: throw IOException("Phiên bản không có tệp tải.")
        var chosen: JSONObject? = null
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            val fn = f.optString("filename", "")
            if (fn.endsWith(".jar", true) && f.optBoolean("primary", false)) {
                chosen = f
                break
            }
        }
        if (chosen == null) {
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                if (f.optString("filename", "").endsWith(".jar", true)) {
                    chosen = f
                    break
                }
            }
        }
        val targetFileObj = chosen ?: throw IOException("Không tìm thấy tệp .jar trong phiên bản này.")
        val rawName = targetFileObj.optString("filename", "mod.jar").replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val dlUrl = targetFileObj.optString("url", "")
        val expectedSize = targetFileObj.optLong("size", -1L)
        if (dlUrl.isBlank()) throw IOException("Thiếu đường dẫn tải cho $rawName")

        val dest = File(modsDir, rawName)
        if (dest.exists() && dest.length() > 0L && (expectedSize <= 0L || dest.length() == expectedSize)) {
            onStatus("Đã có sẵn: $rawName")
            return rawName
        }

        onStatus("Đang tải $label ($rawName)...")
        downloadFile(dlUrl, dest, expectedSize)
        HinaLogger.log("MODRINTH", "Đã tải thành công: $rawName")
        return rawName
    }

    private fun httpGetText(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "HinaLauncher/2.1 (Android)")
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFile(urlStr: String, dest: File, expectedSize: Long) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "HinaLauncher/2.1 (Android)")
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000
        conn.readTimeout = 45000
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            var written = 0L
            val buf = ByteArray(16384)
            conn.inputStream.use { inp ->
                FileOutputStream(tmp).use { out ->
                    while (true) {
                        val n = inp.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                        written += n
                    }
                }
            }
            if (written <= 0L) throw IOException("Tệp rỗng")
            if (expectedSize > 0L && written != expectedSize) {
                throw IOException("Kích thước tệp không khớp ($written != $expectedSize)")
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun shopActionBtn(
        ctx: Context,
        label: String,
        fillHex: String,
        textHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ) = Button(ctx).apply {
        text = label
        textSize = 10.5f
        setTextColor(Color.parseColor(textHex))
        setTypeface(null, Typeface.BOLD)
        background = cardBg(ctx, fillHex, 8f, strokeHex, 1.2f)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(px(ctx, 8), 0, px(ctx, 8), 0)
        setOnClickListener { onClick() }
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

    private fun JSONObject.optNonNullString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
    }

    private fun formatDownloads(n: Long): String {
        return when {
            n >= 1_000_000L -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
            n >= 1_000L -> String.format(Locale.US, "%.1fK", n / 1_000.0)
            else -> n.toString()
        }
    }

    private fun px(ctx: Context, dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
}

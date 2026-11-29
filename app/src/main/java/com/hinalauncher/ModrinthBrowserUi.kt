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
import android.view.animation.DecelerateInterpolator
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

    private enum class ShopProfile(
        val label: String,
        val shortTag: String,
        val mcVersion: String,
        val loader: String,
        val isModern: Boolean
    ) {
        FORGE_1122("Forge 1.12.2", "1.12.2", "1.12.2", "forge", false),
        FABRIC_1201("Fabric 1.20.1", "1.20.1", "1.20.1", "fabric", true)
    }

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
            isFabricInstalled = FabricInstaller.isInstalled(filesDir),
            initialFabricMode = false,
            startInBag = false,
            onPickMod = null,
            onPickModpack = null,
            onForgeAction = null,
            onFabricAction = null,
            onChanged = onModInstalled,
            onDismissed = onDismissed
        )
    }

    fun showShopHub(
        ctx: Context,
        filesDir: File,
        isForgeInstalled: Boolean,
        isFabricInstalled: Boolean = FabricInstaller.isInstalled(filesDir),
        initialFabricMode: Boolean = false,
        startInBag: Boolean = false,
        onPickMod: (() -> Unit)? = null,
        onPickModForProfile: ((isModern: Boolean) -> Unit)? = null,
        onPickModpack: (() -> Unit)? = null,
        onForgeAction: (() -> Unit)? = null,
        onFabricAction: (() -> Unit)? = null,
        onChanged: () -> Unit,
        onDismissed: () -> Unit = {}
    ) {
        val dialog = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        val shopPrefs = ctx.getSharedPreferences("hina_modrinth_map", Context.MODE_PRIVATE)
        var currentProfile = if (initialFabricMode) ShopProfile.FABRIC_1201 else ShopProfile.FORGE_1122
        var currentTab = if (startInBag) ShopTab.BAG else ShopTab.POPULAR
        var busyDownloading = false

        val tabButtons = LinkedHashMap<ShopTab, TextView>()
        val profileButtons = LinkedHashMap<ShopProfile, TextView>()
        val gridContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val gridScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(gridContainer)
        }

        val footerStatus = TextView(ctx).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#355070"))
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val topModCountBadge = TextView(ctx).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#1E3A5F"))
            setTypeface(null, Typeface.BOLD)
            background = cardBg(ctx, "#FFFFFFFF", 10f, "#93C5FD", 1.2f)
            setPadding(px(ctx, 9), px(ctx, 4), px(ctx, 9), px(ctx, 4))
        }

        val searchInput = EditText(ctx).apply {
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
                .apply { marginStart = px(ctx, 8); marginEnd = px(ctx, 8) }
            addView(searchInput)
        }

        val skinView = MinecraftSkin3DView(ctx, SkinAndWorldManager.skinFile(filesDir))

        fun refreshCounters() {
            val isMod = currentProfile.isModern
            val active = ModManagerUi.countActiveMods(filesDir, isMod)
            val total = ModManagerUi.countTotalMods(filesDir, isMod)
            val loaderReady = if (isMod) isFabricInstalled else isForgeInstalled
            val tag = when {
                isMod && loaderReady -> "Fabric 1.20.1 ✓"
                isMod -> "Chưa cài Fabric"
                loaderReady -> "Forge 1.12.2 ✓"
                else -> "Chưa cài Forge"
            }
            topModCountBadge.text = "$tag • $active/$total"
            tabButtons[ShopTab.BAG]?.text = "Túi Mod ($total)"
            searchInput.hint = if (isMod) {
                "Tìm mod 1.20.1 Fabric (Sodium, YSM, Cobblemon...)"
            } else {
                "Tìm mod 1.12.2 Forge (JEI, Xaero, Pixelmon...)"
            }
        }

        fun isProjectInstalled(hit: ModHit, prof: ShopProfile): Boolean {
            val modsDir = ModManagerUi.modsDir(filesDir, prof.isModern)
            val key = "proj_${prof.loader}_${prof.mcVersion}_${hit.projectId}"
            val mapped = shopPrefs.getString(key, null)
                ?: if (!prof.isModern) shopPrefs.getString("proj_${hit.projectId}", null) else null
            if (!mapped.isNullOrBlank() && File(modsDir, mapped).exists()) return true
            val slugClean = hit.slug.lowercase(Locale.US).replace("-", "").replace("_", "")
            val files = modsDir.listFiles() ?: return false
            return files.any { f ->
                val n = f.name.lowercase(Locale.US).replace("-", "").replace("_", "")
                f.isFile && (f.name.endsWith(".jar", true) || f.name.endsWith(".jar.disabled", true)) &&
                    slugClean.length >= 4 && n.contains(slugClean)
            }
        }

        fun appendCardGridRows(cards: List<View>) {
            val cols = 3
            var idx = 0
            var rowNum = 0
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
                row.alpha = 0f
                row.translationY = px(ctx, 18).toFloat()
                row.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay((rowNum * 45L).coerceAtMost(220L))
                    .setDuration(220L)
                    .setInterpolator(DecelerateInterpolator(2f))
                    .start()
                gridContainer.addView(row)
                rowNum++
            }
        }

        fun showModInfoPopup(hit: ModHit, prof: ShopProfile, installed: Boolean, onInstallClick: () -> Unit) {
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
                    text = "Tác giả: ${hit.author}  •  ⬇ ${formatDownloads(hit.downloads)}  •  ${prof.label}"
                    textSize = 11f
                    setTextColor(Color.parseColor("#0284C7"))
                    setTypeface(null, Typeface.BOLD)
                    setPadding(0, px(ctx, 3), 0, px(ctx, 8))
                })
                addView(TextView(ctx).apply {
                    text = hit.description.ifBlank { "Mod tương thích ${prof.label} trên Modrinth." }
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
                ModManagerUi.animatePanelSlideUp(ctx, box, 40, 240L)
            }
        }

        fun buildShopCard(hit: ModHit, prof: ShopProfile): View {
            var installed = isProjectInstalled(hit, prof)

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg(ctx, "#FAFFFFFF", 10f, if (installed) "#4ADE80" else "#CBD5E1", 1.3f)
                setPadding(px(ctx, 5), px(ctx, 5), px(ctx, 5), px(ctx, 5))
            }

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
                text = prof.shortTag
                textSize = 8.5f
                setTextColor(Color.parseColor(if (prof.isModern) "#0369A1" else "#1E3A5F"))
                setTypeface(null, Typeface.BOLD)
                background = cardBg(ctx, if (prof.isModern) "#E6E0F2FE" else "#E6FFFFFF", 5f, "#93C5FD", 0.8f)
                setPadding(px(ctx, 4), px(ctx, 1), px(ctx, 4), px(ctx, 1))
            }
            iconFrame.addView(verMini, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, px(ctx, 2), px(ctx, 1)) })
            card.addView(iconFrame)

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
                    Toast.makeText(ctx, "Đợi tải xong mod hiện tại đã nhé!", Toast.LENGTH_SHORT).show()
                    return
                }
                busyDownloading = true
                buyBtn.text = "Đang tải..."
                buyBtn.background = bottomRoundedBg(ctx, "#FDE68A", 6f)
                footerStatus.text = "Đang tải ${hit.title} (${prof.label})..."

                Thread {
                    try {
                        val summary = downloadProjectWithDeps(
                            filesDir = filesDir,
                            profile = prof,
                            projectId = hit.projectId,
                            projectTitle = hit.title,
                            onStatus = { msg ->
                                mainHandler.post { if (dialog.isShowing) footerStatus.text = msg }
                            }
                        )
                        shopPrefs.edit()
                            .putString("proj_${prof.loader}_${prof.mcVersion}_${hit.projectId}", summary.mainFile)
                            .apply()
                        installed = true
                        mainHandler.post {
                            busyDownloading = false
                            if (dialog.isShowing) {
                                buyBtn.text = "Đã có ✓"
                                buyBtn.setTextColor(Color.parseColor("#166534"))
                                buyBtn.background = bottomRoundedBg(ctx, "#DCFCE7", 6f)
                                card.background = cardBg(ctx, "#FAFFFFFF", 10f, "#4ADE80", 1.5f)
                                val depTxt = if (summary.depCount > 0) " (+${summary.depCount} mod phụ)" else ""
                                footerStatus.text = "✓ Đã cài xong ${hit.title}$depTxt vào ${prof.label}!"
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
                            }
                        }
                    }
                }.start()
            }

            val actionBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(metaStrip)
                addView(buyBtn)
                ModManagerUi.attachPressAnim(this)
                setOnClickListener { doInstall() }
            }
            card.addView(actionBox)

            val openInfo = View.OnClickListener { showModInfoPopup(hit, prof, installed) { doInstall() } }
            titleTv.setOnClickListener(openInfo)
            iconFrame.setOnClickListener(openInfo)

            return card
        }

        fun renderBagTab() {
            gridContainer.removeAllViews()
            val prof = currentProfile
            val rootDir = ModManagerUi.modsDir(filesDir, prof.isModern)
            val files = rootDir.walkTopDown()
                .filter { it.isFile && (it.name.endsWith(".jar", true) || it.name.endsWith(".jar.disabled", true)) }
                .sortedBy { it.name.lowercase(Locale.US) }
                .toList()

            val activeCount = files.count { it.name.endsWith(".jar", true) }
            refreshCounters()
            footerStatus.text = "Túi ${prof.label}: Đang đeo $activeCount / ${files.size} mod • Thư mục tách biệt"

            val bagTools = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 8) }
            }
            val loaderInstalled = if (prof.isModern) isFabricInstalled else isForgeInstalled
            val loaderAction = if (prof.isModern) onFabricAction else onForgeAction
            if (loaderAction != null) {
                val btnText = when {
                    prof.isModern && loaderInstalled -> "FABRIC ✓"
                    prof.isModern -> "CÀI FABRIC"
                    loaderInstalled -> "FORGE ✓"
                    else -> "CÀI FORGE"
                }
                bagTools.addView(shopActionBtn(
                    ctx,
                    btnText,
                    if (loaderInstalled) "#DCFCE7" else "#DBEAFE",
                    if (loaderInstalled) "#166534" else "#1E40AF",
                    if (loaderInstalled) "#4ADE80" else "#60A5FA"
                ) {
                    dialog.dismiss()
                    loaderAction()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 1.05f).apply { marginEnd = px(ctx, 5) }
                })
            }
            if (onPickModForProfile != null || onPickMod != null) {
                bagTools.addView(shopActionBtn(ctx, "+ .JAR", "#FFFFFF", "#1E3A5F", "#94A3B8") {
                    dialog.dismiss()
                    if (onPickModForProfile != null) onPickModForProfile(prof.isModern) else onPickMod?.invoke()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 0.85f).apply { marginEnd = px(ctx, 5) }
                })
            }
            if (!prof.isModern && onPickModpack != null) {
                bagTools.addView(shopActionBtn(ctx, "+ MODPACK", "#FFEDD5", "#9A3412", "#FB923C") {
                    dialog.dismiss()
                    onPickModpack()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 1.05f).apply { marginEnd = px(ctx, 5) }
                })
            }
            bagTools.addView(shopActionBtn(ctx, "DỌN TÚI", "#FEE2E2", "#991B1B", "#FCA5A5") {
                AlertDialog.Builder(ctx)
                    .setTitle("Dọn Túi Mod ${prof.label}?")
                    .setMessage("Chỉ xóa mod trong thư mục ${prof.label}, không ảnh hưởng tới thế giới (saves) hay phiên bản khác.")
                    .setPositiveButton("XÓA HẾT") { _, _ ->
                        files.forEach { it.delete() }
                        renderBagTab()
                        onChanged()
                    }
                    .setNegativeButton("HỦY", null)
                    .show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 0.9f)
            })
            gridContainer.addView(bagTools)

            if (files.isEmpty()) {
                val hintLine = if (prof.isModern) {
                    "Túi Mod Fabric 1.20.1 đang trống!\n\nChuyển sang tab \"Phổ biến\" hoặc \"Tối ưu FPS\" để tải Sodium, Yes Steve Model, Fabric API... trực tiếp về máy."
                } else {
                    "Túi Mod Forge 1.12.2 đang trống!\n\nChuyển sang tab \"Phổ biến\" để tải mod hoặc bấm \"+ .JAR\" / \"+ MODPACK\" để nạp từ điện thoại."
                }
                gridContainer.addView(TextView(ctx).apply {
                    text = hintLine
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
                        ModManagerUi.attachPressAnim(this)
                        setOnClickListener {
                            if (f.delete()) {
                                renderBagTab()
                                onChanged()
                            }
                        }
                    })
                }
                card.addView(headRow)

                card.addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(createFallbackModIcon(cleanName))
                    layoutParams = LinearLayout.LayoutParams(px(ctx, 42), px(ctx, 42)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = px(ctx, 5)
                        bottomMargin = px(ctx, 4)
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
                    setPadding(px(ctx, 2), 0, px(ctx, 2), px(ctx, 4))
                })

                val actionWrap = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(ctx).apply {
                        text = sizeLabel
                        textSize = 9f
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        setTypeface(null, Typeface.BOLD)
                        background = topRoundedBg(ctx, if (equipped) "#2B3E5C" else "#64748B", 6f)
                        setPadding(0, px(ctx, 2), 0, px(ctx, 2))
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
                    ModManagerUi.attachPressAnim(this)
                    setOnClickListener {
                        val target = if (equipped) {
                            File(f.parentFile, "${f.name}.disabled")
                        } else {
                            File(f.parentFile, f.name.removeSuffix(".disabled"))
                        }
                        if (f.renameTo(target)) {
                            renderBagTab()
                            onChanged()
                        }
                    }
                }
                card.addView(actionWrap)
                cards.add(card)
            }

            appendCardGridRows(cards)
            gridScroll.post { gridScroll.scrollTo(0, 0) }
        }

        fun loadShopTab(query: String) {
            val tabSnap = currentTab
            val profSnap = currentProfile
            gridContainer.removeAllViews()
            gridContainer.addView(TextView(ctx).apply {
                text = "Đang bày kệ hàng ${tabSnap.label} (${profSnap.label})..."
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#334155"))
                setTypeface(null, Typeface.BOLD)
                setPadding(0, px(ctx, 40), 0, px(ctx, 40))
            })
            footerStatus.text = "Đang tải kệ ${profSnap.label} từ Modrinth..."

            Thread {
                try {
                    val catFilter = if (query.isBlank()) tabSnap.category else null
                    val hits = searchMods(query, catFilter, profSnap)
                    mainHandler.post {
                        if (!dialog.isShowing || currentTab != tabSnap || currentProfile != profSnap) return@post
                        gridContainer.removeAllViews()
                        if (hits.isEmpty()) {
                            gridContainer.addView(TextView(ctx).apply {
                                text = "Không tìm thấy mod ${profSnap.label} nào khớp \"$query\"."
                                textSize = 12f
                                gravity = Gravity.CENTER
                                setTextColor(Color.parseColor("#334155"))
                                background = cardBg(ctx, "#E6FFFFFF", 12f, "#CBD5E1", 1.2f)
                                setPadding(px(ctx, 16), px(ctx, 26), px(ctx, 16), px(ctx, 26))
                            })
                            footerStatus.text = "0 kết quả (${profSnap.label}) cho \"$query\""
                        } else {
                            appendCardGridRows(hits.map { buildShopCard(it, profSnap) })
                            gridScroll.post { gridScroll.scrollTo(0, 0) }
                            footerStatus.text = "Kệ ${profSnap.label}: ${hits.size} mod chuẩn • Tự tải mod phụ"
                        }
                    }
                } catch (e: Exception) {
                    HinaLogger.log("MODRINTH", "Lỗi tải kệ hàng: ${e.message}")
                    mainHandler.post {
                        if (!dialog.isShowing || currentProfile != profSnap) return@post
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
                renderBagTab()
            } else {
                searchBarWrap.visibility = View.VISIBLE
                loadShopTab(searchInput.text.toString())
            }
        }

        fun selectProfile(prof: ShopProfile) {
            currentProfile = prof
            for ((p, btn) in profileButtons) {
                val active = p == prof
                btn.background = cardBg(
                    ctx,
                    if (active) (if (p.isModern) "#0284C7" else "#2B3E5C") else "#F1F5F9",
                    7f,
                    if (active) "#7DD3FC" else "#CBD5E1",
                    if (active) 1.4f else 1f
                )
                btn.setTextColor(Color.parseColor(if (active) "#FFFFFF" else "#475569"))
            }
            refreshCounters()
            if (currentTab == ShopTab.BAG) renderBagTab() else loadShopTab(searchInput.text.toString())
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

        // Thanh chuyen 1.12.2 Forge <-> 1.20.1 Fabric tren dinh Shop
        val profileSwitcher = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg(ctx, "#E6FFFFFF", 9f, "#93C5FD", 1.1f)
            setPadding(px(ctx, 3), px(ctx, 3), px(ctx, 3), px(ctx, 3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(ctx, 8) }
        }
        for (prof in ShopProfile.values()) {
            val pill = TextView(ctx).apply {
                text = prof.label
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setPadding(px(ctx, 8), px(ctx, 4), px(ctx, 8), px(ctx, 4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (prof == ShopProfile.FORGE_1122) marginEnd = px(ctx, 3) }
                ModManagerUi.attachPressAnim(this)
                setOnClickListener {
                    if (currentProfile != prof) selectProfile(prof)
                }
            }
            profileButtons[prof] = pill
            profileSwitcher.addView(pill)
        }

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
                ModManagerUi.attachPressAnim(this)
                setOnClickListener { dialog.dismiss() }
            })
            addView(TextView(ctx).apply {
                text = "MOD SHOP"
                textSize = 13.5f
                setTextColor(Color.parseColor("#1E3A5F"))
                setTypeface(null, Typeface.BOLD)
                letterSpacing = 0.04f
            })
            addView(profileSwitcher)
            addView(searchBarWrap)
            addView(topModCountBadge)
        }
        root.addView(headerBar)

        val mainBody = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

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
                ModManagerUi.attachPressAnim(this)
                setOnClickListener { selectTab(tab) }
            }
            tabButtons[tab] = tv
            leftTabsCol.addView(tv)
        }
        leftTabsCol.addView(View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        if (onPickModForProfile != null || onPickMod != null || onPickModpack != null) {
            val quickImportRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            if (onPickModForProfile != null || onPickMod != null) {
                quickImportRow.addView(shopActionBtn(ctx, "+JAR", "#FFFFFF", "#1E3A5F", "#60A5FA") {
                    dialog.dismiss()
                    if (onPickModForProfile != null) onPickModForProfile(currentProfile.isModern) else onPickMod?.invoke()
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

        val charCol = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.25f)
                .apply { marginEnd = px(ctx, 8) }
            addView(skinView, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        mainBody.addView(charCol)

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
                    if (currentTab == ShopTab.BAG) renderBagTab() else loadShopTab(searchInput.text.toString())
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

        ModManagerUi.animatePanelSlideUp(ctx, root, 44, 280L)
        selectProfile(currentProfile)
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
                conn.setRequestProperty("User-Agent", "HinaLauncher/3.0 (Android)")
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

    private fun searchMods(query: String, category: String?, profile: ShopProfile): List<ModHit> {
        val facetsRaw = if (category != null) {
            "[[\"project_type:mod\"],[\"versions:${profile.mcVersion}\"],[\"categories:${profile.loader}\"],[\"categories:$category\"]]"
        } else {
            "[[\"project_type:mod\"],[\"versions:${profile.mcVersion}\"],[\"categories:${profile.loader}\"]]"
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
        profile: ShopProfile,
        projectId: String,
        projectTitle: String,
        onStatus: (String) -> Unit
    ): InstallSummary {
        val modsDir = ModManagerUi.modsDir(filesDir, profile.isModern)
        val visitedProjects = mutableSetOf<String>()
        val visitedVersions = mutableSetOf<String>()
        val mainVer = fetchBestVersion(projectId, profile)
            ?: throw IOException("Không có file .jar tương thích ${profile.label}!")

        visitedProjects.add(projectId)
        mainVer.optNonNullString("id")?.let { visitedVersions.add(it) }

        val mainFile = downloadVersionJar(mainVer, modsDir, projectTitle, onStatus)
        val depCount = installRequiredDependencies(
            mainVer, profile, modsDir, visitedProjects, visitedVersions, 1, onStatus
        )
        return InstallSummary(mainFile, depCount)
    }

    private fun installRequiredDependencies(
        versionObj: JSONObject,
        profile: ShopProfile,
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
                    fetchBestVersion(depProjId, profile)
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
                count += installRequiredDependencies(
                    resolvedVer, profile, modsDir, visitedProjects, visitedVersions, depth + 1, onStatus
                )
            } catch (e: Exception) {
                HinaLogger.log("MODRINTH", "Lỗi tải mod phụ: ${e.message}")
            }
        }
        return count
    }

    private fun fetchBestVersion(projectId: String, profile: ShopProfile): JSONObject? {
        val loaders = URLEncoder.encode("[\"${profile.loader}\"]", "UTF-8")
        val gv = URLEncoder.encode("[\"${profile.mcVersion}\"]", "UTF-8")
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
        conn.setRequestProperty("User-Agent", "HinaLauncher/3.0 (Android)")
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
        conn.setRequestProperty("User-Agent", "HinaLauncher/3.0 (Android)")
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
        textSize = 10f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Color.parseColor(textHex))
        setTypeface(null, Typeface.BOLD)
        background = cardBg(ctx, fillHex, 8f, strokeHex, 1.2f)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(px(ctx, 7), 0, px(ctx, 7), 0)
        ModManagerUi.attachPressAnim(this)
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

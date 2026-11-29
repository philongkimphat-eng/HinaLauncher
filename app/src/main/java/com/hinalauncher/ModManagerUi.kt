package com.hinalauncher

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

internal object ModManagerUi {

    fun modsDir(filesDir: File) = File(filesDir, "minecraft/mods").apply { mkdirs() }
    fun packsDir(filesDir: File) = File(filesDir, "minecraft/resourcepacks").apply { mkdirs() }
    fun savesDir(filesDir: File) = File(filesDir, "minecraft/saves").apply { mkdirs() }

    private fun listAllModFiles(filesDir: File): List<File> {
        val root = modsDir(filesDir)
        return root.walkTopDown()
            .filter { it.isFile && (it.name.endsWith(".jar", true) || it.name.endsWith(".jar.disabled", true)) }
            .sortedBy { it.name.lowercase(Locale.US) }
            .toList()
    }

    fun countActiveMods(filesDir: File): Int {
        return listAllModFiles(filesDir).count { it.name.endsWith(".jar", true) }
    }

    fun countTotalMods(filesDir: File): Int {
        return listAllModFiles(filesDir).size
    }

    fun countResourcePacks(filesDir: File): Int {
        return packsDir(filesDir).listFiles()?.count {
            it.name.endsWith(".zip", true) || it.isDirectory
        } ?: 0
    }

    fun countWorlds(filesDir: File): Int {
        return savesDir(filesDir).listFiles()?.count { it.isDirectory } ?: 0
    }

    fun importFileFromUri(
        context: Context,
        uri: Uri,
        targetDir: File,
        requiredExt: String,
        fallbackPrefix: String
    ): File {
        targetDir.mkdirs()
        var name = queryFileName(context, uri) ?: "${fallbackPrefix}_${System.currentTimeMillis()}$requiredExt"
        name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (!name.lowercase(Locale.US).endsWith(requiredExt.lowercase(Locale.US))) {
            throw IllegalArgumentException("Tệp phải có đuôi $requiredExt (đã chọn: $name)")
        }
        val dest = File(targetDir, name)
        context.contentResolver.openInputStream(uri)?.use { inp ->
            FileOutputStream(dest).use { out -> inp.copyTo(out) }
        } ?: throw IllegalStateException("Không đọc được tệp từ bộ nhớ máy.")
        return dest
    }

    private fun queryFileName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun showModsDialog(
        ctx: Context,
        filesDir: File,
        isForgeInstalled: Boolean,
        onOpenModrinth: () -> Unit,
        onPickMod: () -> Unit,
        onPickModpack: () -> Unit,
        onForgeAction: () -> Unit,
        onChanged: () -> Unit
    ) {
        lateinit var dialog: AlertDialog
        val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val countLabel = makeLabel(ctx, "", 11.5f, "#94A3B8")

        fun rebuildList() {
            listBox.removeAllViews()
            val files = listAllModFiles(filesDir)
            val enabledCount = files.count { it.name.endsWith(".jar", true) }
            val forgeTag = if (isForgeInstalled) "Forge 1.12.2: Đã cài" else "Forge 1.12.2: Chưa cài"
            countLabel.text = "Đang bật: $enabledCount / ${files.size} mod  •  $forgeTag"

            if (files.isEmpty()) {
                listBox.addView(makeLabel(
                    ctx,
                    "Chưa có tệp mod (.jar) nào.\n\n• Bấm \"TÌM MOD (MODRINTH)\" để tải trực tiếp mod chuẩn Forge 1.12.2 kèm mod phụ.\n• Hoặc bấm \"+ MODPACK\" / \"+ MOD (.JAR)\" để nhập từ bộ nhớ máy.",
                    11.5f,
                    "#CBD5E1"
                ).apply { setPadding(px(ctx, 4), px(ctx, 8), px(ctx, 4), px(ctx, 8)) })
                return
            }

            for (f in files) {
                val isEnabled = f.name.endsWith(".jar", true)
                val displayName = f.name.removeSuffix(".disabled")
                val kb = (f.length() / 1024L).coerceAtLeast(1L)

                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = boxBg(ctx, if (isEnabled) "#CC0F291E" else "#B3171E2C", 10f, if (isEnabled) "#804ADE80" else "#5564748B")
                    setPadding(px(ctx, 10), px(ctx, 7), px(ctx, 8), px(ctx, 7))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 5) }
                }

                val infoCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(makeLabel(ctx, displayName, 12f, if (isEnabled) "#FFFFFF" else "#94A3B8", true).apply { maxLines = 1 })
                    addView(makeLabel(ctx, if (isEnabled) "● Đang bật • $kb KB" else "○ Đã tắt • $kb KB", 10f, if (isEnabled) "#86EFAC" else "#94A3B8"))
                }
                row.addView(infoCol)

                row.addView(smallBtn(ctx, if (isEnabled) "TẮT" else "BẬT", if (isEnabled) "#334155" else "#166534") {
                    val target = if (isEnabled) File(f.parentFile, "${f.name}.disabled") else File(f.parentFile, displayName)
                    if (f.renameTo(target)) {
                        rebuildList()
                        onChanged()
                    }
                })
                row.addView(smallBtn(ctx, "XÓA", "#991B1B") {
                    if (f.delete()) {
                        rebuildList()
                        onChanged()
                    }
                })
                listBox.addView(row)
            }
        }

        val forgeBtnText = if (isForgeInstalled) "DÙNG FORGE 1.12.2 ✓" else "CÀI FORGE 1.12.2"
        val forgeBtnFill = if (isForgeInstalled) "#0F4C5C" else "#1E3A5F"
        val forgeBtnStroke = if (isForgeInstalled) "#4ADE80" else "#60A5FA"

        val root = dialogShell(ctx, "KHO MOD & MODPACK • FORGE 1.12.2", "#4ADE80").apply {
            addView(countLabel.apply { setPadding(0, px(ctx, 1), 0, px(ctx, 6)) })

            addView(actionBtn(ctx, "TÌM & TẢI MOD TRỰC TIẾP (MODRINTH 1.12.2)", "#065F46", "#34D399") {
                dialog.dismiss()
                onOpenModrinth()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 35))
                    .apply { bottomMargin = px(ctx, 6) }
            })

            val row1 = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 6) }
                addView(actionBtn(ctx, "+ MOD (.JAR)", "#2E7D32", "#66BB6A") {
                    dialog.dismiss()
                    onPickMod()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 33), 1f).apply { marginEnd = px(ctx, 6) }
                })
                addView(actionBtn(ctx, "+ MODPACK (.MRPACK/.ZIP)", "#7C2D12", "#FB923C") {
                    dialog.dismiss()
                    onPickModpack()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 33), 1.35f)
                })
            }
            addView(row1)

            val row2 = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 7) }
                addView(actionBtn(ctx, forgeBtnText, forgeBtnFill, forgeBtnStroke) {
                    dialog.dismiss()
                    onForgeAction()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 1.35f).apply { marginEnd = px(ctx, 6) }
                })
                addView(actionBtn(ctx, "DỌN KHO MOD", "#7F1D1D", "#F87171") {
                    AlertDialog.Builder(ctx)
                        .setTitle("Xóa toàn bộ mod?")
                        .setMessage("Thao tác này chỉ xóa tất cả tệp mod trong minecraft/mods và giữ nguyên thế giới (saves) của bạn.")
                        .setPositiveButton("XÓA HẾT") { _, _ ->
                            listAllModFiles(filesDir).forEach { it.delete() }
                            rebuildList()
                            onChanged()
                        }
                        .setNegativeButton("HỦY", null)
                        .show()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 32), 1f)
                })
            }
            addView(row2)

            val scroll = ScrollView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 118))
                addView(listBox)
            }
            addView(scroll)

            addView(actionBtn(ctx, "ĐÓNG", "#334155", "#94A3B8") { dialog.dismiss() }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 33))
                    .apply { topMargin = px(ctx, 7) }
            })
        }

        rebuildList()
        dialog = showStyledDialog(ctx, root)
    }

    fun showPacksAndWorldsDialog(
        ctx: Context,
        filesDir: File,
        onPickPack: () -> Unit,
        onImportWorld: () -> Unit,
        onExportWorld: (File) -> Unit,
        onChanged: () -> Unit
    ) {
        lateinit var dialog: AlertDialog
        val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        fun rebuild() {
            listBox.removeAllViews()
            val packs = packsDir(filesDir).listFiles()?.sortedBy { it.name.lowercase(Locale.US) } ?: emptyList()
            val worlds = savesDir(filesDir).listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase(Locale.US) } ?: emptyList()

            listBox.addView(makeLabel(ctx, "THẾ GIỚI ĐÃ LƯU (${worlds.size}) • SAO LƯU / KHÔI PHỤC", 11f, "#38BDF8", true).apply {
                setPadding(0, 0, 0, px(ctx, 6))
            })
            if (worlds.isEmpty()) {
                listBox.addView(makeLabel(ctx, "Chưa có thế giới nào trong minecraft/saves.", 11.5f, "#94A3B8").apply {
                    setPadding(0, 0, 0, px(ctx, 10))
                })
            } else {
                for (w in worlds) {
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        background = boxBg(ctx, "#B3102033", 8f, "#6638BDF8")
                        setPadding(px(ctx, 10), px(ctx, 6), px(ctx, 8), px(ctx, 6))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = px(ctx, 5) }
                        addView(makeLabel(ctx, w.name, 12f, "#FFFFFF", true).apply {
                            maxLines = 1
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        addView(smallBtn(ctx, "SAO LƯU", "#0369A1") {
                            dialog.dismiss()
                            onExportWorld(w)
                        })
                        addView(smallBtn(ctx, "XÓA", "#991B1B") {
                            AlertDialog.Builder(ctx)
                                .setTitle("Xóa thế giới \"${w.name}\"?")
                                .setMessage("Hành động này sẽ xóa vĩnh viễn bản đồ này (nên bấm SAO LƯU ra tệp .zip trước nếu cần giữ lại).")
                                .setPositiveButton("XÓA") { _, _ ->
                                    w.deleteRecursively()
                                    rebuild()
                                    onChanged()
                                }
                                .setNegativeButton("HỦY", null)
                                .show()
                        })
                    }
                    listBox.addView(row)
                }
            }

            listBox.addView(makeLabel(ctx, "GÓI TÀI NGUYÊN / TEXTURE PACK (${packs.size})", 11f, "#86EFAC", true).apply {
                setPadding(0, px(ctx, 8), 0, px(ctx, 6))
            })
            if (packs.isEmpty()) {
                listBox.addView(makeLabel(ctx, "Chưa có Resource Pack (.zip) nào.", 11.5f, "#94A3B8"))
            } else {
                for (p in packs) {
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        background = boxBg(ctx, "#B3131C2B", 8f, "#5564748B")
                        setPadding(px(ctx, 10), px(ctx, 6), px(ctx, 8), px(ctx, 6))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = px(ctx, 5) }
                        addView(makeLabel(ctx, p.name, 12f, "#FFFFFF").apply {
                            maxLines = 1
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        addView(smallBtn(ctx, "XÓA", "#991B1B") {
                            p.deleteRecursively()
                            rebuild()
                            onChanged()
                        })
                    }
                    listBox.addView(row)
                }
            }
        }

        val root = dialogShell(ctx, "TÀI NGUYÊN & THẾ GIỚI", "#38BDF8").apply {
            val topActions = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 9) }
                addView(actionBtn(ctx, "+ NHẬP MAP (.ZIP)", "#2E7D32", "#4ADE80") {
                    dialog.dismiss()
                    onImportWorld()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 1f).apply { marginEnd = px(ctx, 6) }
                })
                addView(actionBtn(ctx, "+ RESOURCE PACK", "#0369A1", "#38BDF8") {
                    dialog.dismiss()
                    onPickPack()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 1f)
                })
            }
            addView(topActions)

            addView(ScrollView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 165))
                addView(listBox)
            })
            addView(actionBtn(ctx, "ĐÓNG", "#334155", "#94A3B8") { dialog.dismiss() }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 34))
                    .apply { topMargin = px(ctx, 8) }
            })
        }

        rebuild()
        dialog = showStyledDialog(ctx, root)
    }

    fun dialogShell(ctx: Context, title: String, accentHex: String) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = boxBg(ctx, "#F20B1220", 16f, accentHex)
        setPadding(px(ctx, 16), px(ctx, 12), px(ctx, 16), px(ctx, 12))
        addView(makeLabel(ctx, title, 13.5f, accentHex, true).apply {
            letterSpacing = 0.06f
            setPadding(0, 0, 0, px(ctx, 6))
        })
    }

    fun showStyledDialog(ctx: Context, content: LinearLayout): AlertDialog {
        return AlertDialog.Builder(ctx).setView(content).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            show()
        }
    }

    fun makeLabel(ctx: Context, text: String, sp: Float, hex: String, bold: Boolean = false) = TextView(ctx).apply {
        this.text = text
        textSize = sp
        setTextColor(Color.parseColor(hex))
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    fun boxBg(ctx: Context, fillHex: String, radiusDp: Float, strokeHex: String) = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        cornerRadius = radiusDp * ctx.resources.displayMetrics.density
        setStroke((1.2f * ctx.resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
    }

    fun actionBtn(ctx: Context, label: String, fillHex: String, strokeHex: String, onClick: () -> Unit) = Button(ctx).apply {
        text = label; textSize = 11f; setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = boxBg(ctx, fillHex, 10f, strokeHex)
        backgroundTintList = null
        setPadding(px(ctx, 8), 0, px(ctx, 8), 0)
        setOnClickListener { onClick() }
    }

    private fun smallBtn(ctx: Context, label: String, fillHex: String, onClick: () -> Unit) = Button(ctx).apply {
        text = label; textSize = 10f; setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = boxBg(ctx, fillHex, 8f, "#66FFFFFF")
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(px(ctx, 8), 0, px(ctx, 8), 0)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(ctx, 28))
            .apply { marginStart = px(ctx, 5) }
        setOnClickListener { onClick() }
    }

    private fun px(ctx: Context, dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
}

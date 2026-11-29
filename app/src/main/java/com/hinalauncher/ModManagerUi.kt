package com.hinalauncher

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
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

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressAnim(v: View) {
        v.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.animate().cancel()
                    view.animate()
                        .scaleX(0.94f)
                        .scaleY(0.94f)
                        .setDuration(80L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.animate().cancel()
                    view.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(180L)
                        .setInterpolator(OvershootInterpolator(1.6f))
                        .start()
                }
            }
            false
        }
    }

    fun animatePanelSlideUp(ctx: Context, view: View, distanceDp: Int = 46, durationMs: Long = 270L) {
        val dy = distanceDp * ctx.resources.displayMetrics.density
        view.translationY = dy
        view.alpha = 0f
        view.scaleX = 0.96f
        view.scaleY = 0.96f
        view.animate()
            .translationY(0f)
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(durationMs)
            .setInterpolator(DecelerateInterpolator(2.2f))
            .start()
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
        ModrinthBrowserUi.showShopHub(
            ctx = ctx,
            filesDir = filesDir,
            isForgeInstalled = isForgeInstalled,
            startInBag = false,
            onPickMod = onPickMod,
            onPickModpack = onPickModpack,
            onForgeAction = onForgeAction,
            onChanged = onChanged
        )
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
            animatePanelSlideUp(ctx, content, 48, 260L)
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
        attachPressAnim(this)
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
        attachPressAnim(this)
        setOnClickListener { onClick() }
    }

    private fun px(ctx: Context, dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
}

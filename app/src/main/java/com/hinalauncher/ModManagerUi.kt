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
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

internal object ModManagerUi {

    private fun rootFolder(filesDir: File, isModern: Boolean): File {
        val name = if (isModern) "minecraft_fabric_1201" else "minecraft"
        return File(filesDir, name).apply { mkdirs() }
    }

    fun modsDir(filesDir: File, isModern: Boolean = false) =
        File(rootFolder(filesDir, isModern), "mods").apply { mkdirs() }

    fun packsDir(filesDir: File, isModern: Boolean = false) =
        File(rootFolder(filesDir, isModern), "resourcepacks").apply { mkdirs() }

    fun savesDir(filesDir: File, isModern: Boolean = false) =
        File(rootFolder(filesDir, isModern), "saves").apply { mkdirs() }

    private fun listAllModFiles(filesDir: File, isModern: Boolean = false): List<File> {
        val root = modsDir(filesDir, isModern)
        return root.walkTopDown()
            .filter { it.isFile && (it.name.endsWith(".jar", true) || it.name.endsWith(".jar.disabled", true)) }
            .sortedBy { it.name.lowercase(Locale.US) }
            .toList()
    }

    fun countActiveMods(filesDir: File, isModern: Boolean = false): Int {
        return listAllModFiles(filesDir, isModern).count { it.name.endsWith(".jar", true) }
    }

    fun countTotalMods(filesDir: File, isModern: Boolean = false): Int {
        return listAllModFiles(filesDir, isModern).size
    }

    fun countResourcePacks(filesDir: File, isModern: Boolean = false): Int {
        return packsDir(filesDir, isModern).listFiles()?.count {
            it.name.endsWith(".zip", true) || it.isDirectory
        } ?: 0
    }

    fun countWorlds(filesDir: File, isModern: Boolean = false): Int {
        return savesDir(filesDir, isModern).listFiles()?.count { it.isDirectory } ?: 0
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
        onChanged: () -> Unit,
        isFabricInstalled: Boolean = FabricInstaller.isInstalled(filesDir),
        initialFabricMode: Boolean = false,
        onPickModForProfile: ((isModern: Boolean) -> Unit)? = null,
        onFabricAction: (() -> Unit)? = null,
        onDismissed: () -> Unit = {}
    ) {
        ModrinthBrowserUi.showShopHub(
            ctx = ctx,
            filesDir = filesDir,
            isForgeInstalled = isForgeInstalled,
            isFabricInstalled = isFabricInstalled,
            initialFabricMode = initialFabricMode,
            startInBag = false,
            onPickMod = onPickMod,
            onPickModForProfile = onPickModForProfile,
            onPickModpack = onPickModpack,
            onForgeAction = onForgeAction,
            onFabricAction = onFabricAction,
            onChanged = onChanged,
            onDismissed = onDismissed
        )
    }

    fun showPacksAndWorldsDialog(
        ctx: Context,
        filesDir: File,
        onPickPack: () -> Unit,
        onImportWorld: () -> Unit,
        onExportWorld: (File) -> Unit,
        onChanged: () -> Unit,
        onDismissed: () -> Unit = {},
        initialModern: Boolean = false,
        onPickPackForProfile: ((isModern: Boolean) -> Unit)? = null,
        onImportWorldForProfile: ((isModern: Boolean) -> Unit)? = null
    ) {
        GameHubScreens.showWorldsAndPacksHub(
            ctx = ctx,
            filesDir = filesDir,
            initialModern = initialModern,
            onPickPack = onPickPack,
            onPickPackForProfile = onPickPackForProfile,
            onImportWorld = onImportWorld,
            onImportWorldForProfile = onImportWorldForProfile,
            onExportWorld = onExportWorld,
            onChanged = onChanged,
            onDismissed = onDismissed
        )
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

    private fun px(ctx: Context, dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
}

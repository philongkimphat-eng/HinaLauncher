package com.hinalauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipFile

class GameFolderActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_GAME_DIR = "extra_game_dir"
        private const val REQ_IMPORT_FILES = 7101
        private const val REQ_IMPORT_ZIP = 7102
        private val EDITABLE_EXTS = setOf(
            "json", "txt", "toml", "cfg", "properties", "lua", "mcmeta", "yml", "yaml", "ini", "log"
        )
    }

    private lateinit var gameRoots: List<File>
    private lateinit var rootDir: File
    private lateinit var currentDir: File

    private lateinit var instanceRow: LinearLayout
    private lateinit var pathLabel: TextView
    private lateinit var statusLabel: TextView
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()

        gameRoots = discoverGameRoots()
        val requestedPath = intent.getStringExtra(EXTRA_GAME_DIR)
        val requestedFile = requestedPath?.let { File(it) }
        rootDir = when {
            requestedFile != null -> {
                requestedFile.mkdirs()
                if (gameRoots.none { it.absolutePath == requestedFile.absolutePath }) {
                    gameRoots = listOf(requestedFile) + gameRoots
                }
                requestedFile
            }
            else -> gameRoots.first()
        }
        currentDir = rootDir

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1120"))
            setPadding(px(12), px(10), px(12), px(10))
        }

        // Thanh tieu de + cac nut thao tac chinh
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, px(8))
        }
        topBar.addView(makeActionBtn("‹ ĐÓNG", "#334155") { finish() })

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(10), 0, px(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "THƯ MỤC GAME • QUẢN LÝ TỆP MOD"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        pathLabel = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#38BDF8"))
            isSingleLine = true
        }
        titleCol.addView(pathLabel)
        topBar.addView(titleCol)

        topBar.addView(makeActionBtn("+ NHẬP TỆP", "#0284C7") { pickFilesToImport() })
        topBar.addView(makeActionBtn("+ BUNG ZIP", "#059669") { pickZipToExtract() })
        topBar.addView(makeActionBtn("+ THƯ MỤC", "#475569") { showCreateFolderDialog() })
        root.addView(topBar)

        // Thanh chon phien ban game (neu co tu 2 thu muc game tro len)
        instanceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val instanceScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(instanceRow)
            setPadding(0, 0, 0, px(6))
        }
        root.addView(instanceScroll)

        // Thanh loi tat nhanh toi cac thu muc mod pho bien
        val shortcutsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val shortcuts = listOf(
            "Gốc" to "",
            "Figura (Avatars)" to "figura/avatars",
            "CPM (Models)" to "player_models",
            "Mods" to "mods",
            "Config" to "config",
            "Resourcepacks" to "resourcepacks",
            "Saves (Map)" to "saves",
            "Schematics" to "schematics"
        )
        for ((label, rel) in shortcuts) {
            shortcutsRow.addView(makeChipBtn(label, "#1E293B", "#38BDF8") {
                val target = if (rel.isEmpty()) rootDir else File(rootDir, rel)
                if (!target.exists()) target.mkdirs()
                currentDir = target
                refreshList()
            })
        }
        val shortcutScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(shortcutsRow)
            setPadding(0, 0, 0, px(8))
        }
        root.addView(shortcutScroll)

        // Danh sach thu muc va tep
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(4), px(4), px(4), px(4))
        }
        val scroll = ScrollView(this).apply {
            background = pillBg("#0F172A", 12f, "#334155")
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(listContainer)
        }
        root.addView(scroll)

        // Dong huong dan nhanh phia duoi
        statusLabel = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(px(4), px(6), px(4), 0)
        }
        root.addView(statusLabel)

        setContentView(root)
        rebuildInstanceChips()
        refreshList()
    }

    private fun discoverGameRoots(): List<File> {
        val found = filesDir.listFiles { f ->
            f.isDirectory && f.name.lowercase(Locale.US).startsWith("minecraft")
        }?.sortedBy { dir ->
            when {
                dir.name.contains("1201") || dir.name.contains("fabric") -> 0
                dir.name.contains("1122") || dir.name.contains("forge") -> 1
                else -> 2
            }
        }?.toMutableList() ?: mutableListOf()

        if (found.isEmpty()) {
            val def = File(filesDir, "minecraft_fabric_1201").apply { mkdirs() }
            found.add(def)
        }
        return found
    }

    private fun friendlyRootName(dir: File): String {
        val n = dir.name.lowercase(Locale.US)
        return when {
            n.contains("fabric") && n.contains("1201") -> "Fabric 1.20.1"
            n.contains("forge") && n.contains("1122") -> "Forge 1.12.2"
            n == "minecraft" -> "Vanilla"
            else -> dir.name.removePrefix("minecraft_")
        }
    }

    private fun rebuildInstanceChips() {
        instanceRow.removeAllViews()
        if (gameRoots.size <= 1) {
            (instanceRow.parent as? View)?.visibility = View.GONE
            return
        }
        (instanceRow.parent as? View)?.visibility = View.VISIBLE
        instanceRow.addView(TextView(this).apply {
            text = "Phiên bản: "
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
        })
        for (dir in gameRoots) {
            val selected = dir.absolutePath == rootDir.absolutePath
            val bg = if (selected) "#0284C7" else "#1E293B"
            val stroke = if (selected) "#7DD3FC" else "#334155"
            instanceRow.addView(makeChipBtn(friendlyRootName(dir), bg, stroke) {
                rootDir = dir
                currentDir = dir
                rebuildInstanceChips()
                refreshList()
            })
        }
    }

    private fun refreshList() {
        val rel = currentDir.absolutePath.removePrefix(rootDir.absolutePath).trimStart('/')
        pathLabel.text = if (rel.isEmpty()) {
            "${friendlyRootName(rootDir)} / (Gốc)"
        } else {
            "${friendlyRootName(rootDir)} / $rel"
        }

        listContainer.removeAllViews()

        if (currentDir.absolutePath != rootDir.absolutePath) {
            val parent = currentDir.parentFile
            if (parent != null && parent.absolutePath.startsWith(rootDir.absolutePath)) {
                listContainer.addView(makeUpRow(parent))
            }
        }

        val items = currentDir.listFiles()
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
            ?: emptyList()

        if (items.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Thư mục này đang trống.\nBấm \"+ NHẬP TỆP\" để thêm file lẻ hoặc \"+ BUNG ZIP\" để giải nén gói model (như Figura .zip) trực tiếp vào đây."
                textSize = 12f
                setTextColor(Color.parseColor("#64748B"))
                gravity = Gravity.CENTER
                setPadding(px(16), px(28), px(16), px(28))
            })
        } else {
            for (item in items) {
                listContainer.addView(makeFileRow(item))
            }
        }

        val folderCount = items.count { it.isDirectory }
        val fileCount = items.size - folderCount
        statusLabel.text = "Đang xem: $folderCount thư mục, $fileCount tệp • Mẹo: Với Figura, bấm lối tắt \"Figura (Avatars)\" rồi bấm \"+ BUNG ZIP\"."
    }

    private fun makeUpRow(parent: File): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg("#1E293B", 8f, "#334155")
            setPadding(px(12), px(9), px(12), px(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(px(4), px(3), px(4), px(3)) }
            addView(TextView(this@GameFolderActivity).apply {
                text = "⬆  ..  (Quay lại thư mục cha)"
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#7DD3FC"))
            })
            setOnClickListener {
                currentDir = parent
                refreshList()
            }
        }
    }

    private fun makeFileRow(file: File): View {
        val isDir = file.isDirectory
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg(if (isDir) "#172554" else "#1E293B", 8f, "#334155")
            setPadding(px(10), px(8), px(8), px(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(px(4), px(3), px(4), px(3)) }
        }

        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        infoCol.addView(TextView(this).apply {
            text = (if (isDir) "📁  " else "📄  ") + file.name
            textSize = 12.5f
            setTypeface(null, if (isDir) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(Color.parseColor(if (isDir) "#F8FAFC" else "#E2E8F0"))
        })
        infoCol.addView(TextView(this).apply {
            text = if (isDir) {
                val count = file.listFiles()?.size ?: 0
                "$count mục bên trong • Chạm để mở"
            } else {
                formatSize(file.length())
            }
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
        })
        infoCol.setOnClickListener {
            if (isDir) {
                currentDir = file
                refreshList()
            } else {
                onFileTapped(file)
            }
        }
        row.addView(infoCol)

        row.addView(makeSmallRowBtn("ĐỔI TÊN", "#334155") { showRenameDialog(file) })
        row.addView(makeSmallRowBtn("XÓA", "#991B1B") { showDeleteDialog(file) })
        return row
    }

    private fun onFileTapped(file: File) {
        val ext = file.extension.lowercase(Locale.US)
        if (ext in EDITABLE_EXTS && file.length() <= 256 * 1024L) {
            showTextEditorDialog(file)
        } else {
            AlertDialog.Builder(this)
                .setTitle(file.name)
                .setMessage("Kích thước: ${formatSize(file.length())}\nĐường dẫn: ${file.absolutePath}")
                .setPositiveButton("ĐÓNG", null)
                .setNeutralButton("ĐỔI TÊN") { _, _ -> showRenameDialog(file) }
                .setNegativeButton("XÓA") { _, _ -> showDeleteDialog(file) }
                .setOnDismissListener { enableImmersiveMode() }
                .show()
        }
    }

    private fun showTextEditorDialog(file: File) {
        val content = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            Toast.makeText(this, "Không đọc được tệp: ${e.message}", Toast.LENGTH_SHORT).show()
            return
        }
        val editor = EditText(this).apply {
            setText(content)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setMinLines(8)
            setMaxLines(14)
        }
        AlertDialog.Builder(this)
            .setTitle("Xem / Sửa: ${file.name}")
            .setView(editor)
            .setPositiveButton("LƯU") { _, _ ->
                try {
                    file.writeText(editor.text.toString(), Charsets.UTF_8)
                    Toast.makeText(this, "Đã lưu ${file.name}", Toast.LENGTH_SHORT).show()
                    refreshList()
                } catch (e: Exception) {
                    Toast.makeText(this, "Lỗi lưu tệp: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("ĐÓNG", null)
            .setOnDismissListener { enableImmersiveMode() }
            .show()
    }

    private fun showCreateFolderDialog() {
        val input = EditText(this).apply {
            hint = "Ví dụ: my_avatar hoặc custom"
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("Tạo thư mục mới")
            .setView(input)
            .setPositiveButton("TẠO") { _, _ ->
                val name = sanitizeName(input.text.toString().trim())
                if (name.isEmpty()) return@setPositiveButton
                val folder = File(currentDir, name)
                if (folder.exists()) {
                    Toast.makeText(this, "Tên '$name' đã tồn tại!", Toast.LENGTH_SHORT).show()
                } else if (folder.mkdirs()) {
                    refreshList()
                } else {
                    Toast.makeText(this, "Không tạo được thư mục '$name'", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("HỦY", null)
            .setOnDismissListener { enableImmersiveMode() }
            .show()
    }

    private fun showRenameDialog(file: File) {
        val input = EditText(this).apply {
            setText(file.name)
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("Đổi tên: ${file.name}")
            .setView(input)
            .setPositiveButton("LƯU") { _, _ ->
                val newName = sanitizeName(input.text.toString().trim())
                if (newName.isEmpty() || newName == file.name) return@setPositiveButton
                val target = File(currentDir, newName)
                if (target.exists()) {
                    Toast.makeText(this, "Tên '$newName' đã tồn tại!", Toast.LENGTH_SHORT).show()
                } else if (file.renameTo(target)) {
                    refreshList()
                } else {
                    Toast.makeText(this, "Đổi tên thất bại!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("HỦY", null)
            .setOnDismissListener { enableImmersiveMode() }
            .show()
    }

    private fun showDeleteDialog(file: File) {
        val kind = if (file.isDirectory) "thư mục (và toàn bộ tệp bên trong)" else "tệp"
        AlertDialog.Builder(this)
            .setTitle("Xác nhận xóa")
            .setMessage("Bạn có chắc muốn xóa $kind:\n${file.name}?")
            .setPositiveButton("XÓA") { _, _ ->
                val ok = if (file.isDirectory) file.deleteRecursively() else file.delete()
                Toast.makeText(this, if (ok) "Đã xóa ${file.name}" else "Không xóa được!", Toast.LENGTH_SHORT).show()
                refreshList()
            }
            .setNegativeButton("HỦY", null)
            .setOnDismissListener { enableImmersiveMode() }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun pickFilesToImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, REQ_IMPORT_FILES)
    }

    @Suppress("DEPRECATION")
    private fun pickZipToExtract() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQ_IMPORT_ZIP)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        enableImmersiveMode()
        if (resultCode != Activity.RESULT_OK || data == null) return

        when (requestCode) {
            REQ_IMPORT_FILES -> {
                val uris = mutableListOf<Uri>()
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i)?.uri?.let { uris.add(it) }
                    }
                } else {
                    data.data?.let { uris.add(it) }
                }
                if (uris.isNotEmpty()) importFileUris(uris)
            }
            REQ_IMPORT_ZIP -> {
                val uri = data.data ?: return
                extractZipUri(uri)
            }
        }
    }

    private fun importFileUris(uris: List<Uri>) {
        val destDir = currentDir
        statusLabel.text = "Đang chép ${uris.size} tệp vào ${destDir.name}..."
        Thread {
            var ok = 0
            var lastErr: String? = null
            for (uri in uris) {
                try {
                    val name = sanitizeName(queryDisplayName(uri) ?: "file_${System.currentTimeMillis()}")
                    val out = File(destDir, name)
                    contentResolver.openInputStream(uri)?.use { inp ->
                        FileOutputStream(out).use { fos -> inp.copyTo(fos) }
                    } ?: throw IllegalStateException("Không mở được tệp nguồn")
                    ok++
                } catch (e: Exception) {
                    lastErr = e.message
                }
            }
            runOnUiThread {
                val msg = if (lastErr == null) {
                    "Đã thêm $ok tệp vào ${destDir.name}!"
                } else {
                    "Đã chép $ok/${uris.size} tệp (lỗi: $lastErr)"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                refreshList()
            }
        }.start()
    }

    private fun extractZipUri(uri: Uri) {
        val destDir = currentDir
        val zipName = sanitizeName(queryDisplayName(uri) ?: "pack.zip")
        statusLabel.text = "Đang giải nén $zipName..."
        Thread {
            val tmpZip = File(cacheDir, "hina_import_${System.currentTimeMillis()}.zip")
            try {
                contentResolver.openInputStream(uri)?.use { inp ->
                    FileOutputStream(tmpZip).use { fos -> inp.copyTo(fos) }
                } ?: throw IllegalStateException("Không đọc được tệp ZIP")

                var extractedFiles = 0
                var targetLabel = destDir.name

                ZipFile(tmpZip).use { zf ->
                    val entries = zf.entries().toList().filter { e ->
                        val n = e.name.trimStart('/')
                        n.isNotEmpty() && !n.startsWith("__MACOSX/") &&
                            !n.endsWith("/.DS_Store") && n != ".DS_Store"
                    }
                    if (entries.isEmpty()) throw IllegalStateException("Tệp ZIP trống!")

                    val topDirs = LinkedHashSet<String>()
                    var hasRootFile = false
                    for (e in entries) {
                        val clean = e.name.trimStart('/').removePrefix("./")
                        if (clean.isEmpty()) continue
                        val slash = clean.indexOf('/')
                        if (slash == -1) {
                            if (!e.isDirectory) hasRootFile = true else topDirs.add(clean)
                        } else {
                            topDirs.add(clean.substring(0, slash))
                        }
                    }

                    // Neu file nam thang ngoai goc ZIP (vi du avatar.json), tu boc vao thu muc con cung ten ZIP
                    val extractRoot = if (!hasRootFile && topDirs.size == 1) {
                        targetLabel = topDirs.first()
                        destDir
                    } else {
                        val base = zipName.replace(Regex("\\.zip$", RegexOption.IGNORE_CASE), "")
                            .ifBlank { "pack_${System.currentTimeMillis()}" }
                        targetLabel = base
                        File(destDir, base).apply { mkdirs() }
                    }

                    val destCanon = extractRoot.canonicalPath
                    for (e in entries) {
                        val clean = e.name.trimStart('/').removePrefix("./")
                        if (clean.isEmpty()) continue
                        val out = File(extractRoot, clean)
                        val canon = out.canonicalPath
                        if (canon != destCanon && !canon.startsWith(destCanon + File.separator)) continue
                        if (e.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            zf.getInputStream(e).use { inp ->
                                FileOutputStream(out).use { fos -> inp.copyTo(fos) }
                            }
                            extractedFiles++
                        }
                    }
                }

                runOnUiThread {
                    Toast.makeText(
                        this,
                        "Đã giải nén $extractedFiles tệp vào '$targetLabel'!",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshList()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Lỗi giải nén ZIP: ${e.message}", Toast.LENGTH_LONG).show()
                    refreshList()
                }
            } finally {
                tmpZip.delete()
            }
        }.start()
    }

    private fun queryDisplayName(uri: Uri): String? {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun sanitizeName(raw: String): String {
        return raw.replace("/", "_").replace("\\", "_").replace("..", "").trim()
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", bytes / 1048576.0)
        }
    }

    private fun makeActionBtn(label: String, bgHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = pillBg(bgHex, 8f, "#4DFFFFFF")
            backgroundTintList = null
            minWidth = 0
            minimumWidth = 0
            setPadding(px(10), 0, px(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, px(34)
            ).apply { marginStart = px(6) }
            setOnClickListener { onClick() }
        }
    }

    private fun makeChipBtn(label: String, bgHex: String, strokeHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.parseColor("#E2E8F0"))
            setTypeface(null, Typeface.BOLD)
            background = pillBg(bgHex, 14f, strokeHex)
            backgroundTintList = null
            minWidth = 0
            minimumWidth = 0
            setPadding(px(10), 0, px(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, px(30)
            ).apply { marginEnd = px(6) }
            setOnClickListener { onClick() }
        }
    }

    private fun makeSmallRowBtn(label: String, bgHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 10f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = pillBg(bgHex, 6f, "#33FFFFFF")
            backgroundTintList = null
            minWidth = 0
            minimumWidth = 0
            setPadding(px(8), 0, px(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, px(30)
            ).apply { marginStart = px(5) }
            setOnClickListener { onClick() }
        }
    }

    private fun pillBg(bgHex: String, radiusDp: Float, strokeHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = radiusDp * resources.displayMetrics.density
            setStroke(px(1), Color.parseColor(strokeHex))
        }
    }

    private fun px(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }
}

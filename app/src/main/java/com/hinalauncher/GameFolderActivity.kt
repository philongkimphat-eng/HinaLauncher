package com.hinalauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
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
        // 3★ Tím: Mod, Modpack, Model 3D, Schematic, Map core
        private val PURPLE_EXTS = setOf(
            "jar", "mrpack", "bbmodel", "cpmmodel", "obj", "gltf", "glb", "litematic", "schem", "schematic"
        )
        // 2★ Vàng: Gói nén, Script, Cấu hình JSON, Ảnh, Âm thanh
        private val GOLD_EXTS = setOf(
            "zip", "rar", "7z", "lua", "json", "mcmeta",
            "png", "jpg", "jpeg", "webp", "bmp", "gif",
            "ogg", "mp3", "wav"
        )
    }

    private enum class ItemRarity(
        val iconKey: String,
        val tileBg: String,
        val tileBorder: String
    ) {
        FOLDER("folder", "#F8FBFF", "#BAE6FD"),
        PURPLE("file_purple", "#FAF5FF", "#D8B4FE"),
        GOLD("file_gold", "#FFFBEB", "#FCD34D"),
        BLUE("file_blue", "#FFFFFF", "#E2E8F0")
    }

    private lateinit var gameRoots: List<File>
    private lateinit var rootDir: File
    private lateinit var currentDir: File

    private val backStack = mutableListOf<File>()
    private val forwardStack = mutableListOf<File>()
    private var isGridView = true

    private val iconCache = HashMap<String, Bitmap>()

    private lateinit var backBtn: TextView
    private lateinit var forwardBtn: TextView
    private lateinit var upBtn: TextView
    private lateinit var viewModeBtn: Button
    private lateinit var addressRow: LinearLayout
    private lateinit var addressScroll: HorizontalScrollView
    private lateinit var sidebarInstances: LinearLayout
    private lateinit var sidebarShortcuts: LinearLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var statusLeftLabel: TextView
    private lateinit var statusRightLabel: TextView

    private val shortcuts = listOf(
        "Gốc" to "",
        "Figura" to "figura/avatars",
        "CPM" to "player_models",
        "Mods" to "mods",
        "Config" to "config",
        "Resourcepacks" to "resourcepacks",
        "Saves" to "saves",
        "Schematics" to "schematics"
    )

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

        val desktopBackdrop = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#DDEBF9"),
                    Color.parseColor("#EEF5FC"),
                    Color.parseColor("#D6E7F8")
                )
            )
            setPadding(px(12), px(8), px(12), px(8))
        }

        val windowFrame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FAFCFF", 14f, "#7DD3FC", 1.6f)
            elevation = px(8).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        windowFrame.addView(buildWindowTitleBar())
        windowFrame.addView(buildNavigationAndAddressBar())
        windowFrame.addView(buildActionToolbar())
        windowFrame.addView(makeDivider("#CBD5E1", 1))
        windowFrame.addView(buildSplitExplorerBody())
        windowFrame.addView(makeDivider("#CBD5E1", 1))
        windowFrame.addView(buildWindowStatusBar())

        desktopBackdrop.addView(windowFrame)
        setContentView(desktopBackdrop)

        rebuildSidebar()
        refreshContent()
    }

    private fun buildWindowTitleBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = topRoundedBg("#2B3E5C", 13f)
            setPadding(px(12), px(7), px(10), px(7))
        }

        bar.addView(makeIconView(getOrCreateIcon("folder"), 22).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = px(8)
        })

        bar.addView(TextView(this).apply {
            text = "HINA EXPLORER"
            textSize = 12.5f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        bar.addView(TextView(this).apply {
            text = "THƯ MỤC GAME"
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FDE047"))
            background = cardBg("#1E293B", 6f, "#38BDF8", 1f)
            setPadding(px(7), px(2), px(7), px(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(8) }
        })

        bar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        bar.addView(makeTitleDot("#38BDF8"))
        bar.addView(makeTitleDot("#FDE047"))
        bar.addView(TextView(this).apply {
            text = "✕"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#EF4444", 7f, "#FCA5A5", 1f)
            layoutParams = LinearLayout.LayoutParams(px(28), px(24)).apply { marginStart = px(8) }
            setOnClickListener { finish() }
        })

        return bar
    }

    private fun makeTitleDot(hex: String): View = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(hex))
        }
        layoutParams = LinearLayout.LayoutParams(px(8), px(8)).apply { marginStart = px(5) }
    }

    private fun buildNavigationAndAddressBar(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#F1F5F9"))
            setPadding(px(10), px(6), px(10), px(6))
        }

        backBtn = makeNavBtn("‹") { goBackHistory() }
        forwardBtn = makeNavBtn("›") { goForwardHistory() }
        upBtn = makeNavBtn("↑") { goUpDirectory() }
        val refreshBtn = makeNavBtn("↻") { refreshContent() }

        row.addView(backBtn)
        row.addView(forwardBtn)
        row.addView(upBtn)
        row.addView(refreshBtn)

        val addressBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg("#FFFFFF", 8f, "#93C5FD", 1.2f)
            setPadding(px(8), px(2), px(4), px(2))
            layoutParams = LinearLayout.LayoutParams(0, px(30), 1f).apply { marginStart = px(6) }
        }

        addressBox.addView(makeIconView(getOrCreateIcon("folder"), 18).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = px(6)
        })

        addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        addressScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            addView(addressRow)
        }
        addressBox.addView(addressScroll)

        addressBox.addView(TextView(this).apply {
            text = "CHÉP"
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0284C7"))
            gravity = Gravity.CENTER
            background = cardBg("#E0F2FE", 6f, "#7DD3FC", 0.8f)
            setPadding(px(7), px(3), px(7), px(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(4) }
            setOnClickListener {
                val displayPath = buildWindowsPathString()
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("path", displayPath))
                Toast.makeText(this@GameFolderActivity, "Đã sao chép: $displayPath", Toast.LENGTH_SHORT).show()
            }
        })

        row.addView(addressBox)
        return row
    }

    private fun buildActionToolbar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            setPadding(px(10), px(5), px(10), px(5))
        }

        bar.addView(makeToolbarBtn("+ Nhập tệp", "#5CD2FA", "#0F2942", "#0284C7") {
            pickFilesToImport()
        })
        bar.addView(makeToolbarBtn("+ Bung ZIP", "#DCFCE7", "#166534", "#4ADE80") {
            pickZipToExtract()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(6)
        })
        bar.addView(makeToolbarBtn("+ Thư mục", "#F8FAFC", "#1E3A5F", "#94A3B8") {
            showCreateFolderDialog()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(6)
        })

        bar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        viewModeBtn = makeToolbarBtn("⊞ Lưới", "#EFF6FF", "#0369A1", "#7DD3FC") {
            isGridView = !isGridView
            updateViewModeButton()
            refreshContent()
        }
        updateViewModeButton()
        bar.addView(viewModeBtn)

        return bar
    }

    private fun updateViewModeButton() {
        viewModeBtn.text = if (isGridView) "⊞ Lưới" else "☰ Chi tiết"
    }

    private fun buildSplitExplorerBody(): LinearLayout {
        val split = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        val sidebarContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(8), px(8), px(8), px(8))
        }

        sidebarContent.addView(TextView(this).apply {
            text = "PHIÊN BẢN"
            textSize = 9.5f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#64748B"))
            setPadding(px(4), 0, 0, px(4))
        })
        sidebarInstances = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sidebarContent.addView(sidebarInstances)

        sidebarContent.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1))
                .apply { topMargin = px(7); bottomMargin = px(7) }
        })

        sidebarContent.addView(TextView(this).apply {
            text = "TRUY CẬP NHANH"
            textSize = 9.5f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#64748B"))
            setPadding(px(4), 0, 0, px(4))
        })
        sidebarShortcuts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sidebarContent.addView(sidebarShortcuts)

        val sidebarScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#F1F5F9"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.24f)
            addView(sidebarContent)
        }
        split.addView(sidebarScroll)

        split.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(px(1), ViewGroup.LayoutParams.MATCH_PARENT)
        })

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(10), px(8), px(10), px(10))
        }
        contentScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.76f)
            addView(contentContainer)
        }
        split.addView(contentScroll)

        return split
    }

    private fun buildWindowStatusBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bottomRoundedBg("#F1F5F9", 13f)
            setPadding(px(12), px(5), px(12), px(5))
        }
        statusLeftLabel = TextView(this).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusRightLabel = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#0284C7"))
            setTypeface(null, Typeface.BOLD)
        }
        bar.addView(statusLeftLabel)
        bar.addView(statusRightLabel)
        return bar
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

    private fun buildWindowsPathString(): String {
        val rel = currentDir.absolutePath.removePrefix(rootDir.absolutePath).trimStart('/')
        val base = "Hina:\\${friendlyRootName(rootDir)}"
        return if (rel.isEmpty()) base else "$base\\${rel.replace('/', '\\')}"
    }

    private fun navigateTo(target: File, pushHistory: Boolean = true) {
        if (!target.exists()) target.mkdirs()
        if (target.absolutePath == currentDir.absolutePath) {
            refreshContent()
            return
        }
        if (pushHistory) {
            backStack.add(currentDir)
            if (backStack.size > 40) backStack.removeAt(0)
            forwardStack.clear()
        }
        currentDir = target
        rebuildSidebar()
        refreshContent()
    }

    private fun switchInstance(newRoot: File) {
        if (newRoot.absolutePath == rootDir.absolutePath) {
            navigateTo(newRoot)
            return
        }
        backStack.clear()
        forwardStack.clear()
        rootDir = newRoot
        currentDir = newRoot
        rebuildSidebar()
        refreshContent()
    }

    private fun goBackHistory() {
        if (backStack.isEmpty()) return
        val prev = backStack.removeAt(backStack.lastIndex)
        forwardStack.add(currentDir)
        currentDir = prev
        rebuildSidebar()
        refreshContent()
    }

    private fun goForwardHistory() {
        if (forwardStack.isEmpty()) return
        val next = forwardStack.removeAt(forwardStack.lastIndex)
        backStack.add(currentDir)
        currentDir = next
        rebuildSidebar()
        refreshContent()
    }

    private fun goUpDirectory() {
        if (currentDir.absolutePath == rootDir.absolutePath) return
        val parent = currentDir.parentFile ?: return
        if (parent.absolutePath.startsWith(rootDir.absolutePath)) {
            navigateTo(parent)
        }
    }

    private fun rebuildAddressBar() {
        addressRow.removeAllViews()

        addressRow.addView(TextView(this).apply {
            text = "Hina:\\"
            textSize = 11.5f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#0284C7"))
            setPadding(px(2), px(2), px(2), px(2))
            setOnClickListener { navigateTo(rootDir) }
        })

        val rel = currentDir.absolutePath.removePrefix(rootDir.absolutePath).trimStart('/')
        val segments = if (rel.isEmpty()) emptyList() else rel.split('/').filter { it.isNotEmpty() }

        val isAtRoot = segments.isEmpty()
        addressRow.addView(makeAddressSegment(friendlyRootName(rootDir), isAtRoot) {
            navigateTo(rootDir)
        })

        var accDir = rootDir
        for ((idx, seg) in segments.withIndex()) {
            addressRow.addView(TextView(this).apply {
                text = "\\"
                textSize = 11.5f
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(px(2), 0, px(2), 0)
            })
            accDir = File(accDir, seg)
            val targetDir = accDir
            val isLast = idx == segments.lastIndex
            addressRow.addView(makeAddressSegment(seg, isLast) {
                navigateTo(targetDir)
            })
        }

        addressScroll.post { addressScroll.fullScroll(HorizontalScrollView.FOCUS_RIGHT) }
    }

    private fun makeAddressSegment(label: String, isLast: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11.5f
            setTypeface(Typeface.MONOSPACE, if (isLast) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(Color.parseColor(if (isLast) "#0F172A" else "#334155"))
            background = if (isLast) cardBg("#E0F2FE", 5f, "#BAE6FD", 0.8f) else null
            setPadding(px(5), px(2), px(5), px(2))
            setOnClickListener { onClick() }
        }
    }

    private fun rebuildSidebar() {
        val folderBmp = getOrCreateIcon("folder")

        sidebarInstances.removeAllViews()
        for (dir in gameRoots) {
            val active = dir.absolutePath == rootDir.absolutePath
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg(
                    if (active) "#2B3E5C" else "#FFFFFF",
                    8f,
                    if (active) "#38BDF8" else "#E2E8F0",
                    if (active) 1.3f else 1f
                )
                setPadding(px(8), px(6), px(8), px(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(4) }
                setOnClickListener { switchInstance(dir) }
            }
            item.addView(makeIconView(folderBmp, 18).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = px(6)
            })
            item.addView(TextView(this).apply {
                text = friendlyRootName(dir)
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (active) "#FDE047" else "#1E3A5F"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            sidebarInstances.addView(item)
        }

        sidebarShortcuts.removeAllViews()
        val currentRel = currentDir.absolutePath.removePrefix(rootDir.absolutePath).trimStart('/')
        for ((label, rel) in shortcuts) {
            val selected = currentRel.equals(rel, ignoreCase = true)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg(
                    if (selected) "#E0F2FE" else "#00000000",
                    7f,
                    if (selected) "#7DD3FC" else "#00000000",
                    1f
                )
                setPadding(px(7), px(5), px(6), px(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(2) }
                setOnClickListener {
                    val target = if (rel.isEmpty()) rootDir else File(rootDir, rel)
                    if (!target.exists()) target.mkdirs()
                    navigateTo(target)
                }
            }
            if (selected) {
                row.addView(View(this).apply {
                    background = cardBg("#0284C7", 2f, "#0284C7", 0.5f)
                    layoutParams = LinearLayout.LayoutParams(px(3), px(13)).apply { marginEnd = px(5) }
                })
            }
            row.addView(makeIconView(folderBmp, 17).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = px(6)
            })
            row.addView(TextView(this).apply {
                text = label
                textSize = 11f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(Color.parseColor(if (selected) "#0369A1" else "#334155"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            sidebarShortcuts.addView(row)
        }
    }

    private fun refreshContent() {
        rebuildAddressBar()
        updateNavButtonsState()
        contentContainer.removeAllViews()

        val items = currentDir.listFiles()
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
            ?: emptyList()

        if (items.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = cardBg("#F8FAFC", 12f, "#E2E8F0", 1.2f)
                setPadding(px(20), px(34), px(20), px(34))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(12) }
            }
            emptyBox.addView(makeIconView(getOrCreateIcon("folder"), 52).apply {
                alpha = 0.7f
                (layoutParams as LinearLayout.LayoutParams).bottomMargin = px(8)
            })
            emptyBox.addView(TextView(this).apply {
                text = "Thư mục này đang trống"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#334155"))
            })
            emptyBox.addView(TextView(this).apply {
                text = "Dùng thanh công cụ phía trên để nhập tệp, giải nén ZIP hoặc tạo thư mục mới."
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#64748B"))
                setPadding(0, px(4), 0, 0)
            })
            contentContainer.addView(emptyBox)
        } else if (isGridView) {
            renderGridItems(items)
        } else {
            renderListItems(items)
        }

        val folderCount = items.count { it.isDirectory }
        val fileCount = items.size - folderCount
        val totalBytes = items.filter { it.isFile }.sumOf { it.length() }
        statusLeftLabel.text = "$folderCount thư mục  •  $fileCount tệp"
        statusRightLabel.text = if (fileCount > 0) "Tổng tệp: ${formatSize(totalBytes)}" else friendlyRootName(rootDir)
        contentScroll.post { contentScroll.scrollTo(0, 0) }
    }

    private fun renderGridItems(items: List<File>) {
        val cols = 4
        var idx = 0
        while (idx < items.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(8) }
            }
            for (c in 0 until cols) {
                if (idx < items.size) {
                    val file = items[idx++]
                    val tile = makeGridTile(file)
                    tile.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (c < cols - 1) marginEnd = px(8)
                    }
                    row.addView(tile)
                } else {
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (c < cols - 1) marginEnd = px(8)
                        }
                    })
                }
            }
            contentContainer.addView(row)
        }
    }

    private fun makeGridTile(file: File): View {
        val isDir = file.isDirectory
        val rarity = rarityFor(file)
        val tile = FrameLayout(this).apply {
            background = cardBg(rarity.tileBg, 10f, rarity.tileBorder, 1.2f)
            setPadding(px(6), px(8), px(6), px(7))
            setOnClickListener {
                if (isDir) navigateTo(file) else onFileTapped(file)
            }
            setOnLongClickListener {
                showItemActionDialog(file)
                true
            }
        }

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        inner.addView(makeIconView(getOrCreateIcon(rarity.iconKey), 48).apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                topMargin = px(2)
                bottomMargin = px(5)
            }
        })

        inner.addView(TextView(this).apply {
            text = file.name
            textSize = 11f
            gravity = Gravity.CENTER
            maxLines = 2
            minLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(null, if (isDir || rarity == ItemRarity.PURPLE) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(Color.parseColor("#0F172A"))
        })

        inner.addView(TextView(this).apply {
            text = if (isDir) {
                val cnt = file.listFiles()?.size ?: 0
                "$cnt mục"
            } else {
                formatSize(file.length())
            }
            textSize = 9.5f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#64748B"))
            maxLines = 1
        })

        tile.addView(inner)

        val moreBtn = TextView(this).apply {
            text = "⋮"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#64748B"))
            background = cardBg("#F1F5F9", 6f, "#E2E8F0", 0.8f)
            setOnClickListener { showItemActionDialog(file) }
        }
        tile.addView(
            moreBtn,
            FrameLayout.LayoutParams(px(22), px(22), Gravity.TOP or Gravity.END)
        )

        return tile
    }

    private fun renderListItems(items: List<File>) {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg("#F1F5F9", 7f, "#E2E8F0", 1f)
            setPadding(px(10), px(5), px(10), px(5))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(5) }
        }
        head.addView(TextView(this).apply {
            text = "Tên"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = "Loại / Cỡ"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(px(95), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = px(10) }
        })
        head.addView(TextView(this).apply {
            text = "Thao tác"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(px(110), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        contentContainer.addView(head)

        for (file in items) {
            contentContainer.addView(makeDetailRow(file))
        }
    }

    private fun makeDetailRow(file: File): View {
        val isDir = file.isDirectory
        val rarity = rarityFor(file)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg(rarity.tileBg, 8f, rarity.tileBorder, 1f)
            setPadding(px(10), px(7), px(8), px(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(4) }
        }

        val leftClick = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (isDir) navigateTo(file) else onFileTapped(file)
            }
        }
        leftClick.addView(makeIconView(getOrCreateIcon(rarity.iconKey), 28).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = px(8)
        })
        leftClick.addView(TextView(this).apply {
            text = file.name
            textSize = 12f
            setTypeface(null, if (isDir || rarity == ItemRarity.PURPLE) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(Color.parseColor("#0F172A"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(leftClick)

        row.addView(TextView(this).apply {
            text = if (isDir) {
                val cnt = file.listFiles()?.size ?: 0
                "Thư mục ($cnt)"
            } else {
                formatSize(file.length())
            }
            textSize = 10.5f
            gravity = Gravity.END
            setTextColor(Color.parseColor("#64748B"))
            layoutParams = LinearLayout.LayoutParams(px(95), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = px(8) }
        })

        row.addView(makeMiniBtn("Đổi tên", "#F1F5F9", "#334155", "#CBD5E1") {
            showRenameDialog(file)
        })
        row.addView(makeMiniBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
            showDeleteDialog(file)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(5)
        })

        return row
    }

    private fun updateNavButtonsState() {
        val canBack = backStack.isNotEmpty()
        val canFwd = forwardStack.isNotEmpty()
        val canUp = currentDir.absolutePath != rootDir.absolutePath

        backBtn.isEnabled = canBack
        backBtn.alpha = if (canBack) 1f else 0.35f
        forwardBtn.isEnabled = canFwd
        forwardBtn.alpha = if (canFwd) 1f else 0.35f
        upBtn.isEnabled = canUp
        upBtn.alpha = if (canUp) 1f else 0.35f
    }

    private fun showItemActionDialog(file: File) {
        lateinit var dialog: AlertDialog
        val isDir = file.isDirectory
        val shell = makeLightDialogShell(file.name, if (isDir) "Thư mục" else formatSize(file.length()))

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }
        btnRow.addView(makeToolbarBtn(if (isDir) "Mở" else "Xem", "#5CD2FA", "#0F2942", "#0284C7") {
            dialog.dismiss()
            if (isDir) navigateTo(file) else onFileTapped(file)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) }
        })
        btnRow.addView(makeToolbarBtn("Đổi tên", "#EFF6FF", "#1E3A5F", "#93C5FD") {
            dialog.dismiss()
            showRenameDialog(file)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) }
        })
        btnRow.addView(makeToolbarBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
            dialog.dismiss()
            showDeleteDialog(file)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f)
        })
        shell.addView(btnRow)

        shell.addView(makeToolbarBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(34))
        })

        dialog = showLightDialog(shell)
    }

    private fun onFileTapped(file: File) {
        val ext = file.extension.lowercase(Locale.US)
        if (ext in EDITABLE_EXTS && file.length() <= 256 * 1024L) {
            showTextEditorDialog(file)
        } else {
            lateinit var dialog: AlertDialog
            val shell = makeLightDialogShell(file.name, "Thông tin tệp")
            shell.addView(TextView(this).apply {
                text = "Kích thước: ${formatSize(file.length())}\nĐường dẫn: ${buildWindowsPathString()}\\${file.name}"
                textSize = 11.5f
                setTextColor(Color.parseColor("#334155"))
                setPadding(0, 0, 0, px(12))
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeToolbarBtn("Đổi tên", "#EFF6FF", "#1E3A5F", "#93C5FD") {
                dialog.dismiss()
                showRenameDialog(file)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
            row.addView(makeToolbarBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
                dialog.dismiss()
                showDeleteDialog(file)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
            row.addView(makeToolbarBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
                dialog.dismiss()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f) })
            shell.addView(row)
            dialog = showLightDialog(shell)
        }
    }

    private fun showTextEditorDialog(file: File) {
        val content = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            Toast.makeText(this, "Không đọc được tệp: ${e.message}", Toast.LENGTH_SHORT).show()
            return
        }
        lateinit var dialog: AlertDialog
        val shell = makeLightDialogShell(file.name, "Xem / Sửa tệp văn bản")
        val editor = EditText(this).apply {
            setText(content)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#0F172A"))
            background = cardBg("#F8FAFC", 9f, "#CBD5E1", 1.1f)
            setPadding(px(10), px(8), px(10), px(8))
            gravity = Gravity.TOP or Gravity.START
            setMinLines(7)
            setMaxLines(12)
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        shell.addView(editor)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeToolbarBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(8) } })
        row.addView(makeToolbarBtn("Lưu thay đổi", "#2B3E5C", "#FDE047", "#38BDF8") {
            try {
                file.writeText(editor.text.toString(), Charsets.UTF_8)
                Toast.makeText(this, "Đã lưu ${file.name}", Toast.LENGTH_SHORT).show()
                refreshContent()
                dialog.dismiss()
            } catch (e: Exception) {
                Toast.makeText(this, "Lỗi lưu tệp: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1.3f) })
        shell.addView(row)

        dialog = showLightDialog(shell)
    }

    private fun showCreateFolderDialog() {
        lateinit var dialog: AlertDialog
        val shell = makeLightDialogShell("Tạo thư mục mới", buildWindowsPathString())
        val input = EditText(this).apply {
            hint = "Nhập tên thư mục..."
            textSize = 13f
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = cardBg("#F8FAFC", 9f, "#93C5FD", 1.2f)
            setPadding(px(10), px(8), px(10), px(8))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        shell.addView(input)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeToolbarBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(8) } })
        row.addView(makeToolbarBtn("Tạo", "#5CD2FA", "#0F2942", "#0284C7") {
            val name = sanitizeName(input.text.toString().trim())
            if (name.isEmpty()) return@makeToolbarBtn
            val folder = File(currentDir, name)
            if (folder.exists()) {
                Toast.makeText(this, "Tên '$name' đã tồn tại!", Toast.LENGTH_SHORT).show()
            } else if (folder.mkdirs()) {
                refreshContent()
                dialog.dismiss()
            } else {
                Toast.makeText(this, "Không tạo được thư mục '$name'", Toast.LENGTH_SHORT).show()
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1.2f) })
        shell.addView(row)

        dialog = showLightDialog(shell)
    }

    private fun showRenameDialog(file: File) {
        lateinit var dialog: AlertDialog
        val shell = makeLightDialogShell("Đổi tên", file.name)
        val input = EditText(this).apply {
            setText(file.name)
            textSize = 13f
            setTextColor(Color.parseColor("#0F172A"))
            background = cardBg("#F8FAFC", 9f, "#93C5FD", 1.2f)
            setPadding(px(10), px(8), px(10), px(8))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(10) }
        }
        shell.addView(input)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeToolbarBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(8) } })
        row.addView(makeToolbarBtn("Lưu", "#5CD2FA", "#0F2942", "#0284C7") {
            val newName = sanitizeName(input.text.toString().trim())
            if (newName.isEmpty() || newName == file.name) {
                dialog.dismiss()
                return@makeToolbarBtn
            }
            val target = File(currentDir, newName)
            if (target.exists()) {
                Toast.makeText(this, "Tên '$newName' đã tồn tại!", Toast.LENGTH_SHORT).show()
            } else if (file.renameTo(target)) {
                refreshContent()
                dialog.dismiss()
            } else {
                Toast.makeText(this, "Đổi tên thất bại!", Toast.LENGTH_SHORT).show()
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1.2f) })
        shell.addView(row)

        dialog = showLightDialog(shell)
    }

    private fun showDeleteDialog(file: File) {
        lateinit var dialog: AlertDialog
        val kind = if (file.isDirectory) "thư mục (và toàn bộ tệp bên trong)" else "tệp"
        val shell = makeLightDialogShell("Xác nhận xóa", "Thao tác không thể hoàn tác")
        shell.addView(TextView(this).apply {
            text = "Bạn có chắc muốn xóa $kind:\n\"${file.name}\"?"
            textSize = 12f
            setTextColor(Color.parseColor("#334155"))
            setPadding(0, 0, 0, px(12))
        })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeToolbarBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(8) } })
        row.addView(makeToolbarBtn("Xóa", "#EF4444", "#FFFFFF", "#DC2626") {
            val ok = if (file.isDirectory) file.deleteRecursively() else file.delete()
            Toast.makeText(this, if (ok) "Đã xóa ${file.name}" else "Không xóa được!", Toast.LENGTH_SHORT).show()
            refreshContent()
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f) })
        shell.addView(row)

        dialog = showLightDialog(shell)
    }

    private fun makeLightDialogShell(title: String, subtitle: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 14f, "#7DD3FC", 1.5f)
            setPadding(px(16), px(14), px(16), px(14))

            addView(TextView(this@GameFolderActivity).apply {
                text = title
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#1E3A5F"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(TextView(this@GameFolderActivity).apply {
                text = subtitle
                textSize = 10.5f
                setTextColor(Color.parseColor("#0284C7"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                setPadding(0, px(2), 0, px(10))
            })
        }
    }

    private fun showLightDialog(content: View): AlertDialog {
        return AlertDialog.Builder(this).setView(content).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { enableImmersiveMode() }
            show()
        }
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
        statusLeftLabel.text = "Đang chép ${uris.size} tệp..."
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
                if (isFinishing || isDestroyed) return@runOnUiThread
                val msg = if (lastErr == null) {
                    "Đã thêm $ok tệp vào ${destDir.name}!"
                } else {
                    "Đã chép $ok/${uris.size} tệp (lỗi: $lastErr)"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                refreshContent()
            }
        }.start()
    }

    private fun extractZipUri(uri: Uri) {
        val destDir = currentDir
        val zipName = sanitizeName(queryDisplayName(uri) ?: "pack.zip")
        statusLeftLabel.text = "Đang giải nén $zipName..."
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
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(
                        this,
                        "Đã giải nén $extractedFiles tệp vào '$targetLabel'!",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshContent()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this, "Lỗi giải nén ZIP: ${e.message}", Toast.LENGTH_LONG).show()
                    refreshContent()
                }
            } finally {
                tmpZip.delete()
            }
        }.start()
    }

    // =========================================================================
    // 4 ICON GACHA BLUE ARCHIVE: folder, file_purple, file_gold, file_blue
    // =========================================================================
    private fun rarityFor(file: File): ItemRarity {
        if (file.isDirectory) return ItemRarity.FOLDER
        val nameLower = file.name.lowercase(Locale.US)
        if (nameLower == "level.dat") return ItemRarity.PURPLE
        if (nameLower.endsWith(".jar.disabled")) return ItemRarity.BLUE
        val ext = file.extension.lowercase(Locale.US)
        return when {
            ext in PURPLE_EXTS -> ItemRarity.PURPLE
            ext in GOLD_EXTS -> ItemRarity.GOLD
            else -> ItemRarity.BLUE
        }
    }

    private fun getOrCreateIcon(key: String): Bitmap {
        iconCache[key]?.let { return it }

        val custom = loadExplorerAssetBitmap(key)
        if (custom != null) {
            iconCache[key] = custom
            return custom
        }

        val bmp = when (key) {
            "folder" -> drawEnvelopeFallback()
            "file_purple" -> drawGachaSlipFallback("#A855F7", "#F3E8FF", "★★★")
            "file_gold" -> drawGachaSlipFallback("#F59E0B", "#FEF3C7", "★★")
            else -> drawGachaSlipFallback("#38BDF8", "#E0F2FE", "★")
        }
        iconCache[key] = bmp
        return bmp
    }

    private fun loadExplorerAssetBitmap(baseName: String): Bitmap? {
        val exts = arrayOf("png", "webp", "jpg", "jpeg")
        for (ext in exts) {
            val path = "explorer_icons/$baseName.$ext"
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                assets.open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue

                var sample = 1
                while (bounds.outWidth / sample > 220 || bounds.outHeight / sample > 220) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                assets.open(path).use { inp ->
                    val bmp = BitmapFactory.decodeStream(inp, null, opts)
                    if (bmp != null) return bmp
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun makeIconView(bmp: Bitmap, sizeDp: Int): ImageView = ImageView(this).apply {
        setImageBitmap(bmp)
        scaleType = ImageView.ScaleType.FIT_CENTER
        adjustViewBounds = true
        layoutParams = LinearLayout.LayoutParams(px(sizeDp), px(sizeDp))
    }

    private fun drawEnvelopeFallback(): Bitmap {
        val s = 96
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.color = Color.parseColor("#E0F2FE")
        c.drawRoundRect(RectF(8f, 20f, 88f, 78f), 10f, 10f, p)

        p.color = Color.parseColor("#38BDF8")
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        c.drawRoundRect(RectF(8f, 20f, 88f, 78f), 10f, 10f, p)

        val flap = Path().apply {
            moveTo(10f, 22f)
            lineTo(48f, 54f)
            lineTo(86f, 22f)
        }
        c.drawPath(flap, p)

        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#0284C7")
        c.drawCircle(48f, 54f, 8f, p)
        return bmp
    }

    private fun drawGachaSlipFallback(accentHex: String, softHex: String, stars: String): Bitmap {
        val s = 96
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.color = Color.parseColor(softHex)
        c.drawRoundRect(RectF(18f, 10f, 78f, 86f), 10f, 10f, p)

        p.style = Paint.Style.STROKE
        p.strokeWidth = 3.5f
        p.color = Color.parseColor(accentHex)
        c.drawRoundRect(RectF(18f, 10f, 78f, 86f), 10f, 10f, p)

        p.style = Paint.Style.FILL
        c.drawRoundRect(RectF(18f, 10f, 78f, 30f), 8f, 8f, p)

        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(accentHex)
            textAlign = Paint.Align.CENTER
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val ty = 62f - (tp.descent() + tp.ascent()) / 2f
        c.drawText(stars, 48f, ty, tp)
        return bmp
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

    private fun makeNavBtn(symbol: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = symbol
        textSize = 15f
        gravity = Gravity.CENTER
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#1E3A5F"))
        background = cardBg("#FFFFFF", 7f, "#CBD5E1", 1f)
        layoutParams = LinearLayout.LayoutParams(px(30), px(30)).apply { marginEnd = px(4) }
        setOnClickListener { onClick() }
    }

    private fun makeToolbarBtn(
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        textSize = 11f
        setTextColor(Color.parseColor(fgHex))
        setTypeface(null, Typeface.BOLD)
        background = cardBg(bgHex, 8f, strokeHex, 1.1f)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(px(11), 0, px(11), 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, px(30)
        )
        setOnClickListener { onClick() }
    }

    private fun makeMiniBtn(
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        textSize = 10f
        setTextColor(Color.parseColor(fgHex))
        setTypeface(null, Typeface.BOLD)
        background = cardBg(bgHex, 6f, strokeHex, 1f)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(px(8), 0, px(8), 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, px(26)
        )
        setOnClickListener { onClick() }
    }

    private fun makeDivider(hex: String, heightDp: Int): View = View(this).apply {
        setBackgroundColor(Color.parseColor(hex))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(heightDp).coerceAtLeast(1))
    }

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            val d = resources.displayMetrics.density
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    private fun topRoundedBg(fillHex: String, radiusDp: Float): GradientDrawable {
        val r = radiusDp * resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    private fun bottomRoundedBg(fillHex: String, radiusDp: Float): GradientDrawable {
        val r = radiusDp * resources.displayMetrics.density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        }
    }

    private fun px(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            backStack.isNotEmpty() -> goBackHistory()
            currentDir.absolutePath != rootDir.absolutePath -> goUpDirectory()
            else -> super.onBackPressed()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }
}

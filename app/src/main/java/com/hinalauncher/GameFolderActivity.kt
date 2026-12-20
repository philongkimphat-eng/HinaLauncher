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
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.jar.JarFile
import java.util.zip.ZipFile

class GameFolderActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_GAME_DIR = "extra_game_dir"
        private const val REQ_IMPORT_FILES = 7101
        private const val REQ_IMPORT_ZIP = 7102
        private const val REQ_EXPORT_FILE = 7103

        private const val EDITABLE_MAX_BYTES = 256 * 1024L
        private const val TAIL_PREVIEW_BYTES = 128 * 1024
        private const val CLIPBOARD_MAX_CHARS = 180_000

        private val TEXT_EXACT_NAMES = setOf(
            "manifest.mf", "readme", "license", "changelog", "makefile", ".nomedia", ".gitignore"
        )
        private val EDITABLE_EXTS = setOf(
            "json", "txt", "toml", "cfg", "properties", "lua", "mcmeta",
            "yml", "yaml", "ini", "log", "xml", "md", "csv", "cue",
            "sh", "kt", "java", "py", "js", "ts", "html", "css", "sql", "gradle", "err"
        )
        private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")
        private val ARCHIVE_EXTS = setOf("zip", "jar", "osz", "osk", "mrpack", "apk")
        private val PURPLE_EXTS = setOf(
            "jar", "apk", "mrpack", "bbmodel", "cpmmodel", "obj", "gltf", "glb",
            "litematic", "schem", "schematic",
            "chd", "pbp", "iso", "bin", "cue", "img",
            "gba", "nds", "nes", "sfc", "smc", "n64", "z64", "psp", "cso", "so"
        )
        private val GOLD_EXTS = setOf(
            "zip", "osz", "osk", "rar", "7z", "tar", "xz", "gz",
            "lua", "json", "mcmeta", "cfg", "xml", "yaml", "yml", "toml", "ini",
            "png", "jpg", "jpeg", "webp", "bmp", "gif",
            "ogg", "mp3", "wav", "flac", "mp4", "webm"
        )
        private val HARD_PROTECTED_DATA_CHILDREN = setOf(
            "files", "cache", "lib", "code_cache", "no_backup"
        )
        private val SOFT_WARN_ROOT_NAMES = setOf(
            "runtimes", "shared_prefs", "databases", "retro", "opsu"
        )
    }

    private enum class ItemRarity(val iconKey: String) {
        FOLDER("folder"),
        PURPLE("file_purple"),
        GOLD("file_gold"),
        BLUE("file_blue")
    }

    private enum class SortMode(val label: String) {
        NAME("Tên"),
        NEWEST("Mới nhất"),
        SIZE("Cỡ lớn")
    }

    private data class RootEntry(val label: String, val dir: File, val isSystem: Boolean = false)
    private data class ShortcutItem(val label: String, val target: File, val createIfMissing: Boolean = false)

    private lateinit var appDataDir: File
    private var extFilesDir: File? = null
    private var systemRoots: List<RootEntry> = emptyList()
    private var moduleRoots: List<RootEntry> = emptyList()
    private lateinit var rootDir: File
    private lateinit var currentDir: File

    private val backStack = mutableListOf<File>()
    private val forwardStack = mutableListOf<File>()
    private var isGridView = true
    private var showHiddenFiles = true
    private var sortMode = SortMode.NAME
    private var searchQuery = ""

    private var clipboardFile: File? = null
    private var clipboardIsMove = false
    private var pendingExportFile: File? = null

    private val iconCache = HashMap<String, Bitmap>()

    private lateinit var backBtn: TextView
    private lateinit var forwardBtn: TextView
    private lateinit var upBtn: TextView
    private lateinit var searchToggleBtn: Button
    private lateinit var sortToggleBtn: Button
    private lateinit var hiddenToggleBtn: Button
    private lateinit var viewModeBtn: Button
    private lateinit var filterBar: LinearLayout
    private lateinit var filterLabel: TextView
    private lateinit var clipboardBar: LinearLayout
    private lateinit var clipboardLabel: TextView
    private lateinit var addressRow: LinearLayout
    private lateinit var addressScroll: HorizontalScrollView
    private lateinit var sidebarSystem: LinearLayout
    private lateinit var sidebarModules: LinearLayout
    private lateinit var sidebarShortcuts: LinearLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var statusLeftLabel: TextView
    private lateinit var statusRightLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()
        try {
            initExplorerUi()
        } catch (t: Throwable) {
            showCrashFallback(t)
        }
    }

    private fun showCrashFallback(t: Throwable) {
        val trace = android.util.Log.getStackTraceString(t)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(px(16), px(16), px(16), px(16))
        }
        root.addView(TextView(this).apply {
            text = "LỖI KHI MỞ GAMEFOLDERACTIVITY"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(0, 0, 0, px(8))
        })
        val tv = TextView(this).apply {
            text = trace
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextIsSelectable(true)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(tv)
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(10), 0, 0)
        }
        row.addView(makeToolbarBtn("Chép lỗi", "#38BDF8", "#0F172A", "#7DD3FC") {
            copyTextToClipboard("crash", trace, "Đã chép dòng lỗi!")
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(8) } })
        row.addView(makeToolbarBtn("Đóng", "#EF4444", "#FFFFFF", "#FCA5A5") {
            finish()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f) })
        root.addView(row)
        setContentView(root)
    }

    private fun initExplorerUi() {
        appDataDir = filesDir.parentFile ?: filesDir
        extFilesDir = getExternalFilesDir(null)
        reloadRoots()

        val requestedPath = intent.getStringExtra(EXTRA_GAME_DIR)
        val requestedFile = requestedPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        rootDir = when {
            requestedFile != null -> {
                requestedFile.mkdirs()
                reloadRoots()
                requestedFile
            }
            else -> filesDir
        }
        if (allKnownRoots().none { it.dir.absolutePath == rootDir.absolutePath }) {
            moduleRoots = listOf(RootEntry(friendlyRootName(rootDir), rootDir)) + moduleRoots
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
        windowFrame.addView(buildFilterBanner())
        windowFrame.addView(buildClipboardBanner())
        windowFrame.addView(makeDivider("#CBD5E1", 1))
        windowFrame.addView(buildSplitExplorerBody())
        windowFrame.addView(makeDivider("#CBD5E1", 1))
        windowFrame.addView(buildWindowStatusBar())

        desktopBackdrop.addView(windowFrame)
        setContentView(desktopBackdrop)

        updateToolbarToggles()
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
            text = "HINA STUDIO"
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
        upBtn = makeNavBtn("↑") { goUpDirectory(allowZoomOut = true) }
        val refreshBtn = makeNavBtn("↻") { refreshAll() }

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
                copyTextToClipboard("path", currentDir.absolutePath, "Đã chép đường dẫn thật: ${currentDir.absolutePath}")
            }
            setOnLongClickListener {
                val virtualPath = buildWindowsPathString()
                copyTextToClipboard("vpath", virtualPath, "Đã chép: $virtualPath")
                true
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

        val leftActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        leftActions.addView(makeToolbarBtn("+ Nhập tệp", "#5CD2FA", "#0F2942", "#0284C7") {
            pickFilesToImport()
        })
        leftActions.addView(makeToolbarBtn("+ Bung ZIP", "#DCFCE7", "#166534", "#4ADE80") {
            pickZipToExtract()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(5)
        })
        leftActions.addView(makeToolbarBtn("+ Thư mục", "#F8FAFC", "#1E3A5F", "#94A3B8") {
            showCreateFolderDialog()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(5)
        })
        leftActions.addView(makeToolbarBtn("+ Tệp mới", "#FEF9C3", "#854D0E", "#FACC15") {
            showCreateFileDialog()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(5)
        })

        val leftScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(leftActions)
        }
        bar.addView(leftScroll)

        searchToggleBtn = makeToolbarBtn("🔍", "#F8FAFC", "#1E3A5F", "#CBD5E1") {
            showSearchDialog()
        }.apply {
            setPadding(px(9), 0, px(9), 0)
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(6)
        }
        bar.addView(searchToggleBtn)

        sortToggleBtn = makeToolbarBtn("⇅", "#F8FAFC", "#1E3A5F", "#CBD5E1") {
            cycleSortMode()
        }.apply {
            setPadding(px(9), 0, px(9), 0)
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(4)
        }
        bar.addView(sortToggleBtn)

        hiddenToggleBtn = makeToolbarBtn(".*", "#E0F2FE", "#0369A1", "#7DD3FC") {
            showHiddenFiles = !showHiddenFiles
            updateToolbarToggles()
            refreshContent()
        }.apply {
            setPadding(px(9), 0, px(9), 0)
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(4)
        }
        bar.addView(hiddenToggleBtn)

        viewModeBtn = makeToolbarBtn("⊞ Lưới", "#EFF6FF", "#0369A1", "#7DD3FC") {
            isGridView = !isGridView
            updateToolbarToggles()
            refreshContent()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(4)
        }
        bar.addView(viewModeBtn)

        return bar
    }

    private fun buildFilterBanner(): LinearLayout {
        filterBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#E0F2FE"))
            setPadding(px(12), px(4), px(10), px(4))
            visibility = View.GONE
        }
        filterLabel = TextView(this).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0369A1"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        filterBar.addView(filterLabel)
        filterBar.addView(makeMiniBtn("Xóa lọc", "#FFFFFF", "#0284C7", "#7DD3FC") {
            searchQuery = ""
            updateToolbarToggles()
            refreshContent()
        })
        return filterBar
    }

    private fun buildClipboardBanner(): LinearLayout {
        clipboardBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#FEF3C7"))
            setPadding(px(12), px(4), px(10), px(4))
            visibility = View.GONE
        }
        clipboardLabel = TextView(this).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#92400E"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        clipboardBar.addView(clipboardLabel)
        clipboardBar.addView(makeMiniBtn("Dán vào đây", "#2B3E5C", "#FDE047", "#38BDF8") {
            pasteClipboardHere()
        })
        clipboardBar.addView(makeMiniBtn("Hủy", "#FFFFFF", "#475569", "#CBD5E1") {
            clearClipboard()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(5)
        })
        return clipboardBar
    }

    private fun updateToolbarToggles() {
        if (!::viewModeBtn.isInitialized || !::searchToggleBtn.isInitialized || !::hiddenToggleBtn.isInitialized) {
            return
        }

        viewModeBtn.text = if (isGridView) "⊞ Lưới" else "☰ Chi tiết"

        val hasFilter = searchQuery.isNotEmpty()
        searchToggleBtn.background = cardBg(
            if (hasFilter) "#E0F2FE" else "#F8FAFC",
            8f,
            if (hasFilter) "#0284C7" else "#CBD5E1",
            1.1f
        )
        searchToggleBtn.setTextColor(Color.parseColor(if (hasFilter) "#0369A1" else "#1E3A5F"))

        hiddenToggleBtn.background = cardBg(
            if (showHiddenFiles) "#E0F2FE" else "#F8FAFC",
            8f,
            if (showHiddenFiles) "#7DD3FC" else "#CBD5E1",
            1.1f
        )
        hiddenToggleBtn.setTextColor(Color.parseColor(if (showHiddenFiles) "#0369A1" else "#64748B"))

        if (::clipboardBar.isInitialized && ::clipboardLabel.isInitialized) {
            val clip = clipboardFile
            if (clip != null && clip.exists()) {
                val action = if (clipboardIsMove) "Cắt" else "Sao chép"
                clipboardLabel.text = "$action: ${clip.name}"
                clipboardBar.visibility = View.VISIBLE
            } else {
                clipboardBar.visibility = View.GONE
            }
        }
    }

    private fun cycleSortMode() {
        val values = SortMode.values()
        sortMode = values[(sortMode.ordinal + 1) % values.size]
        Toast.makeText(this, "Sắp xếp: ${sortMode.label}", Toast.LENGTH_SHORT).show()
        refreshContent()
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

        sidebarContent.addView(makeSidebarHeader("HỆ THỐNG"))
        sidebarSystem = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sidebarContent.addView(sidebarSystem)

        sidebarContent.addView(makeSidebarDivider())

        sidebarContent.addView(makeSidebarHeader("GAME & MÔ-ĐUN"))
        sidebarModules = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sidebarContent.addView(sidebarModules)

        sidebarContent.addView(makeSidebarDivider())

        sidebarContent.addView(makeSidebarHeader("TRUY CẬP NHANH"))
        sidebarShortcuts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sidebarContent.addView(sidebarShortcuts)

        val sidebarScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#F1F5F9"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.25f)
            addView(sidebarContent)
        }
        split.addView(sidebarScroll)

        split.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(px(1), ViewGroup.LayoutParams.MATCH_PARENT)
        })

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(12), px(10), px(12), px(12))
        }
        contentScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.75f)
            addView(contentContainer)
        }
        split.addView(contentScroll)

        return split
    }

    private fun makeSidebarHeader(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 9f
        letterSpacing = 0.06f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#64748B"))
        setPadding(px(4), 0, 0, px(4))
    }

    private fun makeSidebarDivider(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#CBD5E1"))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1))
            .apply { topMargin = px(7); bottomMargin = px(7) }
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

    private fun reloadRoots() {
        val sys = mutableListOf(RootEntry("Toàn cảnh (files)", filesDir, isSystem = true))
        if (appDataDir.absolutePath != filesDir.absolutePath) {
            sys.add(RootEntry("Dữ liệu App", appDataDir, isSystem = true))
        }
        if (cacheDir.absolutePath != filesDir.absolutePath) {
            sys.add(RootEntry("Bộ đệm (cache)", cacheDir, isSystem = true))
        }
        extFilesDir?.takeIf { it.exists() && it.absolutePath != filesDir.absolutePath }?.let {
            sys.add(RootEntry("Ngoài (ext)", it, isSystem = true))
        }
        systemRoots = sys

        val dirs = safeListFiles(filesDir).filter { it.isDirectory }
        val sortedDirs = dirs.sortedWith(
            compareBy<File> { moduleSortOrder(it) }.thenBy { it.name.lowercase(Locale.US) }
        )
        moduleRoots = sortedDirs.map { RootEntry(friendlyRootName(it), it, isSystem = false) }
    }

    private fun allKnownRoots(): List<RootEntry> = systemRoots + moduleRoots

    private fun moduleSortOrder(dir: File): Int {
        val n = dir.name.lowercase(Locale.US)
        return when {
            n.startsWith("minecraft") && n.contains("26") -> 0
            n.startsWith("minecraft") && n.contains("121") -> 1
            n.startsWith("minecraft") && (n.contains("1201") || n.contains("fabric")) -> 2
            n.startsWith("minecraft") && (n.contains("1122") || n.contains("forge")) -> 3
            n.startsWith("minecraft") -> 4
            n == "opsu" -> 5
            n == "retro" -> 6
            n == "runtimes" -> 7
            n.contains("backup") -> 8
            else -> 10
        }
    }

    private fun friendlyRootName(dir: File): String {
        val abs = dir.absolutePath
        if (abs == filesDir.absolutePath) return "files"
        if (abs == appDataDir.absolutePath) return "data"
        if (abs == cacheDir.absolutePath) return "cache"
        if (extFilesDir != null && abs == extFilesDir?.absolutePath) return "ext"

        val n = dir.name.lowercase(Locale.US)
        return when {
            n == "minecraft_26" || (n.startsWith("minecraft") && n.contains("_26")) -> "MC 26.x"
            n == "minecraft_121" || (n.startsWith("minecraft") && n.contains("121")) -> "MC 1.21.x"
            n.startsWith("minecraft") && n.contains("fabric") && n.contains("1201") -> "Fabric 1.20.1"
            n.startsWith("minecraft") && n.contains("forge") && n.contains("1122") -> "Forge 1.12.2"
            n == "minecraft" -> "Vanilla"
            n.startsWith("minecraft_") -> dir.name.removePrefix("minecraft_")
            n == "opsu" -> "opsu!"
            n == "retro" -> "Retro / PS1"
            n == "runtimes" -> "Runtimes"
            else -> dir.name
        }
    }

    private fun buildContextShortcuts(): List<ShortcutItem> {
        val list = mutableListOf(ShortcutItem("Gốc", rootDir))
        val nameLower = rootDir.name.lowercase(Locale.US)
        val abs = rootDir.absolutePath

        when {
            abs == filesDir.absolutePath -> {
                addIfExists(list, "opsu!", File(filesDir, "opsu"))
                addIfExists(list, "opsu Songs", File(filesDir, "opsu/Songs"))
                addIfExists(list, "PS1 ROMs", File(filesDir, "retro/ps1/roms"))
                addIfExists(list, "PS1 BIOS", File(filesDir, "retro/ps1/bios"))
                addIfExists(list, "Runtimes", File(filesDir, "runtimes"))
                addIfExists(list, "JRE 8", File(filesDir, "runtimes/jre8"))
                addIfExists(list, "JRE 17", File(filesDir, "runtimes/jre17"))
                addIfExists(list, "LWJGL 3", File(filesDir, "runtimes/lwjgl3"))
            }
            abs == appDataDir.absolutePath -> {
                addIfExists(list, "files", File(appDataDir, "files"))
                addIfExists(list, "cache", File(appDataDir, "cache"))
                addIfExists(list, "shared_prefs", File(appDataDir, "shared_prefs"))
                addIfExists(list, "databases", File(appDataDir, "databases"))
                addIfExists(list, "no_backup", File(appDataDir, "no_backup"))
                addIfExists(list, "code_cache", File(appDataDir, "code_cache"))
            }
            nameLower.startsWith("minecraft") -> {
                list.add(ShortcutItem("Mods", File(rootDir, "mods"), createIfMissing = true))
                list.add(ShortcutItem("Config", File(rootDir, "config"), createIfMissing = true))
                list.add(ShortcutItem("Saves", File(rootDir, "saves"), createIfMissing = true))
                list.add(ShortcutItem("Resourcepacks", File(rootDir, "resourcepacks"), createIfMissing = true))
                addIfExists(list, "Shaderpacks", File(rootDir, "shaderpacks"))
                list.add(ShortcutItem("Figura", File(rootDir, "figura/avatars"), createIfMissing = true))
                list.add(ShortcutItem("CPM", File(rootDir, "player_models"), createIfMissing = true))
                list.add(ShortcutItem("Schematics", File(rootDir, "schematics"), createIfMissing = true))
                addIfExists(list, "Logs", File(rootDir, "logs"))
            }
            nameLower == "opsu" -> {
                addIfExists(list, "Songs", File(rootDir, "Songs"))
                addIfExists(list, "Skins", File(rootDir, "Skins"))
                addIfExists(list, "Import", File(rootDir, "Import"))
                addIfExists(list, "Replays", File(rootDir, "Replays"))
                addIfExists(list, "Screenshots", File(rootDir, "Screenshots"))
            }
            nameLower == "retro" -> {
                addIfExists(list, "PS1", File(rootDir, "ps1"))
                addIfExists(list, "ROMs PS1", File(rootDir, "ps1/roms"))
                addIfExists(list, "BIOS PS1", File(rootDir, "ps1/bios"))
                addIfExists(list, "Saves PS1", File(rootDir, "ps1/saves"))
                addIfExists(list, "States PS1", File(rootDir, "ps1/states"))
                safeListFiles(rootDir)
                    .filter { it.isDirectory && !it.name.equals("ps1", ignoreCase = true) }
                    .sortedBy { it.name.lowercase(Locale.US) }
                    .take(8)
                    .forEach { list.add(ShortcutItem(it.name, it)) }
            }
            else -> {
                safeListFiles(rootDir)
                    .filter { it.isDirectory }
                    .sortedBy { it.name.lowercase(Locale.US) }
                    .take(10)
                    .forEach { list.add(ShortcutItem(it.name, it)) }
            }
        }
        return list
    }

    private fun addIfExists(targetList: MutableList<ShortcutItem>, label: String, dir: File) {
        if (dir.exists() && dir.isDirectory) {
            targetList.add(ShortcutItem(label, dir))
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
        searchQuery = ""
        currentDir = target
        updateToolbarToggles()
        rebuildSidebar()
        refreshContent()
    }

    private fun switchRoot(newRoot: File) {
        if (newRoot.absolutePath == rootDir.absolutePath) {
            navigateTo(newRoot)
            return
        }
        backStack.clear()
        forwardStack.clear()
        searchQuery = ""
        rootDir = newRoot
        currentDir = newRoot
        updateToolbarToggles()
        rebuildSidebar()
        refreshContent()
    }

    private fun goBackHistory() {
        if (backStack.isEmpty()) return
        val prev = backStack.removeAt(backStack.lastIndex)
        forwardStack.add(currentDir)
        if (!prev.absolutePath.startsWith(rootDir.absolutePath)) {
            rootDir = pickBestRootFor(prev)
        }
        currentDir = prev
        searchQuery = ""
        updateToolbarToggles()
        rebuildSidebar()
        refreshContent()
    }

    private fun goForwardHistory() {
        if (forwardStack.isEmpty()) return
        val next = forwardStack.removeAt(forwardStack.lastIndex)
        backStack.add(currentDir)
        if (!next.absolutePath.startsWith(rootDir.absolutePath)) {
            rootDir = pickBestRootFor(next)
        }
        currentDir = next
        searchQuery = ""
        updateToolbarToggles()
        rebuildSidebar()
        refreshContent()
    }

    private fun pickBestRootFor(dir: File): File {
        val abs = dir.absolutePath
        return when {
            abs.startsWith(filesDir.absolutePath) -> filesDir
            abs.startsWith(cacheDir.absolutePath) -> cacheDir
            extFilesDir != null && abs.startsWith(extFilesDir!!.absolutePath) -> extFilesDir!!
            abs.startsWith(appDataDir.absolutePath) -> appDataDir
            else -> dir
        }
    }

    private fun canGoUp(allowZoomOut: Boolean): Boolean {
        val cur = currentDir.absolutePath
        if (cur != rootDir.absolutePath) return true
        if (!allowZoomOut) return false
        return when {
            cur != filesDir.absolutePath && cur.startsWith(filesDir.absolutePath) -> true
            cur == filesDir.absolutePath && appDataDir.absolutePath != filesDir.absolutePath -> true
            cur.startsWith(cacheDir.absolutePath) && cur == cacheDir.absolutePath && appDataDir.absolutePath != cacheDir.absolutePath -> true
            else -> false
        }
    }

    private fun goUpDirectory(allowZoomOut: Boolean) {
        val cur = currentDir.absolutePath
        if (cur != rootDir.absolutePath) {
            val parent = currentDir.parentFile ?: return
            if (parent.absolutePath.startsWith(rootDir.absolutePath)) {
                navigateTo(parent)
            }
            return
        }
        if (!allowZoomOut) return
        when {
            cur != filesDir.absolutePath && cur.startsWith(filesDir.absolutePath) -> {
                val parent = currentDir.parentFile ?: filesDir
                rootDir = filesDir
                navigateTo(parent)
            }
            cur == filesDir.absolutePath && appDataDir.absolutePath != filesDir.absolutePath -> {
                rootDir = appDataDir
                navigateTo(appDataDir)
            }
            cur == cacheDir.absolutePath && appDataDir.absolutePath != cacheDir.absolutePath -> {
                rootDir = appDataDir
                navigateTo(appDataDir)
            }
        }
    }

    private fun refreshAll() {
        reloadRoots()
        updateToolbarToggles()
        rebuildSidebar()
        refreshContent()
    }

    private fun rebuildAddressBar() {
        addressRow.removeAllViews()

        addressRow.addView(TextView(this).apply {
            text = "Hina:\\"
            textSize = 11.5f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#0284C7"))
            setPadding(px(2), px(2), px(2), px(2))
            setOnClickListener { switchRoot(filesDir) }
        })

        val rel = currentDir.absolutePath.removePrefix(rootDir.absolutePath).trimStart('/')
        val segments = if (rel.isEmpty()) emptyList() else rel.split('/').filter { it.isNotEmpty() }

        addressRow.addView(makeAddressSegment(friendlyRootName(rootDir), segments.isEmpty()) {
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

        sidebarSystem.removeAllViews()
        for (entry in systemRoots) {
            sidebarSystem.addView(makeSidebarRootItem(entry, folderBmp))
        }

        sidebarModules.removeAllViews()
        if (moduleRoots.isEmpty()) {
            sidebarModules.addView(TextView(this).apply {
                text = "(chưa có mô-đun)"
                textSize = 10f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(px(6), px(2), px(4), px(4))
            })
        } else {
            for (entry in moduleRoots) {
                sidebarModules.addView(makeSidebarRootItem(entry, folderBmp))
            }
        }

        sidebarShortcuts.removeAllViews()
        val shortcuts = buildContextShortcuts()
        for (sc in shortcuts) {
            val selected = currentDir.absolutePath == sc.target.absolutePath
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
                    if (!sc.target.exists()) {
                        if (sc.createIfMissing) {
                            sc.target.mkdirs()
                        } else {
                            Toast.makeText(
                                this@GameFolderActivity,
                                "Thư mục '${sc.label}' chưa tồn tại",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@setOnClickListener
                        }
                    }
                    navigateTo(sc.target)
                }
            }
            if (selected) {
                row.addView(View(this).apply {
                    background = cardBg("#0284C7", 2f, "#0284C7", 0.5f)
                    layoutParams = LinearLayout.LayoutParams(px(3), px(14)).apply { marginEnd = px(5) }
                })
            }
            row.addView(makeIconView(folderBmp, 18).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = px(6)
            })
            row.addView(TextView(this).apply {
                text = sc.label
                textSize = 10.5f
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(Color.parseColor(if (selected) "#0369A1" else "#334155"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            sidebarShortcuts.addView(row)
        }
    }

    private fun makeSidebarRootItem(entry: RootEntry, folderBmp: Bitmap): LinearLayout {
        val active = entry.dir.absolutePath == rootDir.absolutePath
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg(
                if (active) "#2B3E5C" else "#FFFFFF",
                8f,
                if (active) "#38BDF8" else "#E2E8F0",
                if (active) 1.3f else 1f
            )
            setPadding(px(7), px(6), px(7), px(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(4) }
            setOnClickListener { switchRoot(entry.dir) }

            addView(makeIconView(folderBmp, 19).apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = px(6)
            })
            addView(TextView(this@GameFolderActivity).apply {
                text = entry.label
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (active) "#FDE047" else "#1E3A5F"))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
    }

    private fun safeListFiles(dir: File): List<File> {
        return try {
            dir.listFiles()?.toList() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun refreshContent() {
        rebuildAddressBar()
        updateNavButtonsState()
        contentContainer.removeAllViews()

        val rawItems = safeListFiles(currentDir)
        val filtered = rawItems.filter { f ->
            (showHiddenFiles || !f.name.startsWith(".")) &&
                (searchQuery.isEmpty() || f.name.contains(searchQuery, ignoreCase = true))
        }
        val items = filtered.sortedWith(
            when (sortMode) {
                SortMode.NAME -> compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.US) }
                SortMode.NEWEST -> compareBy<File> { !it.isDirectory }.thenByDescending { it.lastModified() }.thenBy { it.name.lowercase(Locale.US) }
                SortMode.SIZE -> compareBy<File> { !it.isDirectory }.thenByDescending { if (it.isDirectory) 0L else it.length() }.thenBy { it.name.lowercase(Locale.US) }
            }
        )

        if (searchQuery.isNotEmpty()) {
            filterLabel.text = "Đang lọc \"$searchQuery\" • ${items.size}/${rawItems.size} mục"
            filterBar.visibility = View.VISIBLE
        } else {
            filterBar.visibility = View.GONE
        }

        if (items.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(px(20), px(42), px(20), px(42))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            emptyBox.addView(makeIconView(getOrCreateIcon("folder"), 68).apply {
                alpha = 0.65f
                (layoutParams as LinearLayout.LayoutParams).bottomMargin = px(10)
            })
            emptyBox.addView(TextView(this).apply {
                text = if (searchQuery.isNotEmpty()) {
                    "Không tìm thấy mục khớp \"$searchQuery\""
                } else {
                    "Thư mục này đang trống"
                }
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#334155"))
            })
            emptyBox.addView(TextView(this).apply {
                text = if (searchQuery.isNotEmpty()) {
                    "Bấm \"Xóa lọc\" phía trên để hiện lại toàn bộ tệp."
                } else {
                    "Dùng thanh công cụ phía trên để nhập tệp, giải nén ZIP hoặc tạo tệp/thư mục mới."
                }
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
        val hiddenSuffix = if (!showHiddenFiles) {
            val hid = rawItems.count { it.name.startsWith(".") }
            if (hid > 0) "  (ẩn $hid)" else ""
        } else ""
        statusLeftLabel.text = "$folderCount thư mục  •  $fileCount tệp$hiddenSuffix  •  ${sortMode.label}"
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
                ).apply { bottomMargin = px(12) }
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
            background = null
            setPadding(px(4), px(4), px(4), px(4))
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

        inner.addView(makeIconView(getOrCreateIcon(rarity.iconKey), 74).apply {
            if (file.name.startsWith(".")) alpha = 0.85f
            (layoutParams as LinearLayout.LayoutParams).apply {
                topMargin = px(2)
                bottomMargin = px(5)
            }
        })

        inner.addView(TextView(this).apply {
            text = file.name
            textSize = 11.5f
            gravity = Gravity.CENTER
            maxLines = 2
            minLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(null, if (isDir) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(Color.parseColor("#0F172A"))
        })

        inner.addView(TextView(this).apply {
            text = if (isDir) {
                val cnt = safeListFiles(file).size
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
            textSize = 14f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            background = null
            setOnClickListener { showItemActionDialog(file) }
        }
        tile.addView(
            moreBtn,
            FrameLayout.LayoutParams(px(28), px(28), Gravity.TOP or Gravity.END)
        )

        return tile
    }

    private fun renderListItems(items: List<File>) {
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#F1F5F9"))
            setPadding(px(10), px(6), px(10), px(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        head.addView(TextView(this).apply {
            text = "Tên"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        head.addView(TextView(this).apply {
            text = "Cập nhật / Cỡ"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(px(120), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = px(10) }
        })
        head.addView(TextView(this).apply {
            text = "Thao tác"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(px(90), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        contentContainer.addView(head)
        contentContainer.addView(makeDivider("#E2E8F0", 1))

        for (file in items) {
            contentContainer.addView(makeDetailRow(file))
            contentContainer.addView(makeDivider("#F1F5F9", 1))
        }
    }

    private fun makeDetailRow(file: File): View {
        val isDir = file.isDirectory
        val rarity = rarityFor(file)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(px(8), px(7), px(6), px(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val leftClick = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (isDir) navigateTo(file) else onFileTapped(file)
            }
            setOnLongClickListener {
                showItemActionDialog(file)
                true
            }
        }
        leftClick.addView(makeIconView(getOrCreateIcon(rarity.iconKey), 34).apply {
            if (file.name.startsWith(".")) alpha = 0.85f
            (layoutParams as LinearLayout.LayoutParams).marginEnd = px(10)
        })
        leftClick.addView(TextView(this).apply {
            text = file.name
            textSize = 12f
            setTypeface(null, if (isDir) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(Color.parseColor("#0F172A"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(leftClick)

        val metaText = if (isDir) {
            val cnt = safeListFiles(file).size
            "$cnt mục • ${formatShortDate(file.lastModified())}"
        } else {
            "${formatSize(file.length())} • ${formatShortDate(file.lastModified())}"
        }
        row.addView(TextView(this).apply {
            text = metaText
            textSize = 9.5f
            gravity = Gravity.END
            setTextColor(Color.parseColor("#64748B"))
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(px(120), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = px(8) }
        })

        row.addView(makeMiniBtn("Menu", "#EFF6FF", "#1E3A5F", "#93C5FD") {
            showItemActionDialog(file)
        })
        row.addView(makeMiniBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
            showDeleteDialog(file)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = px(4)
        })

        return row
    }

    private fun updateNavButtonsState() {
        val canBack = backStack.isNotEmpty()
        val canFwd = forwardStack.isNotEmpty()
        val canUp = canGoUp(allowZoomOut = true)

        backBtn.isEnabled = canBack
        backBtn.alpha = if (canBack) 1f else 0.35f
        forwardBtn.isEnabled = canFwd
        forwardBtn.alpha = if (canFwd) 1f else 0.35f
        upBtn.isEnabled = canUp
        upBtn.alpha = if (canUp) 1f else 0.35f
    }

    private fun showSearchDialog() {
        lateinit var dialog: AlertDialog
        val shell = makeLightDialogShell("Lọc nhanh trong thư mục", friendlyRootName(rootDir))
        val input = EditText(this).apply {
            setText(searchQuery)
            hint = "Nhập tên tệp, đuôi (.log, .chd, .json...)..."
            textSize = 12.5f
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
        row.addView(makeToolbarBtn("Xóa lọc", "#F1F5F9", "#475569", "#CBD5E1") {
            searchQuery = ""
            updateToolbarToggles()
            refreshContent()
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(8) } })
        row.addView(makeToolbarBtn("Áp dụng", "#5CD2FA", "#0F2942", "#0284C7") {
            searchQuery = input.text.toString().trim()
            updateToolbarToggles()
            refreshContent()
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1.2f) })
        shell.addView(row)

        dialog = showLightDialog(shell)
    }

    private fun showItemActionDialog(file: File) {
        lateinit var dialog: AlertDialog
        val isDir = file.isDirectory
        val ext = file.extension.lowercase(Locale.US)
        val sub = if (isDir) {
            "Thư mục • ${safeListFiles(file).size} mục • ${formatShortDate(file.lastModified())}"
        } else {
            "${formatSize(file.length())} • ${formatShortDate(file.lastModified())}"
        }
        val shell = makeLightDialogShell(file.name, sub)

        shell.addView(TextView(this).apply {
            text = file.absolutePath
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, 0, 0, px(8))
        })

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(6) }
        }
        row1.addView(makeToolbarBtn(if (isDir) "Mở" else "Xem", "#5CD2FA", "#0F2942", "#0284C7") {
            dialog.dismiss()
            if (isDir) navigateTo(file) else onFileTapped(file)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row1.addView(makeToolbarBtn("Sao chép", "#EFF6FF", "#1E3A5F", "#93C5FD") {
            setClipboard(file, isMove = false)
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row1.addView(makeToolbarBtn("Cắt", "#FEF3C7", "#92400E", "#FBBF24") {
            setClipboard(file, isMove = true)
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f) })
        shell.addView(row1)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(6) }
        }
        row2.addView(makeToolbarBtn("Đổi tên", "#F8FAFC", "#1E3A5F", "#CBD5E1") {
            dialog.dismiss()
            showRenameDialog(file)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row2.addView(makeToolbarBtn("Chép path", "#E0F2FE", "#0369A1", "#7DD3FC") {
            copyTextToClipboard("path", file.absolutePath, "Đã chép đường dẫn thật!")
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row2.addView(makeToolbarBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
            dialog.dismiss()
            showDeleteDialog(file)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f) })
        shell.addView(row2)

        if (!isDir) {
            val row3 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(6) }
            }
            if (ext in ARCHIVE_EXTS) {
                row3.addView(makeToolbarBtn("Giải nén tại đây", "#DCFCE7", "#166534", "#4ADE80") {
                    dialog.dismiss()
                    extractLocalArchive(file)
                }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
            }
            row3.addView(makeToolbarBtn("Xuất / Lưu ra máy", "#F3E8FF", "#6B21A8", "#C084FC") {
                dialog.dismiss()
                startExportFile(file)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f) })
            shell.addView(row3)
        }

        shell.addView(makeToolbarBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(32)) })

        dialog = showLightDialog(wrapDialogScroll(shell))
    }

    private fun setClipboard(file: File, isMove: Boolean) {
        clipboardFile = file
        clipboardIsMove = isMove
        updateToolbarToggles()
        Toast.makeText(
            this,
            "Đã ${if (isMove) "cắt" else "sao chép"} '${file.name}' — đi tới thư mục đích rồi bấm 'Dán vào đây'.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun clearClipboard() {
        clipboardFile = null
        clipboardIsMove = false
        updateToolbarToggles()
    }

    private fun pasteClipboardHere() {
        val src = clipboardFile
        if (src == null || !src.exists()) {
            Toast.makeText(this, "Tệp nguồn không còn tồn tại!", Toast.LENGTH_SHORT).show()
            clearClipboard()
            return
        }
        val destDir = currentDir
        val isMove = clipboardIsMove

        val sameParent = src.parentFile?.absolutePath == destDir.absolutePath
        if (sameParent && isMove) {
            Toast.makeText(this, "'${src.name}' đã ở sẵn trong thư mục này!", Toast.LENGTH_SHORT).show()
            return
        }

        val defaultTarget = if (sameParent) resolveUniqueCopyTarget(destDir, src) else File(destDir, src.name)
        if (!isSafeTransfer(src, defaultTarget)) {
            Toast.makeText(this, "Không thể dán thư mục vào chính bên trong nó!", Toast.LENGTH_LONG).show()
            return
        }

        if (!sameParent && defaultTarget.exists()) {
            lateinit var dialog: AlertDialog
            val shell = makeLightDialogShell("Trùng tên tệp", defaultTarget.name)
            shell.addView(TextView(this).apply {
                text = "'${defaultTarget.name}' đã có trong thư mục này. Bạn muốn ghi đè hay giữ cả hai?"
                textSize = 11.5f
                setTextColor(Color.parseColor("#334155"))
                setPadding(0, 0, 0, px(10))
            })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeToolbarBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
                dialog.dismiss()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(5) } })
            row.addView(makeToolbarBtn("Giữ cả hai", "#E0F2FE", "#0369A1", "#7DD3FC") {
                dialog.dismiss()
                executeTransfer(src, resolveUniqueCopyTarget(destDir, src), isMove)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1.1f).apply { marginEnd = px(5) } })
            row.addView(makeToolbarBtn("Ghi đè", "#EF4444", "#FFFFFF", "#DC2626") {
                dialog.dismiss()
                executeTransfer(src, defaultTarget, isMove)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f) })
            shell.addView(row)
            dialog = showLightDialog(shell)
            return
        }

        executeTransfer(src, defaultTarget, isMove)
    }

    private fun isSafeTransfer(src: File, target: File): Boolean {
        if (!src.isDirectory) return true
        return try {
            val s = src.canonicalPath
            val t = target.canonicalPath
            t != s && !t.startsWith(s + File.separator)
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveUniqueCopyTarget(dir: File, src: File): File {
        val baseName = if (src.isDirectory || src.extension.isEmpty()) src.name else src.nameWithoutExtension
        val extSuffix = if (src.isDirectory || src.extension.isEmpty()) "" else ".${src.extension}"
        var idx = 1
        while (true) {
            val suffix = if (idx == 1) "_copy" else "_copy$idx"
            val candidate = File(dir, "$baseName$suffix$extSuffix")
            if (!candidate.exists()) return candidate
            idx++
        }
    }

    private fun executeTransfer(src: File, target: File, isMove: Boolean) {
        statusLeftLabel.text = if (isMove) "Đang di chuyển ${src.name}..." else "Đang sao chép ${src.name}..."
        Thread {
            var errMsg: String? = null
            try {
                if (!isSafeTransfer(src, target)) {
                    throw IllegalStateException("Đường dẫn đích không hợp lệ")
                }
                if (isMove) {
                    if (target.exists() && target.absolutePath != src.absolutePath) {
                        if (target.isDirectory) target.deleteRecursively() else target.delete()
                    }
                    if (!src.renameTo(target)) {
                        src.copyRecursively(target, overwrite = true)
                        if (src.isDirectory) src.deleteRecursively() else src.delete()
                    }
                } else {
                    if (src.isDirectory) {
                        src.copyRecursively(target, overwrite = true)
                    } else {
                        target.parentFile?.mkdirs()
                        src.inputStream().use { inp ->
                            FileOutputStream(target).use { fos -> inp.copyTo(fos) }
                        }
                    }
                }
            } catch (e: Exception) {
                errMsg = e.message
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (errMsg == null) {
                    Toast.makeText(
                        this,
                        if (isMove) "Đã chuyển '${target.name}'!" else "Đã sao chép '${target.name}'!",
                        Toast.LENGTH_SHORT
                    ).show()
                    if (isMove) clearClipboard()
                } else {
                    Toast.makeText(this, "Thao tác lỗi: $errMsg", Toast.LENGTH_LONG).show()
                }
                refreshAll()
            }
        }.start()
    }

    private fun onFileTapped(file: File) {
        val ext = file.extension.lowercase(Locale.US)
        when {
            isTextLikeFile(file) -> showTextEditorDialog(file)
            ext in IMAGE_EXTS -> showImagePreviewDialog(file)
            ext in ARCHIVE_EXTS -> showZipPreviewDialog(file)
            else -> showFileInfoDialog(file)
        }
    }

    private fun isTextLikeFile(file: File): Boolean {
        val name = file.name.lowercase(Locale.US)
        if (name in TEXT_EXACT_NAMES) return true
        val ext = file.extension.lowercase(Locale.US)
        if (ext in EDITABLE_EXTS) return true
        return name.startsWith(".opsu") && ext !in setOf("db", "sqlite")
    }

    private fun showFileInfoDialog(file: File) {
        lateinit var dialog: AlertDialog
        val shell = makeLightDialogShell(file.name, "Thông tin tệp")
        shell.addView(TextView(this).apply {
            text = "Kích thước: ${formatSize(file.length())}\nCập nhật: ${formatFullDate(file.lastModified())}\nẢo: ${buildWindowsPathString()}\\${file.name}\nThật: ${file.absolutePath}"
            textSize = 11f
            setTextColor(Color.parseColor("#334155"))
            setTextIsSelectable(true)
            setPadding(0, 0, 0, px(12))
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeToolbarBtn("Xuất tệp", "#F3E8FF", "#6B21A8", "#C084FC") {
            dialog.dismiss()
            startExportFile(file)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row.addView(makeToolbarBtn("Menu khác", "#EFF6FF", "#1E3A5F", "#93C5FD") {
            dialog.dismiss()
            showItemActionDialog(file)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row.addView(makeToolbarBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f) })
        shell.addView(row)
        dialog = showLightDialog(wrapDialogScroll(shell))
    }

    private fun showTextEditorDialog(file: File) {
        val isLarge = file.length() > EDITABLE_MAX_BYTES
        val content = try {
            if (isLarge) readTailText(file, TAIL_PREVIEW_BYTES) else file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            Toast.makeText(this, "Không đọc được tệp: ${e.message}", Toast.LENGTH_SHORT).show()
            return
        }

        lateinit var dialog: AlertDialog
        val subtitle = if (isLarge) {
            "Chỉ đọc (${formatSize(file.length())} — đang hiện ${TAIL_PREVIEW_BYTES / 1024} KB cuối)"
        } else {
            "Xem / Sửa • ${formatSize(file.length())}"
        }
        val shell = makeLightDialogShell(file.name, subtitle)

        if (isLarge) {
            val tv = TextView(this).apply {
                text = content
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor("#0F172A"))
                setTextIsSelectable(true)
                setPadding(px(10), px(8), px(10), px(8))
            }
            val viewerScroll = ScrollView(this).apply {
                background = cardBg("#F8FAFC", 9f, "#CBD5E1", 1.1f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    px(190)
                ).apply { bottomMargin = px(10) }
                addView(tv)
            }
            shell.addView(viewerScroll)

            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(makeToolbarBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
                dialog.dismiss()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) } })
            row.addView(makeToolbarBtn("Chép đoạn này", "#E0F2FE", "#0369A1", "#7DD3FC") {
                val safe = if (content.length > CLIPBOARD_MAX_CHARS) content.takeLast(CLIPBOARD_MAX_CHARS) else content
                copyTextToClipboard(file.name, safe, "Đã chép nội dung!")
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1.2f).apply { marginEnd = px(6) } })
            row.addView(makeToolbarBtn("Xuất tệp", "#F3E8FF", "#6B21A8", "#C084FC") {
                dialog.dismiss()
                startExportFile(file)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f) })
            shell.addView(row)
        } else {
            val editor = EditText(this).apply {
                setText(content)
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor("#0F172A"))
                background = cardBg("#F8FAFC", 9f, "#CBD5E1", 1.1f)
                setPadding(px(10), px(8), px(10), px(8))
                gravity = Gravity.TOP or Gravity.START
                setMinLines(6)
                setMaxLines(10)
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
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) } })
            row.addView(makeToolbarBtn("Chép", "#E0F2FE", "#0369A1", "#7DD3FC") {
                val txt = editor.text.toString()
                val safe = if (txt.length > CLIPBOARD_MAX_CHARS) txt.takeLast(CLIPBOARD_MAX_CHARS) else txt
                copyTextToClipboard(file.name, safe, "Đã chép toàn bộ nội dung!")
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 0.9f).apply { marginEnd = px(6) } })
            row.addView(makeToolbarBtn("Lưu", "#2B3E5C", "#FDE047", "#38BDF8") {
                try {
                    file.writeText(editor.text.toString(), Charsets.UTF_8)
                    Toast.makeText(this, "Đã lưu ${file.name}", Toast.LENGTH_SHORT).show()
                    refreshContent()
                    dialog.dismiss()
                } catch (e: Exception) {
                    Toast.makeText(this, "Lỗi lưu tệp: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1.1f) })
            shell.addView(row)
        }

        dialog = showLightDialog(wrapDialogScroll(shell))
    }

    private fun readTailText(file: File, maxBytes: Int): String {
        val len = file.length()
        if (len <= 0L) return ""
        return RandomAccessFile(file, "r").use { raf ->
            val toRead = minOf(len, maxBytes.toLong()).toInt()
            val skipped = len > toRead.toLong()
            if (skipped) raf.seek(len - toRead.toLong())
            val buf = ByteArray(toRead)
            raf.readFully(buf)
            val body = String(buf, Charsets.UTF_8)
            if (skipped) "...(đã cắt phần đầu, hiện ${toRead / 1024} KB cuối)...\n$body" else body
        }
    }

    private fun showImagePreviewDialog(file: File) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            showFileInfoDialog(file)
            return
        }
        var sample = 1
        while (bounds.outWidth / sample > 1280 || bounds.outHeight / sample > 1280) {
            sample *= 2
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        if (bmp == null) {
            showFileInfoDialog(file)
            return
        }

        lateinit var dialog: AlertDialog
        var darkBg = false
        val shell = makeLightDialogShell(
            file.name,
            "${bounds.outWidth}×${bounds.outHeight} px • ${formatSize(file.length())}"
        )
        val imgBox = FrameLayout(this).apply {
            background = cardBg("#F1F5F9", 10f, "#CBD5E1", 1f)
            setPadding(px(8), px(8), px(8), px(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                px(185)
            ).apply { bottomMargin = px(10) }
        }
        val iv = ImageView(this).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        imgBox.addView(iv)
        shell.addView(imgBox)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bgBtn = makeToolbarBtn("Nền tối", "#1E293B", "#FDE047", "#38BDF8") {
            darkBg = !darkBg
            imgBox.background = cardBg(if (darkBg) "#0F172A" else "#F1F5F9", 10f, "#CBD5E1", 1f)
        }
        row.addView(bgBtn.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row.addView(makeToolbarBtn("Xuất tệp", "#F3E8FF", "#6B21A8", "#C084FC") {
            dialog.dismiss()
            startExportFile(file)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row.addView(makeToolbarBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f) })
        shell.addView(row)

        dialog = showLightDialog(wrapDialogScroll(shell))
    }

    private fun showZipPreviewDialog(file: File) {
        val report = try {
            val isJar = file.extension.equals("jar", ignoreCase = true)
            if (isJar) {
                JarFile(file).use { jf ->
                    val mfMain = jf.manifest?.mainAttributes?.getValue("Main-Class")?.trim()
                    val mfCp = jf.manifest?.mainAttributes?.getValue("Class-Path")?.trim()
                    val names = jf.entries().toList().map { it.name }
                    buildString {
                        appendLine("Tổng mục: ${names.size}")
                        appendLine("Main-Class: ${mfMain ?: "(không có)"}")
                        if (!mfCp.isNullOrEmpty()) appendLine("Class-Path: $mfCp")
                        appendLine("────────────────────────")
                        names.take(80).forEach { appendLine(it) }
                        if (names.size > 80) append("...(còn ${names.size - 80} mục khác)...")
                    }
                }
            } else {
                ZipFile(file).use { zf ->
                    val names = zf.entries().toList().map { it.name }
                    buildString {
                        appendLine("Tổng mục: ${names.size}")
                        appendLine("────────────────────────")
                        names.take(80).forEach { appendLine(it) }
                        if (names.size > 80) append("...(còn ${names.size - 80} mục khác)...")
                    }
                }
            }
        } catch (e: Exception) {
            "Không đọc được nội dung nén: ${e.message}"
        }

        lateinit var dialog: AlertDialog
        val shell = makeLightDialogShell(file.name, "Xem tệp nén • ${formatSize(file.length())}")
        val tv = TextView(this).apply {
            text = report
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#0F172A"))
            setTextIsSelectable(true)
            setPadding(px(10), px(8), px(10), px(8))
        }
        val scroll = ScrollView(this).apply {
            background = cardBg("#F8FAFC", 9f, "#CBD5E1", 1.1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                px(180)
            ).apply { bottomMargin = px(10) }
            addView(tv)
        }
        shell.addView(scroll)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeToolbarBtn("Giải nén", "#DCFCE7", "#166534", "#4ADE80") {
            dialog.dismiss()
            extractLocalArchive(file)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1.1f).apply { marginEnd = px(6) } })
        row.addView(makeToolbarBtn("Xuất tệp", "#F3E8FF", "#6B21A8", "#C084FC") {
            dialog.dismiss()
            startExportFile(file)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) } })
        row.addView(makeToolbarBtn("Đóng", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(34), 0.9f) })
        shell.addView(row)

        dialog = showLightDialog(wrapDialogScroll(shell))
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
                refreshAll()
                dialog.dismiss()
            } else {
                Toast.makeText(this, "Không tạo được thư mục '$name'", Toast.LENGTH_SHORT).show()
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1.2f) })
        shell.addView(row)

        dialog = showLightDialog(shell)
    }

    private fun showCreateFileDialog() {
        lateinit var dialog: AlertDialog
        val shell = makeLightDialogShell("Tạo tệp văn bản mới", buildWindowsPathString())
        val input = EditText(this).apply {
            hint = "Ví dụ: notes.txt, config.json, script.lua..."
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
        row.addView(makeToolbarBtn("Tạo & Mở", "#FEF08A", "#854D0E", "#EAB308") {
            val name = sanitizeName(input.text.toString().trim())
            if (name.isEmpty()) return@makeToolbarBtn
            val file = File(currentDir, name)
            if (file.exists()) {
                Toast.makeText(this, "Tên '$name' đã tồn tại!", Toast.LENGTH_SHORT).show()
                return@makeToolbarBtn
            }
            try {
                if (file.createNewFile()) {
                    refreshAll()
                    dialog.dismiss()
                    if (isTextLikeFile(file)) showTextEditorDialog(file)
                } else {
                    Toast.makeText(this, "Không tạo được tệp '$name'", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Lỗi tạo tệp: ${e.message}", Toast.LENGTH_SHORT).show()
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
                if (clipboardFile?.absolutePath == file.absolutePath) clearClipboard()
                refreshAll()
                dialog.dismiss()
            } else {
                Toast.makeText(this, "Đổi tên thất bại!", Toast.LENGTH_SHORT).show()
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1.2f) })
        shell.addView(row)

        dialog = showLightDialog(shell)
    }

    private fun showDeleteDialog(file: File) {
        val parentAbs = file.parentFile?.absolutePath
        val nameLower = file.name.lowercase(Locale.US)
        if (parentAbs == appDataDir.absolutePath && nameLower in HARD_PROTECTED_DATA_CHILDREN) {
            Toast.makeText(this, "Đã khóa bảo vệ thư mục hệ thống '${file.name}' để tránh hỏng ứng dụng!", Toast.LENGTH_LONG).show()
            return
        }

        val isRisky = (parentAbs == appDataDir.absolutePath || parentAbs == filesDir.absolutePath) &&
            (nameLower in SOFT_WARN_ROOT_NAMES || nameLower.startsWith("minecraft"))

        lateinit var dialog: AlertDialog
        val kind = if (file.isDirectory) "thư mục (và toàn bộ tệp bên trong)" else "tệp"
        val shell = makeLightDialogShell(
            if (isRisky) "⚠ Cảnh báo xóa thư mục quan trọng" else "Xác nhận xóa",
            "Thao tác không thể hoàn tác"
        )
        shell.addView(TextView(this).apply {
            text = if (isRisky) {
                "\"${file.name}\" là thư mục dữ liệu/mô-đun chính. Xóa đi có thể làm mất JRE, game, ROM hoặc save đang lưu!\n\nBạn vẫn chắc chắn muốn xóa?"
            } else {
                "Bạn có chắc muốn xóa $kind:\n\"${file.name}\"?"
            }
            textSize = 11.5f
            setTextColor(Color.parseColor(if (isRisky) "#B45309" else "#334155"))
            setPadding(0, 0, 0, px(12))
        })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(makeToolbarBtn("Hủy", "#F1F5F9", "#475569", "#CBD5E1") {
            dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(8) } })
        row.addView(makeToolbarBtn("Xóa", "#EF4444", "#FFFFFF", "#DC2626") {
            dialog.dismiss()
            statusLeftLabel.text = "Đang xóa ${file.name}..."
            Thread {
                val ok = try {
                    if (file.isDirectory) file.deleteRecursively() else file.delete()
                } catch (_: Exception) {
                    false
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (clipboardFile?.absolutePath == file.absolutePath) clearClipboard()
                    Toast.makeText(this, if (ok) "Đã xóa ${file.name}" else "Không xóa được!", Toast.LENGTH_SHORT).show()
                    refreshAll()
                }
            }.start()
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

    private fun wrapDialogScroll(content: View): ScrollView {
        return ScrollView(this).apply {
            background = ColorDrawable(Color.TRANSPARENT)
            addView(content)
        }
    }

    private fun showLightDialog(content: View): AlertDialog {
        return AlertDialog.Builder(this).setView(content).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { enableImmersiveMode() }
            show()
        }
    }

    private fun copyTextToClipboard(label: String, text: String, toastMsg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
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

    @Suppress("DEPRECATION")
    private fun startExportFile(file: File) {
        pendingExportFile = file
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_TITLE, file.name)
        }
        try {
            startActivityForResult(intent, REQ_EXPORT_FILE)
        } catch (e: Exception) {
            pendingExportFile = null
            Toast.makeText(this, "Không mở được nơi lưu tệp: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        enableImmersiveMode()
        if (resultCode != Activity.RESULT_OK || data == null) {
            if (requestCode == REQ_EXPORT_FILE) pendingExportFile = null
            return
        }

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
            REQ_EXPORT_FILE -> {
                val src = pendingExportFile
                pendingExportFile = null
                val uri = data.data ?: return
                if (src != null && src.exists()) exportFileToUri(src, uri)
            }
        }
    }

    private fun exportFileToUri(src: File, dstUri: Uri) {
        statusLeftLabel.text = "Đang xuất ${src.name}..."
        Thread {
            var errMsg: String? = null
            try {
                contentResolver.openOutputStream(dstUri)?.use { out ->
                    src.inputStream().use { inp -> inp.copyTo(out) }
                } ?: throw IllegalStateException("Không mở được tệp đích")
            } catch (e: Exception) {
                errMsg = e.message
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    if (errMsg == null) "Đã xuất '${src.name}' thành công!" else "Lỗi xuất tệp: $errMsg",
                    Toast.LENGTH_LONG
                ).show()
                refreshContent()
            }
        }.start()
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
                refreshAll()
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

                val (extractedFiles, targetLabel) = extractZipFileCore(tmpZip, zipName, destDir)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(
                        this,
                        "Đã giải nén $extractedFiles tệp vào '$targetLabel'!",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshAll()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this, "Lỗi giải nén ZIP: ${e.message}", Toast.LENGTH_LONG).show()
                    refreshAll()
                }
            } finally {
                tmpZip.delete()
            }
        }.start()
    }

    private fun extractLocalArchive(archive: File) {
        val destDir = currentDir
        statusLeftLabel.text = "Đang giải nén ${archive.name}..."
        Thread {
            try {
                val (extractedFiles, targetLabel) = extractZipFileCore(archive, archive.name, destDir)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(
                        this,
                        "Đã giải nén $extractedFiles tệp vào '$targetLabel'!",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshAll()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this, "Lỗi giải nén: ${e.message}", Toast.LENGTH_LONG).show()
                    refreshAll()
                }
            }
        }.start()
    }

    private fun extractZipFileCore(zipFile: File, displayName: String, destDir: File): Pair<Int, String> {
        var extractedFiles = 0
        var targetLabel = destDir.name

        ZipFile(zipFile).use { zf ->
            val entries = zf.entries().toList().filter { e ->
                val n = e.name.trimStart('/')
                n.isNotEmpty() && !n.startsWith("__MACOSX/") &&
                    !n.endsWith("/.DS_Store") && n != ".DS_Store"
            }
            if (entries.isEmpty()) throw IllegalStateException("Tệp nén trống!")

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
                val base = displayName.replace(
                    Regex("\\.(zip|jar|osz|osk|mrpack|apk)$", RegexOption.IGNORE_CASE),
                    ""
                ).ifBlank { "pack_${System.currentTimeMillis()}" }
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
        return extractedFiles to targetLabel
    }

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
                while (bounds.outWidth / sample > 320 || bounds.outHeight / sample > 320) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                assets.open(path).use { inp ->
                    val bmp = BitmapFactory.decodeStream(inp, null, opts)
                    if (bmp != null) return bmp
                }
            } catch (_: Exception) {
            }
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
        } catch (_: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.replace("/", "_").replace("\\", "_").replace("..", "").trim()
        return if (cleaned == ".") "" else cleaned
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / 1048576.0)
            else -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
        }
    }

    private fun formatShortDate(ms: Long): String {
        if (ms <= 0L) return ""
        return SimpleDateFormat("dd/MM/yy", Locale.US).format(Date(ms))
    }

    private fun formatFullDate(ms: Long): String {
        if (ms <= 0L) return "Không rõ"
        return SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(Date(ms))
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
        if (!::rootDir.isInitialized || !::currentDir.isInitialized) {
            super.onBackPressed()
            return
        }
        when {
            backStack.isNotEmpty() -> goBackHistory()
            searchQuery.isNotEmpty() -> {
                searchQuery = ""
                updateToolbarToggles()
                refreshContent()
            }
            canGoUp(allowZoomOut = false) -> goUpDirectory(allowZoomOut = false)
            else -> super.onBackPressed()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }
}

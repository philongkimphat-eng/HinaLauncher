package com.hinalauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Lõi trình duyệt nổi (SCHALE) gắn trực tiếp lên một FrameLayout gốc.
 * - Lazy-init WebView: chỉ cấp phát khi gọi show()/open() lần đầu.
 * - An toàn với WebView khác trong cùng process (không gọi pauseTimers() toàn cục).
 */
class HinaBrowserOverlay(
    private val activity: Activity,
    private val root: FrameLayout,
    private val dismissOnOutsideTap: Boolean = false,
    private val onVisibilityChanged: ((Boolean) -> Unit)? = null,
    private val onFullscreenChanged: ((Boolean) -> Unit)? = null
) {

    enum class SearchEngine(val id: String, val label: String, val urlTemplate: String) {
        GOOGLE("google", "Google", "https://www.google.com/search?q=%s"),
        YOUTUBE("youtube", "YouTube", "https://m.youtube.com/results?search_query=%s"),
        DUCKDUCKGO("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
        WIKI_VI("wiki", "Wiki VI", "https://vi.wikipedia.org/w/index.php?search=%s");

        fun buildSearchUrl(query: String): String {
            val encoded = URLEncoder.encode(query.trim(), "UTF-8")
            return String.format(urlTemplate, encoded)
        }

        companion object {
            fun fromId(id: String?): SearchEngine =
                values().firstOrNull { it.id == id } ?: GOOGLE
        }
    }

    data class BookmarkItem(val title: String, val url: String)
    data class HistoryItem(val title: String, val url: String, val ts: Long)

    private data class QuickTile(val label: String, val glyph: String, val bgHex: String, val fgHex: String, val url: String)

    companion object {
        private const val PREF_NAME = "hina_browser_prefs"
        private const val KEY_ENGINE = "default_engine"
        private const val KEY_DESKTOP = "desktop_mode"
        private const val KEY_BOOKMARKS = "bookmarks_json"
        private const val KEY_HISTORY = "history_json"
        private const val MAX_BOOKMARKS = 30
        private const val MAX_HISTORY = 25

        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val QUICK_TILES = listOf(
            QuickTile("YouTube", "▶", "#FEE2E2", "#DC2626", "https://m.youtube.com"),
            QuickTile("Google", "G", "#DBEAFE", "#2563EB", "https://www.google.com"),
            QuickTile("Wiki VI", "W", "#F1F5F9", "#334155", "https://vi.wikipedia.org"),
            QuickTile("GitHub", "GH", "#E2E8F0", "#0F172A", "https://github.com"),
            QuickTile("Modrinth", "M", "#DCFCE7", "#15803D", "https://modrinth.com"),
            QuickTile("CurseForge", "CF", "#FFEDD5", "#C2410C", "https://www.curseforge.com")
        )

        private val IPV4_OR_LOCAL_REGEX = Regex(
            "^(localhost|(\\d{1,3}\\.){3}\\d{1,3})(:\\d+)?(/.*)?$",
            RegexOption.IGNORE_CASE
        )

        /**
         * Biến chuỗi người dùng nhập thành URL hợp lệ hoặc URL tìm kiếm.
         */
        fun resolveInput(raw: String, engine: SearchEngine): String? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            if (s.equals("about:blank", ignoreCase = true)) return "about:blank"
            if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
                return s
            }
            if (!s.contains(' ') && IPV4_OR_LOCAL_REGEX.matches(s)) {
                return "http://$s"
            }
            val looksLikeDomain = !s.contains(' ') &&
                s.contains('.') &&
                !s.startsWith('.') &&
                !s.endsWith('.') &&
                !s.contains("..")
            if (looksLikeDomain) {
                return "https://$s"
            }
            return engine.buildSearchUrl(s)
        }
    }

    private val prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private val d: Float get() = activity.resources.displayMetrics.density
    private fun px(v: Int): Int = (v * d + 0.5f).toInt()

    private var defaultEngine: SearchEngine = SearchEngine.fromId(prefs.getString(KEY_ENGINE, SearchEngine.GOOGLE.id))
    private var desktopMode: Boolean = prefs.getBoolean(KEY_DESKTOP, false)
    private val bookmarks = mutableListOf<BookmarkItem>()
    private val history = mutableListOf<HistoryItem>()

    private var viewportW = 0
    private var viewportH = 0
    private var isOpen = false
    private var isMaximized = false
    private var showingHome = true
    private var isLoading = false
    private var hasPositionedWindow = false
    private var windowX = 0f
    private var windowY = 0f
    private var currentUrl: String = ""
    private var currentTitle: String = "Trang chủ"

    private var defaultUserAgent: String? = null
    private var webView: WebView? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val backdrop: View
    private val panel: LinearLayout
    private val headerBar: LinearLayout
    private val titleText: TextView
    private val modeBadge: TextView
    private val maxBtn: TextView
    private val backBtn: TextView
    private val fwdBtn: TextView
    private val reloadBtn: TextView
    private val addressBar: EditText
    private val progressBar: ProgressBar
    private val contentWrap: FrameLayout
    private val homeView: ScrollView
    private val homeSearchInput: EditText
    private val homeEngineRow: LinearLayout
    private val bookmarksContainer: LinearLayout
    private val historyContainer: LinearLayout
    private val fullscreenContainer: FrameLayout

    private val layoutListener = View.OnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
        val w = r - l
        val h = b - t
        if (w > 0 && h > 0 && (w != viewportW || h != viewportH)) {
            viewportW = w
            viewportH = h
            if (isOpen) applyPanelGeometry(resetCenter = !hasPositionedWindow)
        }
    }

    init {
        loadStorage()

        backdrop = View(activity).apply {
            setBackgroundColor(Color.parseColor("#660F172A"))
            visibility = View.GONE
            elevation = 0f
            isClickable = true
            setOnClickListener {
                if (dismissOnOutsideTap) hide()
            }
        }
        root.addView(backdrop, matchParent())

        // Tránh clipToOutline + elevation trên khung chứa WebView để không gây lỗi HWUI/chớp trắng tràn khung
        panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#F8FBFF", 12f, "#7DD3FC", 1.8f)
            setPadding(px(2), px(2), px(2), px(8))
            visibility = View.GONE
            elevation = 0f
            clipChildren = true
            clipToPadding = true
            isClickable = true
        }

        // --- Header / thanh kéo ---
        headerBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = headerBg(10f)
            setPadding(px(10), px(5), px(6), px(5))
        }

        headerBar.addView(TextView(activity).apply {
            text = "◎"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E0F2FE"))
            setPadding(0, 0, px(6), 0)
        })

        titleText = TextView(activity).apply {
            text = "HINA BROWSER"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerBar.addView(titleText)

        modeBadge = headerChip(if (desktopMode) "PC" else "MB") {
            toggleDesktopMode()
        }
        headerBar.addView(modeBadge, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, px(24)
        ).apply { marginEnd = px(4) })

        maxBtn = headerChip("□") {
            isMaximized = !isMaximized
            maxBtn.text = if (isMaximized) "❐" else "□"
            applyPanelGeometry(resetCenter = false)
        }
        headerBar.addView(maxBtn, LinearLayout.LayoutParams(
            px(28), px(24)
        ).apply { marginEnd = px(4) })

        val closeBtn = TextView(activity).apply {
            text = "✕"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = cardBg("#66EF4444", 7f, "#FECACA", 1f)
            setOnClickListener { hide() }
        }
        headerBar.addView(closeBtn, LinearLayout.LayoutParams(px(28), px(24)))
        panel.addView(headerBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        attachDragHandle(headerBar)

        // --- Thanh điều hướng + URL / Search ---
        val navBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#EFF6FF"))
            setPadding(px(6), px(5), px(6), px(5))
        }

        backBtn = navIconBtn("‹") { goBackStep() }
        fwdBtn = navIconBtn("›") {
            val wv = webView ?: return@navIconBtn
            if (showingHome && currentUrl.isNotEmpty()) {
                showWebSurface()
            } else if (wv.canGoForward()) {
                wv.goForward()
            }
            updateNavState()
        }
        reloadBtn = navIconBtn("↻") {
            val wv = webView ?: return@navIconBtn
            if (showingHome) return@navIconBtn
            resumeWebSurface(wv)
            if (isLoading) wv.stopLoading() else wv.reload()
        }
        val homeBtn = navIconBtn("⌂") { showHome() }

        navBar.addView(backBtn, navBtnLp())
        navBar.addView(fwdBtn, navBtnLp())
        navBar.addView(reloadBtn, navBtnLp())
        navBar.addView(homeBtn, navBtnLp())

        addressBar = EditText(activity).apply {
            hint = "Tìm ${defaultEngine.label} hoặc nhập URL..."
            textSize = 12f
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#64748B"))
            setSingleLine(true)
            setSelectAllOnFocus(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            background = cardBg("#FFFFFF", 9f, "#93C5FD", 1.1f)
            setPadding(px(9), px(4), px(9), px(4))
            setOnEditorActionListener { _, actionId, event ->
                val enterDown = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_SEARCH ||
                    actionId == EditorInfo.IME_ACTION_DONE || enterDown
                ) {
                    submitInput(text.toString())
                    true
                } else {
                    false
                }
            }
        }
        navBar.addView(addressBar, LinearLayout.LayoutParams(
            0, px(31), 1f
        ).apply { marginStart = px(3); marginEnd = px(4) })

        val goBtn = TextView(activity).apply {
            text = "Đi"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = cardBg("#0EA5E9", 8f, "#0284C7", 1f)
            setOnClickListener { submitInput(addressBar.text.toString()) }
        }
        navBar.addView(goBtn, LinearLayout.LayoutParams(px(36), px(30)).apply { marginEnd = px(3) })

        val moreBtn = navIconBtn("⋮") { openMoreMenu() }
        navBar.addView(moreBtn, LinearLayout.LayoutParams(px(28), px(30)))

        panel.addView(navBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // --- Thanh tiến trình mảnh chạy đúng % ---
        progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.INVISIBLE
            val trackBg = GradientDrawable().apply {
                setColor(Color.parseColor("#E0F2FE"))
            }
            val fillClip = ClipDrawable(
                GradientDrawable().apply { setColor(Color.parseColor("#38BDF8")) },
                Gravity.START,
                ClipDrawable.HORIZONTAL
            )
            progressDrawable = LayerDrawable(arrayOf(trackBg, fillClip)).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
        }
        panel.addView(progressBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, px(3)
        ))

        // --- Khu nội dung (Home native + WebView lazy) ---
        contentWrap = FrameLayout(activity).apply {
            setBackgroundColor(Color.parseColor("#F8FBFF"))
            clipChildren = true
            clipToPadding = true
        }
        panel.addView(contentWrap, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        homeSearchInput = EditText(activity)
        homeEngineRow = LinearLayout(activity)
        bookmarksContainer = LinearLayout(activity)
        historyContainer = LinearLayout(activity)
        homeView = buildHomeView()
        contentWrap.addView(homeView, matchParent())

        root.addView(panel, FrameLayout.LayoutParams(px(640), px(380)))

        // --- Lớp fullscreen cho video YouTube ---
        fullscreenContainer = FrameLayout(activity).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            elevation = 0f
        }
        root.addView(fullscreenContainer, matchParent())

        root.addOnLayoutChangeListener(layoutListener)
        viewportW = root.width
        viewportH = root.height
        updateNavState()
    }

    // ==================== API GẮN NÚT SAU ====================

    fun show(initialUrlOrQuery: String? = null) {
        if (!isOpen) {
            isOpen = true
            backdrop.visibility = View.VISIBLE
            panel.visibility = View.VISIBLE
            backdrop.bringToFront()
            panel.bringToFront()
            if (root.width > 0 && root.height > 0) {
                viewportW = root.width
                viewportH = root.height
                applyPanelGeometry(resetCenter = !hasPositionedWindow)
            } else {
                root.post {
                    viewportW = root.width
                    viewportH = root.height
                    applyPanelGeometry(resetCenter = !hasPositionedWindow)
                }
            }
            if (!showingHome) {
                webView?.let { resumeWebSurface(it) }
            }
            onVisibilityChanged?.invoke(true)
        }
        if (!initialUrlOrQuery.isNullOrBlank()) {
            submitInput(initialUrlOrQuery)
        } else if (showingHome) {
            rebuildHomeLists()
        }
    }

    fun hide(pauseMedia: Boolean = true) {
        if (!isOpen) return
        hideKeyboard()
        if (customView != null) exitFullscreenVideo()
        if (pauseMedia) pauseWebMedia(pauseCompositor = true)
        isOpen = false
        panel.visibility = View.GONE
        backdrop.visibility = View.GONE
        onVisibilityChanged?.invoke(false)
    }

    fun toggle() {
        if (isOpen) hide() else show()
    }

    fun isShowing(): Boolean = isOpen

    fun open(urlOrQuery: String) {
        show(urlOrQuery)
    }

    fun search(query: String, engine: SearchEngine = defaultEngine) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            show()
            return
        }
        show()
        loadUrlInternal(engine.buildSearchUrl(trimmed))
    }

    /**
     * Gọi từ nút Back / OnBackPressedCallback. Trả về true nếu trình duyệt đã xử lý.
     */
    fun handleBack(): Boolean {
        if (customView != null) {
            exitFullscreenVideo()
            return true
        }
        if (!isOpen) return false
        if (!showingHome) {
            goBackStep()
            return true
        }
        hide()
        return true
    }

    fun onHostPause() {
        pauseWebMedia(pauseCompositor = true)
    }

    fun onHostResume() {
        if (isOpen && !showingHome) {
            webView?.let { resumeWebSurface(it) }
        }
    }

    fun release() {
        if (customView != null) exitFullscreenVideo()
        root.removeOnLayoutChangeListener(layoutListener)
        webView?.let { wv ->
            wv.stopLoading()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webView = null
        (fullscreenContainer.parent as? ViewGroup)?.removeView(fullscreenContainer)
        (panel.parent as? ViewGroup)?.removeView(panel)
        (backdrop.parent as? ViewGroup)?.removeView(backdrop)
    }

    // ==================== NỘI BỘ ====================

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(): WebView {
        webView?.let { return it }

        val wv = WebView(activity).apply {
            setBackgroundColor(Color.parseColor("#F8FBFF"))
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true
            isFocusableInTouchMode = true

            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                cacheMode = WebSettings.LOAD_DEFAULT
                setSupportMultipleWindows(false)
                defaultUserAgent = userAgentString
                if (desktopMode) userAgentString = DESKTOP_UA
            }

            setDownloadListener { url, _, _, _, _ ->
                if (url.isNullOrBlank()) return@setDownloadListener
                showDownloadDialog(url)
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    val scheme = uri.scheme?.lowercase() ?: return true
                    if (scheme == "http" || scheme == "https" || scheme == "about" ||
                        scheme == "data" || scheme == "blob"
                    ) {
                        return false
                    }
                    return handleExternalScheme(uri.toString())
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (showingHome) return
                    isLoading = true
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        if (!addressBar.hasFocus()) addressBar.setText(url)
                    }
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = 10
                    updateNavState()
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    if (showingHome || url.isNullOrBlank() || url == "about:blank") return
                    currentUrl = url
                    if (!addressBar.hasFocus()) addressBar.setText(url)
                    updateNavState()
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (showingHome) return
                    isLoading = false
                    progressBar.visibility = View.INVISIBLE
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        if (!addressBar.hasFocus()) addressBar.setText(url)
                        val title = view?.title?.takeIf { it.isNotBlank() } ?: hostOf(url)
                        currentTitle = title
                        titleText.text = title
                        if (url != "about:blank") pushHistory(title, url)
                    }
                    updateNavState()
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (showingHome) return
                    progressBar.progress = newProgress.coerceIn(0, 100)
                    if (newProgress >= 100) {
                        progressBar.visibility = View.INVISIBLE
                        isLoading = false
                    } else {
                        progressBar.visibility = View.VISIBLE
                        isLoading = true
                    }
                    updateNavState()
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (showingHome) return
                    if (!title.isNullOrBlank()) {
                        currentTitle = title
                        titleText.text = title
                    }
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) return
                    if (customView != null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    customView = view
                    customViewCallback = callback
                    fullscreenContainer.removeAllViews()
                    fullscreenContainer.addView(view, matchParent())
                    fullscreenContainer.visibility = View.VISIBLE
                    fullscreenContainer.bringToFront()
                    panel.visibility = View.GONE
                    backdrop.visibility = View.GONE
                    onFullscreenChanged?.invoke(true)
                }

                override fun onHideCustomView() {
                    exitFullscreenVideo()
                }
            }
        }

        contentWrap.addView(wv, 0, matchParent())
        wv.visibility = if (showingHome) View.GONE else View.VISIBLE
        webView = wv
        return wv
    }

    private fun buildHomeView(): ScrollView {
        val scroll = ScrollView(activity).apply {
            setBackgroundColor(Color.parseColor("#F8FBFF"))
            isVerticalScrollBarEnabled = true
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(16))
        }
        scroll.addView(body)

        // Banner ngắn
        body.addView(TextView(activity).apply {
            text = "Tìm nhanh trên web"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
        })
        body.addView(TextView(activity).apply {
            text = "Chọn công cụ, gõ từ khóa hoặc mở lối tắt bên dưới."
            textSize = 10.5f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, px(1), 0, px(8))
        })

        // Ô search trên trang chủ
        val searchRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(7) }
        }
        homeSearchInput.apply {
            hint = "VD: cách fix mod Fabric, soundtrack Narcissu..."
            textSize = 12.5f
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = cardBg("#FFFFFF", 10f, "#7DD3FC", 1.3f)
            setPadding(px(11), px(6), px(11), px(6))
            setOnEditorActionListener { _, actionId, event ->
                val enterDown = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO || enterDown) {
                    val q = text.toString()
                    if (q.isNotBlank()) submitInput(q)
                    true
                } else false
            }
        }
        searchRow.addView(homeSearchInput, LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) })
        searchRow.addView(TextView(activity).apply {
            text = "Tìm"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = cardBg("#0EA5E9", 10f, "#0284C7", 1.1f)
            setOnClickListener {
                val q = homeSearchInput.text.toString()
                if (q.isNotBlank()) submitInput(q)
            }
        }, LinearLayout.LayoutParams(px(52), px(36)))
        body.addView(searchRow)

        // Hàng chọn công cụ search
        homeEngineRow.apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(12) }
        }
        rebuildEngineChips()
        body.addView(homeEngineRow)

        // Lối tắt nhanh (cuộn ngang nếu màn hẹp)
        body.addView(sectionTitle("Lối tắt nhanh"))
        val tileScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(12) }
        }
        val tileRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        QUICK_TILES.forEach { qt ->
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(px(68), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = px(8)
                }
                setOnClickListener { loadUrlInternal(qt.url) }
            }
            col.addView(TextView(activity).apply {
                text = qt.glyph
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(qt.fgHex))
                gravity = Gravity.CENTER
                background = cardBg(qt.bgHex, 12f, "#BAE6FD", 1f)
            }, LinearLayout.LayoutParams(px(44), px(44)))
            col.addView(TextView(activity).apply {
                text = qt.label
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#334155"))
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(0, px(3), 0, 0)
            })
            tileRow.addView(col)
        }
        tileScroll.addView(tileRow)
        body.addView(tileScroll)

        // Dấu trang
        body.addView(sectionTitle("Dấu trang đã lưu"))
        bookmarksContainer.orientation = LinearLayout.VERTICAL
        body.addView(bookmarksContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = px(12) })

        // Lịch sử gần đây
        val histHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(4) }
        }
        histHeader.addView(TextView(activity).apply {
            text = "Gần đây"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        histHeader.addView(TextView(activity).apply {
            text = "Xóa lịch sử"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#DC2626"))
            setPadding(px(6), px(2), px(2), px(2))
            setOnClickListener {
                history.clear()
                saveHistory()
                rebuildHomeLists()
            }
        })
        body.addView(histHeader)

        historyContainer.orientation = LinearLayout.VERTICAL
        body.addView(historyContainer)

        rebuildHomeLists()
        return scroll
    }

    private fun rebuildEngineChips() {
        homeEngineRow.removeAllViews()
        SearchEngine.values().forEachIndexed { idx, eng ->
            val selected = eng == defaultEngine
            val tv = TextView(activity).apply {
                text = eng.label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (selected) "#FFFFFF" else "#334155"))
                background = cardBg(
                    if (selected) "#0EA5E9" else "#E2E8F0",
                    9f,
                    if (selected) "#0284C7" else "#CBD5E1",
                    1f
                )
                setOnClickListener {
                    defaultEngine = eng
                    prefs.edit().putString(KEY_ENGINE, eng.id).apply()
                    addressBar.hint = "Tìm ${eng.label} hoặc nhập URL..."
                    rebuildEngineChips()
                }
            }
            homeEngineRow.addView(tv, LinearLayout.LayoutParams(0, px(28), 1f).apply {
                if (idx < SearchEngine.values().lastIndex) marginEnd = px(5)
            })
        }
    }

    private fun rebuildHomeLists() {
        bookmarksContainer.removeAllViews()
        if (bookmarks.isEmpty()) {
            bookmarksContainer.addView(emptyHint("Chưa có dấu trang. Mở trang web bất kỳ rồi bấm ⋮ → Lưu dấu trang."))
        } else {
            bookmarks.forEach { bm ->
                bookmarksContainer.addView(listRow("★ ${bm.title}", bm.url, onClick = {
                    loadUrlInternal(bm.url)
                }, onRemove = {
                    bookmarks.removeAll { it.url == bm.url }
                    saveBookmarks()
                    rebuildHomeLists()
                }))
            }
        }

        historyContainer.removeAllViews()
        if (history.isEmpty()) {
            historyContainer.addView(emptyHint("Chưa có lịch sử truy cập."))
        } else {
            history.take(12).forEach { h ->
                historyContainer.addView(listRow(h.title, h.url, onClick = {
                    loadUrlInternal(h.url)
                }, onRemove = null))
            }
        }
    }

    private fun listRow(title: String, url: String, onClick: () -> Unit, onRemove: (() -> Unit)?): LinearLayout {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = cardBg("#FFFFFF", 9f, "#E2E8F0", 1f)
            setPadding(px(10), px(6), px(8), px(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(5) }
            setOnClickListener { onClick() }
        }
        val textCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(activity).apply {
            text = title
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1E293B"))
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        textCol.addView(TextView(activity).apply {
            text = url
            textSize = 9.5f
            setTextColor(Color.parseColor("#64748B"))
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(textCol)
        if (onRemove != null) {
            row.addView(TextView(activity).apply {
                text = "✕"
                textSize = 11.5f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(px(8), px(2), px(4), px(2))
                setOnClickListener { onRemove() }
            })
        }
        return row
    }

    private fun submitInput(raw: String) {
        val target = resolveInput(raw, defaultEngine)
        if (target == null) {
            showHome()
            return
        }
        hideKeyboard()
        addressBar.clearFocus()
        homeSearchInput.clearFocus()
        loadUrlInternal(target)
    }

    private fun loadUrlInternal(url: String) {
        val wv = ensureWebView()
        currentUrl = url
        showingHome = false
        homeView.visibility = View.GONE
        wv.visibility = View.VISIBLE
        resumeWebSurface(wv)
        if (!addressBar.hasFocus()) addressBar.setText(url)
        titleText.text = hostOf(url)
        wv.loadUrl(url)
        updateNavState()
    }

    private fun showWebSurface() {
        val wv = webView ?: return
        showingHome = false
        homeView.visibility = View.GONE
        wv.visibility = View.VISIBLE
        resumeWebSurface(wv)
        titleText.text = currentTitle.ifBlank { hostOf(currentUrl) }
        if (!addressBar.hasFocus()) addressBar.setText(currentUrl)
        updateNavState()
    }

    private fun showHome() {
        if (customView != null) exitFullscreenVideo()
        showingHome = true
        isLoading = false
        webView?.let { wv ->
            wv.stopLoading()
            // Không gọi wv.onPause() khi chỉ ẩn về Home để tránh đóng băng compositor Chromium
            pauseWebMedia(pauseCompositor = false)
            wv.visibility = View.GONE
        }
        homeView.visibility = View.VISIBLE
        progressBar.visibility = View.INVISIBLE
        progressBar.progress = 0
        titleText.text = "HINA BROWSER"
        if (!addressBar.hasFocus()) addressBar.setText("")
        rebuildHomeLists()
        updateNavState()
    }

    private fun resumeWebSurface(wv: WebView) {
        wv.onResume()
        wv.requestFocus()
        wv.postInvalidateOnAnimation()
    }

    private fun goBackStep() {
        val wv = webView
        if (showingHome || wv == null) return
        if (wv.canGoBack()) {
            resumeWebSurface(wv)
            wv.goBack()
        } else {
            showHome()
        }
        updateNavState()
    }

    private fun updateNavState() {
        val wv = webView
        val canBack = !showingHome
        val canFwd = (showingHome && currentUrl.isNotEmpty()) || (!showingHome && wv?.canGoForward() == true)
        backBtn.alpha = if (canBack) 1f else 0.35f
        backBtn.isEnabled = canBack
        fwdBtn.alpha = if (canFwd) 1f else 0.35f
        fwdBtn.isEnabled = canFwd
        reloadBtn.text = if (isLoading && !showingHome) "✕" else "↻"
        reloadBtn.alpha = if (showingHome) 0.35f else 1f
        reloadBtn.isEnabled = !showingHome
    }

    private fun toggleDesktopMode() {
        desktopMode = !desktopMode
        prefs.edit().putBoolean(KEY_DESKTOP, desktopMode).apply()
        modeBadge.text = if (desktopMode) "PC" else "MB"
        webView?.let { wv ->
            wv.settings.userAgentString = if (desktopMode) DESKTOP_UA else defaultUserAgent
            if (!showingHome) {
                resumeWebSurface(wv)
                wv.reload()
            }
        }
        Toast.makeText(
            activity,
            if (desktopMode) "Đã bật chế độ máy tính (PC)." else "Đã chuyển về chế độ di động.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun openMoreMenu() {
        val isBookmarked = currentUrl.isNotBlank() && bookmarks.any { it.url == currentUrl }
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (!showingHome && currentUrl.isNotBlank()) {
            items.add(
                (if (isBookmarked) "Bỏ dấu trang này" else "Lưu dấu trang này") to {
                    if (isBookmarked) {
                        bookmarks.removeAll { it.url == currentUrl }
                        Toast.makeText(activity, "Đã bỏ dấu trang.", Toast.LENGTH_SHORT).show()
                    } else {
                        bookmarks.add(0, BookmarkItem(currentTitle.ifBlank { hostOf(currentUrl) }, currentUrl))
                        while (bookmarks.size > MAX_BOOKMARKS) bookmarks.removeAt(bookmarks.lastIndex)
                        Toast.makeText(activity, "Đã lưu dấu trang.", Toast.LENGTH_SHORT).show()
                    }
                    saveBookmarks()
                    if (showingHome) rebuildHomeLists()
                }
            )
            items.add("Sao chép liên kết" to {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("url", currentUrl))
                Toast.makeText(activity, "Đã sao chép URL.", Toast.LENGTH_SHORT).show()
            })
            items.add("Mở bằng trình duyệt ngoài" to { openExternalUrl(currentUrl) })
        }
        items.add((if (desktopMode) "Tắt chế độ PC" else "Bật chế độ PC") to { toggleDesktopMode() })
        items.add("Về trang chủ" to { showHome() })
        items.add("Xóa cache & cookie web" to { clearBrowserData() })

        val labels = items.map { it.first }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("Hina Browser")
            .setItems(labels) { _, which -> items[which].second.invoke() }
            .show()
            .window?.setBackgroundDrawable(ColorDrawable(Color.WHITE))
    }

    private fun clearBrowserData() {
        webView?.clearCache(true)
        webView?.clearHistory()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        Toast.makeText(activity, "Đã xóa cache và cookie trình duyệt.", Toast.LENGTH_SHORT).show()
    }

    private fun handleExternalScheme(rawUrl: String): Boolean {
        return try {
            val intent = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
            val fallback = intent.getStringExtra("browser_fallback_url")
            if (!fallback.isNullOrBlank() && (fallback.startsWith("http://") || fallback.startsWith("https://"))) {
                webView?.let { resumeWebSurface(it); it.loadUrl(fallback) }
                return true
            }
            AlertDialog.Builder(activity)
                .setTitle("Mở ứng dụng ngoài?")
                .setMessage("Trang web muốn mở liên kết bằng ứng dụng khác:\n$rawUrl")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Mở") { _, _ -> openExternalUrl(rawUrl) }
                .show()
            true
        } catch (_: Exception) {
            Toast.makeText(activity, "Liên kết ngoài chưa được hỗ trợ.", Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun showDownloadDialog(url: String) {
        AlertDialog.Builder(activity)
            .setTitle("Tải tệp xuống?")
            .setMessage("Mở bằng trình duyệt hệ thống để tải tệp:\n$url")
            .setNegativeButton("Hủy", null)
            .setPositiveButton("Mở") { _, _ -> openExternalUrl(url) }
            .show()
    }

    private fun openExternalUrl(url: String) {
        runCatching {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(i)
        }.onFailure {
            Toast.makeText(activity, "Không tìm thấy ứng dụng để mở liên kết này.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun exitFullscreenVideo() {
        customView?.let { fullscreenContainer.removeView(it) }
        customView = null
        fullscreenContainer.visibility = View.GONE
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        if (isOpen) {
            backdrop.visibility = View.VISIBLE
            panel.visibility = View.VISIBLE
            backdrop.bringToFront()
            panel.bringToFront()
            if (!showingHome) webView?.let { resumeWebSurface(it) }
        }
        onFullscreenChanged?.invoke(false)
    }

    private fun pauseWebMedia(pauseCompositor: Boolean) {
        val wv = webView ?: return
        wv.evaluateJavascript(
            "(function(){document.querySelectorAll('video,audio').forEach(function(e){try{e.pause();}catch(_){}});})();",
            null
        )
        if (pauseCompositor) {
            wv.onPause()
        }
    }

    private fun attachDragHandle(target: View) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var dragging = false

        target.setOnTouchListener { _, ev ->
            if (isMaximized) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = panel.x
                    startY = panel.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) dragging = true
                    if (dragging && viewportW > 0 && viewportH > 0) {
                        val maxX = (viewportW - panel.layoutParams.width).coerceAtLeast(0).toFloat()
                        val maxY = (viewportH - panel.layoutParams.height).coerceAtLeast(0).toFloat()
                        panel.x = (startX + dx).coerceIn(0f, maxX)
                        panel.y = (startY + dy).coerceIn(0f, maxY)
                        windowX = panel.x
                        windowY = panel.y
                        hasPositionedWindow = true
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private fun applyPanelGeometry(resetCenter: Boolean) {
        if (viewportW <= 0 || viewportH <= 0) return
        val lp = panel.layoutParams as FrameLayout.LayoutParams
        if (isMaximized) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            panel.layoutParams = lp
            panel.x = 0f
            panel.y = 0f
            panel.background = cardBg("#F8FBFF", 0f, "#7DD3FC", 0f)
            headerBar.background = headerBg(0f)
            panel.setPadding(0, 0, 0, 0)
        } else {
            val targetW = (viewportW * 0.86f).toInt().coerceIn(px(300).coerceAtMost(viewportW), px(820).coerceAtMost(viewportW))
            val targetH = (viewportH * 0.86f).toInt().coerceIn(px(260).coerceAtMost(viewportH), px(520).coerceAtMost(viewportH))
            lp.width = targetW
            lp.height = targetH
            panel.layoutParams = lp
            panel.background = cardBg("#F8FBFF", 12f, "#7DD3FC", 1.8f)
            headerBar.background = headerBg(10f)
            panel.setPadding(px(2), px(2), px(2), px(8))

            val maxX = (viewportW - targetW).coerceAtLeast(0).toFloat()
            val maxY = (viewportH - targetH).coerceAtLeast(0).toFloat()
            if (resetCenter || !hasPositionedWindow) {
                windowX = maxX / 2f
                windowY = maxY / 2f
                hasPositionedWindow = true
            } else {
                windowX = windowX.coerceIn(0f, maxX)
                windowY = windowY.coerceIn(0f, maxY)
            }
            panel.x = windowX
            panel.y = windowY
        }
    }

    private fun pushHistory(title: String, url: String) {
        history.removeAll { it.url == url }
        history.add(0, HistoryItem(title.take(80), url, System.currentTimeMillis()))
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        saveHistory()
    }

    private fun loadStorage() {
        bookmarks.clear()
        prefs.getString(KEY_BOOKMARKS, null)?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val url = o.optString("url")
                    if (url.isNotBlank()) bookmarks.add(BookmarkItem(o.optString("title", hostOf(url)), url))
                }
            }
        }
        history.clear()
        prefs.getString(KEY_HISTORY, null)?.let { raw ->
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val url = o.optString("url")
                    if (url.isNotBlank()) history.add(HistoryItem(o.optString("title", hostOf(url)), url, o.optLong("ts", 0L)))
                }
            }
        }
    }

    private fun saveBookmarks() {
        val arr = JSONArray()
        bookmarks.forEach {
            arr.put(JSONObject().apply {
                put("title", it.title)
                put("url", it.url)
            })
        }
        prefs.edit().putString(KEY_BOOKMARKS, arr.toString()).apply()
    }

    private fun saveHistory() {
        val arr = JSONArray()
        history.forEach {
            arr.put(JSONObject().apply {
                put("title", it.title)
                put("url", it.url)
                put("ts", it.ts)
            })
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    private fun hideKeyboard() {
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        val token = activity.currentFocus?.windowToken ?: addressBar.windowToken
        if (token != null) imm.hideSoftInputFromWindow(token, 0)
    }

    private fun hostOf(url: String): String =
        runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() } ?: url

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun navBtnLp() = LinearLayout.LayoutParams(px(28), px(30)).apply { marginEnd = px(2) }

    private fun headerChip(label: String, onClick: () -> Unit) = TextView(activity).apply {
        text = label
        textSize = 10.5f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        background = cardBg("#33FFFFFF", 7f, "#80FFFFFF", 1f)
        setPadding(px(7), 0, px(7), 0)
        setOnClickListener { onClick() }
    }

    private fun navIconBtn(symbol: String, onClick: () -> Unit) = TextView(activity).apply {
        text = symbol
        textSize = 15f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#0369A1"))
        gravity = Gravity.CENTER
        setOnClickListener { onClick() }
    }

    private fun sectionTitle(label: String) = TextView(activity).apply {
        text = label
        textSize = 11.5f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#334155"))
        setPadding(0, 0, 0, px(5))
    }

    private fun emptyHint(label: String) = TextView(activity).apply {
        text = label
        textSize = 10.5f
        setTextColor(Color.parseColor("#94A3B8"))
        background = cardBg("#F1F5F9", 9f, "#E2E8F0", 1f)
        setPadding(px(10), px(8), px(10), px(8))
    }

    private fun headerBg(radiusDp: Float) = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(Color.parseColor("#0284C7"), Color.parseColor("#38BDF8"))
    ).apply {
        val r = radiusDp * d
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            if (strokeDp > 0f) {
                setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
            }
        }
}

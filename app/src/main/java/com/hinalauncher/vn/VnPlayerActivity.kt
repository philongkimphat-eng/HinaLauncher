package com.hinalauncher.vn

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.io.File

/**
 * Host chay noi bo Visual Novel dang HTML5 / TyranoScript / Monogatari / Ren'Py Web (WASM).
 * - Co the mo bang EXTRA_ENTRY_ID (tu VnRepository)
 * - Hoac EXTRA_TEST_DIR (de test nhanh mot thu muc game bat ky truoc khi noi giao dien)
 */
class VnPlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ENTRY_ID = "vn_entry_id"
        const val EXTRA_TEST_DIR = "vn_test_dir"
        const val EXTRA_TEST_ENTRY = "vn_test_entry"
        private const val TAG = "HinaVnPlayer"
    }

    private val d: Float get() = resources.displayMetrics.density
    private fun px(v: Int): Int = (v * d + 0.5f).toInt()

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private lateinit var loadingWrap: LinearLayout
    private lateinit var customViewContainer: FrameLayout
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    @Volatile private var localServer: VnLocalServer? = null
    private var activeTitle: String = "Visual Novel"
    private var activeEngineLabel: String = "HTML5 / Web"
    private var activePort: Int = -1
    private var launchUrl: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersive()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    hideCustomView()
                } else {
                    openMenuDialog()
                }
            }
        })

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = false
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setSupportMultipleWindows(false)
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    val scheme = uri.scheme?.lowercase() ?: return true
                    if (scheme == "about" || scheme == "data" || scheme == "blob") return false
                    if (scheme == "http" && uri.host == "127.0.0.1" && uri.port == activePort) return false
                    Toast.makeText(this@VnPlayerActivity, "Đã chặn mở liên kết ngoài khi đang đọc VN.", Toast.LENGTH_SHORT).show()
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    loadingWrap.visibility = View.GONE
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
                    if (msg != null) {
                        Log.d(TAG, "[${msg.messageLevel()}] ${msg.message()} (${msg.sourceId()}:${msg.lineNumber()})")
                    }
                    return true
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) return
                    if (customView != null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    customView = view
                    customViewCallback = callback
                    customViewContainer.removeAllViews()
                    customViewContainer.addView(view, matchParent())
                    customViewContainer.visibility = View.VISIBLE
                    webView.visibility = View.GONE
                }

                override fun onHideCustomView() {
                    hideCustomView()
                }
            }
        }
        root.addView(webView, matchParent())

        customViewContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        root.addView(customViewContainer, matchParent())

        loadingWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#E60F2942"))
            addView(ProgressBar(this@VnPlayerActivity).apply {
                isIndeterminate = true
            })
            addView(TextView(this@VnPlayerActivity).apply {
                text = "Đang khởi động Visual Novel..."
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E0F2FE"))
                setPadding(0, px(10), 0, 0)
            })
        }
        root.addView(loadingWrap, matchParent())

        val menuPill = TextView(this).apply {
            text = "||  MENU"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#CC16325C", 14f, "#7DD3FC", 1.2f)
            setPadding(px(12), px(5), px(12), px(5))
            setOnClickListener { openMenuDialog() }
        }
        root.addView(
            menuPill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = px(10)
                marginEnd = px(12)
            }
        )

        setContentView(root)
        resolveAndStartServer()
    }

    private fun resolveAndStartServer() {
        val entryId = intent.getStringExtra(EXTRA_ENTRY_ID)
        val testDir = intent.getStringExtra(EXTRA_TEST_DIR)

        val dir: File
        val entryFile: String

        if (!entryId.isNullOrBlank()) {
            val entry = VnRepository(this).findById(entryId)
            val path = entry?.gameDirPath
            if (entry == null || path.isNullOrBlank()) {
                failAndClose("Không tìm thấy dữ liệu Visual Novel.")
                return
            }
            activeTitle = entry.title
            activeEngineLabel = entry.engine.label
            dir = File(path)
            entryFile = entry.entryRelativePath ?: "index.html"
        } else if (!testDir.isNullOrBlank()) {
            dir = File(testDir)
            activeTitle = dir.name
            val detected = VnEngineDetector.detect(dir)
            activeEngineLabel = detected.engine.label
            entryFile = intent.getStringExtra(EXTRA_TEST_ENTRY)
                ?: detected.entryRelativePath
                ?: "index.html"
        } else {
            failAndClose("Thiếu tham số khởi chạy VN.")
            return
        }

        if (!dir.exists() || !dir.isDirectory) {
            failAndClose("Thư mục game không tồn tại: ${dir.name}")
            return
        }

        Thread({
            try {
                val useIsolation = VnEngineDetector.hasWasmFiles(dir)
                val srv = VnLocalServer(
                    rootDir = dir,
                    defaultEntry = entryFile,
                    enableCrossOriginIsolation = useIsolation
                )
                val url = srv.start()
                if (isFinishing || isDestroyed) {
                    srv.stop()
                    return@Thread
                }
                localServer = srv
                activePort = srv.port
                launchUrl = url
                Log.d(TAG, "Serving $dir at $url (COOP/COEP=$useIsolation)")
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) webView.loadUrl(url)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    failAndClose("Lỗi khởi động server nội bộ: ${e.message}")
                }
            }
        }, "HinaVnServer").start()
    }

    private fun openMenuDialog() {
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg("#FFFFFF", 16f, "#7DD3FC", 1.6f)
            setPadding(px(16), px(14), px(16), px(14))
        }
        shell.addView(TextView(this).apply {
            text = activeTitle
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#16325C"))
        })
        shell.addView(TextView(this).apply {
            text = "Engine: $activeEngineLabel • Nội bộ (127.0.0.1)"
            textSize = 10.5f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, px(2), 0, px(10))
        })

        lateinit var dialog: AlertDialog
        val actions = listOf(
            "Tiếp tục đọc" to ("#0EA5E9" to "#FFFFFF"),
            "Tải lại game" to ("#E0F2FE" to "#0369A1"),
            "Thoát về sảnh" to ("#FEE2E2" to "#B91C1C")
        )
        actions.forEachIndexed { idx, (label, colors) ->
            val btn = TextView(this).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(colors.second))
                background = cardBg(colors.first, 9f, "#7DD3FC", 1.1f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, px(36)
                ).apply { bottomMargin = if (idx < actions.lastIndex) px(7) else 0 }
                setOnClickListener {
                    dialog.dismiss()
                    when (idx) {
                        0 -> applyImmersive()
                        1 -> {
                            loadingWrap.visibility = View.VISIBLE
                            launchUrl?.let { webView.loadUrl(it) } ?: webView.reload()
                        }
                        2 -> finish()
                    }
                }
            }
            shell.addView(btn)
        }

        dialog = AlertDialog.Builder(this).setView(shell).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { applyImmersive() }
            show()
            val w = minOf((resources.displayMetrics.widthPixels * 0.56f).toInt(), px(310))
            window?.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun hideCustomView() {
        customView?.let { customViewContainer.removeView(it) }
        customView = null
        customViewContainer.visibility = View.GONE
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        webView.visibility = View.VISIBLE
        applyImmersive()
    }

    private fun failAndClose(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onPause() {
        webView.onPause()
        webView.pauseTimers()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        applyImmersive()
        webView.resumeTimers()
        webView.onResume()
    }

    override fun onDestroy() {
        hideCustomView()
        localServer?.stop()
        localServer = null
        if (::webView.isInitialized) {
            webView.stopLoading()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }

    @Suppress("DEPRECATION")
    private fun applyImmersive() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }
}

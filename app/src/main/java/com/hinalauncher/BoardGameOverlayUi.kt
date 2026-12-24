package com.hinalauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale

class BoardGameOverlayUi(
    private val context: Context,
    private val hostRoot: FrameLayout,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onDismissed()
    }

    companion object {
        private const val TAG = "HinaBoardGame"
        private const val PREF_NAME = "hina_boardgame_prefs"
        private const val VIRTUAL_HOST = "appassets.androidplatform.net"
        private const val VIRTUAL_ORIGIN = "https://$VIRTUAL_HOST"
        private const val ENTRY_URL = "$VIRTUAL_ORIGIN/assets/boardgames/index.html"
        private const val ALLOWED_PREFIX = "$VIRTUAL_ORIGIN/assets/boardgames/"
        private const val ALLOWED_ASSET_ROOT_1 = "assets/boardgames/"
        private const val ALLOWED_ASSET_ROOT_2 = "assets/intellectualIcons/"
        private const val CHESS_ICONS_DIR = "intellectualIcons/Chess_Icons"
        private const val BG_COLOR = "#0F172A"
        private const val ACCENT_COLOR = "#38BDF8"
        private const val PANEL_COLOR = "#162238"
        private const val FADE_IN_MS = 200L
        private const val FADE_OUT_MS = 170L
        const val REQUEST_PICK_IMAGE = 9412
    }

    var isShowing: Boolean = false
        private set

    private var isClosing = false
    private var hasLoadError = false
    private var currentGameId = "chess"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private var overlayRoot: FrameLayout? = null
    private var webView: WebView? = null
    private var loadingOverlay: LinearLayout? = null
    private var errorOverlay: LinearLayout? = null
    private var errorMsgView: TextView? = null
    private var activeDialog: AlertDialog? = null
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null

    fun show(initialGame: String = "chess") {
        currentGameId = initialGame
        if (isShowing && !isClosing) {
            overlayRoot?.bringToFront()
            webView?.requestFocus()
            return
        }

        isShowing = true
        isClosing = false
        hasLoadError = false

        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor(BG_COLOR))
            alpha = 0f
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            keepScreenOn = true
            setOnKeyListener { _, keyCode, event ->
                handleBackKey(keyCode, event)
            }
        }

        val loading = buildLoadingOverlay()
        val error = buildErrorOverlay()

        overlayRoot = root
        loadingOverlay = loading
        errorOverlay = error

        root.addView(loading, matchParent())
        root.addView(error, matchParent())

        val wv = createAndAttachWebView(root)
        webView = wv

        hostRoot.addView(root, matchParent())
        root.bringToFront()
        wv.requestFocus()

        root.animate().cancel()
        root.animate()
            .alpha(1f)
            .setDuration(FADE_IN_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()

        wv.loadUrl(ENTRY_URL)
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun createAndAttachWebView(root: FrameLayout): WebView {
        val wv = WebView(context).apply {
            setBackgroundColor(Color.parseColor(BG_COLOR))
            isFocusable = true
            isFocusableInTouchMode = true
            overScrollMode = WebView.OVER_SCROLL_NEVER

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                databaseEnabled = false
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
                textZoom = 100
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
            }

            addJavascriptInterface(HinaBridge(), "HinaBridge")

            webChromeClient = object : WebChromeClient() {
                override fun onJsConfirm(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: JsResult?
                ): Boolean {
                    showJsDialog(
                        message = message.orEmpty(),
                        isConfirm = true,
                        result = result
                    )
                    return true
                }

                override fun onJsAlert(
                    view: WebView?,
                    url: String?,
                    message: String?,
                    result: JsResult?
                ): Boolean {
                    showJsDialog(
                        message = message.orEmpty(),
                        isConfirm = false,
                        result = result
                    )
                    return true
                }

                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage != null) {
                        val line = "[${consoleMessage.sourceId()}:${consoleMessage.lineNumber()}] ${consoleMessage.message()}"
                        when (consoleMessage.messageLevel()) {
                            ConsoleMessage.MessageLevel.ERROR -> Log.e(TAG, line)
                            ConsoleMessage.MessageLevel.WARNING -> Log.w(TAG, line)
                            else -> Log.d(TAG, line)
                        }
                    }
                    return true
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    clearPendingFileCallback()
                    if (filePathCallback == null) return false

                    val act = context as? Activity
                    if (act == null || !canShowDialog()) {
                        filePathCallback.onReceiveValue(null)
                        return true
                    }

                    pendingFileCallback = filePathCallback
                    val pickIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }

                    return try {
                        @Suppress("DEPRECATION")
                        act.startActivityForResult(
                            Intent.createChooser(pickIntent, "Chọn ảnh từ thư viện"),
                            REQUEST_PICK_IMAGE
                        )
                        true
                    } catch (_: ActivityNotFoundException) {
                        clearPendingFileCallback()
                        Toast.makeText(context, "Không tìm thấy ứng dụng chọn ảnh", Toast.LENGTH_SHORT).show()
                        true
                    } catch (_: Exception) {
                        clearPendingFileCallback()
                        true
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString() ?: return true
                    return !url.startsWith(ALLOWED_PREFIX)
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    if (!uri.scheme.equals("https", ignoreCase = true) ||
                        !uri.host.equals(VIRTUAL_HOST, ignoreCase = true)
                    ) {
                        return null
                    }
                    return serveVirtualAsset(uri.path)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (isClosing || url == "about:blank") return
                    hasLoadError = false
                    errorOverlay?.visibility = View.GONE
                    loadingOverlay?.visibility = View.VISIBLE
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (isClosing || url == "about:blank") return
                    if (!hasLoadError) {
                        loadingOverlay?.animate()
                            ?.alpha(0f)
                            ?.setDuration(140L)
                            ?.withEndAction {
                                loadingOverlay?.visibility = View.GONE
                                loadingOverlay?.alpha = 1f
                            }
                            ?.start()
                        view?.requestFocus()
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (isClosing) return
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request?.isForMainFrame == true) {
                        val code = error?.errorCode ?: -1
                        val desc = error?.description?.toString().orEmpty()
                        Log.e(TAG, "Main frame load error ($code): $desc")
                        showErrorState("Không tải được bàn cờ (mã $code).\n$desc")
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    val crashed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && detail?.didCrash() == true
                    Log.e(TAG, "WebView render process gone (didCrash=$crashed)")
                    if (view != null) {
                        destroyWebViewInstance(root, view)
                        if (webView === view) webView = null
                    }
                    if (!isClosing) {
                        showErrorState("Trình hiển thị bàn cờ vừa bị hệ thống đóng để giải phóng bộ nhớ.")
                    }
                    return true
                }
            }

            setOnKeyListener { _, keyCode, event ->
                handleBackKey(keyCode, event)
            }
        }

        // Chèn ở index 0 để luôn nằm dưới loadingOverlay và errorOverlay
        root.addView(wv, 0, matchParent())
        return wv
    }

    private fun serveVirtualAsset(rawPath: String?): WebResourceResponse {
        val normalized = rawPath?.removePrefix("/") ?: return notFoundResponse()
        if (normalized.isEmpty() ||
            normalized.contains("..") ||
            normalized.contains("\\") ||
            normalized.contains("\u0000")
        ) {
            return notFoundResponse()
        }
        if (!normalized.startsWith(ALLOWED_ASSET_ROOT_1) &&
            !normalized.startsWith(ALLOWED_ASSET_ROOT_2)
        ) {
            return notFoundResponse()
        }

        val assetPath = normalized.removePrefix("assets/")
        return try {
            val stream = context.assets.open(assetPath)
            val mime = guessMimeType(assetPath)
            val encoding = if (isTextMime(mime)) "UTF-8" else null
            val headers = HashMap<String, String>().apply {
                put("Cache-Control", "no-cache")
                put("Access-Control-Allow-Origin", VIRTUAL_ORIGIN)
            }
            makeResponse(mime, encoding, 200, "OK", headers, stream)
        } catch (_: IOException) {
            notFoundResponse()
        } catch (_: SecurityException) {
            notFoundResponse()
        }
    }

    private fun notFoundResponse(): WebResourceResponse = makeResponse(
        mime = "text/plain",
        encoding = "UTF-8",
        statusCode = 404,
        reason = "Not Found",
        headers = mapOf("Cache-Control" to "no-cache"),
        stream = ByteArrayInputStream(ByteArray(0))
    )

    private fun makeResponse(
        mime: String,
        encoding: String?,
        statusCode: Int,
        reason: String,
        headers: Map<String, String>,
        stream: InputStream
    ): WebResourceResponse {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            WebResourceResponse(mime, encoding, statusCode, reason, headers, stream)
        } else {
            WebResourceResponse(mime, encoding, stream)
        }
    }

    private fun guessMimeType(path: String): String {
        return when (path.substringAfterLast('.', "").lowercase(Locale.US)) {
            "html", "htm" -> "text/html"
            "js", "mjs" -> "application/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "wasm" -> "application/wasm"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "ttf" -> "font/ttf"
            "woff2" -> "font/woff2"
            else -> "application/octet-stream"
        }
    }

    private fun isTextMime(mime: String): Boolean {
        return mime.startsWith("text/") ||
            mime == "application/javascript" ||
            mime == "application/json" ||
            mime == "image/svg+xml"
    }

    private fun buildLoadingOverlay(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.parseColor(BG_COLOR))
        isClickable = true

        addView(ProgressBar(context).apply {
            isIndeterminate = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                indeterminateTintList = ColorStateList.valueOf(Color.parseColor(ACCENT_COLOR))
            }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))

        addView(TextView(context).apply {
            text = "Đang tải bàn cờ..."
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(10), 0, 0)
        })
    }

    private fun buildErrorOverlay(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.parseColor(BG_COLOR))
        visibility = View.GONE
        isClickable = true
        setPadding(dp(24), dp(24), dp(24), dp(24))

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(PANEL_COLOR))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
            }

            addView(TextView(context).apply {
                text = "Không thể mở bàn cờ"
                setTextColor(Color.parseColor("#F1F5F9"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = Typeface.DEFAULT_BOLD
            })

            val msg = TextView(context).apply {
                text = ""
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(16))
            }
            errorMsgView = msg
            addView(msg)

            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER

                addView(makeActionButton("Thử lại", ACCENT_COLOR, "#0F172A") {
                    reload()
                })
                addView(View(context), LinearLayout.LayoutParams(dp(10), dp(1)))
                addView(makeActionButton("Đóng", "#334155", "#F1F5F9") {
                    dismiss()
                })
            })
        }

        addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun makeActionButton(
        label: String,
        bgHex: String,
        fgHex: String,
        onClick: () -> Unit
    ): Button = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.parseColor(fgHex))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(18), dp(8), dp(18), dp(8))
        minHeight = dp(38)
        background = GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(8).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun showErrorState(message: String) {
        hasLoadError = true
        loadingOverlay?.animate()?.cancel()
        loadingOverlay?.visibility = View.GONE
        errorMsgView?.text = message
        errorOverlay?.visibility = View.VISIBLE
    }

    private fun showJsDialog(message: String, isConfirm: Boolean, result: JsResult?) {
        if (!canShowDialog() || isClosing) {
            result?.cancel()
            return
        }
        dismissActiveDialog()

        var settled = false
        val builder = AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setMessage(message)
            .setPositiveButton("Đồng ý") { _, _ ->
                if (!settled) {
                    settled = true
                    result?.confirm()
                }
            }

        if (isConfirm) {
            builder.setNegativeButton("Hủy") { _, _ ->
                if (!settled) {
                    settled = true
                    result?.cancel()
                }
            }
        }

        val dialog = builder.create()
        dialog.setCanceledOnTouchOutside(isConfirm)
        dialog.setOnDismissListener {
            if (!settled) {
                settled = true
                result?.cancel()
            }
            if (activeDialog === dialog) activeDialog = null
            if (!isClosing) webView?.requestFocus()
        }
        activeDialog = dialog
        try {
            dialog.show()
        } catch (_: Exception) {
            if (!settled) {
                settled = true
                result?.cancel()
            }
            activeDialog = null
        }
    }

    private fun dismissActiveDialog() {
        val d = activeDialog
        activeDialog = null
        try {
            d?.dismiss()
        } catch (_: Exception) {}
    }

    private fun canShowDialog(): Boolean {
        val act = context as? Activity ?: return true
        return !act.isFinishing && !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && act.isDestroyed)
    }

    private fun handleBackKey(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK) return false
        if (event.action == KeyEvent.ACTION_DOWN) return true
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
            dispatchBackToWeb()
            return true
        }
        return false
    }

    fun reload() {
        val root = overlayRoot ?: return
        if (!isShowing || isClosing) return
        hasLoadError = false
        errorOverlay?.visibility = View.GONE
        loadingOverlay?.alpha = 1f
        loadingOverlay?.visibility = View.VISIBLE

        val wv = webView ?: createAndAttachWebView(root).also { webView = it }
        wv.loadUrl(ENTRY_URL)
        wv.requestFocus()
    }

    fun onPause() {
        if (!isShowing || isClosing) return
        notifyJsEvent("hina:pause")
        webView?.onPause()
    }

    fun onResume() {
        if (!isShowing || isClosing) return
        webView?.onResume()
        notifyJsEvent("hina:resume")
        webView?.requestFocus()
    }

    fun dispatchBackToWeb() {
        if (!isShowing || isClosing) return
        val wv = webView
        if (wv == null || hasLoadError) {
            dismiss()
            return
        }
        wv.evaluateJavascript(
            "(function(){try{return (window.HinaBoardCore&&window.HinaBoardCore.handleBack)?String(window.HinaBoardCore.handleBack()):'false';}catch(e){return 'false';}})()"
        ) { result ->
            if (isClosing) return@evaluateJavascript
            if (result != "\"true\"" && result != "true") {
                dismiss()
            }
        }
    }

    fun dismiss() {
        val root = overlayRoot ?: return
        if (!isShowing || isClosing) return
        isClosing = true

        dismissActiveDialog()
        notifyJsDestroy()

        root.animate().cancel()
        root.animate()
            .alpha(0f)
            .setDuration(FADE_OUT_MS)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                if (overlayRoot !== root) return@withEndAction
                teardownWebView(root, callJsDestroy = false)
                callbacks.onDismissed()
            }
            .start()
    }

    fun release() {
        val root = overlayRoot ?: return
        isClosing = true
        root.animate().cancel()
        dismissActiveDialog()
        teardownWebView(root, callJsDestroy = true)
    }

    private fun notifyJsDestroy() {
        val wv = webView ?: return
        try {
            wv.evaluateJavascript(
                "try{window.HinaBoardCore&&window.HinaBoardCore.destroy&&window.HinaBoardCore.destroy();}catch(e){}",
                null
            )
        } catch (_: Exception) {}
    }

    private fun notifyJsEvent(eventName: String) {
        val wv = webView ?: return
        try {
            wv.evaluateJavascript(
                "try{window.dispatchEvent(new Event('$eventName'));}catch(e){}",
                null
            )
        } catch (_: Exception) {}
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_PICK_IMAGE) return false
        val cb = pendingFileCallback
        pendingFileCallback = null
        if (cb == null) return true

        val uris: Array<Uri>? = if (resultCode == Activity.RESULT_OK && data != null) {
            val single = data.data
            val clip = data.clipData
            when {
                single != null -> arrayOf(single)
                clip != null && clip.itemCount > 0 -> arrayOf(clip.getItemAt(0).uri)
                else -> null
            }
        } else {
            null
        }
        cb.onReceiveValue(uris)
        return true
    }

    private fun clearPendingFileCallback() {
        val cb = pendingFileCallback
        pendingFileCallback = null
        try {
            cb?.onReceiveValue(null)
        } catch (_: Exception) {}
    }

    private fun teardownWebView(root: FrameLayout, callJsDestroy: Boolean) {
        clearPendingFileCallback()
        val wv = webView
        webView = null
        overlayRoot = null
        loadingOverlay = null
        errorOverlay = null
        errorMsgView = null

        if (wv != null) {
            if (callJsDestroy) notifyJsDestroy()
            destroyWebViewInstance(root, wv)
        }
        try { hostRoot.removeView(root) } catch (_: Exception) {}
        isShowing = false
        isClosing = false
        hasLoadError = false
    }

    private fun destroyWebViewInstance(root: FrameLayout, wv: WebView) {
        try { wv.removeJavascriptInterface("HinaBridge") } catch (_: Exception) {}
        try { wv.stopLoading() } catch (_: Exception) {}
        try { wv.loadUrl("about:blank") } catch (_: Exception) {}
        try { root.removeView(wv) } catch (_: Exception) {}
        try { wv.destroy() } catch (_: Exception) {}
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics
    ).toInt()

    private fun hasNetworkConnection(): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val net = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(net) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Exception) {
            true
        }
    }

    private inner class HinaBridge {
        @JavascriptInterface
        fun closeHub() {
            mainHandler.post { dismiss() }
        }

        @JavascriptInterface
        fun copyText(text: String?) {
            val safeText = text ?: return
            mainHandler.post {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("hina_boardgame", safeText))
                val msg = if (safeText.length <= 24 && !safeText.contains('\n')) {
                    "Đã chép: $safeText"
                } else {
                    "Đã chép vào bộ nhớ tạm (${safeText.length} ký tự)"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun toast(msg: String?) {
            val safeMsg = msg?.takeIf { it.isNotEmpty() } ?: return
            mainHandler.post {
                Toast.makeText(context, safeMsg, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun savePref(key: String?, value: String?) {
            val k = key?.takeIf { it.isNotBlank() } ?: return
            prefs.edit().putString(k, value.orEmpty()).apply()
        }

        @JavascriptInterface
        fun loadPref(key: String?): String {
            val k = key?.takeIf { it.isNotBlank() } ?: return ""
            return prefs.getString(k, "") ?: ""
        }

        @JavascriptInterface
        fun removePref(key: String?) {
            val k = key?.takeIf { it.isNotBlank() } ?: return
            prefs.edit().remove(k).apply()
        }

        @JavascriptInterface
        fun getInitialGame(): String = currentGameId

        @JavascriptInterface
        fun isOnline(): Boolean = hasNetworkConnection()

        @JavascriptInterface
        fun listChessIcons(): String {
            return try {
                val arr = JSONArray()
                val top = context.assets.list(CHESS_ICONS_DIR) ?: emptyArray()
                for (name in top) {
                    arr.put(name)
                    if (name.equals("mhina", ignoreCase = true) ||
                        name.equals("expressions", ignoreCase = true)
                    ) {
                        val sub = context.assets.list("$CHESS_ICONS_DIR/$name") ?: emptyArray()
                        for (sName in sub) {
                            arr.put("$name/$sName")
                        }
                    }
                }
                arr.toString()
            } catch (_: Exception) {
                "[]"
            }
        }

        @JavascriptInterface
        fun hasAsset(relPath: String?): Boolean {
            val clean = relPath?.trim()?.removePrefix("/") ?: return false
            if (clean.isEmpty() ||
                clean.contains("..") ||
                clean.contains("\\") ||
                clean.contains("\u0000")
            ) {
                return false
            }
            if (!clean.startsWith("boardgames/") && !clean.startsWith("intellectualIcons/")) {
                return false
            }
            return try {
                context.assets.open(clean).use { true }
            } catch (_: IOException) {
                false
            }
        }

        @JavascriptInterface
        fun setKeepScreenOn(enabled: Boolean) {
            mainHandler.post {
                overlayRoot?.keepScreenOn = enabled
            }
        }

        @JavascriptInterface
        fun haptic(kind: String?) {
            val view = overlayRoot ?: return
            mainHandler.post {
                val code = when (kind) {
                    "long" -> HapticFeedbackConstants.LONG_PRESS
                    "confirm" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        HapticFeedbackConstants.CONFIRM
                    } else {
                        HapticFeedbackConstants.VIRTUAL_KEY
                    }
                    "error" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        HapticFeedbackConstants.REJECT
                    } else {
                        HapticFeedbackConstants.LONG_PRESS
                    }
                    else -> HapticFeedbackConstants.KEYBOARD_TAP
                }
                view.performHapticFeedback(code)
            }
        }
    }
}

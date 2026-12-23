package com.hinalauncher

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast

class BoardGameOverlayUi(
    private val context: Context,
    private val hostRoot: FrameLayout,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onDismissed()
    }

    companion object {
        private const val PREF_NAME = "hina_boardgame_prefs"
        private const val ENTRY_URL = "file:///android_asset/boardgames/index.html"
        private const val ALLOWED_PREFIX = "file:///android_asset/boardgames/"
    }

    var isShowing: Boolean = false
        private set

    private var isClosing = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private var overlayRoot: FrameLayout? = null
    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun show() {
        if (isShowing) return
        isShowing = true
        isClosing = false

        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            alpha = 0f
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dispatchBackToWeb()
                    true
                } else {
                    false
                }
            }
        }

        val wv = WebView(context).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            isFocusable = true
            isFocusableInTouchMode = true
            overScrollMode = WebView.OVER_SCROLL_NEVER

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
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
            }

            addJavascriptInterface(HinaBridge(), "HinaBridge")

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val url = request?.url?.toString() ?: return true
                    // Chỉ cho phép điều hướng nội bộ trong assets/boardgames/
                    return !url.startsWith(ALLOWED_PREFIX)
                }
            }

            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dispatchBackToWeb()
                    true
                } else {
                    false
                }
            }

            loadUrl(ENTRY_URL)
        }

        overlayRoot = root
        webView = wv

        root.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        hostRoot.addView(
            root,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.bringToFront()
        wv.requestFocus()

        root.animate()
            .alpha(1f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun onPause() {
        webView?.onPause()
    }

    fun onResume() {
        if (!isShowing || isClosing) return
        webView?.onResume()
    }

    fun dispatchBackToWeb() {
        val wv = webView
        if (wv == null) {
            dismiss()
            return
        }
        wv.evaluateJavascript(
            "(function(){try{return (window.HinaBoardCore&&window.HinaBoardCore.handleBack)?String(window.HinaBoardCore.handleBack()):'false';}catch(e){return 'false';}})()"
        ) { result ->
            if (result != "\"true\"" && result != "true") {
                dismiss()
            }
        }
    }

    fun dismiss() {
        val root = overlayRoot ?: return
        if (!isShowing || isClosing) return
        isClosing = true

        root.animate()
            .alpha(0f)
            .setDuration(170L)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                teardownWebView(root)
                callbacks.onDismissed()
            }
            .start()
    }

    fun release() {
        val root = overlayRoot ?: return
        isClosing = true
        teardownWebView(root)
    }

    private fun teardownWebView(root: FrameLayout) {
        val wv = webView
        webView = null
        overlayRoot = null

        if (wv != null) {
            try {
                // Đóng kết nối WebSocket / timer bên JS trước khi hủy WebView
                wv.evaluateJavascript(
                    "try{window.HinaBoardCore&&window.HinaBoardCore.destroy&&window.HinaBoardCore.destroy();}catch(e){}",
                    null
                )
            } catch (_: Exception) {}
            try { wv.removeJavascriptInterface("HinaBridge") } catch (_: Exception) {}
            try { wv.stopLoading() } catch (_: Exception) {}
            try { wv.loadUrl("about:blank") } catch (_: Exception) {}
            try { root.removeView(wv) } catch (_: Exception) {}
            try { wv.destroy() } catch (_: Exception) {}
        }
        try { hostRoot.removeView(root) } catch (_: Exception) {}
        isShowing = false
        isClosing = false
    }

    private inner class HinaBridge {
        @JavascriptInterface
        fun closeHub() {
            mainHandler.post { dismiss() }
        }

        @JavascriptInterface
        fun copyText(text: String) {
            mainHandler.post {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("hina_room_code", text))
                Toast.makeText(context, "Đã chép: $text", Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun toast(msg: String) {
            mainHandler.post {
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun savePref(key: String, value: String) {
            prefs.edit().putString(key, value).apply()
        }

        @JavascriptInterface
        fun loadPref(key: String): String =
            prefs.getString(key, "") ?: ""
    }
}

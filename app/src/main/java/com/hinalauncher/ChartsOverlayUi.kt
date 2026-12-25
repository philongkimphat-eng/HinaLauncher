package com.hinalauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class ChartsOverlayUi(
    private val activity: Activity,
    private val hostRoot: FrameLayout,
    private val onPickImage: (Intent) -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var container: FrameLayout? = null
    private var webView: WebView? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    var isShowing: Boolean = false
        private set

    fun show() {
        if (isShowing) return
        if (container == null || webView == null) {
            buildOverlay()
        }
        container?.visibility = View.VISIBLE
        container?.bringToFront()
        webView?.onResume()
        isShowing = true
        onVisibilityChanged(true)
    }

    fun dismiss() {
        if (!isShowing) return
        isShowing = false
        cancelPendingFileChooser()
        webView?.onPause()
        container?.visibility = View.GONE
        onVisibilityChanged(false)
    }

    fun handleBack() {
        val wv = webView
        if (wv == null) {
            dismiss()
            return
        }
        val js = """
            (function(){
              var hm = document.getElementById('helpModal');
              if (hm && hm.classList.contains('show')) { hm.classList.remove('show'); return 'handled'; }
              var btn = document.getElementById('btnBack');
              if (btn) { btn.click(); return 'handled'; }
              return 'missing';
            })();
        """.trimIndent()
        wv.evaluateJavascript(js) { res ->
            if (res == null || res == "null" || res.contains("missing")) {
                dismiss()
            }
        }
    }

    fun handleImagePickerResult(resultCode: Int, data: Intent?) {
        val cb = filePathCallback ?: return
        filePathCallback = null
        val results: Array<Uri>? = if (resultCode == Activity.RESULT_OK && data != null) {
            val clip = data.clipData
            val single = data.data
            when {
                clip != null && clip.itemCount > 0 -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                single != null -> arrayOf(single)
                else -> null
            }
        } else {
            null
        }
        cb.onReceiveValue(results)
    }

    fun onResume() {
        if (isShowing) webView?.onResume()
    }

    fun onPause() {
        if (isShowing) webView?.onPause()
    }

    fun release() {
        cancelPendingFileChooser()
        val wv = webView
        webView = null
        if (wv != null) {
            try {
                wv.stopLoading()
                wv.removeJavascriptInterface("HinaBridge")
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            } catch (_: Exception) {}
        }
        val root = container
        container = null
        if (root != null) {
            try { hostRoot.removeView(root) } catch (_: Exception) {}
        }
        isShowing = false
    }

    private fun cancelPendingFileChooser() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildOverlay() {
        val wrap = FrameLayout(activity).apply {
            setBackgroundColor(Color.parseColor("#E8F3FF"))
            isClickable = true
            isFocusable = true
            visibility = View.GONE
        }

        val wv = WebView(activity).apply {
            setBackgroundColor(Color.parseColor("#E8F3FF"))
            overScrollMode = View.OVER_SCROLL_NEVER
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    cancelPendingFileChooser()
                    this@ChartsOverlayUi.filePathCallback = filePathCallback
                    val intent = try {
                        fileChooserParams?.createIntent()
                    } catch (_: Exception) {
                        null
                    } ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                    if (intent.type.isNullOrBlank()) {
                        intent.type = "image/*"
                    }
                    onPickImage(intent)
                    return true
                }
            }
            addJavascriptInterface(ChartsBridge(), "HinaBridge")
            loadUrl("file:///android_asset/charts.html")
        }

        wrap.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        hostRoot.addView(
            wrap,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        container = wrap
        webView = wv
    }

    private inner class ChartsBridge {
        @JavascriptInterface
        fun closeHub() {
            mainHandler.post { dismiss() }
        }

        @JavascriptInterface
        fun saveChartFile(base64Data: String, fileName: String, mimeType: String) {
            try {
                val bytes = Base64.decode(base64Data, Base64.DEFAULT)
                val safeName = fileName
                    .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    .ifBlank { "hina_chart_${System.currentTimeMillis()}" }
                val cleanMime = mimeType
                    .substringBefore(';')
                    .trim()
                    .lowercase(Locale.US)
                    .ifBlank {
                        when {
                            safeName.endsWith(".mp4", true) -> "video/mp4"
                            safeName.endsWith(".webm", true) -> "video/webm"
                            else -> "image/png"
                        }
                    }
                val isVideo = cleanMime.startsWith("video/")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val relativeDir = (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/HinaCharts"
                    val collection = if (isVideo) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                        put(MediaStore.MediaColumns.MIME_TYPE, cleanMime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val resolver = activity.contentResolver
                    val uri = resolver.insert(collection, values)
                        ?: throw IllegalStateException("Không tạo được mục lưu MediaStore.")
                    try {
                        resolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: throw IllegalStateException("Không mở được luồng ghi file.")
                        values.clear()
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                    } catch (err: Exception) {
                        resolver.delete(uri, null, null)
                        throw err
                    }
                    mainHandler.post {
                        Toast.makeText(activity, "Đã lưu vào $relativeDir/$safeName", Toast.LENGTH_LONG).show()
                    }
                } else {
                    val baseDir = activity.getExternalFilesDir(
                        if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                    ) ?: activity.filesDir
                    val outDir = File(baseDir, "HinaCharts").apply { mkdirs() }
                    val outFile = File(outDir, safeName)
                    FileOutputStream(outFile).use { it.write(bytes) }
                    MediaScannerConnection.scanFile(activity, arrayOf(outFile.absolutePath), arrayOf(cleanMime), null)
                    mainHandler.post {
                        Toast.makeText(activity, "Đã lưu: ${outFile.absolutePath}", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    Toast.makeText(activity, "Lỗi lưu file: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

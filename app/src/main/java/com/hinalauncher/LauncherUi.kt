package com.hinalauncher

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

internal data class McVersion(val id: String, val type: String, val url: String)

internal fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

internal fun Activity.enableImmersiveMode() {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, window.decorView).apply {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}

internal fun Context.wrapWithMinecraftBg(content: View): FrameLayout = FrameLayout(this).apply {
    val full = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
    )
    val resId = resources.getIdentifier("bg_minecraft", "drawable", packageName)
    if (resId != 0) {
        val bgImage = ImageView(this@wrapWithMinecraftBg).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            scaleX = 1.08f
            scaleY = 1.08f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setImageResource(resId)
                setRenderEffect(RenderEffect.createBlurEffect(22f, 22f, Shader.TileMode.MIRROR))
            } else {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                val raw = BitmapFactory.decodeResource(resources, resId, opts)
                if (raw != null) setImageBitmap(Bitmap.createScaledBitmap(raw, 56, 32, true))
            }
        }
        val scrim = View(this@wrapWithMinecraftBg).apply {
            background = gradientBg(arrayOf("#9E080D16", "#B80B121F", "#CC080D16"))
        }
        addView(bgImage, full)
        addView(scrim, full)
    } else {
        background = gradientBg(arrayOf("#0B0F17", "#111927", "#0D151B"))
    }
    addView(content, full)
}

internal fun Context.mkText(txt: String, size: Float, hex: String, bold: Boolean = false) =
    TextView(this).apply {
        text = txt; textSize = size; setTextColor(Color.parseColor(hex))
        if (bold) setTypeface(null, Typeface.BOLD)
    }

internal fun Context.createCard() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = roundedBg("#C9111927", 14f, "#593B4F6B")
    setPadding(dp(14), dp(12), dp(14), dp(12))
}

internal fun Context.roundedBg(hex: String, radius: Float, stroke: String? = null) =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radius * resources.displayMetrics.density
        setColor(Color.parseColor(hex))
        if (stroke != null) setStroke(dp(1), Color.parseColor(stroke))
    }

internal fun Context.gradientBg(
    hexes: Array<String>,
    radius: Float = 0f,
    orient: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR,
    stroke: String? = null
) = GradientDrawable(orient, hexes.map { Color.parseColor(it) }.toIntArray()).apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = radius * resources.displayMetrics.density
    if (stroke != null) setStroke(dp(1), Color.parseColor(stroke))
}

internal fun Context.mkSpinnerAdapter(labels: List<String>) =
    object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels) {
        override fun getView(pos: Int, cv: View?, p: ViewGroup): View =
            (super.getView(pos, cv, p) as TextView).apply {
                setTextColor(Color.WHITE); textSize = 13.5f; setPadding(dp(12), 0, dp(12), 0)
            }

        override fun getDropDownView(pos: Int, cv: View?, p: ViewGroup): View =
            (super.getDropDownView(pos, cv, p) as TextView).apply {
                setTextColor(Color.WHITE); textSize = 13.5f
                setBackgroundColor(Color.parseColor("#161E2E")); setPadding(dp(14), dp(11), dp(14), dp(11))
            }
    }

internal object LauncherNet {
    private const val MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

    fun fetchVersions(): List<McVersion> {
        val arr = JSONObject(fetchText(MANIFEST)).getJSONArray("versions")
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            McVersion(o.getString("id"), o.getString("type"), o.getString("url"))
        }
    }

    fun downloadClient(
        filesDir: File,
        ver: McVersion,
        onStatus: (String) -> Unit,
        onProgress: (Int, Long, Long) -> Unit
    ): File {
        val dir = File(filesDir, "versions/${ver.id}").apply { mkdirs() }
        val jsonFile = File(dir, "${ver.id}.json")
        val jarFile = File(dir, "${ver.id}.jar")
        if (jarFile.exists() && jarFile.length() > 1048576L) return jarFile

        onStatus("Đang tải cấu hình ${ver.id}.json...")
        val versionJson = fetchText(ver.url)
        jsonFile.writeText(versionJson)

        val clientUrl = JSONObject(versionJson)
            .getJSONObject("downloads").getJSONObject("client").getString("url")
        onStatus("Đang tải lõi game ${ver.id}.jar...")
        downloadFile(clientUrl, jarFile, onProgress)
        return jarFile
    }

    private fun fetchText(urlStr: String): String {
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 15000
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    private fun downloadFile(urlStr: String, dest: File, onProgress: (Int, Long, Long) -> Unit) {
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        try {
            val total = c.contentLengthLong
            var done = 0L; var last = 0L; val buf = ByteArray(8192)
            c.inputStream.use { inp ->
                FileOutputStream(dest).use { out ->
                    while (true) {
                        val n = inp.read(buf); if (n == -1) break
                        out.write(buf, 0, n); done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 150 || done == total) {
                            last = now
                            onProgress(if (total > 0) ((done * 100) / total).toInt() else 0, done, total)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (dest.exists()) dest.delete(); throw e
        } finally {
            c.disconnect()
        }
    }
}

internal class PixelIconView(
    context: Context,
    private val grid: Array<String>,
    private val palette: Map<Char, Int>,
    private val radiusRatio: Float = 0.2f
) : View(context) {
    private val paint = Paint().apply { isAntiAlias = false }
    private val path = Path(); private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        rect.set(0f, 0f, w, h); path.reset()
        path.addRoundRect(rect, w * radiusRatio, h * radiusRatio, Path.Direction.CW)
        canvas.save(); canvas.clipPath(path)
        val cw = w / 8f; val ch = h / 8f
        for (r in 0..7) for (c in 0..7) {
            paint.color = palette[grid[r][c]] ?: Color.TRANSPARENT
            canvas.drawRect(c * cw, r * ch, (c + 1) * cw + 1f, (r + 1) * ch + 1f, paint)
        }
        canvas.restore()
    }
}

internal fun Context.grassIcon() = PixelIconView(
    this,
    arrayOf("GGGGGGGG", "GLLGGLGG", "GGDGGLDG", "DGDDDGDD", "DDBDDBDD", "DDDBDDLD", "DBDDDDDB", "DDDDBDDD"),
    mapOf(
        'G' to Color.parseColor("#4CAF50"), 'L' to Color.parseColor("#66BB6A"),
        'B' to Color.parseColor("#5D3A1A"), 'D' to Color.parseColor("#7A5230")
    )
)

internal fun Context.steveIcon() = PixelIconView(
    this,
    arrayOf("HHHHHHHH", "HHHHHHHH", "HSSSSSSH", "SSSSSSSS", "SWESSEWS", "SSSNNSSS", "SSBMNBSS", "SSBBBBSS"),
    mapOf(
        'H' to Color.parseColor("#3B2614"), 'W' to Color.WHITE, 'E' to Color.parseColor("#4B3F8F"),
        'N' to Color.parseColor("#B57C5B"), 'M' to Color.parseColor("#8D5B42"),
        'B' to Color.parseColor("#543622"), 'S' to Color.parseColor("#D6A482")
    ),
    0.18f
)

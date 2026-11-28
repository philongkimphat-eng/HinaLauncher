package com.hinalauncher

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private data class McVersion(val id: String, val type: String, val url: String)

class MainActivity : AppCompatActivity() {

    private val manifestUrl = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private val allVersions = mutableListOf<McVersion>()
    private val displayedVersions = mutableListOf<McVersion>()
    private var isDownloading = false

    private lateinit var versionSpinner: Spinner
    private lateinit var snapshotCheck: CheckBox
    private lateinit var heroVersionText: TextView
    private lateinit var heroStateBadge: TextView
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var playButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveMode()

        val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)

        val rootScroll = ScrollView(this).apply {
            isFillViewport = true
            background = gradientBg(
                intArrayOf(Color.parseColor("#0B0F17"), Color.parseColor("#111927"), Color.parseColor("#0D151B")),
                orientation = GradientDrawable.Orientation.TL_BR
            )
        }

        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16.dp(), 14.dp(), 16.dp(), 14.dp())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // ================= CỘT TRÁI: THƯƠNG HIỆU + HỒ SƠ + RAM =================
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.42f).apply {
                marginEnd = 12.dp()
            }
        }

        // Header logo + tên launcher
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4.dp(), 0, 4.dp(), 10.dp())
        }

        val logoIcon = GrassBlockView(this).apply {
            layoutParams = LinearLayout.LayoutParams(34.dp(), 34.dp()).apply {
                marginEnd = 10.dp()
            }
        }

        val brandTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val appTitle = TextView(this).apply {
            text = "HinaLauncher"
            textSize = 18f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
        }

        val appBadge = TextView(this).apply {
            text = "ALPHA 0.3 • ANDROID"
            textSize = 10f
            setTextColor(Color.parseColor("#4ADE80"))
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
        }

        brandTextCol.addView(appTitle)
        brandTextCol.addView(appBadge)
        brandRow.addView(logoIcon)
        brandRow.addView(brandTextCol)

        // Thẻ hồ sơ người chơi
        val profileCard = createCard().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10.dp() }
        }

        val profileTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8.dp())
        }

        val steveAvatar = SteveAvatarView(this).apply {
            layoutParams = LinearLayout.LayoutParams(32.dp(), 32.dp()).apply {
                marginEnd = 10.dp()
            }
        }

        val profileMeta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val profileTitle = TextView(this).apply {
            text = "Tài khoản người chơi"
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setTypeface(null, Typeface.BOLD)
        }
        val profileMode = TextView(this).apply {
            text = "● Chế độ Offline"
            textSize = 11f
            setTextColor(Color.parseColor("#4ADE80"))
        }
        profileMeta.addView(profileTitle)
        profileMeta.addView(profileMode)
        profileTop.addView(steveAvatar)
        profileTop.addView(profileMeta)

        val nameInput = EditText(this).apply {
            hint = "Nhập tên nhân vật..."
            setText(prefs.getString("player", "Steve"))
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = roundedBg("#0F172A", 10f, "#334155")
            setPadding(12.dp(), 9.dp(), 12.dp(), 9.dp())
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }

        profileCard.addView(profileTop)
        profileCard.addView(nameInput)

        // Thẻ cấu hình RAM
        val ramCard = createCard().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            gravity = Gravity.CENTER_VERTICAL
        }

        val savedRamProgress = prefs.getInt("ram_progress", 1)
        var selectedRam = (savedRamProgress + 1) * 512

        val ramHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 8.dp())
        }

        val ramTitle = TextView(this).apply {
            text = "Bộ nhớ RAM"
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val ramPill = TextView(this).apply {
            text = "$selectedRam MB"
            textSize = 12f
            setTextColor(Color.parseColor("#4ADE80"))
            setTypeface(null, Typeface.BOLD)
            background = roundedBg("#132A20", 8f, "#22C55E")
            setPadding(8.dp(), 3.dp(), 8.dp(), 3.dp())
        }

        ramHeader.addView(ramTitle)
        ramHeader.addView(ramPill)

        val ramBar = SeekBar(this).apply {
            max = 7
            progress = savedRamProgress
            progressTintList = ColorStateList.valueOf(Color.parseColor("#22C55E"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#334155"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    selectedRam = (progress + 1) * 512
                    ramPill.text = "$selectedRam MB"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val ramHint = TextView(this).apply {
            text = "Khuyên dùng: 1024 - 2048 MB"
            textSize = 10.5f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, 6.dp(), 0, 0)
        }

        ramCard.addView(ramHeader)
        ramCard.addView(ramBar)
        ramCard.addView(ramHint)

        leftCol.addView(brandRow)
        leftCol.addView(profileCard)
        leftCol.addView(ramCard)

        // ================= CỘT PHẢI: BANNER GAME + PHIÊN BẢN + NÚT PLAY =================
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.58f)
        }

        // Banner Minecraft chính
        val heroBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18.dp(), 14.dp(), 18.dp(), 14.dp())
            background = gradientBg(
                intArrayOf(
                    Color.parseColor("#1B4332"),
                    Color.parseColor("#132F25"),
                    Color.parseColor("#111B27")
                ),
                radiusDp = 16f,
                orientation = GradientDrawable.Orientation.TL_BR,
                strokeHex = "#2D6A4F"
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = 10.dp() }
        }

        val heroTag = TextView(this).apply {
            text = "MINECRAFT: JAVA EDITION"
            textSize = 11f
            setTextColor(Color.parseColor("#86EFAC"))
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.12f
        }

        heroVersionText = TextView(this).apply {
            text = "Đang tải phiên bản..."
            textSize = 24f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 2.dp(), 0, 6.dp())
        }

        heroStateBadge = TextView(this).apply {
            text = "○ Đang kết nối máy chủ Mojang"
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundedBg("#26000000", 8f, "#40FFFFFF")
            setPadding(10.dp(), 4.dp(), 10.dp(), 4.dp())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        heroBanner.addView(heroTag)
        heroBanner.addView(heroVersionText)
        heroBanner.addView(heroStateBadge)

        // Khu vực chọn phiên bản + thanh tiến trình + nút bấm
        val controlCard = createCard().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val versionHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 6.dp())
        }

        val versionLabel = TextView(this).apply {
            text = "Chọn phiên bản"
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        snapshotCheck = CheckBox(this).apply {
            text = "Bản Snapshot"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            buttonTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            setOnCheckedChangeListener { _, _ ->
                if (!isDownloading) refreshSpinnerList()
            }
        }

        versionHeaderRow.addView(versionLabel)
        versionHeaderRow.addView(snapshotCheck)

        versionSpinner = Spinner(this).apply {
            background = roundedBg("#0F172A", 10f, "#334155")
            setPopupBackgroundDrawable(roundedBg("#161E2E", 10f, "#334155"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                42.dp()
            ).apply { bottomMargin = 8.dp() }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    updateSelectedVersionUI()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        statusText = TextView(this).apply {
            text = "Đang lấy danh sách từ máy chủ Mojang..."
            textSize = 11.5f
            setTextColor(Color.parseColor("#93C5FD"))
            maxLines = 1
            setPadding(2.dp(), 0, 2.dp(), 4.dp())
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                8.dp()
            ).apply { bottomMargin = 10.dp() }
        }

        val playBg = RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#44FFFFFF")),
            gradientBg(
                intArrayOf(Color.parseColor("#43A047"), Color.parseColor("#2E7D32")),
                radiusDp = 12f,
                orientation = GradientDrawable.Orientation.TOP_BOTTOM,
                strokeHex = "#66BB6A"
            ),
            null
        )

        playButton = Button(this).apply {
            text = "TẢI & CHƠI"
            textSize = 15f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            background = playBg
            backgroundTintList = null
            isEnabled = false
            alpha = 0.5f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                46.dp()
            )
        }

        controlCard.addView(versionHeaderRow)
        controlCard.addView(versionSpinner)
        controlCard.addView(statusText)
        controlCard.addView(progressBar)
        controlCard.addView(playButton)

        rightCol.addView(heroBanner)
        rightCol.addView(controlCard)

        mainRow.addView(leftCol)
        mainRow.addView(rightCol)
        rootScroll.addView(mainRow)
        setContentView(rootScroll)

        loadVersions()

        playButton.setOnClickListener {
            val pos = versionSpinner.selectedItemPosition
            if (pos < 0 || pos >= displayedVersions.size || isDownloading) return@setOnClickListener

            val player = nameInput.text.toString().ifBlank { "Steve" }
            prefs.edit()
                .putString("player", player)
                .putInt("ram_progress", ramBar.progress)
                .apply()

            val selected = displayedVersions[pos]
            startDownload(selected, player, selectedRam)
        }
    }

    private fun enableImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    private fun loadVersions() {
        Thread {
            try {
                val jsonText = fetchText(manifestUrl)
                val versionsArray = JSONObject(jsonText).getJSONArray("versions")
                val loaded = mutableListOf<McVersion>()

                for (i in 0 until versionsArray.length()) {
                    val item = versionsArray.getJSONObject(i)
                    loaded.add(
                        McVersion(
                            id = item.getString("id"),
                            type = item.getString("type"),
                            url = item.getString("url")
                        )
                    )
                }

                runOnUiThread {
                    allVersions.clear()
                    allVersions.addAll(loaded)
                    refreshSpinnerList()
                    setPlayEnabled(true)
                    statusText.text = "Sẵn sàng • Đã đồng bộ ${allVersions.size} phiên bản từ Mojang"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    heroVersionText.text = "Mất kết nối"
                    heroStateBadge.text = "✕ Kiểm tra mạng Internet"
                    statusText.text = "Lỗi kết nối: ${e.message}"
                }
            }
        }.start()
    }

    private fun refreshSpinnerList() {
        val includeSnapshots = snapshotCheck.isChecked
        displayedVersions.clear()
        displayedVersions.addAll(
            if (includeSnapshots) allVersions else allVersions.filter { it.type == "release" }
        )

        val labels = displayedVersions.map { v ->
            if (v.type == "release") "${v.id}  (Chính thức)" else "${v.id}  (${v.type})"
        }

        val adapter = object : ArrayAdapter<String>(
            this,
            android.R.layout.simple_spinner_item,
            labels
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = 13.5f
                v.setPadding(12.dp(), 0, 12.dp(), 0)
                return v
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getDropDownView(position, convertView, parent) as TextView
                v.setTextColor(Color.WHITE)
                v.textSize = 13.5f
                v.setBackgroundColor(Color.parseColor("#161E2E"))
                v.setPadding(14.dp(), 11.dp(), 14.dp(), 11.dp())
                return v
            }
        }
        versionSpinner.adapter = adapter
        updateSelectedVersionUI()
    }

    private fun updateSelectedVersionUI() {
        val pos = versionSpinner.selectedItemPosition
        if (pos < 0 || pos >= displayedVersions.size) return
        val ver = displayedVersions[pos]
        heroVersionText.text = "Minecraft ${ver.id}"

        val jarFile = File(filesDir, "versions/${ver.id}/${ver.id}.jar")
        if (jarFile.exists() && jarFile.length() > 1048576L) {
            val mb = String.format(Locale.US, "%.1f", jarFile.length() / 1048576.0)
            heroStateBadge.text = "● Đã tải lõi game ($mb MB)"
            heroStateBadge.setTextColor(Color.parseColor("#86EFAC"))
            playButton.text = "CHƠI NGAY"
            progressBar.progress = 100
        } else {
            heroStateBadge.text = "○ Chưa tải về điện thoại"
            heroStateBadge.setTextColor(Color.parseColor("#FDE68A")
            playButton.text = "TẢI & CHƠI"
            if (!isDownloading) progressBar.progress = 0
        }
    }

    private fun startDownload(ver: McVersion, player: String, ramMb: Int) {
        isDownloading = true
        setPlayEnabled(false)
        snapshotCheck.isEnabled = false
        versionSpinner.isEnabled = false
        progressBar.progress = 0

        Thread {
            try {
                val versionDir = File(filesDir, "versions/${ver.id}").apply { mkdirs() }
                val jsonFile = File(versionDir, "${ver.id}.json")
                val jarFile = File(versionDir, "${ver.id}.jar")

                if (jarFile.exists() && jarFile.length() > 1048576L) {
                    val mb = String.format(Locale.US, "%.1f", jarFile.length() / 1048576.0)
                    runOnUiThread {
                        progressBar.progress = 100
                        statusText.text = "Sẵn sàng chạy ${ver.id} ($mb MB) cho $player • $ramMb MB RAM"
                        finishDownload()
                    }
                    return@Thread
                }

                runOnUiThread { statusText.text = "Đang tải cấu hình ${ver.id}.json..." }
                val versionJson = fetchText(ver.url)
                jsonFile.writeText(versionJson)

                val clientUrl = JSONObject(versionJson)
                    .getJSONObject("downloads")
                    .getJSONObject("client")
                    .getString("url")

                runOnUiThread { statusText.text = "Đang tải lõi game ${ver.id}.jar..." }
                downloadFile(clientUrl, jarFile) { percent, done, total ->
                    val doneMb = String.format(Locale.US, "%.1f", done / 1048576.0)
                    val totalMb = String.format(Locale.US, "%.1f", total / 1048576.0)
                    runOnUiThread {
                        progressBar.progress = percent
                        statusText.text = "Đang tải ${ver.id}.jar: $percent% ($doneMb / $totalMb MB)"
                    }
                }

                val finalMb = String.format(Locale.US, "%.1f", jarFile.length() / 1048576.0)
                runOnUiThread {
                    progressBar.progress = 100
                    statusText.text = "Tải xong Minecraft ${ver.id} ($finalMb MB)! Sẵn sàng bước tiếp theo."
                    finishDownload()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Lỗi khi tải: ${e.message}"
                    finishDownload()
                }
            }
        }.start()
    }

    private fun finishDownload() {
        isDownloading = false
        setPlayEnabled(true)
        snapshotCheck.isEnabled = true
        versionSpinner.isEnabled = true
        updateSelectedVersionUI()
    }

    private fun setPlayEnabled(enabled: Boolean) {
        playButton.isEnabled = enabled
        playButton.alpha = if (enabled) 1f else 0.55f
    }

    private fun createCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg("#161E2B", 14f, "#263244")
        setPadding(14.dp(), 12.dp(), 14.dp(), 12.dp())
    }

    private fun roundedBg(
        colorHex: String,
        radiusDp: Float,
        strokeHex: String? = null
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp.dpF()
        setColor(Color.parseColor(colorHex))
        if (strokeHex != null) setStroke(1.dp(), Color.parseColor(strokeHex))
    }

    private fun gradientBg(
        colors: IntArray,
        radiusDp: Float = 0f,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR,
        strokeHex: String? = null
    ): GradientDrawable = GradientDrawable(orientation, colors).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp.dpF()
        if (strokeHex != null) setStroke(1.dp(), Color.parseColor(strokeHex))
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()
    private fun Float.dpF(): Float = this * resources.displayMetrics.density

    private fun fetchText(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFile(urlStr: String, destFile: File, onProgress: (Int, Long, Long) -> Unit) {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        try {
            val total = conn.contentLengthLong
            var downloaded = 0L
            var lastUpdate = 0L
            val buffer = ByteArray(8192)
            conn.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastUpdate > 150 || downloaded == total) {
                            lastUpdate = now
                            val percent = if (total > 0) ((downloaded * 100) / total).toInt() else 0
                            onProgress(percent, downloaded, total)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (destFile.exists()) destFile.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private class GrassBlockView(context: Context) : View(context) {
        private val paint = Paint().apply { isAntiAlias = false }
        private val clipPath = Path()
        private val rect = RectF()
        private val grid = arrayOf(
            "GGGGGGGG",
            "GLLGGLGG",
            "GGDGGLDG",
            "DGDDDGDD",
            "DDBDDBDD",
            "DDDBDDLD",
            "DBDDDDDB",
            "DDDDBDDD"
        )

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rect, w * 0.2f, h * 0.2f, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            val cw = w / 8f
            val ch = h / 8f
            for (r in 0..7) {
                for (c in 0..7) {
                    paint.color = when (grid[r][c]) {
                        'G' -> Color.parseColor("#4CAF50")
                        'L' -> Color.parseColor("#66BB6A")
                        'B' -> Color.parseColor("#5D3A1A")
                        else -> Color.parseColor("#7A5230")
                    }
                    canvas.drawRect(c * cw, r * ch, (c + 1) * cw + 1f, (r + 1) * ch + 1f, paint)
                }
            }
            canvas.restore()
        }
    }

    private class SteveAvatarView(context: Context) : View(context) {
        private val paint = Paint().apply { isAntiAlias = false }
        private val clipPath = Path()
        private val rect = RectF()
        private val grid = arrayOf(
            "HHHHHHHH",
            "HHHHHHHH",
            "HSSSSSSH",
            "SSSSSSSS",
            "SWESSEWS",
            "SSSNNSSS",
            "SSBMNBSS",
            "SSBBBBSS"
        )

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rect, w * 0.18f, h * 0.18f, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            val cw = w / 8f
            val ch = h / 8f
            for (r in 0..7) {
                for (c in 0..7) {
                    paint.color = when (grid[r][c]) {
                        'H' -> Color.parseColor("#3B2614")
                        'W' -> Color.WHITE
                        'E' -> Color.parseColor("#4B3F8F")
                        'N' -> Color.parseColor("#B57C5B")
                        'M' -> Color.parseColor("#8D5B42")
                        'B' -> Color.parseColor("#543622")
                        else -> Color.parseColor("#D6A482")
                    }
                    canvas.drawRect(c * cw, r * ch, (c + 1) * cw + 1f, (r + 1) * ch + 1f, paint)
                }
            }
            canvas.restore()
        }
    }
                                        }

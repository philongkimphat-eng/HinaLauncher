package com.hinalauncher

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val manifestUrl = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private val versionList = mutableListOf<Pair<String, String>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = resources.displayMetrics.density
        val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#181A1B"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((24 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt(), (16 * dp).toInt())
        }

        val title = TextView(this).apply {
            text = "HinaLauncher"
            textSize = 26f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "Minecraft Java Edition - Alpha 0.2"
            textSize = 13f
            setTextColor(Color.parseColor("#A0A0A0"))
            gravity = Gravity.CENTER
            setPadding(0, (2 * dp).toInt(), 0, (14 * dp).toInt())
        }

        val fieldWidth = (320 * dp).toInt()
        val boxParams = LinearLayout.LayoutParams(fieldWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (6 * dp).toInt()
        }

        val nameInput = EditText(this).apply {
            hint = "Nhập tên nhân vật..."
            setText(prefs.getString("player", "Steve"))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.parseColor("#2A2D2E"))
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            isSingleLine = true
        }

        val versionLabel = TextView(this).apply {
            text = "Phiên bản Minecraft:"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(0, (12 * dp).toInt(), 0, (2 * dp).toInt())
        }

        val versionSpinner = Spinner(this).apply {
            setBackgroundColor(Color.parseColor("#2A2D2E"))
        }

        val savedRamProgress = prefs.getInt("ram_progress", 1)
        var selectedRam = (savedRamProgress + 1) * 512

        val ramLabel = TextView(this).apply {
            text = "RAM cấp phát: $selectedRam MB"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, (12 * dp).toInt(), 0, (2 * dp).toInt())
        }

        val ramBar = SeekBar(this).apply {
            max = 7
            progress = savedRamProgress
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    selectedRam = (progress + 1) * 512
                    ramLabel.text = "RAM cấp phát: $selectedRam MB"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val statusText = TextView(this).apply {
            text = "Đang kết nối máy chủ Mojang..."
            textSize = 13f
            setTextColor(Color.parseColor("#90CAF9"))
            gravity = Gravity.CENTER
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
        }

        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }

        val playButton = Button(this).apply {
            text = "TẢI & CHƠI"
            textSize = 15f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#3C8527"))
            setTypeface(null, Typeface.BOLD)
            setPadding((32 * dp).toInt(), (10 * dp).toInt(), (32 * dp).toInt(), (10 * dp).toInt())
            isEnabled = false
        }

        val btnParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = (14 * dp).toInt()
        }

        root.addView(title)
        root.addView(subtitle)
        root.addView(nameInput, boxParams)
        root.addView(versionLabel)
        root.addView(versionSpinner, boxParams)
        root.addView(ramLabel)
        root.addView(ramBar, boxParams)
        root.addView(statusText)
        root.addView(progressBar, boxParams)
        root.addView(playButton, btnParams)

        scroll.addView(root)
        setContentView(scroll)

        loadVersions(versionSpinner, statusText, playButton, dp)

        playButton.setOnClickListener {
            val pos = versionSpinner.selectedItemPosition
            if (pos < 0 || pos >= versionList.size) return@setOnClickListener

            val player = nameInput.text.toString().ifBlank { "Steve" }
            prefs.edit()
                .putString("player", player)
                .putInt("ram_progress", ramBar.progress)
                .apply()

            val (versionId, versionUrl) = versionList[pos]
            startDownload(versionId, versionUrl, player, selectedRam, statusText, progressBar, playButton)
        }
    }

    private fun loadVersions(spinner: Spinner, status: TextView, playBtn: Button, dp: Float) {
        Thread {
            try {
                val jsonText = fetchText(manifestUrl)
                val versionsArray = JSONObject(jsonText).getJSONArray("versions")
                val loaded = mutableListOf<Pair<String, String>>()

                for (i in 0 until versionsArray.length()) {
                    val item = versionsArray.getJSONObject(i)
                    if (item.getString("type") == "release") {
                        loaded.add(item.getString("id") to item.getString("url"))
                    }
                }

                runOnUiThread {
                    versionList.clear()
                    versionList.addAll(loaded)
                    val ids = loaded.map { it.first }
                    val adapter = object : ArrayAdapter<String>(
                        this@MainActivity,
                        android.R.layout.simple_spinner_item,
                        ids
                    ) {
                        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                            val v = super.getView(position, convertView, parent) as TextView
                            v.setTextColor(Color.WHITE)
                            v.setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                            return v
                        }

                        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                            val v = super.getDropDownView(position, convertView, parent) as TextView
                            v.setTextColor(Color.WHITE)
                            v.setBackgroundColor(Color.parseColor("#2A2D2E"))
                            v.setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                            return v
                        }
                    }
                    spinner.adapter = adapter
                    status.text = "Đã tải ${ids.size} phiên bản chính thức từ Mojang!"
                    playBtn.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Không tải được danh sách: ${e.message}"
                }
            }
        }.start()
    }

    private fun startDownload(
        versionId: String,
        versionUrl: String,
        player: String,
        ramMb: Int,
        status: TextView,
        progressBar: ProgressBar,
        playBtn: Button
    ) {
        playBtn.isEnabled = false
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0

        Thread {
            try {
                val versionDir = File(filesDir, "versions/$versionId").apply { mkdirs() }
                val jsonFile = File(versionDir, "$versionId.json")
                val jarFile = File(versionDir, "$versionId.jar")

                if (jarFile.exists() && jarFile.length() > 1048576L) {
                    val mb = String.format(Locale.US, "%.1f", jarFile.length() / 1048576.0)
                    runOnUiThread {
                        progressBar.progress = 100
                        status.text = "Đã có sẵn Minecraft $versionId ($mb MB) cho $player ($ramMb MB RAM)!"
                        playBtn.isEnabled = true
                    }
                    return@Thread
                }

                runOnUiThread { status.text = "Đang tải cấu hình Minecraft $versionId..." }
                val versionJson = fetchText(versionUrl)
                jsonFile.writeText(versionJson)

                val clientUrl = JSONObject(versionJson)
                    .getJSONObject("downloads")
                    .getJSONObject("client")
                    .getString("url")

                runOnUiThread { status.text = "Đang tải lõi game $versionId.jar..." }
                downloadFile(clientUrl, jarFile) { percent, done, total ->
                    val doneMb = String.format(Locale.US, "%.1f", done / 1048576.0)
                    val totalMb = String.format(Locale.US, "%.1f", total / 1048576.0)
                    runOnUiThread {
                        progressBar.progress = percent
                        status.text = "Đang tải $versionId.jar: $percent% ($doneMb / $totalMb MB)"
                    }
                }

                val finalMb = String.format(Locale.US, "%.1f", jarFile.length() / 1048576.0)
                runOnUiThread {
                    progressBar.progress = 100
                    status.text = "Tải xong Minecraft $versionId ($finalMb MB)! Sẵn sàng ghép lõi Java."
                    playBtn.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "Lỗi khi tải: ${e.message}"
                    playBtn.isEnabled = true
                }
            }
        }.start()
    }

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
}

package com.hinalauncher

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val allVersions = mutableListOf<McVersion>()
    private val shownVersions = mutableListOf<McVersion>()
    private var isBusy = false
    private var selectedRam = 1024
    private lateinit var prefs: SharedPreferences

    private lateinit var nameInput: EditText
    private lateinit var ramBar: SeekBar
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
        prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)

        val rootScroll = ScrollView(this).apply {
            isFillViewport = true; setBackgroundColor(Color.TRANSPARENT)
        }
        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            addView(buildLeftCol())
            addView(buildRightCol())
        }
        rootScroll.addView(mainRow)
        setContentView(wrapWithMinecraftBg(rootScroll))

        loadVersions()
        playButton.setOnClickListener {
            val pos = versionSpinner.selectedItemPosition
            if (pos < 0 || pos >= shownVersions.size || isBusy) return@setOnClickListener
            val player = nameInput.text.toString().ifBlank { "Steve" }
            val chosen = shownVersions[pos]
            prefs.edit()
                .putString("player", player)
                .putInt("ram_progress", ramBar.progress)
                .putString("last_version", chosen.id)
                .apply()
            startPrepareAndLaunch(chosen, player, selectedRam)
        }
    }

    private fun buildLeftCol() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.42f)
            .apply { marginEnd = dp(12) }

        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(10))
            addView(grassIcon().apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
            })
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(mkText("HinaLauncher", 18f, "#FFFFFF", true))
                addView(mkText("ALPHA 0.5.3 • JRE8 SAFE", 10f, "#4ADE80", true).apply { letterSpacing = 0.08f })
            })
        })

        addView(createCard().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(8))
                addView(steveIcon().apply {
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(10) }
                })
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(mkText("Tài khoản người chơi", 12f, "#FFFFFF", true))
                    addView(mkText("● Chế độ Offline", 11f, "#4ADE80"))
                })
            })
            nameInput = EditText(this@MainActivity).apply {
                hint = "Nhập tên nhân vật..."; setText(prefs.getString("player", "Steve"))
                textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#CBD5E1"))
                background = roundedBg("#73070C16", 10f, "#7394A3B8"); setPadding(dp(12), dp(9), dp(12), dp(9))
                isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            }
            addView(nameInput)
        })

        val savedRam = prefs.getInt("ram_progress", 1)
        selectedRam = (savedRam + 1) * 512
        val ramPill = mkText("$selectedRam MB", 12f, "#4ADE80", true).apply {
            background = roundedBg("#800D261B", 8f, "#22C55E"); setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        ramBar = SeekBar(this@MainActivity).apply {
            max = 7; progress = savedRam
            progressTintList = ColorStateList.valueOf(Color.parseColor("#22C55E"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#80334155"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    selectedRam = (p + 1) * 512; ramPill.text = "$selectedRam MB"
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        addView(createCard().apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(8))
                addView(mkText("Bộ nhớ RAM", 12f, "#FFFFFF", true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(ramPill)
            })
            addView(ramBar)
            addView(mkText("Khuyên dùng: 1024 - 2048 MB", 10.5f, "#E2E8F0").apply { setPadding(0, dp(6), 0, 0) })
        })
    }

    private fun buildRightCol() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.58f)

        heroVersionText = mkText("Đang tải phiên bản...", 24f, "#FFFFFF", true).apply {
            setPadding(0, dp(2), 0, dp(6))
        }
        heroStateBadge = mkText("○ Đang kết nối máy chủ Mojang", 12f, "#FFFFFF").apply {
            background = roundedBg("#66000000", 8f, "#73FFFFFF"); setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = gradientBg(arrayOf("#73143828", "#660E241C", "#730B1220"), 16f, stroke = "#804ADE80")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                .apply { bottomMargin = dp(10) }
            addView(mkText("MINECRAFT: JAVA EDITION", 11f, "#86EFAC", true).apply { letterSpacing = 0.12f })
            addView(heroVersionText); addView(heroStateBadge)
        })

        snapshotCheck = CheckBox(this@MainActivity).apply {
            text = "Bản Snapshot"; textSize = 11.5f; setTextColor(Color.WHITE)
            buttonTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            setOnCheckedChangeListener { _, _ -> if (!isBusy) refreshSpinnerList() }
        }
        versionSpinner = Spinner(this@MainActivity).apply {
            background = roundedBg("#73070C16", 10f, "#7394A3B8")
            setPopupBackgroundDrawable(roundedBg("#E6111927", 10f, "#73CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
                .apply { bottomMargin = dp(8) }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = updateVersionUI()
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        statusText = mkText("Đang lấy danh sách từ máy chủ Mojang...", 11.5f, "#BAE6FD").apply {
            maxLines = 1; setPadding(dp(2), 0, dp(2), dp(4))
        }
        progressBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            progressTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#801E293B"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8))
                .apply { bottomMargin = dp(10) }
        }
        val logButton = Button(this@MainActivity).apply {
            text = "LOG"; textSize = 13f; setTextColor(Color.parseColor("#38BDF8"))
            setTypeface(null, Typeface.BOLD)
            background = roundedBg("#A60B1220", 12f, "#9938BDF8"); backgroundTintList = null
            layoutParams = LinearLayout.LayoutParams(dp(74), dp(46)).apply { marginEnd = dp(8) }
            setOnClickListener { showConsoleDialog(this@MainActivity) }
        }
        playButton = Button(this@MainActivity).apply {
            text = "TẢI & CHƠI"; textSize = 15f; setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD); letterSpacing = 0.08f
            background = RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#44FFFFFF")),
                gradientBg(arrayOf("#43A047", "#2E7D32"), 12f, GradientDrawable.Orientation.TOP_BOTTOM, "#66BB6A"),
                null
            )
            backgroundTintList = null; isEnabled = false; alpha = 0.5f
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f)
        }
        addView(createCard().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(6))
                addView(mkText("Chọn phiên bản", 12f, "#FFFFFF", true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(snapshotCheck)
            })
            addView(versionSpinner); addView(statusText); addView(progressBar)
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; addView(logButton); addView(playButton)
            })
        })
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    private fun loadVersions() {
        Thread {
            try {
                val loaded = LauncherNet.fetchVersions()
                HinaLogger.log("NET", "Đã đồng bộ ${loaded.size} phiên bản từ Mojang.")
                runOnUiThread {
                    allVersions.clear(); allVersions.addAll(loaded)
                    refreshSpinnerList(); setPlayEnabled(true)
                    statusText.text = "Sẵn sàng • Đã đồng bộ ${allVersions.size} phiên bản từ Mojang"
                }
            } catch (e: Exception) {
                HinaLogger.log("ERR", "Lỗi tải danh sách Mojang: ${e.message}")
                runOnUiThread {
                    heroVersionText.text = "Mất kết nối"; heroStateBadge.text = "✕ Kiểm tra mạng Internet"
                    statusText.text = "Lỗi kết nối: ${e.message}"
                }
            }
        }.start()
    }

    private fun refreshSpinnerList() {
        shownVersions.clear()
        shownVersions.addAll(if (snapshotCheck.isChecked) allVersions else allVersions.filter { it.type == "release" })
        val labels = shownVersions.map {
            if (it.type == "release") "${it.id}  (Chính thức)" else "${it.id}  (${it.type})"
        }
        versionSpinner.adapter = mkSpinnerAdapter(labels)
        val targetId = prefs.getString("last_version", "1.8.8") ?: "1.8.8"
        val idx = shownVersions.indexOfFirst { it.id == targetId }.takeIf { it >= 0 } ?: 0
        if (shownVersions.isNotEmpty()) versionSpinner.setSelection(idx)
        updateVersionUI()
    }

    private fun updateVersionUI() {
        val pos = versionSpinner.selectedItemPosition
        if (pos < 0 || pos >= shownVersions.size) return
        val ver = shownVersions[pos]
        heroVersionText.text = "Minecraft ${ver.id}"
        val readyLibs = GamePrep.readyLibCount(filesDir, ver.id)
        val hasJre = RuntimeManager.findJreInfo(File(filesDir, "runtimes/jre8")) != null
        val jar = File(filesDir, "versions/${ver.id}/${ver.id}.jar")
        when {
            readyLibs > 0 && hasJre -> {
                heroStateBadge.text = "● Sẵn sàng chạy (OpenJDK 8 + ${readyLibs - 1} libs)"
                heroStateBadge.setTextColor(Color.parseColor("#86EFAC"))
                playButton.text = "CHẠY JAVA"; progressBar.progress = 100
            }
            readyLibs > 0 -> {
                heroStateBadge.text = "◐ Đủ game • Sẵn sàng bung OpenJDK 8"
                heroStateBadge.setTextColor(Color.parseColor("#93C5FD"))
                playButton.text = "CÀI JAVA & CHẠY"; if (!isBusy) progressBar.progress = 50
            }
            jar.exists() && jar.length() > 1048576L -> {
                val mb = String.format(Locale.US, "%.1f", jar.length() / 1048576.0)
                heroStateBadge.text = "◐ Đã có lõi ($mb MB) • Cần tải thư viện"
                heroStateBadge.setTextColor(Color.parseColor("#93C5FD"))
                playButton.text = "TẢI & CHẠY"; if (!isBusy) progressBar.progress = 25
            }
            else -> {
                heroStateBadge.text = "○ Chưa tải về điện thoại"
                heroStateBadge.setTextColor(Color.parseColor("#FDE68A"))
                playButton.text = "TẢI & CHƠI"; if (!isBusy) progressBar.progress = 0
            }
        }
    }

    private fun startPrepareAndLaunch(ver: McVersion, player: String, ramMb: Int) {
        isBusy = true; setPlayEnabled(false)
        snapshotCheck.isEnabled = false; versionSpinner.isEnabled = false; progressBar.progress = 0
        Thread {
            try {
                GamePrep.prepareAll(
                    filesDir, ver, player, ramMb,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = pct / 2 } }
                )
                RuntimeManager.ensureJre8(
                    assets, filesDir,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct -> runOnUiThread { progressBar.progress = 50 + (pct / 2) } }
                )

                val logFile = File(filesDir, "jvm_latest.log")
                if (logFile.exists()) logFile.writeText("")

                runOnUiThread {
                    statusText.text = "Đang khởi chạy OpenJDK 8 cho Minecraft ${ver.id}..."
                    showConsoleDialog(this@MainActivity)
                    val intent = Intent(this@MainActivity, JvmService::class.java).apply {
                        putExtra("version_id", ver.id)
                        putExtra("player", player)
                        putExtra("ram_mb", ramMb)
                    }
                    startService(intent)
                }

                tailJvmLog(logFile)
                runOnUiThread {
                    statusText.text = "Tiến trình Java đã kết thúc. Xem chi tiết trong LOG."
                    finishRun()
                }
            } catch (e: Exception) {
                HinaLogger.log("ERR", "Thất bại: ${e.message}")
                runOnUiThread {
                    statusText.text = "Lỗi: ${e.message}"
                    finishRun()
                    showConsoleDialog(this@MainActivity)
                }
            }
        }.start()
    }

    private fun tailJvmLog(logFile: File) {
        var seenLines = 0
        var idleTicks = 0
        var crashSeen = false
        while (idleTicks < 40) {
            Thread.sleep(250)
            if (!logFile.exists()) { idleTicks++; continue }
            val lines = logFile.readLines()
            if (lines.size > seenLines) {
                idleTicks = 0
                for (i in seenLines until lines.size) {
                    val line = lines[i]
                    if (line == "=== JVM_DONE ===") return
                    if (line.contains("hs_err_pid")) crashSeen = true
                    HinaLogger.log("JVM", line)
                }
                seenLines = lines.size
            } else {
                idleTicks++
                if (crashSeen && idleTicks >= 4) break
            }
        }
        dumpLatestHsErr()
    }

    private fun dumpLatestHsErr() {
        val gameDir = File(filesDir, "minecraft")
        val errFile = gameDir.listFiles { f -> f.name.startsWith("hs_err_pid") && f.name.endsWith(".log") }
            ?.maxByOrNull { it.lastModified() } ?: return
        HinaLogger.log("HS_ERR", "===== Chi tiết lỗi (${errFile.name}) =====")
        var capture = false
        var count = 0
        for (line in errFile.readLines()) {
            if (line.startsWith("Current thread") || line.startsWith("Native frames:") || line.startsWith("CPU:")) {
                capture = true
            }
            if (capture) {
                if (line.isBlank()) { capture = false; continue }
                HinaLogger.log("HS_ERR", line)
                if (++count >= 25) break
            }
        }
    }

    private fun finishRun() {
        isBusy = false; setPlayEnabled(true)
        snapshotCheck.isEnabled = true; versionSpinner.isEnabled = true; updateVersionUI()
    }

    private fun setPlayEnabled(enabled: Boolean) {
        playButton.isEnabled = enabled; playButton.alpha = if (enabled) 1f else 0.55f
    }
}

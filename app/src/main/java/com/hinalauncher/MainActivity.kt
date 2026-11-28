package com.hinalauncher

import android.content.Context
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
    private var isDownloading = false
    private var selectedRam = 1024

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
        val prefs = getSharedPreferences("hina_prefs", Context.MODE_PRIVATE)

        val rootScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }
        val mainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            addView(buildLeftCol(prefs))
            addView(buildRightCol())
        }
        rootScroll.addView(mainRow)
        setContentView(wrapWithMinecraftBg(rootScroll))

        loadVersions()
        playButton.setOnClickListener {
            val pos = versionSpinner.selectedItemPosition
            if (pos < 0 || pos >= shownVersions.size || isDownloading) return@setOnClickListener
            val player = nameInput.text.toString().ifBlank { "Steve" }
            prefs.edit().putString("player", player).putInt("ram_progress", ramBar.progress).apply()
            startDownload(shownVersions[pos], player, selectedRam)
        }
    }

    private fun buildLeftCol(prefs: SharedPreferences) = LinearLayout(this).apply {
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
                addView(mkText("ALPHA 0.3.5 • ANDROID", 10f, "#4ADE80", true).apply { letterSpacing = 0.08f })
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
                    addView(mkText("Tài khoản người chơi", 12f, "#E2E8F0", true))
                    addView(mkText("● Chế độ Offline", 11f, "#4ADE80"))
                })
            })
            nameInput = EditText(this@MainActivity).apply {
                hint = "Nhập tên nhân vật..."; setText(prefs.getString("player", "Steve"))
                textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#64748B"))
                background = roundedBg("#BF0B1220", 10f, "#4D475569"); setPadding(dp(12), dp(9), dp(12), dp(9))
                isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            }
            addView(nameInput)
        })

        val savedRam = prefs.getInt("ram_progress", 1)
        selectedRam = (savedRam + 1) * 512
        val ramPill = mkText("$selectedRam MB", 12f, "#4ADE80", true).apply {
            background = roundedBg("#CC132A20", 8f, "#22C55E"); setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        ramBar = SeekBar(this@MainActivity).apply {
            max = 7; progress = savedRam
            progressTintList = ColorStateList.valueOf(Color.parseColor("#22C55E"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#334155"))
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
                addView(mkText("Bộ nhớ RAM", 12f, "#E2E8F0", true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(ramPill)
            })
            addView(ramBar)
            addView(mkText("Khuyên dùng: 1024 - 2048 MB", 10.5f, "#94A3B8").apply { setPadding(0, dp(6), 0, 0) })
        })
    }

    private fun buildRightCol() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.58f)

        heroVersionText = mkText("Đang tải phiên bản...", 24f, "#FFFFFF", true).apply {
            setPadding(0, dp(2), 0, dp(6))
        }
        heroStateBadge = mkText("○ Đang kết nối máy chủ Mojang", 12f, "#E2E8F0").apply {
            background = roundedBg("#4D000000", 8f, "#4DFFFFFF"); setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = gradientBg(arrayOf("#CC1B4332", "#C4132F25", "#BF111B27"), 16f, stroke = "#73388E68")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                .apply { bottomMargin = dp(10) }
            addView(mkText("MINECRAFT: JAVA EDITION", 11f, "#86EFAC", true).apply { letterSpacing = 0.12f })
            addView(heroVersionText); addView(heroStateBadge)
        })

        snapshotCheck = CheckBox(this@MainActivity).apply {
            text = "Bản Snapshot"; textSize = 11.5f; setTextColor(Color.parseColor("#CBD5E1"))
            buttonTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            setOnCheckedChangeListener { _, _ -> if (!isDownloading) refreshSpinnerList() }
        }
        versionSpinner = Spinner(this@MainActivity).apply {
            background = roundedBg("#BF0B1220", 10f, "#4D475569")
            setPopupBackgroundDrawable(roundedBg("#161E2E", 10f, "#334155"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42))
                .apply { bottomMargin = dp(8) }
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = updateVersionUI()
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        statusText = mkText("Đang lấy danh sách từ máy chủ Mojang...", 11.5f, "#93C5FD").apply {
            maxLines = 1; setPadding(dp(2), 0, dp(2), dp(4))
        }
        progressBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            progressTintList = ColorStateList.valueOf(Color.parseColor("#4ADE80"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#1E293B"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8))
                .apply { bottomMargin = dp(10) }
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
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46))
        }
        addView(createCard().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(6))
                addView(mkText("Chọn phiên bản", 12f, "#E2E8F0", true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(snapshotCheck)
            })
            addView(versionSpinner); addView(statusText); addView(progressBar); addView(playButton)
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
                runOnUiThread {
                    allVersions.clear(); allVersions.addAll(loaded)
                    refreshSpinnerList(); setPlayEnabled(true)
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
        shownVersions.clear()
        shownVersions.addAll(if (snapshotCheck.isChecked) allVersions else allVersions.filter { it.type == "release" })
        val labels = shownVersions.map {
            if (it.type == "release") "${it.id}  (Chính thức)" else "${it.id}  (${it.type})"
        }
        versionSpinner.adapter = mkSpinnerAdapter(labels)
        updateVersionUI()
    }

    private fun updateVersionUI() {
        val pos = versionSpinner.selectedItemPosition
        if (pos < 0 || pos >= shownVersions.size) return
        val ver = shownVersions[pos]
        heroVersionText.text = "Minecraft ${ver.id}"
        val jar = File(filesDir, "versions/${ver.id}/${ver.id}.jar")
        if (jar.exists() && jar.length() > 1048576L) {
            val mb = String.format(Locale.US, "%.1f", jar.length() / 1048576.0)
            heroStateBadge.text = "● Đã tải lõi game ($mb MB)"
            heroStateBadge.setTextColor(Color.parseColor("#86EFAC"))
            playButton.text = "CHƠI NGAY"; progressBar.progress = 100
        } else {
            heroStateBadge.text = "○ Chưa tải về điện thoại"
            heroStateBadge.setTextColor(Color.parseColor("#FDE68A"))
            playButton.text = "TẢI & CHƠI"; if (!isDownloading) progressBar.progress = 0
        }
    }

    private fun startDownload(ver: McVersion, player: String, ramMb: Int) {
        isDownloading = true; setPlayEnabled(false)
        snapshotCheck.isEnabled = false; versionSpinner.isEnabled = false; progressBar.progress = 0
        Thread {
            try {
                val jar = LauncherNet.downloadClient(
                    filesDir, ver,
                    onStatus = { msg -> runOnUiThread { statusText.text = msg } },
                    onProgress = { pct, done, total ->
                        val d = String.format(Locale.US, "%.1f", done / 1048576.0)
                        val t = String.format(Locale.US, "%.1f", total / 1048576.0)
                        runOnUiThread {
                            progressBar.progress = pct
                            statusText.text = "Đang tải ${ver.id}.jar: $pct% ($d / $t MB)"
                        }
                    }
                )
                val mb = String.format(Locale.US, "%.1f", jar.length() / 1048576.0)
                runOnUiThread {
                    progressBar.progress = 100
                    statusText.text = "Sẵn sàng ${ver.id} ($mb MB) cho $player • $ramMb MB RAM"
                    finishDownload()
                }
            } catch (e: Exception) {
                runOnUiThread { statusText.text = "Lỗi khi tải: ${e.message}"; finishDownload() }
            }
        }.start()
    }

    private fun finishDownload() {
        isDownloading = false; setPlayEnabled(true)
        snapshotCheck.isEnabled = true; versionSpinner.isEnabled = true; updateVersionUI()
    }

    private fun setPlayEnabled(enabled: Boolean) {
        playButton.isEnabled = enabled; playButton.alpha = if (enabled) 1f else 0.55f
    }
}

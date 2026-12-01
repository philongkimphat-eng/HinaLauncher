package com.hinalauncher

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal object HinaLogger {
    private val lines = ArrayList<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    @Volatile var onUpdate: ((String) -> Unit)? = null

    fun log(tag: String, msg: String) {
        val text = synchronized(lines) {
            if (lines.size >= 600) lines.removeAt(0)
            lines.add("[${fmt.format(Date())}] [$tag] $msg")
            lines.joinToString("\n")
        }
        onUpdate?.invoke(text)
    }

    fun fullText(): String = synchronized(lines) {
        if (lines.isEmpty()) "Chưa có nhật ký nào. Hãy bấm TẢI & CHƠI để kiểm tra." else lines.joinToString("\n")
    }

    fun lineCount(): Int = synchronized(lines) { lines.size }

    fun clear() {
        synchronized(lines) { lines.clear() }
        onUpdate?.invoke(fullText())
    }
}

internal fun showConsoleDialog(activity: Activity) {
    val dialog = Dialog(activity)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

    val density = activity.resources.displayMetrics.density
    fun px(v: Int): Int = (v * density).toInt()

    fun cardBg(fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float = 1.1f): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * density
            setStroke((strokeDp * density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    fun topBg(fillHex: String, radiusDp: Float): GradientDrawable {
        val r = radiusDp * density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    fun bottomBg(fillHex: String, radiusDp: Float): GradientDrawable {
        val r = radiusDp * density
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        }
    }

    fun makeDot(hex: String): View = View(activity).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(hex))
        }
        layoutParams = LinearLayout.LayoutParams(px(8), px(8)).apply { marginStart = px(5) }
    }

    fun toolBtn(label: String, bgHex: String, fgHex: String, strokeHex: String, onClick: () -> Unit) = Button(activity).apply {
        text = label
        textSize = 11f
        setTextColor(Color.parseColor(fgHex))
        setTypeface(null, Typeface.BOLD)
        background = cardBg(bgHex, 8f, strokeHex, 1.1f)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding(px(11), 0, px(11), 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, px(30)
        ).apply { marginEnd = px(6) }
        setOnClickListener { onClick() }
    }

    // Khung cua so Blue Archive
    val windowBox = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = cardBg("#FAFCFF", 14f, "#7DD3FC", 1.6f)
        elevation = px(8).toFloat()
    }

    // Thanh tieu de xanh navy dong bo voi HINA EXPLORER
    val titleBar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = topBg("#2B3E5C", 13f)
        setPadding(px(12), px(7), px(10), px(7))

        addView(TextView(activity).apply {
            text = "HINA CONSOLE"
            textSize = 12.5f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })

        addView(TextView(activity).apply {
            text = "NHẬT KÝ HỆ THỐNG"
            textSize = 9.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FDE047"))
            background = cardBg("#1E293B", 6f, "#38BDF8", 1f)
            setPadding(px(7), px(2), px(7), px(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(8) }
        })

        addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        addView(makeDot("#38BDF8"))
        addView(makeDot("#FDE047"))
        addView(TextView(activity).apply {
            text = "✕"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg("#EF4444", 7f, "#FCA5A5", 1f)
            layoutParams = LinearLayout.LayoutParams(px(28), px(24)).apply { marginStart = px(8) }
            setOnClickListener { dialog.dismiss() }
        })
    }

    val logView = TextView(activity).apply {
        text = HinaLogger.fullText()
        textSize = 11f
        typeface = Typeface.MONOSPACE
        setTextColor(Color.parseColor("#1E293B"))
        setTextIsSelectable(true)
        setLineSpacing(px(2).toFloat(), 1f)
    }

    val scroll = ScrollView(activity).apply {
        setBackgroundColor(Color.parseColor("#FFFFFF"))
        setPadding(px(12), px(10), px(12), px(10))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        addView(logView)
    }

    val lineCountLabel = TextView(activity).apply {
        text = "${HinaLogger.lineCount()} dòng nhật ký"
        textSize = 10.5f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#0284C7"))
    }

    val actionBar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#F1F5F9"))
        setPadding(px(10), px(6), px(10), px(6))

        addView(toolBtn("Chép nhật ký", "#5CD2FA", "#0F2942", "#0284C7") {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("HinaLog", HinaLogger.fullText()))
            Toast.makeText(activity, "Đã sao chép nhật ký!", Toast.LENGTH_SHORT).show()
        })
        addView(toolBtn("Cuộn cuối", "#EFF6FF", "#0369A1", "#7DD3FC") {
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        })
        addView(toolBtn("Xóa", "#FEE2E2", "#B91C1C", "#FCA5A5") {
            HinaLogger.clear()
        })
        addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        addView(lineCountLabel)
    }

    val divider1 = View(activity).apply {
        setBackgroundColor(Color.parseColor("#CBD5E1"))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1).coerceAtLeast(1))
    }

    val divider2 = View(activity).apply {
        setBackgroundColor(Color.parseColor("#CBD5E1"))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1).coerceAtLeast(1))
    }

    val footer = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = bottomBg("#F1F5F9", 13f)
        setPadding(px(12), px(5), px(12), px(5))
        addView(TextView(activity).apply {
            text = "Hina Engine • Chạm giữ văn bản để chọn hoặc bấm Chép nhật ký"
            textSize = 10f
            setTextColor(Color.parseColor("#64748B"))
        })
    }

    windowBox.addView(titleBar)
    windowBox.addView(actionBar)
    windowBox.addView(divider1)
    windowBox.addView(scroll)
    windowBox.addView(divider2)
    windowBox.addView(footer)
    dialog.setContentView(windowBox)

    HinaLogger.onUpdate = { full ->
        activity.runOnUiThread {
            logView.text = full
            lineCountLabel.text = "${HinaLogger.lineCount()} dòng nhật ký"
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }
    dialog.setOnDismissListener { HinaLogger.onUpdate = null }
    dialog.show()

    val dm = activity.resources.displayMetrics
    dialog.window?.setLayout((dm.widthPixels * 0.92).toInt(), (dm.heightPixels * 0.88).toInt())
    scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
}

internal data class PrepSummary(
    val versionId: String,
    val mainClass: String,
    val javaVersion: Int,
    val libCount: Int,
    val assetCount: Int
)

internal object GamePrep {
    private data class LibItem(val name: String, val path: String, val url: String, val size: Long)
    private val YEAR_DROP_REGEX = Regex("^2[6-9]\\.")

    fun is26Series(versionId: String): Boolean {
        return YEAR_DROP_REGEX.containsMatchIn(versionId) ||
            versionId.contains("-26.", ignoreCase = true)
    }

    fun isModernProfile(versionId: String): Boolean {
        return versionId == FabricInstaller.FABRIC_VERSION_ID ||
            is26Series(versionId) ||
            versionId.startsWith("1.21") ||
            versionId.startsWith("1.20") ||
            versionId.startsWith("1.19") ||
            versionId.startsWith("1.18") ||
            versionId.startsWith("1.17")
    }

    fun gameDirFor(filesDir: File, versionId: String): File {
        val folder = when {
            is26Series(versionId) -> "minecraft_26"
            versionId.startsWith("1.21") -> "minecraft_121"
            isModernProfile(versionId) -> "minecraft_fabric_1201"
            else -> "minecraft"
        }
        return File(filesDir, folder).apply { mkdirs() }
    }

    fun readyLibCount(filesDir: File, versionId: String): Int {
        if (versionId == FabricInstaller.FABRIC_VERSION_ID) {
            return if (FabricInstaller.isInstalled(filesDir)) 1 else 0
        }
        val marker = File(filesDir, "versions/$versionId/classpath.txt")
        val jar = File(filesDir, "versions/$versionId/$versionId.jar")
        if (!marker.exists() || !jar.exists() || jar.length() <= 1048576L) return 0
        return marker.readLines().count { it.isNotBlank() && File(it).exists() }
    }

    fun prepareAll(
        filesDir: File,
        ver: McVersion,
        player: String,
        ramMb: Int,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): PrepSummary {
        HinaLogger.log("INIT", "===== Bắt đầu chuẩn bị Minecraft ${ver.id} =====")
        onProgress(2)

        val verDir = File(filesDir, "versions/${ver.id}").apply { mkdirs() }
        val jsonFile = File(verDir, "${ver.id}.json")
        val jarFile = LauncherNet.downloadClient(
            filesDir, ver,
            onStatus = { msg -> onStatus(msg); HinaLogger.log("CORE", msg) },
            onProgress = { pct, done, total ->
                val d = String.format(Locale.US, "%.1f", done / 1048576.0)
                val t = String.format(Locale.US, "%.1f", total / 1048576.0)
                onStatus("Đang tải lõi ${ver.id}.jar: $pct% ($d/$t MB)")
                onProgress((pct * 0.25f).toInt())
            }
        )
        if (!jsonFile.exists()) {
            HinaLogger.log("CORE", "Tải bổ sung tệp cấu hình ${ver.id}.json...")
            jsonFile.writeText(fetchText(ver.url))
        }
        HinaLogger.log("CORE", "Đã sẵn sàng ${jarFile.name} (${String.format(Locale.US, "%.1f", jarFile.length() / 1048576.0)} MB)")

        val root = JSONObject(jsonFile.readText())
        val mainClass = root.optString("mainClass", "net.minecraft.client.main.Main")
        val javaVer = root.optJSONObject("javaVersion")?.optInt("majorVersion", 8) ?: 8
        HinaLogger.log("JSON", "MainClass: $mainClass | Yêu cầu: Java $javaVer")

        val libsArray = root.optJSONArray("libraries") ?: JSONArray()
        val tasks = mutableListOf<LibItem>()
        var skipped = 0
        var usesSdl3 = false
        for (i in 0 until libsArray.length()) {
            val lib = libsArray.getJSONObject(i)
            val name = lib.optString("name", "unknown")
            if (name.contains("lwjgl-sdl", ignoreCase = true)) usesSdl3 = true
            if (!isAllowedOnLinux(lib.optJSONArray("rules"))) { skipped++; continue }
            val art = lib.optJSONObject("downloads")?.optJSONObject("artifact")
            if (art == null) {
                skipped++
                continue
            }
            val artPath = art.getString("path")
            if (name.contains(":natives-", ignoreCase = true) || artPath.contains("-natives-", ignoreCase = true)) {
                skipped++
                continue
            }
            tasks.add(LibItem(name, artPath, art.getString("url"), art.optLong("size", 0L)))
        }
        HinaLogger.log(
            "LIBS",
            "Cần ${tasks.size} thư viện Java (lọc bỏ $skipped tệp OS khác/native PC)" +
                if (usesSdl3) " | Backend: SDL3" else ""
        )

        val cpList = mutableListOf<String>()
        var downloadedNew = 0
        tasks.forEachIndexed { idx, item ->
            val dest = File(filesDir, "libraries/${item.path}")
            val pct = 25 + ((idx + 1) * 65 / tasks.size.coerceAtLeast(1))
            if (dest.exists() && (item.size <= 0L || dest.length() == item.size)) {
                onStatus("Kiểm tra thư viện (${idx + 1}/${tasks.size}): ${dest.name}")
            } else {
                onStatus("Đang tải (${idx + 1}/${tasks.size}): ${dest.name}")
                HinaLogger.log("DL", "[${idx + 1}/${tasks.size}] ${dest.name}")
                downloadSimple(item.url, dest)
                downloadedNew++
            }
            cpList.add(dest.absolutePath)
            onProgress(pct)
        }
        cpList.add(jarFile.absolutePath)
        HinaLogger.log("LIBS", "Hoàn tất thư viện! Tải mới $downloadedNew, dùng sẵn ${tasks.size - downloadedNew}.")

        var assetCount = 0
        val assetObj = root.optJSONObject("assetIndex")
        val assetId = assetObj?.optString("id", "legacy") ?: "legacy"
        if (assetObj != null) {
            val idxFile = File(filesDir, "assets/indexes/$assetId.json")
            if (!idxFile.exists()) {
                onStatus("Đang tải chỉ mục tài nguyên $assetId.json...")
                downloadSimple(assetObj.getString("url"), idxFile)
            }
            assetCount = JSONObject(idxFile.readText()).optJSONObject("objects")?.length() ?: 0
            HinaLogger.log("ASSETS", "Chỉ mục '$assetId' hợp lệ ($assetCount tệp âm thanh/hình ảnh).")
        }

        File(verDir, "classpath.txt").writeText(cpList.joinToString("\n"))
        val uuid = UUID.nameUUIDFromBytes("OfflinePlayer:$player".toByteArray(Charsets.UTF_8)).toString()
        val gameDir = gameDirFor(filesDir, ver.id)
        HinaLogger.log("CMD", "Hồ sơ: $player | UUID: $uuid | RAM: ${ramMb}MB")
        HinaLogger.log("CMD", "Classpath: ${cpList.size} tệp JAR | GameDir: ${gameDir.absolutePath}")
        HinaLogger.log("READY", "Đủ 100% tệp Java cho Minecraft ${ver.id}! Sẵn sàng ghép OpenJDK $javaVer ARM64.")
        onProgress(100)
        return PrepSummary(ver.id, mainClass, javaVer, tasks.size, assetCount)
    }

    private fun isAllowedOnLinux(rules: JSONArray?): Boolean {
        if (rules == null || rules.length() == 0) return true
        var allowed = false
        for (i in 0 until rules.length()) {
            val r = rules.getJSONObject(i)
            val os = r.optJSONObject("os")
            val osName = os?.optString("name", "")?.lowercase(Locale.US).orEmpty()
            val osArch = os?.optString("arch", "")?.lowercase(Locale.US).orEmpty()
            val nameOk = osName.isEmpty() || osName == "linux"
            val archOk = osArch.isEmpty() || osArch == "arm64" || osArch == "aarch64"
            if (nameOk && archOk) allowed = r.optString("action", "allow") == "allow"
        }
        return allowed
    }

    private fun fetchText(urlStr: String): String {
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 15000
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    private fun downloadSimple(urlStr: String, dest: File) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        try {
            val buf = ByteArray(8192)
            c.inputStream.use { inp ->
                FileOutputStream(tmp).use { out ->
                    while (true) {
                        val n = inp.read(buf); if (n == -1) break
                        out.write(buf, 0, n)
                    }
                }
            }
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            throw e
        } finally {
            c.disconnect()
        }
    }
}

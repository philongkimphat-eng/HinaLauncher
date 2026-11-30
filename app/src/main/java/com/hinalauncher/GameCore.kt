package com.hinalauncher

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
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
            if (lines.size >= 400) lines.removeAt(0)
            lines.add("[${fmt.format(Date())}] [$tag] $msg")
            lines.joinToString("\n")
        }
        onUpdate?.invoke(text)
    }

    fun fullText(): String = synchronized(lines) {
        if (lines.isEmpty()) "Chưa có nhật ký nào. Hãy bấm TẢI & CHƠI để kiểm tra." else lines.joinToString("\n")
    }

    fun clear() {
        synchronized(lines) { lines.clear() }
        onUpdate?.invoke(fullText())
    }
}

internal fun showConsoleDialog(activity: Activity) {
    val dialog = Dialog(activity)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

    val box = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = activity.roundedBg("#F20A0F18", 14f, "#8038BDF8")
        setPadding(activity.dp(14), activity.dp(12), activity.dp(14), activity.dp(12))
    }

    fun smallBtn(label: String, bgHex: String, onClick: () -> Unit) = Button(activity).apply {
        text = label; textSize = 11.5f; setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        background = activity.roundedBg(bgHex, 8f); backgroundTintList = null
        setPadding(activity.dp(10), 0, activity.dp(10), 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(32)
        ).apply { marginStart = activity.dp(6) }
        setOnClickListener { onClick() }
    }

    val logView = TextView(activity).apply {
        text = HinaLogger.fullText()
        textSize = 11f
        typeface = Typeface.MONOSPACE
        setTextColor(Color.parseColor("#E2E8F0"))
        setTextIsSelectable(true)
    }

    val scroll = ScrollView(activity).apply {
        background = activity.roundedBg("#FF05080F", 10f, "#40334155")
        setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        addView(logView)
    }

    val topBar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, activity.dp(8))
        addView(activity.mkText("CONSOLE LOG • HINA ENGINE", 13f, "#38BDF8", true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(smallBtn("Chép", "#1E3A5F") {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("HinaLog", HinaLogger.fullText()))
            Toast.makeText(activity, "Đã sao chép nhật ký!", Toast.LENGTH_SHORT).show()
        })
        addView(smallBtn("Xóa", "#475569") { HinaLogger.clear() })
        addView(smallBtn("Đóng", "#991B1B") { dialog.dismiss() })
    }

    box.addView(topBar)
    box.addView(scroll)
    dialog.setContentView(box)

    HinaLogger.onUpdate = { full ->
        activity.runOnUiThread {
            logView.text = full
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

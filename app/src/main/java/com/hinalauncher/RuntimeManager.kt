package com.hinalauncher

import android.content.res.AssetManager
import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal data class JreInfo(
    val jreHome: String,
    val archDir: String,
    val jliPath: String,
    val jvmPath: String
)

internal object RuntimeManager {

    private const val PRIMARY_JRE17_URL =
        "https://github.com/PojavLauncherTeam/android-openjdk-build-multiarch/releases/download/jre17-ec28559/jre17-arm64-20210825-release.tar.xz"

    fun requiredJavaMajor(filesDir: File, versionId: String): Int {
        val jf = File(filesDir, "versions/$versionId/$versionId.json")
        if (jf.exists()) {
            try {
                val maj = JSONObject(jf.readText())
                    .optJSONObject("javaVersion")
                    ?.optInt("majorVersion", -1) ?: -1
                if (maj > 0) return maj
            } catch (_: Exception) {}
        }
        return when {
            versionId == FabricInstaller.FABRIC_VERSION_ID -> 17
            versionId.startsWith("1.21") -> 21
            versionId.startsWith("1.20") || versionId.startsWith("1.19") ||
                versionId.startsWith("1.18") || versionId.startsWith("1.17") -> 17
            else -> 8
        }
    }

    fun hasJreForVersion(filesDir: File, versionId: String): Boolean {
        val dirName = if (requiredJavaMajor(filesDir, versionId) >= 17) "runtimes/jre17" else "runtimes/jre8"
        return findJreInfo(File(filesDir, dirName)) != null
    }

    fun ensureJreForVersion(
        assets: AssetManager,
        filesDir: File,
        versionId: String,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): JreInfo {
        return if (requiredJavaMajor(filesDir, versionId) >= 17) {
            ensureJre17(filesDir, onStatus, onProgress)
        } else {
            ensureJre8(assets, filesDir, onStatus, onProgress)
        }
    }

    fun findJreInfo(jreRoot: File): JreInfo? {
        if (!jreRoot.exists()) return null
        val soFiles = jreRoot.walkTopDown()
            .filter { !it.isDirectory && it.name.endsWith(".so") && it.exists() }
            .toList()
        val jvm = soFiles.firstOrNull { it.name == "libjvm.so" } ?: return null
        val jli = soFiles.firstOrNull { it.name == "libjli.so" }
        val archDir = jvm.parentFile?.parentFile ?: return null
        val jreHome = when {
            archDir.name == "lib" -> archDir.parentFile ?: jreRoot
            archDir.parentFile?.name == "lib" -> archDir.parentFile?.parentFile ?: jreRoot
            else -> jreRoot
        }
        return JreInfo(
            jreHome = jreHome.absolutePath,
            archDir = archDir.absolutePath,
            jliPath = jli?.absolutePath ?: "",
            jvmPath = jvm.absolutePath
        )
    }

    fun ensureJre8(
        assets: AssetManager,
        filesDir: File,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): JreInfo {
        val jreRoot = File(filesDir, "runtimes/jre8")
        findJreInfo(jreRoot)?.let {
            HinaLogger.log("JRE", "Dùng sẵn OpenJDK 8 ARM64! jvm=${File(it.jvmPath).name}")
            onProgress(100)
            return it
        }

        if (jreRoot.exists()) jreRoot.deleteRecursively()
        jreRoot.mkdirs()

        val assetNames = assets.list("jre8")
            ?.filter { it.endsWith(".tar.xz") }
            ?.sorted()
            ?: emptyList()
        if (assetNames.isEmpty()) {
            throw IllegalStateException("APK chưa được đóng gói sẵn assets/jre8/*.tar.xz")
        }

        HinaLogger.log("JRE", "Giải nén OpenJDK 8 ARM64 tích hợp sẵn trong APK...")
        onStatus("Đang cài OpenJDK 8 ARM64 tích hợp sẵn...")
        var totalFiles = 0
        for (name in assetNames) {
            assets.open("jre8/$name").use { raw ->
                totalFiles += extractTarXz(raw, jreRoot) { n ->
                    if (n % 25 == 0) {
                        val pct = minOf(90, (n * 90) / 350)
                        onProgress(pct)
                        onStatus("Đang giải nén OpenJDK 8 ($n tệp)...")
                    }
                }
            }
        }

        onProgress(95)
        fixPermissions(jreRoot)
        val info = findJreInfo(jreRoot)
            ?: throw IllegalStateException("Giải nén $totalFiles tệp nhưng không thấy libjvm.so")
        HinaLogger.log("JRE", "Cài xong OpenJDK 8 ARM64 ($totalFiles tệp)! Home: ${info.jreHome}")
        onProgress(100)
        return info
    }

    fun ensureJre17(
        filesDir: File,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): JreInfo {
        val jreRoot = File(filesDir, "runtimes/jre17")
        findJreInfo(jreRoot)?.let {
            HinaLogger.log("JRE17", "Dùng sẵn OpenJDK 17 ARM64! Home=${it.jreHome}")
            onProgress(100)
            return it
        }

        val cacheDir = File(filesDir, "cache").apply { mkdirs() }
        val archiveFile = File(cacheDir, "jre17-arm64.tar.xz")

        if (!archiveFile.exists() || archiveFile.length() < 10_000_000L) {
            onStatus("Đang tải OpenJDK 17 ARM64 (chỉ tải 1 lần đầu)...")
            HinaLogger.log("JRE17", "Bắt đầu tải OpenJDK 17 ARM64...")
            val urls = buildJre17Urls()
            downloadJreArchive(urls, archiveFile) { pct, doneMb, totalMb ->
                val txt = if (totalMb > 0.0) {
                    String.format(Locale.US, "Đang tải Java 17: %d%% (%.1f/%.1f MB)", pct, doneMb, totalMb)
                } else {
                    String.format(Locale.US, "Đang tải Java 17: %.1f MB...", doneMb)
                }
                onStatus(txt)
                onProgress((pct * 60) / 100)
            }
        }

        if (jreRoot.exists()) jreRoot.deleteRecursively()
        jreRoot.mkdirs()

        onStatus("Đang giải nén OpenJDK 17 ARM64...")
        onProgress(62)
        var totalFiles = 0
        FileInputStream(archiveFile).use { fis ->
            totalFiles = extractTarXz(fis, jreRoot) { n ->
                if (n % 20 == 0) {
                    val pct = 62 + minOf(32, (n * 32) / 300)
                    onProgress(pct)
                    onStatus("Đang giải nén OpenJDK 17 ($n tệp)...")
                }
            }
        }

        onProgress(96)
        fixPermissions(jreRoot)
        val info = findJreInfo(jreRoot)
            ?: throw IllegalStateException("Giải nén Java 17 ($totalFiles tệp) nhưng không thấy libjvm.so!")
        archiveFile.delete()
        HinaLogger.log("JRE17", "Cài xong OpenJDK 17 ARM64 ($totalFiles tệp)! Home: ${info.jreHome}")
        onProgress(100)
        return info
    }

    private fun buildJre17Urls(): List<String> {
        val urls = LinkedHashSet<String>()
        urls.add(PRIMARY_JRE17_URL)
        try {
            val conn = URL("https://api.github.com/repos/PojavLauncherTeam/android-openjdk-build-multiarch/releases?per_page=15")
                .openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "HinaLauncher/3.0")
            conn.connectTimeout = 10000
            conn.readTimeout = 12000
            if (conn.responseCode in 200..299) {
                val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                for (i in 0 until arr.length()) {
                    val rel = arr.getJSONObject(i)
                    val title = rel.optString("name", "").lowercase(Locale.US)
                    if (title.contains("ios")) continue
                    val assets = rel.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val a = assets.getJSONObject(j)
                        val name = a.optString("name", "").lowercase(Locale.US)
                        if (name.contains("jre17") && (name.contains("arm64") || name.contains("aarch64")) &&
                            name.endsWith(".tar.xz") && !name.contains("ios")
                        ) {
                            a.optString("browser_download_url", "").takeIf { it.isNotBlank() }?.let { urls.add(it) }
                        }
                    }
                }
            }
            conn.disconnect()
        } catch (_: Exception) {}
        return urls.toList()
    }

    private fun downloadJreArchive(
        urls: List<String>,
        dest: File,
        onProg: (pct: Int, doneMb: Double, totalMb: Double) -> Unit
    ) {
        var lastErr: Exception? = null
        for (urlStr in urls) {
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "HinaLauncher/3.0")
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 20000
            conn.readTimeout = 60000
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                val total = conn.contentLengthLong
                var done = 0L
                var lastPct = -1
                val buf = ByteArray(32768)
                conn.inputStream.use { inp ->
                    FileOutputStream(tmp).use { out ->
                        while (true) {
                            val n = inp.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                            done += n
                            val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 50
                            if (pct != lastPct) {
                                lastPct = pct
                                onProg(pct, done / 1048576.0, if (total > 0L) total / 1048576.0 else 0.0)
                            }
                        }
                    }
                }
                if (done < 10_000_000L) throw IOException("Gói Java 17 tải về không đầy đủ ($done bytes)")
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                return
            } catch (e: Exception) {
                lastErr = e
                if (tmp.exists()) tmp.delete()
            } finally {
                conn.disconnect()
            }
        }
        throw lastErr ?: IOException("Không tải được OpenJDK 17 ARM64!")
    }

    private fun extractTarXz(stream: InputStream, destDir: File, onItem: (Int) -> Unit): Int {
        val destCanon = destDir.canonicalPath
        val buf = ByteArray(16384)
        val pendingLinks = mutableListOf<Pair<File, File>>()
        var count = 0

        TarArchiveInputStream(XZInputStream(BufferedInputStream(stream, 65536))).use { tar ->
            var entry = tar.nextEntry
            while (entry != null) {
                val clean = entry.name.trimStart('/').removePrefix("./")
                if (clean.isNotEmpty() && clean != ".") {
                    val out = File(destDir, clean)
                    val canon = out.canonicalPath
                    if (canon == destCanon || canon.startsWith(destCanon + File.separator)) {
                        when {
                            entry.isDirectory -> out.mkdirs()
                            entry.isSymbolicLink -> {
                                out.parentFile?.mkdirs()
                                if (out.exists()) out.delete()
                                try { Os.symlink(entry.linkName, out.absolutePath) } catch (_: Exception) {}
                                count++; onItem(count)
                            }
                            entry.isLink -> {
                                val target = File(destDir, entry.linkName.trimStart('/').removePrefix("./"))
                                pendingLinks.add(out to target)
                                count++; onItem(count)
                            }
                            else -> {
                                out.parentFile?.mkdirs()
                                FileOutputStream(out).use { fos ->
                                    while (true) {
                                        val r = tar.read(buf)
                                        if (r == -1) break
                                        fos.write(buf, 0, r)
                                    }
                                }
                                if (entry.mode > 0) {
                                    try { Os.chmod(out.absolutePath, entry.mode and 0x1FF) } catch (_: Exception) {}
                                }
                                count++; onItem(count)
                            }
                        }
                    }
                }
                entry = tar.nextEntry
            }
        }

        for ((out, target) in pendingLinks) {
            if (target.exists()) {
                out.parentFile?.mkdirs()
                if (out.exists()) out.delete()
                try { Os.link(target.absolutePath, out.absolutePath) } catch (_: Exception) {
                    try { target.copyTo(out, overwrite = true) } catch (_: Exception) {}
                }
            }
        }
        return count
    }

    private fun fixPermissions(root: File) {
        root.walkTopDown().forEach { f ->
            if (f.isFile && (f.name.endsWith(".so") || f.parentFile?.name == "bin")) {
                try { Os.chmod(f.absolutePath, 0x1ED) } catch (_: Exception) { f.setExecutable(true, false) }
            }
        }
    }
}

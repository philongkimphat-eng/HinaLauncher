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
import java.util.zip.ZipFile

internal data class JreInfo(
    val jreHome: String,
    val archDir: String,
    val jliPath: String,
    val jvmPath: String
)

internal object RuntimeManager {

    private const val JRE17_MARKER = ".jre17_modern_v2"
    private const val FALLBACK_JRE17_URL =
        "https://github.com/PojavLauncherTeam/android-openjdk-build-multiarch/releases/download/jre17-ec28559/jre17-arm64-20210825-release.tar.xz"

    private val JRE_REPOS = listOf(
        "MojoLauncher/android-openjdk-build-multiarch",
        "FCL-Team/Android-OpenJDK-Build",
        "ZalithLauncher/Android-OpenJDK-Build",
        "PojavLauncherTeam/android-openjdk-build-multiarch"
    )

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
            GamePrep.is26Series(versionId) -> 25
            versionId.startsWith("1.21") -> 21
            versionId.startsWith("1.20") || versionId.startsWith("1.19") ||
                versionId.startsWith("1.18") || versionId.startsWith("1.17") -> 17
            else -> 8
        }
    }

    fun jreSlotForMajor(major: Int): Int = when {
        major >= 25 -> 25
        major >= 21 -> 21
        major >= 17 -> 17
        else -> 8
    }

    fun jreDirForMajor(filesDir: File, major: Int): File =
        File(filesDir, "runtimes/jre${jreSlotForMajor(major)}")

    private fun markerNameForSlot(slot: Int): String =
        if (slot == 17) JRE17_MARKER else ".jre${slot}_ready_v1"

    fun hasJreForVersion(filesDir: File, versionId: String): Boolean {
        val slot = jreSlotForMajor(requiredJavaMajor(filesDir, versionId))
        val root = File(filesDir, "runtimes/jre$slot")
        if (slot == 8) return findJreInfo(root) != null
        return findJreInfo(root) != null && File(root, markerNameForSlot(slot)).exists()
    }

    fun ensureJreForVersion(
        assets: AssetManager,
        filesDir: File,
        versionId: String,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): JreInfo {
        val slot = jreSlotForMajor(requiredJavaMajor(filesDir, versionId))
        return when (slot) {
            8 -> ensureJre8(assets, filesDir, onStatus, onProgress)
            else -> ensureModernJre(assets, filesDir, slot, onStatus, onProgress)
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
    ): JreInfo = ensureModernJre(null, filesDir, 17, onStatus, onProgress)

    fun ensureModernJre(
        assets: AssetManager?,
        filesDir: File,
        slot: Int,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): JreInfo {
        val tag = "JRE$slot"
        val jreRoot = File(filesDir, "runtimes/jre$slot")
        val marker = File(jreRoot, markerNameForSlot(slot))
        if (marker.exists()) {
            findJreInfo(jreRoot)?.let {
                HinaLogger.log(tag, "Dùng sẵn OpenJDK $slot ARM64! Home=${it.jreHome}")
                onProgress(100)
                return it
            }
        }

        // 1. Uu tien goi tich hop san trong APK (assets/jre25/ hoac assets/jre21/) neu co
        val bundled = assets?.list("jre$slot")
            ?.filter { it.endsWith(".tar.xz", true) }
            ?.sorted()
            ?: emptyList()
        if (bundled.isNotEmpty() && assets != null) {
            if (jreRoot.exists()) jreRoot.deleteRecursively()
            jreRoot.mkdirs()
            onStatus("Đang giải nén OpenJDK $slot ARM64 tích hợp sẵn...")
            var totalFiles = 0
            for (name in bundled) {
                assets.open("jre$slot/$name").use { raw ->
                    totalFiles += extractTarXz(raw, jreRoot) { n ->
                        if (n % 25 == 0) {
                            onProgress(minOf(92, (n * 92) / 350))
                            onStatus("Đang giải nén OpenJDK $slot ($n tệp)...")
                        }
                    }
                }
            }
            return finalizeModernJre(tag, slot, jreRoot, marker, totalFiles, onProgress)
        }

        // 2. Kiem tra goi luu san trong cache hoac tai tu GitHub Releases
        val cacheDir = File(filesDir, "cache").apply { mkdirs() }
        var localArchive = findLocalCachedArchive(cacheDir, slot)

        if (localArchive == null) {
            onStatus("Đang tìm bản OpenJDK $slot ARM64 trên GitHub...")
            HinaLogger.log(tag, "Đang tra cứu OpenJDK $slot ARM64 từ các kho build Android...")
            val urls = buildModernJreUrls(slot)
            if (urls.isEmpty()) {
                throw IllegalStateException(
                    "Không tìm thấy link tải tự động OpenJDK $slot ARM64 (có thể bị giới hạn GitHub API). " +
                        "Bạn có thể chép tệp jre$slot-arm64.tar.xz vào thư mục cache hoặc đóng gói qua CI."
                )
            }
            val tmpDest = File(cacheDir, "jre${slot}-arm64-dl.pkg")
            val chosenUrl = downloadJreArchive(urls, tmpDest, slot) { pct, doneMb, totalMb ->
                val txt = if (totalMb > 0.0) {
                    String.format(Locale.US, "Đang tải Java %d: %d%% (%.1f/%.1f MB)", slot, pct, doneMb, totalMb)
                } else {
                    String.format(Locale.US, "Đang tải Java %d: %.1f MB...", slot, doneMb)
                }
                onStatus(txt)
                onProgress((pct * 60) / 100)
            }
            val finalExt = if (chosenUrl.lowercase(Locale.US).endsWith(".zip")) ".zip" else ".tar.xz"
            val namedFile = File(cacheDir, "jre${slot}-arm64-v1$finalExt")
            if (namedFile.exists()) namedFile.delete()
            if (!tmpDest.renameTo(namedFile)) {
                tmpDest.copyTo(namedFile, overwrite = true)
                tmpDest.delete()
            }
            localArchive = namedFile
            HinaLogger.log(tag, "Đã tải gói: ${chosenUrl.substringAfterLast('/')}")
        }

        if (jreRoot.exists()) jreRoot.deleteRecursively()
        jreRoot.mkdirs()

        onStatus("Đang giải nén OpenJDK $slot ARM64...")
        onProgress(62)
        val totalFiles = extractArchiveAuto(localArchive, jreRoot) { n ->
            if (n % 20 == 0) {
                val pct = 62 + minOf(32, (n * 32) / 350)
                onProgress(pct)
                onStatus("Đang giải nén OpenJDK $slot ($n tệp)...")
            }
        }

        val info = finalizeModernJre(tag, slot, jreRoot, marker, totalFiles, onProgress)
        localArchive.delete()
        return info
    }

    private fun finalizeModernJre(
        tag: String,
        slot: Int,
        jreRoot: File,
        marker: File,
        totalFiles: Int,
        onProgress: (Int) -> Unit
    ): JreInfo {
        onProgress(96)
        fixPermissions(jreRoot)
        val info = findJreInfo(jreRoot)
            ?: throw IllegalStateException("Giải nén Java $slot ($totalFiles tệp) nhưng không thấy libjvm.so!")
        marker.writeText("jre${slot}_ok")
        HinaLogger.log(tag, "Cài xong OpenJDK $slot ARM64 ($totalFiles tệp)! Home: ${info.jreHome}")
        onProgress(100)
        return info
    }

    private fun findLocalCachedArchive(cacheDir: File, slot: Int): File? {
        val files = cacheDir.listFiles() ?: return null
        return files.firstOrNull { f ->
            val n = f.name.lowercase(Locale.US)
            f.isFile && f.length() >= 10_000_000L &&
                (n.contains("jre$slot") || n.contains("jdk$slot") || n.contains("jre-$slot")) &&
                (n.endsWith(".tar.xz") || n.endsWith(".zip"))
        }
    }

    private fun buildModernJreUrls(slot: Int): List<String> {
        val preferredTar = LinkedHashSet<String>()
        val fallbackZip = LinkedHashSet<String>()

        for (repo in JRE_REPOS) {
            try {
                val conn = URL("https://api.github.com/repos/$repo/releases?per_page=30")
                    .openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "HinaLauncher/3.1")
                conn.connectTimeout = 10000
                conn.readTimeout = 15000
                if (conn.responseCode in 200..299) {
                    val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    for (i in 0 until arr.length()) {
                        val rel = arr.getJSONObject(i)
                        val title = rel.optString("name", "").lowercase(Locale.US)
                        val tag = rel.optString("tag_name", "").lowercase(Locale.US)
                        if (title.contains("ios") || tag.contains("ios")) continue
                        val assets = rel.optJSONArray("assets") ?: continue
                        for (j in 0 until assets.length()) {
                            val a = assets.getJSONObject(j)
                            val name = a.optString("name", "").lowercase(Locale.US)
                            val dl = a.optString("browser_download_url", "")
                            if (dl.isBlank()) continue

                            val matchesVer = name.contains("jre$slot") ||
                                name.contains("jdk$slot") ||
                                name.contains("jre-$slot") ||
                                name.contains("jdk-$slot") ||
                                name.contains("java$slot") ||
                                name.contains("java-$slot") ||
                                (tag.contains("$slot") && (name.contains("arm64") || name.contains("aarch64")))
                            val bad = name.contains("ios") || name.contains("mac") || name.contains("osx") ||
                                name.contains("debug") || name.contains("x86") ||
                                name.contains("arm32") || name.contains("armeabi") ||
                                name.contains("win") || name.endsWith(".sha256")
                            if (!matchesVer || bad) continue

                            val isArm64 = name.contains("arm64") || name.contains("aarch64")
                            if (isArm64 && name.endsWith(".tar.xz")) {
                                preferredTar.add(dl)
                            } else if (name.endsWith(".zip") && (isArm64 || name.contains("pojav") || name.contains("jre"))) {
                                fallbackZip.add(dl)
                            }
                        }
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                HinaLogger.log("JRE$slot", "Bỏ qua nguồn $repo: ${e.message}")
            }
        }

        val out = LinkedHashSet<String>()
        out.addAll(preferredTar)
        out.addAll(fallbackZip)
        if (slot == 17) out.add(FALLBACK_JRE17_URL)
        return out.toList()
    }

    private fun downloadJreArchive(
        urls: List<String>,
        dest: File,
        slot: Int,
        onProg: (pct: Int, doneMb: Double, totalMb: Double) -> Unit
    ): String {
        var lastErr: Exception? = null
        for (urlStr in urls) {
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "HinaLauncher/3.1")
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
                if (done < 10_000_000L) throw IOException("Gói Java $slot tải về không đầy đủ ($done bytes)")
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                return urlStr
            } catch (e: Exception) {
                lastErr = e
                if (tmp.exists()) tmp.delete()
            } finally {
                conn.disconnect()
            }
        }
        throw lastErr ?: IOException("Không tải được OpenJDK $slot ARM64!")
    }

    private fun extractArchiveAuto(archive: File, destDir: File, onItem: (Int) -> Unit): Int {
        if (!archive.name.endsWith(".zip", true)) {
            FileInputStream(archive).use { fis ->
                return extractTarXz(fis, destDir, onItem)
            }
        }

        // Ho tro goi .zip kieu Pojav/Mojo (chua universal.tar.xz + bin-arm64.tar.xz) hoac zip truc tiep
        var count = 0
        ZipFile(archive).use { zf ->
            val entries = zf.entries().toList()
            val nestedTars = entries.filter { e ->
                val base = e.name.substringAfterLast('/').lowercase(Locale.US)
                !e.isDirectory && base.endsWith(".tar.xz") && (
                    base == "universal.tar.xz" ||
                        base.contains("arm64") ||
                        base.contains("aarch64")
                    )
            }
            if (nestedTars.isNotEmpty()) {
                for (te in nestedTars) {
                    zf.getInputStream(te).use { raw ->
                        count += extractTarXz(raw, destDir) { c -> onItem(count + c) }
                    }
                }
                return count
            }

            val destCanon = destDir.canonicalPath
            val buf = ByteArray(16384)
            for (e in entries) {
                val clean = e.name.trimStart('/').removePrefix("./")
                if (clean.isEmpty() || clean == ".") continue
                val out = File(destDir, clean)
                val canon = out.canonicalPath
                if (canon != destCanon && !canon.startsWith(destCanon + File.separator)) continue
                if (e.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    zf.getInputStream(e).use { inp ->
                        FileOutputStream(out).use { fos ->
                            while (true) {
                                val r = inp.read(buf)
                                if (r == -1) break
                                fos.write(buf, 0, r)
                            }
                        }
                    }
                    count++
                    onItem(count)
                }
            }
        }
        return count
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
    }
}

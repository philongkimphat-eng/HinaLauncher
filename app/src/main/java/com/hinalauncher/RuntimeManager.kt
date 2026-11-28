package com.hinalauncher

import android.system.Os
import org.json.JSONArray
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
    private const val RELEASES_API =
        "https://api.github.com/repos/PojavLauncherTeam/android-openjdk-build-multiarch/releases?per_page=100"
    private const val FALLBACK_BASE =
        "https://raw.githubusercontent.com/PojavLauncherTeam/PojavLauncher/v3_openjdk/app_pojavlauncher/src/main/assets/components/jre"

    fun findJreInfo(jreRoot: File): JreInfo? {
        if (!jreRoot.exists()) return null
        val jli = jreRoot.walkTopDown().firstOrNull { it.isFile && it.name == "libjli.so" } ?: return null
        val jvm = jreRoot.walkTopDown().firstOrNull { it.isFile && it.name == "libjvm.so" } ?: return null
        val archDir = jvm.parentFile?.parentFile ?: return null
        val jreHome = when {
            archDir.name == "lib" -> archDir.parentFile ?: jreRoot
            archDir.parentFile?.name == "lib" -> archDir.parentFile?.parentFile ?: jreRoot
            else -> jreRoot
        }
        return JreInfo(jreHome.absolutePath, archDir.absolutePath, jli.absolutePath, jvm.absolutePath)
    }

    fun ensureJre8(
        filesDir: File,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): JreInfo {
        val jreRoot = File(filesDir, "runtimes/jre8")
        findJreInfo(jreRoot)?.let {
            HinaLogger.log("JRE", "Đã có sẵn OpenJDK 8 ARM64 tại ${it.jreHome}")
            return it
        }

        if (jreRoot.exists() && extractNestedArchives(jreRoot, onStatus) > 0) {
            onProgress(95)
            fixPermissions(jreRoot)
            findJreInfo(jreRoot)?.let {
                HinaLogger.log("JRE", "Đã bung xong gói con OpenJDK 8! Home: ${it.jreHome}")
                onProgress(100)
                return it
            }
        }

        if (jreRoot.exists()) jreRoot.deleteRecursively()
        jreRoot.mkdirs()

        onStatus("Đang tìm gói OpenJDK 8 ARM64 cho Android...")
        HinaLogger.log("JRE", "Đang tìm bản OpenJDK 8 ARM64 mới nhất từ GitHub...")
        val releaseUrl = findArm64Jre8AssetUrl()

        if (releaseUrl != null) {
            val archive = File(filesDir, "runtimes/jre8-arm64.tar.xz")
            HinaLogger.log("JRE", "Tải gói: ${releaseUrl.substringAfterLast('/')}")
            download(releaseUrl, archive) { pct, done, total ->
                val d = String.format(Locale.US, "%.1f", done / 1048576.0)
                val t = String.format(Locale.US, "%.1f", total / 1048576.0)
                onStatus("Đang tải OpenJDK 8: $pct% ($d / $t MB)")
                onProgress((pct * 0.65f).toInt())
            }
            onStatus("Đang giải nén lớp ngoài .tar.xz...")
            val count = extractTarXz(archive, jreRoot)
            HinaLogger.log("JRE", "Đã giải nén $count mục từ gói chính.")
            archive.delete()
            onProgress(80)
            extractNestedArchives(jreRoot, onStatus)
        } else {
            HinaLogger.log("JRE", "Dùng nguồn dự phòng PojavLauncher (universal + bin-arm64)...")
            for ((idx, name) in listOf("universal.tar.xz", "bin-arm64.tar.xz").withIndex()) {
                val archive = File(filesDir, "runtimes/$name")
                download("$FALLBACK_BASE/$name", archive) { pct, done, total ->
                    val d = String.format(Locale.US, "%.1f", done / 1048576.0)
                    val t = String.format(Locale.US, "%.1f", total / 1048576.0)
                    onStatus("Tải JRE ($name): $pct% ($d / $t MB)")
                    onProgress((idx * 35) + (pct * 0.35f).toInt())
                }
                onStatus("Đang giải nén $name...")
                extractTarXz(archive, jreRoot)
                archive.delete()
            }
        }

        onProgress(95)
        fixPermissions(jreRoot)
        val info = findJreInfo(jreRoot)
        if (info == null) {
            val sample = jreRoot.walkTopDown().filter { it.isFile }.take(15)
                .joinToString(", ") { it.relativeTo(jreRoot).path }
            HinaLogger.log("JRE-DBG", "Tệp hiện có trong jre8: ${sample.ifEmpty { "(trống)" }}")
            throw IllegalStateException("Vẫn không thấy libjvm.so/libjli.so sau khi giải nén 2 lớp")
        }
        HinaLogger.log("JRE", "Cài xong OpenJDK 8 ARM64! Home: ${info.jreHome}")
        onProgress(100)
        return info
    }

    private fun extractNestedArchives(jreRoot: File, onStatus: (String) -> Unit): Int {
        var count = 0
        while (true) {
            val nested = jreRoot.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".tar.xz") }
                .toList()
            if (nested.isEmpty()) break
            for (f in nested) {
                count++
                val mb = String.format(Locale.US, "%.1f", f.length() / 1048576.0)
                onStatus("Đang giải nén gói con ${f.name} ($mb MB)...")
                HinaLogger.log("JRE", "Phát hiện gói con: ${f.name} ($mb MB) -> đang bung...")
                val items = extractTarXz(f, jreRoot)
                HinaLogger.log("JRE", "Bung xong $items mục từ ${f.name}")
                f.delete()
            }
        }
        return count
    }

    private fun findArm64Jre8AssetUrl(): String? {
        return try {
            for (page in 1..3) {
                val arr = JSONArray(httpText("$RELEASES_API&page=$page"))
                if (arr.length() == 0) break
                for (i in 0 until arr.length()) {
                    val rel = arr.getJSONObject(i)
                    val tag = rel.optString("tag_name").lowercase(Locale.US)
                    val assets = rel.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val a = assets.getJSONObject(j)
                        val name = a.optString("name").lowercase(Locale.US)
                        val isJre8 = name.contains("jre8") || name.contains("jre-8") || tag.contains("jre8")
                        val isArm64 = name.contains("arm64") || name.contains("aarch64")
                        if (isJre8 && isArm64 && name.endsWith(".tar.xz") && !name.contains("debug")) {
                            return a.getString("browser_download_url")
                        }
                    }
                }
            }
            null
        } catch (e: Exception) {
            HinaLogger.log("JRE", "Không gọi được GitHub API (${e.message}), chuyển nguồn dự phòng.")
            null
        }
    }

    private fun httpText(urlStr: String): String {
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "HinaLauncher")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 15000; c.readTimeout = 20000
        return try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
    }

    private fun download(urlStr: String, dest: File, onProgress: (Int, Long, Long) -> Unit) {
        dest.parentFile?.mkdirs()
        val c = URL(urlStr).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "HinaLauncher")
        c.instanceFollowRedirects = true
        c.connectTimeout = 20000; c.readTimeout = 60000
        try {
            val total = c.contentLengthLong
            var done = 0L; var last = 0L; val buf = ByteArray(16384)
            c.inputStream.use { inp ->
                FileOutputStream(dest).use { out ->
                    while (true) {
                        val n = inp.read(buf); if (n == -1) break
                        out.write(buf, 0, n); done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 180 || done == total) {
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

    private fun extractTarXz(archive: File, destDir: File): Int {
        val destCanon = destDir.canonicalPath
        val header = ByteArray(512)
        val buf = ByteArray(16384)
        var longName: String? = null
        var longLink: String? = null
        var extracted = 0

        XZInputStream(BufferedInputStream(FileInputStream(archive), 65536)).use { inp ->
            while (readFully(inp, header, 512)) {
                if (header.all { it == 0.toByte() }) break
                val rawName = readStr(header, 0, 100)
                val isUstar = readStr(header, 257, 6) == "ustar"
                val prefix = if (isUstar) readStr(header, 345, 155) else ""
                val mode = readOctal(header, 100, 8).toInt()
                val size = readOctal(header, 124, 12)
                val type = header[156].toInt().toChar()
                val rawLink = readStr(header, 157, 100)
                val pad = ((512 - (size % 512)) % 512)

                if (type == 'L' || type == 'K') {
                    val data = ByteArray(size.toInt())
                    readFully(inp, data, data.size); skipFully(inp, pad)
                    val s = String(data, Charsets.UTF_8).trimEnd('\u0000')
                    if (type == 'L') longName = s else longLink = s
                    continue
                }
                if (type == 'x' || type == 'g') {
                    val data = ByteArray(size.toInt())
                    readFully(inp, data, data.size); skipFully(inp, pad)
                    if (type == 'x') {
                        for (line in String(data, Charsets.UTF_8).lines()) {
                            val kv = line.substringAfter(' ', "")
                            if (kv.startsWith("path=")) longName = kv.removePrefix("path=")
                            else if (kv.startsWith("linkpath=")) longLink = kv.removePrefix("linkpath=")
                        }
                    }
                    continue
                }

                val fullName = longName ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
                val link = longLink ?: rawLink
                longName = null; longLink = null

                val cleanName = fullName.trimStart('/').removePrefix("./")
                if (cleanName.isEmpty() || cleanName == ".") {
                    skipFully(inp, size + pad); continue
                }

                val out = File(destDir, cleanName)
                val canon = out.canonicalPath
                if (canon != destCanon && !canon.startsWith(destCanon + File.separator)) {
                    skipFully(inp, size + pad); continue
                }

                when (type) {
                    '5' -> out.mkdirs()
                    '2' -> {
                        out.parentFile?.mkdirs()
                        if (out.exists()) out.delete()
                        try { Os.symlink(link, out.absolutePath) } catch (_: Exception) {}
                        extracted++
                    }
                    '0', '\u0000', '7' -> {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { fos ->
                            var rem = size
                            while (rem > 0) {
                                val r = inp.read(buf, 0, minOf(rem, buf.size.toLong()).toInt())
                                if (r <= 0) break
                                fos.write(buf, 0, r); rem -= r
                            }
                        }
                        if (mode > 0) try { Os.chmod(out.absolutePath, mode and 0x1FF) } catch (_: Exception) {}
                        extracted++
                    }
                    else -> skipFully(inp, size)
                }
                skipFully(inp, pad)
            }
        }
        return extracted
    }

    private fun fixPermissions(root: File) {
        root.walkTopDown().forEach { f ->
            if (f.isFile && (f.name.endsWith(".so") || f.parentFile?.name == "bin")) {
                try { Os.chmod(f.absolutePath, 0x1ED) } catch (_: Exception) { f.setExecutable(true, false) }
            }
        }
    }

    private fun readStr(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && b[end] != 0.toByte()) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    private fun readOctal(b: ByteArray, off: Int, len: Int): Long {
        val s = readStr(b, off, len).trim()
        return if (s.isEmpty()) 0L else s.toLongOrNull(8) ?: 0L
    }

    private fun readFully(inp: InputStream, buf: ByteArray, len: Int): Boolean {
        var off = 0
        while (off < len) {
            val n = inp.read(buf, off, len - off)
            if (n <= 0) return false
            off += n
        }
        return true
    }

    private fun skipFully(inp: InputStream, count: Long) {
        var rem = count
        val trash = ByteArray(4096)
        while (rem > 0) {
            val n = inp.read(trash, 0, minOf(rem, trash.size.toLong()).toInt())
            if (n <= 0) break
            rem -= n
        }
    }
}

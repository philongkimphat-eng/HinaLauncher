package com.hinalauncher

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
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
        filesDir: File,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): JreInfo {
        val jreRoot = File(filesDir, "runtimes/jre8")
        findJreInfo(jreRoot)?.let {
            HinaLogger.log("JRE", "Dùng sẵn OpenJDK 8 ARM64! jvm=${File(it.jvmPath).name}, jli=${it.jliPath.isNotEmpty()}")
            return it
        }

        if (jreRoot.exists()) {
            logTreeDebug(jreRoot, "Thư mục jre8 cũ")
            jreRoot.deleteRecursively()
        }
        jreRoot.mkdirs()

        onStatus("Đang tìm gói OpenJDK 8 ARM64 trên GitHub...")
        val urls = findArm64Jre8Urls()
        if (urls.isEmpty()) throw IllegalStateException("Không tìm thấy gói OpenJDK 8 ARM64 trên GitHub")
        HinaLogger.log("JRE", "Tìm thấy ${urls.size} gói ứng viên: ${urls.take(3).joinToString { it.substringAfterLast('/') }}")

        for ((idx, url) in urls.take(3).withIndex()) {
            if (idx > 0) { jreRoot.deleteRecursively(); jreRoot.mkdirs() }
            val name = url.substringAfterLast('/')
            val archive = File(filesDir, "runtimes/$name")
            HinaLogger.log("JRE", "Tải gói: $name")
            download(url, archive) { pct, done, total ->
                val d = String.format(Locale.US, "%.1f", done / 1048576.0)
                val t = String.format(Locale.US, "%.1f", total / 1048576.0)
                onStatus("Đang tải OpenJDK 8: $pct% ($d / $t MB)")
                onProgress((pct * 0.7f).toInt())
            }

            onStatus("Đang giải nén $name bằng bộ chuẩn...")
            val count = extractTarXz(archive, jreRoot)
            HinaLogger.log("JRE", "Giải nén xong $count mục từ $name")
            archive.delete()
            extractNested(jreRoot, onStatus)
            onProgress(95)
            fixPermissions(jreRoot)

            val info = findJreInfo(jreRoot)
            if (info != null) {
                HinaLogger.log("JRE", "Cài xong OpenJDK 8! jvm=${info.jvmPath}")
                onProgress(100)
                return info
            }
            logTreeDebug(jreRoot, "Gói $name thiếu libjvm.so")
        }

        throw IllegalStateException("Không tìm thấy libjvm.so trong các gói OpenJDK 8 ARM64 đã thử")
    }

    private fun logTreeDebug(root: File, label: String) {
        val topDirs = root.listFiles()?.map { it.name }?.sorted()?.joinToString(", ") ?: "(trống)"
        val soList = root.walkTopDown()
            .filter { !it.isDirectory && it.name.endsWith(".so") }
            .map { it.relativeTo(root).path }
            .take(10)
            .joinToString(", ")
        HinaLogger.log("JRE-DBG", "$label | Thư mục gốc: [$topDirs] | Tệp .so: [${soList.ifEmpty { "không có" }}]")
    }

    private fun extractNested(jreRoot: File, onStatus: (String) -> Unit) {
        while (true) {
            val nested = jreRoot.walkTopDown().filter { it.isFile && it.name.endsWith(".tar.xz") }.toList()
            if (nested.isEmpty()) break
            for (f in nested) {
                onStatus("Đang bung gói con ${f.name}...")
                val n = extractTarXz(f, jreRoot)
                HinaLogger.log("JRE", "Bung xong $n mục từ ${f.name}")
                f.delete()
            }
        }
    }

    private fun findArm64Jre8Urls(): List<String> {
        val jreList = mutableListOf<String>()
        val jdkList = mutableListOf<String>()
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
                    val isArm64 = name.contains("arm64") || name.contains("aarch64")
                    if (!isArm64 || !name.endsWith(".tar.xz") || name.contains("debug")) continue
                    val url = a.getString("browser_download_url")
                    if (name.contains("jre8") || name.contains("jre-8") || tag.contains("jre8")) {
                        jreList.add(url)
                    } else if (name.contains("jdk8") || name.contains("jdk-8")) {
                        jdkList.add(url)
                    }
                }
            }
        }
        return jreList + jdkList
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
        val buf = ByteArray(16384)
        val pendingLinks = mutableListOf<Pair<File, File>>()
        var count = 0

        TarArchiveInputStream(XZInputStream(BufferedInputStream(FileInputStream(archive), 65536))).use { tar ->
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
                                count++
                            }
                            entry.isLink -> {
                                val target = File(destDir, entry.linkName.trimStart('/').removePrefix("./"))
                                pendingLinks.add(out to target)
                                count++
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
                                count++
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

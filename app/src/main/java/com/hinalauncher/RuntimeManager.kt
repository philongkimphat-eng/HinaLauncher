package com.hinalauncher

import android.content.res.AssetManager
import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.*

internal data class JreInfo(
    val jreHome: String,
    val archDir: String,
    val jliPath: String,
    val jvmPath: String
)

internal object RuntimeManager {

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

package com.hinalauncher

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal object ModpackImporter {

    data class ImportResult(
        val packName: String,
        val mcVersion: String?,
        val installedMods: Int,
        val extractedFiles: Int,
        val failedCount: Int,
        val note: String? = null
    )

    private data class MrFileTask(
        val relPath: String,
        val urls: List<String>,
        val expectedSize: Long
    )

    private val ALLOWED_PACK_DIRS = setOf(
        "mods", "config", "scripts", "resources", "resourcepacks",
        "structures", "defaultconfigs", "patchouli_books", "schematics",
        "flan", "modularmachinery", "journeymap", "shaderpacks", "customskinloader"
    )

    fun importModpack(
        context: Context,
        filesDir: File,
        uri: Uri,
        clearOldMods: Boolean,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): ImportResult {
        val displayName = queryFileName(context, uri) ?: "modpack.zip"
        val cacheDir = File(filesDir, "cache").apply { mkdirs() }
        val tmpZip = File(cacheDir, "modpack_import.tmp")
        val gameDir = File(filesDir, "minecraft").apply { mkdirs() }
        val modsDir = File(gameDir, "mods").apply { mkdirs() }

        HinaLogger.log("MODPACK", "===== Bắt đầu nhập: $displayName =====")
        onStatus("Đang đọc gói $displayName...")
        onProgress(3)

        context.contentResolver.openInputStream(uri)?.use { inp ->
            FileOutputStream(tmpZip).use { out -> inp.copyTo(out) }
        } ?: throw IOException("Không đọc được tệp modpack từ bộ nhớ máy.")

        if (clearOldMods) {
            onStatus("Đang dọn thư mục mods cũ (giữ nguyên thế giới)...")
            clearModsFolder(modsDir)
        }

        val zip = ZipFile(tmpZip)
        try {
            val allEntries = mutableListOf<ZipEntry>()
            val en = zip.entries()
            while (en.hasMoreElements()) {
                allEntries.add(en.nextElement())
            }

            val mrEntry = allEntries.firstOrNull {
                !it.isDirectory && it.name.replace('\\', '/').equals("modrinth.index.json", ignoreCase = true)
            }
            if (mrEntry != null) {
                val res = importModrinthPack(zip, mrEntry, allEntries, gameDir, displayName, onStatus, onProgress)
                ForgeInstaller.ensureSplashDisabled(gameDir)
                return res
            }

            val directPrefix = detectDirectModsPrefix(allEntries)
            if (directPrefix != null) {
                val res = importDirectZipPack(zip, allEntries, directPrefix, gameDir, displayName, onStatus, onProgress)
                ForgeInstaller.ensureSplashDisabled(gameDir)
                return res
            }

            val cfManifest = allEntries.firstOrNull {
                !it.isDirectory && it.name.replace('\\', '/').endsWith("manifest.json", ignoreCase = true) &&
                    it.name.replace('\\', '/').count { ch -> ch == '/' } <= 1
            }
            if (cfManifest != null) {
                val res = importCurseForgeManifestPack(zip, cfManifest, allEntries, gameDir, displayName, onStatus, onProgress)
                ForgeInstaller.ensureSplashDisabled(gameDir)
                return res
            }

            throw IllegalArgumentException(
                "Tệp này không phải Modpack hợp lệ (không thấy modrinth.index.json, manifest.json hay thư mục mods/)."
            )
        } finally {
            try { zip.close() } catch (_: Exception) {}
            if (tmpZip.exists()) tmpZip.delete()
        }
    }

    private fun importModrinthPack(
        zip: ZipFile,
        indexEntry: ZipEntry,
        allEntries: List<ZipEntry>,
        gameDir: File,
        fallbackName: String,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): ImportResult {
        val raw = zip.getInputStream(indexEntry).bufferedReader().use { it.readText() }
        val root = JSONObject(raw)
        val packName = root.optString("name", fallbackName.substringBeforeLast('.'))
        val mcVer = root.optJSONObject("dependencies")?.optString("minecraft", "")?.ifBlank { null }
        val filesArr = root.optJSONArray("files") ?: JSONArray()

        val tasks = mutableListOf<MrFileTask>()
        for (i in 0 until filesArr.length()) {
            val obj = filesArr.getJSONObject(i)
            val env = obj.optJSONObject("env")
            if (env != null && env.optString("client", "required").equals("unsupported", ignoreCase = true)) {
                continue
            }
            val relPath = obj.optString("path", "").replace('\\', '/').trimStart('/')
            if (relPath.isEmpty()) continue
            val dlArr = obj.optJSONArray("downloads") ?: continue
            val urls = mutableListOf<String>()
            for (u in 0 until dlArr.length()) {
                val url = dlArr.optString(u, "").trim()
                if (url.isNotEmpty()) urls.add(url)
            }
            if (urls.isEmpty()) continue
            val size = obj.optLong("fileSize", -1L)
            tasks.add(MrFileTask(relPath, urls, size))
        }

        HinaLogger.log("MODPACK", "Modrinth: '$packName' (MC ${mcVer ?: "?"}) • ${tasks.size} tệp cần tải.")
        val done = AtomicInteger(0)
        val modsOk = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val lastUiMs = AtomicLong(0L)
        val total = tasks.size.coerceAtLeast(1)

        if (tasks.isNotEmpty()) {
            onStatus("Đang tải ${tasks.size} tệp từ Modrinth (6 luồng)...")
            val pool = Executors.newFixedThreadPool(6)
            for (task in tasks) {
                pool.execute {
                    val dest = safeChild(gameDir, task.relPath)
                    if (dest == null) {
                        failed.incrementAndGet()
                        return@execute
                    }
                    try {
                        dest.parentFile?.mkdirs()
                        val alreadyOk = dest.exists() && dest.length() > 0L &&
                            (task.expectedSize <= 0L || dest.length() == task.expectedSize)
                        if (!alreadyOk) {
                            downloadFirstOk(task.urls, dest, task.expectedSize)
                        }
                        if (task.relPath.startsWith("mods/", true) && task.relPath.endsWith(".jar", true)) {
                            modsOk.incrementAndGet()
                        }
                        val c = done.incrementAndGet()
                        val now = System.currentTimeMillis()
                        val prev = lastUiMs.get()
                        if (c == tasks.size || (now - prev >= 150L && lastUiMs.compareAndSet(prev, now))) {
                            onStatus("Tải Modrinth [$c/${tasks.size}]:${dest.name}")
                            onProgress(8 + (c * 68) / total)
                        }
                    } catch (e: Exception) {
                        failed.incrementAndGet()
                        HinaLogger.log("MODPACK", "Lỗi tải ${task.relPath}:${e.message}")
                    }
                }
            }
            pool.shutdown()
            pool.awaitTermination(30, TimeUnit.MINUTES)
        }

        onStatus("Đang giải nén cấu hình (overrides)...")
        onProgress(80)
        var extracted = 0
        var overrideMods = 0
        val overrideEntries = allEntries.filter { e ->
            if (e.isDirectory) return@filter false
            val n = e.name.replace('\\', '/')
            n.startsWith("overrides/") || n.startsWith("client-overrides/")
        }
        val totalOv = overrideEntries.size.coerceAtLeast(1)
        for ((idx, entry) in overrideEntries.withIndex()) {
            val norm = entry.name.replace('\\', '/')
            val rel = if (norm.startsWith("client-overrides/")) {
                norm.removePrefix("client-overrides/")
            } else {
                norm.removePrefix("overrides/")
            }
            if (rel.equals("options.txt", true) && File(gameDir, "options.txt").exists()) continue
            val dest = safeChild(gameDir, rel) ?: continue
            extractEntry(zip, entry, dest)
            extracted++
            if (rel.startsWith("mods/", true) && rel.endsWith(".jar", true)) overrideMods++
            if (idx % 20 == 0 || idx == overrideEntries.lastIndex) {
                onProgress(80 + ((idx + 1) * 18) / totalOv)
            }
        }

        onProgress(100)
        val totalMods = modsOk.get() + overrideMods
        HinaLogger.log("MODPACK", "Xong Modrinth '$packName': $totalMods mod,$extracted cấu hình, lỗi ${failed.get()}.")
        return ImportResult(packName, mcVer, totalMods, extracted, failed.get())
    }

    private fun importDirectZipPack(
        zip: ZipFile,
        allEntries: List<ZipEntry>,
        prefix: String,
        gameDir: File,
        fallbackName: String,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): ImportResult {
        val packName = fallbackName.substringBeforeLast('.')
        val candidates = allEntries.filter { entry ->
            if (entry.isDirectory) return@filter false
            val norm = entry.name.replace('\\', '/')
            if (!norm.startsWith(prefix)) return@filter false
            val rel = norm.removePrefix(prefix)
            val topDir = rel.substringBefore('/', "").lowercase(Locale.US)
            topDir in ALLOWED_PACK_DIRS
        }

        HinaLogger.log("MODPACK", "Gói ZIP trực tiếp '$packName' (prefix='$prefix') •${candidates.size} tệp.")
        onStatus("Đang giải nén ${candidates.size} tệp mod & cấu hình...")
        var extracted = 0
        var modsCount = 0
        val total = candidates.size.coerceAtLeast(1)

        for ((idx, entry) in candidates.withIndex()) {
            val rel = entry.name.replace('\\', '/').removePrefix(prefix)
            val dest = safeChild(gameDir, rel) ?: continue
            extractEntry(zip, entry, dest)
            extracted++
            if (rel.startsWith("mods/", true) && rel.endsWith(".jar", true)) modsCount++
            if (idx % 12 == 0 || idx == candidates.lastIndex) {
                onStatus("Giải nén [${idx + 1}/${candidates.size}]:${dest.name}")
                onProgress(10 + ((idx + 1) * 88) / total)
            }
        }

        onProgress(100)
        HinaLogger.log("MODPACK", "Xong ZIP '$packName': $modsCount mod,$extracted tệp đã giải nén.")
        return ImportResult(packName, null, modsCount, extracted, 0)
    }

    private fun importCurseForgeManifestPack(
        zip: ZipFile,
        manifestEntry: ZipEntry,
        allEntries: List<ZipEntry>,
        gameDir: File,
        fallbackName: String,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): ImportResult {
        val normManifest = manifestEntry.name.replace('\\', '/')
        val prefix = if (normManifest.contains('/')) normManifest.substringBeforeLast('/') + "/" else ""
        val raw = zip.getInputStream(manifestEntry).bufferedReader().use { it.readText() }
        val root = JSONObject(raw)
        val packName = root.optString("name", fallbackName.substringBeforeLast('.'))
        val mcVer = root.optJSONObject("minecraft")?.optString("version", "")?.ifBlank { null }
        val overridesDir = root.optString("overrides", "overrides").trim('/').ifBlank { "overrides" }
        val overridesPrefix = "$prefix$overridesDir/"

        onStatus("Đang giải nén cấu hình CurseForge ($overridesDir)...")
        onProgress(10)
        var extracted = 0
        var overrideMods = 0
        val ovEntries = allEntries.filter { !it.isDirectory && it.name.replace('\\', '/').startsWith(overridesPrefix) }
        for (entry in ovEntries) {
            val rel = entry.name.replace('\\', '/').removePrefix(overridesPrefix)
            if (rel.equals("options.txt", true) && File(gameDir, "options.txt").exists()) continue
            val dest = safeChild(gameDir, rel) ?: continue
            extractEntry(zip, entry, dest)
            extracted++
            if (rel.startsWith("mods/", true) && rel.endsWith(".jar", true)) overrideMods++
        }

        val filesArr = root.optJSONArray("files") ?: JSONArray()
        val cfList = mutableListOf<Pair<Long, Long>>()
        for (i in 0 until filesArr.length()) {
            val f = filesArr.getJSONObject(i)
            val pid = f.optLong("projectID", -1L)
            val fid = f.optLong("fileID", -1L)
            if (pid > 0L && fid > 0L) cfList.add(pid to fid)
        }

        val modsDir = File(gameDir, "mods").apply { mkdirs() }
        val done = AtomicInteger(0)
        val modsOk = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val lastUiMs = AtomicLong(0L)
        val total = cfList.size.coerceAtLeast(1)

        HinaLogger.log("MODPACK", "CurseForge manifest '$packName' (MC ${mcVer ?: "?"}) • ${cfList.size} mod.")
        if (cfList.isNotEmpty()) {
            onStatus("Đang dò tải ${cfList.size} mod CurseForge...")
            val pool = Executors.newFixedThreadPool(4)
            for ((pid, fid) in cfList) {
                pool.execute {
                    try {
                        val fileName = resolveCfFileName(pid, fid)
                            ?: throw IOException("Không tra được tên file $pid/$fid")
                        val p1 = fid / 1000L
                        val p2 = fid % 1000L
                        val encoded = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
                        val urls = listOf(
                            "https://mediafilez.forgecdn.net/files/$p1/$p2/$encoded",
                            "https://edge.forgecdn.net/files/$p1/$p2/$encoded"
                        )
                        val targetDir = if (fileName.endsWith(".zip", true)) {
                            File(gameDir, "resourcepacks").apply { mkdirs() }
                        } else {
                            modsDir
                        }
                        val dest = File(targetDir, fileName)
                        if (!dest.exists() || dest.length() == 0L) {
                            downloadFirstOk(urls, dest, -1L)
                        }
                        if (fileName.endsWith(".jar", true)) modsOk.incrementAndGet()
                    } catch (e: Exception) {
                        failed.incrementAndGet()
                        HinaLogger.log("MODPACK", "Bỏ qua CurseForge $pid/$fid:${e.message}")
                    } finally {
                        val c = done.incrementAndGet()
                        val now = System.currentTimeMillis()
                        val prev = lastUiMs.get()
                        if (c == cfList.size || (now - prev >= 180L && lastUiMs.compareAndSet(prev, now))) {
                            onStatus("Tải CurseForge [$c/${cfList.size}] (xong ${modsOk.get()}, thiếu ${failed.get()})")
                            onProgress(20 + (c * 78) / total)
                        }
                    }
                }
            }
            pool.shutdown()
            pool.awaitTermination(30, TimeUnit.MINUTES)
        }

        onProgress(100)
        val failedNum = failed.get()
        val note = if (failedNum > 0) {
            "CurseForge chặn tải tự động $failedNum mod trong gói này. Mẹo: trên trang CurseForge hãy vào tab Files -> Additional Files tải bản 'Server Pack (.zip)' (hoặc dùng gói .mrpack trên Modrinth) để nạp đủ 100% không thiếu mod."
        } else {
            null
        }
        return ImportResult(packName, mcVer, modsOk.get() + overrideMods, extracted, failedNum, note)
    }

    private fun resolveCfFileName(projectId: Long, fileId: Long): String? {
        val conn = URL("https://api.cfwidget.com/$projectId").openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "HinaLauncher")
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 10000
        conn.readTimeout = 12000
        try {
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            val files = json.optJSONArray("files") ?: return null
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                if (f.optLong("id", -1L) == fileId) {
                    val name = f.optString("name", "").trim()
                    if (name.isNotEmpty()) return name
                }
            }
            return null
        } catch (_: Exception) {
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun detectDirectModsPrefix(entries: List<ZipEntry>): String? {
        var bestPrefix: String? = null
        for (e in entries) {
            if (e.isDirectory) continue
            val norm = e.name.replace('\\', '/')
            if (!norm.endsWith(".jar", true)) continue
            val lower = norm.lowercase(Locale.US)
            val idx = if (lower.startsWith("mods/")) 0 else lower.indexOf("/mods/").let { if (it >= 0) it + 1 else -1 }
            if (idx >= 0) {
                val prefix = norm.substring(0, idx)
                if (bestPrefix == null || prefix.length < bestPrefix.length) {
                    bestPrefix = prefix
                }
            }
        }
        return bestPrefix
    }

    private fun extractEntry(zip: ZipFile, entry: ZipEntry, dest: File) {
        dest.parentFile?.mkdirs()
        zip.getInputStream(entry).use { inp ->
            FileOutputStream(dest).use { out -> inp.copyTo(out) }
        }
    }

    private fun safeChild(baseDir: File, relPath: String): File? {
        val clean = relPath.replace('\\', '/').trimStart('/')
        if (clean.isEmpty() || clean.contains("..")) return null
        val dest = File(baseDir, clean)
        val baseCanon = baseDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        val destCanon = dest.canonicalPath
        if (!destCanon.startsWith(baseCanon)) return null
        return dest
    }

    private fun clearModsFolder(modsDir: File) {
        if (!modsDir.exists()) return
        modsDir.walkBottomUp().forEach { f ->
            if (f != modsDir && f.isFile && (f.name.endsWith(".jar", true) || f.name.endsWith(".jar.disabled", true))) {
                f.delete()
            }
        }
    }

    private fun queryFileName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun downloadFirstOk(urls: List<String>, dest: File, expectedSize: Long) {
        var lastErr: Exception? = null
        for (urlStr in urls) {
            for (attempt in 1..2) {
                val tmp = File(dest.parentFile, "${dest.name}.tmp")
                val conn = URL(urlStr).openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "HinaLauncher")
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IOException("HTTP $code")
                    var written = 0L
                    val buf = ByteArray(16384)
                    conn.inputStream.use { inp ->
                        FileOutputStream(tmp).use { out ->
                            while (true) {
                                val n = inp.read(buf)
                                if (n == -1) break
                                out.write(buf, 0, n)
                                written += n
                            }
                        }
                    }
                    if (written <= 0L) throw IOException("Empty file")
                    if (expectedSize > 0L && written != expectedSize) {
                        throw IOException("Size mismatch: $written != $expectedSize")
                    }
                    if (dest.exists()) dest.delete()
                    if (!tmp.renameTo(dest)) {
                        tmp.copyTo(dest, overwrite = true)
                        tmp.delete()
                    }
                    return
                } catch (e: Exception) {
                    lastErr = e
                    if (tmp.exists()) tmp.delete()
                    if (attempt < 2) Thread.sleep(200L)
                } finally {
                    conn.disconnect()
                }
            }
        }
        throw lastErr ?: IOException("Không tải được ${dest.name}")
    }
}

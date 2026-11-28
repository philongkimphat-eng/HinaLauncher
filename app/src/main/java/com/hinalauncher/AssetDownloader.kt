package com.hinalauncher

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal object AssetDownloader {
    private const val RESOURCES_BASE = "https://resources.download.minecraft.net"

    private data class AssetEntry(val key: String, val hash: String, val size: Long)

    fun isReadyMarker(filesDir: File, versionId: String): Boolean {
        return try {
            val verJson = File(filesDir, "versions/$versionId/$versionId.json")
            if (!verJson.exists()) return false
            val root = JSONObject(verJson.readText())
            val indexId = root.optJSONObject("assetIndex")?.optString("id", "") ?: ""
            if (indexId.isEmpty()) return false
            File(filesDir, "assets/indexes/$indexId.ready").exists()
        } catch (_: Exception) {
            false
        }
    }

    fun ensureAssets(
        filesDir: File,
        versionId: String,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ) {
        val verJson = File(filesDir, "versions/$versionId/$versionId.json")
        if (!verJson.exists()) return

        val root = JSONObject(verJson.readText())
        val assetIndexObj = root.optJSONObject("assetIndex") ?: return
        val indexId = assetIndexObj.optString("id", "legacy")
        val indexUrl = assetIndexObj.optString("url", "")

        val indexesDir = File(filesDir, "assets/indexes").apply { mkdirs() }
        val objectsDir = File(filesDir, "assets/objects").apply { mkdirs() }
        val indexFile = File(indexesDir, "$indexId.json")
        val readyMarker = File(indexesDir, "$indexId.ready")

        if (!indexFile.exists() || indexFile.length() < 16L) {
            if (indexUrl.isEmpty()) return
            onStatus("Đang tải chỉ mục tài nguyên '$indexId'...")
            downloadWithRetry(indexUrl, indexFile, -1L)
        }

        val indexJson = JSONObject(indexFile.readText())
        val objects = indexJson.optJSONObject("objects") ?: return
        val isVirtual = indexJson.optBoolean("virtual", false)
        val mapToResources = indexJson.optBoolean("map_to_resources", false)

        val entries = mutableListOf<AssetEntry>()
        val uniqueHashes = LinkedHashMap<String, Long>()
        val keys = objects.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val obj = objects.getJSONObject(key)
            val hash = obj.optString("hash", "")
            val size = obj.optLong("size", 0L)
            if (hash.length >= 2) {
                entries.add(AssetEntry(key, hash, size))
                uniqueHashes.putIfAbsent(hash, size)
            }
        }

        val totalUnique = uniqueHashes.size
        if (totalUnique == 0) {
            onProgress(100)
            return
        }

        var totalBytes = 0L
        var readyBytes = 0L
        val missing = mutableListOf<Pair<String, Long>>()

        for ((hash, size) in uniqueHashes) {
            totalBytes += size
            val dest = File(objectsDir, "${hash.substring(0, 2)}/$hash")
            if (dest.exists() && (size <= 0L || dest.length() == size)) {
                readyBytes += size
            } else {
                missing.add(hash to size)
            }
        }

        if (missing.isEmpty()) {
            syncLegacyCopies(filesDir, objectsDir, entries, isVirtual, mapToResources)
            if (!readyMarker.exists()) readyMarker.writeText("ok")
            HinaLogger.log("ASSETS", "Đã đủ sẵn $totalUnique tệp âm thanh & ngôn ngữ (chỉ mục '$indexId').")
            onProgress(100)
            return
        }

        readyMarker.delete()
        val alreadyCount = totalUnique - missing.size
        HinaLogger.log("ASSETS", "Cần tải ${missing.size}/$totalUnique tệp âm thanh & ngôn ngữ (8 luồng song song)...")

        for ((hash, _) in missing) {
            File(objectsDir, hash.substring(0, 2)).mkdirs()
        }

        val doneCount = AtomicInteger(alreadyCount)
        val doneBytes = AtomicLong(readyBytes)
        val failedCount = AtomicInteger(0)
        val lastUiMs = AtomicLong(0L)
        val totalMbStr = String.format(Locale.US, "%.1f", totalBytes / 1048576.0)

        val pool = Executors.newFixedThreadPool(8)
        for ((hash, size) in missing) {
            pool.execute {
                val prefix = hash.substring(0, 2)
                val url = "$RESOURCES_BASE/$prefix/$hash"
                val dest = File(objectsDir, "$prefix/$hash")
                try {
                    downloadWithRetry(url, dest, size)
                    val curDone = doneCount.incrementAndGet()
                    val curBytes = doneBytes.addAndGet(size)
                    val now = System.currentTimeMillis()
                    val prev = lastUiMs.get()
                    if (curDone == totalUnique || (now - prev >= 150L && lastUiMs.compareAndSet(prev, now))) {
                        val doneMbStr = String.format(Locale.US, "%.1f", curBytes / 1048576.0)
                        val pct = ((curDone * 100) / totalUnique).coerceIn(0, 100)
                        onStatus("Tải âm thanh & ngôn ngữ: $curDone/$totalUnique ($doneMbStr/$totalMbStr MB)")
                        onProgress(pct)
                    }
                } catch (_: Exception) {
                    failedCount.incrementAndGet()
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(30, TimeUnit.MINUTES)

        syncLegacyCopies(filesDir, objectsDir, entries, isVirtual, mapToResources)

        val failed = failedCount.get()
        if (failed == 0) {
            readyMarker.writeText("ok")
            HinaLogger.log("ASSETS", "Hoàn tất 100%! Đã tải đủ ${missing.size} tệp âm thanh & Tiếng Việt.")
        } else {
            HinaLogger.log("ASSETS", "Tải xong ${missing.size - failed}/${missing.size} tệp (thiếu $failed tệp).")
            if (failed > 30) {
                throw IOException("Mạng gián đoạn khi tải tài nguyên (thiếu $failed tệp). Bấm lại để tải nối tiếp.")
            }
        }
        onProgress(100)
    }

    private fun syncLegacyCopies(
        filesDir: File,
        objectsDir: File,
        entries: List<AssetEntry>,
        isVirtual: Boolean,
        mapToResources: Boolean
    ) {
        if (!isVirtual && !mapToResources) return
        val targetRoot = if (mapToResources) {
            File(filesDir, "minecraft/resources")
        } else {
            File(filesDir, "assets/virtual/legacy")
        }
        for (e in entries) {
            val src = File(objectsDir, "${e.hash.substring(0, 2)}/${e.hash}")
            if (!src.exists()) continue
            val dst = File(targetRoot, e.key)
            if (!dst.exists() || dst.length() != src.length()) {
                dst.parentFile?.mkdirs()
                try { src.copyTo(dst, overwrite = true) } catch (_: Exception) {}
            }
        }
    }

    private fun downloadWithRetry(urlStr: String, dest: File, expectedSize: Long) {
        var lastErr: Exception? = null
        for (attempt in 1..3) {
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
                if (attempt < 3) Thread.sleep(250L * attempt)
            } finally {
                conn.disconnect()
            }
        }
        throw lastErr ?: IOException("Không tải được $urlStr")
    }
}

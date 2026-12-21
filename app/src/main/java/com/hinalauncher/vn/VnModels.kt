package com.hinalauncher.vn

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

enum class VnEngine(val label: String, val badge: String) {
    RENPY("Ren'Py", "REN'PY"),
    ONSCRIPTER("ONScripter / Ponscripter", "NS/ONS"),
    KIRIKIRI("Kirikiri / KAG", "XP3"),
    WEB_HTML5("HTML5 / Web VN", "WEB"),
    STANDALONE_APK("App / APK độc lập", "APP"),
    UNKNOWN("Chưa xác định", "VN")
}

enum class VnLaunchMode {
    /** Chay truc tiep ben trong VnPlayerActivity bang WebView + VnLocalServer */
    INTERNAL_WEB,

    /** Mo qua interpreter (JoiPlay, ONScripter, Kirikiroid2...) hoac APK VN doc lap */
    EXTERNAL_APP,

    /** Cong cho san de gan core C++ native (libhina_vn.so cho ONScripter) o pha sau */
    NATIVE_CORE
}

data class VnEntry(
    val id: String,
    val title: String,
    val engine: VnEngine,
    val launchMode: VnLaunchMode,
    val gameDirPath: String? = null,
    val entryRelativePath: String? = null,
    val externalPackage: String? = null,
    val coverFile: String? = null,
    val lastPlayedAt: Long = 0L
)

class VnRepository(private val context: Context) {

    val baseDir: File = File(context.filesDir, "vn").apply { mkdirs() }
    val gamesDir: File = File(baseDir, "games").apply { mkdirs() }
    val coversDir: File = File(baseDir, "covers").apply { mkdirs() }
    private val metaFile: File = File(baseDir, "vn_meta.json")

    fun newGameId(): String = UUID.randomUUID().toString().replace("-", "").take(10)

    fun gameStorageRoot(id: String): File = File(gamesDir, id)

    fun coverFileOf(entry: VnEntry): File? {
        val name = entry.coverFile ?: return null
        return File(coversDir, name).takeIf { it.exists() && it.length() > 0L }
    }

    fun loadAll(): MutableList<VnEntry> {
        val list = mutableListOf<VnEntry>()
        if (!metaFile.exists()) return list
        return try {
            val arr = JSONArray(metaFile.readText(Charsets.UTF_8))
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").takeIf { it.isNotBlank() } ?: continue
                val title = obj.optString("title", "").ifBlank { "Visual Novel" }
                val engine = runCatching {
                    VnEngine.valueOf(obj.optString("engine", VnEngine.UNKNOWN.name))
                }.getOrDefault(VnEngine.UNKNOWN)
                val mode = runCatching {
                    VnLaunchMode.valueOf(obj.optString("launchMode", VnLaunchMode.EXTERNAL_APP.name))
                }.getOrDefault(VnLaunchMode.EXTERNAL_APP)
                list.add(
                    VnEntry(
                        id = id,
                        title = title,
                        engine = engine,
                        launchMode = mode,
                        gameDirPath = obj.optNullableString("gameDirPath"),
                        entryRelativePath = obj.optNullableString("entryRelativePath"),
                        externalPackage = obj.optNullableString("externalPackage"),
                        coverFile = obj.optNullableString("coverFile"),
                        lastPlayedAt = obj.optLong("lastPlayedAt", 0L)
                    )
                )
            }
            list
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveAll(entries: List<VnEntry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("title", e.title)
                put("engine", e.engine.name)
                put("launchMode", e.launchMode.name)
                if (!e.gameDirPath.isNullOrBlank()) put("gameDirPath", e.gameDirPath)
                if (!e.entryRelativePath.isNullOrBlank()) put("entryRelativePath", e.entryRelativePath)
                if (!e.externalPackage.isNullOrBlank()) put("externalPackage", e.externalPackage)
                if (!e.coverFile.isNullOrBlank()) put("coverFile", e.coverFile)
                put("lastPlayedAt", e.lastPlayedAt)
            })
        }
        val tmp = File(baseDir, "vn_meta.json.tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(metaFile)) {
            metaFile.writeText(arr.toString(2), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun upsert(entry: VnEntry) {
        val all = loadAll()
        val idx = all.indexOfFirst { it.id == entry.id }
        if (idx >= 0) all[idx] = entry else all.add(entry)
        saveAll(all)
    }

    fun findById(id: String): VnEntry? = loadAll().firstOrNull { it.id == id }

    fun touchLastPlayed(id: String) {
        val all = loadAll()
        val idx = all.indexOfFirst { it.id == id }
        if (idx >= 0) {
            all[idx] = all[idx].copy(lastPlayedAt = System.currentTimeMillis())
            saveAll(all)
        }
    }

    fun remove(id: String, deleteFiles: Boolean = true) {
        val all = loadAll()
        val target = all.firstOrNull { it.id == id } ?: return
        all.removeAll { it.id == id }
        saveAll(all)
        if (deleteFiles) {
            gameStorageRoot(id).deleteRecursively()
            target.coverFile?.let { File(coversDir, it).delete() }
        }
    }

    /**
     * Giai nen file .zip (ho tro game HTML5 / Ren'Py Web / goi VN) an toan chong Zip Slip.
     * Tra ve thu muc goc thuc te (tu chui qua thu muc boc neu co).
     */
    fun extractZipToGame(
        zipUri: Uri,
        gameId: String,
        onEntryExtracted: ((count: Int) -> Unit)? = null
    ): Result<File> {
        val rootDir = gameStorageRoot(gameId)
        return try {
            if (rootDir.exists()) rootDir.deleteRecursively()
            rootDir.mkdirs()

            val destCanon = rootDir.canonicalFile
            val destPrefix = destCanon.path.let {
                if (it.endsWith(File.separator)) it else it + File.separator
            }

            val stream = context.contentResolver.openInputStream(zipUri)
                ?: return Result.failure(IllegalStateException("Không mở được tệp ZIP."))

            var count = 0
            val buf = ByteArray(64 * 1024)
            stream.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    while (true) {
                        val ze = zis.nextEntry ?: break
                        try {
                            val normalized = ze.name.replace('\\', '/').trimStart('/')
                            if (normalized.isBlank() || normalized.startsWith("__MACOSX/")) {
                                continue
                            }
                            val target = File(destCanon, normalized)
                            val targetCanon = target.canonicalPath
                            if (targetCanon != destCanon.path && !targetCanon.startsWith(destPrefix)) {
                                throw SecurityException("Đường dẫn không hợp lệ trong ZIP: $normalized")
                            }
                            if (ze.isDirectory) {
                                target.mkdirs()
                            } else {
                                target.parentFile?.mkdirs()
                                FileOutputStream(target).use { out ->
                                    while (true) {
                                        val r = zis.read(buf)
                                        if (r <= 0) break
                                        out.write(buf, 0, r)
                                    }
                                }
                                count++
                                if (count % 25 == 0) onEntryExtracted?.invoke(count)
                            }
                        } finally {
                            zis.closeEntry()
                        }
                    }
                }
            }
            if (count == 0) {
                rootDir.deleteRecursively()
                return Result.failure(IllegalStateException("Tệp ZIP trống hoặc không hợp lệ."))
            }
            Result.success(VnEngineDetector.findBestRootDir(rootDir))
        } catch (e: Exception) {
            rootDir.deleteRecursively()
            Result.failure(e)
        }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (isNull(key)) return null
        return optString(key, "").takeIf { it.isNotBlank() }
    }
}

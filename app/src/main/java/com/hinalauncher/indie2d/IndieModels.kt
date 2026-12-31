package com.hinalauncher.indie2d

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

enum class IndieEngine(
    val badge: String,
    val label: String,
    val rgssVersion: Int,
    val rtpFolder: String?
) {
    RGSS3("RGSS3", "RPG Maker VX Ace", 3, "RPGVXAce"),
    RGSS2("RGSS2", "RPG Maker VX", 2, "RPGVX"),
    RGSS1("RGSS1", "RPG Maker XP", 1, "Standard"),
    UNSUPPORTED("K.HỖ TRỢ", "Định dạng chưa hỗ trợ", 0, null)
}

data class IndieEntry(
    val id: String,
    val title: String,
    val engine: IndieEngine,
    val gameDirPath: String,
    val scriptsPath: String? = null,
    val coverFile: String? = null,
    val lastPlayedAt: Long = 0L
)

data class IndieDetectResult(
    val engine: IndieEngine,
    val scriptsPath: String?,
    val detectedTitle: String?,
    val supported: Boolean,
    val detail: String
)

data class IndieCoreDiagnostics(
    val presentLibs: List<String>,
    val missingLibs: List<String>,
    val hasHostClass: Boolean,
    val rtpInstalled: List<String>,
    val readyToLaunch: Boolean,
    val summary: String
)

object IndieEngineDetector {

    private fun childIgnoreCase(dir: File, name: String): File? {
        return dir.listFiles()?.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    private fun readIniInfo(iniFile: File): Pair<String?, String?> {
        fun parseWith(charset: Charset): Pair<String?, String?> {
            var title: String? = null
            var scripts: String? = null
            BufferedReader(InputStreamReader(FileInputStream(iniFile), charset)).use { br ->
                while (true) {
                    val raw = br.readLine() ?: break
                    val line = raw.replace("\uFEFF", "").trim()
                    val eq = line.indexOf('=')
                    if (eq <= 0) continue
                    val key = line.substring(0, eq).trim().lowercase(Locale.US)
                    val value = line.substring(eq + 1).trim()
                    if (key == "scripts" && value.isNotEmpty()) {
                        scripts = value.replace('\\', '/')
                    } else if (key == "title" && value.isNotEmpty()) {
                        title = value
                    }
                }
            }
            return title to scripts
        }

        val utf = runCatching { parseWith(StandardCharsets.UTF_8) }.getOrNull() ?: (null to null)
        if (utf.first != null && utf.first!!.contains('\uFFFD')) {
            val sjis = if (Charset.isSupported("MS932")) Charset.forName("MS932") else Charset.forName("Shift_JIS")
            val jp = runCatching { parseWith(sjis) }.getOrNull()
            if (jp != null && !jp.first.isNullOrBlank()) {
                return jp.first to (jp.second ?: utf.second)
            }
        }
        return utf
    }

    private fun hasRgssMarker(dir: File): Boolean {
        if (!dir.isDirectory) return false
        if (childIgnoreCase(dir, "Game.rgss3a") != null) return true
        if (childIgnoreCase(dir, "Game.rgss2a") != null) return true
        if (childIgnoreCase(dir, "Game.rgssad") != null) return true
        if (childIgnoreCase(dir, "Game.ini") != null) return true
        val dataDir = childIgnoreCase(dir, "Data")
        if (dataDir != null && dataDir.isDirectory) {
            if (childIgnoreCase(dataDir, "Scripts.rvdata2") != null) return true
            if (childIgnoreCase(dataDir, "Scripts.rvdata") != null) return true
            if (childIgnoreCase(dataDir, "Scripts.rxdata") != null) return true
        }
        return false
    }

    private fun hasAnyKnownGameMarker(dir: File): Boolean {
        if (hasRgssMarker(dir)) return true
        val www = childIgnoreCase(dir, "www")
        if (www != null && childIgnoreCase(www, "index.html") != null) return true
        if (childIgnoreCase(dir, "Game.rpgproject") != null) return true
        if (childIgnoreCase(dir, "game.rmmzproject") != null) return true
        if (childIgnoreCase(dir, "RPG_RT.ldb") != null) return true
        if (childIgnoreCase(dir, "Game.wolf") != null) return true
        if (childIgnoreCase(dir, "renpy") != null) return true
        return false
    }

    /** Tự bỏ qua các lớp thư mục lồng thừa kiểu Game/Game/Game.ini. */
    fun findBestRootDir(root: File, maxDepth: Int = 4): File {
        var cur = root
        for (i in 0 until maxDepth) {
            if (hasAnyKnownGameMarker(cur)) return cur
            val children = cur.listFiles()?.filter {
                !it.name.startsWith(".") && !it.name.equals("__MACOSX", ignoreCase = true)
            }.orEmpty()
            val dirs = children.filter { it.isDirectory }
            if (dirs.size == 1 && children.none { it.isFile }) {
                cur = dirs[0]
            } else {
                val matched = dirs.firstOrNull { hasAnyKnownGameMarker(it) }
                if (matched != null) return matched
                break
            }
        }
        return cur
    }

    fun detect(dir: File): IndieDetectResult {
        if (!dir.isDirectory) {
            return IndieDetectResult(IndieEngine.UNSUPPORTED, null, null, false, "Không tìm thấy thư mục game.")
        }

        // 1. Kiểm tra RPG Maker RGSS (XP / VX / VX Ace)
        var title: String? = null
        var scripts: String? = null
        childIgnoreCase(dir, "Game.ini")?.takeIf { it.isFile }?.let { ini ->
            val (t, s) = readIniInfo(ini)
            title = t?.takeIf { !it.contains('\uFFFD') }
            scripts = s
        }

        val lowerScripts = scripts?.lowercase(Locale.US).orEmpty()
        val engineFromIni = when {
            lowerScripts.endsWith(".rvdata2") -> IndieEngine.RGSS3
            lowerScripts.endsWith(".rvdata") -> IndieEngine.RGSS2
            lowerScripts.endsWith(".rxdata") -> IndieEngine.RGSS1
            else -> null
        }
        if (engineFromIni != null) {
            return IndieDetectResult(engineFromIni, scripts, title, true, "${engineFromIni.label} (${engineFromIni.badge})")
        }

        if (childIgnoreCase(dir, "Game.rgss3a") != null) {
            return IndieDetectResult(IndieEngine.RGSS3, scripts ?: "Data/Scripts.rvdata2", title, true, "RPG Maker VX Ace (Game.rgss3a)")
        }
        if (childIgnoreCase(dir, "Game.rgss2a") != null) {
            return IndieDetectResult(IndieEngine.RGSS2, scripts ?: "Data/Scripts.rvdata", title, true, "RPG Maker VX (Game.rgss2a)")
        }
        if (childIgnoreCase(dir, "Game.rgssad") != null) {
            return IndieDetectResult(IndieEngine.RGSS1, scripts ?: "Data/Scripts.rxdata", title, true, "RPG Maker XP (Game.rgssad)")
        }

        val dataDir = childIgnoreCase(dir, "Data")
        if (dataDir != null && dataDir.isDirectory) {
            if (childIgnoreCase(dataDir, "Scripts.rvdata2") != null) {
                return IndieDetectResult(IndieEngine.RGSS3, "Data/Scripts.rvdata2", title, true, "RPG Maker VX Ace (Scripts.rvdata2)")
            }
            if (childIgnoreCase(dataDir, "Scripts.rvdata") != null) {
                return IndieDetectResult(IndieEngine.RGSS2, "Data/Scripts.rvdata", title, true, "RPG Maker VX (Scripts.rvdata)")
            }
            if (childIgnoreCase(dataDir, "Scripts.rxdata") != null) {
                return IndieDetectResult(IndieEngine.RGSS1, "Data/Scripts.rxdata", title, true, "RPG Maker XP (Scripts.rxdata)")
            }
            val basicData = childIgnoreCase(dataDir, "BasicData")
            if (basicData != null && childIgnoreCase(basicData, "Game.dat") != null) {
                return IndieDetectResult(IndieEngine.UNSUPPORTED, null, title, false, "Wolf RPG Editor chưa được mkxp-z hỗ trợ.")
            }
        }

        // 2. Chặn sớm các engine không chạy được trên mkxp-z
        val www = childIgnoreCase(dir, "www")
        val jsDir = childIgnoreCase(dir, "js")
        if (childIgnoreCase(dir, "Game.rpgproject") != null ||
            childIgnoreCase(dir, "game.rmmzproject") != null ||
            (www != null && childIgnoreCase(www, "index.html") != null) ||
            (jsDir != null && (childIgnoreCase(jsDir, "rmmz_core.js") != null || childIgnoreCase(jsDir, "rmmv_core.js") != null))
        ) {
            return IndieDetectResult(
                IndieEngine.UNSUPPORTED, null, title, false,
                "Đây là RPG Maker MV/MZ (HTML5/JS). Lõi Indie 2D hiện chỉ chạy RPG Maker XP, VX và VX Ace."
            )
        }
        if (childIgnoreCase(dir, "RPG_RT.ldb") != null || childIgnoreCase(dir, "RPG_RT.ini") != null) {
            return IndieDetectResult(
                IndieEngine.UNSUPPORTED, null, title, false,
                "Đây là RPG Maker 2000/2003. Lõi Indie 2D hiện chỉ chạy RPG Maker XP, VX và VX Ace."
            )
        }
        if (childIgnoreCase(dir, "Game.wolf") != null) {
            return IndieDetectResult(
                IndieEngine.UNSUPPORTED, null, title, false,
                "Đây là Wolf RPG Editor — chưa được hỗ trợ."
            )
        }
        if (childIgnoreCase(dir, "renpy") != null) {
            return IndieDetectResult(
                IndieEngine.UNSUPPORTED, null, title, false,
                "Đây là game Ren'Py — chưa được hỗ trợ trong Indie 2D."
            )
        }

        return IndieDetectResult(
            IndieEngine.UNSUPPORTED, null, title, false,
            "Không tìm thấy dấu hiệu RPG Maker XP/VX/VX Ace (Game.ini, Game.rgss3a/2a/ad hoặc Data/Scripts.*)."
        )
    }
}

class IndieRepository(private val context: Context) {

    companion object {
        const val INDIE_FOLDER = "indie2d"
        const val RTP_RELATIVE_PATH = "rpgmaker/RTP"
        private const val META_DIR_NAME = "indie2d_meta"
        private const val DB_FILE_NAME = "library.json"
    }

    val gamesRootDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, INDIE_FOLDER).apply { mkdirs() }

    val rtpRootDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, RTP_RELATIVE_PATH).apply { mkdirs() }

    private val metaDir: File
        get() = File(context.filesDir, META_DIR_NAME).apply { mkdirs() }

    private val dbFile: File
        get() = File(metaDir, DB_FILE_NAME)

    val coversDir: File
        get() = File(metaDir, "covers").apply { mkdirs() }

    fun newGameId(): String = UUID.randomUUID().toString().replace("-", "").take(12)

    fun gameStorageRoot(id: String, preferredName: String): File {
        val safe = preferredName.replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
            .trim()
            .take(40)
            .ifBlank { "game" }
        var candidate = File(gamesRootDir, safe)
        if (candidate.exists()) {
            candidate = File(gamesRootDir, "${safe}_${id.take(6)}")
        }
        return candidate
    }

    fun coverFileOf(entry: IndieEntry): File? {
        val name = entry.coverFile ?: return null
        return File(coversDir, name).takeIf { it.isFile && it.length() > 0L }
    }

    private fun readRawEntries(): MutableList<IndieEntry> {
        val list = mutableListOf<IndieEntry>()
        if (!dbFile.isFile) return list
        runCatching {
            val arr = JSONArray(dbFile.readText(StandardCharsets.UTF_8))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val eng = runCatching { IndieEngine.valueOf(o.optString("engine", "RGSS3")) }
                    .getOrDefault(IndieEngine.RGSS3)
                val path = o.optString("gameDirPath", "")
                if (path.isBlank()) continue
                list.add(
                    IndieEntry(
                        id = o.optString("id", newGameId()),
                        title = o.optString("title", File(path).name),
                        engine = eng,
                        gameDirPath = path,
                        scriptsPath = o.optString("scriptsPath").takeIf { it.isNotBlank() },
                        coverFile = o.optString("coverFile").takeIf { it.isNotBlank() },
                        lastPlayedAt = o.optLong("lastPlayedAt", 0L)
                    )
                )
            }
        }
        return list
    }

    private fun writeEntries(list: List<IndieEntry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("title", e.title)
                put("engine", e.engine.name)
                put("gameDirPath", e.gameDirPath)
                if (!e.scriptsPath.isNullOrBlank()) put("scriptsPath", e.scriptsPath)
                if (!e.coverFile.isNullOrBlank()) put("coverFile", e.coverFile)
                put("lastPlayedAt", e.lastPlayedAt)
            })
        }
        dbFile.writeText(arr.toString(2), StandardCharsets.UTF_8)
    }

    /** Đọc danh sách và tự đồng bộ mọi thư mục game có sẵn trong Ngoài (ext)/indie2d/. */
    fun loadAllAndSync(): List<IndieEntry> {
        val current = readRawEntries()
        var dirty = false

        // Loại bỏ mục trỏ tới thư mục đã bị xóa bên ngoài
        val kept = current.filter {
            val ok = File(it.gameDirPath).isDirectory
            if (!ok) dirty = true
            ok
        }.toMutableList()

        val rootCanonical = runCatching { gamesRootDir.canonicalPath }.getOrDefault(gamesRootDir.absolutePath)
        val childDirs = gamesRootDir.listFiles()?.filter {
            it.isDirectory &&
                !it.name.startsWith(".") &&
                !it.name.equals("RTP", ignoreCase = true)
        }.orEmpty()

        for (dir in childDirs) {
            val dirCanon = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            val alreadyTracked = kept.any { entry ->
                val eCanon = runCatching { File(entry.gameDirPath).canonicalPath }.getOrDefault(entry.gameDirPath)
                eCanon == dirCanon || eCanon.startsWith(dirCanon + File.separator) || dirCanon.startsWith(eCanon + File.separator)
            }
            if (alreadyTracked) continue

            val bestRoot = IndieEngineDetector.findBestRootDir(dir)
            val detected = IndieEngineDetector.detect(bestRoot)
            if (detected.supported || dirCanon.startsWith(rootCanonical + File.separator)) {
                val chosenEngine = if (detected.supported) detected.engine else IndieEngine.RGSS3
                kept.add(
                    IndieEntry(
                        id = newGameId(),
                        title = detected.detectedTitle?.takeIf { it.isNotBlank() } ?: dir.name,
                        engine = chosenEngine,
                        gameDirPath = bestRoot.absolutePath,
                        scriptsPath = detected.scriptsPath,
                        coverFile = null,
                        lastPlayedAt = 0L
                    )
                )
                dirty = true
            }
        }

        if (dirty) writeEntries(kept)
        return kept
    }

    fun upsert(entry: IndieEntry) {
        val list = readRawEntries()
        val idx = list.indexOfFirst { it.id == entry.id }
        if (idx >= 0) list[idx] = entry else list.add(entry)
        writeEntries(list)
    }

    fun touchLastPlayed(id: String) {
        val list = readRawEntries()
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) {
            list[idx] = list[idx].copy(lastPlayedAt = System.currentTimeMillis())
            writeEntries(list)
        }
    }

    fun remove(id: String, deleteFiles: Boolean) {
        val list = readRawEntries()
        val target = list.firstOrNull { it.id == id }
        if (target != null) {
            target.coverFile?.let { File(coversDir, it).delete() }
            if (deleteFiles) {
                deleteGameFolderSafely(File(target.gameDirPath))
            }
            list.removeAll { it.id == id }
            writeEntries(list)
        }
    }

    private fun deleteGameFolderSafely(gameDir: File) {
        runCatching {
            val rootCanon = gamesRootDir.canonicalPath
            var cur = gameDir.canonicalFile
            // Leo lên đến thư mục con trực tiếp của indie2d/ để xóa sạch cả vỏ ngoài nếu có
            while (cur.parentFile != null && cur.parentFile!!.canonicalPath != rootCanon) {
                if (cur.canonicalPath == rootCanon) return
                cur = cur.parentFile!!.canonicalFile
            }
            if (cur.parentFile?.canonicalPath == rootCanon && !cur.name.equals("RTP", ignoreCase = true)) {
                cur.deleteRecursively()
            } else if (gameDir.canonicalPath.startsWith(rootCanon + File.separator)) {
                gameDir.deleteRecursively()
            }
        }
    }

    private class RetryShiftJisException : Exception()

    /** Giải nén .zip theo luồng (không nhân đôi dung lượng lưu tạm), tự thử lại bằng Shift-JIS nếu tên tệp Nhật lỗi mã hóa. */
    fun extractZipToDir(
        uri: Uri,
        destDir: File,
        onProgress: (Int) -> Unit
    ): Result<Int> {
        fun runWithCharset(charset: Charset, allowFallback: Boolean): Int {
            if (destDir.exists()) destDir.deleteRecursively()
            destDir.mkdirs()
            val rootPrefix = destDir.canonicalPath + File.separator
            val buf = ByteArray(64 * 1024)
            var count = 0

            val inp = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Không mở được tệp .zip.")
            inp.use { stream ->
                ZipInputStream(stream, charset).use { zis ->
                    while (true) {
                        val ze = try {
                            zis.nextEntry
                        } catch (e: IllegalArgumentException) {
                            if (allowFallback) throw RetryShiftJisException()
                            throw e
                        } ?: break

                        val rawName = ze.name
                        if (allowFallback && rawName.contains('\uFFFD')) {
                            throw RetryShiftJisException()
                        }

                        val segments = rawName.replace('\\', '/')
                            .split('/')
                            .filter { it.isNotEmpty() && it != "." }
                        if (segments.isEmpty() || segments.any { it == ".." }) {
                            zis.closeEntry()
                            continue
                        }
                        if (segments.any { it.equals("__MACOSX", ignoreCase = true) }) {
                            zis.closeEntry()
                            continue
                        }

                        val cleanRel = segments.joinToString(File.separator) { seg ->
                            seg.replace(Regex("[\\u0000-\\u001F:*?\"<>|]"), "_").trim().ifBlank { "_" }
                        }
                        val outFile = File(destDir, cleanRel)
                        if (!outFile.canonicalPath.startsWith(rootPrefix)) {
                            zis.closeEntry()
                            continue
                        }

                        if (ze.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val r = zis.read(buf)
                                    if (r <= 0) break
                                    fos.write(buf, 0, r)
                                }
                            }
                            count++
                            if (count % 15 == 0) onProgress(count)
                        }
                        zis.closeEntry()
                    }
                }
            }
            return count
        }

        return try {
            val extracted = try {
                runWithCharset(StandardCharsets.UTF_8, allowFallback = true)
            } catch (_: RetryShiftJisException) {
                val sjis = if (Charset.isSupported("MS932")) Charset.forName("MS932") else Charset.forName("Shift_JIS")
                runWithCharset(sjis, allowFallback = false)
            }
            if (extracted <= 0) {
                destDir.deleteRecursively()
                Result.failure(IllegalStateException("Tệp .zip trống hoặc không đúng định dạng."))
            } else {
                Result.success(extracted)
            }
        } catch (e: Exception) {
            destDir.deleteRecursively()
            Result.failure(e)
        }
    }

    /** Tìm thư mục RTP hợp lệ (có chứa trực tiếp Graphics/) từ thư mục giải nén tạm. */
    fun findRtpContentRoot(root: File, maxDepth: Int = 4): File? {
        fun hasGraphics(d: File) = d.listFiles()?.any { it.isDirectory && it.name.equals("Graphics", ignoreCase = true) } == true
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.add(root to 0)
        while (queue.isNotEmpty()) {
            val (cur, depth) = queue.removeFirst()
            if (hasGraphics(cur)) return cur
            if (depth >= maxDepth) continue
            cur.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.forEach {
                queue.add(it to (depth + 1))
            }
        }
        return null
    }
}

object IndieCore {

    const val MAIN_ACTIVITY_CLASS = "com.hatkid.mkxpz.MainActivity"
    const val EXTRA_GAME_PATH = "mkxpz.game_path"
    const val EXTRA_GAME_TITLE = "mkxpz.game_title"
    const val EXTRA_GAME_ID = "mkxpz.game_id"
    const val EXTRA_RGSS = "mkxpz.rgss"
    const val EXTRA_SCRIPTS = "mkxpz.scripts"
    const val EXTRA_RTP_DIR = "mkxpz.rtp_dir"

    private val requiredLibs = listOf("SDL2", "SDL2_image", "SDL2_ttf", "SDL2_sound", "rgssal", "ruby", "mkxp-z")

    @Volatile
    private var cachedApkLibs: Set<String>? = null

    fun installedRtpList(context: Context): List<String> {
        val extBase = context.getExternalFilesDir(null)
        val roots = buildList {
            if (extBase != null) add(File(extBase, IndieRepository.RTP_RELATIVE_PATH))
            add(File(context.filesDir, IndieRepository.RTP_RELATIVE_PATH))
        }
        val names = listOf("RPGVXAce" to "VXAce", "RPGVX" to "VX", "Standard" to "XP")
        return names.mapNotNull { (folder, shortName) ->
            val ok = roots.any { base -> File(File(base, folder), "Graphics").isDirectory }
            if (ok) shortName else null
        }
    }

    fun hasRtpFor(context: Context, engine: IndieEngine): Boolean {
        val folder = engine.rtpFolder ?: return true
        val extBase = context.getExternalFilesDir(null)
        val roots = buildList {
            if (extBase != null) add(File(extBase, IndieRepository.RTP_RELATIVE_PATH))
            add(File(context.filesDir, IndieRepository.RTP_RELATIVE_PATH))
        }
        return roots.any { base -> File(File(base, folder), "Graphics").isDirectory }
    }

    fun diagnose(context: Context): IndieCoreDiagnostics {
        val present = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for (lib in requiredLibs) {
            if (hasNativeLib(context, lib)) present.add(lib) else missing.add(lib)
        }
        val hasHost = try {
            Class.forName(MAIN_ACTIVITY_CLASS, false, IndieCore::class.java.classLoader)
            true
        } catch (_: Throwable) {
            false
        }
        val rtp = installedRtpList(context)
        val ready = missing.isEmpty() && hasHost
        val summary = when {
            !ready && missing.isNotEmpty() -> "Thiếu thư viện: ${missing.joinToString(", ")}"
            !hasHost -> "Thiếu lớp $MAIN_ACTIVITY_CLASS"
            rtp.isEmpty() -> "Core mkxp-z sẵn sàng (chưa cài RTP)"
            else -> "Core mkxp-z sẵn sàng • RTP: ${rtp.joinToString(", ")}"
        }
        return IndieCoreDiagnostics(present, missing, hasHost, rtp, ready, summary)
    }

    fun launch(context: Context, entry: IndieEntry): Result<Unit> {
        val gameDir = File(entry.gameDirPath)
        if (!gameDir.isDirectory) {
            return Result.failure(IllegalStateException("Không tìm thấy thư mục game: ${gameDir.name}"))
        }
        val diag = diagnose(context)
        if (!diag.readyToLaunch) {
            return Result.failure(IllegalStateException(diag.summary))
        }
        IndieRepository(context).touchLastPlayed(entry.id)
        val extBase = context.getExternalFilesDir(null)
        val rtpRoot = File(extBase ?: context.filesDir, IndieRepository.RTP_RELATIVE_PATH)
        val intent = Intent().apply {
            setClassName(context, MAIN_ACTIVITY_CLASS)
            putExtra(EXTRA_GAME_PATH, gameDir.absolutePath)
            putExtra(EXTRA_GAME_TITLE, entry.title)
            putExtra(EXTRA_GAME_ID, entry.id)
            if (entry.engine.rgssVersion > 0) {
                putExtra(EXTRA_RGSS, entry.engine.rgssVersion)
            }
            if (!entry.scriptsPath.isNullOrBlank()) {
                putExtra(EXTRA_SCRIPTS, entry.scriptsPath)
            }
            if (rtpRoot.isDirectory) {
                putExtra(EXTRA_RTP_DIR, rtpRoot.absolutePath)
            }
        }
        return runCatching { context.startActivity(intent) }
    }

    private fun hasNativeLib(context: Context, libName: String): Boolean {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        if (File(nativeDir, "lib$libName.so").exists()) return true
        return libName in apkLibNames(context)
    }

    private fun apkLibNames(context: Context): Set<String> {
        cachedApkLibs?.let { return it }
        val found = HashSet<String>()
        val abis = Build.SUPPORTED_ABIS.toSet()
        val apkPaths = buildList {
            context.applicationInfo.sourceDir?.let(::add)
            context.applicationInfo.splitSourceDirs?.forEach(::add)
        }
        for (apkPath in apkPaths) {
            runCatching {
                java.util.zip.ZipFile(apkPath).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val name = entries.nextElement().name
                        if (!name.startsWith("lib/") || !name.endsWith(".so")) continue
                        val parts = name.split('/')
                        if (parts.size == 3 && parts[1] in abis) {
                            val fn = parts[2]
                            if (fn.startsWith("lib") && fn.endsWith(".so")) {
                                found.add(fn.removePrefix("lib").removeSuffix(".so"))
                            }
                        }
                    }
                }
            }
        }
        cachedApkLibs = found
        return found
    }
}

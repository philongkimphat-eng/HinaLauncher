package com.hinalauncher.vn

import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

object VnNativeCore {

    const val ONS_ACTIVITY_CLASS = "com.hinalauncher.vn.VnOnsActivity"
    const val SDL_ACTIVITY_CLASS = "org.libsdl.app.SDLActivity"

    const val EXTRA_ENTRY_ID = "vn_entry_id"
    const val EXTRA_TITLE = "vn_title"
    const val EXTRA_GAME_DIR = "vn_game_dir"
    const val EXTRA_FONT_PATH = "vn_font_path"
    const val EXTRA_ENGINE_LIB = "vn_engine_lib"
    const val EXTRA_LOAD_LIBS = "vn_load_libs"
    const val EXTRA_ONS_VARIANT = "vn_ons_variant"

    // Thứ tự nạp chuẩn cho onsyuri_android (libonsyuri.so nạp cuối cùng)
    private val optionalDepLibs = listOf(
        "c++_shared",
        "SDL2",
        "jpeg",
        "SDL2_image",
        "SDL2_mixer",
        "SDL2_ttf",
        "lua",
        "bz2"
    )

    @Volatile
    private var cachedApkLibs: Set<String>? = null

    private fun candidatesFor(variant: VnEngineDetector.OnsVariant): List<String> = when (variant) {
        VnEngineDetector.OnsVariant.ONSCRIPTER_RU -> listOf("ons_ru", "onscripter_ru", "onsyuri", "onscripter")
        VnEngineDetector.OnsVariant.PONSCRIPTER -> listOf("ponscripter", "onsyuri", "onscripter")
        VnEngineDetector.OnsVariant.CLASSIC_NS -> listOf("onscripter", "onsyuri", "onscripter_jh", "onscripter_en", "ponscripter", "ons_ru")
        VnEngineDetector.OnsVariant.NONE -> listOf("onscripter", "onsyuri", "ons_ru", "ponscripter")
    }

    data class CoreDiagnostics(
        val engineLibName: String?,
        val loadOrderLibs: List<String>,
        val hasSdlHostClass: Boolean,
        val fontPath: String?,
        val readyToLaunch: Boolean,
        val summary: String
    )

    fun fontsDir(context: Context): File = File(context.filesDir, "vn/fonts").apply { mkdirs() }

    fun defaultLoadLibs(context: Context, engineLib: String): List<String> {
        val libs = mutableListOf<String>()
        for (lib in optionalDepLibs) {
            if (hasNativeLib(context, lib)) libs.add(lib)
        }
        if (libs.none { it == engineLib }) libs.add(engineLib)
        return libs
    }

    fun findBestFont(context: Context, gameDir: File?): File? {
        if (gameDir != null && gameDir.isDirectory) {
            listOf("default.ttf", "default.otf").forEach { name ->
                File(gameDir, name).takeIf { it.isFile && it.length() > 0L }?.let { return it }
            }
            gameDir.listFiles()?.firstOrNull { f ->
                f.isFile && f.length() > 0L && f.extension.lowercase(Locale.US) in setOf("ttf", "otf")
            }?.let { return it }
            gameDir.listFiles()?.filter { it.isDirectory }?.forEach { sub ->
                sub.listFiles()?.firstOrNull { f ->
                    f.isFile && f.length() > 0L && f.extension.lowercase(Locale.US) in setOf("ttf", "otf")
                }?.let { return it }
            }
        }

        val sharedDir = fontsDir(context)
        File(sharedDir, "default.ttf").takeIf { it.isFile && it.length() > 0L }?.let { return it }
        return sharedDir.listFiles()?.firstOrNull { f ->
            f.isFile && f.length() > 0L && f.extension.lowercase(Locale.US) in setOf("ttf", "otf")
        }
    }

    fun diagnose(
        context: Context,
        gameDir: File? = null,
        variant: VnEngineDetector.OnsVariant = VnEngineDetector.OnsVariant.NONE
    ): CoreDiagnostics {
        val engineLib = candidatesFor(variant).firstOrNull { name ->
            hasNativeLib(context, name)
        }
        val loadOrder = if (engineLib != null) defaultLoadLibs(context, engineLib) else emptyList()
        val hasHost = hasClass(SDL_ACTIVITY_CLASS) && hasClass(ONS_ACTIVITY_CLASS)
        val font = findBestFont(context, gameDir)

        val missing = mutableListOf<String>()
        if (engineLib == null) missing.add("core ONScripter (.so)")
        if (!hasHost) missing.add("SDL2 host (VnOnsActivity)")
        if (gameDir != null && !gameDir.isDirectory) missing.add("thư mục game")

        val ready = missing.isEmpty()
        val summary = when {
            ready && font == null -> "Core sẵn sàng ($engineLib) — lưu ý chưa thấy font .ttf/.otf (có thể lỗi chữ)"
            ready -> "Core sẵn sàng ($engineLib)"
            else -> "Thiếu thành phần native: ${missing.joinToString(", ")}"
        }

        return CoreDiagnostics(
            engineLibName = engineLib,
            loadOrderLibs = loadOrder,
            hasSdlHostClass = hasHost,
            fontPath = font?.absolutePath,
            readyToLaunch = ready,
            summary = summary
        )
    }

    fun launchNative(context: Context, entry: VnEntry): Result<Unit> {
        val dirPath = entry.gameDirPath
            ?: return Result.failure(IllegalStateException("Thiếu đường dẫn thư mục game cho \"${entry.title}\"."))
        val gameDir = File(dirPath)
        if (!gameDir.exists() || !gameDir.isDirectory) {
            return Result.failure(IllegalStateException("Không tìm thấy thư mục game: ${gameDir.name}"))
        }

        val detected = VnEngineDetector.detect(gameDir)
        val diag = diagnose(context, gameDir, detected.onsVariant)
        if (!diag.readyToLaunch) {
            return Result.failure(IllegalStateException(diag.summary))
        }

        VnRepository(context).touchLastPlayed(entry.id)
        val intent = Intent().apply {
            setClassName(context, ONS_ACTIVITY_CLASS)
            putExtra(EXTRA_ENTRY_ID, entry.id)
            putExtra(EXTRA_TITLE, entry.title)
            putExtra(EXTRA_GAME_DIR, gameDir.absolutePath)
            putExtra(EXTRA_ENGINE_LIB, diag.engineLibName)
            putExtra(EXTRA_LOAD_LIBS, diag.loadOrderLibs.toTypedArray())
            putExtra(EXTRA_ONS_VARIANT, detected.onsVariant.name)
            if (!diag.fontPath.isNullOrBlank()) {
                putExtra(EXTRA_FONT_PATH, diag.fontPath)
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
                ZipFile(apkPath).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val name = entries.nextElement().name
                        if (!name.startsWith("lib/") || !name.endsWith(".so")) continue
                        val parts = name.split('/')
                        if (parts.size == 3 && parts[1] in abis) {
                            val fileName = parts[2]
                            if (fileName.startsWith("lib") && fileName.endsWith(".so")) {
                                found.add(fileName.removePrefix("lib").removeSuffix(".so"))
                            }
                        }
                    }
                }
            }
        }
        cachedApkLibs = found
        return found
    }

    private fun hasClass(className: String): Boolean {
        return try {
            Class.forName(className, false, VnNativeCore::class.java.classLoader)
            true
        } catch (_: Throwable) {
            false
        }
    }
}

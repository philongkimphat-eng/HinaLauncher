package com.hinalauncher.vn

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.Locale

object VnRuntimeRegistry {

    data class InstalledApp(
        val packageName: String,
        val label: String,
        val isSuggestedVn: Boolean
    )

    private val commonVnKeywords = listOf(
        "joiplay", "renpy", "onscripter", "ponscripter", "umineko",
        "higurashi", "kirikiroid", "krkr", "tyrano", "ddlc", "doki",
        "visualnovel", "nscripter"
    )

    private fun keywordsFor(engine: VnEngine?): List<String> = when (engine) {
        VnEngine.RENPY -> listOf("joiplay", "renpy", "ddlc", "doki")
        VnEngine.ONSCRIPTER -> listOf("onscripter", "ponscripter", "umineko", "higurashi", "nscripter")
        VnEngine.KIRIKIRI -> listOf("kirikiroid", "krkr")
        else -> commonVnKeywords
    }

    /**
     * Quet cac app co icon mo duoc tren thiet bi va danh dau goi y cho Visual Novel.
     * Can khai bao <queries> trong AndroidManifest.xml de hoat dong tren Android 11+.
     */
    fun listInstalledApps(context: Context, engineHint: VnEngine? = null): List<InstalledApp> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val keywords = keywordsFor(engineHint)
        val unique = LinkedHashMap<String, InstalledApp>()
        for (ri in resolves) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || unique.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            val hay = "${pkg.lowercase(Locale.US)} ${label.lowercase(Locale.US)}"
            val suggested = keywords.any { it in hay } || commonVnKeywords.any { it in hay }
            unique[pkg] = InstalledApp(pkg, label, suggested)
        }

        return unique.values.sortedWith(
            compareByDescending<InstalledApp> { it.isSuggestedVn }
                .thenBy { it.label.lowercase(Locale.US) }
        )
    }

    fun findSuggestedApp(context: Context, engine: VnEngine): InstalledApp? {
        val keywords = keywordsFor(engine)
        return listInstalledApps(context, engine).firstOrNull { app ->
            val hay = "${app.packageName.lowercase(Locale.US)} ${app.label.lowercase(Locale.US)}"
            keywords.any { it in hay }
        }
    }

    fun launchEntry(context: Context, entry: VnEntry): Result<Unit> {
        return when (entry.launchMode) {
            VnLaunchMode.INTERNAL_WEB -> {
                if (entry.gameDirPath.isNullOrBlank()) {
                    Result.failure(IllegalStateException("Thiếu thư mục game cho chế độ Web/HTML5."))
                } else {
                    VnRepository(context).touchLastPlayed(entry.id)
                    val intent = Intent(context, VnPlayerActivity::class.java).apply {
                        putExtra(VnPlayerActivity.EXTRA_ENTRY_ID, entry.id)
                    }
                    context.startActivity(intent)
                    Result.success(Unit)
                }
            }
            VnLaunchMode.EXTERNAL_APP -> {
                val pkg = entry.externalPackage
                if (pkg.isNullOrBlank()) {
                    Result.failure(IllegalStateException("Chưa gắn ứng dụng / trình chạy ngoài cho \"${entry.title}\"."))
                } else {
                    val launch = context.packageManager.getLaunchIntentForPackage(pkg)
                        ?: return Result.failure(IllegalStateException("Không tìm thấy ứng dụng đã cài ($pkg)."))
                    VnRepository(context).touchLastPlayed(entry.id)
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    Result.success(Unit)
                }
            }
            VnLaunchMode.NATIVE_CORE -> {
                Result.failure(IllegalStateException("Core native C++ (libhina_vn.so) chưa được gắn ở pha này."))
            }
        }
    }
}

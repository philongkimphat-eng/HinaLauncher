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

    fun listInstalledApps(context: Context, engineHint: VnEngine? = null): List<InstalledApp> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val unique = LinkedHashMap<String, InstalledApp>()
        for (ri in resolves) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || unique.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            val hay = "${pkg.lowercase(Locale.US)} ${label.lowercase(Locale.US)}"
            val suggested = commonVnKeywords.any { it in hay }
            unique[pkg] = InstalledApp(pkg, label, suggested)
        }
        return unique.values.sortedWith(
            compareByDescending<InstalledApp> { it.isSuggestedVn }
                .thenBy { it.label.lowercase(Locale.US) }
        )
    }

    fun launchEntry(context: Context, entry: VnEntry): Result<Unit> {
        return when (entry.launchMode) {
            VnLaunchMode.INTERNAL_WEB -> {
                if (entry.gameDirPath.isNullOrBlank()) {
                    Result.failure(IllegalStateException("Thiếu thư mục game cho chế độ Web/WASM."))
                } else {
                    VnRepository(context).touchLastPlayed(entry.id)
                    val intent = Intent(context, VnPlayerActivity::class.java).apply {
                        putExtra(VnPlayerActivity.EXTRA_ENTRY_ID, entry.id)
                    }
                    context.startActivity(intent)
                    Result.success(Unit)
                }
            }
            VnLaunchMode.NATIVE_CORE -> VnNativeCore.launchNative(context, entry)
            VnLaunchMode.EXTERNAL_APP -> Result.failure(
                IllegalStateException("Đang dùng chế độ chạy nội bộ; game \"${entry.title}\" chưa có core native tương ứng.")
            )
        }
    }
}

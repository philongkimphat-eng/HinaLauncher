package com.hinalauncher

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.util.Locale

internal object HinaAppStats {
    private const val PREF_NAME = "hina_stats"
    private const val KEY_TOTAL_SEC = "total_usage_sec"
    private const val KEY_LAUNCH_COUNT = "launch_count"

    private const val MAX_WALK_DEPTH = 14

    data class LevelProgress(
        val level: Int,
        val curExp: Int,
        val nextExp: Int,
        val totalSeconds: Long
    ) {
        val ratio: Float
            get() = if (nextExp <= 0) 0f else (curExp.toFloat() / nextExp.toFloat()).coerceIn(0f, 1f)
    }

    private fun prefs(ctx: Context): SharedPreferences {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    fun recordLaunch(ctx: Context) {
        val p = prefs(ctx)
        p.edit().putInt(KEY_LAUNCH_COUNT, p.getInt(KEY_LAUNCH_COUNT, 0) + 1).apply()
    }

    fun getLaunchCount(ctx: Context): Int = prefs(ctx).getInt(KEY_LAUNCH_COUNT, 1)

    fun getTotalSeconds(ctx: Context): Long = prefs(ctx).getLong(KEY_TOTAL_SEC, 0L)

    fun addUsageSeconds(ctx: Context, deltaSec: Long): Long {
        if (deltaSec <= 0L) return getTotalSeconds(ctx)
        val p = prefs(ctx)
        val updated = p.getLong(KEY_TOTAL_SEC, 0L) + deltaSec
        p.edit().putLong(KEY_TOTAL_SEC, updated).apply()
        return updated
    }

    // 10 giây dùng app = 1 EXP; mỗi cấp tăng dần nhẹ để thấy tiến trình rõ từ đầu
    fun computeLevelProgress(totalSeconds: Long): LevelProgress {
        var remainingExp = (totalSeconds.coerceAtLeast(0L) / 10L).toInt()
        var level = 1
        var need = expNeededForLevel(level)
        while (remainingExp >= need && level < 999) {
            remainingExp -= need
            level++
            need = expNeededForLevel(level)
        }
        return LevelProgress(level, remainingExp, need, totalSeconds.coerceAtLeast(0L))
    }

    private fun expNeededForLevel(level: Int): Int = 30 + (level - 1) * 15

    fun formatCompactDuration(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val hours = s / 3600L
        val mins = (s % 3600L) / 60L
        return when {
            hours >= 100L -> "${hours}h"
            hours > 0L -> "${hours}h ${mins}m"
            mins > 0L -> "${mins}m"
            else -> "${s}s"
        }
    }

    fun formatFullDuration(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val hours = s / 3600L
        val mins = (s % 3600L) / 60L
        val secs = s % 60L
        return when {
            hours > 0L -> String.format(Locale.US, "%d giờ %02d phút %02d giây", hours, mins, secs)
            mins > 0L -> String.format(Locale.US, "%d phút %02d giây", mins, secs)
            else -> "$secs giây"
        }
    }

    fun computeAppStorageBytes(vararg dirs: File): Long {
        var total = 0L
        val seen = HashSet<String>()
        for (dir in dirs) {
            total += calcDirSizeSafe(dir, 0, seen)
        }
        return total
    }

    private fun calcDirSizeSafe(file: File, depth: Int, seen: HashSet<String>): Long {
        if (!file.exists() || depth > MAX_WALK_DEPTH) return 0L
        return try {
            val canon = file.canonicalPath
            if (!seen.add(canon)) return 0L
            if (file.isFile) {
                file.length().coerceAtLeast(0L)
            } else {
                val children = file.listFiles() ?: return 0L
                var sum = 0L
                for (child in children) {
                    sum += calcDirSizeSafe(child, depth + 1, seen)
                }
                sum
            }
        } catch (_: Exception) {
            0L
        }
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b < 1024L -> "$b B"
            b < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", b / 1024.0)
            b < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
            else -> String.format(Locale.US, "%.2f GB", b / 1073741824.0)
        }
    }

    fun readDeviceRamMb(ctx: Context): Pair<Int, Int> {
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return 0 to 4096
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val availMb = (mi.availMem / (1024L * 1024L)).toInt().coerceAtLeast(0)
            val totalMb = (mi.totalMem / (1024L * 1024L)).toInt().coerceAtLeast(1024)
            availMb to totalMb
        } catch (_: Exception) {
            0 to 4096
        }
    }
}

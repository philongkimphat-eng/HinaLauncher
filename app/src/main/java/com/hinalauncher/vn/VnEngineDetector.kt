package com.hinalauncher.vn

import java.io.File
import java.util.ArrayDeque
import java.util.Locale

object VnEngineDetector {

    enum class OnsVariant {
        NONE,
        CLASSIC_NS,
        PONSCRIPTER,
        ONSCRIPTER_RU
    }

    data class DetectionResult(
        val engine: VnEngine,
        val recommendedMode: VnLaunchMode,
        val entryRelativePath: String?,
        val detail: String,
        val onsVariant: OnsVariant = OnsVariant.NONE,
        val hasLocalFont: Boolean = false
    )

    private const val MAX_SCAN_FILES = 4000
    private const val MAX_SCAN_DEPTH = 4

    fun findBestRootDir(root: File): File {
        var cur = root
        repeat(2) {
            val children = cur.listFiles()?.filterNot {
                it.name == "__MACOSX" || it.name.startsWith('.')
            } ?: return cur
            if (children.size == 1 && children[0].isDirectory) {
                cur = children[0]
            } else {
                return cur
            }
        }
        return cur
    }

    fun hasWasmFiles(root: File): Boolean {
        if (!root.exists() || !root.isDirectory) return false
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.add(root to 0)
        var seen = 0
        while (queue.isNotEmpty() && seen < 1500) {
            val (dir, depth) = queue.removeFirst()
            val files = dir.listFiles() ?: continue
            for (f in files) {
                seen++
                if (f.isDirectory) {
                    if (depth < 3) queue.add(f to (depth + 1))
                } else if (f.name.lowercase(Locale.US).endsWith(".wasm")) {
                    return true
                }
            }
        }
        return false
    }

    fun detect(dir: File): DetectionResult {
        if (!dir.exists() || !dir.isDirectory) {
            return DetectionResult(VnEngine.UNKNOWN, VnLaunchMode.NATIVE_CORE, null, "Thư mục không tồn tại")
        }

        val rootPath = runCatching { dir.canonicalPath }.getOrNull()?.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        } ?: return DetectionResult(VnEngine.UNKNOWN, VnLaunchMode.NATIVE_CORE, null, "Không đọc được đường dẫn thư mục")

        val indexCandidates = mutableListOf<Pair<String, Int>>()
        var hasRenpyWebHint = false
        var hasRenpyDesktopHint = false
        var hasClassicNs = false
        var hasUtfScript = false
        var hasEnFile = false
        var hasOnsCfg = false
        var hasOnsArchive = false
        var hasPnsHint = false
        var hasLuaFile = false
        var onsEntry: String? = null
        var hasLocalFont = false
        var hasKirikiriHint = false
        var hasTyranoHint = false

        val queue = ArrayDeque<Pair<File, Int>>()
        queue.add(dir to 0)
        var seen = 0

        while (queue.isNotEmpty() && seen < MAX_SCAN_FILES) {
            val (cur, depth) = queue.removeFirst()
            val items = cur.listFiles() ?: continue
            for (f in items) {
                seen++
                val nameLower = f.name.lowercase(Locale.US)
                val canon = runCatching { f.canonicalPath }.getOrNull() ?: continue
                val rel = canon.removePrefix(rootPath).replace('\\', '/')

                if (f.isDirectory) {
                    if (nameLower == "renpy") hasRenpyDesktopHint = true
                    if (nameLower == "tyrano") hasTyranoHint = true
                    if (depth < MAX_SCAN_DEPTH && nameLower != "__macosx") {
                        queue.add(f to (depth + 1))
                    }
                    continue
                }

                when {
                    nameLower == "index.html" || nameLower == "index.htm" -> {
                        indexCandidates.add(rel to depth)
                    }
                    nameLower == "renpy.wasm" || nameLower == "renpy-pre.js" ||
                        nameLower == "renpy.js" || nameLower == "game.zip" -> {
                        hasRenpyWebHint = true
                    }
                    nameLower.endsWith(".rpa") || nameLower.endsWith(".rpyc") || nameLower.endsWith(".rpy") -> {
                        hasRenpyDesktopHint = true
                    }
                    nameLower == "nscript.dat" || nameLower == "nscript.___" -> {
                        hasClassicNs = true
                        if (onsEntry == null) onsEntry = rel
                    }
                    nameLower == "0.utf" || nameLower == "00.utf" -> {
                        hasUtfScript = true
                        if (onsEntry == null) onsEntry = rel
                    }
                    nameLower == "en.file" -> {
                        hasEnFile = true
                        if (onsEntry == null) onsEntry = rel
                    }
                    nameLower == "nscr_sec.dat" || nameLower == "pns.cfg" -> {
                        hasPnsHint = true
                    }
                    nameLower == "ons.cfg" || nameLower == "game.id" -> {
                        hasOnsCfg = true
                    }
                    nameLower == "arc.nsa" || nameLower == "arc.sar" ||
                        nameLower == "arc1.nsa" || nameLower == "onscript.cfg" -> {
                        hasOnsArchive = true
                    }
                    nameLower.endsWith(".lua") -> {
                        hasLuaFile = true
                    }
                    nameLower.endsWith(".ttf") || nameLower.endsWith(".otf") -> {
                        hasLocalFont = true
                    }
                    nameLower.endsWith(".xp3") -> {
                        hasKirikiriHint = true
                    }
                }
            }
        }

        val bestIndex = indexCandidates.minByOrNull { it.second }?.first
        val hasOnsHint = hasClassicNs || hasUtfScript || hasEnFile || hasOnsCfg || hasOnsArchive || hasPnsHint

        return when {
            bestIndex != null && hasRenpyWebHint -> DetectionResult(
                engine = VnEngine.RENPY,
                recommendedMode = VnLaunchMode.INTERNAL_WEB,
                entryRelativePath = bestIndex,
                detail = "Ren'Py Web/WASM — chạy trực tiếp trong HinaLauncher",
                hasLocalFont = hasLocalFont
            )
            bestIndex != null -> DetectionResult(
                engine = VnEngine.WEB_HTML5,
                recommendedMode = VnLaunchMode.INTERNAL_WEB,
                entryRelativePath = bestIndex,
                detail = if (hasTyranoHint) {
                    "TyranoScript / HTML5 VN — chạy trực tiếp trong HinaLauncher"
                } else {
                    "HTML5 VN ($bestIndex) — chạy trực tiếp trong HinaLauncher"
                },
                hasLocalFont = hasLocalFont
            )
            hasOnsHint -> {
                val variant = when {
                    hasOnsCfg || (hasEnFile && hasLuaFile) -> OnsVariant.ONSCRIPTER_RU
                    hasPnsHint || (hasUtfScript && !hasClassicNs) -> OnsVariant.PONSCRIPTER
                    else -> OnsVariant.CLASSIC_NS
                }
                val label = when (variant) {
                    OnsVariant.ONSCRIPTER_RU -> "ONScripter-Ru"
                    OnsVariant.PONSCRIPTER -> "Ponscripter"
                    else -> "ONScripter / NScripter"
                }
                DetectionResult(
                    engine = VnEngine.ONSCRIPTER,
                    recommendedMode = VnLaunchMode.NATIVE_CORE,
                    entryRelativePath = onsEntry,
                    detail = "$label — chạy nội bộ bằng core native (:vn)",
                    onsVariant = variant,
                    hasLocalFont = hasLocalFont
                )
            }
            hasRenpyDesktopHint -> DetectionResult(
                engine = VnEngine.RENPY,
                recommendedMode = VnLaunchMode.EXTERNAL_APP,
                entryRelativePath = null,
                detail = "Ren'Py desktop (.rpa/.rpyc) chưa có Python runtime nhúng — hãy dùng bản xuất Ren'Py Web (WASM) để chạy thẳng trong app",
                hasLocalFont = hasLocalFont
            )
            hasKirikiriHint -> DetectionResult(
                engine = VnEngine.KIRIKIRI,
                recommendedMode = VnLaunchMode.EXTERNAL_APP,
                entryRelativePath = null,
                detail = "Kirikiri / KAG (.xp3) chưa có core C++ nhúng",
                hasLocalFont = hasLocalFont
            )
            else -> DetectionResult(
                engine = VnEngine.UNKNOWN,
                recommendedMode = VnLaunchMode.NATIVE_CORE,
                entryRelativePath = null,
                detail = "Chưa khớp chữ ký engine được hỗ trợ nội bộ",
                hasLocalFont = hasLocalFont
            )
        }
    }
}

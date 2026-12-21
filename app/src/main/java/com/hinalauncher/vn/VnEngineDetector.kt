package com.hinalauncher.vn

import java.io.File
import java.util.ArrayDeque
import java.util.Locale

object VnEngineDetector {

    data class DetectionResult(
        val engine: VnEngine,
        val recommendedMode: VnLaunchMode,
        val entryRelativePath: String?,
        val detail: String
    )

    private const val MAX_SCAN_FILES = 4000
    private const val MAX_SCAN_DEPTH = 4

    /** Neu thu muc chi co duy nhat 1 thu muc con (hay gap khi giai nen ZIP) thi di thang vao trong. */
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
            return DetectionResult(VnEngine.UNKNOWN, VnLaunchMode.EXTERNAL_APP, null, "Thư mục không tồn tại")
        }

        val rootPath = dir.canonicalPath.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        val indexCandidates = mutableListOf<Pair<String, Int>>()
        var hasRenpyWebHint = false
        var hasRenpyDesktopHint = false
        var hasOnsHint = false
        var onsEntry: String? = null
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
                val rel = f.canonicalPath.removePrefix(rootPath).replace('\\', '/')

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
                    nameLower == "renpy.wasm" || nameLower == "renpy-pre.js" || nameLower == "renpy.js" -> {
                        hasRenpyWebHint = true
                    }
                    nameLower.endsWith(".rpa") || nameLower.endsWith(".rpyc") || nameLower.endsWith(".rpy") -> {
                        hasRenpyDesktopHint = true
                    }
                    nameLower == "nscript.dat" || nameLower == "0.utf" || nameLower == "00.utf" ||
                        nameLower == "en.file" || nameLower == "nscript.___" -> {
                        hasOnsHint = true
                        if (onsEntry == null) onsEntry = rel
                    }
                    nameLower == "arc.nsa" || nameLower == "arc.sar" ||
                        nameLower == "arc1.nsa" || nameLower == "onscript.cfg" -> {
                        hasOnsHint = true
                    }
                    nameLower.endsWith(".xp3") -> {
                        hasKirikiriHint = true
                    }
                }
            }
        }

        val bestIndex = indexCandidates.minByOrNull { it.second }?.first

        return when {
            bestIndex != null && hasRenpyWebHint -> DetectionResult(
                engine = VnEngine.RENPY,
                recommendedMode = VnLaunchMode.INTERNAL_WEB,
                entryRelativePath = bestIndex,
                detail = "Ren'Py Web/WASM — chạy trực tiếp trong HinaLauncher"
            )
            bestIndex != null -> DetectionResult(
                engine = VnEngine.WEB_HTML5,
                recommendedMode = VnLaunchMode.INTERNAL_WEB,
                entryRelativePath = bestIndex,
                detail = if (hasTyranoHint) {
                    "TyranoScript / HTML5 VN — chạy trực tiếp trong HinaLauncher"
                } else {
                    "HTML5 VN ($bestIndex) — chạy trực tiếp trong HinaLauncher"
                }
            )
            hasOnsHint -> DetectionResult(
                engine = VnEngine.ONSCRIPTER,
                recommendedMode = VnLaunchMode.EXTERNAL_APP,
                entryRelativePath = onsEntry,
                detail = "ONScripter / Ponscripter — mở qua app ngoài (hoặc chờ core native)"
            )
            hasRenpyDesktopHint -> DetectionResult(
                engine = VnEngine.RENPY,
                recommendedMode = VnLaunchMode.EXTERNAL_APP,
                entryRelativePath = null,
                detail = "Ren'Py desktop (.rpa/.rpyc) — dùng JoiPlay/Ren'Py plugin hoặc bản Ren'Py Web"
            )
            hasKirikiriHint -> DetectionResult(
                engine = VnEngine.KIRIKIRI,
                recommendedMode = VnLaunchMode.EXTERNAL_APP,
                entryRelativePath = null,
                detail = "Kirikiri / KAG (.xp3) — mở qua trình chạy hỗ trợ XP3"
            )
            else -> DetectionResult(
                engine = VnEngine.UNKNOWN,
                recommendedMode = VnLaunchMode.EXTERNAL_APP,
                entryRelativePath = null,
                detail = "Chưa khớp chữ ký engine phổ biến"
            )
        }
    }
}

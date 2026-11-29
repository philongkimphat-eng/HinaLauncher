package com.hinalauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal object SkinAndWorldManager {

    const val SKIN_PACK_NAME = "HinaCustomSkin.zip"

    private val MODERN_SKIN_NAMES = listOf(
        "alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"
    )

    fun skinFile(filesDir: File) = File(filesDir, "custom_skin.png")

    fun hasCustomSkin(filesDir: File): Boolean {
        val f = skinFile(filesDir)
        return f.exists() && f.length() > 0L
    }

    fun installSkinFromUri(context: Context, filesDir: File, uri: Uri): Bitmap {
        val rawBmp = context.contentResolver.openInputStream(uri)?.use { inp ->
            BitmapFactory.decodeStream(inp)
        } ?: throw IllegalArgumentException("Không đọc được ảnh skin từ bộ nhớ máy!")

        if (rawBmp.width < 32 || rawBmp.height < 16) {
            throw IllegalArgumentException("Ảnh quá nhỏ (${rawBmp.width}x${rawBmp.height}). Hãy chọn skin Minecraft (.png chuẩn 64x64 hoặc 64x32).")
        }

        val destSkin = skinFile(filesDir)
        FileOutputStream(destSkin).use { out ->
            rawBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }

        syncSkinForProfile(filesDir, destSkin, isModern = false)
        syncSkinForProfile(filesDir, destSkin, isModern = true)
        HinaLogger.log("SKIN", "Đã cài skin offline (${rawBmp.width}x${rawBmp.height}) cho cả 1.12.2 và 1.20.1.")
        return extractHeadBitmap(rawBmp, 96)
    }

    fun ensureSkinPackSynced(filesDir: File, versionId: String = "1.12.2") {
        val skin = skinFile(filesDir)
        if (!skin.exists() || skin.length() == 0L) return
        val isModern = GamePrep.isModernProfile(versionId)
        try {
            syncSkinForProfile(filesDir, skin, isModern)
        } catch (_: Exception) {}
    }

    fun resetSkin(filesDir: File) {
        skinFile(filesDir).delete()
        for (isModern in listOf(false, true)) {
            val baseDir = File(filesDir, if (isModern) "minecraft_fabric_1201" else "minecraft")
            File(baseDir, "resourcepacks/$SKIN_PACK_NAME").delete()
            setSkinPackInOptions(File(baseDir, "options.txt"), enabled = false, isModern = isModern)
        }
        HinaLogger.log("SKIN", "Đã khôi phục skin Steve mặc định.")
    }

    fun loadLobbyHeadBitmap(filesDir: File, outPx: Int = 96): Bitmap? {
        val f = skinFile(filesDir)
        if (!f.exists() || f.length() == 0L) return null
        return try {
            val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return null
            extractHeadBitmap(bmp, outPx)
        } catch (_: Exception) {
            null
        }
    }

    private fun syncSkinForProfile(filesDir: File, skinPng: File, isModern: Boolean) {
        val baseDir = File(filesDir, if (isModern) "minecraft_fabric_1201" else "minecraft")
        val packFile = File(baseDir, "resourcepacks/$SKIN_PACK_NAME")
        if (!packFile.exists() || packFile.length() == 0L || packFile.lastModified() < skinPng.lastModified()) {
            buildSkinResourcePack(baseDir, skinPng, isModern)
        }
        setSkinPackInOptions(File(baseDir, "options.txt"), enabled = true, isModern = isModern)
    }

    private fun extractHeadBitmap(skin: Bitmap, outSize: Int): Bitmap {
        val unit = (skin.width / 8).coerceAtLeast(1)
        val out = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint().apply {
            isFilterBitmap = false
            isAntiAlias = false
        }

        val faceBottom = (unit * 2).coerceAtMost(skin.height)
        val faceSrc = Rect(unit, unit, unit * 2, faceBottom)
        val dst = Rect(0, 0, outSize, outSize)
        canvas.drawBitmap(skin, faceSrc, dst, paint)

        if (skin.width >= unit * 6 && skin.height >= unit * 2) {
            val hatSrc = Rect(unit * 5, unit, unit * 6, unit * 2)
            canvas.drawBitmap(skin, hatSrc, dst, paint)
        }
        return out
    }

    private fun buildSkinResourcePack(baseDir: File, skinPng: File, isModern: Boolean) {
        val packsDir = File(baseDir, "resourcepacks").apply { mkdirs() }
        val packZip = File(packsDir, SKIN_PACK_NAME)
        val skinBytes = skinPng.readBytes()
        val packFmt = if (isModern) 15 else 3
        val mcmetaBytes = """{"pack":{"pack_format":$packFmt,"description":"HinaLauncher Offline Skin"}}""".toByteArray(Charsets.UTF_8)

        ZipOutputStream(FileOutputStream(packZip)).use { zos ->
            zos.putNextEntry(ZipEntry("pack.mcmeta"))
            zos.write(mcmetaBytes)
            zos.closeEntry()

            val paths = mutableListOf(
                "assets/minecraft/textures/entity/steve.png",
                "assets/minecraft/textures/entity/alex.png"
            )
            if (isModern) {
                for (name in MODERN_SKIN_NAMES) {
                    paths.add("assets/minecraft/textures/entity/player/wide/$name.png")
                    paths.add("assets/minecraft/textures/entity/player/slim/$name.png")
                }
            }
            for (entryPath in paths) {
                zos.putNextEntry(ZipEntry(entryPath))
                zos.write(skinBytes)
                zos.closeEntry()
            }
        }
    }

    private fun setSkinPackInOptions(optionsFile: File, enabled: Boolean, isModern: Boolean) {
        if (!enabled && !optionsFile.exists()) return
        optionsFile.parentFile?.mkdirs()
        val lines = if (optionsFile.exists()) {
            optionsFile.readLines().toMutableList()
        } else {
            mutableListOf()
        }

        val packEntry = if (isModern) "file/$SKIN_PACK_NAME" else SKIN_PACK_NAME
        val idx = lines.indexOfFirst { it.startsWith("resourcePacks:") }
        val arr = if (idx >= 0) {
            val rawJson = lines[idx].substringAfter("resourcePacks:").trim()
            try {
                JSONArray(rawJson)
            } catch (_: Exception) {
                JSONArray()
            }
        } else {
            JSONArray()
        }

        val cleaned = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val item = arr.optString(i, "")
            if (item.isNotBlank() && item != SKIN_PACK_NAME && item != "file/$SKIN_PACK_NAME") {
                cleaned.add(item)
            }
        }
        if (isModern && enabled && "vanilla" !in cleaned) {
            cleaned.add(0, "vanilla")
        }
        if (enabled) {
            cleaned.add(packEntry)
        }

        val newArr = JSONArray()
        for (item in cleaned) newArr.put(item)
        val newLine = "resourcePacks:$newArr"

        if (idx >= 0) {
            lines[idx] = newLine
        } else if (enabled) {
            lines.add(newLine)
        }

        if (lines.isNotEmpty()) {
            optionsFile.writeText(lines.joinToString("\n") + "\n")
        }
    }

    fun exportWorldToUri(
        context: Context,
        worldDir: File,
        destUri: Uri,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ): Int {
        if (!worldDir.exists() || !worldDir.isDirectory) {
            throw IOException("Không tìm thấy thư mục thế giới ${worldDir.name}")
        }
        val allFiles = worldDir.walkTopDown().filter { it.isFile }.toList()
        if (allFiles.isEmpty()) throw IOException("Thế giới ${worldDir.name} trống rỗng.")

        onStatus("Đang nén thế giới ${worldDir.name} (${allFiles.size} tệp)...")
        onProgress(5)

        val outStream = context.contentResolver.openOutputStream(destUri)
            ?: throw IOException("Không mở được tệp đích để lưu bản sao lưu.")

        val total = allFiles.size.coerceAtLeast(1)
        val buf = ByteArray(16384)
        ZipOutputStream(outStream).use { zos ->
            for ((idx, f) in allFiles.withIndex()) {
                val rel = f.relativeTo(worldDir).path.replace('\\', '/')
                zos.putNextEntry(ZipEntry("${worldDir.name}/$rel"))
                FileInputStream(f).use { inp ->
                    while (true) {
                        val n = inp.read(buf)
                        if (n == -1) break
                        zos.write(buf, 0, n)
                    }
                }
                zos.closeEntry()
                if (idx % 10 == 0 || idx == allFiles.lastIndex) {
                    onStatus("Đang sao lưu [${idx + 1}/${allFiles.size}]: ${f.name}")
                    onProgress(5 + ((idx + 1) * 95) / total)
                }
            }
        }
        HinaLogger.log("WORLD", "Đã sao lưu thế giới '${worldDir.name}' (${allFiles.size} tệp).")
        return allFiles.size
    }

    fun importWorldFromUri(
        context: Context,
        filesDir: File,
        srcUri: Uri,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit,
        isModern: Boolean = false
    ): Pair<String, Int> {
        val displayName = queryFileName(context, srcUri) ?: "ImportedWorld.zip"
        val cacheDir = File(filesDir, "cache").apply { mkdirs() }
        val tmpZip = File(cacheDir, "world_import.tmp")

        onStatus("Đang đọc gói thế giới $displayName...")
        onProgress(5)
        context.contentResolver.openInputStream(srcUri)?.use { inp ->
            FileOutputStream(tmpZip).use { out -> inp.copyTo(out) }
        } ?: throw IOException("Không đọc được tệp .zip từ bộ nhớ máy.")

        val zip = ZipFile(tmpZip)
        try {
            val entries = mutableListOf<ZipEntry>()
            val en = zip.entries()
            while (en.hasMoreElements()) entries.add(en.nextElement())

            val levelEntry = entries
                .filter { !it.isDirectory && it.name.replace('\\', '/').substringAfterLast('/').equals("level.dat", true) }
                .minByOrNull { it.name.length }
                ?: throw IllegalArgumentException("Tệp .zip này không phải bản đồ Minecraft hợp lệ (không thấy level.dat)!")

            val levelNorm = levelEntry.name.replace('\\', '/')
            val prefix = if (levelNorm.contains('/')) levelNorm.substringBeforeLast('/') + "/" else ""

            val rawFolderName = if (prefix.isNotEmpty()) {
                prefix.trimEnd('/').substringAfterLast('/')
            } else {
                displayName.substringBeforeLast('.')
            }
            val cleanBase = rawFolderName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "World" }

            val savesDir = ModManagerUi.savesDir(filesDir, isModern)
            var targetDir = File(savesDir, cleanBase)
            var suffix = 2
            while (targetDir.exists()) {
                targetDir = File(savesDir, "${cleanBase}_$suffix")
                suffix++
            }
            targetDir.mkdirs()

            val toExtract = entries.filter { !it.isDirectory && it.name.replace('\\', '/').startsWith(prefix) }
            val total = toExtract.size.coerceAtLeast(1)
            val baseCanon = targetDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
            var extracted = 0

            for ((idx, entry) in toExtract.withIndex()) {
                val rel = entry.name.replace('\\', '/').removePrefix(prefix).trimStart('/')
                if (rel.isEmpty() || rel.contains("..")) continue
                val dest = File(targetDir, rel)
                if (!dest.canonicalPath.startsWith(baseCanon)) continue
                dest.parentFile?.mkdirs()
                zip.getInputStream(entry).use { inp ->
                    FileOutputStream(dest).use { out -> inp.copyTo(out) }
                }
                extracted++
                if (idx % 12 == 0 || idx == toExtract.lastIndex) {
                    onStatus("Đang nhập thế giới [${idx + 1}/${toExtract.size}]: ${dest.name}")
                    onProgress(10 + ((idx + 1) * 90) / total)
                }
            }

            HinaLogger.log("WORLD", "Đã nhập thế giới '${targetDir.name}' ($extracted tệp).")
            return targetDir.name to extracted
        } finally {
            try { zip.close() } catch (_: Exception) {}
            if (tmpZip.exists()) tmpZip.delete()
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
}

package com.hinalauncher

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

internal object ForgeInstaller {
    const val FORGE_MC_VERSION = "1.12.2"
    const val FORGE_BUILD = "1.12.2-14.23.5.2860"
    const val FORGE_VERSION_ID = "1.12.2-forge-14.23.5.2860"

    private val INSTALLER_URLS = listOf(
        "https://maven.minecraftforge.net/net/minecraftforge/forge/$FORGE_BUILD/forge-$FORGE_BUILD-installer.jar",
        "https://bmclapi2.bangbang93.com/maven/net/minecraftforge/forge/$FORGE_BUILD/forge-$FORGE_BUILD-installer.jar"
    )

    fun isInstalled(filesDir: File): Boolean {
        val verDir = File(filesDir, "versions/$FORGE_VERSION_ID")
        val json = File(verDir, "$FORGE_VERSION_ID.json")
        val cp = File(verDir, "classpath.txt")
        if (!json.exists() || !cp.exists()) return false
        val lines = cp.readLines().filter { it.isNotBlank() }
        if (lines.size < 10) return false
        return lines.all { File(it).exists() }
    }

    fun installForge1122(
        filesDir: File,
        vanilla1122: McVersion,
        player: String,
        ramMb: Int,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ) {
        HinaLogger.log("FORGE", "===== Bắt đầu cài Forge $FORGE_BUILD =====")
        onStatus("Bước 1/3: Chuẩn bị lõi Minecraft 1.12.2 gốc...")
        onProgress(5)

        GamePrep.prepareAll(
            filesDir, vanilla1122, player, ramMb,
            onStatus = { msg -> onStatus("[1.12.2] $msg") },
            onProgress = { pct -> onProgress(5 + (pct * 35) / 100) }
        )

        val cacheDir = File(filesDir, "cache").apply { mkdirs() }
        val installerFile = File(cacheDir, "forge-$FORGE_BUILD-installer.jar")
        if (!installerFile.exists() || installerFile.length() < 100_000L) {
            onStatus("Bước 2/3: Đang tải bộ cài Forge $FORGE_BUILD...")
            onProgress(42)
            downloadFirstOk(INSTALLER_URLS, installerFile, -1L)
            HinaLogger.log("FORGE", "Đã tải xong installer (${installerFile.length() / 1024} KB).")
        }

        val libsDir = File(filesDir, "libraries").apply { mkdirs() }
        val forgeLibFiles = mutableListOf<File>()
        val forgeArtifactKeys = mutableSetOf<String>()
        lateinit var versionJson: JSONObject

        val zip = ZipFile(installerFile)
        try {
            val vjEntry = zip.getEntry("version.json")
                ?: throw IOException("Gói installer Forge thiếu version.json!")
            val vjText = zip.getInputStream(vjEntry).bufferedReader().use { it.readText() }
            versionJson = JSONObject(vjText)

            val libs: JSONArray = versionJson.optJSONArray("libraries") ?: JSONArray()
            val totalLibs = libs.length().coerceAtLeast(1)
            onStatus("Bước 3/3: Đang tải $totalLibs thư viện Forge...")
            HinaLogger.log("FORGE", "Phát hiện $totalLibs thư viện trong version.json.")

            for (i in 0 until libs.length()) {
                val lib = libs.getJSONObject(i)
                if (lib.has("clientreq") && !lib.optBoolean("clientreq", true)) continue

                val coord = lib.optString("name", "")
                val artifactObj = lib.optJSONObject("downloads")?.optJSONObject("artifact")
                val relPath = artifactObj?.optString("path", "")?.takeIf { it.isNotBlank() }
                    ?: mavenRelPath(coord)
                    ?: continue
                val expectedSize = artifactObj?.optLong("size", -1L) ?: -1L
                val dest = File(libsDir, relPath)
                dest.parentFile?.mkdirs()

                val shortName = dest.name
                val pct = 45 + ((i + 1) * 45) / totalLibs
                onProgress(pct)

                val alreadyOk = dest.exists() && dest.length() > 0L &&
                    (expectedSize <= 0L || dest.length() == expectedSize)

                if (!alreadyOk) {
                    val zipLibEntry = zip.getEntry("maven/$relPath")
                    if (zipLibEntry != null) {
                        onStatus("Giải nén Forge [${i + 1}/$totalLibs]: $shortName")
                        zip.getInputStream(zipLibEntry).use { inp ->
                            FileOutputStream(dest).use { out -> inp.copyTo(out) }
                        }
                        HinaLogger.log("FORGE", "Giải nén từ installer: $shortName")
                    } else {
                        onStatus("Tải thư viện Forge [${i + 1}/$totalLibs]: $shortName")
                        val urls = buildCandidateUrls(lib, artifactObj, relPath)
                        downloadFirstOk(urls, dest, expectedSize)
                        HinaLogger.log("FORGE", "Đã tải: $shortName")
                    }
                }

                forgeLibFiles.add(dest)
                artifactKey(libsDir, dest)?.let { forgeArtifactKeys.add(it) }
            }
        } finally {
            zip.close()
        }

        // Ghep assetIndex tu 1.12.2 goc vao Forge json de AssetDownloader & GameActivity dung chung
        val vanillaDir = File(filesDir, "versions/$FORGE_MC_VERSION")
        val vanillaJson = JSONObject(File(vanillaDir, "$FORGE_MC_VERSION.json").readText())
        if (!versionJson.has("assetIndex") && vanillaJson.has("assetIndex")) {
            versionJson.put("assetIndex", vanillaJson.getJSONObject("assetIndex"))
        }

        val forgeVerDir = File(filesDir, "versions/$FORGE_VERSION_ID").apply { mkdirs() }
        File(forgeVerDir, "$FORGE_VERSION_ID.json").writeText(versionJson.toString(2))

        // Ghep classpath: thu vien Forge truoc -> thu vien 1.12.2 goc (loai trung lap) + 1.12.2.jar
        val mergedCp = LinkedHashSet<String>()
        for (f in forgeLibFiles) {
            mergedCp.add(f.absolutePath)
        }
        val vanillaCpFile = File(vanillaDir, "classpath.txt")
        if (vanillaCpFile.exists()) {
            for (line in vanillaCpFile.readLines()) {
                val p = line.trim()
                if (p.isEmpty()) continue
                val key = artifactKey(libsDir, File(p))
                if (key != null && key in forgeArtifactKeys) continue
                mergedCp.add(p)
            }
        }
        val vanillaJar = File(vanillaDir, "$FORGE_MC_VERSION.jar")
        if (vanillaJar.exists()) mergedCp.add(vanillaJar.absolutePath)

        File(forgeVerDir, "classpath.txt").writeText(mergedCp.joinToString("\n"))

        // Tat man hinh tai da luong cua Forge de tranh crash GL4ES tren Android
        ensureSplashDisabled(File(filesDir, "minecraft"))

        onProgress(100)
        onStatus("Đã cài xong Forge $FORGE_BUILD!")
        HinaLogger.log("FORGE", "Hoàn tất cài Forge! Tổng classpath: ${mergedCp.size} tệp JAR.")
    }

    fun ensureSplashDisabled(gameDir: File) {
        try {
            val cfgDir = File(gameDir, "config").apply { mkdirs() }
            val splash = File(cfgDir, "splash.properties")
            val text = if (splash.exists()) {
                val raw = splash.readText()
                if (raw.contains("enabled=")) {
                    raw.replace(Regex("enabled\\s*=\\s*\\w+"), "enabled=false")
                } else {
                    "$raw\nenabled=false\n"
                }
            } else {
                "enabled=false\n"
            }
            splash.writeText(text)
        } catch (_: Exception) {}
    }

    private fun buildCandidateUrls(lib: JSONObject, artifactObj: JSONObject?, relPath: String): List<String> {
        val urls = LinkedHashSet<String>()
        val direct = artifactObj?.optString("url", "")?.trim().orEmpty()
        if (direct.isNotEmpty()) {
            if (direct.contains("files.minecraftforge.net/maven/")) {
                urls.add(direct.replace("files.minecraftforge.net/maven/", "maven.minecraftforge.net/"))
            }
            urls.add(direct)
        }
        val baseUrl = lib.optString("url", "").trim()
        if (baseUrl.isNotEmpty()) {
            val normalized = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            if (normalized.contains("files.minecraftforge.net/maven/")) {
                urls.add(normalized.replace("files.minecraftforge.net/maven/", "maven.minecraftforge.net/") + relPath)
            }
            urls.add(normalized + relPath)
        }
        urls.add("https://maven.minecraftforge.net/$relPath")
        urls.add("https://libraries.minecraft.net/$relPath")
        urls.add("https://repo1.maven.org/maven2/$relPath")
        urls.add("https://bmclapi2.bangbang93.com/maven/$relPath")
        return urls.toList()
    }

    private fun mavenRelPath(coord: String): String? {
        if (coord.isBlank()) return null
        var ext = "jar"
        var clean = coord.trim()
        if (clean.contains("@")) {
            ext = clean.substringAfter("@")
            clean = clean.substringBefore("@")
        }
        val p = clean.split(":")
        if (p.size < 3) return null
        val groupPath = p[0].replace('.', '/')
        val artifact = p[1]
        val version = p[2]
        val classifier = if (p.size >= 4 && p[3].isNotBlank()) "-${p[3]}" else ""
        return "$groupPath/$artifact/$version/$artifact-$version$classifier.$ext"
    }

    private fun artifactKey(libsDir: File, file: File): String? {
        val base = libsDir.absolutePath.trimEnd('/') + "/"
        val full = file.absolutePath
        if (!full.startsWith(base)) return null
        val parts = full.substring(base.length).split("/")
        if (parts.size < 3) return null
        return parts.dropLast(2).joinToString("/")
    }

    private fun downloadFirstOk(urls: List<String>, dest: File, expectedSize: Long) {
        var lastErr: Exception? = null
        for (urlStr in urls) {
            for (attempt in 1..2) {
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
                    if (written <= 0L) throw IOException("Empty file")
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
                } finally {
                    conn.disconnect()
                }
            }
        }
        throw lastErr ?: IOException("Không tải được ${dest.name}")
    }
}

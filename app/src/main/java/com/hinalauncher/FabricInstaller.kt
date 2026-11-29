package com.hinalauncher

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal object FabricInstaller {
    const val FABRIC_MC_VERSION = "1.20.1"
    const val FABRIC_VERSION_ID = "1.20.1-fabric"
    private const val FALLBACK_LOADER = "0.16.10"

    fun isInstalled(filesDir: File): Boolean {
        val verDir = File(filesDir, "versions/$FABRIC_VERSION_ID")
        val json = File(verDir, "$FABRIC_VERSION_ID.json")
        val cp = File(verDir, "classpath.txt")
        if (!json.exists() || !cp.exists()) return false
        val lines = cp.readLines().filter { it.isNotBlank() }
        if (lines.size < 10) return false
        return lines.all { File(it).exists() }
    }

    fun installFabric1201(
        filesDir: File,
        vanilla1201: McVersion,
        player: String,
        ramMb: Int,
        onStatus: (String) -> Unit,
        onProgress: (Int) -> Unit
    ) {
        HinaLogger.log("FABRIC", "===== Bắt đầu cài Fabric cho Minecraft $FABRIC_MC_VERSION =====")
        onStatus("Bước 1/3: Chuẩn bị lõi Minecraft $FABRIC_MC_VERSION gốc...")
        onProgress(5)

        GamePrep.prepareAll(
            filesDir, vanilla1201, player, ramMb,
            onStatus = { msg -> onStatus("[1.20.1] $msg") },
            onProgress = { pct -> onProgress(5 + (pct * 38) / 100) }
        )

        onStatus("Bước 2/3: Lấy thông tin Fabric Loader mới nhất...")
        onProgress(45)
        val loaderVer = fetchLatestStableLoader()
        HinaLogger.log("FABRIC", "Chọn Fabric Loader: $loaderVer")

        val profileUrl = "https://meta.fabricmc.net/v2/versions/loader/$FABRIC_MC_VERSION/$loaderVer/profile/json"
        val profileJson = JSONObject(httpGetText(profileUrl))
        val libs: JSONArray = profileJson.optJSONArray("libraries") ?: JSONArray()

        val libsDir = File(filesDir, "libraries").apply { mkdirs() }
        val fabricLibFiles = mutableListOf<File>()
        val fabricArtifactKeys = mutableSetOf<String>()
        val totalLibs = libs.length().coerceAtLeast(1)

        onStatus("Bước 3/3: Đang tải $totalLibs thư viện Fabric...")
        HinaLogger.log("FABRIC", "Phát hiện $totalLibs thư viện Fabric.")

        for (i in 0 until libs.length()) {
            val lib = libs.getJSONObject(i)
            val coord = lib.optString("name", "")
            val relPath = mavenRelPath(coord) ?: continue
            val dest = File(libsDir, relPath)
            dest.parentFile?.mkdirs()

            val pct = 48 + ((i + 1) * 46) / totalLibs
            onProgress(pct)

            if (!dest.exists() || dest.length() == 0L) {
                onStatus("Tải thư viện Fabric [${i + 1}/$totalLibs]: ${dest.name}")
                val urls = buildCandidateUrls(lib.optString("url", ""), relPath)
                downloadFirstOk(urls, dest)
                HinaLogger.log("FABRIC", "Đã tải: ${dest.name}")
            }

            fabricLibFiles.add(dest)
            artifactKey(libsDir, dest)?.let { fabricArtifactKeys.add(it) }
        }

        // Ghep assetIndex va javaVersion (17) tu 1.20.1 goc vao profile Fabric
        val vanillaDir = File(filesDir, "versions/$FABRIC_MC_VERSION")
        val vanillaJson = JSONObject(File(vanillaDir, "$FABRIC_MC_VERSION.json").readText())
        if (!profileJson.has("assetIndex") && vanillaJson.has("assetIndex")) {
            profileJson.put("assetIndex", vanillaJson.getJSONObject("assetIndex"))
        }
        if (vanillaJson.has("javaVersion")) {
            profileJson.put("javaVersion", vanillaJson.getJSONObject("javaVersion"))
        } else {
            profileJson.put("javaVersion", JSONObject().put("majorVersion", 17))
        }
        profileJson.put("id", FABRIC_VERSION_ID)
        profileJson.put("fabricLoaderVersion", loaderVer)

        val fabricVerDir = File(filesDir, "versions/$FABRIC_VERSION_ID").apply { mkdirs() }
        File(fabricVerDir, "$FABRIC_VERSION_ID.json").writeText(profileJson.toString(2))

        // Ghep classpath: thu vien Fabric truoc -> thu vien 1.20.1 goc (loai trung) -> 1.20.1.jar
        val mergedCp = LinkedHashSet<String>()
        for (f in fabricLibFiles) mergedCp.add(f.absolutePath)

        val vanillaCpFile = File(vanillaDir, "classpath.txt")
        if (vanillaCpFile.exists()) {
            for (line in vanillaCpFile.readLines()) {
                val p = line.trim()
                if (p.isEmpty()) continue
                val key = artifactKey(libsDir, File(p))
                if (key != null && key in fabricArtifactKeys) continue
                mergedCp.add(p)
            }
        }
        val vanillaJar = File(vanillaDir, "$FABRIC_MC_VERSION.jar")
        if (vanillaJar.exists()) mergedCp.add(vanillaJar.absolutePath)

        File(fabricVerDir, "classpath.txt").writeText(mergedCp.joinToString("\n"))

        // Tao thu muc choi tach biet cho Fabric 1.20.1
        val fabricGameDir = GamePrep.gameDirFor(filesDir, FABRIC_VERSION_ID)
        File(fabricGameDir, "mods").mkdirs()

        onProgress(100)
        onStatus("Đã cài xong Fabric $FABRIC_MC_VERSION (Loader $loaderVer)!")
        HinaLogger.log("FABRIC", "Hoàn tất cài Fabric $FABRIC_MC_VERSION! Classpath: ${mergedCp.size} JAR.")
    }

    private fun fetchLatestStableLoader(): String {
        return try {
            val arr = JSONArray(httpGetText("https://meta.fabricmc.net/v2/versions/loader/$FABRIC_MC_VERSION"))
            for (i in 0 until arr.length()) {
                val loader = arr.getJSONObject(i).optJSONObject("loader") ?: continue
                if (loader.optBoolean("stable", false)) {
                    val v = loader.optString("version", "")
                    if (v.isNotBlank()) return v
                }
            }
            arr.optJSONObject(0)?.optJSONObject("loader")?.optString("version", FALLBACK_LOADER)
                ?.takeIf { it.isNotBlank() } ?: FALLBACK_LOADER
        } catch (_: Exception) {
            FALLBACK_LOADER
        }
    }

    private fun buildCandidateUrls(baseUrl: String, relPath: String): List<String> {
        val urls = LinkedHashSet<String>()
        val cleanBase = baseUrl.trim()
        if (cleanBase.isNotEmpty()) {
            val norm = if (cleanBase.endsWith("/")) cleanBase else "$cleanBase/"
            urls.add(norm + relPath)
        }
        urls.add("https://maven.fabricmc.net/$relPath")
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

    private fun httpGetText(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "HinaLauncher/3.0")
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFirstOk(urls: List<String>, dest: File) {
        var lastErr: Exception? = null
        for (urlStr in urls) {
            for (attempt in 1..2) {
                val tmp = File(dest.parentFile, "${dest.name}.tmp")
                val conn = URL(urlStr).openConnection() as HttpURLConnection
                conn.setRequestProperty("User-Agent", "HinaLauncher/3.0")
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

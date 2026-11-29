package com.hinalauncher

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

internal object ModrinthBrowserUi {

    private data class ModHit(
        val projectId: String,
        val slug: String,
        val title: String,
        val description: String,
        val author: String,
        val downloads: Long
    )

    private data class InstallSummary(
        val mainFile: String,
        val depCount: Int
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    fun show(
        ctx: Context,
        filesDir: File,
        onModInstalled: () -> Unit,
        onDismissed: () -> Unit
    ) {
        lateinit var dialog: AlertDialog
        val listBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val statusLabel = ModManagerUi.makeLabel(ctx, "Đang tải top mod Forge 1.12.2 từ Modrinth...", 11.5f, "#BAE6FD")
        var busyDownloading = false
        val installedProjectIds = mutableSetOf<String>()

        val searchInput = EditText(ctx).apply {
            hint = "Tìm mod 1.12.2 (vd: jei, xaero, pixelmon...)"
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = ModManagerUi.boxBg(ctx, "#99070C16", 9f, "#7394A3B8")
            setPadding(px(ctx, 10), px(ctx, 7), px(ctx, 10), px(ctx, 7))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(0, px(ctx, 36), 1f).apply { marginEnd = px(ctx, 6) }
        }

        fun renderHits(hits: List<ModHit>) {
            listBox.removeAllViews()
            if (hits.isEmpty()) {
                listBox.addView(
                    ModManagerUi.makeLabel(
                        ctx,
                        "Không tìm thấy mod Forge 1.12.2 nào khớp từ khóa này.",
                        12f,
                        "#CBD5E1"
                    ).apply { setPadding(px(ctx, 4), px(ctx, 14), px(ctx, 4), px(ctx, 14)) }
                )
                return
            }

            for (hit in hits) {
                val isDone = hit.projectId in installedProjectIds
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ModManagerUi.boxBg(
                        ctx,
                        if (isDone) "#CC0F291E" else "#B3131C2B",
                        10f,
                        if (isDone) "#804ADE80" else "#5564748B"
                    )
                    setPadding(px(ctx, 10), px(ctx, 7), px(ctx, 8), px(ctx, 7))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = px(ctx, 6) }
                }

                val infoCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(ModManagerUi.makeLabel(ctx, hit.title, 12.5f, "#FFFFFF", true).apply { maxLines = 1 })
                    addView(
                        ModManagerUi.makeLabel(
                            ctx,
                            "⬇ ${formatDownloads(hit.downloads)}  •${hit.author}",
                            10f,
                            "#86EFAC"
                        ).apply { maxLines = 1 }
                    )
                    if (hit.description.isNotBlank()) {
                        addView(
                            ModManagerUi.makeLabel(ctx, hit.description, 10.5f, "#CBD5E1").apply {
                                maxLines = 1
                            }
                        )
                    }
                }
                row.addView(infoCol)

                lateinit var dlBtn: Button
                dlBtn = Button(ctx).apply {
                    text = if (isDone) "ĐÃ TẢI ✓" else "TẢI"
                    textSize = 10.5f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    background = ModManagerUi.boxBg(
                        ctx,
                        if (isDone) "#166534" else "#0369A1",
                        8f,
                        if (isDone) "#4ADE80" else "#38BDF8"
                    )
                    backgroundTintList = null
                    minWidth = 0
                    minimumWidth = 0
                    setPadding(px(ctx, 10), 0, px(ctx, 10), 0)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(ctx, 32))
                        .apply { marginStart = px(ctx, 6) }
                    setOnClickListener {
                        if (busyDownloading) {
                            Toast.makeText(ctx, "Đợi tải xong mod hiện tại đã nhé!", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        busyDownloading = true
                        dlBtn.isEnabled = false
                        dlBtn.text = "..."
                        statusLabel.text = "Đang tìm bản Forge 1.12.2 cho ${hit.title}..."

                        Thread {
                            try {
                                val summary = downloadProjectWithDeps(
                                    filesDir = filesDir,
                                    projectId = hit.projectId,
                                    projectTitle = hit.title,
                                    onStatus = { msg ->
                                        mainHandler.post {
                                            if (dialog.isShowing) statusLabel.text = msg
                                        }
                                    }
                                )
                                installedProjectIds.add(hit.projectId)
                                mainHandler.post {
                                    busyDownloading = false
                                    if (dialog.isShowing) {
                                        dlBtn.text = "ĐÃ TẢI ✓"
                                        dlBtn.background = ModManagerUi.boxBg(ctx, "#166534", 8f, "#4ADE80")
                                        dlBtn.isEnabled = true
                                        val depNote = if (summary.depCount > 0) " (+${summary.depCount} mod phụ)" else ""
                                        statusLabel.text = "Đã cài: ${summary.mainFile}$depNote"
                                    }
                                    onModInstalled()
                                }
                            } catch (e: Exception) {
                                HinaLogger.log("MODRINTH", "Lỗi tải ${hit.title}:${e.message}")
                                mainHandler.post {
                                    busyDownloading = false
                                    if (dialog.isShowing) {
                                        dlBtn.text = "THỬ LẠI"
                                        dlBtn.isEnabled = true
                                        statusLabel.text = "Lỗi tải ${hit.title}:${e.message}"
                                    }
                                }
                            }
                        }.start()
                    }
                }
                row.addView(dlBtn)
                listBox.addView(row)
            }
        }

        fun runSearch(query: String) {
            statusLabel.text = if (query.isBlank()) {
                "Đang tải danh sách mod Forge 1.12.2 phổ biến..."
            } else {
                "Đang tìm \"$query\" (chỉ lọc 1.12.2 Forge)..."
            }
            listBox.removeAllViews()
            Thread {
                try {
                    val hits = searchMods1122(query)
                    mainHandler.post {
                        if (!dialog.isShowing) return@post
                        statusLabel.text = "Tìm thấy ${hits.size} mod chuẩn Forge 1.12.2 • Tự tải kèm mod phụ"
                        renderHits(hits)
                    }
                } catch (e: Exception) {
                    HinaLogger.log("MODRINTH", "Lỗi tìm kiếm: ${e.message}")
                    mainHandler.post {
                        if (!dialog.isShowing) return@post
                        statusLabel.text = "Lỗi kết nối Modrinth: ${e.message}"
                    }
                }
            }.start()
        }

        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                runSearch(searchInput.text.toString())
                true
            } else {
                false
            }
        }

        val quickTags = listOf("JEI", "Xaero", "JourneyMap", "Waystones", "Iron Chests", "AppleSkin", "Pixelmon", "Biomes")
        val quickRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (tag in quickTags) {
            quickRow.addView(TextView(ctx).apply {
                text = tag
                textSize = 10.5f
                setTextColor(Color.parseColor("#E2E8F0"))
                setTypeface(null, Typeface.BOLD)
                background = ModManagerUi.boxBg(ctx, "#B31E293B", 8f, "#664ADE80")
                setPadding(px(ctx, 9), px(ctx, 4), px(ctx, 9), px(ctx, 4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = px(ctx, 5) }
                setOnClickListener {
                    searchInput.setText(tag)
                    runSearch(tag)
                }
            })
        }

        val root = ModManagerUi.dialogShell(ctx, "KHO TẢI MOD MODRINTH • 1.12.2 FORGE", "#4ADE80").apply {
            val searchRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 6) }
                addView(searchInput)
                addView(ModManagerUi.actionBtn(ctx, "TÌM", "#2E7D32", "#4ADE80") {
                    runSearch(searchInput.text.toString())
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(ctx, 36))
                })
            }
            addView(searchRow)

            addView(HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(ctx, 6) }
                addView(quickRow)
            })

            addView(statusLabel.apply {
                maxLines = 1
                setPadding(0, 0, 0, px(ctx, 6))
            })

            addView(ScrollView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 155))
                addView(listBox)
            })

            addView(ModManagerUi.actionBtn(ctx, "ĐÓNG", "#334155", "#94A3B8") {
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(ctx, 34))
                    .apply { topMargin = px(ctx, 8) }
            })
        }

        dialog = ModManagerUi.showStyledDialog(ctx, root)
        dialog.setOnDismissListener { onDismissed() }
        runSearch("")
    }

    private fun searchMods1122(query: String): List<ModHit> {
        val facets = URLEncoder.encode(
            "[[\"project_type:mod\"],[\"versions:1.12.2\"],[\"categories:forge\"]]",
            "UTF-8"
        )
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val url = "https://api.modrinth.com/v2/search?query=$q&facets=$facets&limit=20&index=downloads"
        val json = JSONObject(httpGetText(url))
        val hitsArr = json.optJSONArray("hits") ?: JSONArray()
        val out = mutableListOf<ModHit>()
        for (i in 0 until hitsArr.length()) {
            val h = hitsArr.getJSONObject(i)
            out.add(
                ModHit(
                    projectId = h.optString("project_id", ""),
                    slug = h.optString("slug", ""),
                    title = h.optString("title", "Unknown"),
                    description = h.optString("description", ""),
                    author = h.optString("author", ""),
                    downloads = h.optLong("downloads", 0L)
                )
            )
        }
        return out
    }

    private fun downloadProjectWithDeps(
        filesDir: File,
        projectId: String,
        projectTitle: String,
        onStatus: (String) -> Unit
    ): InstallSummary {
        val modsDir = ModManagerUi.modsDir(filesDir)
        val visitedProjects = mutableSetOf<String>()
        val visitedVersions = mutableSetOf<String>()
        val mainVer = fetchBestVersion1122(projectId)
            ?: throw IOException("Không có file .jar tương thích Forge 1.12.2!")

        visitedProjects.add(projectId)
        mainVer.optNonNullString("id")?.let { visitedVersions.add(it) }

        val mainFile = downloadVersionJar(mainVer, modsDir, projectTitle, onStatus)
        val depCount = installRequiredDependencies(mainVer, modsDir, visitedProjects, visitedVersions, 1, onStatus)
        return InstallSummary(mainFile, depCount)
    }

    private fun installRequiredDependencies(
        versionObj: JSONObject,
        modsDir: File,
        visitedProjects: MutableSet<String>,
        visitedVersions: MutableSet<String>,
        depth: Int,
        onStatus: (String) -> Unit
    ): Int {
        if (depth > 3) return 0
        val deps = versionObj.optJSONArray("dependencies") ?: return 0
        var count = 0

        for (i in 0 until deps.length()) {
            val dep = deps.getJSONObject(i)
            if (!dep.optString("dependency_type", "").equals("required", ignoreCase = true)) continue

            val depVerId = dep.optNonNullString("version_id")
            val depProjId = dep.optNonNullString("project_id")

            if (depVerId != null && depVerId in visitedVersions) continue
            if (depProjId != null && depProjId in visitedProjects) continue

            val resolvedVer: JSONObject? = try {
                if (depVerId != null) {
                    JSONObject(httpGetText("https://api.modrinth.com/v2/version/$depVerId"))
                } else if (depProjId != null) {
                    fetchBestVersion1122(depProjId)
                } else {
                    null
                }
            } catch (e: Exception) {
                HinaLogger.log("MODRINTH", "Không tra được mod phụ ($depProjId/$depVerId):${e.message}")
                null
            }

            if (resolvedVer == null) continue
            resolvedVer.optNonNullString("id")?.let { visitedVersions.add(it) }
            resolvedVer.optNonNullString("project_id")?.let { visitedProjects.add(it) }

            try {
                val depName = resolvedVer.optNonNullString("name") ?: "Mod phụ"
                downloadVersionJar(resolvedVer, modsDir, "Mod phụ: $depName", onStatus)
                count++
                count += installRequiredDependencies(resolvedVer, modsDir, visitedProjects, visitedVersions, depth + 1, onStatus)
            } catch (e: Exception) {
                HinaLogger.log("MODRINTH", "Lỗi tải mod phụ: ${e.message}")
            }
        }
        return count
    }

    private fun fetchBestVersion1122(projectId: String): JSONObject? {
        val loaders = URLEncoder.encode("[\"forge\"]", "UTF-8")
        val gv = URLEncoder.encode("[\"1.12.2\"]", "UTF-8")
        val url = "https://api.modrinth.com/v2/project/$projectId/version?loaders=$loaders&game_versions=$gv"
        val arr = JSONArray(httpGetText(url))
        if (arr.length() == 0) return null
        for (i in 0 until arr.length()) {
            val v = arr.getJSONObject(i)
            if (v.optString("version_type", "").equals("release", ignoreCase = true)) {
                return v
            }
        }
        return arr.getJSONObject(0)
    }

    private fun downloadVersionJar(
        versionObj: JSONObject,
        modsDir: File,
        label: String,
        onStatus: (String) -> Unit
    ): String {
        val files = versionObj.optJSONArray("files") ?: throw IOException("Phiên bản không có tệp tải.")
        var chosen: JSONObject? = null
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            val fn = f.optString("filename", "")
            if (fn.endsWith(".jar", true) && f.optBoolean("primary", false)) {
                chosen = f
                break
            }
        }
        if (chosen == null) {
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                if (f.optString("filename", "").endsWith(".jar", true)) {
                    chosen = f
                    break
                }
            }
        }
        val targetFileObj = chosen ?: throw IOException("Không tìm thấy tệp .jar trong phiên bản này.")
        val rawName = targetFileObj.optString("filename", "mod.jar").replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val dlUrl = targetFileObj.optString("url", "")
        val expectedSize = targetFileObj.optLong("size", -1L)
        if (dlUrl.isBlank()) throw IOException("Thiếu đường dẫn tải cho $rawName")

        val dest = File(modsDir, rawName)
        if (dest.exists() && dest.length() > 0L && (expectedSize <= 0L || dest.length() == expectedSize)) {
            onStatus("Đã có sẵn: $rawName")
            return rawName
        }

        onStatus("Đang tải $label ($rawName)...")
        downloadFile(dlUrl, dest, expectedSize)
        HinaLogger.log("MODRINTH", "Đã tải thành công: $rawName")
        return rawName
    }

    private fun httpGetText(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "HinaLauncher/2.0 (Android)")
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

    private fun downloadFile(urlStr: String, dest: File, expectedSize: Long) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "HinaLauncher/2.0 (Android)")
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000
        conn.readTimeout = 45000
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
            if (written <= 0L) throw IOException("Tệp rỗng")
            if (expectedSize > 0L && written != expectedSize) {
                throw IOException("Kích thước tệp không khớp ($written != $expectedSize)")
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            if (tmp.exists()) tmp.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun JSONObject.optNonNullString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
    }

    private fun formatDownloads(n: Long): String {
        return when {
            n >= 1_000_000L -> String.format(Locale.US, "%.1fM", n / 1_000_000.0)
            n >= 1_000L -> String.format(Locale.US, "%.1fK", n / 1_000.0)
            else -> n.toString()
        }
    }

    private fun px(ctx: Context, dp: Int) = (dp * ctx.resources.displayMetrics.density).toInt()
}

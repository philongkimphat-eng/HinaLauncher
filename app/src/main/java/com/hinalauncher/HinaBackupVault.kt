package com.hinalauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal data class BackupOptions(
    val includePrefs: Boolean = true,
    val includeConfigsAndAvatars: Boolean = true,
    val includeMods: Boolean = false,
    val includeSaves: Boolean = false
)

internal data class HinaAccountSession(
    val username: String,
    val userId: String,
    val accessToken: String,
    val refreshToken: String,
    val lastSyncTime: Long
)

internal object HinaAnim {
    fun attachPressBounce(view: View, pressedScale: Float = 0.93f) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(90L)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(OvershootInterpolator(2.2f))
                        .start()
                }
            }
            false
        }
    }
}

internal object HinaBackupVault {
    // Co the dien san URL/Key Supabase tai day hoac nhap truc tiep trong Cai dat Cloud trong app
    private const val DEFAULT_SUPABASE_URL = ""
    private const val DEFAULT_SUPABASE_ANON_KEY = ""
    private const val CLOUD_BUCKET = "hina-backups"
    private const val ACCOUNT_PREFS = "hina_account_prefs"

    private val MAGIC = byteArrayOf('H'.code.toByte(), 'B'.code.toByte(), 'A'.code.toByte(), 'K'.code.toByte(), 1)
    private const val PBKDF2_ITER = 65536
    private const val CLOUD_MAX_BYTES = 45L * 1024L * 1024L

    fun getSupabaseUrl(ctx: Context): String {
        val sp = ctx.getSharedPreferences(ACCOUNT_PREFS, Context.MODE_PRIVATE)
        return sp.getString("supabase_url", DEFAULT_SUPABASE_URL)?.trim()?.trimEnd('/') ?: ""
    }

    fun getSupabaseAnonKey(ctx: Context): String {
        val sp = ctx.getSharedPreferences(ACCOUNT_PREFS, Context.MODE_PRIVATE)
        return sp.getString("supabase_anon_key", DEFAULT_SUPABASE_ANON_KEY)?.trim() ?: ""
    }

    fun saveSupabaseConfig(ctx: Context, url: String, anonKey: String) {
        ctx.getSharedPreferences(ACCOUNT_PREFS, Context.MODE_PRIVATE).edit()
            .putString("supabase_url", url.trim().trimEnd('/'))
            .putString("supabase_anon_key", anonKey.trim())
            .apply()
    }

    fun hasCloudConfig(ctx: Context): Boolean {
        return getSupabaseUrl(ctx).startsWith("http") && getSupabaseAnonKey(ctx).length > 20
    }

    fun getSession(ctx: Context): HinaAccountSession? {
        val sp = ctx.getSharedPreferences(ACCOUNT_PREFS, Context.MODE_PRIVATE)
        val user = sp.getString("username", null) ?: return null
        val uid = sp.getString("user_id", null) ?: return null
        val token = sp.getString("access_token", null) ?: return null
        val refresh = sp.getString("refresh_token", "") ?: ""
        val syncTs = sp.getLong("last_sync_time", 0L)
        return HinaAccountSession(user, uid, token, refresh, syncTs)
    }

    fun saveSession(ctx: Context, session: HinaAccountSession) {
        ctx.getSharedPreferences(ACCOUNT_PREFS, Context.MODE_PRIVATE).edit()
            .putString("username", session.username)
            .putString("user_id", session.userId)
            .putString("access_token", session.accessToken)
            .putString("refresh_token", session.refreshToken)
            .putLong("last_sync_time", session.lastSyncTime)
            .apply()
    }

    fun logout(ctx: Context) {
        ctx.getSharedPreferences(ACCOUNT_PREFS, Context.MODE_PRIVATE).edit()
            .remove("username")
            .remove("user_id")
            .remove("access_token")
            .remove("refresh_token")
            .remove("last_sync_time")
            .apply()
    }

    fun sanitizeUsername(raw: String): String {
        return raw.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9._-]"), "")
    }

    // =========================================================================
    // MA HOA AES-256-GCM + NEN DU LIEU (.hinabak)
    // =========================================================================
    fun createEncryptedBackupBytes(
        ctx: Context,
        password: String,
        opts: BackupOptions,
        maxSizeBytes: Long = Long.MAX_VALUE,
        onStatus: (String) -> Unit = {}
    ): ByteArray {
        require(password.length >= 4) { "Mật khẩu phải có ít nhất 4 ký tự!" }
        onStatus("Đang thu thập & nén dữ liệu...")

        val zipBaos = ByteArrayOutputStream()
        var fileCount = 0
        ZipOutputStream(zipBaos).use { zos ->
            if (opts.includePrefs) {
                val prefsJson = dumpAllPreferences(ctx).toString()
                zos.putNextEntry(ZipEntry("prefs_backup.json"))
                zos.write(prefsJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                fileCount++
            }

            val gameDirs = ctx.filesDir.listFiles { f ->
                f.isDirectory && f.name.lowercase(Locale.US).startsWith("minecraft")
            } ?: emptyArray()

            for (gDir in gameDirs) {
                val rootName = gDir.name
                if (opts.includeConfigsAndAvatars) {
                    addSingleFileIfExists(zos, File(gDir, "options.txt"), "files/$rootName/options.txt") { fileCount++ }
                    addSingleFileIfExists(zos, File(gDir, "servers.dat"), "files/$rootName/servers.dat") { fileCount++ }
                    addFolderRecursive(zos, File(gDir, "config"), "files/$rootName/config", maxSizeBytes, zipBaos) { fileCount++ }
                    addFolderRecursive(zos, File(gDir, "figura"), "files/$rootName/figura", maxSizeBytes, zipBaos) { fileCount++ }
                    addFolderRecursive(zos, File(gDir, "player_models"), "files/$rootName/player_models", maxSizeBytes, zipBaos) { fileCount++ }
                }
                if (opts.includeMods) {
                    addFolderRecursive(zos, File(gDir, "mods"), "files/$rootName/mods", maxSizeBytes, zipBaos) { fileCount++ }
                }
                if (opts.includeSaves) {
                    addFolderRecursive(zos, File(gDir, "saves"), "files/$rootName/saves", maxSizeBytes, zipBaos) { fileCount++ }
                    addFolderRecursive(zos, File(gDir, "schematics"), "files/$rootName/schematics", maxSizeBytes, zipBaos) { fileCount++ }
                }
            }
        }

        val plainZip = zipBaos.toByteArray()
        if (plainZip.size.toLong() > maxSizeBytes) {
            val mb = plainZip.size / 1048576.0
            throw IllegalStateException(
                String.format(Locale.US, "Gói dữ liệu nặng %.1f MB (vượt giới hạn Cloud 45 MB). Hãy bỏ tích Mods/Saves hoặc dùng Két sắt nội bộ!", mb)
            )
        }

        onStatus("Đang mã hóa AES-256 ($fileCount mục)...")
        return encryptBytes(plainZip, password)
    }

    fun restoreEncryptedBackupBytes(
        ctx: Context,
        encryptedData: ByteArray,
        password: String,
        onStatus: (String) -> Unit = {}
    ): Int {
        require(password.length >= 4) { "Vui lòng nhập mật khẩu giải mã!" }
        onStatus("Đang kiểm tra mật khẩu & giải mã...")
        val plainZip = decryptBytes(encryptedData, password)

        onStatus("Đang khôi phục dữ liệu vào HinaLauncher...")
        var restored = 0
        val filesCanon = ctx.filesDir.canonicalPath
        val buf = ByteArray(16384)

        ZipInputStream(ByteArrayInputStream(plainZip)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.trimStart('/')
                if (name == "prefs_backup.json" && !entry.isDirectory) {
                    val raw = zis.readBytes().toString(Charsets.UTF_8)
                    restoreAllPreferences(ctx, JSONObject(raw))
                    restored++
                } else if (name.startsWith("files/") && !entry.isDirectory) {
                    val rel = name.removePrefix("files/")
                    val out = File(ctx.filesDir, rel)
                    val canon = out.canonicalPath
                    if (canon == filesCanon || canon.startsWith(filesCanon + File.separator)) {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { fos ->
                            while (true) {
                                val r = zis.read(buf)
                                if (r == -1) break
                                fos.write(buf, 0, r)
                            }
                        }
                        restored++
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return restored
    }

    private fun addSingleFileIfExists(zos: ZipOutputStream, file: File, entryPath: String, onAdd: () -> Unit) {
        if (!file.exists() || !file.isFile) return
        zos.putNextEntry(ZipEntry(entryPath))
        FileInputStream(file).use { it.copyTo(zos) }
        zos.closeEntry()
        onAdd()
    }

    private fun addFolderRecursive(
        zos: ZipOutputStream,
        dir: File,
        prefix: String,
        maxBytes: Long,
        baos: ByteArrayOutputStream,
        onAdd: () -> Unit
    ) {
        if (!dir.exists() || !dir.isDirectory) return
        val basePath = dir.absolutePath
        dir.walkTopDown().forEach { f ->
            if (f.isFile) {
                val rel = f.absolutePath.removePrefix(basePath).trimStart(File.separatorChar).replace(File.separatorChar, '/')
                if (rel.isNotEmpty() && !rel.endsWith(".lock")) {
                    zos.putNextEntry(ZipEntry("$prefix/$rel"))
                    FileInputStream(f).use { it.copyTo(zos) }
                    zos.closeEntry()
                    onAdd()
                    if (baos.size().toLong() > maxBytes + 2_000_000L) {
                        throw IllegalStateException("Gói sao lưu vượt quá giới hạn dung lượng Cloud (45 MB)!")
                    }
                }
            }
        }
    }

    private fun dumpAllPreferences(ctx: Context): JSONObject {
        val root = JSONObject()
        val prefsDir = File(ctx.applicationInfo.dataDir, "shared_prefs")
        val xmlFiles = prefsDir.listFiles { f -> f.isFile && f.name.endsWith(".xml") } ?: emptyArray()
        for (xf in xmlFiles) {
            val prefName = xf.name.removeSuffix(".xml")
            if (prefName == ACCOUNT_PREFS || prefName.startsWith("WebView")) continue
            val sp = ctx.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val entriesObj = JSONObject()
            for ((k, v) in sp.all) {
                if (v == null) continue
                val item = JSONObject()
                when (v) {
                    is String -> { item.put("t", "S"); item.put("v", v) }
                    is Int -> { item.put("t", "I"); item.put("v", v) }
                    is Long -> { item.put("t", "L"); item.put("v", v) }
                    is Float -> { item.put("t", "F"); item.put("v", v.toDouble()) }
                    is Boolean -> { item.put("t", "B"); item.put("v", v) }
                    is Set<*> -> {
                        val arr = JSONArray()
                        v.forEach { elem -> if (elem is String) arr.put(elem) }
                        item.put("t", "SS")
                        item.put("v", arr)
                    }
                }
                if (item.has("t")) entriesObj.put(k, item)
            }
            if (entriesObj.length() > 0) root.put(prefName, entriesObj)
        }
        return root
    }

    private fun restoreAllPreferences(ctx: Context, root: JSONObject) {
        val names = root.keys()
        while (names.hasNext()) {
            val prefName = names.next()
            if (prefName == ACCOUNT_PREFS) continue
            val entriesObj = root.optJSONObject(prefName) ?: continue
            val editor = ctx.getSharedPreferences(prefName, Context.MODE_PRIVATE).edit()
            editor.clear()
            val keys = entriesObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val item = entriesObj.optJSONObject(k) ?: continue
                when (item.optString("t")) {
                    "S" -> editor.putString(k, item.optString("v"))
                    "I" -> editor.putInt(k, item.optInt("v"))
                    "L" -> editor.putLong(k, item.optLong("v"))
                    "F" -> editor.putFloat(k, item.optDouble("v").toFloat())
                    "B" -> editor.putBoolean(k, item.optBoolean("v"))
                    "SS" -> {
                        val arr = item.optJSONArray("v") ?: JSONArray()
                        val set = LinkedHashSet<String>()
                        for (i in 0 until arr.length()) set.add(arr.optString(i))
                        editor.putStringSet(k, set)
                    }
                }
            }
            editor.commit()
        }
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITER, 256)
        val secret = factory.generateSecret(spec).encoded
        return SecretKeySpec(secret, "AES")
    }

    private fun encryptBytes(plain: ByteArray, password: String): ByteArray {
        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val cipherBytes = cipher.doFinal(plain)

        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { dos ->
            dos.write(MAGIC)
            dos.write(salt)
            dos.write(iv)
            dos.writeInt(cipherBytes.size)
            dos.write(cipherBytes)
        }
        return baos.toByteArray()
    }

    private fun decryptBytes(encrypted: ByteArray, password: String): ByteArray {
        DataInputStream(ByteArrayInputStream(encrypted)).use { dis ->
            val hdr = ByteArray(MAGIC.size)
            dis.readFully(hdr)
            if (!hdr.contentEquals(MAGIC)) {
                throw IllegalArgumentException("Tệp không phải định dạng két sắt Hina (.hinabak)!")
            }
            val salt = ByteArray(16).also { dis.readFully(it) }
            val iv = ByteArray(12).also { dis.readFully(it) }
            val len = dis.readInt()
            if (len <= 0 || len > 500_000_000) throw IllegalArgumentException("Tệp sao lưu bị hỏng!")
            val cipherBytes = ByteArray(len).also { dis.readFully(it) }
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return try {
                cipher.doFinal(cipherBytes)
            } catch (_: AEADBadTagException) {
                throw IllegalArgumentException("Sai mật khẩu giải mã hoặc tệp đã bị thay đổi!")
            }
        }
    }

    // =========================================================================
    // HINA CLOUD (SUPABASE AUTH + STORAGE REST API)
    // =========================================================================
    fun cloudLoginOrRegister(
        ctx: Context,
        rawUsername: String,
        password: String,
        isRegister: Boolean
    ): HinaAccountSession {
        val baseUrl = getSupabaseUrl(ctx)
        val anonKey = getSupabaseAnonKey(ctx)
        if (!baseUrl.startsWith("http") || anonKey.length <= 20) {
            throw IllegalStateException("Chưa cấu hình máy chủ Hina Cloud (Supabase URL & Anon Key)!")
        }
        val cleanUser = sanitizeUsername(rawUsername)
        require(cleanUser.length >= 3) { "Tên tài khoản phải dài ít nhất 3 ký tự (chữ/số)!" }
        require(password.length >= 6) { "Mật khẩu Hina Cloud cần tối thiểu 6 ký tự!" }

        val email = "$cleanUser@hinalauncher.app"
        val endpoint = if (isRegister) "$baseUrl/auth/v1/signup" else "$baseUrl/auth/v1/token?grant_type=password"
        val body = JSONObject()
            .put("email", email)
            .put("password", password)
            .toString()

        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("apikey", anonKey)
        conn.setRequestProperty("Content-Type", "application/json")
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val errObj = try { JSONObject(respText) } catch (_: Exception) { null }
                val msg = errObj?.optString("msg")?.ifBlank { null }
                    ?: errObj?.optString("error_description")?.ifBlank { null }
                    ?: errObj?.optString("message")?.ifBlank { null }
                    ?: "HTTP $code"
                throw IllegalStateException("Lỗi đăng nhập Cloud: $msg")
            }
            val json = JSONObject(respText)
            val accessToken = json.optString("access_token", "")
            val refreshToken = json.optString("refresh_token", "")
            val uid = json.optJSONObject("user")?.optString("id", "") ?: ""
            if (accessToken.isBlank() || uid.isBlank()) {
                throw IllegalStateException(
                    "Đăng ký xong nhưng chưa có phiên đăng nhập. Hãy tắt mục 'Confirm email' trong Supabase Auth!"
                )
            }
            val session = HinaAccountSession(cleanUser, uid, accessToken, refreshToken, 0L)
            saveSession(ctx, session)
            return session
        } finally {
            conn.disconnect()
        }
    }

    private fun refreshCloudSession(ctx: Context, current: HinaAccountSession): HinaAccountSession {
        if (current.refreshToken.isBlank()) return current
        val baseUrl = getSupabaseUrl(ctx)
        val anonKey = getSupabaseAnonKey(ctx)
        val conn = URL("$baseUrl/auth/v1/token?grant_type=refresh_token").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 12000
        conn.readTimeout = 15000
        conn.setRequestProperty("apikey", anonKey)
        conn.setRequestProperty("Content-Type", "application/json")
        return try {
            val payload = JSONObject().put("refresh_token", current.refreshToken).toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val updated = current.copy(
                    accessToken = json.optString("access_token", current.accessToken),
                    refreshToken = json.optString("refresh_token", current.refreshToken)
                )
                saveSession(ctx, updated)
                updated
            } else {
                current
            }
        } catch (_: Exception) {
            current
        } finally {
            conn.disconnect()
        }
    }

    fun cloudUploadBackup(
        ctx: Context,
        vaultPassword: String,
        opts: BackupOptions,
        onStatus: (String) -> Unit
    ): Int {
        var session = getSession(ctx) ?: throw IllegalStateException("Bạn chưa đăng nhập Hina Cloud!")
        session = refreshCloudSession(ctx, session)

        val encrypted = createEncryptedBackupBytes(ctx, vaultPassword, opts, CLOUD_MAX_BYTES, onStatus)
        onStatus(String.format(Locale.US, "Đang đẩy lên Hina Cloud (%.2f MB)...", encrypted.size / 1048576.0))

        val baseUrl = getSupabaseUrl(ctx)
        val anonKey = getSupabaseAnonKey(ctx)
        val url = "$baseUrl/storage/v1/object/$CLOUD_BUCKET/${session.userId}/sync.hinabak"

        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.setRequestProperty("apikey", anonKey)
        conn.setRequestProperty("Authorization", "Bearer ${session.accessToken}")
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        conn.setRequestProperty("x-upsert", "true")
        try {
            conn.outputStream.use { it.write(encrypted) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                throw IllegalStateException("Upload Cloud thất bại ($code): $err")
            }
            saveSession(ctx, session.copy(lastSyncTime = System.currentTimeMillis()))
            return encrypted.size
        } finally {
            conn.disconnect()
        }
    }

    fun cloudDownloadAndRestore(
        ctx: Context,
        vaultPassword: String,
        onStatus: (String) -> Unit
    ): Int {
        var session = getSession(ctx) ?: throw IllegalStateException("Bạn chưa đăng nhập Hina Cloud!")
        session = refreshCloudSession(ctx, session)

        onStatus("Đang tải bản sao lưu từ Hina Cloud...")
        val baseUrl = getSupabaseUrl(ctx)
        val anonKey = getSupabaseAnonKey(ctx)
        val url = "$baseUrl/storage/v1/object/$CLOUD_BUCKET/${session.userId}/sync.hinabak"

        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.setRequestProperty("apikey", anonKey)
        conn.setRequestProperty("Authorization", "Bearer ${session.accessToken}")
        val encrypted = try {
            val code = conn.responseCode
            if (code == 404 || code == 400) {
                throw IllegalStateException("Tài khoản này chưa có bản sao lưu nào trên Hina Cloud!")
            }
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                throw IllegalStateException("Tải Cloud thất bại ($code): $err")
            }
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }

        return restoreEncryptedBackupBytes(ctx, encrypted, vaultPassword, onStatus)
    }
}

// =============================================================================
// GIAO DIỆN HỘP THOẠI BLUE ARCHIVE: TÀI KHOẢN + HINA CLOUD + KÉT SẮT .hinabak
// =============================================================================
internal object HinaBackupUi {
    const val REQ_EXPORT_VAULT = 8801
    const val REQ_IMPORT_VAULT = 8802

    private var pendingExportPassword: String = ""
    private var pendingExportOpts: BackupOptions = BackupOptions(
        includePrefs = true,
        includeConfigsAndAvatars = true,
        includeMods = true,
        includeSaves = true
    )
    private var pendingOnRestored: (() -> Unit)? = null

    fun showAccountDialog(
        activity: Activity,
        onSessionChanged: () -> Unit,
        onDismissRestore: () -> Unit = {}
    ) {
        val d = activity.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()

        val session = HinaBackupVault.getSession(activity)
        val shell = makeWindowShell(
            activity,
            title = "HINA ACCOUNT",
            badge = if (session != null) "ĐÃ ĐĂNG NHẬP" else "CHƯA LIÊN KẾT",
            onClose = {}
        )
        lateinit var dialog: AlertDialog

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(14))
        }

        if (session != null) {
            val timeStr = if (session.lastSyncTime > 0L) {
                SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(Date(session.lastSyncTime))
            } else {
                "Chưa đồng bộ lần nào"
            }
            body.addView(TextView(activity).apply {
                text = "Sensei: ${session.username}"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#1E3A5F"))
            })
            body.addView(TextView(activity).apply {
                text = "Lần đồng bộ Cloud gần nhất: $timeStr"
                textSize = 11f
                setTextColor(Color.parseColor("#0284C7"))
                setPadding(0, px(3), 0, px(12))
            })

            val row1 = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(8) }
            }
            row1.addView(makeBaBtn(activity, "Mở Két Sắt & Cloud", "#5CD2FA", "#0F2942", "#0284C7") {
                dialog.dismiss()
                showVaultDialog(activity, onSessionChanged, onDismissRestore)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(38), 1.3f).apply { marginEnd = px(8) }
            })
            row1.addView(makeBaBtn(activity, "Đăng xuất", "#FEE2E2", "#B91C1C", "#FCA5A5") {
                HinaBackupVault.logout(activity)
                Toast.makeText(activity, "Đã đăng xuất tài khoản Cloud!", Toast.LENGTH_SHORT).show()
                onSessionChanged()
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(38), 1f)
            })
            body.addView(row1)
        } else {
            val statusTxt = TextView(activity).apply {
                text = if (HinaBackupVault.hasCloudConfig(activity)) {
                    "Đăng nhập bằng tên & mật khẩu để đồng bộ cài đặt, nút bấm và Figura lên Hina Cloud."
                } else {
                    "Chưa gắn máy chủ Supabase. Bấm 'Cấu hình Cloud' bên dưới hoặc dùng Két sắt nội bộ (.hinabak)."
                }
                textSize = 11f
                setTextColor(Color.parseColor("#475569"))
                setPadding(0, 0, 0, px(10))
            }
            body.addView(statusTxt)

            val userInput = makeInput(activity, "Tên tài khoản (vd: sensei_hina)", isPassword = false)
            val passInput = makeInput(activity, "Mật khẩu (tối thiểu 6 ký tự)", isPassword = true)
            body.addView(userInput)
            body.addView(passInput)

            val btnRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = px(8) }
            }

            fun runAuth(isRegister: Boolean) {
                val u = userInput.text.toString()
                val p = passInput.text.toString()
                statusTxt.text = if (isRegister) "Đang tạo tài khoản Hina Cloud..." else "Đang đăng nhập..."
                statusTxt.setTextColor(Color.parseColor("#0284C7"))
                Thread {
                    try {
                        val s = HinaBackupVault.cloudLoginOrRegister(activity, u, p, isRegister)
                        activity.runOnUiThread {
                            Toast.makeText(activity, "Chào mừng Sensei ${s.username}!", Toast.LENGTH_SHORT).show()
                            onSessionChanged()
                            dialog.dismiss()
                        }
                    } catch (e: Exception) {
                        activity.runOnUiThread {
                            statusTxt.text = e.message ?: "Lỗi đăng nhập"
                            statusTxt.setTextColor(Color.parseColor("#DC2626"))
                        }
                    }
                }.start()
            }

            btnRow.addView(makeBaBtn(activity, "Đăng nhập", "#2B3E5C", "#FDE047", "#38BDF8") {
                runAuth(isRegister = false)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(38), 1.2f).apply { marginEnd = px(6) }
            })
            btnRow.addView(makeBaBtn(activity, "Tạo mới", "#5CD2FA", "#0F2942", "#0284C7") {
                runAuth(isRegister = true)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, px(38), 1f)
            })
            body.addView(btnRow)
        }

        val footRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        footRow.addView(makeBaBtn(activity, "Cấu hình Cloud", "#EFF6FF", "#0369A1", "#7DD3FC") {
            dialog.dismiss()
            showSupabaseConfigDialog(activity) {
                showAccountDialog(activity, onSessionChanged, onDismissRestore)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1f).apply { marginEnd = px(6) }
        })
        footRow.addView(makeBaBtn(activity, "Két sắt nội bộ", "#F1F5F9", "#334155", "#CBD5E1") {
            dialog.dismiss()
            showVaultDialog(activity, onSessionChanged, onDismissRestore)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(34), 1f)
        })
        body.addView(footRow)

        shell.first.addView(body)
        dialog = showTransparentDialog(activity, shell.first, onDismissRestore)
        shell.second.setOnClickListener { dialog.dismiss() }
    }

    fun showVaultDialog(
        activity: Activity,
        onRestored: () -> Unit,
        onDismissRestore: () -> Unit = {}
    ) {
        val d = activity.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()

        val shell = makeWindowShell(activity, "HINA VAULT", "SAO LƯU & KHÔI PHỤC") {}
        lateinit var dialog: AlertDialog

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(10), px(14), px(12))
        }

        val statusBox = TextView(activity).apply {
            text = "Chọn dữ liệu cần bảo vệ rồi nhập mật khẩu mã hóa AES-256."
            textSize = 11f
            setTextColor(Color.parseColor("#334155"))
            background = cardBg(activity, "#F1F5F9", 8f, "#CBD5E1", 1f)
            setPadding(px(10), px(7), px(10), px(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }
        body.addView(statusBox)

        val cbPrefs = makeCheck(activity, "Cài đặt, RAM, Renderer & Preset nút bấm", true)
        val cbConfigs = makeCheck(activity, "Config, Danh sách server & Model Figura/CPM", true)
        val cbMods = makeCheck(activity, "Thư mục Mods (Khuyên dùng Két sắt nội bộ)", false)
        val cbSaves = makeCheck(activity, "Thế giới sinh tồn Saves (Khuyên dùng Két sắt nội bộ)", false)

        body.addView(cbPrefs)
        body.addView(cbConfigs)
        body.addView(cbMods)
        body.addView(cbSaves)

        val passInput = makeInput(activity, "Mật khẩu Két sắt (tối thiểu 4 ký tự)", isPassword = true)
        body.addView(passInput)

        fun currentOpts() = BackupOptions(
            includePrefs = cbPrefs.isChecked,
            includeConfigsAndAvatars = cbConfigs.isChecked,
            includeMods = cbMods.isChecked,
            includeSaves = cbSaves.isChecked
        )

        // Nhom 1: Hina Cloud
        val session = HinaBackupVault.getSession(activity)
        body.addView(TextView(activity).apply {
            text = if (session != null) "HINA CLOUD • Sensei ${session.username}" else "HINA CLOUD (Chưa đăng nhập)"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0284C7"))
            setPadding(0, px(4), 0, px(4))
        })

        val cloudRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }
        cloudRow.addView(makeBaBtn(activity, "Đẩy lên Cloud", "#2B3E5C", "#FDE047", "#38BDF8") {
            val pwd = passInput.text.toString()
            if (pwd.length < 4) {
                statusBox.text = "Nhập mật khẩu ít nhất 4 ký tự trước khi sao lưu!"
                statusBox.setTextColor(Color.parseColor("#DC2626"))
                return@makeBaBtn
            }
            val opts = currentOpts()
            Thread {
                try {
                    val bytes = HinaBackupVault.cloudUploadBackup(activity, pwd, opts) { msg ->
                        activity.runOnUiThread {
                            statusBox.text = msg
                            statusBox.setTextColor(Color.parseColor("#0284C7"))
                        }
                    }
                    activity.runOnUiThread {
                        val mb = String.format(Locale.US, "%.2f MB", bytes / 1048576.0)
                        statusBox.text = "Đã đồng bộ thành công lên Hina Cloud ($mb)!"
                        statusBox.setTextColor(Color.parseColor("#15803D"))
                        onRestored()
                    }
                } catch (e: Exception) {
                    activity.runOnUiThread {
                        statusBox.text = e.message ?: "Lỗi đẩy Cloud"
                        statusBox.setTextColor(Color.parseColor("#DC2626"))
                    }
                }
            }.start()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) }
        })
        cloudRow.addView(makeBaBtn(activity, "Kéo từ Cloud", "#5CD2FA", "#0F2942", "#0284C7") {
            val pwd = passInput.text.toString()
            if (pwd.length < 4) {
                statusBox.text = "Nhập mật khẩu bạn từng đặt khi sao lưu để giải mã!"
                statusBox.setTextColor(Color.parseColor("#DC2626"))
                return@makeBaBtn
            }
            Thread {
                try {
                    val count = HinaBackupVault.cloudDownloadAndRestore(activity, pwd) { msg ->
                        activity.runOnUiThread {
                            statusBox.text = msg
                            statusBox.setTextColor(Color.parseColor("#0284C7"))
                        }
                    }
                    activity.runOnUiThread {
                        statusBox.text = "Khôi phục thành công $count mục từ Hina Cloud!"
                        statusBox.setTextColor(Color.parseColor("#15803D"))
                        Toast.makeText(activity, "Đã khôi phục $count mục từ Cloud!", Toast.LENGTH_LONG).show()
                        onRestored()
                    }
                } catch (e: Exception) {
                    activity.runOnUiThread {
                        statusBox.text = e.message ?: "Lỗi khôi phục Cloud"
                        statusBox.setTextColor(Color.parseColor("#DC2626"))
                    }
                }
            }.start()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f)
        })
        body.addView(cloudRow)

        // Nhom 2: Ket sat noi bo (.hinabak - khong gioi han dung luong)
        body.addView(TextView(activity).apply {
            text = "KÉT SẮT NỘI BỘ (.hinabak — Không giới hạn dung lượng)"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, px(2), 0, px(4))
        })

        val localRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        localRow.addView(makeBaBtn(activity, "Xuất .hinabak", "#DCFCE7", "#166534", "#4ADE80") {
            val pwd = passInput.text.toString()
            if (pwd.length < 4) {
                statusBox.text = "Nhập mật khẩu (tối thiểu 4 ký tự) để khóa tệp .hinabak!"
                statusBox.setTextColor(Color.parseColor("#DC2626"))
                return@makeBaBtn
            }
            pendingExportPassword = pwd
            pendingExportOpts = currentOpts()
            pendingOnRestored = onRestored
            val ts = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE, "HinaBackup_$ts.hinabak")
            }
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQ_EXPORT_VAULT)
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { marginEnd = px(6) }
        })
        localRow.addView(makeBaBtn(activity, "Nạp .hinabak", "#EFF6FF", "#1E3A5F", "#93C5FD") {
            val pwd = passInput.text.toString()
            if (pwd.length < 4) {
                statusBox.text = "Nhập mật khẩu giải mã tệp .hinabak trước khi chọn tệp!"
                statusBox.setTextColor(Color.parseColor("#DC2626"))
                return@makeBaBtn
            }
            pendingExportPassword = pwd
            pendingOnRestored = onRestored
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, REQ_IMPORT_VAULT)
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, px(36), 1f)
        })
        body.addView(localRow)

        val scroll = ScrollView(activity).apply { addView(body) }
        shell.first.addView(scroll)
        dialog = showTransparentDialog(activity, shell.first, onDismissRestore)
        shell.second.setOnClickListener { dialog.dismiss() }
    }

    fun handleActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_EXPORT_VAULT && requestCode != REQ_IMPORT_VAULT) return false
        if (resultCode != Activity.RESULT_OK || data?.data == null) return true
        val uri: Uri = data.data ?: return true
        val pwd = pendingExportPassword

        if (requestCode == REQ_EXPORT_VAULT) {
            val opts = pendingExportOpts
            Toast.makeText(activity, "Đang nén & mã hóa két sắt .hinabak...", Toast.LENGTH_SHORT).show()
            Thread {
                try {
                    val enc = HinaBackupVault.createEncryptedBackupBytes(activity, pwd, opts)
                    activity.contentResolver.openOutputStream(uri)?.use { it.write(enc) }
                        ?: throw IllegalStateException("Không ghi được vào tệp đích!")
                    val mb = String.format(Locale.US, "%.2f MB", enc.size / 1048576.0)
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Đã xuất két sắt an toàn ($mb)!", Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Lỗi xuất két sắt: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        } else {
            Toast.makeText(activity, "Đang giải mã & khôi phục .hinabak...", Toast.LENGTH_SHORT).show()
            Thread {
                try {
                    val enc = activity.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Không đọc được tệp .hinabak!")
                    val count = HinaBackupVault.restoreEncryptedBackupBytes(activity, enc, pwd)
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Đã khôi phục thành công $count mục!", Toast.LENGTH_LONG).show()
                        pendingOnRestored?.invoke()
                    }
                } catch (e: Exception) {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Lỗi khôi phục: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
        return true
    }

    fun showSupabaseConfigDialog(activity: Activity, onSaved: () -> Unit) {
        val d = activity.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()

        val shell = makeWindowShell(activity, "CẤU HÌNH CLOUD", "SUPABASE") {}
        lateinit var dialog: AlertDialog

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(14))
        }
        body.addView(TextView(activity).apply {
            text = "Dán Project URL và Anon Public Key từ supabase.com (Bucket: hina-backups)."
            textSize = 11f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, 0, 0, px(8))
        })

        val urlInput = makeInput(activity, "https://xxxxx.supabase.co", isPassword = false).apply {
            setText(HinaBackupVault.getSupabaseUrl(activity))
        }
        val keyInput = makeInput(activity, "eyJhbGciOiJIUzI1NiIs...", isPassword = false).apply {
            setText(HinaBackupVault.getSupabaseAnonKey(activity))
        }
        body.addView(urlInput)
        body.addView(keyInput)

        body.addView(makeBaBtn(activity, "Lưu cấu hình Cloud", "#2B3E5C", "#FDE047", "#38BDF8") {
            HinaBackupVault.saveSupabaseConfig(activity, urlInput.text.toString(), keyInput.text.toString())
            Toast.makeText(activity, "Đã lưu cấu hình Hina Cloud!", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
            onSaved()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(38))
        })

        shell.first.addView(body)
        dialog = showTransparentDialog(activity, shell.first) {}
        shell.second.setOnClickListener { dialog.dismiss() }
    }

    private fun makeWindowShell(
        ctx: Context,
        title: String,
        badge: String,
        onClose: () -> Unit
    ): Pair<LinearLayout, TextView> {
        val d = ctx.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        val topRadii = floatArrayOf(13f * d, 13f * d, 13f * d, 13f * d, 0f, 0f, 0f, 0f)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(ctx, "#FAFCFF", 14f, "#7DD3FC", 1.6f)
        }
        val closeBtn = TextView(ctx).apply {
            text = "✕"
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = cardBg(ctx, "#EF4444", 7f, "#FCA5A5", 1f)
            layoutParams = LinearLayout.LayoutParams(px(28), px(24))
            setOnClickListener { onClose() }
            HinaAnim.attachPressBounce(this)
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#2B3E5C"))
                cornerRadii = topRadii
            }
            setPadding(px(12), px(7), px(10), px(7))

            addView(TextView(ctx).apply {
                text = title
                textSize = 12.5f
                letterSpacing = 0.06f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            addView(TextView(ctx).apply {
                text = badge
                textSize = 9.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#FDE047"))
                background = cardBg(ctx, "#1E293B", 6f, "#38BDF8", 1f)
                setPadding(px(7), px(2), px(7), px(2))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(8) }
            })
            addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            addView(closeBtn)
        }
        root.addView(header)
        return root to closeBtn
    }

    private fun makeInput(ctx: Context, hintStr: String, isPassword: Boolean): EditText {
        val d = ctx.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        return EditText(ctx).apply {
            hint = hintStr
            textSize = 12.5f
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            background = cardBg(ctx, "#FFFFFF", 9f, "#93C5FD", 1.2f)
            setPadding(px(10), px(8), px(10), px(8))
            isSingleLine = true
            inputType = if (isPassword) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            }
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = px(8) }
        }
    }

    private fun makeCheck(ctx: Context, label: String, checked: Boolean): CheckBox {
        return CheckBox(ctx).apply {
            text = label
            textSize = 11.5f
            isChecked = checked
            setTextColor(Color.parseColor("#1E293B"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
    }

    private fun makeBaBtn(
        ctx: Context,
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String,
        onClick: () -> Unit
    ): Button = Button(ctx).apply {
        val d = ctx.resources.displayMetrics.density
        text = label
        textSize = 11.5f
        setTextColor(Color.parseColor(fgHex))
        setTypeface(null, Typeface.BOLD)
        background = cardBg(ctx, bgHex, 9f, strokeHex, 1.1f)
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        setPadding((10 * d).toInt(), 0, (10 * d).toInt(), 0)
        setOnClickListener { onClick() }
        HinaAnim.attachPressBounce(this)
    }

    private fun cardBg(ctx: Context, fillHex: String, radiusDp: Float, strokeHex: String, strokeDp: Float) =
        GradientDrawable().apply {
            val d = ctx.resources.displayMetrics.density
            setColor(Color.parseColor(fillHex))
            cornerRadius = radiusDp * d
            setStroke((strokeDp * d).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }

    private fun showTransparentDialog(activity: Activity, view: View, onDismiss: () -> Unit): AlertDialog {
        return AlertDialog.Builder(activity).setView(view).create().apply {
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { onDismiss() }
            show()
        }
    }
}

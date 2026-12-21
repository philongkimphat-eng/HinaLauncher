package com.hinalauncher.vn

import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * HTTP/1.1 server noi bo chi lang nghe tren 127.0.0.1 de phat game HTML5 / Ren'Py Web:
 * - Chong path traversal bang canonicalPath
 * - Ho tro Range (206 Partial Content) cho audio/video
 * - Tuy chon header COOP/COEP cho WebAssembly / SharedArrayBuffer
 */
class VnLocalServer(
    private val rootDir: File,
    private val defaultEntry: String = "index.html",
    private val enableCrossOriginIsolation: Boolean = false
) {
    private val rootCanonical: File = rootDir.canonicalFile
    private val rootPrefix: String = rootCanonical.path.let {
        if (it.endsWith(File.separator)) it else it + File.separator
    }

    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null

    var port: Int = -1
        private set

    fun start(): String {
        if (running.get() && port > 0) return baseUrl()
        val ss = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        port = ss.localPort
        running.set(true)

        executor.execute {
            while (running.get()) {
                val client = try {
                    ss.accept()
                } catch (_: Exception) {
                    break
                }
                executor.execute { handleClient(client) }
            }
        }
        return baseUrl()
    }

    fun baseUrl(): String {
        val cleanEntry = defaultEntry.trimStart('/').replace('\\', '/')
        return "http://127.0.0.1:$port/$cleanEntry"
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            try {
                s.soTimeout = 15_000
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.US_ASCII))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return

                val method = parts[0].uppercase(Locale.US)
                val rawTarget = parts[1].substringBefore('?').substringBefore('#')

                var rangeHeader: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(':').trim()
                    }
                }

                val out = BufferedOutputStream(s.getOutputStream())
                if (method != "GET" && method != "HEAD") {
                    sendSimpleError(out, 405, "Method Not Allowed")
                    return
                }

                val decodedPath = try {
                    URLDecoder.decode(rawTarget.replace("+", "%2B"), "UTF-8")
                } catch (_: Exception) {
                    sendSimpleError(out, 400, "Bad Request")
                    return
                }

                val rel = decodedPath.trimStart('/').ifBlank { defaultEntry.trimStart('/') }
                val candidate = File(rootCanonical, rel).canonicalFile
                if (candidate.path != rootCanonical.path && !candidate.path.startsWith(rootPrefix)) {
                    sendSimpleError(out, 403, "Forbidden")
                    return
                }

                val file = if (candidate.isDirectory) {
                    File(candidate, "index.html").canonicalFile
                } else {
                    candidate
                }
                if (!file.exists() || !file.isFile) {
                    sendSimpleError(out, 404, "Not Found")
                    return
                }

                serveFile(out, file, method == "HEAD", rangeHeader)
            } catch (_: Exception) {
                // Client dong ket noi som (binh thuong khi seek audio/chuyen man)
            }
        }
    }

    private fun serveFile(
        out: BufferedOutputStream,
        file: File,
        headOnly: Boolean,
        rangeHeader: String?
    ) {
        val total = file.length()
        val mime = guessMime(file.name)
        var start = 0L
        var end = if (total > 0L) total - 1L else 0L
        var isPartial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true) && total > 0L) {
            val spec = rangeHeader.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val startStr = spec.substring(0, dash).trim()
                val endStr = spec.substring(dash + 1).trim()
                val parsedRange = when {
                    startStr.isEmpty() && endStr.isNotEmpty() -> {
                        val suffix = endStr.toLongOrNull()
                        if (suffix != null && suffix > 0L) {
                            (total - suffix).coerceAtLeast(0L) to (total - 1L)
                        } else null
                    }
                    startStr.isNotEmpty() -> {
                        val sVal = startStr.toLongOrNull()
                        val eVal = if (endStr.isEmpty()) total - 1L else endStr.toLongOrNull()
                        if (sVal != null && eVal != null) sVal to eVal else null
                    }
                    else -> null
                }
                if (parsedRange == null || parsedRange.first >= total || parsedRange.first > parsedRange.second) {
                    val hdr = buildString {
                        append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                        append("Content-Range: bytes */$total\r\n")
                        append("Content-Length: 0\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray(Charsets.US_ASCII))
                    out.flush()
                    return
                }
                start = parsedRange.first.coerceAtLeast(0L)
                end = parsedRange.second.coerceAtMost(total - 1L)
                isPartial = true
            }
        }

        val contentLen = if (total == 0L) 0L else (end - start + 1L)
        val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
        val cacheCtrl = when (file.extension.lowercase(Locale.US)) {
            "html", "htm", "js", "mjs", "json" -> "no-cache"
            else -> "max-age=300"
        }

        val header = buildString {
            append("$statusLine\r\n")
            append("Content-Type: $mime\r\n")
            append("Content-Length: $contentLen\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (isPartial) append("Content-Range: bytes $start-$end/$total\r\n")
            append("Cache-Control: $cacheCtrl\r\n")
            if (enableCrossOriginIsolation) {
                append("Cross-Origin-Opener-Policy: same-origin\r\n")
                append("Cross-Origin-Embedder-Policy: require-corp\r\n")
                append("Cross-Origin-Resource-Policy: same-origin\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.US_ASCII))

        if (!headOnly && contentLen > 0L) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(64 * 1024)
                var remaining = contentLen
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val r = raf.read(buf, 0, toRead)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    remaining -= r
                }
            }
        }
        out.flush()
    }

    private fun sendSimpleError(out: BufferedOutputStream, code: Int, message: String) {
        val body = "$code $message".toByteArray(Charsets.UTF_8)
        val hdr = buildString {
            append("HTTP/1.1 $code $message\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        out.write(body)
        out.flush()
    }

    private fun guessMime(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.US)) {
            "html", "htm" -> "text/html; charset=utf-8"
            "js", "mjs" -> "application/javascript; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "wasm" -> "application/wasm"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "mp3" -> "audio/mpeg"
            "ogg", "oga" -> "audio/ogg"
            "opus" -> "audio/opus"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "txt", "csv", "rpy", "utf" -> "text/plain; charset=utf-8"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }
}

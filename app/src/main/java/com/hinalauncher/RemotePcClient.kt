package com.hinalauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class RemotePcClient(
    private val host: String,
    private val port: Int,
    private val pin: String,
    private val onFrame: (Bitmap) -> Unit,
    private val onStatus: (connected: Boolean, info: String) -> Unit,
    private val onLog: (String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(10, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private val decoding = AtomicBoolean(false)
    private var frameCounter = 0
    private var lastFpsTime = System.currentTimeMillis()
    var currentFps = 0
        private set

    fun connect() {
        val url = "ws://$host:$port"
        onLog("[REMOTE] Đang kết nối tới $url ...")
        val req = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                onLog("[REMOTE] Đã thông mạch WebSocket, đang xác thực PIN...")
                sendJson(JSONObject().apply {
                    put("type", "auth")
                    put("pin", pin)
                })
                onStatus(true, "Đã kết nối • $host:$port")
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (!decoding.compareAndSet(false, true)) return
                try {
                    val data = bytes.toByteArray()
                    val bmp = BitmapFactory.decodeByteArray(data, 0, data.size)
                    if (bmp != null) {
                        frameCounter++
                        val now = System.currentTimeMillis()
                        if (now - lastFpsTime >= 1000L) {
                            currentFps = frameCounter
                            frameCounter = 0
                            lastFpsTime = now
                        }
                        onFrame(bmp)
                    }
                } catch (_: Exception) {
                } finally {
                    decoding.set(false)
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    when (obj.optString("type")) {
                        "auth_ok" -> {
                            onLog("[REMOTE] Xác thực thành công! PC: ${obj.optString("screen", "Unknown")}")
                            onStatus(true, "Trực tuyến (${obj.optString("screen", "PC")})")
                        }
                        "auth_fail" -> {
                            onLog("[REMOTE-ERR] Sai mã PIN truy cập PC!")
                            onStatus(false, "Sai mã PIN")
                            ws.close(1008, "Auth failed")
                        }
                    }
                } catch (_: Exception) {}
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                onLog("[REMOTE-ERR] Mất kết nối: ${t.message}")
                onStatus(false, "Mất kết nối: ${t.message ?: "Lỗi mạng"}")
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                onLog("[REMOTE] Đã đóng phiên ($code: $reason)")
                onStatus(false, "Đã ngắt kết nối")
            }
        })
    }

    fun sendMouseMoveRel(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        sendJson(JSONObject().apply {
            put("type", "mouse_move_rel")
            put("dx", dx.toDouble())
            put("dy", dy.toDouble())
        })
    }

    fun sendMouseMoveAbs(normX: Float, normY: Float) {
        sendJson(JSONObject().apply {
            put("type", "mouse_move_abs")
            put("x", normX.coerceIn(0f, 1f).toDouble())
            put("y", normY.coerceIn(0f, 1f).toDouble())
        })
    }

    fun sendMouseButton(button: Int, down: Boolean) {
        sendJson(JSONObject().apply {
            put("type", "mouse_btn")
            put("btn", button) // 0: trai, 1: phai, 2: giua
            put("down", down)
        })
    }

    fun sendScroll(dy: Int) {
        if (dy == 0) return
        sendJson(JSONObject().apply {
            put("type", "scroll")
            put("dy", dy)
        })
    }

    fun sendGlfwKey(glfwKey: Int, down: Boolean) {
        when (glfwKey) {
            -101 -> sendMouseButton(0, down)
            -102 -> sendMouseButton(1, down)
            -103 -> sendMouseButton(2, down)
            else -> sendJson(JSONObject().apply {
                put("type", "key")
                put("code", glfwKey)
                put("down", down)
            })
        }
    }

    fun sendText(text: String, pressEnter: Boolean) {
        sendJson(JSONObject().apply {
            put("type", "text")
            put("text", text)
            put("enter", pressEnter)
        })
    }

    fun sendStreamConfig(quality: Int, scale: Float, fps: Int) {
        sendJson(JSONObject().apply {
            put("type", "config")
            put("quality", quality.coerceIn(25, 95))
            put("scale", scale.coerceIn(0.3f, 1.0f))
            put("fps", fps.coerceIn(10, 60))
        })
    }

    private fun sendJson(obj: JSONObject) {
        try {
            webSocket?.send(obj.toString())
        } catch (_: Exception) {}
    }

    fun close() {
        try {
            webSocket?.close(1000, "User exit")
        } catch (_: Exception) {}
        webSocket = null
        client.dispatcher.executorService.shutdown()
    }
}

package com.hinalauncher

import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.system.exitProcess

internal object JvmBridge {
    init {
        System.loadLibrary("hina_jvm")
    }

    @JvmStatic
    external fun launchJvm(
        jreHome: String,
        archDir: String,
        jliPath: String,
        jvmPath: String,
        gameDir: String,
        tmpDir: String,
        logPath: String,
        args: Array<String>
    ): Int
}

class JvmService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val versionId = intent?.getStringExtra("version_id") ?: "1.8.8"
        val player = intent?.getStringExtra("player") ?: "Steve"
        val ramMb = intent?.getIntExtra("ram_mb", 1024) ?: 1024

        Thread(null, {
            val logFile = File(filesDir, "jvm_latest.log")
            fun append(line: String) = logFile.appendText("$line\n")
            try {
                logFile.writeText("")
                append("[PROC] Tiến trình :jvm đã khởi chạy (ABI: ${Build.SUPPORTED_ABIS.joinToString()})")

                val jre = RuntimeManager.findJreInfo(File(filesDir, "runtimes/jre8"))
                    ?: throw IllegalStateException("Chưa có OpenJDK 8 ARM64 trong bộ nhớ!")

                val verDir = File(filesDir, "versions/$versionId")
                val cpFile = File(verDir, "classpath.txt")
                val jsonFile = File(verDir, "$versionId.json")
                val cp = cpFile.readLines().filter { it.isNotBlank() }.joinToString(File.pathSeparator)

                val root = JSONObject(jsonFile.readText())
                val mainClass = root.optString("mainClass", "net.minecraft.client.main.Main")
                val assetIndex = root.optJSONObject("assetIndex")?.optString("id", "legacy") ?: "legacy"

                val gameDir = File(filesDir, "minecraft").apply { mkdirs() }
                gameDir.listFiles { f -> f.name.startsWith("hs_err_pid") && f.name.endsWith(".log") }
                    ?.forEach { it.delete() }

                val assetsDir = File(filesDir, "assets").apply { mkdirs() }
                val tmpDir = File(cacheDir, "jvm_tmp").apply { mkdirs() }
                val uuid = UUID.nameUUIDFromBytes("OfflinePlayer:$player".toByteArray(Charsets.UTF_8)).toString()

                val args = arrayOf(
                    "java",
                    "-showversion",
                    "-Xms256m",
                    "-Xmx${ramMb}m",
                    "-XX:+IgnoreUnrecognizedVMOptions",
                    "-XX:-UseCompressedOops",
                    "-XX:-UseBlockZeroing",
                    "-XX:-UseAES",
                    "-XX:-UseSHA",
                    "-XX:-UseCRC32",
                    "-XX:-UseLSE",
                    "-XX:ReservedCodeCacheSize=64m",
                    "-Djava.home=${jre.jreHome}",
                    "-Djava.io.tmpdir=${tmpDir.absolutePath}",
                    "-Duser.home=${gameDir.absolutePath}",
                    "-Duser.language=en",
                    "-Djava.awt.headless=true",
                    "-cp", cp,
                    mainClass,
                    "--username", player,
                    "--version", versionId,
                    "--gameDir", gameDir.absolutePath,
                    "--assetsDir", assetsDir.absolutePath,
                    "--assetIndex", assetIndex,
                    "--uuid", uuid,
                    "--accessToken", "0",
                    "--userProperties", "{}",
                    "--userType", "legacy"
                )

                append("[PROC] Gọi OpenJDK 8 (Safe ARM64) -> $mainClass (RAM ${ramMb}MB)")
                JvmBridge.launchJvm(
                    jre.jreHome, jre.archDir, jre.jliPath, jre.jvmPath,
                    gameDir.absolutePath, tmpDir.absolutePath, logFile.absolutePath, args
                )
            } catch (t: Throwable) {
                append("[PROC-ERR] ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                append("=== JVM_DONE ===")
                stopSelf()
                exitProcess(0)
            }
        }, "HinaJvmThread", 4L * 1024L * 1024L).start()

        return START_NOT_STICKY
    }
}

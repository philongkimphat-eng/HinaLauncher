package com.hinalauncher

import android.content.Context
import android.media.MediaPlayer
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

internal class LobbyMusicPlayer(
    private val context: Context,
    initialMuted: Boolean,
    initialVolume: Float
) {
    private val supportedExt = setOf("mp3", "ogg", "wav", "m4a", "aac", "flac")
    private val tracks = mutableListOf<String>()
    private var player: MediaPlayer? = null
    private var currentIndex = 0
    private var isForeground = false

    var isMuted: Boolean = initialMuted
        private set

    private var volume: Float = initialVolume.coerceIn(0f, 1f)

    init {
        val list = try {
            context.assets.list("music")?.toList() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        for (name in list) {
            val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext in supportedExt) {
                tracks.add(name)
            }
        }
        tracks.shuffle()
    }

    fun hasTracks(): Boolean = tracks.isNotEmpty()

    fun onResume() {
        isForeground = true
        if (isMuted || tracks.isEmpty()) return
        val p = player
        if (p != null) {
            try {
                if (!p.isPlaying) {
                    p.setVolume(volume, volume)
                    p.start()
                }
            } catch (_: Exception) {
                playIndex(currentIndex)
            }
        } else {
            playIndex(currentIndex)
        }
    }

    fun onPause() {
        isForeground = false
        try {
            if (player?.isPlaying == true) player?.pause()
        } catch (_: Exception) {}
    }

    fun toggleMute(): Boolean {
        isMuted = !isMuted
        if (isMuted) {
            try {
                if (player?.isPlaying == true) player?.pause()
            } catch (_: Exception) {}
        } else if (isForeground && tracks.isNotEmpty()) {
            val p = player
            if (p != null) {
                try {
                    p.setVolume(volume, volume)
                    p.start()
                } catch (_: Exception) {
                    playIndex(currentIndex)
                }
            } else {
                playIndex(currentIndex)
            }
        }
        return isMuted
    }

    fun nextTrack(): String? {
        if (tracks.isEmpty()) return null
        isMuted = false
        currentIndex = (currentIndex + 1) % tracks.size
        playIndex(currentIndex)
        return tracks[currentIndex].substringBeforeLast('.')
    }

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1f)
        try {
            player?.setVolume(volume, volume)
        } catch (_: Exception) {}
    }

    fun release() {
        isForeground = false
        releasePlayerOnly()
    }

    private fun releasePlayerOnly() {
        val p = player ?: return
        player = null
        try { p.stop() } catch (_: Exception) {}
        try { p.release() } catch (_: Exception) {}
    }

    private fun playIndex(idx: Int, triesLeft: Int = tracks.size) {
        if (tracks.isEmpty() || triesLeft <= 0) return
        currentIndex = ((idx % tracks.size) + tracks.size) % tracks.size
        val fileName = tracks[currentIndex]

        releasePlayerOnly()
        val mp = MediaPlayer()
        try {
            bindAssetToPlayer(mp, fileName)
            mp.setVolume(volume, volume)
            mp.setOnCompletionListener {
                playIndex(currentIndex + 1)
            }
            mp.setOnErrorListener { _, _, _ ->
                playIndex(currentIndex + 1, triesLeft - 1)
                true
            }
            mp.prepare()
            player = mp
            if (isForeground && !isMuted) {
                mp.start()
            }
        } catch (_: Exception) {
            try { mp.release() } catch (_: Exception) {}
            playIndex(currentIndex + 1, triesLeft - 1)
        }
    }

    private fun bindAssetToPlayer(mp: MediaPlayer, fileName: String) {
        val assetPath = "music/$fileName"
        try {
            context.assets.openFd(assetPath).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
        } catch (_: Exception) {
            val cacheDir = File(context.cacheDir, "bgm_cache").apply { mkdirs() }
            val outFile = File(cacheDir, fileName)
            if (!outFile.exists() || outFile.length() == 0L) {
                context.assets.open(assetPath).use { inp ->
                    FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                }
            }
            mp.setDataSource(outFile.absolutePath)
        }
    }
}

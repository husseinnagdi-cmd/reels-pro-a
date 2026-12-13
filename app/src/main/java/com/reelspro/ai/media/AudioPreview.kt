package com.reelspro.ai.media

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.reelspro.core.Timeline
import kotlin.math.abs

/**
 * Plays music and voice-overs in the editor alongside the main player. Each audio item gets its
 * own small player that follows the timeline position (re-synced when it drifts).
 */
class AudioPreview(private val context: Context) {
    private val players = mutableMapOf<String, ExoPlayer>()
    private val loadedUri = mutableMapOf<String, String>()

    fun sync(t: Timeline, positionMs: Long, playing: Boolean) {
        val total = t.totalMs
        val ids = t.audios.map { it.id }.toSet()
        (players.keys - ids).forEach { id ->
            players.remove(id)?.release()
            loadedUri.remove(id)
        }
        for (a in t.audios) {
            val src = if (playing) a.sourceAt(positionMs, total) else null
            val existing = players[a.id]
            if (src == null) {
                if (existing?.playWhenReady == true) existing.pause()
                continue
            }
            val p = existing ?: ExoPlayer.Builder(context).build().also { players[a.id] = it }
            if (loadedUri[a.id] != a.uri) {
                p.setMediaItem(MediaItem.fromUri(a.uri))
                p.prepare()
                loadedUri[a.id] = a.uri
                p.seekTo(src)
            }
            p.volume = (a.volume * a.fadeGainAt(positionMs, total)).coerceIn(0f, 1f)
            if (abs(p.currentPosition - src) > DRIFT_MS) p.seekTo(src)
            if (!p.playWhenReady) p.play()
        }
    }

    fun pauseAll() = players.values.forEach { it.pause() }

    fun release() {
        players.values.forEach { it.release() }
        players.clear()
        loadedUri.clear()
    }

    private companion object { const val DRIFT_MS = 250L }
}

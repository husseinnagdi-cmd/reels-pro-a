package com.reelspro.ai.media

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import com.reelspro.core.SplitMath
import com.reelspro.core.Timeline
import kotlin.math.abs

/**
 * Plays the lower track of a split screen in the editor. It follows the main player's timeline
 * position: it loads the lower clip under the playhead, seeks when it drifts, and shows nothing
 * (black) where the lower track has no clip.
 */
class LowerPreview(context: Context) {
    val player: ExoPlayer = ExoPlayer.Builder(context).build()
    private var loadedKey: String? = null

    /** Index of the lower clip being shown, or null for a gap or when split screen is off. */
    var shown: Int? = null
        private set

    fun sync(t: Timeline, positionMs: Long, playing: Boolean, muted: Boolean = false): Int? {
        val at = if (t.split.enabled) SplitMath.lowerAt(t, positionMs) else null
        if (at == null) {
            if (player.playWhenReady) player.pause()
            shown = null
            return null
        }
        val (index, src) = at
        val c = t.lower[index].clip
        val key = c.id + "|" + c.uri
        if (loadedKey != key) {
            player.setMediaItem(MediaItem.fromUri(c.uri))
            player.prepare()
            loadedKey = key
            player.seekTo(src)
        }
        player.volume = if (muted) 0f else (c.volume * t.split.lowerVolume).coerceIn(0f, 1f)
        if (player.playbackParameters.speed != c.speed) player.playbackParameters = PlaybackParameters(c.speed)
        if (playing) {
            if (abs(player.currentPosition - src) > DRIFT_MS) player.seekTo(src)
            if (!player.playWhenReady) player.play()
        } else {
            if (player.playWhenReady) player.pause()
            if (abs(player.currentPosition - src) > STILL_MS) player.seekTo(src)
        }
        shown = index
        return index
    }

    fun pause() = player.pause()

    fun release() = player.release()

    private companion object {
        const val DRIFT_MS = 250L
        const val STILL_MS = 40L
    }
}

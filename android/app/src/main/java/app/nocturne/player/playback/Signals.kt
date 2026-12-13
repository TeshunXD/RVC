package app.nocturne.player.playback

import androidx.media3.common.Player

/** What leaving a song says about it. Decided only from what the player saw, nothing guessed. */
object Signals {
    enum class Kind { SKIP, COMPLETE, REPLAY, NONE }

    /**
     * @param reason the Media3 transition reason
     * @param heardMs how far into the previous song playback got
     * @param counted whether the previous song already counted as a play (30 s or half of it)
     * @param wentBack the new song is the one before it (Previous): going back isn't turning a song down
     */
    fun classify(reason: Int, prevId: String?, newId: String?, heardMs: Long, durationMs: Long, counted: Boolean, wentBack: Boolean = false): Kind = when {
        prevId == null -> Kind.NONE
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> Kind.REPLAY
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> Kind.COMPLETE
        // you moved on yourself (next, previous, or picked another song in the queue)
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && prevId != newId && !counted && !wentBack &&
            durationMs > 0 && heardMs < minOf(30_000L, durationMs / 2) -> Kind.SKIP
        else -> Kind.NONE
    }
}

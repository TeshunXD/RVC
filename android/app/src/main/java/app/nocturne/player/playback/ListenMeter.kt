package app.nocturne.player.playback

/** How much of the current song was really heard. Jumping ahead isn't listening, and pauses don't add up. */
class ListenMeter {
    var id: String? = null; private set
    var heard = 0L; private set
    /** When it counted as a play (0 = not yet); with the account and song, the play's identity. */
    var countedAt = 0L; private set
    private var noted = 0L
    private var pos = 0L
    private var wall = 0L

    /** Call about once a second. [now] only ever goes up (time since boot). */
    fun tick(song: String, position: Long, now: Long, speed: Float, playing: Boolean) {
        if (song != id) { reset(); id = song; pos = position; wall = now; return }
        val step = position - pos
        if (playing && step > 0 && step <= (now - wall) * speed * 1.25f + 500) heard += step
        pos = position; wall = now
    }

    fun counted(at: Long) { countedAt = at; noted = heard }
    /** True when a counted song was heard well past what was last written down. */
    fun worthNoting(): Boolean = (countedAt > 0 && heard > noted + 5000).also { if (it) noted = heard }
    fun reset() { id = null; heard = 0; countedAt = 0; noted = 0; pos = 0; wall = 0 }

    companion object {
        /** 30 seconds, or half of a song shorter than a minute. The website and the server use the same rule. */
        fun needed(durationMs: Long) = minOf(30_000L, durationMs / 2)
    }
}

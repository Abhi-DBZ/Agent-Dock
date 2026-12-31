package com.agentdock.app.ui

/** Tells from how much each short piece of sound is like a voice when somebody starts to speak, pauses, and is finished. */
internal class Ear(private val piece: Int = PIECE, private val patience: () -> Int) {
    enum class Turn { NONE, START, PAUSE, END }

    var speaking = false; private set
    /** In milliseconds. */
    private var voiced = 0
    private var silent = 0

    /** [voice] is 0 to 1. */
    fun take(voice: Float): Turn {
        if (!speaking) {
            voiced = if (voice >= 0.5f) voiced + piece else 0
            if (voiced < SURE) return Turn.NONE
            speaking = true; silent = 0
            return Turn.START
        }
        // Lower than at the start, so soft ends of words still count.
        if (voice >= 0.35f) { silent = 0; return Turn.NONE }
        val before = silent
        silent += piece
        if (silent >= maxOf(patience(), BREATH + piece)) { speaking = false; voiced = 0; return Turn.END }
        return if (before < BREATH && silent >= BREATH) Turn.PAUSE else Turn.NONE
    }

    companion object {
        /** 512 of the 16000 samples a second. */
        const val PIECE = 32
        private const val SURE = 128
        const val BREATH = 480
    }
}

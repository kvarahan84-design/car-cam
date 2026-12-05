package com.carcam.app

/**
 * How well satellites are being received, from their carrier-to-noise figures. A phone lists
 * satellites it only expects to be overhead, so the count alone says little: a position needs
 * at least four of them coming in clearly.
 */
enum class GpsSignal(val label: String) {
    NONE("no signal"), WEAK("signal too weak"), FAIR("signal fair"), GOOD("signal good");

    companion object {
        /** The mean of the four strongest, in dB-Hz; those not received at all count as zero. */
        fun strength(figures: List<Float>) = figures.sortedDescending().take(4).sum() / 4

        fun of(strength: Float) = when {
            strength < 8 -> NONE
            strength < 22 -> WEAK
            strength < 30 -> FAIR
            else -> GOOD
        }
    }
}

package com.nexus.player.player

/**
 * User subtitle look. [offsetPx] = bottom margin 0..250 on a 1080-px-tall reference.
 * Exo: converted to a fraction of view height (approximate on other resolutions). mpv: `sub-margin-y`
 * (applies to text subs; ASS styled subs keep their own position unless overridden).
 * Exo draws one edge type, so outline wins over shadow there; mpv applies both.
 */
data class SubtitleStyle(
    val offsetPx: Int = 48,
    val sizePct: Int = 100,
    val outline: Boolean = true,
    val shadow: Boolean = false,
    val bgOpacityPct: Int = 0,
    /** Imported TTF/OTF ([SubtitleFonts]); null = system default. [fontFamily] is its name-table family for mpv `sub-font`. */
    val fontFile: String? = null,
    val fontFamily: String? = null,
) {
    fun clamped() = copy(
        offsetPx = offsetPx.coerceIn(0, MAX_OFFSET_PX), sizePct = sizePct.coerceIn(50, 200), bgOpacityPct = bgOpacityPct.coerceIn(0, 100),
    )

    /** Exo `SubtitleView.setBottomPaddingFraction` value. */
    val bottomFraction: Float get() = offsetPx.coerceIn(0, MAX_OFFSET_PX) / REF_HEIGHT_PX
    /** Exo `setFractionalTextSize` multiplier on top of the app's 1.15× default. */
    val sizeScale: Float get() = sizePct / 100f
    /** ARGB int for the cue background box (black at [bgOpacityPct]). */
    val bgArgb: Int get() = (Math.round(bgOpacityPct.coerceIn(0, 100) * 2.55f) shl 24)
    /** mpv `#AARRGGBB` for `sub-back-color`. */
    val mpvBackColor: String get() = "#%08X".format(bgArgb)

    companion object {
        const val MAX_OFFSET_PX = 250
        const val REF_HEIGHT_PX = 1080f
    }
}

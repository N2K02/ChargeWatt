package dev.n2k02.chargewatt

/** Absence alone means system default, never overrides a user's stored style. */
internal object WidgetAppearancePolicy {
    fun selected(stored: String?): String = when (stored) {
        null, "system" -> "system"
        "dark", "transparent", "compact" -> stored
        else -> "dark" // preserve the previous unknown/legacy style fallback
    }
    fun stored(selection: String): String? =
        if (selection == "system") null else selected(selection)

    /** Keep existing measured-flow semantic colors; the light system style
     * gets darker counterparts for legibility on the adaptive light surface. */
    fun flowColor(dark: Boolean, draining: Boolean): Int =
        (if (draining) if (dark) 0xFFFFB443 else 0xFF8B4D00
         else if (dark) 0xFF5BF19C else 0xFF24693B).toInt()
}

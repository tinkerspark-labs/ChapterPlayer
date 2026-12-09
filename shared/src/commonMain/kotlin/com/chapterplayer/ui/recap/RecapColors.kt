package com.chapterplayer.ui.recap

import androidx.compose.ui.graphics.Color

/** The recap's own look: the same on every theme, because a shared picture must not depend on the app's theme. */
internal object RecapColors {
    val GradientStart = Color(0xFFFF9A5A)
    val GradientMid = Color(0xFFFF4F7B)
    val GradientEnd = Color(0xFF7B2FF7)
    val ShelfBackground = Color(0xFFF6EFE3)
    val ShelfText = Color(0xFF3A2D20)
    val ShelfTag = Color(0xFF8A6D4B)

    /** Spine colours for a book without a cover (or with titles hidden), picked from the book id so they stay put. */
    private val Spines = listOf(
        Color(0xFFC8553D), Color(0xFF588B8B), Color(0xFFF28F3B), Color(0xFF6D597A), Color(0xFF3D5A80), Color(0xFF8A9A5B),
    )

    fun spine(bookId: String): Color = Spines[(bookId.hashCode() and Int.MAX_VALUE) % Spines.size]
}

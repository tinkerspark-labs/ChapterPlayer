package com.chapterplayer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity

/** Above this font scale a row stacks what it would show side by side, so its text keeps a readable width (the largest usual setting is 1.3). */
private const val LARGE_TEXT_FONT_SCALE = 1.15f

/** Whether the person's font size is large enough that a row should stack its parts instead of putting them side by side. */
@Composable
fun isLargeText(): Boolean = LocalDensity.current.fontScale > LARGE_TEXT_FONT_SCALE

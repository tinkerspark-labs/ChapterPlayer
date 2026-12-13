package com.chapterplayer.data.playback

import androidx.media3.common.Player

// An empty player is never sent a pause: play and pause are one command to the session, which answers it on an
// empty player by resuming the last book (CarLibraryCallback), over the book being started.
internal fun Player.pauseIfLoaded() {
    if (mediaItemCount > 0) pause()
}

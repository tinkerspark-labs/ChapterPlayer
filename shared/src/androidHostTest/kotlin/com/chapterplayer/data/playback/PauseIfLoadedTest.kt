package com.chapterplayer.data.playback

import androidx.media3.common.Player
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals

class PauseIfLoadedTest {

    private fun callsFor(items: Int): List<String> {
        val calls = mutableListOf<String>()
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            if (method.name == "getMediaItemCount") return@newProxyInstance items
            calls += method.name
            null
        } as Player
        player.pauseIfLoaded()
        return calls
    }

    @Test
    fun `an empty player is sent nothing`() = assertEquals(emptyList(), callsFor(0))

    @Test
    fun `a loaded player is paused`() = assertEquals(listOf("pause"), callsFor(2))
}

package uk.co.developmentanddinosaurs.paleoplay.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenshotSyncerTest {
    private val tracked = listOf(
        InstalledAppInfo("jp.pokemon.pokemontcgp", "Pokémon TCG Pocket", true),
        InstalledAppInfo("com.blizzard.diablo.immortal", "Diablo Immortal", true),
        InstalledAppInfo("com.playstack.balatro.android", "Balatro", true),
    )

    @Test
    fun `matches underscored package with activity suffix`() {
        val got = ScreenshotSyncer.matchTrackedPackage(
            "Screenshot_20261213_214500_jp_pokemon_pokemontcgp_UnityPlayerActivity.png",
            tracked,
        )
        assertEquals("jp.pokemon.pokemontcgp", got)
    }

    @Test
    fun `matches dotted package name`() {
        val got = ScreenshotSyncer.matchTrackedPackage(
            "Screenshot_20261213-214500_com.blizzard.diablo.immortal.jpg",
            tracked,
        )
        assertEquals("com.blizzard.diablo.immortal", got)
    }

    @Test
    fun `matches OEM app display name suffix`() {
        val got = ScreenshotSyncer.matchTrackedPackage(
            "Screenshot_20261213_214500_Balatro.jpg",
            tracked,
        )
        assertEquals("com.playstack.balatro.android", got)
    }

    @Test
    fun `rejects non-game screenshots`() {
        assertNull(
            ScreenshotSyncer.matchTrackedPackage(
                "Screenshot_20261213_214500_com_whatsapp_Conversation.png",
                tracked,
            )
        )
        assertNull(
            ScreenshotSyncer.matchTrackedPackage(
                "Screenshot_20261213_214500_Chrome.jpg",
                tracked,
            )
        )
    }
}

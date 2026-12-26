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
    fun `reads the day from the name`() {
        assertEquals("2026-12-13", ScreenshotSyncer.captureDate("Screenshot_20261213-103751~2.png").toString())
        assertEquals("2026-12-13", ScreenshotSyncer.captureDate("Screenshot_20261213_214500_Balatro.jpg").toString())
        assertNull(ScreenshotSyncer.captureDate("Screenshot_20261399-103751.png"))
        assertNull(ScreenshotSyncer.captureDate("IMG_20261213_103751.jpg"))
    }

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

    @Test
    fun `pixel style name has no package to match`() {
        assertNull(ScreenshotSyncer.matchTrackedPackage("Screenshot_20261213-103751.png", tracked))
    }

    @Test
    fun `attributed name appends underscored package`() {
        assertEquals(
            "Screenshot_20261213_103751_com_nianticlabs_pokemongo.png",
            ScreenshotSyncer.attributedName("Screenshot_20261213-103751.png", "com.nianticlabs.pokemongo"),
        )
        assertEquals(
            "Screenshot_20261213_103751_jp_pokemon_pokemontcgp.png",
            ScreenshotSyncer.attributedName("Screenshot_20261213-103751~2.png", "jp.pokemon.pokemontcgp"),
        )
    }

    @Test
    fun `attributed name ignores names that already carry an app`() {
        assertNull(
            ScreenshotSyncer.attributedName(
                "Screenshot_20261213_214500_Balatro.jpg",
                "com.playstack.balatro.android",
            )
        )
    }

    @Test
    fun `foreground package is the most recently resumed app still open`() {
        val events = listOf(
            UsageEventSample("com.whatsapp", 1_000, ForegroundEventType.RESUMED),
            UsageEventSample("com.whatsapp", 2_000, ForegroundEventType.PAUSED),
            UsageEventSample("com.nianticlabs.pokemongo", 2_100, ForegroundEventType.RESUMED),
            UsageEventSample("com.nianticlabs.pokemongo", 9_000, ForegroundEventType.PAUSED),
            UsageEventSample("com.android.chrome", 9_100, ForegroundEventType.RESUMED),
        )
        assertEquals("com.nianticlabs.pokemongo", ScreenshotSyncer.foregroundPackageAt(events, 5_000))
        assertEquals("com.whatsapp", ScreenshotSyncer.foregroundPackageAt(events, 1_500))
        assertEquals("com.android.chrome", ScreenshotSyncer.foregroundPackageAt(events, 10_000))
    }

    @Test
    fun `foreground package is null when nothing is open`() {
        val events = listOf(
            UsageEventSample("com.nianticlabs.pokemongo", 1_000, ForegroundEventType.RESUMED),
            UsageEventSample("com.nianticlabs.pokemongo", 2_000, ForegroundEventType.PAUSED),
        )
        assertNull(ScreenshotSyncer.foregroundPackageAt(events, 500))
        assertNull(ScreenshotSyncer.foregroundPackageAt(events, 40_000))
    }

    @Test
    fun `screenshot from Recents is credited to the game, not the launcher`() {
        // Real Pixel sequence from 18 Dec: launcher resumes, game pauses, screenshot saved.
        val launcher = "com.google.android.apps.nexuslauncher"
        val events = listOf(
            UsageEventSample("com.nianticlabs.pokemongo", 0, ForegroundEventType.RESUMED),
            UsageEventSample(launcher, 444_000, ForegroundEventType.RESUMED),
            UsageEventSample("com.nianticlabs.pokemongo", 445_000, ForegroundEventType.PAUSED),
            UsageEventSample(launcher, 447_000, ForegroundEventType.PAUSED),
            UsageEventSample("com.nianticlabs.pokemongo", 447_000, ForegroundEventType.RESUMED),
        )
        assertEquals(
            "com.nianticlabs.pokemongo",
            ScreenshotSyncer.foregroundPackageAt(events, 446_000, setOf(launcher)),
        )
    }

    @Test
    fun `app paused long before the screenshot is not credited`() {
        val events = listOf(
            UsageEventSample("com.nianticlabs.pokemongo", 0, ForegroundEventType.RESUMED),
            UsageEventSample("com.nianticlabs.pokemongo", 10_000, ForegroundEventType.PAUSED),
        )
        assertEquals("com.nianticlabs.pokemongo", ScreenshotSyncer.foregroundPackageAt(events, 30_000))
        assertNull(ScreenshotSyncer.foregroundPackageAt(events, 60_000))
    }
}

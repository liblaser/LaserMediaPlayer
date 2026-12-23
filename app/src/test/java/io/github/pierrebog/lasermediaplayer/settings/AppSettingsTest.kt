package io.github.pierrebog.lasermediaplayer.settings

import io.github.pierrebog.lasermediaplayer.testing.FakeContext
import io.github.pierrebog.lasermediaplayer.testing.setInterfaceLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The options, kept from one start, or one version, to the next. */
class AppSettingsTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun optionsAreKept() {
        val context = FakeContext(folder.root)
        val changed = PlaybackDefaults(audio = "ja", subtitles = TrackPref.NONE,
                                       noSubtitlesInInterfaceLanguage = false, hwMpeg = false,
                                       hwH264 = false, hwVc1 = false, hwHevc = false,
                                       menuArrows = false, clock = false, limitSpeed = true)
        AppSettings(context).apply {
            setTheme(ThemeMode.LIGHT)
            setShuffle(true)
            updatePlayback { changed }
        }
        val again = AppSettings(context)
        assertEquals(ThemeMode.LIGHT, again.theme.value)
        assertTrue(again.shuffle.value)
        assertFalse(again.repeat.value)
        assertEquals(changed, again.playback.value)
    }

    @Test
    fun hardwareDecodingOfEarlierVersions() {
        val context = FakeContext(folder.root)
        context.getSharedPreferences("settings", 0).edit()
            .putBoolean("hw_dvd", false).putBoolean("hw_bluray", false).apply()
        assertEquals(listOf("mpeg2", "h264", "vc1"), AppSettings(context).playback.value.softwareCodecs)
    }

    @Test
    fun aKeyBeingCheckedWhenTheAppStoppedIsUnverified() {
        val context = FakeContext(folder.root)
        context.getSharedPreferences("settings", 0).edit()
            .putString("tmdb_key", "KEY").putString("tmdb_key_status", "CHECKING").apply()
        val lookups = AppSettings(context).lookups.value
        assertEquals(KeyStatus.UNVERIFIED, lookups.keyStatus)
        assertTrue(lookups.filmsOnline)
    }

    @Test
    fun interfaceLanguage() {
        val settings = AppSettings(FakeContext(folder.root))
        settings.setLanguage(AppLanguage.PORTUGUESE_PORTUGAL)
        assertEquals(AppLanguage.PORTUGUESE_PORTUGAL, settings.language)
        /* Earlier versions' only Portuguese was the Brazilian one. */
        setInterfaceLanguage("pt")
        assertEquals(AppLanguage.PORTUGUESE_BRAZIL, settings.language)
        /* The code discs write. */
        settings.setLanguage(AppLanguage.NORWEGIAN)
        assertEquals("no", interfaceLocale().language)
    }
}

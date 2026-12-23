package io.github.pierrebog.lasermediaplayer.disc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A disc's label, turned into what is searched and shown. */
class FilmTitlesTest {

    @Test
    fun labelsBecomeQueries() {
        for ((label, query) in listOf(
            "GLADIATOR" to "GLADIATOR",
            "THE_BIG_LEBOWSKI" to "THE BIG LEBOWSKI",
            "GLADIATOR_D1" to "GLADIATOR",
            "GLADIATOR_DISC_2" to "GLADIATOR",
            "AMELIE_PAL_R2" to "AMELIE",
            "ALIEN_DIRECTORS_CUT" to "ALIEN",
            "SPIDERMAN2" to "SPIDERMAN 2",
            "SE7EN" to "SE7EN",
            "Blade Runner - Blu-ray" to "Blade Runner",
            "Le Voyage de Chihiro" to "Le Voyage de Chihiro",
        )) assertEquals(label, query, FilmLookup.queryOf(label))
    }

    @Test
    fun labelsNamingNothing() {
        for (label in listOf("", "DVD_VIDEO", "VIDEO_TS", "DISC_1", "NONAME", "12345"))
            assertNull(label, FilmLookup.queryOf(label))
    }

    @Test
    fun episodesOfASagaAreSpelledAsTheirTitles() {
        assertEquals(listOf("STAR WARS EP 4", "STAR WARS EPISODE IV", "STAR WARS"),
                     FilmLookup.queriesOf("STAR_WARS_EP4_D1"))
    }

    @Test
    fun shorterQueriesDoNotEndOnAnArticle() {
        assertEquals(listOf("FELLOWSHIP OF THE RING"), FilmLookup.queriesOf("FELLOWSHIP_OF_THE_RING"))
    }

    @Test
    fun seasons() {
        assertEquals("FRIENDS" to 1, FilmLookup.showOf("FRIENDS_S1_D2"))
        assertEquals("FRIENDS" to 3, FilmLookup.showOf("FRIENDS_S03D2"))
        assertEquals("THE WIRE" to 2, FilmLookup.showOf("THE_WIRE_SEASON_2_DISC_1"))
        assertEquals("KAAMELOTT" to 4, FilmLookup.showOf("KAAMELOTT_SAISON_4"))
        assertEquals("24" to 5, FilmLookup.showOf("24_SEASON_5"))
        assertNull(FilmLookup.showOf("GLADIATOR_D1"))
    }

    @Test
    fun discNumbers() {
        assertEquals(2, FilmLookup.discNumberOf("FRIENDS_S1_D2"))
        assertEquals(2, FilmLookup.discNumberOf("FRIENDS_S03D2"))
        assertEquals(3, FilmLookup.discNumberOf("BAND_OF_BROTHERS_DISC3"))
        assertNull(FilmLookup.discNumberOf("GLADIATOR"))
        assertEquals("Disc 3", FilmLookup.discPartOf("BAND_OF_BROTHERS_DISC3"))
        assertNull(FilmLookup.discPartOf("FRIENDS_S1_D2"))
    }

    @Test
    fun sidesOfAFilm() {
        assertEquals("Side A", FilmLookup.partOf("GLADIATOR_SIDE_A"))
        assertEquals("GLADIATOR", FilmLookup.queriesOf("GLADIATOR_SIDE_A").first())
        assertNull(FilmLookup.partOf("GLADIATOR"))
    }

    @Test
    fun labelsShownAsTitles() {
        assertEquals("Star Wars Ep 4", FilmLookup.displayTitle("STAR_WARS_EP4_D1"))
        assertEquals("Blade Runner", FilmLookup.displayTitle("Blade Runner"))
        assertEquals("DVD_VIDEO", FilmLookup.displayTitle("DVD_VIDEO"))
    }
}

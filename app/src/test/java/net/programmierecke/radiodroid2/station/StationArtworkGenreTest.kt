package net.programmierecke.radiodroid2.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StationArtworkGenreTest {
    @Test
    fun recognizesAdvertisedGenresWithCommonSpellings() {
        assertEquals(StationArtworkGenre.HIP_HOP, StationArtworkGenre.fromTags(" English , HIP-HOP; Pop"))
        assertEquals(StationArtworkGenre.SOUL, StationArtworkGenre.fromTags("R&B"))
        assertEquals(StationArtworkGenre.SOUL, StationArtworkGenre.fromTags("Rhythm and blues"))
        assertEquals(StationArtworkGenre.LATIN, StationArtworkGenre.fromTags("Reggaetón"))
        assertEquals(StationArtworkGenre.CLASSICAL, StationArtworkGenre.fromTags("Classical piano"))
        assertEquals(StationArtworkGenre.JAZZ, StationArtworkGenre.fromTags("smoothjazz"))
        assertEquals(StationArtworkGenre.ROCK, StationArtworkGenre.fromTags("Classic rock"))
    }

    @Test
    fun leavesUnrecognizedTagsForTheDefaultCovers() {
        assertNull(StationArtworkGenre.fromTags(null))
        assertNull(StationArtworkGenre.fromTags("internet radio, housekeeping, popular"))
    }
}

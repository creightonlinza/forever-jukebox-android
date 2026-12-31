package com.foreverjukebox.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesPreferencesTest {

    @Test
    fun decodeFavoritesKeepsUnknownPlayModeVerbatim() {
        val raw = """[{"uniqueSongId":"a","title":"A","artist":"X","playMode":"futuremode"}]"""

        val decoded = decodeFavorites(raw)

        assertEquals(1, decoded.size)
        assertEquals("a", decoded.first().jobId)
        assertEquals(FavoritePlayMode("futuremode"), decoded.first().playMode)
        assertTrue(tolerantJson().encodeToString(FavoriteTrack.serializer(), decoded.first()).contains("\"futuremode\""))
    }

    @Test
    fun decodeFavoritesReadsTheJobIdUnderEitherNameOrBoth() {
        val raw = """[{"uniqueSongId":"a","title":"A","artist":"X"},""" +
            """{"jobId":"b","title":"B","artist":"X"},""" +
            """{"jobId":"c","title":"C","artist":"X","uniqueSongId":"c"}]"""

        assertEquals(listOf("a", "b", "c"), decodeFavorites(raw).map { it.jobId })
    }

    @Test
    fun aStoredSyncBaseWithSourceTypesEqualsTheListWithoutThem() {
        val stored = """{"server":"https://s","code":"a-b-c","favorites":[""" +
            """{"uniqueSongId":"a","title":"A","artist":"X","duration":1.5,"sourceType":"youtube"}]}"""

        val base = tolerantJson().decodeFromString(FavoritesSyncBase.serializer(), stored)

        assertEquals(listOf(FavoriteTrack(jobId = "a", title = "A", artist = "X", duration = 1.5)), base.favorites)
    }

    @Test
    fun favoritesAreStoredWithTheJobIdNameOnly() {
        val base = FavoritesSyncBase("https://s", "a-b-c", listOf(FavoriteTrack(jobId = "a", title = "A", artist = "X")))

        val stored = tolerantJson().encodeToString(FavoritesSyncBase.serializer(), base)

        assertTrue(stored.contains("\"jobId\":\"a\""))
        assertFalse(stored.contains("uniqueSongId"))
    }

    @Test
    fun decodeFavoritesKeepsKnownValuesAndIgnoresUnknownKeys() {
        val raw = """[{"uniqueSongId":"a","title":"A","artist":"X","playMode":"autocanonizer",""" +
            """"sourceType":"youtube","duration":null,"futureField":{"x":1}}]"""

        val decoded = decodeFavorites(raw)

        assertEquals(FavoritePlayMode.Autocanonizer, decoded.first().playMode)
        assertNull(decoded.first().duration)
    }

    @Test
    fun decodeFavoritesDropsOnlyTheMalformedEntry() {
        val raw = """[{"uniqueSongId":"a","title":"A","artist":"X"},""" +
            """{"title":"missing id"},""" +
            """"not an object",""" +
            """{"uniqueSongId":"c","title":"C","artist":"Z","playMode":"jukebox"}]"""

        val decoded = decodeFavorites(raw)

        assertEquals(listOf("a", "c"), decoded.map { it.jobId })
        assertEquals(FavoritePlayMode.Jukebox, decoded.last().playMode)
    }

    @Test
    fun decodeFavoritesFallsBackToEmptyOnMalformedJson() {
        assertTrue(decodeFavorites("{not-json").isEmpty())
        assertTrue(decodeFavorites("""{"favorites":[]}""").isEmpty())
        assertTrue(decodeFavorites(null).isEmpty())
    }

    @Test
    fun decodeFavoritesReadsTheWubMachinePlayMode() {
        val raw = """[{"uniqueSongId":"a","title":"A","artist":"X","playMode":"wubmachine"}]"""

        assertEquals(FavoritePlayMode.WubMachine, decodeFavorites(raw).single().playMode)
    }
}

package com.smnexstudio.panelglass.feature.studio.cover

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AniList's answers, read without the network: the shapes that decide what the cover screen can show. */
class AniListCoversTest {
    private val anilist = AniListCovers(OkHttpClient())

    @Test
    fun everyEntryKeepsItsOwnNameSoADoubtfulMatchIsVisible() {
        val body = """
            {"data":{"Page":{"media":[
              {"id":1,"title":{"romaji":"Solo Leveling","english":"Solo Leveling","native":"나 혼자만 레벨업"},"coverImage":{"large":"https://img/1.jpg","extraLarge":"https://img/1xl.jpg"}},
              {"id":2,"title":{"romaji":"Solo Leveling: Ragnarok","english":null,"native":null},"coverImage":{"large":"https://img/2.jpg","extraLarge":null}}
            ]}}}
        """.trimIndent()
        val covers = anilist.parse(body)
        assertEquals(listOf("Solo Leveling", "Solo Leveling: Ragnarok"), covers.map { it.title })
        assertEquals("https://img/1xl.jpg", covers.first().url)
        assertEquals("https://img/2.jpg", covers.last().url)
    }

    @Test
    fun anAnswerWithNoMediaIsNoCovers() {
        assertTrue(anilist.parse("""{"data":{"Page":{"media":[]}}}""").isEmpty())
    }

    @Test
    fun aBrokenAnswerIsNoCoversRatherThanACrash() {
        assertTrue(anilist.parse("<html>502</html>").isEmpty())
    }
}

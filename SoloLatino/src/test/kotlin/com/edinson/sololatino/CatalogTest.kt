package com.edinson.sololatino

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    @Test fun distinguishesRouteFromExpiredToken() {
        assertEquals("ruta", errorCategory("The route api/player-url could not be found."))
        assertEquals("caducado", errorCategory("Expired token secret"))
        assertEquals("JSON", errorCategory("private value"))
    }
    @Test fun errorSummaryKeepsResponsePrivate() {
        assertEquals("JSON", responseFormat("""  {"message":"private"}"""))
        assertEquals("HTML", responseFormat("<html>private</html>"))
        assertEquals("vacío", responseFormat("  "))
    }
    @Test fun searchWithoutAccentsOrTracking() {
        val doc = Jsoup.parse("""<a href="/pelicula/a?from=search">El último viaje</a>""", "https://sololatino.net/")
        val (title,url) = catalogLinks(doc).single()
        assertEquals("https://sololatino.net/pelicula/a",url)
        assertTrue(matchesTitle(title,"VIAJE ultimo"))
        assertFalse(matchesTitle(title,"viaje a Marte"))
        assertFalse(matchesTitle(title," "))
    }
    @Test fun recognizesMediaAndRejectsNonMedia() {
        assertEquals("hls", mediaType("https://example.org/demo.m3u8?q=1", ""))
        assertEquals("mp4", mediaType("https://example.org/demo", "video/mp4"))
        assertNull(mediaType("https://example.org/player?q=demo.mp4", "iframe"))
        assertNull(mediaType("javascript:demo", "mp4"))
    }
    @Test fun partialFailureAndNewVisit() {
        val c = Catalog()
        val denied = Result.failure<List<String>>(HttpFailure(403))
        assertTrue(c.section(true, false, "Inicio", denied).isEmpty())
        assertEquals(listOf("A"), c.section(false, false, "Películas", Result.success(listOf("A"))))
        assertTrue(c.section(false, true, "Series", denied).isEmpty())
        c.section(true, false, "Inicio", denied)
        val error = assertThrows(IllegalStateException::class.java) {
            c.section(false, true, "Series", denied)
        }
        assertEquals("Inicio 403 · Series 403", error.message)
    }

    @Test fun parsesCardsAndSkipsEpisodesAndDuplicates() {
        val doc = Jsoup.parse("""
            <div class="card"><a href="/pelicula/a"><img alt="poster"></a><p class="card__title">A</p></div>
            <a href="/serie/b"><img alt="B"></a>
            <a href="/serie/b/temporada-1/episodio-1" title="E1"></a>
            <a href="https://example.org/pelicula/a" title="C"></a>
        """, "https://sololatino.net/")
        assertEquals(listOf("A", "B"), catalogLinks(doc).map { it.first })
    }
}

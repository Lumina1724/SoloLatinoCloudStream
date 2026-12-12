package com.edinson.sololatino

import org.jsoup.nodes.Document
import java.util.concurrent.CancellationException

internal class Catalog {
    private val failures = mutableListOf<String>()
    private var loaded = false

    // CloudStream calls the sections in order when sequentialMainPage is enabled.
    fun <T> section(first: Boolean, last: Boolean, name: String, result: Result<List<T>>): List<T> {
        if (first) {
            failures.clear()
            loaded = false
        }
        val error = result.exceptionOrNull()
        if (error is CancellationException) throw error
        val entries = result.getOrNull().orEmpty()
        if (entries.isNotEmpty()) loaded = true
        else failures += "$name ${when (error) {
            is HttpFailure -> error.code.toString()
            null -> "sin fichas"
            else -> "error de carga"
        }}"
        if (last && !loaded) throw IllegalStateException(failures.joinToString(" · "))
        return entries
    }
}

internal class HttpFailure(val code: Int) : Exception("HTTP $code")

internal fun errorCategory(message: String): String {
    val text = message.lowercase()
    return when {
        listOf("route ", "ruta ", "route_not_found").any { it in text } -> "ruta"
        listOf("expired", "caduc", "expirad").any { it in text } -> "caducado"
        listOf("csrf", "session", "sesión").any { it in text } -> "sesión"
        "token" in text -> "token"
        "player" in text || "reproductor" in text -> "reproductor"
        "not found" in text || "no encontrado" in text -> "sin recurso"
        else -> "JSON"
    }
}

internal fun responseFormat(body: String): String = when (body.trimStart().firstOrNull()) {
    '{', '[' -> "JSON"
    '<' -> "HTML"
    null -> "vacío"
    else -> "texto"
}

internal fun catalogLinks(doc: Document) = doc.select(".card, a[href*=/pelicula/], a[href*=/serie/]")
    .mapNotNull { item ->
        val anchor = if (item.tagName() == "a") item else item.selectFirst("a[href]") ?: return@mapNotNull null
        val url = anchor.absUrl("href").substringBefore('?').substringBefore('#').trimEnd('/')
        if (!Regex("https://sololatino[.]net/(pelicula|serie)/[^/?#]+/?").matches(url)) return@mapNotNull null
        val img: org.jsoup.nodes.Element? = item.selectFirst("img")
        val title = item.selectFirst(".card__title")?.text().orEmpty()
            .ifBlank { img?.attr("alt").orEmpty() }.ifBlank { anchor.attr("title") }.ifBlank { anchor.text() }.trim()
        if (title.isBlank()) return@mapNotNull null
        Triple(title, url, img?.let { it.absUrl("data-src").ifBlank { it.absUrl("src") } })
    }.distinctBy { it.second }

internal fun matchesTitle(title: String, query: String): Boolean {
    fun words(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
    val terms = words(query)
    val name = words(title).joinToString(" ")
    return terms.isNotEmpty() && terms.all { name.contains(it) }
}

internal fun mediaType(url: String, hint: String): String? {
    val path = url.substringBefore('?').substringBefore('#').lowercase()
    if (!path.startsWith("https://")) return null
    return when {
        hint.lowercase() in setOf("hls", "m3u8", "application/x-mpegurl", "application/vnd.apple.mpegurl") || path.endsWith(".m3u8") -> "hls"
        hint.lowercase() in setOf("mp4", "video/mp4") || path.endsWith(".mp4") -> "mp4"
        else -> null
    }
}

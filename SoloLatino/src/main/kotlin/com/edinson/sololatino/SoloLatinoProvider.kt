package com.edinson.sololatino

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder
import java.net.URLDecoder
import java.util.concurrent.CancellationException

class SoloLatinoProvider : MainAPI() {
    override var mainUrl = "https://sololatino.net"
    override var name = "SoloLatino Fix"
    override var lang = "mx"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime, TvType.Cartoon)
    override val mainPage = mainPageOf(
        "$mainUrl/" to "Inicio",
        "$mainUrl/peliculas" to "Películas",
        "$mainUrl/series" to "Series",
        "$mainUrl/animes" to "Animes"
    )

    private fun absolute(raw: String, base: String): String? = try {
        URI(base).resolve(raw.trim()).takeIf {
            it.scheme in listOf("https", "http") && it.host != null && it.userInfo == null
        }?.toString()
    } catch (_: Exception) { null }

    private fun onSite(url: String): Boolean = try {
        URI(url).host.equals(URI(mainUrl).host, true)
    } catch (_: Exception) { false }

    private suspend fun page(url: String): Document {
        val response = app.get(url, timeout = 20)
        if (response.code !in 200..299) throw ErrorLoadingException("SoloLatino: HTTP ${response.code}")
        return Jsoup.parse(response.text, url)
    }

    private fun card(element: Element, base: String): SearchResponse? {
        val anchor = element.selectFirst("a[href]") ?: return null
        val url = absolute(anchor.attr("href"), base) ?: return null
        if (!onSite(url)) return null
        val title = element.selectFirst(".card__title")?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val type = if (url.contains("/pelicula/")) TvType.Movie else TvType.TvSeries
        return newMovieSearchResponse(title, url, type) {
            posterUrl = element.selectFirst("img")?.let { absolute(it.attr("data-src").ifBlank { it.attr("src") }, base) }
        }
    }

    private fun cards(doc: Document): List<SearchResponse> =
        doc.select("div.card").mapNotNull { card(it, doc.baseUri()) }.distinctBy { it.url }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = if (page <= 1) request.data else {
            val separator = if (request.data.contains('?')) '&' else '?'
            "${request.data}${separator}page=$page"
        }
        val doc = page(url)
        return newHomePageResponse(
            listOf(HomePageList(request.name, cards(doc))),
            doc.select("a[href*='page=']").any { it.text().contains('›') || it.text().contains("Siguiente", true) }
        )
    }

    override suspend fun search(query: String): List<SearchResponse> =
        cards(page("$mainUrl/buscar?q=${URLEncoder.encode(query, "UTF-8")}"))

    override suspend fun load(url: String): LoadResponse {
        if (!onSite(url)) throw ErrorLoadingException("Ficha fuera de SoloLatino")
        val doc = page(url)
        val title = doc.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw ErrorLoadingException("Título no encontrado")
        val poster = doc.selectFirst("meta[property=og:image]")?.attr("content")
            ?: doc.selectFirst("img.w-44")?.attr("src")
        val plot = doc.selectFirst("p.text-sm.leading-relaxed.max-w-2xl")?.text()
        if (url.contains("/pelicula/")) {
            return newMovieLoadResponse(title, url, TvType.Movie, url) {
                posterUrl = poster?.let { absolute(it, url) }
                this.plot = plot
            }
        }
        val episodes = doc.select("a.ep-item[href]").mapNotNull { item ->
            val episodeUrl = absolute(item.attr("href"), url) ?: return@mapNotNull null
            if (!onSite(episodeUrl)) return@mapNotNull null
            val seasonNumber = item.parents().firstOrNull { it.hasAttr("data-season-panel") }
                ?.attr("data-season-panel")?.toIntOrNull()
            newEpisode(episodeUrl) {
                name = item.selectFirst("p.text-sm.font-semibold")?.text()
                    ?: item.text().trim().ifBlank { "Episodio" }
                season = seasonNumber
                episode = Regex("episodio-(\\d+)").find(episodeUrl)?.groupValues?.get(1)?.toIntOrNull()
            }
        }.distinctBy { it.data }
        if (episodes.isEmpty()) throw ErrorLoadingException("No se encontraron episodios")
        return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
            posterUrl = poster?.let { absolute(it, url) }
            this.plot = plot
        }
    }

    private data class PlayerResult(val url: String = "", val type: String = "")

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        if (!onSite(data)) return false
        val doc = page(data)
        val buttons = doc.select("button.server-btn[data-player-token]")
        if (buttons.isEmpty()) return false
        val session = app.get("$mainUrl/sanctum/csrf-cookie", timeout = 20).cookies
        val xsrf = session["XSRF-TOKEN"]?.let { URLDecoder.decode(it, "UTF-8") } ?: return false
        val headers = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json",
            "Origin" to mainUrl,
            "Referer" to data,
            "X-XSRF-TOKEN" to xsrf
        )
        var found = 0
        for (button in buttons) {
            val token = button.attr("data-player-token")
            val label = button.text().trim().ifBlank { "Servidor" }
            try {
                val resolved = app.post("$mainUrl/api/player-url", headers = headers,
                    cookies = session, json = mapOf("t" to token)).parsedSafe<PlayerResult>() ?: continue
                val playerUrl = absolute(resolved.url, mainUrl) ?: continue
                if (resolved.type.equals("mp4", true) && playerUrl.startsWith("https://")) {
                    callback(newExtractorLink("SoloLatino", label, playerUrl) { referer = data })
                    found++
                    continue
                }
                val extracted = mutableListOf<ExtractorLink>()
                loadExtractor(playerUrl, data, subtitleCallback) { extracted.add(it) }
                if (extracted.isEmpty()) {
                    val playerDoc = page(playerUrl)
                    playerDoc.select("iframe[src]").forEach { frame ->
                        absolute(frame.attr("src"), playerUrl)?.let { frameUrl ->
                            loadExtractor(frameUrl, playerUrl, subtitleCallback) { extracted.add(it) }
                        }
                    }
                }
                for (link in extracted) {
                    if (link is DrmExtractorLink) continue
                    callback(newExtractorLink(link.source, "$label · ${link.name}", link.url, link.type) {
                        referer = link.referer
                        quality = link.quality
                        this.headers = link.headers
                        audioTracks = link.audioTracks
                        extractorData = link.extractorData
                    })
                    found++
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Another server may still work. */ }
        }
        return found > 0
    }
}

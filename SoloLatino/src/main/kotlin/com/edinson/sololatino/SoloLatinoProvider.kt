package com.edinson.sololatino

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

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
    override var sequentialMainPage = true
    private val catalog = Catalog()
    override val mainPage = mainPageOf(
        "$mainUrl/" to "Inicio",
        "$mainUrl/peliculas" to "Películas",
        "$mainUrl/series" to "Series",
        "$mainUrl/animes" to "Animes"
    )

    private fun absolute(raw: String, base: String): String? = try {
        if (raw.isBlank()) null else URI(base).resolve(raw.trim()).takeIf {
            it.scheme == "https" && it.host != null && it.userInfo == null
        }?.toString()
    } catch (_: Exception) { null }

    private fun onSite(url: String): Boolean = try {
        URI(url).host.equals(URI(mainUrl).host, true)
    } catch (_: Exception) { false }

    private suspend fun page(url: String): Document {
        val response = app.get(url, timeout = 20)
        if (response.code !in 200..299) throw HttpFailure(response.code)
        return Jsoup.parse(response.text, url)
    }


    private fun cards(doc: Document): List<SearchResponse> =
        catalogLinks(doc).map { (title, url, image) ->
            val type = if (url.contains("/pelicula/")) TvType.Movie else TvType.TvSeries
            newMovieSearchResponse(title, url, type) { posterUrl = image }
        }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = if (page <= 1) request.data else {
            val separator = if (request.data.contains('?')) '&' else '?'
            "${request.data}${separator}page=$page"
        }
        var doc: Document? = null
        val result = runCatching { cards(page(url).also { doc = it }) }
        val items = if (page > 1) result.getOrThrow() else try {
            catalog.section(request.data == mainPage.first().data, request.data == mainPage.last().data, request.name, result)
        } catch (e: CancellationException) { throw e }
        catch (e: IllegalStateException) { throw ErrorLoadingException("SoloLatino v3 · ${e.message}") }
        if (items.isEmpty()) return newHomePageResponse(emptyList<HomePageList>(), false)
        val document = requireNotNull(doc)
        return newHomePageResponse(
            listOf(HomePageList(request.name, items)),
            document.select("a[href*='page=']").any { it.text().contains('›') || it.text().contains("Siguiente", true) }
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
        val detail = app.get(data, timeout = 20)
        if (detail.code !in 200..299) throw ErrorLoadingException("Ficha HTTP ${detail.code}")
        val doc = Jsoup.parse(detail.text, data)
        val buttons = doc.select("button.server-btn[data-player-token]")
        if (buttons.isEmpty()) return false
        val session = if ("XSRF-TOKEN" in detail.cookies) detail.cookies else
            detail.cookies + app.get("$mainUrl/sanctum/csrf-cookie", cookies = detail.cookies, timeout = 20).cookies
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
                val response = app.post("$mainUrl/api/player-url", headers = headers,
                    cookies = session, json = mapOf("t" to token), timeout = 15)
                if (response.code !in 200..299) continue
                val resolved = response.parsedSafe<PlayerResult>() ?: continue
                val playerUrl = absolute(resolved.url, mainUrl) ?: continue
                val format = mediaType(playerUrl, resolved.type)
                if (format != null) {
                    val kind = if (format == "hls") ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
                    callback(newExtractorLink("SoloLatino", label, playerUrl, kind) { referer = data })
                    found++
                    continue
                }
                val extracted = mutableListOf<ExtractorLink>()
                loadExtractor(playerUrl, data, subtitleCallback) { extracted.add(it) }
                if (extracted.isEmpty()) {
                    val playerDoc = page(playerUrl)
                    for (source in playerDoc.select("video[src], video source[src]")) {
                        val src = absolute(source.attr("src"), playerUrl) ?: continue
                        val kind = when (mediaType(src, source.attr("type"))) {
                            "hls" -> ExtractorLinkType.M3U8
                            "mp4" -> ExtractorLinkType.VIDEO
                            else -> continue
                        }
                        extracted.add(newExtractorLink("SoloLatino", "HTML5", src, kind) { referer = playerUrl })
                    }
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

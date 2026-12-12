package com.edinson.sololatino

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

import com.lagradost.api.getContext
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.net.URLDecoder
import java.util.concurrent.CancellationException

class SoloLatinoProvider : MainAPI() {
    override var mainUrl = "https://sololatino.net"
    override var name = "SoloLatino Fix"
    override var lang = "es"
    override val hasQuickSearch = true
    private val recent = java.util.LinkedHashMap<String, SearchResponse>()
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
        catch (e: IllegalStateException) { throw ErrorLoadingException("SoloLatino v6 · ${e.message}") }
        if (items.isEmpty()) return newHomePageResponse(emptyList<HomePageList>(), false)
        synchronized(recent) {
            items.forEach { recent[it.url] = it }
            while (recent.size > 400) recent.remove(recent.keys.first())
        }
        val document = requireNotNull(doc)
        return newHomePageResponse(
            listOf(HomePageList(request.name, items)),
            document.select("a[href*='page=']").any { it.text().contains('›') || it.text().contains("Siguiente", true) }
        )
    }


    private fun local(query: String) = synchronized(recent) {
        recent.values.filter { matchesTitle(it.name, query) }
    }

    override suspend fun quickSearch(query: String): List<SearchResponse> = local(query).take(15)

    override suspend fun search(query: String): List<SearchResponse> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val cached = local(q)
        val remote = try {
            cards(page("$mainUrl/buscar?q=${URLEncoder.encode(q, "UTF-8")}"))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (cached.isEmpty()) throw e
            emptyList()
        }
        return (remote + cached).distinctBy { it.url }
    }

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

    private fun failure(reason: String): Boolean {
        val ctx = (getContext() as? Context)?.applicationContext ?: return false
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(ctx, "SoloLatino v6 · $reason", Toast.LENGTH_LONG).show()
        }
        return false
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        if (!onSite(data)) return false
        val initial = try {
            val init = app.get("$mainUrl/sanctum/csrf-cookie", referer = data,
                headers = mapOf("Accept" to "application/json"), timeout = 20)
            if (init.code !in 200..299) return failure("Sesión HTTP ${init.code}")
            init.cookies
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { return failure("Error de conexión de sesión") }
        val detail = try { app.get(data, cookies = initial, headers = mapOf("Cache-Control" to "no-cache"), timeout = 20) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { return failure("Error de conexión con la ficha") }
        if (detail.code !in 200..299) return failure("Ficha HTTP ${detail.code}")
        val doc = Jsoup.parse(detail.text, data)
        val buttons = doc.select("button.server-btn[data-player-token]")
        if (buttons.isEmpty()) return failure("Sin botones de servidor")
        val session = initial + detail.cookies
        val xsrf = session["XSRF-TOKEN"]?.let { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") } ?: return failure("Sin sesión de reproducción")
        val headers = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json",
            "Origin" to mainUrl,
            "Referer" to data,
            "X-XSRF-TOKEN" to xsrf
        )
        var found = 0
        val issues = linkedSetOf<String>()
        for ((index, button) in buttons.withIndex()) {
            val token = button.attr("data-player-token").trim()
            if (token.isEmpty()) {
                issues += "S${index + 1} sin identificador"
                continue
            }
            val label = button.text().trim().ifBlank { "Servidor" }
            var stage = "Solicitud"
            try {
                val response = app.post("$mainUrl/api/player-url", headers = headers,
                    cookies = session, json = mapOf("t" to token), timeout = 15, allowRedirects = false)

                if (response.code !in 200..299) {
                    val body = response.text
                    val format = try {
                        val err = JSONObject(body)
                        errorCategory(listOf("message", "error", "code", "detail").joinToString(" ") { err.optString(it) })
                    } catch (_: Exception) { responseFormat(body) }
                    issues += "S${index + 1} ${response.code} $format"
                    continue
                }
                stage = "Respuesta de servidor"
                val json = JSONObject(response.text)
                val result = json.optJSONObject("data") ?: json
                val playerUrl = absolute(result.optString("url"), mainUrl)
                if (playerUrl == null || result.optString("url") == "null") {
                    issues += "Sin URL de servidor"
                    continue
                }
                stage = "Reproductor ${URI(playerUrl).host}"
                val format = mediaType(playerUrl, result.optString("type"))
                if (format != null) {
                    val kind = if (format == "hls") ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
                    callback(newExtractorLink("SoloLatino", label, playerUrl, kind) { referer = data })
                    found++
                    continue
                }
                val extracted = mutableListOf<ExtractorLink>()
                loadExtractor(playerUrl, data, subtitleCallback) { extracted.add(it) }
                if (extracted.isEmpty()) {
                    val wrapper = app.get(playerUrl, referer = data, timeout = 15)
                    if (wrapper.code !in 200..299) throw HttpFailure(wrapper.code)
                    val playerDoc = Jsoup.parse(wrapper.text, wrapper.url)
                    for (source in playerDoc.select("video[src], video source[src]")) {
                        val src = absolute(source.attr("src"), wrapper.url) ?: continue
                        val kind = when (mediaType(src, source.attr("type"))) {
                            "hls" -> ExtractorLinkType.M3U8
                            "mp4" -> ExtractorLinkType.VIDEO
                            else -> continue
                        }
                        extracted.add(newExtractorLink("SoloLatino", "HTML5", src, kind) { referer = playerUrl })
                    }
                    for (frame in playerDoc.select("iframe[src], iframe[data-src]")) {
                        val src = frame.attr("data-src").ifBlank { frame.attr("src") }
                        val frameUrl = absolute(src, wrapper.url) ?: continue
                        when (mediaType(frameUrl, "")) {
                            "hls" -> extracted.add(newExtractorLink("SoloLatino", "HLS", frameUrl, ExtractorLinkType.M3U8) { referer = wrapper.url })
                            "mp4" -> extracted.add(newExtractorLink("SoloLatino", "MP4", frameUrl, ExtractorLinkType.VIDEO) { referer = wrapper.url })
                            else -> loadExtractor(frameUrl, wrapper.url, subtitleCallback) { extracted.add(it) }
                        }
                    }
                    if (extracted.isEmpty()) issues += "Sin fuente en ${URI(wrapper.url).host}"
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
            catch (e: HttpFailure) { issues += "$stage HTTP ${e.code}" }
            catch (_: Exception) { issues += stage }
        }
        return found > 0 || failure(issues.take(2).joinToString(" · ").ifBlank { "Sin fuente compatible" })
    }
}

package eu.kanade.tachiyomi.animeextension.en.catflix

import android.app.Application
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.utils.parseAs
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.lang.UnsupportedOperationException

/**
 * STAGE 2 — build/install verification only.
 * Popular/Latest/Search/Details/Episodes come straight from TMDB.
 * getHosterList calls edge.catflix.mov/sources WITHOUT x-cap-pass on purpose:
 * expect a clean "verification needed" failure here, not a crash. That proves
 * the network path + build + install all work before we add the Cap/Chicory
 * solver in stage 3.
 */
@Source
abstract class Catflix : AnimeHttpSource() {

    override val supportsLatest = true

    override val client = network.client

    override fun headersBuilder() = super.headersBuilder()
        .set("Referer", "$baseUrl/")

    // ============================== TMDB ===================================

    private val tmdbKey = "4d15cca3b68f75e9a08080dbe6a0568b"
    private val tmdbBase = "https://api.themoviedb.org/3"
    private val edgeBase = "https://edge.catflix.mov"

    // ============================== Popular =================================

    override fun popularAnimeRequest(page: Int): Request = GET("$tmdbBase/discover/movie?api_key=$tmdbKey&sort_by=popularity.desc&page=$page", headers)

    override fun popularAnimeParse(response: Response): AnimesPage {
        val list = response.parseAs<TmdbSearchResponse>().results
        val animes = list.map { it.toSAnime("movie") }
        return AnimesPage(animes, animes.isNotEmpty())
    }

    // ============================== Latest ===================================

    override fun latestUpdatesRequest(page: Int): Request = GET("$tmdbBase/discover/tv?api_key=$tmdbKey&sort_by=first_air_date.desc&page=$page", headers)

    override fun latestUpdatesParse(response: Response): AnimesPage {
        val list = response.parseAs<TmdbSearchResponse>().results
        val animes = list.map { it.toSAnime("tv") }
        return AnimesPage(animes, animes.isNotEmpty())
    }

    // =============================== Search ===================================

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        if (query.startsWith("https://")) {
            throw Exception("Deeplink not implemented yet")
        }
        return super.getSearchAnime(page, query, filters)
    }

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request = GET("$tmdbBase/search/multi?api_key=$tmdbKey&query=${java.net.URLEncoder.encode(query, "UTF-8")}&page=$page", headers)

    override fun searchAnimeParse(response: Response): AnimesPage {
        val list = response.parseAs<TmdbSearchResponse>().results
            .filter { it.mediaType == "movie" || it.mediaType == "tv" }
        val animes = list.map { it.toSAnime(it.mediaType!!) }
        return AnimesPage(animes, animes.isNotEmpty())
    }

    private fun TmdbResult.toSAnime(type: String): SAnime = SAnime.create().apply {
        url = "$type/$id"
        title = this@toSAnime.title ?: this@toSAnime.name ?: "Unknown"
        thumbnail_url = posterPath?.let { "https://image.tmdb.org/t/p/w500$it" }
    }

    // =========================== Anime Details ================================

    override fun animeDetailsRequest(anime: SAnime): Request = GET("$tmdbBase/${anime.url}?api_key=$tmdbKey", headers)

    override fun getAnimeUrl(anime: SAnime): String = "$baseUrl/${anime.url}"

    override fun animeDetailsParse(response: Response): SAnime {
        val d = response.parseAs<TmdbDetails>()
        return SAnime.create().apply {
            title = d.title ?: d.name ?: "Unknown"
            description = d.overview
            genre = d.genres.joinToString(", ") { it.name }
            thumbnail_url = d.posterPath?.let { "https://image.tmdb.org/t/p/w500$it" }
        }
    }

    // ============================== Episodes ===================================

    // Overriding the suspend wrapper directly (same pattern as AniDB) so we can
    // make several TMDB calls (one per season) instead of a single request/parse pair.
    override suspend fun getEpisodeList(anime: SAnime): List<SEpisode> {
        val (type, id) = anime.url.split("/", limit = 2)

        if (type == "movie") {
            return listOf(
                SEpisode.create().apply {
                    url = "movie/$id"
                    name = "Movie"
                    episode_number = 1f
                },
            )
        }

        val details = client.get("$tmdbBase/tv/$id?api_key=$tmdbKey".toHttpUrl()).parseAs<TmdbDetails>()
        val seasons = details.seasons.orEmpty().filter { it.seasonNumber > 0 }

        val episodes = mutableListOf<SEpisode>()
        for (season in seasons) {
            val seasonData = client.get(
                "$tmdbBase/tv/$id/season/${season.seasonNumber}?api_key=$tmdbKey".toHttpUrl(),
            ).parseAs<TmdbSeasonDetails>()

            seasonData.episodes.forEach { ep ->
                episodes.add(
                    SEpisode.create().apply {
                        url = "tv/$id/${season.seasonNumber}/${ep.episodeNumber}"
                        name = "S${season.seasonNumber} E${ep.episodeNumber}" +
                            (ep.name?.let { " - $it" } ?: "")
                        episode_number = (season.seasonNumber * 1000 + ep.episodeNumber).toFloat()
                        date_upload = 0L
                    },
                )
            }
        }
        return episodes.sortedBy { it.episode_number }
    }

    override fun episodeListRequest(anime: SAnime): Request = throw UnsupportedOperationException()
    override fun episodeListParse(response: Response): List<SEpisode> = throw UnsupportedOperationException()
    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()
    override fun getEpisodeUrl(episode: SEpisode): String = "$baseUrl/watch/${episode.url}"

    // ============================ Video Links (STAGE 2: no cap-pass yet) =======

    // Loaded once from assets/cap-hashwx.wasm (bundled in the APK; this is the
    // real file served by catflix.mov/vendor/cap-hashwx.wasm?v=1).
    private val hashwxWasm: ByteArray by lazy {
        android.util.Log.d("CatflixCap", "loading cap-hashwx.wasm from assets...")
        try {
            val app = uy.kohesive.injekt.Injekt.get<android.app.Application>()
            android.util.Log.d("CatflixCap", "got Application: $app")
            val bytes = app.assets.open("cap-hashwx.wasm").use { it.readBytes() }
            android.util.Log.d("CatflixCap", "loaded wasm asset, size=${bytes.size}")
            bytes
        } catch (e: Throwable) {
            android.util.Log.e("CatflixCap", "FAILED to load cap-hashwx.wasm asset", e)
            throw e
        }
    }

    override suspend fun getHosterList(episode: SEpisode): List<Hoster> {
        android.util.Log.d("CatflixCap", "getHosterList called for episode.url=${episode.url}")
        try {
            // episode.url is "movie/<id>" or "tv/<id>/<season>/<ep>"
            val parts = episode.url.split("/")
            val type = parts[0]
            val tmdbId = parts[1]

            val url = if (type == "movie") {
                "$edgeBase/sources?tmdbId=$tmdbId&type=movie"
            } else {
                "$edgeBase/sources?tmdbId=$tmdbId&type=tv&season=${parts[2]}&episode=${parts[3]}"
            }
            android.util.Log.d("CatflixCap", "sources url: $url")

            val capPass = CapSolver.getPass(client, hashwxWasm)
            android.util.Log.d("CatflixCap", "got cap pass, len=${capPass.length}")
            val request = GET(url, headers).newBuilder()
                .addHeader("x-cap-pass", capPass)
                .build()

            val response = client.newCall(request).awaitSuccess()
            val sources = response.parseAs<CatflixSourcesResponse>().sources
            android.util.Log.d("CatflixCap", "sources.size=${sources.size}")

            return sources.mapIndexed { i, s ->
                Hoster(
                    hosterUrl = s.url ?: "",
                    hosterName = s.quality ?: "Server ${i + 1}",
                )
            }
        } catch (e: Throwable) {
            android.util.Log.e("CatflixCap", "getHosterList FAILED", e)
            throw e
        }
    }

    override fun hosterListRequest(episode: SEpisode): Request = throw UnsupportedOperationException()
    override fun hosterListParse(response: Response): List<Hoster> = throw UnsupportedOperationException()

    override suspend fun getVideoList(hoster: Hoster): List<Video> {
        if (hoster.hosterUrl.isBlank()) return emptyList()
        return listOf(
            Video(
                hoster.hosterUrl,
                hoster.hosterName,
                hoster.hosterUrl,
                headers = headers.newBuilder().set("Referer", "$baseUrl/").build(),
            ),
        )
    }

    override fun videoListParse(response: Response, hoster: Hoster): List<Video> = throw UnsupportedOperationException()
}

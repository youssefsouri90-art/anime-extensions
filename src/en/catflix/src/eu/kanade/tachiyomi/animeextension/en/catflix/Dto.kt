package eu.kanade.tachiyomi.animeextension.en.catflix

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class TmdbSearchResponse(
    val results: List<TmdbResult> = emptyList(),
)

@Serializable
class TmdbResult(
    val id: Long,
    val title: String? = null,
    val name: String? = null,
    @SerialName("media_type") val mediaType: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    val overview: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
)

@Serializable
class TmdbDetails(
    val id: Long,
    val title: String? = null,
    val name: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    val overview: String? = null,
    val genres: List<TmdbGenre> = emptyList(),
    val seasons: List<TmdbSeason>? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
)

@Serializable
class TmdbGenre(val name: String)

@Serializable
class TmdbSeason(
    @SerialName("season_number") val seasonNumber: Int,
    @SerialName("episode_count") val episodeCount: Int,
)

@Serializable
class TmdbSeasonDetails(
    val episodes: List<TmdbEpisode> = emptyList(),
)

@Serializable
class TmdbEpisode(
    @SerialName("episode_number") val episodeNumber: Int,
    val name: String? = null,
    @SerialName("air_date") val airDate: String? = null,
)

@Serializable
class CatflixSource(
    val url: String? = null,
    val quality: String? = null,
)

@Serializable
class CatflixSourcesResponse(
    val sources: List<CatflixSource> = emptyList(),
)

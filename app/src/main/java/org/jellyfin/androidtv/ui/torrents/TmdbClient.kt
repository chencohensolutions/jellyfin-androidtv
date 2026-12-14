package org.jellyfin.androidtv.ui.torrents

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.preference.UserPreferences
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Looks up movies and TV shows on TMDB. Disabled when no API key is set. */
class TmdbClient(
	private val userPreferences: UserPreferences,
) {
	private val json = Json {
		ignoreUnknownKeys = true
		coerceInputValues = true
		explicitNulls = false
	}
	private val searchCache = ConcurrentHashMap<String, Result<TmdbInfo?>>()
	private val detailsCache = ConcurrentHashMap<String, DetailsDto>()

	/** The user's own key, else the public key Jellyfin server's built-in TMDB plugin ships with. */
	private val apiKey get() = userPreferences[UserPreferences.tmdbApiKey].trim().ifEmpty { JELLYFIN_TMDB_API_KEY }
	val isConfigured get() = apiKey.isNotEmpty()

	/** Best match for a parsed title, or null. Results (including misses) are cached. */
	suspend fun find(type: String, title: String, year: Int): TmdbInfo? {
		if (!isConfigured || title.isBlank()) return null
		val cacheKey = "$type|${title.lowercase(Locale.ROOT)}|$year"
		searchCache[cacheKey]?.let { return it.getOrNull() }
		val result = runCatching {
			search(type, title, year) ?: if (year != 0) search(type, title, 0) else null
		}
		// Don't cache network errors, so a later search can retry.
		if (result.isSuccess) searchCache[cacheKey] = result
		return result.getOrNull()
	}

	suspend fun details(type: String, id: Int): DetailsDto? {
		if (!isConfigured) return null
		val cacheKey = "$type|$id"
		detailsCache[cacheKey]?.let { return it }
		val path = if (type == TorrentMovieDto.TYPE_TV) "tv" else "movie"
		val raw = runCatching {
			json.decodeFromString<RawDetails>(get("/$path/$id", mapOf("append_to_response" to "credits,external_ids")))
		}.getOrNull() ?: return null
		val isTv = type == TorrentMovieDto.TYPE_TV
		val details = DetailsDto(
			tagline = raw.tagline,
			overview = raw.overview,
			genres = raw.genres.map { it.name },
			runtimeMinutes = if (isTv) raw.episodeRunTime.firstOrNull() ?: 0 else raw.runtime,
			releaseDate = if (isTv) raw.firstAirDate else raw.releaseDate,
			status = raw.status,
			originalLanguage = raw.originalLanguage,
			countries = raw.productionCountries.map { it.name },
			directors = if (isTv) raw.createdBy.map { it.name } else raw.credits.crew.filter { it.job == "Director" }.map { it.name },
			cast = raw.credits.cast.take(MAX_CAST).map {
				PersonDto(it.name, it.character, it.profilePath?.let { p -> IMAGE_BASE + "w185" + p })
			},
			rating = raw.voteAverage,
			voteCount = raw.voteCount,
			seasons = raw.numberOfSeasons,
			episodes = raw.numberOfEpisodes,
			imdbId = raw.imdbId ?: raw.externalIds.imdbId,
		)
		detailsCache[cacheKey] = details
		return details
	}

	private suspend fun search(type: String, title: String, year: Int): TmdbInfo? {
		val isTv = type == TorrentMovieDto.TYPE_TV
		val params = buildMap {
			put("query", title)
			put("include_adult", "false")
			if (year != 0) put(if (isTv) "first_air_date_year" else "year", year.toString())
		}
		val response = json.decodeFromString<SearchResponse>(get(if (isTv) "/search/tv" else "/search/movie", params))
		return response.results.firstOrNull()?.toInfo(type)
	}

	/** This week's trending movies or TV shows. English titles, since torrents are named in English. */
	suspend fun trending(type: String): List<TmdbInfo> {
		if (!isConfigured) return emptyList()
		val path = if (type == TorrentMovieDto.TYPE_TV) "/trending/tv/week" else "/trending/movie/week"
		return list(path, mapOf("language" to LIST_LANGUAGE), type)
	}

	/** Popular movies released digitally (streaming or purchase) in the last few weeks. */
	suspend fun newDigitalMovies(): List<TmdbInfo> {
		if (!isConfigured) return emptyList()
		val today = LocalDate.now()
		val params = mapOf(
			"language" to LIST_LANGUAGE,
			"with_release_type" to "4|5",
			"release_date.gte" to today.minusDays(NEW_DIGITAL_DAYS).toString(),
			"release_date.lte" to today.toString(),
			"sort_by" to "popularity.desc",
			"vote_count.gte" to "10",
			"include_adult" to "false",
		)
		return list("/discover/movie", params, TorrentMovieDto.TYPE_MOVIE)
	}

	private suspend fun list(path: String, params: Map<String, String>, type: String): List<TmdbInfo> =
		json.decodeFromString<SearchResponse>(get(path, params)).results.map { it.toInfo(type) }

	private fun SearchItem.toInfo(type: String): TmdbInfo {
		val isTv = type == TorrentMovieDto.TYPE_TV
		val date = if (isTv) firstAirDate else releaseDate
		return TmdbInfo(
			id = id,
			mediaType = type,
			title = (if (isTv) name else title).orEmpty(),
			year = date?.take(4)?.toIntOrNull() ?: 0,
			overview = overview,
			posterUrl = posterPath?.let { IMAGE_BASE + "w500" + it },
			backdropUrl = backdropPath?.let { IMAGE_BASE + "w1280" + it },
			rating = voteAverage,
		)
	}

	private suspend fun get(path: String, params: Map<String, String>): String = withContext(Dispatchers.IO) {
		val key = apiKey
		// v4 read access tokens are long JWTs sent as a bearer token; v3 keys go in the query.
		val bearer = key.length > V3_KEY_MAX_LENGTH
		// A "language" in params overrides the device language.
		val all = mapOf("language" to Locale.getDefault().toLanguageTag()) + params + (if (bearer) emptyMap() else mapOf("api_key" to key))
		val query = all.entries.joinToString("&") { (k, v) -> "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}" }
		val connection = URL("$API_BASE$path?$query").openConnection() as HttpURLConnection
		try {
			connection.connectTimeout = TIMEOUT_MS
			connection.readTimeout = TIMEOUT_MS
			connection.setRequestProperty("Accept", "application/json")
			if (bearer) connection.setRequestProperty("Authorization", "Bearer $key")
			val code = connection.responseCode
			if (code != HttpURLConnection.HTTP_OK) throw java.io.IOException("TMDB returned HTTP $code")
			connection.inputStream.bufferedReader().use { it.readText() }
		} finally {
			connection.disconnect()
		}
	}

	@Serializable
	private data class SearchResponse(val results: List<SearchItem> = emptyList())

	@Serializable
	private data class SearchItem(
		val id: Int = 0,
		val title: String? = null,
		val name: String? = null,
		@SerialName("release_date") val releaseDate: String? = null,
		@SerialName("first_air_date") val firstAirDate: String? = null,
		val overview: String? = null,
		@SerialName("poster_path") val posterPath: String? = null,
		@SerialName("backdrop_path") val backdropPath: String? = null,
		@SerialName("vote_average") val voteAverage: Double = 0.0,
	)

	@Serializable
	private data class Named(val name: String = "")

	@Serializable
	private data class CastRaw(
		val name: String = "",
		val character: String? = null,
		@SerialName("profile_path") val profilePath: String? = null,
	)

	@Serializable
	private data class CrewRaw(val name: String = "", val job: String = "")

	@Serializable
	private data class Credits(val cast: List<CastRaw> = emptyList(), val crew: List<CrewRaw> = emptyList())

	@Serializable
	private data class ExternalIds(@SerialName("imdb_id") val imdbId: String? = null)

	@Serializable
	private data class RawDetails(
		val tagline: String? = null,
		val overview: String? = null,
		val runtime: Int = 0,
		@SerialName("episode_run_time") val episodeRunTime: List<Int> = emptyList(),
		@SerialName("release_date") val releaseDate: String? = null,
		@SerialName("first_air_date") val firstAirDate: String? = null,
		val status: String? = null,
		@SerialName("original_language") val originalLanguage: String? = null,
		@SerialName("vote_average") val voteAverage: Double = 0.0,
		@SerialName("vote_count") val voteCount: Int = 0,
		@SerialName("number_of_seasons") val numberOfSeasons: Int = 0,
		@SerialName("number_of_episodes") val numberOfEpisodes: Int = 0,
		@SerialName("imdb_id") val imdbId: String? = null,
		val genres: List<Named> = emptyList(),
		@SerialName("production_countries") val productionCountries: List<Named> = emptyList(),
		@SerialName("created_by") val createdBy: List<Named> = emptyList(),
		@SerialName("external_ids") val externalIds: ExternalIds = ExternalIds(),
		val credits: Credits = Credits(),
	)

	private companion object {
		const val API_BASE = "https://api.themoviedb.org/3"
		const val IMAGE_BASE = "https://image.tmdb.org/t/p/"
		const val TIMEOUT_MS = 15_000
		const val MAX_CAST = 12
		const val V3_KEY_MAX_LENGTH = 40
		const val LIST_LANGUAGE = "en-US"
		const val NEW_DIGITAL_DAYS = 42L

		// Same key as Jellyfin server's TmdbUtils.ApiKey (MediaBrowser.Providers/Plugins/Tmdb).
		const val JELLYFIN_TMDB_API_KEY = "4219e299c89411838049ab0dab19ebd5"
	}
}

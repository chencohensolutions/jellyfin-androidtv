package org.jellyfin.androidtv.ui.torrents

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.preference.UserPreferences
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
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
				PersonDto(it.name, it.character, it.profilePath?.let { p -> IMAGE_BASE + "w185" + p }, it.id)
			},
			directorPeople = if (isTv) {
				raw.createdBy.map { PersonDto(it.name, null, it.profilePath?.let { p -> IMAGE_BASE + "w185" + p }, it.id) }
			} else {
				raw.credits.crew.filter { it.job == "Director" }.toPeople()
			},
			writers = raw.credits.crew.filter { it.department == "Writing" }.toPeople().take(MAX_WRITERS),
			producers = raw.credits.crew.filter { it.job == "Producer" }.toPeople().take(MAX_PRODUCERS),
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
		val items = list(path, mapOf("language" to LIST_LANGUAGE), type)
		// Trending movies are often still in cinemas or unreleased; keep only those out on digital.
		return if (type == TorrentMovieDto.TYPE_TV) items else items.onlyDigital()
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
		return list("/discover/movie", params, TorrentMovieDto.TYPE_MOVIE).onlyDigital()
	}

	/** The most popular movies of [year] that are already out on digital. */
	suspend fun popularMovies(year: Int): List<TmdbInfo> {
		if (!isConfigured) return emptyList()
		val params = mapOf(
			"language" to LIST_LANGUAGE,
			"primary_release_year" to year.toString(),
			"with_release_type" to "4|5",
			"release_date.lte" to LocalDate.now().toString(),
			"sort_by" to "popularity.desc",
			"vote_count.gte" to "10",
			"include_adult" to "false",
		)
		return list("/discover/movie", params, TorrentMovieDto.TYPE_MOVIE).onlyDigital()
	}

	/** Popular shows whose first season started within the last year. */
	suspend fun newShows(): List<TmdbInfo> {
		if (!isConfigured) return emptyList()
		val today = LocalDate.now()
		val params = mapOf(
			"language" to LIST_LANGUAGE,
			"first_air_date.gte" to today.minusDays(NEW_SHOW_DAYS).toString(),
			"first_air_date.lte" to today.toString(),
			"sort_by" to "popularity.desc",
			"vote_count.gte" to "10",
			"include_adult" to "false",
		)
		return list("/discover/tv", params, TorrentMovieDto.TYPE_TV)
	}

	private val digitalCache = ConcurrentHashMap<Int, Boolean>()

	/** Keeps the movies that already have a digital or physical release (TMDB release types 4 and 5) in any country. */
	private suspend fun List<TmdbInfo>.onlyDigital(): List<TmdbInfo> = coroutineScope {
		val semaphore = Semaphore(RELEASE_CHECK_PARALLELISM)
		map { info -> async { info.takeIf { semaphore.withPermit { isOutOnDigital(info.id) } } } }.awaitAll().filterNotNull()
	}

	private suspend fun isOutOnDigital(id: Int): Boolean {
		digitalCache[id]?.let { return it }
		val now = Instant.now()
		val result = runCatching {
			json.decodeFromString<ReleaseDatesResponse>(get("/movie/$id/release_dates", emptyMap())).results.any { country ->
				country.releaseDates.any { release ->
					release.type in DIGITAL_RELEASE_TYPES &&
						runCatching { Instant.parse(release.releaseDate) }.getOrNull()?.let { it <= now } == true
				}
			}
		}
		// Network errors aren't cached, so the next load can retry.
		result.getOrNull()?.let { digitalCache[id] = it }
		return result.getOrDefault(false)
	}

	@Serializable
	private data class ReleaseDatesResponse(val results: List<CountryReleases> = emptyList())

	@Serializable
	private data class CountryReleases(@SerialName("release_dates") val releaseDates: List<ReleaseDate> = emptyList())

	@Serializable
	private data class ReleaseDate(
		val type: Int = 0,
		@SerialName("release_date") val releaseDate: String = "",
	)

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

	/** One entry per person, listing all their jobs, e.g. "Screenplay, Story". */
	private fun List<CrewRaw>.toPeople(): List<PersonDto> = groupBy { it.id }.map { (id, jobs) ->
		val first = jobs.first()
		PersonDto(first.name, jobs.map { it.job }.distinct().joinToString(", "), first.profilePath?.let { IMAGE_BASE + "w185" + it }, id)
	}

	/** A person's details and filmography, grouped by department. */
	suspend fun person(id: Int): PersonDetailsDto? {
		if (!isConfigured) return null
		personCache[id]?.let { return it }
		val raw = runCatching {
			json.decodeFromString<RawPerson>(
				get("/person/$id", mapOf("append_to_response" to "combined_credits", "language" to LIST_LANGUAGE)),
			)
		}.getOrNull() ?: return null

		fun credits(entries: List<RawCredit>, role: (List<RawCredit>) -> String?): List<CreditDto> = entries
			.filter { !it.video && (it.mediaType == "movie" || it.mediaType == "tv") }
			.groupBy { it.mediaType + it.id }
			.map { (_, list) ->
				val first = list.first()
				val type = if (first.mediaType == "tv") TorrentMovieDto.TYPE_TV else TorrentMovieDto.TYPE_MOVIE
				CreditDto(
					info = first.toInfo(type),
					role = role(list),
					episodes = list.sumOf { it.episodeCount },
					popularity = first.popularity,
					date = first.releaseDate ?: first.firstAirDate,
				)
			}
			// Newest first; titles without a date (unannounced) go last.
			.sortedWith(compareByDescending<CreditDto> { it.date.orEmpty() })

		val crew = raw.combinedCredits.crew
		val person = PersonDetailsDto(
			id = raw.id,
			name = raw.name,
			biography = raw.biography,
			profileUrl = raw.profilePath?.let { IMAGE_BASE + "h632" + it },
			knownFor = raw.knownForDepartment,
			birthday = raw.birthday,
			placeOfBirth = raw.placeOfBirth,
			// Skip talk shows and award ceremonies where actors appear as themselves.
			acting = credits(raw.combinedCredits.cast.filter { it.character?.contains("Self", ignoreCase = true) != true }) { list ->
				list.mapNotNull { it.character?.takeIf(String::isNotBlank) }.distinct().joinToString(" / ").ifEmpty { null }
			},
			directing = credits(crew.filter { it.job == "Director" }) { null },
			writing = credits(crew.filter { it.department == "Writing" }) { list -> list.mapNotNull { it.job }.distinct().joinToString(", ") },
			// Producers often have hundreds of credits: keep their 5 most popular.
			producing = credits(crew.filter { it.job == "Producer" || it.job == "Executive Producer" }) { list ->
				list.mapNotNull { it.job }.distinct().joinToString(", ")
			}.sortedByDescending { it.popularity }.take(MAX_PRODUCER_CREDITS),
		)
		personCache[id] = person
		return person
	}

	private val personCache = ConcurrentHashMap<Int, PersonDetailsDto>()
	private val runtimeCache = ConcurrentHashMap<Int, Int>()

	/**
	 * Drops short films (movies of [SHORT_FILM_MAX_MINUTES] or less, the Academy's definition) from [credits].
	 * Credits don't carry a runtime, so each movie's is looked up; TV shows and movies with no known runtime are kept.
	 */
	suspend fun withoutShortFilms(credits: List<CreditDto>): List<CreditDto> = coroutineScope {
		val semaphore = Semaphore(RELEASE_CHECK_PARALLELISM)
		credits.map { credit ->
			async<CreditDto?> {
				if (credit.info.mediaType != TorrentMovieDto.TYPE_MOVIE) {
					credit
				} else {
					val runtime = semaphore.withPermit { movieRuntime(credit.info.id) }
					credit.takeUnless { runtime in 1..SHORT_FILM_MAX_MINUTES }
				}
			}
		}.awaitAll().filterNotNull()
	}

	private suspend fun movieRuntime(id: Int): Int {
		runtimeCache[id]?.let { return it }
		detailsCache["${TorrentMovieDto.TYPE_MOVIE}|$id"]?.let { return it.runtimeMinutes }
		val result = runCatching { json.decodeFromString<RawRuntime>(get("/movie/$id", emptyMap())).runtime }
		// Network errors aren't cached, so the next load can retry.
		result.getOrNull()?.let { runtimeCache[id] = it }
		return result.getOrDefault(0)
	}

	@Serializable
	private data class RawRuntime(val runtime: Int = 0)

	private fun RawCredit.toInfo(type: String): TmdbInfo {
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

	@Serializable
	private data class RawPerson(
		val id: Int = 0,
		val name: String = "",
		val biography: String? = null,
		val birthday: String? = null,
		@SerialName("place_of_birth") val placeOfBirth: String? = null,
		@SerialName("profile_path") val profilePath: String? = null,
		@SerialName("known_for_department") val knownForDepartment: String? = null,
		@SerialName("combined_credits") val combinedCredits: RawCombinedCredits = RawCombinedCredits(),
	)

	@Serializable
	private data class RawCombinedCredits(val cast: List<RawCredit> = emptyList(), val crew: List<RawCredit> = emptyList())

	@Serializable
	private data class RawCredit(
		val id: Int = 0,
		@SerialName("media_type") val mediaType: String = "",
		val title: String? = null,
		val name: String? = null,
		@SerialName("release_date") val releaseDate: String? = null,
		@SerialName("first_air_date") val firstAirDate: String? = null,
		val overview: String? = null,
		@SerialName("poster_path") val posterPath: String? = null,
		@SerialName("backdrop_path") val backdropPath: String? = null,
		@SerialName("vote_average") val voteAverage: Double = 0.0,
		val popularity: Double = 0.0,
		val video: Boolean = false,
		val character: String? = null,
		val job: String? = null,
		val department: String? = null,
		@SerialName("episode_count") val episodeCount: Int = 0,
	)

	@Serializable
	private data class Named(val name: String = "")

	@Serializable
	private data class CreatorRaw(
		val id: Int = 0,
		val name: String = "",
		@SerialName("profile_path") val profilePath: String? = null,
	)

	@Serializable
	private data class CastRaw(
		val id: Int = 0,
		val name: String = "",
		val character: String? = null,
		@SerialName("profile_path") val profilePath: String? = null,
	)

	@Serializable
	private data class CrewRaw(
		val id: Int = 0,
		val name: String = "",
		val job: String = "",
		val department: String = "",
		@SerialName("profile_path") val profilePath: String? = null,
	)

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
		@SerialName("created_by") val createdBy: List<CreatorRaw> = emptyList(),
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
		const val NEW_SHOW_DAYS = 365L
		const val RELEASE_CHECK_PARALLELISM = 6
		const val SHORT_FILM_MAX_MINUTES = 40
		const val MAX_WRITERS = 6
		const val MAX_PRODUCERS = 5
		const val MAX_PRODUCER_CREDITS = 5
		val DIGITAL_RELEASE_TYPES = 4..5

		// Same key as Jellyfin server's TmdbUtils.ApiKey (MediaBrowser.Providers/Plugins/Tmdb).
		const val JELLYFIN_TMDB_API_KEY = "4219e299c89411838049ab0dab19ebd5"
	}
}

package org.jellyfin.androidtv.ui.torrents

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.preference.UserPreferences
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

@Serializable
data class TmdbInfo(
	@SerialName("tmdb_id") val id: Int = 0,
	@SerialName("media_type") val mediaType: String? = null,
	val title: String = "",
	val year: Int = 0,
	val overview: String? = null,
	@SerialName("poster_url") val posterUrl: String? = null,
	@SerialName("backdrop_url") val backdropUrl: String? = null,
	val rating: Double = 0.0,
)

@Serializable
data class PersonDto(
	val name: String = "",
	val character: String? = null,
	@SerialName("profile_url") val profileUrl: String? = null,
)

@Serializable
data class DetailsDto(
	val tagline: String? = null,
	val overview: String? = null,
	val genres: List<String>? = null,
	@SerialName("runtime_minutes") val runtimeMinutes: Int = 0,
	@SerialName("release_date") val releaseDate: String? = null,
	val status: String? = null,
	@SerialName("original_language") val originalLanguage: String? = null,
	val countries: List<String>? = null,
	val directors: List<String>? = null,
	val cast: List<PersonDto>? = null,
	val rating: Double = 0.0,
	@SerialName("vote_count") val voteCount: Int = 0,
	val seasons: Int = 0,
	val episodes: Int = 0,
	@SerialName("imdb_id") val imdbId: String? = null,
)

@Serializable
data class ParsedInfo(
	val title: String = "",
	val year: Int = 0,
	val type: String? = null,
	val season: Int = 0,
	val episode: Int = 0,
	val resolution: String? = null,
	val source: String? = null,
	val codec: String? = null,
	val hdr: String? = null,
)

@Serializable
data class TorrentDto(
	val id: String,
	val name: String,
	val size: Long = 0,
	val seeds: Int = 0,
	val leechers: Int = 0,
	val engine: String? = null,
	@SerialName("first_seen") val firstSeen: String? = null,
	val parsed: ParsedInfo = ParsedInfo(),
	/** "S01E02", "S01" for a season pack, null for movies. */
	val episode: String? = null,
	@SerialName("movie_key") val movieKey: String = "",
)

@Serializable
data class DownloadDto(
	@SerialName("torrent_id") val torrentId: String,
	@SerialName("movie_key") val movieKey: String = "",
	val name: String = "",
	val state: String = "",
	val progress: Double = 0.0,
	@SerialName("dl_speed") val dlSpeed: Long = 0,
	@SerialName("eta_seconds") val etaSeconds: Long = 0,
	val size: Long = 0,
	val error: String? = null,
	val type: String? = null,
	val title: String? = null,
	val year: Int = 0,
	@SerialName("tmdb_id") val tmdbId: Int = 0,
) {
	val isActive get() = state == STATE_QUEUED || state == STATE_DOWNLOADING || state == STATE_PAUSED
	val isCompleted get() = state == STATE_COMPLETED

	companion object {
		const val STATE_QUEUED = "queued"
		const val STATE_DOWNLOADING = "downloading"
		const val STATE_PAUSED = "paused"
		const val STATE_COMPLETED = "completed"
	}
}

@Serializable
data class TorrentMovieDto(
	val key: String,
	val type: String = TYPE_MOVIE,
	val title: String = "",
	val year: Int = 0,
	val tmdb: TmdbInfo? = null,
	val details: DetailsDto? = null,
	val torrents: List<TorrentDto>? = null,
	val downloads: List<DownloadDto>? = null,
	@SerialName("max_seeds") val maxSeeds: Int = 0,
) {
	val torrentList get() = torrents.orEmpty()
	val downloadList get() = downloads.orEmpty()
	val posterUrl get() = tmdb?.posterUrl
	val displayTitle get() = title.ifBlank { tmdb?.title.orEmpty() }

	/** The download to show on the movie card: an active one first, else a completed one. */
	val primaryDownload get() = downloadList.firstOrNull { it.isActive } ?: downloadList.firstOrNull()

	/** The best resolution among this movie's torrents, e.g. "2160p". */
	val bestResolution: String?
		get() = torrentList.mapNotNull { it.parsed.resolution }.maxByOrNull { it.removeSuffix("p").toIntOrNull() ?: 0 }

	fun downloadFor(torrentId: String) = downloadList.firstOrNull { it.torrentId == torrentId }

	val isTv get() = type == TYPE_TV

	companion object {
		const val TYPE_MOVIE = "movie"
		const val TYPE_TV = "tv"
	}
}

@Serializable
data class SearchJobDto(
	val id: String,
	val query: String = "",
	val status: String = "",
	val error: String? = null,
	val items: List<TorrentMovieDto>? = null,
) {
	val isRunning get() = status == "running"
	val isError get() = status == "error"
}

@Serializable
private data class SearchRequestDto(val query: String, val category: String)

class TorrentServerException(message: String) : IOException(message)

/**
 * Client for the movie-scraper torrent-server REST API. The server address and API key
 * come from [UserPreferences] so they can be changed at runtime.
 */
class TorrentServerApi(
	private val userPreferences: UserPreferences,
) {
	private val json = Json {
		ignoreUnknownKeys = true
		coerceInputValues = true
		explicitNulls = false
	}

	val isConfigured get() = baseUrl.isNotBlank()

	private val baseUrl get() = normalizeUrl(userPreferences[UserPreferences.torrentServerUrl])
	private val apiKey get() = userPreferences[UserPreferences.torrentServerApiKey]

	suspend fun movies(): List<TorrentMovieDto> = json.decodeFromString(request("GET", "/api/movies"))

	suspend fun movie(key: String): TorrentMovieDto = json.decodeFromString(request("GET", "/api/movies/${encode(key)}"))

	/** Starts a one-off search on the server; poll [searchJob] for results. */
	suspend fun startSearch(query: String): SearchJobDto =
		json.decodeFromString(request("POST", "/api/search", json.encodeToString(SearchRequestDto(query, "all"))))

	suspend fun searchJob(id: String): SearchJobDto = json.decodeFromString(request("GET", "/api/search/${encode(id)}"))

	suspend fun downloads(): List<DownloadDto> = json.decodeFromString(request("GET", "/api/downloads"))

	suspend fun startDownload(torrentId: String): DownloadDto =
		json.decodeFromString(request("POST", "/api/torrents/${encode(torrentId)}/download"))

	suspend fun cancelDownload(torrentId: String, deleteFiles: Boolean) {
		request("DELETE", "/api/downloads/${encode(torrentId)}?delete_files=$deleteFiles")
	}

	/** Checks that the server answers at all (no API key needed). */
	suspend fun ping() {
		request("GET", "/api/health")
	}

	private suspend fun request(method: String, path: String, body: String? = null): String = withContext(Dispatchers.IO) {
		if (!isConfigured) throw TorrentServerException("Torrent server address is not set")

		val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
		try {
			connection.requestMethod = method
			connection.connectTimeout = TIMEOUT_MS
			connection.readTimeout = TIMEOUT_MS
			connection.setRequestProperty("Accept", "application/json")
			if (apiKey.isNotBlank()) connection.setRequestProperty("X-Api-Key", apiKey)
			if (body != null) {
				connection.doOutput = true
				connection.setRequestProperty("Content-Type", "application/json")
				connection.outputStream.use { it.write(body.toByteArray()) }
			}

			val code = connection.responseCode
			val stream = if (code in 200..299) connection.inputStream else connection.errorStream
			val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
			if (code !in 200..299) {
				val message = runCatching { json.decodeFromString<ErrorDto>(response).error }.getOrNull()
				throw TorrentServerException(message ?: "Torrent server returned HTTP $code")
			}
			response
		} finally {
			connection.disconnect()
		}
	}

	@Serializable
	private data class ErrorDto(val error: String? = null)

	companion object {
		private const val TIMEOUT_MS = 15_000

		private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

		/** Adds http:// when missing and strips trailing slashes. */
		fun normalizeUrl(url: String): String {
			val trimmed = url.trim().trimEnd('/')
			if (trimmed.isEmpty()) return ""
			return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
		}
	}
}

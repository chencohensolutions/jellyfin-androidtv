package org.jellyfin.androidtv.ui.torrents

/** TMDB match for a movie or show. */
data class TmdbInfo(
	val id: Int = 0,
	val mediaType: String? = null,
	val title: String = "",
	val year: Int = 0,
	val overview: String? = null,
	val posterUrl: String? = null,
	val backdropUrl: String? = null,
	val rating: Double = 0.0,
)

data class PersonDto(
	val name: String = "",
	val character: String? = null,
	val profileUrl: String? = null,
)

/** Full TMDB details shown on the item page. */
data class DetailsDto(
	val tagline: String? = null,
	val overview: String? = null,
	val genres: List<String>? = null,
	val runtimeMinutes: Int = 0,
	val releaseDate: String? = null,
	val status: String? = null,
	val originalLanguage: String? = null,
	val countries: List<String>? = null,
	val directors: List<String>? = null,
	val cast: List<PersonDto>? = null,
	val rating: Double = 0.0,
	val voteCount: Int = 0,
	val seasons: Int = 0,
	val episodes: Int = 0,
	val imdbId: String? = null,
)

/** What [ReleaseParser] reads from a release name. */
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

/** One torrent found by a search. */
data class TorrentDto(
	val id: String,
	val name: String,
	val link: String,
	val size: Long = 0,
	val seeds: Int = 0,
	val leechers: Int = 0,
	val engine: String? = null,
	val parsed: ParsedInfo = ParsedInfo(),
	/** "S01E02", "S01" for a season pack, null for movies. */
	val episode: String? = null,
	val movieKey: String = "",
)

/** A torrent added to qBittorrent by this app, with live progress. */
data class DownloadDto(
	val torrentId: String,
	val hash: String,
	val name: String = "",
	val state: String = "",
	val progress: Double = 0.0,
	val dlSpeed: Long = 0,
	val etaSeconds: Long = 0,
	val size: Long = 0,
	val error: String? = null,
	val type: String? = null,
	val title: String? = null,
	val year: Int = 0,
	val tmdbId: Int = 0,
) {
	val isActive get() = state == STATE_QUEUED || state == STATE_DOWNLOADING || state == STATE_PAUSED
	val isCompleted get() = state == STATE_COMPLETED

	companion object {
		const val STATE_QUEUED = "queued"
		const val STATE_DOWNLOADING = "downloading"
		const val STATE_PAUSED = "paused"
		const val STATE_COMPLETED = "completed"
		const val STATE_ERROR = "error"
	}
}

/** One movie or TV show with every torrent found for it. */
data class TorrentMovieDto(
	val key: String,
	val type: String = TYPE_MOVIE,
	val title: String = "",
	val year: Int = 0,
	val tmdb: TmdbInfo? = null,
	val details: DetailsDto? = null,
	val torrents: List<TorrentDto>? = null,
	val downloads: List<DownloadDto>? = null,
	val maxSeeds: Int = 0,
) {
	val torrentList get() = torrents.orEmpty()
	val downloadList get() = downloads.orEmpty()
	val posterUrl get() = tmdb?.posterUrl
	val displayTitle get() = title.ifBlank { tmdb?.title.orEmpty() }

	/** The download to show on the card: an active one first, else a completed one. */
	val primaryDownload get() = downloadList.firstOrNull { it.isActive } ?: downloadList.firstOrNull()

	/** The best resolution among this item's torrents, e.g. "2160p". */
	val bestResolution: String?
		get() = torrentList.mapNotNull { it.parsed.resolution }.maxByOrNull { it.removeSuffix("p").toIntOrNull() ?: 0 }

	fun downloadFor(torrentId: String) = downloadList.firstOrNull { it.torrentId == torrentId }

	val isTv get() = type == TYPE_TV

	companion object {
		const val TYPE_MOVIE = "movie"
		const val TYPE_TV = "tv"
	}
}

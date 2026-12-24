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
	/** TMDB person id; 0 when unknown. */
	val id: Int = 0,
)

/** One title in a person's filmography. */
data class CreditDto(
	val info: TmdbInfo,
	/** Character for actors, job(s) for crew, e.g. "Director, Writer". */
	val role: String? = null,
	/** Episodes worked on, for TV shows. */
	val episodes: Int = 0,
	val popularity: Double = 0.0,
	val date: String? = null,
)

/** A TMDB person with their filmography grouped by department. */
data class PersonDetailsDto(
	val id: Int,
	val name: String,
	val biography: String? = null,
	val profileUrl: String? = null,
	val knownFor: String? = null,
	val birthday: String? = null,
	val placeOfBirth: String? = null,
	val acting: List<CreditDto> = emptyList(),
	val directing: List<CreditDto> = emptyList(),
	val writing: List<CreditDto> = emptyList(),
	val producing: List<CreditDto> = emptyList(),
)

/** Whether a title is already in the Jellyfin library. */
enum class LibraryStatus { IN_LIBRARY, WATCHED }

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
	/** Directors (movies) or creators (TV), with ids. */
	val directorPeople: List<PersonDto>? = null,
	val writers: List<PersonDto>? = null,
	/** At most 5 producers. */
	val producers: List<PersonDto>? = null,
	val rating: Double = 0.0,
	val voteCount: Int = 0,
	val seasons: Int = 0,
	val episodes: Int = 0,
	val imdbId: String? = null,
)

/** A dynamic range format a release can carry; one release often has several, e.g. Dolby Vision with an HDR10 fallback. */
enum class HdrFormat { DOLBY_VISION, HDR10_PLUS, HDR10, HLG, HDR }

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
) {
	/** Every format named in [hdr], in a fixed order; empty for SDR. */
	val hdrFormats: List<HdrFormat>
		get() {
			val parts = hdr?.uppercase()?.split(' ').orEmpty()
			return listOfNotNull(
				HdrFormat.DOLBY_VISION.takeIf { "DV" in parts },
				HdrFormat.HDR10_PLUS.takeIf { "HDR10+" in parts },
				HdrFormat.HDR10.takeIf { "HDR10" in parts },
				HdrFormat.HLG.takeIf { "HLG" in parts },
				HdrFormat.HDR.takeIf { "HDR" in parts },
			)
		}

	/** "DV HDR", "DV", "HDR" or null for SDR; the label shown on result cards. */
	val hdrLabel: String?
		get() {
			val value = hdr?.uppercase() ?: return null
			val dv = "DV" in value.split(' ')
			val hdr10 = "HDR" in value
			return when {
				dv && hdr10 -> "DV HDR"
				dv -> "DV"
				hdr10 -> "HDR"
				else -> null
			}
		}

	/** Higher is better: resolution first, then HDR (DV+HDR best), then source (Remux > BluRay > WEB-DL > WEBRip > others). */
	val qualityScore: Int
		get() = resolutionRank * 100 + hdrRank * 10 + sourceRank

	private val resolutionRank
		get() = when (resolution) {
			"2160p" -> 4
			"1080p" -> 3
			"720p" -> 2
			"480p" -> 1
			else -> 0
		}

	private val hdrRank
		get() = when (hdrLabel) {
			"DV HDR" -> 3
			"DV", "HDR" -> 2
			else -> 0
		}

	private val sourceRank
		get() = when (source) {
			"Remux" -> 5
			"BluRay" -> 4
			"WEB-DL" -> 3
			"WEBRip" -> 2
			null -> 0
			else -> 1
		}
}

/** One torrent found by a search. */
data class TorrentDto(
	val id: String,
	val name: String,
	val link: String,
	val size: Long = 0,
	val seeds: Int = 0,
	val leechers: Int = 0,
	val engine: String? = null,
	/** Name of the qBittorrent search plugin that found it; null when unknown. */
	val searchPlugin: String? = null,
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
	/** Unix seconds; 0 when unknown. */
	val addedOn: Long = 0,
	val completedOn: Long = 0,
	/** Added to qBittorrent outside this app. */
	val external: Boolean = false,
) {
	val isPaused get() = state == STATE_PAUSED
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

	/** The best version among this item's torrents, by [ParsedInfo.qualityScore], then seeds. */
	val bestQuality: ParsedInfo?
		get() = torrentList.maxWithOrNull(compareBy<TorrentDto> { it.parsed.qualityScore }.thenBy { it.seeds })?.parsed

	fun downloadFor(torrentId: String) = downloadList.firstOrNull { it.torrentId == torrentId }

	val isTv get() = type == TYPE_TV

	companion object {
		const val TYPE_MOVIE = "movie"
		const val TYPE_TV = "tv"
	}
}

/** Which resolutions a search looks for. Each pattern is a separate qBittorrent search; results are merged. */
enum class TorrentQuality(private val suffixes: List<String>, private val resolutions: Set<String>?) {
	/** 1080p and 2160p: "<query> 1080p" and "<query> 2160p". */
	HD(listOf("1080p", "2160p"), setOf("1080p", "2160p")),

	/** 2160p only; also searches "4K" because many releases are only labelled that way. */
	UHD(listOf("2160p", "4k"), setOf("2160p")),

	/** The plain query, every resolution. */
	ANY(listOf(""), null);

	fun patterns(query: String) = suffixes.map { "$query $it".trim() }

	fun accepts(info: ParsedInfo) = resolutions == null || info.resolution in resolutions
}

/** A row on the Torrents home screen. */
enum class DiscoverRowType { NEW_DIGITAL, POPULAR_THIS_YEAR, POPULAR_LAST_YEAR, NEW_SHOWS, TRENDING_MOVIES, TRENDING_SHOWS }

/** [year] is set for the rows about one year. */
data class DiscoverRow(val type: DiscoverRowType, val items: List<TorrentMovieDto>, val year: Int = 0)

/** Downloads of this item: by torrent, or by TMDB id (e.g. started from another search or screen). */
fun downloadsFor(item: TorrentMovieDto, downloads: List<DownloadDto>): List<DownloadDto> {
	val ids = item.torrentList.mapTo(HashSet()) { it.id }
	val tmdbId = item.tmdb?.id
	return downloads.filter { download ->
		download.torrentId in ids ||
			(tmdbId != null && download.tmdbId == tmdbId && (download.type ?: TorrentMovieDto.TYPE_MOVIE) == item.type)
	}
}

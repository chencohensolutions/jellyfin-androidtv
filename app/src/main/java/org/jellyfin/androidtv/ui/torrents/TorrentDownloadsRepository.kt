package org.jellyfin.androidtv.ui.torrents

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import kotlin.math.abs

/**
 * Active qBittorrent downloads started from the Torrents screen, polled while a library card is on screen, so
 * Jellyfin library items that are still downloading can show a progress bar.
 */
class TorrentDownloadsRepository(
	repository: TorrentRepository,
) {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

	val activeDownloads: StateFlow<List<DownloadDto>> = repository.downloads
		.map { list -> list.filter { it.isActive } }
		.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

	/** Finds the active download for a Jellyfin movie, series, season or episode. */
	fun findFor(item: BaseItemDto, downloads: List<DownloadDto>): DownloadDto? {
		if (downloads.isEmpty()) return null
		val isTv = item.type == BaseItemKind.SERIES || item.type == BaseItemKind.SEASON || item.type == BaseItemKind.EPISODE
		if (!isTv && item.type != BaseItemKind.MOVIE) return null
		val wantedType = if (isTv) TorrentMovieDto.TYPE_TV else TorrentMovieDto.TYPE_MOVIE
		val name = if (item.type == BaseItemKind.SERIES || item.type == BaseItemKind.MOVIE) item.name else item.seriesName
		val tmdbId = item.providerIds?.entries?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value?.toIntOrNull()
			?.takeIf { item.type == BaseItemKind.MOVIE || item.type == BaseItemKind.SERIES }

		return downloads.firstOrNull { download ->
			if ((download.type ?: TorrentMovieDto.TYPE_MOVIE) != wantedType) return@firstOrNull false
			if (tmdbId != null && download.tmdbId > 0) return@firstOrNull download.tmdbId == tmdbId
			val sameName = normalize(download.title.orEmpty()) == normalize(name.orEmpty()) && !name.isNullOrBlank()
			val year = item.productionYear
			sameName && (isTv || download.year == 0 || year == null || abs(download.year - year) <= 1)
		}
	}

	private companion object {
		const val STOP_TIMEOUT_MS = 10_000L

		private val nonAlnum = Regex("[^\\p{L}\\p{Nd}]+")
		fun normalize(value: String) = value.lowercase().replace(nonAlnum, "")
	}
}

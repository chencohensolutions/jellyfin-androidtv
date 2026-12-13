package org.jellyfin.androidtv.ui.torrents

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

/**
 * Active torrent-server downloads, polled while any library card is on screen, so
 * Jellyfin library items that are still downloading can show a progress bar.
 */
class TorrentDownloadsRepository(
	private val api: TorrentServerApi,
) {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

	val activeDownloads: StateFlow<List<DownloadDto>> = flow {
		while (true) {
			val active = if (api.isConfigured) {
				runCatching { api.downloads() }.getOrNull().orEmpty().filter { it.isActive }
			} else {
				emptyList()
			}
			emit(active)
			delay(if (active.isEmpty()) IDLE_POLL else ACTIVE_POLL)
		}
	}.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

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
		val ACTIVE_POLL = 5.seconds
		val IDLE_POLL = 60.seconds
		const val STOP_TIMEOUT_MS = 10_000L

		private val nonAlnum = Regex("[^\\p{L}\\p{Nd}]+")
		fun normalize(value: String) = value.lowercase().replace(nonAlnum, "")
	}
}

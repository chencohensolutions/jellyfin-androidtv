package org.jellyfin.androidtv.ui.torrents

import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.koin.android.ext.android.get

private val torrentKinds = setOf(BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.SEASON, BaseItemKind.EPISODE)

/** Whether a library item's page gets a button to look for more versions of it in Torrents. */
fun Fragment.canOpenInTorrents(item: BaseItemDto): Boolean =
	item.type in torrentKinds && get<TorrentRepository>().isConfigured

/** Opens the Torrents page of a library movie, or of the show a series, season or episode belongs to. */
fun Fragment.openInTorrents(item: BaseItemDto) {
	val repository = get<TorrentRepository>()
	val navigationRepository = get<NavigationRepository>()
	val isMovie = item.type == BaseItemKind.MOVIE
	val isTitle = isMovie || item.type == BaseItemKind.SERIES
	val type = if (isMovie) TorrentMovieDto.TYPE_MOVIE else TorrentMovieDto.TYPE_TV
	val title = (if (isTitle) item.name else item.seriesName).orEmpty()
	// Seasons and episodes carry their own year and ids, not the show's.
	val year = item.productionYear?.takeIf { isTitle } ?: 0
	val tmdbId = item.providerIds?.entries
		?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value?.toIntOrNull()
		?.takeIf { isTitle } ?: 0

	viewLifecycleOwner.lifecycleScope.launch {
		val info = repository.findTitle(type, title, year, tmdbId)
		if (info == null) {
			Toast.makeText(requireContext(), R.string.torrents_title_not_found, Toast.LENGTH_LONG).show()
		} else {
			navigationRepository.navigate(Destinations.torrentMovie(repository.registerTmdbItem(info)))
		}
	}
}

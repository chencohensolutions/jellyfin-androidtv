package org.jellyfin.androidtv.ui.torrents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jellyfin.androidtv.preference.UserPreferences
import java.io.IOException

enum class TorrentTypeFilter { ALL, MOVIES, SHOWS }

data class TorrentsUiState(
	val configured: Boolean = false,
	/** Results of the current or last search. */
	val results: List<TorrentMovieDto> = emptyList(),
	val searchQuery: String = "",
	val searching: Boolean = false,
	val typeFilter: TorrentTypeFilter = TorrentTypeFilter.ALL,
	val quality: TorrentQuality = TorrentQuality.HD,
	/** Trending rows shown when there is no search. */
	val rows: List<DiscoverRow> = emptyList(),
	/** True while torrents are searched for the item on the details screen. */
	val searchingTorrents: Boolean = false,
	/** The item shown on the details screen. */
	val detail: TorrentMovieDto? = null,
	val detailLoading: Boolean = false,
	val error: String? = null,
	/** Torrent ids with a download request in flight. */
	val pendingDownloads: Set<String> = emptySet(),
) {
	val visibleItems: List<TorrentMovieDto>
		get() = results.filter {
			when (typeFilter) {
				TorrentTypeFilter.ALL -> true
				TorrentTypeFilter.MOVIES -> !it.isTv
				TorrentTypeFilter.SHOWS -> it.isTv
			}
		}
}

/** Backs the Torrents search grid and the item details screen. */
class TorrentsViewModel(
	private val repository: TorrentRepository,
	private val userPreferences: UserPreferences,
) : ViewModel() {
	private val _state = MutableStateFlow(initialState())
	val state: StateFlow<TorrentsUiState> = _state.asStateFlow()

	/** Live download progress (polled while collected). */
	val downloads: StateFlow<List<DownloadDto>> = repository.downloads

	private var searchJob: Job? = null

	val qbitUrl get() = userPreferences[UserPreferences.qbittorrentUrl]
	val qbitUsername get() = userPreferences[UserPreferences.qbittorrentUsername]
	val qbitPassword get() = userPreferences[UserPreferences.qbittorrentPassword]
	val tmdbApiKey get() = userPreferences[UserPreferences.tmdbApiKey]

	private fun initialState(): TorrentsUiState {
		// Show the last search again when coming back to the screen.
		val last = repository.lastSearch.value
		val items = repository.items.value
		return TorrentsUiState(
			configured = repository.isConfigured,
			quality = userPreferences[UserPreferences.torrentQuality],
			searchQuery = last?.first.orEmpty(),
			results = last?.second?.mapNotNull { items[it] }.orEmpty(),
		)
	}

	fun setTypeFilter(filter: TorrentTypeFilter) {
		_state.update { it.copy(typeFilter = filter) }
	}

	/** Remembers the choice and searches again with it. */
	fun setQuality(quality: TorrentQuality) {
		if (quality == _state.value.quality) return
		userPreferences[UserPreferences.torrentQuality] = quality
		_state.update { it.copy(quality = quality) }
		_state.value.searchQuery.takeIf { it.isNotEmpty() }?.let(::search)
	}

	fun search(query: String) {
		val text = query.trim()
		if (text.isEmpty()) return
		searchJob?.cancel()
		_state.update { it.copy(searchQuery = text, searching = true, results = emptyList(), error = null) }
		searchJob = viewModelScope.launch {
			try {
				val results = repository.search(text, _state.value.quality) { partial -> _state.update { it.copy(results = partial) } }
				_state.update { it.copy(searching = false, results = results) }
			} catch (err: CancellationException) {
				throw err
			} catch (err: IOException) {
				_state.update { it.copy(searching = false, error = err.message ?: err.toString()) }
			}
		}
	}

	fun clearSearch() {
		searchJob?.cancel()
		_state.update { it.copy(searchQuery = "", searching = false, results = emptyList()) }
	}

	/** Loads the trending rows for the home screen (cached by the repository). */
	fun loadRows() {
		if (!repository.isConfigured) return
		viewModelScope.launch {
			val rows = repository.discoverRows()
			_state.update { it.copy(rows = rows) }
		}
	}

	fun showDetail(key: String) {
		_state.update { it.copy(detail = repository.items.value[key], detailLoading = true) }
		viewModelScope.launch {
			val item = repository.itemWithDetails(key)
			_state.update { it.copy(detail = item ?: it.detail, detailLoading = false) }
			// Titles opened from a trending row have no torrents yet: search for them now.
			if (item != null && item.torrents == null) searchTorrentsFor(key)
		}
	}

	private suspend fun searchTorrentsFor(key: String) {
		_state.update { it.copy(searchingTorrents = true, error = null) }
		try {
			val item = repository.searchForItem(key, _state.value.quality) { updated ->
				_state.update { it.copy(detail = updated.copy(details = updated.details ?: it.detail?.details)) }
			}
			if (item != null) _state.update { it.copy(detail = item.copy(details = item.details ?: it.detail?.details)) }
		} catch (err: CancellationException) {
			throw err
		} catch (err: IOException) {
			_state.update { it.copy(error = err.message ?: err.toString()) }
		} finally {
			_state.update { it.copy(searchingTorrents = false) }
		}
	}

	fun saveSettings(url: String, username: String, password: String, tmdbKey: String) {
		userPreferences[UserPreferences.qbittorrentUrl] = QbitClient.normalizeUrl(url)
		userPreferences[UserPreferences.qbittorrentUsername] = username.trim()
		userPreferences[UserPreferences.qbittorrentPassword] = password
		userPreferences[UserPreferences.tmdbApiKey] = tmdbKey.trim()
		_state.update { it.copy(configured = repository.isConfigured, error = null) }
		loadRows()
	}

	fun download(item: TorrentMovieDto, torrent: TorrentDto) {
		if (torrent.id in _state.value.pendingDownloads) return
		_state.update { it.copy(pendingDownloads = it.pendingDownloads + torrent.id) }
		viewModelScope.launch {
			try {
				repository.startDownload(item, torrent)
			} catch (err: CancellationException) {
				throw err
			} catch (err: IOException) {
				_state.update { it.copy(error = err.message ?: err.toString()) }
			} finally {
				_state.update { it.copy(pendingDownloads = it.pendingDownloads - torrent.id) }
			}
		}
	}

	fun cancelDownload(download: DownloadDto) {
		viewModelScope.launch {
			try {
				repository.cancelDownload(download)
			} catch (err: CancellationException) {
				throw err
			} catch (err: IOException) {
				_state.update { it.copy(error = err.message ?: err.toString()) }
			}
		}
	}

	override fun onCleared() {
		searchJob?.cancel()
	}
}

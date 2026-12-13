package org.jellyfin.androidtv.ui.torrents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jellyfin.androidtv.preference.UserPreferences
import kotlin.time.Duration.Companion.seconds

enum class TorrentTypeFilter { ALL, MOVIES, SHOWS }

data class TorrentsUiState(
	val configured: Boolean = false,
	val loading: Boolean = true,
	/** Items from saved searches. */
	val movies: List<TorrentMovieDto> = emptyList(),
	/** Results of the last typed search, or null when not searching. */
	val searchResults: List<TorrentMovieDto>? = null,
	val searchQuery: String = "",
	val searching: Boolean = false,
	val typeFilter: TorrentTypeFilter = TorrentTypeFilter.ALL,
	/** The item shown on the details screen. */
	val detail: TorrentMovieDto? = null,
	val error: String? = null,
	/** Torrent ids with a download request in flight. */
	val pendingDownloads: Set<String> = emptySet(),
) {
	/** What the grid shows: search results when searching, else saved results, filtered by type. */
	val visibleItems: List<TorrentMovieDto>
		get() = (searchResults ?: movies).filter {
			when (typeFilter) {
				TorrentTypeFilter.ALL -> true
				TorrentTypeFilter.MOVIES -> !it.isTv
				TorrentTypeFilter.SHOWS -> it.isTv
			}
		}
}

/**
 * Backs the Torrents grid and the item details screen. While a screen is visible it
 * calls [startPolling], which refreshes every few seconds so download progress moves.
 * On the details screen call [showDetail] first; polling then refreshes just that item.
 */
class TorrentsViewModel(
	private val api: TorrentServerApi,
	private val userPreferences: UserPreferences,
) : ViewModel() {
	private val _state = MutableStateFlow(TorrentsUiState(configured = api.isConfigured))
	val state: StateFlow<TorrentsUiState> = _state.asStateFlow()

	private var pollJob: Job? = null
	private var searchJob: Job? = null
	private var detailKey: String? = null

	val serverUrl get() = userPreferences[UserPreferences.torrentServerUrl]
	val serverApiKey get() = userPreferences[UserPreferences.torrentServerApiKey]

	fun showDetail(key: String) {
		detailKey = key
	}

	fun startPolling() {
		if (pollJob?.isActive == true) return
		pollJob = viewModelScope.launch {
			while (isActive) {
				refresh()
				delay(if (anyActiveDownload()) FAST_POLL else SLOW_POLL)
			}
		}
	}

	fun stopPolling() {
		pollJob?.cancel()
		pollJob = null
	}

	private fun anyActiveDownload(): Boolean {
		val s = _state.value
		val items = listOfNotNull(s.detail) + s.movies + s.searchResults.orEmpty()
		return items.any { item -> item.downloadList.any { it.isActive } }
	}

	suspend fun refresh() {
		if (!api.isConfigured) {
			_state.update { it.copy(configured = false, loading = false) }
			return
		}
		try {
			val key = detailKey
			if (key != null) {
				val item = api.movie(key)
				_state.update { it.copy(configured = true, loading = false, detail = item, error = null) }
			} else {
				val movies = api.movies()
				_state.update { it.copy(configured = true, loading = false, movies = movies, error = null) }
			}
		} catch (err: CancellationException) {
			throw err
		} catch (err: Exception) {
			_state.update { it.copy(configured = true, loading = false, error = err.message ?: err.toString()) }
		}
	}

	fun setTypeFilter(filter: TorrentTypeFilter) {
		_state.update { it.copy(typeFilter = filter) }
	}

	/** Runs a one-off search on the server and waits for its results. */
	fun search(query: String) {
		val text = query.trim()
		searchJob?.cancel()
		if (text.isEmpty()) {
			clearSearch()
			return
		}
		_state.update { it.copy(searchQuery = text, searching = true, error = null) }
		searchJob = viewModelScope.launch {
			try {
				var job = api.startSearch(text)
				while (job.isRunning) {
					delay(SEARCH_POLL)
					job = api.searchJob(job.id)
				}
				if (job.isError) {
					_state.update { it.copy(searching = false, error = job.error ?: "Search failed") }
				} else {
					_state.update { it.copy(searching = false, searchResults = job.items.orEmpty()) }
				}
			} catch (err: CancellationException) {
				throw err
			} catch (err: Exception) {
				_state.update { it.copy(searching = false, error = err.message ?: err.toString()) }
			}
		}
	}

	fun clearSearch() {
		searchJob?.cancel()
		_state.update { it.copy(searchQuery = "", searching = false, searchResults = null) }
	}

	fun saveServer(url: String, apiKey: String) {
		userPreferences[UserPreferences.torrentServerUrl] = TorrentServerApi.normalizeUrl(url)
		userPreferences[UserPreferences.torrentServerApiKey] = apiKey.trim()
		_state.update { it.copy(configured = api.isConfigured, loading = true, error = null, movies = emptyList()) }
		viewModelScope.launch { refresh() }
	}

	fun download(torrentId: String) {
		if (torrentId in _state.value.pendingDownloads) return
		_state.update { it.copy(pendingDownloads = it.pendingDownloads + torrentId) }
		viewModelScope.launch {
			try {
				api.startDownload(torrentId)
				refresh()
			} catch (err: CancellationException) {
				throw err
			} catch (err: Exception) {
				_state.update { it.copy(error = err.message ?: err.toString()) }
			} finally {
				_state.update { it.copy(pendingDownloads = it.pendingDownloads - torrentId) }
			}
		}
	}

	fun cancelDownload(torrentId: String) {
		viewModelScope.launch {
			try {
				api.cancelDownload(torrentId, deleteFiles = true)
				refresh()
			} catch (err: CancellationException) {
				throw err
			} catch (err: Exception) {
				_state.update { it.copy(error = err.message ?: err.toString()) }
			}
		}
	}

	override fun onCleared() {
		stopPolling()
		searchJob?.cancel()
		super.onCleared()
	}

	private companion object {
		val FAST_POLL = 3.seconds
		val SLOW_POLL = 30.seconds
		val SEARCH_POLL = 2.seconds
	}
}

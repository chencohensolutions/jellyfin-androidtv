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

data class TorrentsUiState(
	val configured: Boolean = false,
	val loading: Boolean = true,
	val movies: List<TorrentMovieDto> = emptyList(),
	val error: String? = null,
	/** Torrent ids with a download request in flight. */
	val pendingDownloads: Set<String> = emptySet(),
)

/**
 * Backs both the Torrents grid and the movie details screen. While a screen is visible it
 * calls [startPolling], which refreshes the list every few seconds so download progress moves.
 */
class TorrentsViewModel(
	private val api: TorrentServerApi,
	private val userPreferences: UserPreferences,
) : ViewModel() {
	private val _state = MutableStateFlow(TorrentsUiState(configured = api.isConfigured))
	val state: StateFlow<TorrentsUiState> = _state.asStateFlow()

	private var pollJob: Job? = null

	val serverUrl get() = userPreferences[UserPreferences.torrentServerUrl]
	val serverApiKey get() = userPreferences[UserPreferences.torrentServerApiKey]

	fun startPolling() {
		if (pollJob?.isActive == true) return
		pollJob = viewModelScope.launch {
			while (isActive) {
				refresh()
				// Poll faster while something is downloading.
				val anyActive = _state.value.movies.any { movie -> movie.downloadList.any { it.isActive } }
				delay(if (anyActive) FAST_POLL else SLOW_POLL)
			}
		}
	}

	fun stopPolling() {
		pollJob?.cancel()
		pollJob = null
	}

	suspend fun refresh() {
		if (!api.isConfigured) {
			_state.update { it.copy(configured = false, loading = false) }
			return
		}
		try {
			val movies = api.movies()
			_state.update { it.copy(configured = true, loading = false, movies = movies, error = null) }
		} catch (err: CancellationException) {
			throw err
		} catch (err: Exception) {
			_state.update { it.copy(configured = true, loading = false, error = err.message ?: err.toString()) }
		}
	}

	fun saveServer(url: String, apiKey: String) {
		userPreferences[UserPreferences.torrentServerUrl] = TorrentServerApi.normalizeUrl(url)
		userPreferences[UserPreferences.torrentServerApiKey] = apiKey.trim()
		_state.update { it.copy(configured = api.isConfigured, loading = true, error = null, movies = emptyList()) }
		viewModelScope.launch { refresh() }
	}

	fun movie(key: String): TorrentMovieDto? = _state.value.movies.firstOrNull { it.key == key }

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
		super.onCleared()
	}

	private companion object {
		val FAST_POLL = 3.seconds
		val SLOW_POLL = 30.seconds
	}
}

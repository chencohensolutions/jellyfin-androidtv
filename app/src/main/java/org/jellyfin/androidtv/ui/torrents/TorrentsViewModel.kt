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
	/** What was typed, without the year of [year] or the season of [firstSeason]. */
	val searchText: String = "",
	/** Release year the search is narrowed to. */
	val year: Int? = null,
	/** Search for first seasons ("S01"), which lists shows that just started. */
	val firstSeason: Boolean = false,
	val searching: Boolean = false,
	val typeFilter: TorrentTypeFilter = TorrentTypeFilter.ALL,
	val quality: TorrentQuality = TorrentQuality.HD,
	/** Trending rows shown when there is no search. */
	val rows: List<DiscoverRow> = emptyList(),
	/** True while torrents are searched for the item on the details screen. */
	val searchingTorrents: Boolean = false,
	/** Other titles by the item's first director, newest first. */
	val directorCredits: List<CreditDto> = emptyList(),
	/** The person shown on the filmography screen. */
	val person: PersonDetailsDto? = null,
	val personLoading: Boolean = false,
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

	/** Titles already in the Jellyfin library, by "movie-<tmdbId>" / "tv-<tmdbId>". */
	val library: StateFlow<Map<String, LibraryStatus>> = repository.library

	fun libraryStatus(item: TorrentMovieDto, library: Map<String, LibraryStatus>) = repository.libraryStatus(item, library)

	/** The Jellyfin library item for [item], when it is in the library. */
	fun libraryItemId(item: TorrentMovieDto) = repository.libraryItemId(item)

	fun refreshLibrary() {
		viewModelScope.launch { repository.refreshLibrary() }
	}

	private var searchJob: Job? = null

	val qbitUrl get() = userPreferences[UserPreferences.qbittorrentUrl]
	val qbitUsername get() = userPreferences[UserPreferences.qbittorrentUsername]
	val qbitPassword get() = userPreferences[UserPreferences.qbittorrentPassword]
	val tmdbApiKey get() = userPreferences[UserPreferences.tmdbApiKey]
	val incompletePath get() = userPreferences[UserPreferences.torrentIncompletePath]

	private val _defaultIncompletePath = MutableStateFlow("")

	/** The folder used when [incompletePath] is empty, to show in the settings. */
	val defaultIncompletePath: StateFlow<String> = _defaultIncompletePath.asStateFlow()

	fun loadDefaultIncompletePath() {
		viewModelScope.launch { _defaultIncompletePath.value = repository.defaultIncompleteFolder() }
	}

	private val _downloadTitles = MutableStateFlow<Map<String, TmdbInfo>>(emptyMap())

	/** Posters and TMDB ids for the downloads row, by download hash. */
	val downloadTitles: StateFlow<Map<String, TmdbInfo>> = _downloadTitles.asStateFlow()

	/** Looks up the titles of [downloads] that aren't known yet. */
	fun loadDownloadTitles(downloads: List<DownloadDto>) {
		val missing = downloads.filter { it.hash !in _downloadTitles.value && !it.title.isNullOrBlank() }
		if (missing.isEmpty()) return
		viewModelScope.launch {
			for (download in missing) {
				val type = download.type ?: TorrentMovieDto.TYPE_MOVIE
				val info = repository.findTitle(type, download.title.orEmpty(), download.year, download.tmdbId) ?: continue
				_downloadTitles.update { it + (download.hash to info) }
			}
		}
	}

	// A fresh screen opens on the trending rows; coming back from a title keeps this view model and its search.
	private fun initialState() = TorrentsUiState(
		configured = repository.isConfigured,
		quality = userPreferences[UserPreferences.torrentQuality],
	)

	fun setTypeFilter(filter: TorrentTypeFilter) {
		_state.update { it.copy(typeFilter = filter) }
	}

	/** Remembers the choice and searches again with it. */
	fun setQuality(quality: TorrentQuality) {
		if (quality == _state.value.quality) return
		userPreferences[UserPreferences.torrentQuality] = quality
		_state.update { it.copy(quality = quality) }
		if (_state.value.searchQuery.isNotEmpty()) search(_state.value.searchText)
	}

	/**
	 * Narrows searches to one release year, or back to every year when [year] is already chosen, and searches
	 * right away: [typed] with the year, or the year alone, which lists that year's releases.
	 */
	fun toggleYear(year: Int, typed: String) {
		_state.update { it.copy(year = year.takeIf { chosen -> chosen != it.year }) }
		searchOrClear(typed)
	}

	/** Turns the "S01" search on or off and searches right away; alone it lists shows that just started. */
	fun toggleFirstSeason(typed: String) {
		_state.update { it.copy(firstSeason = !it.firstSeason) }
		searchOrClear(typed)
	}

	private fun searchOrClear(typed: String) {
		val state = _state.value
		if (typed.isBlank() && state.year == null && !state.firstSeason) clearSearch() else search(typed)
	}

	/** Searches for [query] with "S01" and the year added when chosen; those alone when nothing is typed. */
	fun search(query: String) {
		val typed = query.trim()
		val year = _state.value.year
		val firstSeason = _state.value.firstSeason
		val text = listOfNotNull(typed.takeIf { it.isNotEmpty() }, FIRST_SEASON.takeIf { firstSeason }, year?.toString()).joinToString(" ")
		if (text.isEmpty()) return
		searchJob?.cancel()
		_state.update { it.copy(searchQuery = text, searchText = typed, searching = true, results = emptyList(), error = null) }
		// A show's year is when it started, so only movies are held to the chosen year.
		fun List<TorrentMovieDto>.narrowed() = filter { if (firstSeason) it.isTv else year == null || it.isTv || it.year == year }
		searchJob = viewModelScope.launch {
			try {
				val results = repository.search(text, _state.value.quality) { partial -> _state.update { it.copy(results = partial.narrowed()) } }
				_state.update { it.copy(searching = false, results = results.narrowed()) }
			} catch (err: CancellationException) {
				throw err
			} catch (err: IOException) {
				_state.update { it.copy(searching = false, error = err.message ?: err.toString()) }
			}
		}
	}

	fun clearSearch() {
		searchJob?.cancel()
		_state.update { it.copy(searchQuery = "", searchText = "", year = null, firstSeason = false, searching = false, results = emptyList()) }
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
			if (item == null) return@launch
			item.details?.directorPeople?.firstOrNull()?.let { loadDirectorCredits(it.id, item) }
			// Search again for this exact title: it finds versions the broader search missed,
			// and titles from trending rows or filmographies have no torrents yet at all.
			if (item.tmdb != null || item.torrents == null) searchTorrentsFor(key)
		}
	}

	private fun loadDirectorCredits(personId: Int, item: TorrentMovieDto) {
		if (personId == 0) return
		viewModelScope.launch {
			val person = repository.person(personId) ?: return@launch
			val others = person.directing.filterNot { it.info.id == item.tmdb?.id && it.info.mediaType == item.type }
			// Short films crowd out the director's features.
			val credits = repository.withoutShortFilms(others)
			_state.update { it.copy(directorCredits = credits) }
		}
	}

	/** Registers a filmography title and returns its key, to open its page (which searches its torrents). */
	fun openCredit(info: TmdbInfo): String = repository.registerTmdbItem(info)

	fun showPerson(id: Int) {
		_state.update { it.copy(personLoading = true) }
		viewModelScope.launch {
			val person = repository.person(id)
			_state.update { it.copy(person = person, personLoading = false) }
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

	fun saveSettings(url: String, username: String, password: String, tmdbKey: String, incompletePath: String) {
		userPreferences[UserPreferences.torrentIncompletePath] = incompletePath.trim()
		userPreferences[UserPreferences.qbittorrentUrl] = QbitClient.normalizeUrl(url)
		userPreferences[UserPreferences.qbittorrentUsername] = username.trim()
		userPreferences[UserPreferences.qbittorrentPassword] = password
		userPreferences[UserPreferences.tmdbApiKey] = tmdbKey.trim()
		_state.update { it.copy(configured = repository.isConfigured, error = null) }
		loadRows()
	}

	/** [streaming] downloads straight into the library, in playback order, instead of through the incomplete folder. */
	fun download(item: TorrentMovieDto, torrent: TorrentDto, streaming: Boolean) {
		if (torrent.id in _state.value.pendingDownloads) return
		_state.update { it.copy(pendingDownloads = it.pendingDownloads + torrent.id, error = null) }
		viewModelScope.launch {
			try {
				repository.startDownload(item, torrent, streaming, incompletePath)
			} catch (err: CancellationException) {
				throw err
			} catch (err: IOException) {
				_state.update { it.copy(error = err.message ?: err.toString()) }
			} finally {
				_state.update { it.copy(pendingDownloads = it.pendingDownloads - torrent.id) }
			}
		}
	}

	fun setDownloadStopped(download: DownloadDto, stopped: Boolean) = downloadAction {
		repository.setDownloadStopped(download, stopped)
	}

	fun deleteDownload(download: DownloadDto, deleteFiles: Boolean) = downloadAction {
		repository.deleteDownload(download, deleteFiles)
	}

	private fun downloadAction(action: suspend () -> Unit) {
		viewModelScope.launch {
			try {
				action()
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

	companion object {
		/** Search term for first seasons. */
		const val FIRST_SEASON = "S01"
	}
}

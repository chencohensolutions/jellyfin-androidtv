package org.jellyfin.androidtv.ui.torrents

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.CircularProgressIndicator
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.LocalTextStyle
import org.jellyfin.androidtv.ui.base.ProvideTextStyle
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.Button
import org.jellyfin.androidtv.ui.base.button.ButtonDefaults
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.search.composable.SearchTextInput
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

/** Search torrents through qBittorrent and browse the results, one card per movie or TV show. */
class TorrentsFragment : Fragment() {
	private val viewModel by viewModel<TorrentsViewModel>()
	private val navigationRepository by inject<NavigationRepository>()

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	) = content {
		val state by viewModel.state.collectAsState()
		val downloads by viewModel.downloads.collectAsState()
		var showSettings by rememberSaveable { mutableStateOf(false) }
		var query by rememberSaveable { mutableStateOf(state.searchQuery) }
		val gridFocusRequester = remember { FocusRequester() }
		val library by viewModel.library.collectAsState()
		LaunchedEffect(state.configured) {
			viewModel.loadRows()
			viewModel.refreshLibrary()
		}

		// Base Text falls back to black without a style color; use the theme's text color on the dark background.
		ProvideTextStyle(LocalTextStyle.current.copy(color = JellyfinTheme.colorScheme.onBackground)) {
			Column(modifier = Modifier.fillMaxSize()) {
				MainToolbar(MainToolbarActiveButton.Torrents)

				if (state.configured && !showSettings) {
					SearchRow(
						query = query,
						onQueryChange = { query = it },
						onSubmit = {
							viewModel.search(query)
							// Move focus off the text field so TV keyboards close.
							runCatching { gridFocusRequester.requestFocus() }
						},
						showClear = state.results.isNotEmpty() || state.searching,
						onClear = {
							query = ""
							viewModel.clearSearch()
						},
					)
				}

				HeaderRow(
					state = state,
					showFilters = state.configured && !showSettings,
					onFilter = viewModel::setTypeFilter,
					onQuality = viewModel::setQuality,
					onSettings = { showSettings = !showSettings },
				)

				Box(modifier = Modifier.fillMaxSize()) {
					when {
						!state.configured || showSettings -> TorrentSettingsForm(
							initialUrl = viewModel.qbitUrl,
							initialUsername = viewModel.qbitUsername,
							initialPassword = viewModel.qbitPassword,
							initialTmdbKey = viewModel.tmdbApiKey,
							onSave = { url, user, password, tmdbKey ->
								viewModel.saveSettings(url, user, password, tmdbKey)
								showSettings = false
							},
							modifier = Modifier.padding(horizontal = 48.dp, vertical = 8.dp),
						)

						state.visibleItems.isEmpty() && state.error != null -> TorrentMessage(
							stringResource(R.string.torrents_error, state.error.orEmpty()),
						)

						state.visibleItems.isEmpty() && state.searching -> TorrentMessage(stringResource(R.string.torrents_searching))

						state.visibleItems.isEmpty() && state.searchQuery.isNotEmpty() -> TorrentMessage(stringResource(R.string.torrents_no_results))

						state.visibleItems.isEmpty() && state.rows.isNotEmpty() -> DiscoverRows(
							rows = state.rows,
							downloads = downloads,
							libraryStatus = { viewModel.libraryStatus(it, library) },
							focusRequester = gridFocusRequester,
							onOpen = { navigationRepository.navigate(Destinations.torrentMovie(it.key)) },
						)

						state.visibleItems.isEmpty() -> TorrentMessage(stringResource(R.string.torrents_empty))

						else -> ResultsGrid(
							state = state,
							downloads = downloads,
							libraryStatus = { viewModel.libraryStatus(it, library) },
							focusRequester = gridFocusRequester,
							onOpen = { navigationRepository.navigate(Destinations.torrentMovie(it.key)) },
						)
					}
				}
			}
		}
	}
}

@Composable
private fun SearchRow(
	query: String,
	onQueryChange: (String) -> Unit,
	onSubmit: () -> Unit,
	showClear: Boolean,
	onClear: () -> Unit,
) {
	Row(
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(12.dp),
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 48.dp, vertical = 4.dp)
			.focusRestorer()
			.focusGroup(),
	) {
		SearchTextInput(
			query = query,
			onQueryChange = onQueryChange,
			onQuerySubmit = onSubmit,
			modifier = Modifier.weight(1f),
		)
		if (showClear) {
			Button(onClick = onClear) {
				Text(stringResource(R.string.torrents_clear_search))
			}
		}
	}
}

@Composable
private fun HeaderRow(
	state: TorrentsUiState,
	showFilters: Boolean,
	onFilter: (TorrentTypeFilter) -> Unit,
	onQuality: (TorrentQuality) -> Unit,
	onSettings: () -> Unit,
) {
	val activeColors = ButtonDefaults.colors(
		containerColor = JellyfinTheme.colorScheme.buttonActive,
		contentColor = JellyfinTheme.colorScheme.onButtonActive,
	)
	Row(
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(12.dp),
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 48.dp, vertical = 8.dp)
			.focusRestorer()
			.focusGroup(),
	) {
		val title = if (state.searchQuery.isNotEmpty()) {
			stringResource(R.string.torrents_search_results, state.searchQuery)
		} else {
			stringResource(R.string.lbl_torrents)
		}
		Text(title, fontSize = 22.sp)
		if (state.searching) CircularProgressIndicator(modifier = Modifier.size(20.dp))
		Spacer(Modifier.weight(1f))
		if (showFilters) {
			TorrentQuality.entries.forEach { quality ->
				val label = when (quality) {
					TorrentQuality.HD -> R.string.torrents_quality_hd
					TorrentQuality.UHD -> R.string.torrents_quality_uhd
					TorrentQuality.ANY -> R.string.torrents_quality_any
				}
				Button(
					onClick = { onQuality(quality) },
					colors = if (state.quality == quality) activeColors else ButtonDefaults.colors(),
				) {
					Text(stringResource(label))
				}
			}
			Spacer(Modifier.width(12.dp))
			TorrentTypeFilter.entries.forEach { filter ->
				val label = when (filter) {
					TorrentTypeFilter.ALL -> R.string.torrents_filter_all
					TorrentTypeFilter.MOVIES -> R.string.torrents_filter_movies
					TorrentTypeFilter.SHOWS -> R.string.torrents_filter_shows
				}
				Button(
					onClick = { onFilter(filter) },
					colors = if (state.typeFilter == filter) activeColors else ButtonDefaults.colors(),
				) {
					Text(stringResource(label))
				}
			}
		}
		Button(onClick = onSettings) {
			Text(stringResource(R.string.torrents_server_button))
		}
	}
}

@Composable
private fun ResultsGrid(
	state: TorrentsUiState,
	downloads: List<DownloadDto>,
	libraryStatus: (TorrentMovieDto) -> LibraryStatus?,
	focusRequester: FocusRequester,
	onOpen: (TorrentMovieDto) -> Unit,
) {
	val hasItems = state.visibleItems.isNotEmpty()
	LaunchedEffect(hasItems) {
		if (hasItems) runCatching { focusRequester.requestFocus() }
	}

	Column {
		state.error?.let {
			Text(
				text = stringResource(R.string.torrents_error, it),
				fontSize = 13.sp,
				color = JellyfinTheme.colorScheme.recording,
				modifier = Modifier.padding(horizontal = 48.dp),
			)
		}
		LazyVerticalGrid(
			columns = GridCells.Adaptive(minSize = 150.dp),
			contentPadding = PaddingValues(horizontal = 48.dp, vertical = 16.dp),
			horizontalArrangement = Arrangement.spacedBy(20.dp),
			verticalArrangement = Arrangement.spacedBy(24.dp),
			modifier = Modifier
				.fillMaxSize()
				.focusRequester(focusRequester)
				.focusRestorer()
				.focusGroup(),
		) {
			items(state.visibleItems, key = { it.key }) { movie ->
				val itemDownloads = downloadsFor(movie, downloads)
				TorrentMovieCard(
					movie = movie,
					download = itemDownloads.firstOrNull { it.isActive } ?: itemDownloads.firstOrNull(),
					onClick = { onOpen(movie) },
					libraryStatus = libraryStatus(movie),
				)
			}
		}
	}
}

/** Trending rows from TMDB, shown when there is no search. Opening a title searches its torrents. */
@Composable
private fun DiscoverRows(
	rows: List<DiscoverRow>,
	downloads: List<DownloadDto>,
	libraryStatus: (TorrentMovieDto) -> LibraryStatus?,
	focusRequester: FocusRequester,
	onOpen: (TorrentMovieDto) -> Unit,
) {
	// Start on the rows, not the search box, so pressing down doesn't open the keyboard.
	LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
	LazyColumn(
		verticalArrangement = Arrangement.spacedBy(20.dp),
		contentPadding = PaddingValues(vertical = 12.dp),
		modifier = Modifier
			.fillMaxSize()
			.focusRequester(focusRequester)
			.focusRestorer()
			.focusGroup(),
	) {
		items(rows, key = { it.type.name }) { row ->
			Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
				val title = when (row.type) {
					DiscoverRowType.NEW_DIGITAL -> R.string.torrents_row_new_digital
					DiscoverRowType.TRENDING_MOVIES -> R.string.torrents_row_trending_movies
					DiscoverRowType.TRENDING_SHOWS -> R.string.torrents_row_trending_shows
				}
				Text(stringResource(title), fontSize = 18.sp, modifier = Modifier.padding(horizontal = 48.dp))
				LazyRow(
					horizontalArrangement = Arrangement.spacedBy(20.dp),
					contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp),
					modifier = Modifier
						.focusRestorer()
						.focusGroup(),
				) {
					items(row.items, key = { it.key }) { movie ->
						val itemDownloads = downloadsFor(movie, downloads)
						TorrentMovieCard(
							movie = movie,
							download = itemDownloads.firstOrNull { it.isActive } ?: itemDownloads.firstOrNull(),
							onClick = { onOpen(movie) },
							modifier = Modifier.width(150.dp),
							libraryStatus = libraryStatus(movie),
						)
					}
				}
			}
		}
	}
}

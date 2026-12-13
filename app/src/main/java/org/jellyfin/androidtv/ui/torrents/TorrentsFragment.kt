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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.CircularProgressIndicator
import org.jellyfin.androidtv.ui.base.JellyfinTheme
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

/** Grid of movies and TV shows: saved-search results, or the results of a typed search. */
class TorrentsFragment : Fragment() {
	private val viewModel by viewModel<TorrentsViewModel>()
	private val navigationRepository by inject<NavigationRepository>()

	override fun onResume() {
		super.onResume()
		viewModel.startPolling()
	}

	override fun onPause() {
		viewModel.stopPolling()
		super.onPause()
	}

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	) = content {
		val state by viewModel.state.collectAsState()
		var showForm by rememberSaveable { mutableStateOf(false) }
		val scope = rememberCoroutineScope()
		val gridFocusRequester = remember { FocusRequester() }
		var query by rememberSaveable { mutableStateOf("") }
		val activeColors = ButtonDefaults.colors(
			containerColor = JellyfinTheme.colorScheme.buttonActive,
			contentColor = JellyfinTheme.colorScheme.onButtonActive,
		)

		Column(modifier = Modifier.fillMaxSize()) {
			MainToolbar(MainToolbarActiveButton.Torrents)

			if (state.configured && !showForm) {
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
						onQueryChange = { query = it },
						onQuerySubmit = {
							viewModel.search(query)
							// Move focus off the text field so TV keyboards close.
							runCatching { gridFocusRequester.requestFocus() }
						},
						modifier = Modifier.weight(1f),
					)
					if (state.searchResults != null || state.searching) {
						Button(onClick = {
							query = ""
							viewModel.clearSearch()
						}) {
							Text(stringResource(R.string.torrents_clear_search))
						}
					}
				}
			}

			Row(
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp),
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 48.dp, vertical = 8.dp)
					.focusRestorer()
					.focusGroup(),
			) {
				val title = if (state.searchResults != null || state.searching) {
					stringResource(R.string.torrents_search_results, state.searchQuery)
				} else {
					stringResource(R.string.lbl_torrents)
				}
				Text(title, fontSize = 22.sp)
				if ((state.loading && state.configured) || state.searching) {
					CircularProgressIndicator(modifier = Modifier.size(20.dp))
				}
				Spacer(Modifier.weight(1f))
				if (state.configured && !showForm) {
					TorrentTypeFilter.entries.forEach { filter ->
						val label = when (filter) {
							TorrentTypeFilter.ALL -> R.string.torrents_filter_all
							TorrentTypeFilter.MOVIES -> R.string.torrents_filter_movies
							TorrentTypeFilter.SHOWS -> R.string.torrents_filter_shows
						}
						Button(
							onClick = { viewModel.setTypeFilter(filter) },
							colors = if (state.typeFilter == filter) activeColors else ButtonDefaults.colors(),
						) {
							Text(stringResource(label))
						}
					}
					if (state.searchResults == null) {
						Button(onClick = { scope.launch { viewModel.refresh() } }) {
							Text(stringResource(R.string.torrents_refresh))
						}
					}
				}
				Button(onClick = { showForm = !showForm }) {
					Text(stringResource(R.string.torrents_server_button))
				}
			}

			Box(modifier = Modifier.fillMaxSize()) {
				when {
					!state.configured || showForm -> TorrentServerForm(
						initialUrl = viewModel.serverUrl,
						initialApiKey = viewModel.serverApiKey,
						onSave = { url, key ->
							viewModel.saveServer(url, key)
							showForm = false
						},
						modifier = Modifier.padding(horizontal = 48.dp, vertical = 16.dp),
					)

					state.visibleItems.isEmpty() && state.error != null -> TorrentMessage(
						stringResource(R.string.torrents_error, state.error.orEmpty()),
					)

					state.searching && state.visibleItems.isEmpty() -> TorrentMessage(stringResource(R.string.torrents_searching))

					state.visibleItems.isEmpty() && state.searchResults != null -> TorrentMessage(stringResource(R.string.torrents_no_results))

					state.visibleItems.isEmpty() && !state.loading -> TorrentMessage(stringResource(R.string.torrents_empty))

					else -> {
						LaunchedEffect(state.visibleItems.isNotEmpty()) {
							if (state.visibleItems.isNotEmpty()) runCatching { gridFocusRequester.requestFocus() }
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
									.focusRequester(gridFocusRequester)
									.focusRestorer()
									.focusGroup(),
							) {
								items(state.visibleItems, key = { it.key }) { movie ->
									TorrentMovieCard(
										movie = movie,
										onClick = { navigationRepository.navigate(Destinations.torrentMovie(movie.key)) },
									)
								}
							}
						}
					}
				}
			}
		}
	}
}

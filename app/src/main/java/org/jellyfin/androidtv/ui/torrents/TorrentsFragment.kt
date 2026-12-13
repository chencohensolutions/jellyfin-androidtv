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
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

/** Grid of movies found by the torrent-server's saved searches. */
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

		Column(modifier = Modifier.fillMaxSize()) {
			MainToolbar(MainToolbarActiveButton.Torrents)

			Row(
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp),
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 48.dp, vertical = 8.dp)
					.focusRestorer()
					.focusGroup(),
			) {
				Text(stringResource(R.string.lbl_torrents), fontSize = 24.sp)
				if (state.loading && state.configured) {
					CircularProgressIndicator(modifier = Modifier.size(20.dp))
				}
				Spacer(Modifier.weight(1f))
				if (state.configured && !showForm) {
					Button(onClick = { scope.launch { viewModel.refresh() } }) {
						Text(stringResource(R.string.torrents_refresh))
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

					state.movies.isEmpty() && state.error != null -> TorrentMessage(
						stringResource(R.string.torrents_error, state.error.orEmpty()),
					)

					state.movies.isEmpty() && !state.loading -> TorrentMessage(stringResource(R.string.torrents_empty))

					else -> {
						LaunchedEffect(state.movies.isNotEmpty()) {
							if (state.movies.isNotEmpty()) runCatching { gridFocusRequester.requestFocus() }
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
								items(state.movies, key = { it.key }) { movie ->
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

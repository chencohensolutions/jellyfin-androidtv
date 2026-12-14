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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import kotlinx.coroutines.delay
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.service.BackgroundService
import org.jellyfin.androidtv.ui.base.CircularProgressIndicator
import org.jellyfin.androidtv.ui.base.Icon
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.LocalTextStyle
import org.jellyfin.androidtv.ui.base.ProvideTextStyle
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.Button
import org.jellyfin.androidtv.ui.base.button.IconButton
import org.jellyfin.androidtv.ui.base.modifier.autoFocus
import org.jellyfin.androidtv.ui.base.popover.Popover
import org.jellyfin.androidtv.ui.base.popover.PopoverMenu
import org.jellyfin.androidtv.ui.base.popover.PopoverMenuCheckboxItem
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.search.composable.SearchTextInput
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.compose.koinInject
import kotlin.time.Duration.Companion.milliseconds
import java.util.Calendar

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
		val library by viewModel.library.collectAsState()
		val downloadTitles by viewModel.downloadTitles.collectAsState()
		val defaultIncompletePath by viewModel.defaultIncompletePath.collectAsState()
		val homeDownloads = remember(downloads) { recentDownloads(downloads) }
		LaunchedEffect(homeDownloads) { viewModel.loadDownloadTitles(homeDownloads) }
		// Opens by itself the first time, when there is no qBittorrent address yet.
		var showSettings by rememberSaveable { mutableStateOf(!state.configured) }
		var query by rememberSaveable { mutableStateOf(state.searchText) }
		val contentFocusRequester = remember { FocusRequester() }
		var focusedItem by remember { mutableStateOf<TorrentMovieDto?>(null) }
		val backgroundService = koinInject<BackgroundService>()

		LaunchedEffect(showSettings) { if (showSettings) viewModel.loadDefaultIncompletePath() }
		LaunchedEffect(state.configured) {
			viewModel.loadRows()
			viewModel.refreshLibrary()
		}

		// Show the focused title's backdrop behind the screen, like the home screen does.
		LaunchedEffect(focusedItem?.key) {
			val item = focusedItem ?: return@LaunchedEffect
			delay(BACKDROP_DELAY)
			backgroundService.setBackgroundUrl(item.tmdb?.backdropUrl)
		}

		val onOpen: (TorrentMovieDto) -> Unit = { navigationRepository.navigate(Destinations.torrentMovie(it.key)) }

		// Base Text falls back to black without a style color; use the theme's text color on the dark background.
		ProvideTextStyle(LocalTextStyle.current.copy(color = JellyfinTheme.colorScheme.onBackground)) {
			TorrentSteadyScroll {
				Column(modifier = Modifier.fillMaxSize()) {
					MainToolbar(MainToolbarActiveButton.Torrents)

					if (state.configured) {
						SearchRow(
							query = query,
							onQueryChange = { query = it },
							onSubmit = {
								viewModel.search(query)
								// Move focus off the text field so TV keyboards close.
								runCatching { contentFocusRequester.requestFocus() }
							},
							year = state.year,
							onYear = { year ->
								viewModel.toggleYear(year, query)
								runCatching { contentFocusRequester.requestFocus() }
							},
							firstSeason = state.firstSeason,
							onFirstSeason = {
								viewModel.toggleFirstSeason(query)
								runCatching { contentFocusRequester.requestFocus() }
							},
							quality = state.quality,
							onQuality = viewModel::setQuality,
							onSettings = { showSettings = true },
						)
					}

					val searchActive = state.searchQuery.isNotEmpty()
					if (state.configured && searchActive) {
						ResultsHeader(
							state = state,
							onFilter = viewModel::setTypeFilter,
							onClear = {
								query = ""
								viewModel.clearSearch()
							},
						)
					}

					Box(
						modifier = Modifier
							.fillMaxSize()
							.focusRequester(contentFocusRequester)
							.focusGroup(),
					) {
						when {
							!state.configured -> TorrentMessage(
								text = stringResource(R.string.torrents_setup),
								action = {
									Button(onClick = { showSettings = true }, modifier = Modifier.autoFocus()) {
										Text(stringResource(R.string.torrents_server_button))
									}
								},
							)

							state.visibleItems.isNotEmpty() -> ResultsGrid(
								state = state,
								downloads = downloads,
								libraryStatus = { viewModel.libraryStatus(it, library) },
								onFocus = { focusedItem = it },
								onOpen = onOpen,
							)

							state.error != null -> TorrentMessage(stringResource(R.string.torrents_error, state.error.orEmpty()))

							state.searching -> TorrentMessage(stringResource(R.string.torrents_searching), loading = true)

							searchActive -> TorrentMessage(stringResource(R.string.torrents_no_results))

							state.rows.isNotEmpty() || homeDownloads.isNotEmpty() -> DiscoverRows(
								rows = state.rows,
								homeDownloads = homeDownloads,
								downloadTitles = downloadTitles,
								onOpenDownload = { info -> navigationRepository.navigate(Destinations.torrentMovie(viewModel.openCredit(info))) },
								onStopped = viewModel::setDownloadStopped,
								onDelete = viewModel::deleteDownload,
								downloads = downloads,
								libraryStatus = { viewModel.libraryStatus(it, library) },
								onFocus = { focusedItem = it },
								onOpen = onOpen,
							)

							else -> TorrentMessage(stringResource(R.string.torrents_empty))
						}
					}
				}

				TorrentSettingsDialog(
					visible = showSettings,
					initialUrl = viewModel.qbitUrl,
					initialUsername = viewModel.qbitUsername,
					initialPassword = viewModel.qbitPassword,
					initialTmdbKey = viewModel.tmdbApiKey,
					initialIncompletePath = viewModel.incompletePath,
					defaultIncompletePath = defaultIncompletePath,
					onSave = { url, user, password, tmdbKey, incompletePath ->
						viewModel.saveSettings(url, user, password, tmdbKey, incompletePath)
						showSettings = false
					},
					onDismissRequest = { showSettings = false },
				)
			}
		}
	}

	private companion object {
		/** Wait until focus rests on a card before loading its backdrop. */
		val BACKDROP_DELAY = 300.milliseconds
	}
}

/** Search box with the quality choice and the qBittorrent settings next to it, aligned like the Search screen. */
@Composable
private fun SearchRow(
	query: String,
	onQueryChange: (String) -> Unit,
	onSubmit: () -> Unit,
	year: Int?,
	onYear: (Int) -> Unit,
	firstSeason: Boolean,
	onFirstSeason: () -> Unit,
	quality: TorrentQuality,
	onQuality: (TorrentQuality) -> Unit,
	onSettings: () -> Unit,
) {
	Row(
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(12.dp),
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 48.dp)
			.focusRestorer()
			.focusGroup(),
	) {
		SearchTextInput(
			query = query,
			onQueryChange = onQueryChange,
			onQuerySubmit = onSubmit,
			modifier = Modifier.weight(1f),
		)
		// One press searches this year's or last year's releases, or first seasons, with or without a title typed.
		val thisYear = remember { Calendar.getInstance().get(Calendar.YEAR) }
		for (option in thisYear downTo thisYear - RECENT_YEARS + 1) {
			TorrentToggleButton(text = option.toString(), selected = option == year, onClick = { onYear(option) })
		}
		TorrentToggleButton(text = TorrentsViewModel.FIRST_SEASON, selected = firstSeason, onClick = onFirstSeason)
		QualityButton(quality = quality, onQuality = onQuality)
		IconButton(onClick = onSettings) {
			Icon(
				imageVector = ImageVector.vectorResource(R.drawable.ic_settings),
				contentDescription = stringResource(R.string.torrents_server_button),
			)
		}
	}
}

private val TorrentQuality.label
	get() = when (this) {
		TorrentQuality.HD -> R.string.torrents_quality_hd
		TorrentQuality.UHD -> R.string.torrents_quality_uhd
		TorrentQuality.ANY -> R.string.torrents_quality_any
	}

/** Shows the quality searches look for; opens a menu to change it. */
@Composable
private fun QualityButton(
	quality: TorrentQuality,
	onQuality: (TorrentQuality) -> Unit,
) = Box {
	var expanded by remember { mutableStateOf(false) }
	Button(onClick = { expanded = true }) {
		Icon(
			imageVector = ImageVector.vectorResource(R.drawable.ic_select_quality),
			contentDescription = null,
			modifier = Modifier.size(20.dp),
		)
		Spacer(Modifier.width(8.dp))
		Text(stringResource(quality.label))
	}

	Popover(
		expanded = expanded,
		onDismissRequest = { expanded = false },
		alignment = Alignment.BottomCenter,
		offset = DpOffset(0.dp, 5.dp),
	) {
		PopoverMenu {
			TorrentQuality.entries.forEach { option ->
				PopoverMenuCheckboxItem(
					selected = option == quality,
					onClick = {
						expanded = false
						onQuality(option)
					},
				) {
					Text(stringResource(option.label))
				}
			}
		}
	}
}

/** Title of the current search with the Movies/TV filter and a way back to the trending rows. */
@Composable
private fun ResultsHeader(
	state: TorrentsUiState,
	onFilter: (TorrentTypeFilter) -> Unit,
	onClear: () -> Unit,
) {
	Row(
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
		modifier = Modifier
			.fillMaxWidth()
			.padding(start = 48.dp, end = 48.dp, top = 8.dp)
			.focusRestorer()
			.focusGroup(),
	) {
		TorrentRowHeader(
			text = stringResource(R.string.torrents_search_results, state.searchQuery),
			modifier = Modifier.weight(1f, fill = false),
		)
		if (state.searching) CircularProgressIndicator(modifier = Modifier.size(20.dp))
		Spacer(Modifier.weight(1f))
		TorrentToggleButtons {
			TorrentTypeFilter.entries.forEach { filter ->
				val label = when (filter) {
					TorrentTypeFilter.ALL -> R.string.torrents_filter_all
					TorrentTypeFilter.MOVIES -> R.string.torrents_filter_movies
					TorrentTypeFilter.SHOWS -> R.string.torrents_filter_shows
				}
				TorrentToggleButton(
					text = stringResource(label),
					selected = state.typeFilter == filter,
					onClick = { onFilter(filter) },
				)
			}
		}
		Button(onClick = onClear) {
			Text(stringResource(R.string.torrents_clear_search))
		}
	}
}

@Composable
private fun ResultsGrid(
	state: TorrentsUiState,
	downloads: List<DownloadDto>,
	libraryStatus: (TorrentMovieDto) -> LibraryStatus?,
	onFocus: (TorrentMovieDto) -> Unit,
	onOpen: (TorrentMovieDto) -> Unit,
) {
	val gridFocusRequester = remember { FocusRequester() }
	// Start on the results, not the search box, so pressing down doesn't open the keyboard.
	LaunchedEffect(Unit) { runCatching { gridFocusRequester.requestFocus() } }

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
			columns = GridCells.Adaptive(minSize = 112.dp),
			contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 14.dp, bottom = 27.dp),
			verticalArrangement = Arrangement.spacedBy(16.dp),
			modifier = Modifier
				.fillMaxSize()
				.focusRequester(gridFocusRequester)
				.focusRestorer()
				.focusGroup(),
		) {
			items(state.visibleItems, key = { it.key }) { movie ->
				val itemDownloads = downloadsFor(movie, downloads)
				Box(contentAlignment = Alignment.Center) {
					TorrentMovieCard(
						movie = movie,
						download = itemDownloads.firstOrNull { it.isActive } ?: itemDownloads.firstOrNull(),
						onClick = { onOpen(movie) },
						libraryStatus = libraryStatus(movie),
						onFocus = { onFocus(movie) },
					)
				}
			}
		}
	}
}

/** Trending rows from TMDB, shown when there is no search. Opening a title searches its torrents. */
@Composable
private fun DiscoverRows(
	rows: List<DiscoverRow>,
	homeDownloads: List<DownloadDto>,
	downloadTitles: Map<String, TmdbInfo>,
	onOpenDownload: (TmdbInfo) -> Unit,
	onStopped: (DownloadDto, stopped: Boolean) -> Unit,
	onDelete: (DownloadDto, deleteFiles: Boolean) -> Unit,
	downloads: List<DownloadDto>,
	libraryStatus: (TorrentMovieDto) -> LibraryStatus?,
	onFocus: (TorrentMovieDto) -> Unit,
	onOpen: (TorrentMovieDto) -> Unit,
) {
	val rowsFocusRequester = remember { FocusRequester() }
	// Start on the rows, not the search box, so pressing down doesn't open the keyboard.
	LaunchedEffect(Unit) { runCatching { rowsFocusRequester.requestFocus() } }
	LazyColumn(
		contentPadding = PaddingValues(top = 12.dp, bottom = 27.dp),
		modifier = Modifier
			.fillMaxSize()
			.focusRequester(rowsFocusRequester)
			.focusRestorer()
			.focusGroup(),
	) {
		// What is downloading now and what finished recently comes first.
		if (homeDownloads.isNotEmpty()) {
			item(key = "downloads") {
				TorrentCardRow(title = stringResource(R.string.torrents_row_downloads)) {
					items(homeDownloads, key = { it.hash }) { download ->
						val info = downloadTitles[download.hash]
						DownloadCard(
							download = download,
							info = info,
							onOpen = info?.takeIf { it.id > 0 }?.let { { onOpenDownload(it) } },
							onStopped = { stopped -> onStopped(download, stopped) },
							onDelete = { deleteFiles -> onDelete(download, deleteFiles) },
						)
					}
				}
			}
		}

		items(rows, key = { it.type.name }) { row ->
			val title = when (row.type) {
				DiscoverRowType.NEW_DIGITAL -> stringResource(R.string.torrents_row_new_digital)
				DiscoverRowType.POPULAR_THIS_YEAR,
				DiscoverRowType.POPULAR_LAST_YEAR -> stringResource(R.string.torrents_row_popular_year, row.year)
				DiscoverRowType.NEW_SHOWS -> stringResource(R.string.torrents_row_new_shows)
				DiscoverRowType.TRENDING_MOVIES -> stringResource(R.string.torrents_row_trending_movies)
				DiscoverRowType.TRENDING_SHOWS -> stringResource(R.string.torrents_row_trending_shows)
			}
			TorrentCardRow(title = title) {
				items(row.items, key = { it.key }) { movie ->
					val itemDownloads = downloadsFor(movie, downloads)
					TorrentMovieCard(
						movie = movie,
						download = itemDownloads.firstOrNull { it.isActive } ?: itemDownloads.firstOrNull(),
						onClick = { onOpen(movie) },
						libraryStatus = libraryStatus(movie),
						onFocus = { onFocus(movie) },
					)
				}
			}
		}
	}
}

private const val RECENT_YEARS = 2
private const val RECENT_DOWNLOAD_SECONDS = 7 * 24 * 60 * 60L
private const val MILLIS_PER_SECOND = 1000L

/** Downloads for the home row: everything unfinished first, then what finished in the last week, newest first. */
private fun recentDownloads(downloads: List<DownloadDto>): List<DownloadDto> {
	val recentFrom = System.currentTimeMillis() / MILLIS_PER_SECOND - RECENT_DOWNLOAD_SECONDS
	return downloads
		.filter { !it.isCompleted || it.completedOn <= 0 || it.completedOn >= recentFrom }
		.sortedWith(compareBy<DownloadDto> { it.isCompleted }.thenByDescending { maxOf(it.completedOn, it.addedOn) })
}

/** A download as a poster card; selecting it opens a menu to open the title, stop or resume it, or delete it. */
@Composable
private fun DownloadCard(
	download: DownloadDto,
	info: TmdbInfo?,
	onOpen: (() -> Unit)?,
	onStopped: (stopped: Boolean) -> Unit,
	onDelete: (deleteFiles: Boolean) -> Unit,
) = Box {
	var menuOpen by remember { mutableStateOf(false) }
	val type = download.type ?: TorrentMovieDto.TYPE_MOVIE
	TorrentMovieCard(
		movie = TorrentMovieDto(
			key = "download-${download.hash}",
			type = type,
			title = info?.title?.takeIf { it.isNotBlank() } ?: download.title?.takeIf { it.isNotBlank() } ?: download.name,
			year = download.year,
			tmdb = info,
		),
		download = download,
		onClick = { menuOpen = true },
		subtitle = torrentDownloadStatus(download),
	)
	TorrentActionsMenu(
		expanded = menuOpen,
		onDismissRequest = { menuOpen = false },
		download = download,
		onStopped = onStopped,
		onDelete = onDelete,
		alignment = Alignment.CenterEnd,
		onOpen = onOpen,
	)
}

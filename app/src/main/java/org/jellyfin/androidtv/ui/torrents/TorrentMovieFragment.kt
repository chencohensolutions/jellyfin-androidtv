package org.jellyfin.androidtv.ui.torrents

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import java.util.Locale
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.service.BackgroundService
import org.jellyfin.androidtv.ui.base.CircularProgressIndicator
import org.jellyfin.androidtv.ui.base.Icon
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.LocalShapes
import org.jellyfin.androidtv.ui.base.LocalTextStyle
import org.jellyfin.androidtv.ui.base.ProvideTextStyle
import org.jellyfin.androidtv.ui.base.Seekbar
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.ButtonDefaults
import org.jellyfin.androidtv.ui.base.list.ListButton
import org.jellyfin.androidtv.ui.base.list.ListControlDefaults
import org.jellyfin.androidtv.ui.browsing.composable.inforow.InfoRowColors
import org.jellyfin.androidtv.ui.browsing.composable.inforow.InfoRowCommunityRating
import org.jellyfin.androidtv.ui.browsing.composable.inforow.InfoRowItem
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.design.Tokens
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.compose.koinInject

/**
 * Item page for a movie or TV show: full TMDB details and every torrent found for it.
 * Tag filters narrow the list; pick a version to download it.
 */
class TorrentMovieFragment : Fragment() {
	companion object {
		const val EXTRA_KEY = "movie_key"
	}

	private val viewModel by viewModel<TorrentsViewModel>()
	private val navigationRepository by inject<NavigationRepository>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		viewModel.showDetail(requireArguments().getString(EXTRA_KEY).orEmpty())
	}

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	) = content {
		val state by viewModel.state.collectAsState()
		val downloads by viewModel.downloads.collectAsState()
		val library by viewModel.library.collectAsState()
		val item = state.detail
		val backgroundService = koinInject<BackgroundService>()
		LaunchedEffect(Unit) { viewModel.refreshLibrary() }

		// The title's backdrop goes behind the page, like on the library's item page.
		val backdropUrl = item?.tmdb?.backdropUrl
		LaunchedEffect(item?.key, backdropUrl) {
			if (item != null) backgroundService.setBackgroundUrl(backdropUrl)
		}

		// Base Text falls back to black without a style color; use the theme's text color on the dark background.
		ProvideTextStyle(LocalTextStyle.current.copy(color = JellyfinTheme.colorScheme.onBackground)) {
			when {
				item != null -> TorrentItemDetails(
					item = item,
					downloads = downloads,
					pendingDownloads = state.pendingDownloads,
					searchingTorrents = state.searchingTorrents,
					error = state.error,
					onDownload = { torrent -> viewModel.download(item, torrent) },
					onCancel = viewModel::cancelDownload,
					libraryStatus = viewModel.libraryStatus(item, library),
					directorCredits = state.directorCredits,
					creditStatus = { credit -> library["${credit.info.mediaType}-${credit.info.id}"] },
					onPerson = { navigationRepository.navigate(Destinations.torrentPerson(it.id)) },
					onCredit = { navigationRepository.navigate(Destinations.torrentMovie(viewModel.openCredit(it.info))) },
				)

				state.detailLoading -> TorrentMessage(stringResource(R.string.torrents_searching_versions), loading = true)

				else -> TorrentMessage(
					state.error?.let { stringResource(R.string.torrents_error, it) } ?: stringResource(R.string.torrents_not_found),
				)
			}
		}
	}
}

/** Versions shown before "Show all": enough to pick from without pushing the cast off the page. */
private const val COLLAPSED_VERSIONS = 5

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TorrentItemDetails(
	item: TorrentMovieDto,
	downloads: List<DownloadDto>,
	pendingDownloads: Set<String>,
	searchingTorrents: Boolean,
	error: String?,
	onDownload: (TorrentDto) -> Unit,
	onCancel: (DownloadDto) -> Unit,
	libraryStatus: LibraryStatus?,
	directorCredits: List<CreditDto>,
	creditStatus: (CreditDto) -> LibraryStatus?,
	onPerson: (PersonDto) -> Unit,
	onCredit: (CreditDto) -> Unit,
) {
	val details = item.details
	val pageFocus = remember { FocusRequester() }
	val firstVersionFocus = remember { FocusRequester() }
	val expandedVersionFocus = remember { FocusRequester() }
	// A torrent is shown when it has every selected tag.
	var selection by remember(item.key) { mutableStateOf(TagSelection()) }
	var showAll by remember(item.key) { mutableStateOf(false) }
	val torrents = item.torrentList.filter(selection::matches)
	val collapsed = !showAll && torrents.size > COLLAPSED_VERSIONS + 1
	val visibleTorrents = if (collapsed) torrents.take(COLLAPSED_VERSIONS) else torrents
	// From every torrent, not just the shown ones, so the filters keep their place while filtering.
	val tagOptions = tagOptions(item.torrentList)

	// Start on the best version as soon as there is one, so one press downloads it; until then on the first thing to select.
	val hasTorrents = item.torrentList.isNotEmpty()
	LaunchedEffect(item.key, hasTorrents) {
		// Rows are only attached once the list has been laid out.
		withFrameNanos { }
		val focusedVersion = hasTorrents && runCatching { firstVersionFocus.requestFocus() }.isSuccess
		if (!focusedVersion) runCatching { pageFocus.requestFocus() }
	}
	LaunchedEffect(showAll) {
		if (showAll) {
			withFrameNanos { }
			runCatching { expandedVersionFocus.requestFocus() }
		}
	}

	val creatorRole = stringResource(R.string.torrents_created_by)
	val crew = details?.let { d ->
		d.directorPeople.orEmpty().map { if (it.character.isNullOrBlank()) it.copy(character = creatorRole) else it } +
			d.writers.orEmpty() + d.producers.orEmpty()
	}.orEmpty()

	val listState = rememberLazyListState()
	val scope = rememberCoroutineScope()

	TorrentPageColumn(
		state = listState,
		scope = scope,
		modifier = Modifier
			.fillMaxSize()
			.focusRequester(pageFocus)
			.focusRestorer()
			.focusGroup(),
	) {
		item(key = "header") {
			ItemHeader(item = item, downloads = downloads, libraryStatus = libraryStatus, error = error)
		}

		item(key = "torrents-title") {
			Column(
				verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceSm),
				modifier = Modifier.padding(start = 48.dp, end = 48.dp, bottom = Tokens.Space.spaceSm),
			) {
				Row(
					horizontalArrangement = Arrangement.spacedBy(12.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					TorrentRowHeader(stringResource(R.string.torrents_versions, torrents.size, item.torrentList.size))
					if (searchingTorrents) {
						CircularProgressIndicator(modifier = Modifier.size(18.dp))
						Text(
							stringResource(R.string.torrents_searching_versions),
							fontSize = 14.sp,
							color = JellyfinTheme.colorScheme.listCaption,
						)
					}
				}
				if (!searchingTorrents && item.torrents != null && item.torrentList.isEmpty()) {
					Text(stringResource(R.string.torrents_no_versions), fontSize = 14.sp, color = JellyfinTheme.colorScheme.listCaption)
				}
				if (tagOptions.isNotEmpty()) {
					TagFilters(
						options = tagOptions,
						selection = selection,
						torrents = item.torrentList,
						onToggle = { group, value -> selection = selection.toggle(group, value) },
					)
				}
			}
		}

		itemsIndexed(visibleTorrents, key = { _, t -> t.id }) { index, torrent ->
			val download = downloads.firstOrNull { it.torrentId == torrent.id }
			TorrentRow(
				torrent = torrent,
				download = download,
				pending = torrent.id in pendingDownloads,
				onDownload = { onDownload(torrent) },
				onCancel = { download?.let(onCancel) },
				modifier = Modifier
					.padding(horizontal = 48.dp, vertical = Tokens.Space.space2xs)
					.then(
						when (index) {
							0 -> Modifier.focusRequester(firstVersionFocus)
							COLLAPSED_VERSIONS -> Modifier.focusRequester(expandedVersionFocus)
							else -> Modifier
						}
					),
			)
		}

		if (collapsed) {
			item(key = "torrents-more") {
				ListButton(
					onClick = { showAll = true },
					leadingContent = { Icon(ImageVector.vectorResource(R.drawable.ic_add), contentDescription = null) },
					headingContent = { Text(pluralStringResource(R.plurals.torrents_show_all, torrents.size, torrents.size)) },
					modifier = Modifier.padding(horizontal = 48.dp, vertical = Tokens.Space.space2xs),
				)
			}
		}

		details?.cast?.takeIf { it.isNotEmpty() }?.let { cast ->
			item(key = "cast") {
				TorrentCardRow(title = stringResource(R.string.torrents_cast), modifier = Modifier.padding(top = Tokens.Space.spaceMd)) {
					items(cast) { person -> PersonCard(person, onClick = { onPerson(person) }) }
				}
			}
		}

		// Directors (or creators), writers and up to 5 producers in one row; each opens a filmography.
		if (crew.isNotEmpty()) {
			item(key = "crew") {
				TorrentCardRow(title = stringResource(R.string.torrents_crew), modifier = Modifier.padding(top = Tokens.Space.spaceSm)) {
					items(crew) { person -> PersonCard(person, onClick = { onPerson(person) }) }
				}
			}
		}

		val director = details?.directorPeople?.firstOrNull()
		if (director != null && directorCredits.isNotEmpty()) {
			item(key = "director-credits") {
				TorrentCardRow(
					title = stringResource(R.string.torrents_more_from, director.name),
					modifier = Modifier.padding(top = Tokens.Space.spaceSm),
				) {
					items(directorCredits, key = { it.info.mediaType + it.info.id }) { credit ->
						CreditCard(
							credit = credit,
							libraryStatus = creditStatus(credit),
							download = null,
							onClick = { onCredit(credit) },
						)
					}
				}
			}
		}
	}
}

private val TagGroup.label
	get() = when (this) {
		TagGroup.SEASON -> R.string.torrents_filter_season
		TagGroup.RESOLUTION -> R.string.torrents_filter_resolution
		TagGroup.SOURCE -> R.string.torrents_filter_source
		TagGroup.HDR -> R.string.torrents_filter_hdr
		TagGroup.CODEC -> R.string.torrents_filter_codec
	}

private val FilterLabelWidth = 120.dp

/**
 * The tag filters on a panel, one row per group with its name on the left. Each tag shows how many versions picking
 * it would leave, given the other selected tags.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagFilters(
	options: Map<TagGroup, List<String>>,
	selection: TagSelection,
	torrents: List<TorrentDto>,
	onToggle: (TagGroup, String) -> Unit,
) {
	TorrentToggleButtons {
		Column(
			verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceSm),
			modifier = Modifier
				.fillMaxWidth()
				.background(JellyfinTheme.colorScheme.surface.copy(alpha = 0.6f), LocalShapes.current.large)
				.padding(horizontal = 12.dp, vertical = 10.dp)
				.focusRestorer()
				.focusGroup(),
		) {
			options.forEach { (group, values) ->
				Row {
					// As tall as a button, so the name lines up with the first line of tags.
					Box(
						contentAlignment = Alignment.CenterStart,
						modifier = Modifier
							.width(FilterLabelWidth)
							.height(40.dp),
					) {
						Text(
							text = stringResource(group.label).uppercase(),
							fontSize = 13.sp,
							fontWeight = FontWeight.W600,
							color = JellyfinTheme.colorScheme.listCaption,
							maxLines = 1,
							overflow = TextOverflow.Ellipsis,
						)
					}
					FlowRow(
						horizontalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs),
						verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs),
						modifier = Modifier.weight(1f),
					) {
						values.forEach { value ->
							TorrentToggleButton(
								text = value,
								selected = selection.isSelected(group, value),
								count = selection.count(torrents, group, value),
								onClick = { onToggle(group, value) },
							)
						}
					}
				}
			}
		}
	}
}

@Composable
private fun ItemHeader(
	item: TorrentMovieDto,
	downloads: List<DownloadDto>,
	libraryStatus: LibraryStatus?,
	error: String?,
) {
	val details = item.details
	val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.ROOT
	val facts = listOfNotNull(
		details?.directors?.takeIf { it.isNotEmpty() }?.let {
			stringResource(if (item.isTv) R.string.torrents_created_by else R.string.torrents_director) to it.joinToString(", ")
		},
		details?.releaseDate?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.torrents_release_date) to it },
		details?.status?.takeIf { it.isNotBlank() && item.isTv }?.let { stringResource(R.string.torrents_status) to it },
		details?.countries?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.torrents_country) to it.joinToString(", ") },
		details?.originalLanguage?.takeIf { it.isNotBlank() }?.let {
			stringResource(R.string.torrents_language) to Locale.forLanguageTag(it).getDisplayLanguage(locale).ifBlank { it }
		},
	)
	val active = downloadsFor(item, downloads).let { list -> list.firstOrNull { it.isActive } ?: list.firstOrNull() }
	val rating = details?.rating?.takeIf { it > 0 } ?: item.tmdb?.rating?.takeIf { it > 0 }

	TorrentDetailsHeader(
		title = item.displayTitle,
		imageUrl = item.posterUrl,
		facts = facts,
		subtitle = details?.genres?.joinToString(" / "),
		infoRow = {
			if (item.year > 0) InfoRowItem(contentDescription = null) { Text(item.year.toString()) }
			rating?.let { InfoRowCommunityRating((it / 10).toFloat()) }
			details?.runtimeMinutes?.takeIf { it > 0 }?.let { minutes ->
				InfoRowItem(contentDescription = null) { Text("${minutes / 60}h ${minutes % 60}m".removePrefix("0h ")) }
			}
			if (item.isTv && details != null && details.seasons > 0) {
				InfoRowItem(contentDescription = null) {
					Text(
						pluralStringResource(R.plurals.torrents_seasons, details.seasons, details.seasons) + ", " +
							pluralStringResource(R.plurals.torrents_episodes, details.episodes, details.episodes)
					)
				}
			}
			InfoRowItem(contentDescription = null, colors = InfoRowColors.Default) {
				Text(stringResource(if (item.isTv) R.string.torrents_tv_show else R.string.torrents_movie))
			}
			when {
				active != null && !active.isCompleted -> InfoRowItem(contentDescription = null, colors = InfoRowColors.Default) {
					Text(stringResource(R.string.torrents_label_downloading) + String.format(Locale.US, " %.0f%%", active.progress * 100))
				}

				active != null -> InfoRowItem(contentDescription = null, colors = InfoRowColors.Green) {
					Text(stringResource(R.string.torrents_downloaded))
				}

				libraryStatus != null -> InfoRowItem(contentDescription = null, colors = InfoRowColors.Green) {
					Text(stringResource(libraryLabel(libraryStatus)))
				}

				else -> Unit
			}
		},
	) {
		details?.tagline?.takeIf { it.isNotBlank() }?.let {
			Text(it, fontSize = 14.sp, fontStyle = FontStyle.Italic, color = JellyfinTheme.colorScheme.listCaption)
		}
		(details?.overview ?: item.tmdb?.overview)?.takeIf { it.isNotBlank() }?.let {
			Text(it, fontSize = 16.sp, fontWeight = FontWeight.Light, maxLines = 6, overflow = TextOverflow.Ellipsis)
		}
		error?.let {
			Text(stringResource(R.string.torrents_error, it), fontSize = 13.sp, color = JellyfinTheme.colorScheme.recording)
		}
	}
}

/** One version as a list row, in the style of the settings lists: selecting the row downloads it (or cancels the download). */
@Composable
private fun TorrentRow(
	torrent: TorrentDto,
	download: DownloadDto?,
	pending: Boolean,
	onDownload: () -> Unit,
	onCancel: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val interactionSource = remember { MutableInteractionSource() }
	val focused by interactionSource.collectIsFocusedAsState()
	val tags = (listOfNotNull(torrent.episode, torrent.parsed.resolution, torrent.parsed.source) + torrent.parsed.hdrTags + listOfNotNull(torrent.parsed.codec))
		.filter { it.isNotBlank() }
	val action = when {
		pending -> R.string.torrents_adding
		download == null -> R.string.torrents_download
		download.isCompleted -> R.string.torrents_downloaded
		else -> R.string.lbl_cancel
	}

	ListButton(
		onClick = {
			when {
				pending -> Unit
				download == null -> onDownload()
				!download.isCompleted -> onCancel()
				else -> Unit
			}
		},
		modifier = modifier,
		interactionSource = interactionSource,
		colors = ListControlDefaults.colors(containerColor = JellyfinTheme.colorScheme.surface.copy(alpha = 0.6f)),
		overlineContent = if (tags.isEmpty()) null else {
			{
				Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs)) {
					tags.forEach { TorrentBadge(it) }
				}
			}
		},
		headingContent = { Text(torrent.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
		captionContent = {
			Text(
				listOfNotNull(
					formatBytes(torrent.size),
					pluralStringResource(R.plurals.torrents_seeds, torrent.seeds, torrent.seeds),
					torrent.engine?.takeIf { it.isNotBlank() },
				).joinToString(" · ")
			)
		},
		trailingContent = { RowAction(text = stringResource(action), focused = focused) },
		footerContent = if (download == null || download.isCompleted) null else {
			{
				Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs)) {
					Seekbar(
						progress = download.progress.toFloat().coerceIn(0f, 1f),
						enabled = false,
						modifier = Modifier
							.fillMaxWidth()
							.height(4.dp),
					)
					Text(downloadStatus(download), style = JellyfinTheme.typography.listCaption.copy(color = JellyfinTheme.colorScheme.listCaption))
				}
			}
		},
	)
}

/** What selecting the row does, drawn as a button that lights up with the row's focus. */
@Composable
private fun RowAction(text: String, focused: Boolean) {
	val colorScheme = JellyfinTheme.colorScheme
	Text(
		text = text,
		fontSize = 14.sp,
		color = if (focused) colorScheme.onButtonFocused else colorScheme.onButton,
		modifier = Modifier
			.background(if (focused) colorScheme.buttonFocused else colorScheme.button, ButtonDefaults.Shape)
			.padding(horizontal = 16.dp, vertical = 8.dp),
	)
}

@Composable
private fun downloadStatus(download: DownloadDto): String {
	val percent = String.format(Locale.US, "%.0f%%", download.progress * 100)
	return when (download.state) {
		DownloadDto.STATE_QUEUED -> stringResource(R.string.torrents_state_queued)
		DownloadDto.STATE_PAUSED -> stringResource(R.string.torrents_state_paused, percent)
		DownloadDto.STATE_DOWNLOADING -> listOfNotNull(
			percent,
			"${formatBytes(download.dlSpeed)}/s",
			formatEta(download.etaSeconds)?.let { stringResource(R.string.torrents_eta, it) },
		).joinToString(" · ")

		else -> download.error ?: download.state
	}
}

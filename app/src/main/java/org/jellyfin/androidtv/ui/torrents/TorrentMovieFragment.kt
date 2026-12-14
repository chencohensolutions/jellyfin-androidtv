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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.service.BackgroundService
import org.jellyfin.androidtv.ui.base.CircularProgressIndicator
import org.jellyfin.androidtv.ui.base.Icon
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.LocalTextStyle
import org.jellyfin.androidtv.ui.base.ProvideTextStyle
import org.jellyfin.androidtv.ui.base.Seekbar
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.Button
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
import java.util.Locale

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
			TorrentSteadyScroll {
				when {
					item != null -> TorrentItemDetails(
						item = item,
						downloads = downloads,
						pendingDownloads = state.pendingDownloads,
						searchingTorrents = state.searchingTorrents,
						error = state.error,
						onDownload = { torrent, streaming -> viewModel.download(item, torrent, streaming) },
						onStopped = viewModel::setDownloadStopped,
						onDelete = viewModel::deleteDownload,
						libraryStatus = viewModel.libraryStatus(item, library),
						onOpenInLibrary = viewModel.libraryItemId(item)?.takeIf { library.isNotEmpty() }?.let { id ->
							{ navigationRepository.navigate(Destinations.itemDetails(id)) }
						},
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
}

/** A tag group the torrent list can be filtered by. */
private enum class TagGroup { SEASON, RESOLUTION, SOURCE, HDR, CODEC }

/** Display names for the tags that aren't taken from the release name as they are. */
private data class TagLabels(val hdr: Map<HdrFormat, String>, val sdr: String)

/** The same names the library's info row uses for these formats. */
@Composable
private fun rememberTagLabels(): TagLabels {
	val hdr = mapOf(
		HdrFormat.DOLBY_VISION to stringResource(R.string.dolby_vision),
		HdrFormat.HDR10_PLUS to stringResource(R.string.hdr10_plus),
		HdrFormat.HDR10 to stringResource(R.string.hdr10),
		HdrFormat.HLG to stringResource(R.string.hlg),
		HdrFormat.HDR to stringResource(R.string.torrents_tag_hdr),
	)
	val sdr = stringResource(R.string.sdr)
	return remember(hdr, sdr) { TagLabels(hdr, sdr) }
}

/** A torrent's tags in [group]. HDR can give several: a Dolby Vision release with an HDR10 layer has both. */
private fun TorrentDto.tags(group: TagGroup, labels: TagLabels): List<String> = when (group) {
	TagGroup.SEASON -> listOfNotNull(parsed.season.takeIf { it > 0 }?.let { "S%02d".format(Locale.US, it) })
	TagGroup.RESOLUTION -> listOfNotNull(parsed.resolution)
	TagGroup.SOURCE -> listOfNotNull(parsed.source)
	TagGroup.HDR -> parsed.hdrFormats.mapNotNull { labels.hdr[it] }.ifEmpty { listOf(labels.sdr) }
	TagGroup.CODEC -> listOfNotNull(parsed.codec)
}.filter { it.isNotBlank() }

private val TagGroup.label
	get() = when (this) {
		TagGroup.SEASON -> R.string.torrents_tag_season
		TagGroup.RESOLUTION -> R.string.torrents_tag_resolution
		TagGroup.SOURCE -> R.string.torrents_tag_source
		TagGroup.HDR -> R.string.torrents_tag_hdr
		TagGroup.CODEC -> R.string.torrents_tag_codec
	}

/** One choice in a tag group, with how many versions it would leave given the choices made in the other groups. */
private data class TagOption(val value: String, val count: Int)

private fun tagOptions(
	torrents: List<TorrentDto>,
	selected: Map<TagGroup, String>,
	labels: TagLabels,
): Map<TagGroup, List<TagOption>> = TagGroup.entries.associateWith { group ->
	val others = selected - group
	val pool = torrents.filter { t -> others.all { (other, value) -> value in t.tags(other, labels) } }
	torrents.flatMap { it.tags(group, labels) }.distinct().sorted().map { value ->
		TagOption(value, pool.count { value in it.tags(group, labels) })
	}
}.filterValues { it.size > 1 } // a filter with one option filters nothing

/** Lines the library button up with the title and overview above it. */
private val HeaderTextInset = 142.dp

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
	onDownload: (TorrentDto, streaming: Boolean) -> Unit,
	onStopped: (DownloadDto, stopped: Boolean) -> Unit,
	onDelete: (DownloadDto, deleteFiles: Boolean) -> Unit,
	libraryStatus: LibraryStatus?,
	onOpenInLibrary: (() -> Unit)?,
	directorCredits: List<CreditDto>,
	creditStatus: (CreditDto) -> LibraryStatus?,
	onPerson: (PersonDto) -> Unit,
	onCredit: (CreditDto) -> Unit,
) {
	val details = item.details
	val pageFocus = remember { FocusRequester() }
	val firstVersionFocus = remember { FocusRequester() }
	val expandedVersionFocus = remember { FocusRequester() }
	// Selected tag per group; a torrent is shown when it matches every selected tag.
	var selected by remember(item.key) { mutableStateOf(mapOf<TagGroup, String>()) }
	var showAll by remember(item.key) { mutableStateOf(false) }
	val labels = rememberTagLabels()
	val torrents = remember(item.torrentList, selected, labels) {
		item.torrentList.filter { t -> selected.all { (group, value) -> value in t.tags(group, labels) } }
	}
	val collapsed = !showAll && torrents.size > COLLAPSED_VERSIONS + 1
	val visibleTorrents = if (collapsed) torrents.take(COLLAPSED_VERSIONS) else torrents
	val tagOptions = remember(item.torrentList, selected, labels) { tagOptions(item.torrentList, selected, labels) }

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

	LazyColumn(
		contentPadding = PaddingValues(bottom = 27.dp),
		modifier = Modifier
			.fillMaxSize()
			.focusRequester(pageFocus)
			.focusRestorer()
			.focusGroup(),
	) {
		item(key = "header") {
			ItemHeader(item = item, downloads = downloads, libraryStatus = libraryStatus, error = error)
		}

		if (onOpenInLibrary != null) {
			item(key = "library") {
				Button(
					onClick = onOpenInLibrary,
					modifier = Modifier.padding(start = 48.dp + HeaderTextInset, bottom = Tokens.Space.spaceMd),
				) {
					Icon(
						imageVector = ImageVector.vectorResource(R.drawable.ic_play),
						contentDescription = null,
						modifier = Modifier.size(18.dp),
					)
					Spacer(Modifier.width(8.dp))
					Text(stringResource(R.string.torrents_open_in_library))
				}
			}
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
						selected = selected,
						onSelect = { group, value ->
							selected = if (selected[group] == value) selected - group else selected + (group to value)
						},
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
				onDownload = { streaming -> onDownload(torrent, streaming) },
				onStopped = { stopped -> download?.let { onStopped(it, stopped) } },
				onDelete = { deleteFiles -> download?.let { onDelete(it, deleteFiles) } },
				labels = labels,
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

/** The tag filters, one labelled row per group; each choice shows how many versions it would leave. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagFilters(
	options: Map<TagGroup, List<TagOption>>,
	selected: Map<TagGroup, String>,
	onSelect: (TagGroup, String) -> Unit,
) {
	Column(
		verticalArrangement = Arrangement.spacedBy(Tokens.Space.space2xs),
		modifier = Modifier
			.fillMaxWidth()
			.background(JellyfinTheme.colorScheme.surface.copy(alpha = 0.6f), JellyfinTheme.shapes.large)
			.padding(horizontal = 12.dp, vertical = Tokens.Space.spaceSm)
			.focusRestorer()
			.focusGroup(),
	) {
		TorrentToggleButtons {
			options.forEach { (group, values) ->
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(
						text = stringResource(group.label).uppercase(),
						style = JellyfinTheme.typography.listOverline.copy(color = JellyfinTheme.colorScheme.listCaption),
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.width(TagLabelWidth),
					)
					FlowRow(
						horizontalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs),
						verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs),
						modifier = Modifier.weight(1f),
					) {
						values.forEach { option ->
							TorrentToggleButton(
								text = option.value,
								selected = selected[group] == option.value,
								onClick = { onSelect(group, option.value) },
								count = option.count,
							)
						}
					}
				}
			}
		}
	}
}

private val TagLabelWidth = 96.dp

/** One version as a list row, in the style of the settings lists: selecting it opens the download menu. */
@Composable
private fun TorrentRow(
	torrent: TorrentDto,
	download: DownloadDto?,
	pending: Boolean,
	onDownload: (streaming: Boolean) -> Unit,
	onStopped: (stopped: Boolean) -> Unit,
	onDelete: (deleteFiles: Boolean) -> Unit,
	labels: TagLabels,
	modifier: Modifier = Modifier,
) {
	val interactionSource = remember { MutableInteractionSource() }
	val focused by interactionSource.collectIsFocusedAsState()
	val tags = (
		listOfNotNull(torrent.episode, torrent.parsed.resolution, torrent.parsed.source) +
			torrent.parsed.hdrFormats.mapNotNull { labels.hdr[it] } +
			listOfNotNull(torrent.parsed.codec)
		).filter { it.isNotBlank() }
	val action = when {
		pending -> R.string.torrents_adding
		download == null -> R.string.torrents_download
		download.isCompleted -> R.string.torrents_downloaded
		download.isPaused -> R.string.torrents_paused
		else -> R.string.torrents_label_downloading
	}
	var menuOpen by remember { mutableStateOf(false) }

	Box(modifier = modifier) {
		TorrentActionsMenu(
			expanded = menuOpen,
			onDismissRequest = { menuOpen = false },
			download = download,
			onStopped = onStopped,
			onDelete = onDelete,
			onDownload = onDownload,
		)

	ListButton(
		// Opens the menu: how to download it, or what to do with the download.
		onClick = { if (!pending) menuOpen = true },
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
					Text(torrentDownloadStatus(download), style = JellyfinTheme.typography.listCaption.copy(color = JellyfinTheme.colorScheme.listCaption))
				}
			}
		},
	)
	}
}

/** What selecting the row opens a menu for, drawn as a button that lights up with the row's focus. */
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

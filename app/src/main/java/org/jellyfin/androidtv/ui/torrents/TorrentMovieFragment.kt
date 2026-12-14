package org.jellyfin.androidtv.ui.torrents

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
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
import org.jellyfin.androidtv.ui.composable.AsyncImage
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.util.Locale

/**
 * Item page for a movie or TV show: full TMDB details and every torrent found for it.
 * Tag filters narrow the list; pick a version and press Download.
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
		LaunchedEffect(Unit) { viewModel.refreshLibrary() }

		// Base Text falls back to black without a style color; use the theme's text color on the dark background.
		ProvideTextStyle(LocalTextStyle.current.copy(color = JellyfinTheme.colorScheme.onBackground)) {
			Column(modifier = Modifier.fillMaxSize()) {
				MainToolbar(MainToolbarActiveButton.Torrents)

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

					state.detailLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						CircularProgressIndicator()
					}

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

private fun TorrentDto.tag(group: TagGroup): String? = when (group) {
	TagGroup.SEASON -> parsed.season.takeIf { it > 0 }?.let { "S%02d".format(Locale.US, it) }
	TagGroup.RESOLUTION -> parsed.resolution
	TagGroup.SOURCE -> parsed.source
	TagGroup.HDR -> parsed.hdr?.takeIf { it.isNotBlank() } ?: "SDR"
	TagGroup.CODEC -> parsed.codec
}?.takeIf { it.isNotBlank() }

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
	val firstFocus = remember { FocusRequester() }
	// Selected tag per group; a torrent is shown when it matches every selected tag.
	var selected by remember(item.key) { mutableStateOf(mapOf<TagGroup, String>()) }
	val torrents = item.torrentList.filter { t -> selected.all { (group, value) -> t.tag(group) == value } }
	val tagOptions = TagGroup.entries.associateWith { group ->
		item.torrentList.mapNotNull { it.tag(group) }.distinct().sorted()
	}.filterValues { it.size > 1 } // a filter with one option filters nothing

	LaunchedEffect(item.key) { runCatching { firstFocus.requestFocus() } }
	val creatorRole = stringResource(R.string.torrents_created_by)
	val crew = details?.let { d ->
		d.directorPeople.orEmpty().map { if (it.character.isNullOrBlank()) it.copy(character = creatorRole) else it } +
			d.writers.orEmpty() + d.producers.orEmpty()
	}.orEmpty()

	Box(modifier = Modifier.fillMaxSize()) {
		item.tmdb?.backdropUrl?.let { backdrop ->
			AsyncImage(
				url = backdrop,
				aspectRatio = 16f / 9f,
				scaleType = ImageView.ScaleType.CENTER_CROP,
				modifier = Modifier
					.fillMaxSize()
					.alpha(0.18f),
			)
		}

		Row(
			horizontalArrangement = Arrangement.spacedBy(32.dp),
			modifier = Modifier
				.fillMaxSize()
				.padding(horizontal = 48.dp, vertical = 12.dp),
		) {
			Column(
				verticalArrangement = Arrangement.spacedBy(12.dp),
				modifier = Modifier.width(220.dp),
			) {
				Box(
					modifier = Modifier
						.fillMaxWidth()
						.clip(RoundedCornerShape(6.dp))
						.background(JellyfinTheme.colorScheme.surface),
				) {
					if (item.posterUrl != null) {
						AsyncImage(url = item.posterUrl, aspectRatio = 2f / 3f, modifier = Modifier.fillMaxWidth())
					}
				}
				// Quick facts under the poster.
				details?.directors?.takeIf { it.isNotEmpty() }?.let {
					Fact(stringResource(if (item.isTv) R.string.torrents_created_by else R.string.torrents_director), it.joinToString(", "))
				}
				details?.releaseDate?.takeIf { it.isNotBlank() }?.let { Fact(stringResource(R.string.torrents_release_date), it) }
				details?.status?.takeIf { it.isNotBlank() && item.isTv }?.let { Fact(stringResource(R.string.torrents_status), it) }
				details?.countries?.takeIf { it.isNotEmpty() }?.let { Fact(stringResource(R.string.torrents_country), it.joinToString(", ")) }
				details?.originalLanguage?.takeIf { it.isNotBlank() }?.let {
					Fact(stringResource(R.string.torrents_language), Locale.forLanguageTag(it).getDisplayLanguage(ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.ROOT).ifBlank { it })
				}
			}

			LazyColumn(
				verticalArrangement = Arrangement.spacedBy(10.dp),
				contentPadding = PaddingValues(bottom = 32.dp),
				modifier = Modifier
					.weight(1f)
					.focusRestorer()
					.focusGroup(),
			) {
				item(key = "header") {
					Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
						val title = if (item.year > 0) "${item.displayTitle} (${item.year})" else item.displayTitle
						Text(title, fontSize = 28.sp)
						val active = downloadsFor(item, downloads).let { list -> list.firstOrNull { it.isActive } ?: list.firstOrNull() }
						val label = when {
							active != null && !active.isCompleted ->
								stringResource(R.string.torrents_label_downloading) + String.format(Locale.US, " %.0f%%", active.progress * 100)
							active != null -> stringResource(R.string.torrents_downloaded)
							libraryStatus != null -> stringResource(libraryLabel(libraryStatus))
							else -> null
						}
						label?.let { TorrentBadge(it) }
						details?.tagline?.takeIf { it.isNotBlank() }?.let {
							Text(it, fontSize = 15.sp, color = JellyfinTheme.colorScheme.listCaption)
						}
						Text(
							text = infoLine(item, details),
							fontSize = 14.sp,
							color = JellyfinTheme.colorScheme.listCaption,
						)
						(details?.overview ?: item.tmdb?.overview)?.takeIf { it.isNotBlank() }?.let {
							Text(it, fontSize = 15.sp, maxLines = 8, overflow = TextOverflow.Ellipsis)
						}
						error?.let {
							Text(stringResource(R.string.torrents_error, it), fontSize = 13.sp, color = JellyfinTheme.colorScheme.recording)
						}
					}
				}

				details?.cast?.takeIf { it.isNotEmpty() }?.let { cast ->
					item(key = "cast") {
						Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
							Text(stringResource(R.string.torrents_cast), fontSize = 18.sp)
							LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
								items(cast) { person -> PersonCard(person, onClick = { onPerson(person) }) }
							}
						}
					}
				}

				// Directors (or creators), writers and up to 5 producers in one row; each opens a filmography.
				if (crew.isNotEmpty()) {
					item(key = "crew") {
						Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
							Text(stringResource(R.string.torrents_crew), fontSize = 18.sp)
							LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
								items(crew) { person -> PersonCard(person, onClick = { onPerson(person) }) }
							}
						}
					}
				}

				item(key = "torrents-title") {
					Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
						Text(stringResource(R.string.torrents_versions, torrents.size, item.torrentList.size), fontSize = 18.sp)
						when {
							searchingTorrents -> Row(
								horizontalArrangement = Arrangement.spacedBy(10.dp),
								verticalAlignment = Alignment.CenterVertically,
							) {
								CircularProgressIndicator(modifier = Modifier.size(18.dp))
								Text(stringResource(R.string.torrents_searching_versions), fontSize = 14.sp)
							}

							item.torrents != null && item.torrentList.isEmpty() ->
								Text(stringResource(R.string.torrents_no_versions), fontSize = 14.sp, color = JellyfinTheme.colorScheme.listCaption)
						}
						tagOptions.forEach { (group, values) ->
							FlowRow(
								horizontalArrangement = Arrangement.spacedBy(8.dp),
								verticalArrangement = Arrangement.spacedBy(8.dp),
							) {
								values.forEach { value ->
									val isSelected = selected[group] == value
									TagChip(
										text = value,
										selected = isSelected,
										onClick = { selected = if (isSelected) selected - group else selected + (group to value) },
									)
								}
							}
						}
					}
				}

				itemsIndexed(torrents, key = { _, t -> t.id }) { index, torrent ->
					val download = downloads.firstOrNull { it.torrentId == torrent.id }
					TorrentRow(
						torrent = torrent,
						download = download,
						pending = torrent.id in pendingDownloads,
						onDownload = { onDownload(torrent) },
						onCancel = { download?.let(onCancel) },
						modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
					)
				}

				val director = details?.directorPeople?.firstOrNull()
				if (director != null && directorCredits.isNotEmpty()) {
					item(key = "director-credits") {
						Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
							Text(stringResource(R.string.torrents_more_from, director.name), fontSize = 18.sp)
							LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
								items(directorCredits, key = { it.info.mediaType + it.info.id }) { credit ->
									CreditCard(
										credit = credit,
										libraryStatus = creditStatus(credit),
										download = null,
										onClick = { onCredit(credit) },
										modifier = Modifier.width(130.dp),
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

@Composable
private fun infoLine(item: TorrentMovieDto, details: DetailsDto?): String {
	val parts = mutableListOf<String>()
	parts += stringResource(if (item.isTv) R.string.torrents_tv_show else R.string.torrents_movie)
	val rating = details?.rating?.takeIf { it > 0 } ?: item.tmdb?.rating?.takeIf { it > 0 }
	rating?.let { parts += String.format(Locale.US, "★ %.1f", it) }
	details?.genres?.takeIf { it.isNotEmpty() }?.let { parts += it.joinToString(", ") }
	details?.runtimeMinutes?.takeIf { it > 0 }?.let { parts += "${it / 60}h ${it % 60}m".removePrefix("0h ") }
	if (item.isTv && details != null && details.seasons > 0) {
		parts += pluralStringResource(R.plurals.torrents_seasons, details.seasons, details.seasons) + ", " +
			pluralStringResource(R.plurals.torrents_episodes, details.episodes, details.episodes)
	}
	return parts.joinToString(" · ")
}

@Composable
private fun Fact(label: String, value: String) {
	Column {
		Text(label, fontSize = 12.sp, color = JellyfinTheme.colorScheme.listOverline)
		Text(value, fontSize = 14.sp)
	}
}

@Composable
private fun TagChip(text: String, selected: Boolean, onClick: () -> Unit) {
	Button(
		onClick = onClick,
		colors = if (selected) {
			ButtonDefaults.colors(
				containerColor = JellyfinTheme.colorScheme.badge,
				contentColor = JellyfinTheme.colorScheme.onBadge,
			)
		} else {
			ButtonDefaults.colors()
		},
		contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
	) {
		Text(text, fontSize = 13.sp)
	}
}

@Composable
private fun TorrentRow(
	torrent: TorrentDto,
	download: DownloadDto?,
	pending: Boolean,
	onDownload: () -> Unit,
	onCancel: () -> Unit,
	modifier: Modifier = Modifier,
) {
	Row(
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(16.dp),
		modifier = Modifier
			.fillMaxWidth()
			.clip(RoundedCornerShape(6.dp))
			.background(JellyfinTheme.colorScheme.surface.copy(alpha = 0.8f))
			.padding(12.dp),
	) {
		Column(
			verticalArrangement = Arrangement.spacedBy(4.dp),
			modifier = Modifier.weight(1f),
		) {
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				listOfNotNull(torrent.episode, torrent.parsed.resolution, torrent.parsed.source, torrent.parsed.hdr, torrent.parsed.codec)
					.filter { it.isNotBlank() }
					.forEach { TorrentBadge(it) }
			}
			Text(torrent.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
			val details = listOfNotNull(
				formatBytes(torrent.size),
				pluralStringResource(R.plurals.torrents_seeds, torrent.seeds, torrent.seeds),
				torrent.engine?.takeIf { it.isNotBlank() },
			).joinToString(" · ")
			Text(details, fontSize = 12.sp, color = JellyfinTheme.colorScheme.listCaption)

			if (download != null && !download.isCompleted) {
				TorrentProgressBar(download.progress.toFloat(), modifier = Modifier.padding(top = 4.dp))
				Text(downloadStatus(download), fontSize = 12.sp, color = JellyfinTheme.colorScheme.listCaption)
			}
		}

		when {
			download == null -> Button(onClick = onDownload, enabled = !pending, modifier = modifier) {
				Text(stringResource(if (pending) R.string.torrents_adding else R.string.torrents_download))
			}

			download.isCompleted -> Button(onClick = {}, modifier = modifier) {
				Text(stringResource(R.string.torrents_downloaded))
			}

			else -> Button(onClick = onCancel, modifier = modifier) {
				Text(stringResource(R.string.lbl_cancel))
			}
		}
	}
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

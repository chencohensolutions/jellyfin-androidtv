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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.CircularProgressIndicator
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.Button
import org.jellyfin.androidtv.ui.composable.AsyncImage
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.util.Locale

/** Details for one movie: TMDB info and every torrent found for it, each with a Download button. */
class TorrentMovieFragment : Fragment() {
	companion object {
		const val EXTRA_KEY = "movie_key"
	}

	private val viewModel by viewModel<TorrentsViewModel>()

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
		val key = remember { requireArguments().getString(EXTRA_KEY).orEmpty() }
		val state by viewModel.state.collectAsState()
		val movie = state.movies.firstOrNull { it.key == key }

		Column(modifier = Modifier.fillMaxSize()) {
			MainToolbar(MainToolbarActiveButton.Torrents)

			when {
				movie != null -> TorrentMovieDetails(
					movie = movie,
					pendingDownloads = state.pendingDownloads,
					error = state.error,
					onDownload = viewModel::download,
					onCancel = viewModel::cancelDownload,
				)

				state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
					CircularProgressIndicator()
				}

				else -> TorrentMessage(state.error?.let { stringResource(R.string.torrents_error, it) } ?: stringResource(R.string.torrents_not_found))
			}
		}
	}
}

@Composable
private fun TorrentMovieDetails(
	movie: TorrentMovieDto,
	pendingDownloads: Set<String>,
	error: String?,
	onDownload: (torrentId: String) -> Unit,
	onCancel: (torrentId: String) -> Unit,
) {
	val firstButton = remember { FocusRequester() }
	LaunchedEffect(movie.key) { runCatching { firstButton.requestFocus() } }

	Box(modifier = Modifier.fillMaxSize()) {
		movie.tmdb?.backdropUrl?.let { backdrop ->
			AsyncImage(
				url = backdrop,
				aspectRatio = 16f / 9f,
				scaleType = ImageView.ScaleType.CENTER_CROP,
				modifier = Modifier
					.fillMaxSize()
					.alpha(0.2f),
			)
		}

		Row(
			horizontalArrangement = Arrangement.spacedBy(32.dp),
			modifier = Modifier
				.fillMaxSize()
				.padding(horizontal = 48.dp, vertical = 16.dp),
		) {
			Box(
				modifier = Modifier
					.width(220.dp)
					.clip(RoundedCornerShape(6.dp))
					.background(JellyfinTheme.colorScheme.surface),
			) {
				if (movie.posterUrl != null) {
					AsyncImage(url = movie.posterUrl, aspectRatio = 2f / 3f, modifier = Modifier.fillMaxWidth())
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
				item {
					Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
						val title = if (movie.year > 0) "${movie.displayTitle} (${movie.year})" else movie.displayTitle
						Text(title, fontSize = 28.sp)
						movie.tmdb?.rating?.takeIf { it > 0 }?.let {
							Text(
								text = String.format(Locale.US, "★ %.1f", it),
								fontSize = 15.sp,
								color = JellyfinTheme.colorScheme.listCaption,
							)
						}
						movie.tmdb?.overview?.takeIf { it.isNotBlank() }?.let {
							Text(it, fontSize = 15.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
						}
						error?.let {
							Text(stringResource(R.string.torrents_error, it), fontSize = 13.sp, color = JellyfinTheme.colorScheme.recording)
						}
						Text(
							text = stringResource(R.string.torrents_found, movie.torrentList.size),
							fontSize = 18.sp,
							modifier = Modifier.padding(top = 12.dp),
						)
					}
				}

				itemsIndexed(movie.torrentList, key = { _, t -> t.id }) { index, torrent ->
					TorrentRow(
						torrent = torrent,
						download = movie.downloadFor(torrent.id),
						pending = torrent.id in pendingDownloads,
						onDownload = { onDownload(torrent.id) },
						onCancel = { onCancel(torrent.id) },
						buttonModifier = if (index == 0) Modifier.focusRequester(firstButton) else Modifier,
					)
				}
			}
		}
	}
}

@Composable
private fun TorrentRow(
	torrent: TorrentDto,
	download: DownloadDto?,
	pending: Boolean,
	onDownload: () -> Unit,
	onCancel: () -> Unit,
	buttonModifier: Modifier,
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
				listOfNotNull(torrent.parsed.resolution, torrent.parsed.source, torrent.parsed.hdr, torrent.parsed.codec)
					.filter { it.isNotBlank() }
					.forEach { TorrentBadge(it) }
			}
			Text(torrent.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
			val details = listOfNotNull(
				formatBytes(torrent.size),
				stringResource(R.string.torrents_seeds, torrent.seeds),
				torrent.engine?.takeIf { it.isNotBlank() },
			).joinToString(" · ")
			Text(details, fontSize = 12.sp, color = JellyfinTheme.colorScheme.listCaption)

			if (download != null && !download.isCompleted) {
				TorrentProgressBar(download.progress.toFloat(), modifier = Modifier.padding(top = 4.dp))
				Text(downloadStatus(download), fontSize = 12.sp, color = JellyfinTheme.colorScheme.listCaption)
			}
		}

		when {
			download == null -> Button(onClick = onDownload, enabled = !pending, modifier = buttonModifier) {
				Text(stringResource(if (pending) R.string.torrents_adding else R.string.torrents_download))
			}

			download.isCompleted -> Button(onClick = {}, modifier = buttonModifier) {
				Text(stringResource(R.string.torrents_downloaded))
			}

			else -> Button(onClick = onCancel, modifier = buttonModifier) {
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

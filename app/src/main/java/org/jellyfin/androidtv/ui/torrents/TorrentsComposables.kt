package org.jellyfin.androidtv.ui.torrents

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.LocalTextStyle
import org.jellyfin.androidtv.ui.base.ProvideTextStyle
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.button.Button
import org.jellyfin.androidtv.ui.composable.AsyncImage
import java.util.Locale

private val CardShape = RoundedCornerShape(6.dp)

/** Poster card for the Torrents grid, with a progress bar when the movie is downloading. */
@Composable
fun TorrentMovieCard(
	movie: TorrentMovieDto,
	download: DownloadDto?,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	libraryStatus: LibraryStatus? = null,
) {
	val interactionSource = remember { MutableInteractionSource() }
	val focused by interactionSource.collectIsFocusedAsState()

	Column(
		modifier = modifier
			.scale(if (focused) 1.05f else 1f)
			.clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
	) {
		Box(
			modifier = Modifier
				.fillMaxWidth()
				.aspectRatio(2f / 3f)
				.clip(CardShape)
				.background(JellyfinTheme.colorScheme.surface)
				.border(
					width = 3.dp,
					color = if (focused) Color.White else Color.Transparent,
					shape = CardShape,
				),
		) {
			if (movie.posterUrl != null) {
				AsyncImage(
					url = movie.posterUrl,
					aspectRatio = 2f / 3f,
					scaleType = ImageView.ScaleType.CENTER_CROP,
					modifier = Modifier.fillMaxSize(),
				)
			} else {
				Text(
					text = movie.displayTitle,
					fontSize = 16.sp,
					modifier = Modifier
						.align(Alignment.Center)
						.padding(12.dp),
				)
			}

			if (movie.isTv) {
				TorrentBadge(
					text = stringResource(R.string.torrents_tv_badge),
					modifier = Modifier
						.align(Alignment.TopStart)
						.padding(6.dp),
				)
			}

			movie.bestQuality?.let { best ->
				val badges = listOfNotNull(best.resolution, best.source, best.hdrLabel)
				if (badges.isNotEmpty()) {
					Column(
						horizontalAlignment = Alignment.End,
						verticalArrangement = Arrangement.spacedBy(4.dp),
						modifier = Modifier
							.align(Alignment.TopEnd)
							.padding(6.dp),
					) {
						badges.forEach { TorrentBadge(text = it) }
					}
				}
			}

			if (download != null) {
				Box(
					modifier = Modifier
						.align(Alignment.BottomCenter)
						.fillMaxWidth()
						.background(JellyfinTheme.colorScheme.scrim)
						.padding(6.dp),
				) {
					if (download.isCompleted) {
						Text(stringResource(R.string.torrents_downloaded), fontSize = 12.sp)
					} else {
						Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
							Text(stringResource(R.string.torrents_label_downloading), fontSize = 12.sp)
							TorrentProgressBar(download.progress.toFloat())
						}
					}
				}
			} else if (libraryStatus != null) {
				TorrentBadge(
					text = stringResource(libraryLabel(libraryStatus)),
					modifier = Modifier
						.align(Alignment.BottomStart)
						.padding(6.dp),
				)
			}
		}

		Text(
			text = movie.displayTitle,
			fontSize = 14.sp,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.padding(top = 6.dp),
		)
		if (movie.year > 0) {
			Text(
				text = movie.year.toString(),
				fontSize = 12.sp,
				color = JellyfinTheme.colorScheme.listCaption,
			)
		}
	}
}

fun libraryLabel(status: LibraryStatus) = when (status) {
	LibraryStatus.WATCHED -> R.string.torrents_label_watched
	LibraryStatus.IN_LIBRARY -> R.string.torrents_label_in_library
}

/** A filmography title as a poster card; opening it searches its torrents. */
@Composable
fun CreditCard(
	credit: CreditDto,
	libraryStatus: LibraryStatus?,
	download: DownloadDto?,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val info = credit.info
	Column(modifier = modifier) {
		TorrentMovieCard(
			movie = TorrentMovieDto(
				key = "tmdb-${info.mediaType}-${info.id}",
				type = info.mediaType ?: TorrentMovieDto.TYPE_MOVIE,
				title = info.title,
				year = info.year,
				tmdb = info,
			),
			download = download,
			onClick = onClick,
			libraryStatus = libraryStatus,
		)
		val role = listOfNotNull(
			credit.role?.takeIf { it.isNotBlank() },
			credit.episodes.takeIf { it > 0 && info.mediaType == TorrentMovieDto.TYPE_TV }?.let {
				pluralStringResource(R.plurals.torrents_episodes, it, it)
			},
		).joinToString(" · ")
		if (role.isNotEmpty()) {
			Text(role, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = JellyfinTheme.colorScheme.listCaption)
		}
	}
}

/** Round photo with name and role; opens the person's filmography. */
@Composable
fun PersonCard(person: PersonDto, onClick: () -> Unit, modifier: Modifier = Modifier) {
	val interactionSource = remember { MutableInteractionSource() }
	val focused by interactionSource.collectIsFocusedAsState()
	Column(
		horizontalAlignment = Alignment.CenterHorizontally,
		modifier = modifier
			.width(96.dp)
			.scale(if (focused) 1.08f else 1f)
			.clickable(interactionSource = interactionSource, indication = null, enabled = person.id != 0, onClick = onClick),
	) {
		Box(
			modifier = Modifier
				.size(72.dp)
				.clip(CircleShape)
				.background(JellyfinTheme.colorScheme.surface)
				.border(3.dp, if (focused) Color.White else Color.Transparent, CircleShape),
		) {
			person.profileUrl?.let {
				AsyncImage(url = it, aspectRatio = 1f, scaleType = ImageView.ScaleType.CENTER_CROP, modifier = Modifier.fillMaxSize())
			}
		}
		Text(person.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
		person.character?.takeIf { it.isNotBlank() }?.let {
			Text(
				it,
				fontSize = 11.sp,
				maxLines = 1,
				overflow = TextOverflow.Ellipsis,
				textAlign = TextAlign.Center,
				color = JellyfinTheme.colorScheme.listCaption,
			)
		}
	}
}

@Composable
fun TorrentBadge(text: String, modifier: Modifier = Modifier) {
	Text(
		text = text,
		fontSize = 11.sp,
		color = JellyfinTheme.colorScheme.onBadge,
		modifier = modifier
			.background(JellyfinTheme.colorScheme.badge, RoundedCornerShape(4.dp))
			.padding(horizontal = 5.dp, vertical = 2.dp),
	)
}

@Composable
fun TorrentProgressBar(progress: Float, modifier: Modifier = Modifier) {
	Box(
		modifier = modifier
			.fillMaxWidth()
			.height(6.dp)
			.clip(RoundedCornerShape(3.dp))
			.background(JellyfinTheme.colorScheme.rangeControlBackground),
	) {
		Box(
			modifier = Modifier
				.fillMaxWidth(progress.coerceIn(0f, 1f))
				.height(6.dp)
				.background(JellyfinTheme.colorScheme.rangeControlFill),
		)
	}
}

/** Settings for the qBittorrent Web UI and the optional TMDB key. */
@Composable
fun TorrentSettingsForm(
	initialUrl: String,
	initialUsername: String,
	initialPassword: String,
	initialTmdbKey: String,
	onSave: (url: String, username: String, password: String, tmdbKey: String) -> Unit,
	modifier: Modifier = Modifier,
) {
	var url by rememberSaveable { mutableStateOf(initialUrl) }
	var username by rememberSaveable { mutableStateOf(initialUsername) }
	var password by rememberSaveable { mutableStateOf(initialPassword) }
	var tmdbKey by rememberSaveable { mutableStateOf(initialTmdbKey) }

	Column(
		verticalArrangement = Arrangement.spacedBy(10.dp),
		modifier = modifier.width(560.dp),
	) {
		Text(stringResource(R.string.torrents_server_title), fontSize = 20.sp)
		Text(
			stringResource(R.string.torrents_server_description),
			fontSize = 14.sp,
			color = JellyfinTheme.colorScheme.listCaption,
		)
		TorrentTextInput(
			label = stringResource(R.string.torrents_server_url),
			value = url,
			onValueChange = { url = it },
			placeholder = "http://192.168.1.10:9092",
			keyboardType = KeyboardType.Uri,
		)
		TorrentTextInput(
			label = stringResource(R.string.torrents_qbit_username),
			value = username,
			onValueChange = { username = it },
		)
		TorrentTextInput(
			label = stringResource(R.string.torrents_qbit_password),
			value = password,
			onValueChange = { password = it },
			keyboardType = KeyboardType.Password,
			hidden = true,
		)
		TorrentTextInput(
			label = stringResource(R.string.torrents_tmdb_key),
			value = tmdbKey,
			onValueChange = { tmdbKey = it },
		)
		Button(onClick = { onSave(url, username, password, tmdbKey) }) {
			Text(stringResource(R.string.lbl_save))
		}
	}
}

@Composable
private fun TorrentTextInput(
	label: String,
	value: String,
	onValueChange: (String) -> Unit,
	placeholder: String = "",
	keyboardType: KeyboardType = KeyboardType.Text,
	hidden: Boolean = false,
) {
	val interactionSource = remember { MutableInteractionSource() }
	val focused by interactionSource.collectIsFocusedAsState()
	val borderColor = if (focused) JellyfinTheme.colorScheme.inputFocused else JellyfinTheme.colorScheme.input

	Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
		Text(label, fontSize = 13.sp, color = JellyfinTheme.colorScheme.listCaption)
		ProvideTextStyle(LocalTextStyle.current.copy(color = JellyfinTheme.colorScheme.onInput, fontSize = 16.sp)) {
			BasicTextField(
				value = value,
				onValueChange = onValueChange,
				singleLine = true,
				interactionSource = interactionSource,
				textStyle = LocalTextStyle.current,
				cursorBrush = SolidColor(borderColor),
				visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
				keyboardOptions = KeyboardOptions.Default.copy(
					keyboardType = keyboardType,
					imeAction = ImeAction.Done,
					autoCorrectEnabled = false,
				),
				keyboardActions = KeyboardActions.Default,
				decorationBox = { inner ->
					Box(
						modifier = Modifier
							.fillMaxWidth()
							.border(2.dp, borderColor, RoundedCornerShape(percent = 30))
							.padding(12.dp),
					) {
						if (value.isEmpty() && placeholder.isNotEmpty()) {
							Text(placeholder, fontSize = 16.sp, color = JellyfinTheme.colorScheme.listOverline)
						}
						inner()
					}
				},
			)
		}
	}
}

@Composable
fun TorrentMessage(text: String, modifier: Modifier = Modifier) {
	Row(modifier = modifier.padding(48.dp)) {
		Text(text, fontSize = 16.sp, color = JellyfinTheme.colorScheme.listCaption)
	}
}

fun formatBytes(bytes: Long): String {
	if (bytes <= 0) return "0 B"
	val units = listOf("B", "KB", "MB", "GB", "TB")
	var value = bytes.toDouble()
	var unit = 0
	while (value >= 1024 && unit < units.lastIndex) {
		value /= 1024
		unit++
	}
	return if (unit >= 3) String.format(Locale.US, "%.1f %s", value, units[unit]) else String.format(Locale.US, "%.0f %s", value, units[unit])
}

fun formatEta(seconds: Long): String? {
	// qBittorrent uses 8640000 for "unknown"
	if (seconds <= 0 || seconds >= 8_640_000) return null
	val h = seconds / 3600
	val m = (seconds % 3600) / 60
	return if (h > 0) "${h}h ${m}m" else "${m.coerceAtLeast(1)}m"
}

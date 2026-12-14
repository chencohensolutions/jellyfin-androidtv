package org.jellyfin.androidtv.ui.torrents

import android.widget.ImageView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.ui.base.Badge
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
import org.jellyfin.androidtv.ui.base.list.ListSection
import org.jellyfin.androidtv.ui.base.popover.Popover
import org.jellyfin.androidtv.ui.base.popover.PopoverMenu
import org.jellyfin.androidtv.ui.base.popover.PopoverMenuItem
import org.jellyfin.androidtv.ui.browsing.composable.inforow.InfoRowColors
import org.jellyfin.androidtv.ui.composable.AsyncImage
import org.jellyfin.androidtv.ui.composable.item.ItemCard
import org.jellyfin.androidtv.ui.composable.item.ItemPreview
import org.jellyfin.androidtv.ui.settings.composable.SettingsDialog
import org.jellyfin.design.Tokens
import java.util.Locale

private val PosterHeight = 150.dp
private const val POSTER_ASPECT_RATIO = 2f / 3f
private val PersonHeight = 110.dp
private const val PERSON_ASPECT_RATIO = 7f / 9f

/** The zoom Leanback rows use for their focused card. */
private const val FOCUS_SCALE = 1.14f

/** Space a row keeps around its cards so the focused one can grow without being clipped. */
private val CardRowVerticalPadding = 14.dp

/** Dark chip colors that stay readable on top of artwork. */
private val PosterBadgeColors = Tokens.Color.colorBluegrey900.copy(alpha = 0.8f) to Color.White

/**
 * Makes a card focusable the way cards in the library rows are: the focused card grows and is drawn above its neighbours.
 */
@Composable
private fun FocusableCard(
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	enabled: Boolean = true,
	onFocus: () -> Unit = {},
	content: @Composable (focused: Boolean) -> Unit,
) {
	val interactionSource = remember { MutableInteractionSource() }
	val focused by interactionSource.collectIsFocusedAsState()
	val scale by animateFloatAsState(if (focused) FOCUS_SCALE else 1f, label = "CardFocusScale")
	val currentOnFocus by rememberUpdatedState(onFocus)
	LaunchedEffect(focused) { if (focused) currentOnFocus() }

	Box(
		modifier = modifier
			.zIndex(if (focused) 1f else 0f)
			.graphicsLayer {
				scaleX = scale
				scaleY = scale
			}
			.clickable(interactionSource = interactionSource, indication = null, enabled = enabled, onClick = onClick),
	) {
		content(focused)
	}
}

/** One line of card text; it scrolls while the card is focused, like the library cards. */
@Composable
private fun CardText(text: String, focused: Boolean) {
	Text(
		text = text,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		textAlign = TextAlign.Center,
		modifier = if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 0) else Modifier,
	)
}

/** Poster card in the style of the library cards, with quality, library and download state on the poster. */
@Composable
fun TorrentMovieCard(
	movie: TorrentMovieDto,
	download: DownloadDto?,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	libraryStatus: LibraryStatus? = null,
	subtitle: String? = movie.year.takeIf { it > 0 }?.toString(),
	onFocus: () -> Unit = {},
) {
	FocusableCard(onClick = onClick, modifier = modifier, onFocus = onFocus) { focused ->
		ItemPreview(
			card = {
				ItemCard(
					image = {
						if (movie.posterUrl != null) {
							AsyncImage(
								url = movie.posterUrl,
								aspectRatio = POSTER_ASPECT_RATIO,
								scaleType = ImageView.ScaleType.CENTER_CROP,
								modifier = Modifier.fillMaxSize(),
							)
						} else {
							Image(
								painter = painterResource(if (movie.isTv) R.drawable.ic_tv else R.drawable.ic_clapperboard),
								contentDescription = null,
								modifier = Modifier
									.fillMaxSize(0.4f)
									.align(Alignment.Center),
							)
						}
					},
					overlay = { TorrentCardOverlay(movie, download, libraryStatus) },
					modifier = Modifier.size(PosterHeight * POSTER_ASPECT_RATIO, PosterHeight),
				)
			},
			title = { CardText(movie.displayTitle, focused) },
			subtitle = subtitle?.takeIf { it.isNotBlank() }?.let { text -> { CardText(text, focused) } },
		)
	}
}

@Composable
private fun TorrentCardOverlay(
	movie: TorrentMovieDto,
	download: DownloadDto?,
	libraryStatus: LibraryStatus?,
) = Box(
	modifier = Modifier
		.fillMaxSize()
		.padding(Tokens.Space.spaceXs),
) {
	val badges = listOfNotNull(
		stringResource(R.string.torrents_tv_badge).takeIf { movie.isTv },
		movie.bestQuality?.resolution,
		movie.bestQuality?.source,
		movie.bestQuality?.hdrLabel,
	).filter { it.isNotBlank() }
	Column(
		verticalArrangement = Arrangement.spacedBy(Tokens.Space.space2xs),
		modifier = Modifier.align(Alignment.TopStart),
	) {
		badges.forEach { TorrentBadge(text = it, colors = PosterBadgeColors) }
	}

	// The same mark the library uses for watched items.
	if (libraryStatus == LibraryStatus.WATCHED) {
		Badge(
			modifier = Modifier
				.align(Alignment.TopEnd)
				.size(24.dp),
		) {
			Icon(
				imageVector = ImageVector.vectorResource(R.drawable.ic_watch),
				contentDescription = stringResource(R.string.torrents_label_watched),
				modifier = Modifier.size(12.dp),
			)
		}
	}

	Column(
		verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs),
		modifier = Modifier.align(Alignment.BottomCenter),
	) {
		when {
			download != null && !download.isCompleted -> {
				val percent = String.format(Locale.US, " %.0f%%", download.progress * 100)
				CardFooter(stringResource(R.string.torrents_label_downloading) + percent)
				Seekbar(
					progress = download.progress.toFloat().coerceIn(0f, 1f),
					enabled = false,
					modifier = Modifier
						.fillMaxWidth()
						.height(4.dp),
				)
			}

			download != null -> CardFooter(stringResource(R.string.torrents_downloaded))
			libraryStatus == LibraryStatus.IN_LIBRARY -> CardFooter(stringResource(R.string.torrents_label_in_library))
		}
	}
}

/** Text strip at the bottom of a poster, like the name strip on library cards. */
@Composable
private fun CardFooter(text: String) {
	Text(
		text = text,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		textAlign = TextAlign.Center,
		fontSize = 10.sp,
		color = Color.White,
		modifier = Modifier
			.fillMaxWidth()
			.background(Tokens.Color.colorBluegrey900.copy(alpha = 0.8f), JellyfinTheme.shapes.extraSmall)
			.padding(Tokens.Space.spaceXs),
	)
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
	val subtitle = listOfNotNull(
		info.year.takeIf { it > 0 }?.toString(),
		credit.role?.takeIf { it.isNotBlank() },
		credit.episodes.takeIf { it > 0 && info.mediaType == TorrentMovieDto.TYPE_TV }?.let {
			pluralStringResource(R.plurals.torrents_episodes, it, it)
		},
	).joinToString(" · ")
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
		modifier = modifier,
		libraryStatus = libraryStatus,
		subtitle = subtitle,
	)
}

/** Photo card with name and role, like the cast cards on library items; opens the person's filmography. */
@Composable
fun PersonCard(person: PersonDto, onClick: () -> Unit, modifier: Modifier = Modifier) {
	FocusableCard(onClick = onClick, modifier = modifier, enabled = person.id != 0) { focused ->
		ItemPreview(
			card = {
				ItemCard(
					image = {
						if (person.profileUrl != null) {
							AsyncImage(
								url = person.profileUrl,
								aspectRatio = PERSON_ASPECT_RATIO,
								scaleType = ImageView.ScaleType.CENTER_CROP,
								modifier = Modifier.fillMaxSize(),
							)
						} else {
							Image(
								painter = painterResource(R.drawable.ic_user),
								contentDescription = null,
								modifier = Modifier
									.fillMaxSize(0.4f)
									.align(Alignment.Center),
							)
						}
					},
					modifier = Modifier.size(PersonHeight * PERSON_ASPECT_RATIO, PersonHeight),
				)
			},
			title = { CardText(person.name, focused) },
			subtitle = person.character?.takeIf { it.isNotBlank() }?.let { text -> { CardText(text, focused) } },
		)
	}
}

/**
 * Scrolls only as far as needed to show the focused element with [margin] around it. On TV, Compose otherwise pins the
 * focused element 30% from the top, so the page moves on every press, even between elements that are already in view.
 */
@OptIn(ExperimentalFoundationApi::class)
private class KeepInViewSpec(private val margin: Float) : BringIntoViewSpec {
	override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
		// An element taller than the page lines up with its top.
		if (size >= containerSize) return offset
		val space = margin.coerceAtMost((containerSize - size) / 2)
		val before = offset - space
		val after = offset + size - (containerSize - space)
		return when {
			before < 0 -> before
			after > 0 -> after
			else -> 0f
		}
	}
}

/** Makes the lists in [content] scroll only when the focused element would otherwise leave the screen. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TorrentSteadyScroll(content: @Composable () -> Unit) {
	val margin = with(LocalDensity.current) { 72.dp.toPx() }
	val spec = remember(margin) { KeepInViewSpec(margin) }
	CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

private val FactsColumnWidth = 122.dp
private val HeaderImageHeight = 180.dp

/**
 * Top of a title or person page, arranged like the library's item page: title, info row and text in the middle,
 * short facts in a column on the left and the artwork on the right.
 */
@Composable
fun TorrentDetailsHeader(
	title: String,
	imageUrl: String?,
	facts: List<Pair<String, String>>,
	modifier: Modifier = Modifier,
	subtitle: String? = null,
	infoRow: (@Composable RowScope.() -> Unit)? = null,
	body: @Composable ColumnScope.() -> Unit,
) {
	// The header takes focus so moving up always brings the top of the page back, like the summary on library item pages.
	val interactionSource = remember { MutableInteractionSource() }
	val focused by interactionSource.collectIsFocusedAsState()

	Row(
		horizontalArrangement = Arrangement.spacedBy(20.dp),
		modifier = modifier
			.fillMaxWidth()
			.focusable(interactionSource = interactionSource)
			.padding(start = 48.dp, end = 48.dp, top = 27.dp, bottom = 12.dp),
	) {
		Column(modifier = Modifier.weight(1f)) {
			Column(
				verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs),
				modifier = Modifier.padding(start = FactsColumnWidth + 20.dp, bottom = 12.dp),
			) {
				Text(
					text = title,
					fontSize = 30.sp,
					fontWeight = FontWeight.Light,
					maxLines = 2,
					overflow = TextOverflow.Ellipsis,
				)
				if (infoRow != null) {
					Row(
						horizontalArrangement = Arrangement.spacedBy(8.dp),
						verticalAlignment = Alignment.CenterVertically,
						modifier = Modifier.height(20.dp),
						content = infoRow,
					)
				}
				subtitle?.takeIf { it.isNotBlank() }?.let {
					Text(it, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}

			Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
				Column(
					horizontalAlignment = Alignment.End,
					verticalArrangement = Arrangement.spacedBy(12.dp),
					modifier = Modifier.width(FactsColumnWidth),
				) {
					facts.forEach { (label, value) ->
						Column(horizontalAlignment = Alignment.End) {
							Text(label.uppercase(), fontSize = 12.sp, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text(
								text = value,
								fontSize = 12.sp,
								textAlign = TextAlign.End,
								maxLines = 2,
								overflow = TextOverflow.Ellipsis,
								modifier = Modifier.alpha(0.6f),
							)
						}
					}
				}
				Column(
					verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceSm),
					modifier = Modifier
						.weight(1f)
						.background(
							color = if (focused) JellyfinTheme.colorScheme.listButtonFocused.copy(alpha = 0.7f) else Color.Transparent,
							shape = JellyfinTheme.shapes.small,
						)
						.padding(Tokens.Space.spaceSm),
					content = body,
				)
			}
		}

		ItemCard(
			image = {
				if (imageUrl != null) {
					AsyncImage(
						url = imageUrl,
						aspectRatio = POSTER_ASPECT_RATIO,
						scaleType = ImageView.ScaleType.CENTER_CROP,
						modifier = Modifier.fillMaxSize(),
					)
				}
			},
			modifier = Modifier.size(HeaderImageHeight * POSTER_ASPECT_RATIO, HeaderImageHeight),
		)
	}
}

/** A row of cards under a header, laid out like the rows on the home screen. */
@Composable
fun TorrentCardRow(
	title: String,
	modifier: Modifier = Modifier,
	content: LazyListScope.() -> Unit,
) {
	Column(modifier = modifier) {
		TorrentRowHeader(title, modifier = Modifier.padding(horizontal = 48.dp))
		LazyRow(
			horizontalArrangement = Arrangement.spacedBy(12.dp),
			contentPadding = PaddingValues(horizontal = 48.dp, vertical = CardRowVerticalPadding),
			modifier = Modifier
				.fillMaxWidth()
				.focusRestorer()
				.focusGroup(),
			content = content,
		)
	}
}

@Composable
fun TorrentRowHeader(text: String, modifier: Modifier = Modifier) {
	Text(
		text = text,
		fontSize = 18.sp,
		maxLines = 1,
		overflow = TextOverflow.Ellipsis,
		color = JellyfinTheme.colorScheme.onBackground,
		modifier = modifier,
	)
}

/** Small tag in the style of the chips in the library's info row (4K, HDR, ...). */
@Composable
fun TorrentBadge(
	text: String,
	modifier: Modifier = Modifier,
	colors: Pair<Color, Color> = InfoRowColors.Default,
) {
	val (backgroundColor, foregroundColor) = colors
	Text(
		text = text,
		fontSize = 10.sp,
		fontWeight = FontWeight.W600,
		color = foregroundColor,
		maxLines = 1,
		modifier = modifier
			.background(backgroundColor, RoundedCornerShape(3.dp))
			.padding(horizontal = 5.dp, vertical = 1.dp),
	)
}

/**
 * What can be done with a version or a download, as a menu next to it: start it (through the incomplete folder, or
 * streaming straight into the library), stop or resume it, or delete it with or without its files.
 */
@Composable
fun TorrentActionsMenu(
	expanded: Boolean,
	onDismissRequest: () -> Unit,
	download: DownloadDto?,
	onStopped: (stopped: Boolean) -> Unit,
	onDelete: (deleteFiles: Boolean) -> Unit,
	alignment: Alignment = Alignment.BottomEnd,
	onDownload: ((streaming: Boolean) -> Unit)? = null,
	onOpen: (() -> Unit)? = null,
) {
	Popover(
		expanded = expanded,
		onDismissRequest = onDismissRequest,
		alignment = alignment,
	) {
		PopoverMenu {
			@Composable
			fun item(label: Int, action: () -> Unit) = PopoverMenuItem(
				onClick = {
					onDismissRequest()
					action()
				},
			) {
				Text(stringResource(label))
			}

			if (onOpen != null) item(R.string.torrents_open) { onOpen() }
			if (download == null && onDownload != null) {
				item(R.string.torrents_download) { onDownload(false) }
				item(R.string.torrents_download_streaming) { onDownload(true) }
			}
			if (download != null) {
				if (download.isPaused) item(R.string.torrents_resume) { onStopped(false) }
				else if (download.isActive) item(R.string.torrents_stop) { onStopped(true) }
				item(R.string.torrents_delete_keep_files) { onDelete(false) }
				item(R.string.torrents_delete_with_files) { onDelete(true) }
			}
		}
	}
}

/** One line on where a download stands: progress, speed and time left, or its final state. */
@Composable
fun torrentDownloadStatus(download: DownloadDto): String {
	val percent = String.format(Locale.US, "%.0f%%", download.progress * 100)
	return when (download.state) {
		DownloadDto.STATE_COMPLETED -> stringResource(R.string.torrents_downloaded)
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

/** Buttons that are transparent until focused or active, like the buttons in the main toolbar. */
@Composable
fun TorrentToggleButtons(content: @Composable () -> Unit) {
	JellyfinTheme(
		colorScheme = JellyfinTheme.colorScheme.copy(button = Color.Transparent),
		content = content,
	)
}

/**
 * A filter button. The selected one keeps a check mark and its own color, so it stays recognisable while it has focus too.
 * [count] is how many results choosing it would leave.
 */
@Composable
fun TorrentToggleButton(
	text: String,
	selected: Boolean,
	onClick: () -> Unit,
	modifier: Modifier = Modifier,
	count: Int? = null,
) {
	Button(
		onClick = onClick,
		modifier = modifier.alpha(if (count == 0 && !selected) EMPTY_FILTER_ALPHA else 1f),
		colors = if (selected) {
			ButtonDefaults.colors(
				containerColor = JellyfinTheme.colorScheme.badge,
				contentColor = Color.White,
			)
		} else {
			ButtonDefaults.colors()
		},
	) {
		if (selected) {
			Icon(
				imageVector = ImageVector.vectorResource(R.drawable.ic_check),
				contentDescription = null,
				modifier = Modifier.size(14.dp),
			)
			Spacer(Modifier.width(6.dp))
		}
		Text(text)
		if (count != null) {
			Spacer(Modifier.width(6.dp))
			Text(count.toString(), fontSize = 11.sp, modifier = Modifier.alpha(COUNT_ALPHA))
		}
	}
}

private const val EMPTY_FILTER_ALPHA = 0.45f
private const val COUNT_ALPHA = 0.7f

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

/** Settings for the qBittorrent Web UI and the optional TMDB key, shown in the same side panel as the app settings. */
@Composable
fun TorrentSettingsDialog(
	visible: Boolean,
	initialUrl: String,
	initialUsername: String,
	initialPassword: String,
	initialTmdbKey: String,
	initialIncompletePath: String,
	defaultIncompletePath: String,
	onSave: (url: String, username: String, password: String, tmdbKey: String, incompletePath: String) -> Unit,
	onDismissRequest: () -> Unit,
) {
	SettingsDialog(visible = visible, onDismissRequest = onDismissRequest) {
		var url by rememberSaveable { mutableStateOf(initialUrl) }
		var username by rememberSaveable { mutableStateOf(initialUsername) }
		var password by rememberSaveable { mutableStateOf(initialPassword) }
		var tmdbKey by rememberSaveable { mutableStateOf(initialTmdbKey) }
		var incompletePath by rememberSaveable { mutableStateOf(initialIncompletePath) }

		Column(
			verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs),
			modifier = Modifier
				.padding(Tokens.Space.spaceSm)
				.verticalScroll(rememberScrollState()),
		) {
			ListSection(
				overlineContent = { Text(stringResource(R.string.lbl_torrents).uppercase()) },
				headingContent = { Text(stringResource(R.string.torrents_server_title)) },
				captionContent = { Text(stringResource(R.string.torrents_server_description)) },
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
			TorrentTextInput(
				label = stringResource(R.string.torrents_incomplete_folder),
				value = incompletePath,
				onValueChange = { incompletePath = it },
				placeholder = defaultIncompletePath,
			)
			ListButton(
				onClick = { onSave(url, username, password, tmdbKey, incompletePath) },
				leadingContent = { Icon(ImageVector.vectorResource(R.drawable.ic_check), contentDescription = null) },
				headingContent = { Text(stringResource(R.string.lbl_save)) },
			)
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
	val textColor = if (focused) JellyfinTheme.colorScheme.onInputFocused else JellyfinTheme.colorScheme.onInput

	Column(
		verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceXs),
		modifier = Modifier.padding(horizontal = 12.dp, vertical = Tokens.Space.spaceXs),
	) {
		Text(label, style = JellyfinTheme.typography.listCaption.copy(color = JellyfinTheme.colorScheme.listCaption))
		ProvideTextStyle(LocalTextStyle.current.copy(color = textColor, fontSize = 14.sp)) {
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
							.padding(horizontal = 12.dp, vertical = 10.dp),
					) {
						if (value.isEmpty() && placeholder.isNotEmpty()) {
							Text(placeholder, fontSize = 14.sp, color = JellyfinTheme.colorScheme.listOverline)
						}
						inner()
					}
				},
			)
		}
	}
}

/** Centered notice for empty, loading and error states. */
@Composable
fun TorrentMessage(
	text: String,
	modifier: Modifier = Modifier,
	loading: Boolean = false,
	action: (@Composable () -> Unit)? = null,
) {
	Column(
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.spacedBy(Tokens.Space.spaceMd, Alignment.CenterVertically),
		modifier = modifier
			.fillMaxSize()
			.padding(horizontal = 48.dp, vertical = 27.dp),
	) {
		if (loading) CircularProgressIndicator(modifier = Modifier.size(32.dp))
		Text(
			text = text,
			fontSize = 16.sp,
			textAlign = TextAlign.Center,
			color = JellyfinTheme.colorScheme.listCaption,
			modifier = Modifier.widthIn(max = 480.dp),
		)
		action?.invoke()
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

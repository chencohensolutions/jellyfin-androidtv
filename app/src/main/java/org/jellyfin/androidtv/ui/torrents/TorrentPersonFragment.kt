package org.jellyfin.androidtv.ui.torrents

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import androidx.fragment.compose.content
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.data.service.BackgroundService
import org.jellyfin.androidtv.ui.base.CircularProgressIndicator
import org.jellyfin.androidtv.ui.base.JellyfinTheme
import org.jellyfin.androidtv.ui.base.LocalTextStyle
import org.jellyfin.androidtv.ui.base.ProvideTextStyle
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.compose.koinInject

/**
 * A person's filmography from TMDB: acting, directing (movies and TV episodes), writing and their
 * top producing credits. Opening a title goes to its item page, which searches its torrents.
 */
class TorrentPersonFragment : Fragment() {
	companion object {
		const val EXTRA_PERSON_ID = "person_id"
	}

	private val viewModel by viewModel<TorrentsViewModel>()
	private val navigationRepository by inject<NavigationRepository>()

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		viewModel.showPerson(requireArguments().getInt(EXTRA_PERSON_ID))
	}

	override fun onCreateView(
		inflater: LayoutInflater,
		container: ViewGroup?,
		savedInstanceState: Bundle?,
	) = content {
		val state by viewModel.state.collectAsState()
		val downloads by viewModel.downloads.collectAsState()
		val library by viewModel.library.collectAsState()
		val backgroundService = koinInject<BackgroundService>()
		LaunchedEffect(Unit) { viewModel.refreshLibrary() }
		val person = state.person

		// Filmographies have no artwork of their own; fall back to the app's default background.
		LaunchedEffect(Unit) { backgroundService.clearBackgrounds() }

		ProvideTextStyle(LocalTextStyle.current.copy(color = JellyfinTheme.colorScheme.onBackground)) {
			when {
				person != null -> PersonDetails(
					person = person,
					creditStatus = { credit -> library["${credit.info.mediaType}-${credit.info.id}"] },
					creditDownload = { credit ->
						downloads.firstOrNull {
							it.tmdbId == credit.info.id && (it.type ?: TorrentMovieDto.TYPE_MOVIE) == credit.info.mediaType
						}
					},
					onCredit = { credit -> navigationRepository.navigate(Destinations.torrentMovie(viewModel.openCredit(credit.info))) },
				)

				state.personLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
					CircularProgressIndicator()
				}

				else -> TorrentMessage(stringResource(R.string.torrents_person_not_found))
			}
		}
	}
}

private enum class Department { ACTING, DIRECTING, WRITING, PRODUCTION }

@Composable
private fun PersonDetails(
	person: PersonDetailsDto,
	creditStatus: (CreditDto) -> LibraryStatus?,
	creditDownload: (CreditDto) -> DownloadDto?,
	onCredit: (CreditDto) -> Unit,
) {
	val firstFocus = remember { FocusRequester() }
	val sections = Department.entries
		.map { it to it.credits(person) }
		.filter { it.second.isNotEmpty() }
		// The department they're known for comes first.
		.sortedByDescending { (department, _) -> department.tmdbName.equals(person.knownFor, ignoreCase = true) }

	LaunchedEffect(person.id) { runCatching { firstFocus.requestFocus() } }

	val facts = listOfNotNull(
		person.knownFor?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.torrents_known_for) to it },
		person.birthday?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.torrents_born) to it },
		person.placeOfBirth?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.torrents_birthplace) to it },
	)

	val listState = rememberLazyListState()
	val scope = rememberCoroutineScope()

	LazyColumn(
		state = listState,
		contentPadding = PaddingValues(bottom = 27.dp),
		modifier = Modifier
			.fillMaxSize()
			.focusRequester(firstFocus)
			.focusRestorer()
			.focusGroup(),
	) {
		item(key = "header") {
			TorrentDetailsHeader(
				title = person.name,
				imageUrl = person.profileUrl,
				facts = facts,
			) {
				person.biography?.takeIf { it.isNotBlank() }?.let {
					Text(it, fontSize = 16.sp, fontWeight = FontWeight.Light, maxLines = 6, overflow = TextOverflow.Ellipsis)
				}
			}
		}

		sections.forEachIndexed { index, (department, credits) ->
			item(key = department.name) {
				TorrentCardRow(
					title = "${stringResource(department.label)} (${credits.size})",
					// The first row brings the header back into view.
					modifier = if (index == 0) Modifier.scrollToStartOnFocus(listState, scope) else Modifier,
				) {
					items(credits, key = { it.info.mediaType + it.info.id }) { credit ->
						CreditCard(
							credit = credit,
							libraryStatus = creditStatus(credit),
							download = creditDownload(credit),
							onClick = { onCredit(credit) },
						)
					}
				}
			}
		}
	}
}

private val Department.tmdbName
	get() = when (this) {
		Department.ACTING -> "Acting"
		Department.DIRECTING -> "Directing"
		Department.WRITING -> "Writing"
		Department.PRODUCTION -> "Production"
	}

private val Department.label
	get() = when (this) {
		Department.ACTING -> R.string.torrents_acting
		Department.DIRECTING -> R.string.torrents_directing
		Department.WRITING -> R.string.torrents_writing
		Department.PRODUCTION -> R.string.torrents_producing
	}

private fun Department.credits(person: PersonDetailsDto) = when (this) {
	Department.ACTING -> person.acting
	Department.DIRECTING -> person.directing
	Department.WRITING -> person.writing
	Department.PRODUCTION -> person.producing
}

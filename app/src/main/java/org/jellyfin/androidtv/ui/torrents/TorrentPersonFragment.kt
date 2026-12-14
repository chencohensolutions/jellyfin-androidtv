package org.jellyfin.androidtv.ui.torrents

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import org.jellyfin.androidtv.ui.base.LocalTextStyle
import org.jellyfin.androidtv.ui.base.ProvideTextStyle
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.composable.AsyncImage
import org.jellyfin.androidtv.ui.navigation.Destinations
import org.jellyfin.androidtv.ui.navigation.NavigationRepository
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbar
import org.jellyfin.androidtv.ui.shared.toolbar.MainToolbarActiveButton
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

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
		LaunchedEffect(Unit) { viewModel.refreshLibrary() }
		val person = state.person

		ProvideTextStyle(LocalTextStyle.current.copy(color = JellyfinTheme.colorScheme.onBackground)) {
			Column(modifier = Modifier.fillMaxSize()) {
				MainToolbar(MainToolbarActiveButton.Torrents)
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

	Row(
		horizontalArrangement = Arrangement.spacedBy(32.dp),
		modifier = Modifier
			.fillMaxSize()
			.padding(horizontal = 48.dp, vertical = 12.dp),
	) {
		Column(
			verticalArrangement = Arrangement.spacedBy(12.dp),
			modifier = Modifier.width(200.dp),
		) {
			Box(
				modifier = Modifier
					.fillMaxWidth()
					.clip(RoundedCornerShape(6.dp))
					.background(JellyfinTheme.colorScheme.surface),
			) {
				person.profileUrl?.let { AsyncImage(url = it, aspectRatio = 2f / 3f, modifier = Modifier.fillMaxWidth()) }
			}
			person.knownFor?.takeIf { it.isNotBlank() }?.let { PersonFact(stringResource(R.string.torrents_known_for), it) }
			person.birthday?.takeIf { it.isNotBlank() }?.let { PersonFact(stringResource(R.string.torrents_born), it) }
			person.placeOfBirth?.takeIf { it.isNotBlank() }?.let { PersonFact(stringResource(R.string.torrents_birthplace), it) }
		}

		LazyColumn(
			verticalArrangement = Arrangement.spacedBy(16.dp),
			contentPadding = PaddingValues(bottom = 32.dp),
			modifier = Modifier
				.weight(1f)
				.focusRestorer()
				.focusGroup(),
		) {
			item(key = "header") {
				Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(person.name, fontSize = 28.sp)
					person.biography?.takeIf { it.isNotBlank() }?.let {
						Text(it, fontSize = 14.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
					}
				}
			}

			sections.forEachIndexed { index, (department, credits) ->
				item(key = department.name) {
					Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
						Text("${stringResource(department.label)} (${credits.size})", fontSize = 18.sp)
						LazyRow(
							horizontalArrangement = Arrangement.spacedBy(16.dp),
							modifier = Modifier
								.then(if (index == 0) Modifier.focusRequester(firstFocus) else Modifier)
								.focusRestorer()
								.focusGroup(),
						) {
							items(credits, key = { it.info.mediaType + it.info.id }) { credit ->
								CreditCard(
									credit = credit,
									libraryStatus = creditStatus(credit),
									download = creditDownload(credit),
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

@Composable
private fun PersonFact(label: String, value: String) {
	Column {
		Text(label, fontSize = 12.sp, color = JellyfinTheme.colorScheme.listOverline)
		Text(value, fontSize = 14.sp)
	}
}

package org.jellyfin.androidtv.ui.torrents

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.libraryStructureApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import timber.log.Timber
import java.security.MessageDigest
import java.util.Locale
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Everything the Torrents screens need, done on the TV:
 * searching through qBittorrent's search plugins, grouping results into one item per
 * movie or show, TMDB details, adding downloads into Jellyfin's library folders, and
 * asking Jellyfin to scan so titles show up while they download.
 */
class TorrentRepository(
	private val qbit: QbitClient,
	private val tmdb: TmdbClient,
	private val api: ApiClient,
) {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

	/** Every item seen in searches this session, by key, so the item page can find it. */
	private val _items = MutableStateFlow<Map<String, TorrentMovieDto>>(emptyMap())
	val items: StateFlow<Map<String, TorrentMovieDto>> = _items.asStateFlow()

	/** Keys of the last search's items, in display order. */
	private val _lastSearch = MutableStateFlow<Pair<String, List<String>>?>(null)
	val lastSearch: StateFlow<Pair<String, List<String>>?> = _lastSearch.asStateFlow()

	val isConfigured get() = qbit.isConfigured

	// Search

	/**
	 * Runs a qBittorrent search and groups the results. [onUpdate] gets the grouped items
	 * every time new results arrive, so the screen fills in while plugins are still searching.
	 */
	suspend fun search(
		query: String,
		quality: TorrentQuality,
		remember: Boolean = true,
		onUpdate: (List<TorrentMovieDto>) -> Unit,
	): List<TorrentMovieDto> = coroutineScope {
		val torrents = linkedMapOf<String, TorrentDto>()
		val lock = Mutex()
		// One qBittorrent search per pattern (e.g. "dune 1080p" and "dune 2160p"), run together and merged.
		quality.patterns(query).map { pattern ->
			async {
				runSearch(pattern) { batch ->
					lock.withLock {
						addResults(batch.filter { quality.accepts(ReleaseParser.parse(it.fileName)) }, torrents)
						val items = groupAndStore(torrents.values.toList())
						if (remember) _lastSearch.value = query to items.map { it.key }
						onUpdate(items)
					}
				}
			}
		}.awaitAll()
		lock.withLock {
			val items = groupAndStore(torrents.values.toList())
			if (remember) _lastSearch.value = query to items.map { it.key }
			items
		}
	}

	// Home screen rows (TMDB trending lists)

	private var discoverCache: Pair<Long, List<DiscoverRow>>? = null

	/** Trending and newly released titles from TMDB, without torrents yet. Cached for a few hours. */
	suspend fun discoverRows(): List<DiscoverRow> = coroutineScope {
		discoverCache?.takeIf { System.currentTimeMillis() - it.first < DISCOVER_CACHE.inWholeMilliseconds }?.let { return@coroutineScope it.second }
		val thisYear = java.time.LocalDate.now().year
		val rowYears = mapOf(DiscoverRowType.POPULAR_THIS_YEAR to thisYear, DiscoverRowType.POPULAR_LAST_YEAR to thisYear - 1)
		val lists = listOf(
			DiscoverRowType.NEW_DIGITAL to async { runCatching { tmdb.newDigitalMovies() } },
			DiscoverRowType.POPULAR_THIS_YEAR to async { runCatching { tmdb.popularMovies(thisYear) } },
			DiscoverRowType.POPULAR_LAST_YEAR to async { runCatching { tmdb.popularMovies(thisYear - 1) } },
			DiscoverRowType.NEW_SHOWS to async { runCatching { tmdb.newShows() } },
			DiscoverRowType.TRENDING_MOVIES to async { runCatching { tmdb.trending(TorrentMovieDto.TYPE_MOVIE) } },
			DiscoverRowType.TRENDING_SHOWS to async { runCatching { tmdb.trending(TorrentMovieDto.TYPE_TV) } },
		).map { (type, job) -> type to job.await() }
		lists.firstNotNullOfOrNull { it.second.exceptionOrNull() }?.let { Timber.w(it, "TMDB discover list failed") }

		val rows = lists.map { (type, result) ->
			val items = result.getOrDefault(emptyList()).map { info ->
				val mediaType = info.mediaType ?: TorrentMovieDto.TYPE_MOVIE
				val key = "tmdb-$mediaType-${info.id}"
				matchesByKey[key] = info
				_items.value[key] ?: TorrentMovieDto(key = key, type = mediaType, title = info.title, year = info.year, tmdb = info)
			}
			DiscoverRow(type, items, rowYears[type] ?: 0)
		}.filter { it.items.isNotEmpty() }
		_items.update { current -> current + rows.flatMap { it.items }.filter { it.key !in current }.associateBy { it.key } }
		if (rows.size == lists.size) discoverCache = System.currentTimeMillis() to rows
		rows
	}

	/** Searches torrents for one known title (e.g. from a trending row) and returns it with its torrents. */
	suspend fun searchForItem(key: String, quality: TorrentQuality, onUpdate: (TorrentMovieDto) -> Unit): TorrentMovieDto? {
		val item = _items.value[key] ?: return null
		val title = item.displayTitle.replace(SEARCH_UNSAFE, " ").trim()
		val query = if (!item.isTv && item.year > 0) "$title ${item.year}" else title
		search(query, quality, remember = false) { _items.value[key]?.let(onUpdate) }
		// Mark as searched, so the page shows "nothing found" instead of searching forever.
		_items.update { current ->
			val found = current[key] ?: return@update current
			if (found.torrents == null) current + (key to found.copy(torrents = emptyList())) else current
		}
		return _items.value[key]
	}

	/** Runs one qBittorrent search job and hands each new batch of results to [onBatch]. */
	private suspend fun runSearch(pattern: String, onBatch: suspend (List<QbitSearchResult>) -> Unit) {
		val id = qbit.startSearch(pattern)
		var offset = 0
		try {
			val deadline = System.currentTimeMillis() + SEARCH_TIMEOUT.inWholeMilliseconds
			while (true) {
				val running = qbit.isSearchRunning(id)
				val batch = qbit.searchResults(id, offset)
				offset += batch.size
				if (batch.isNotEmpty()) onBatch(batch)
				if (!running || System.currentTimeMillis() > deadline) break
				delay(SEARCH_POLL)
			}
		} finally {
			withContext(NonCancellable) { qbit.stopAndDeleteSearch(id) }
		}
	}

	private suspend fun addResults(batch: List<QbitSearchResult>, into: MutableMap<String, TorrentDto>) {
		val parsed = batch.filter { it.fileUrl.isNotBlank() }.map { it to ReleaseParser.parse(it.fileName) }
		// Look up each distinct title once, a few at a time.
		val semaphore = Semaphore(TMDB_PARALLELISM)
		val keys = parsed.map { (_, info) -> Triple(info.type ?: TorrentMovieDto.TYPE_MOVIE, info.title, info.year) }.distinct()
		val matches = coroutineScope {
			keys.map { key -> async { key to semaphore.withPermit { tmdb.find(key.first, key.second, key.third) } } }.awaitAll()
		}.toMap()
		for ((result, info) in parsed) {
			val type = info.type ?: TorrentMovieDto.TYPE_MOVIE
			val match = matches[Triple(type, info.title, info.year)]
			val id = torrentId(result.fileUrl)
			into[id] = TorrentDto(
				id = id,
				name = result.fileName,
				link = result.fileUrl,
				size = result.fileSize,
				seeds = result.nbSeeders,
				leechers = result.nbLeechers,
				engine = result.engineName?.takeIf { it.isNotBlank() } ?: result.siteUrl.removePrefix("https://").removePrefix("http://"),
				searchPlugin = result.engineName?.takeIf { it.isNotBlank() },
				parsed = info.copy(type = type),
				episode = ReleaseParser.episodeLabel(info),
				movieKey = itemKey(type, info, match),
			).also { torrent -> if (match != null) matchesByKey[torrent.movieKey] = match }
		}
	}

	/** TMDB match per item key (only matched items have one). */
	private val matchesByKey = java.util.concurrent.ConcurrentHashMap<String, TmdbInfo>()

	/**
	 * Groups torrents into items and stores them. Torrents found earlier for the same item (e.g. by the
	 * search that listed it, then the search when it was opened) are kept, so versions add up.
	 */
	private fun groupAndStore(torrents: List<TorrentDto>): List<TorrentMovieDto> {
		val items = torrents.groupBy { it.movieKey }.map { (key, list) ->
			val first = list.first()
			val existing = _items.value[key]
			val match = matchesByKey[key] ?: existing?.tmdb
			val merged = (existing?.torrentList.orEmpty().associateBy { it.id } + list.associateBy { it.id }).values
			TorrentMovieDto(
				key = key,
				type = first.parsed.type ?: TorrentMovieDto.TYPE_MOVIE,
				title = match?.title ?: first.parsed.title,
				year = match?.year ?: first.parsed.year,
				tmdb = match,
				details = existing?.details,
				torrents = merged.sortedWith(
					compareBy<TorrentDto> { it.episode.orEmpty() }
						.thenByDescending { it.parsed.qualityScore }
						.thenByDescending { it.seeds },
				),
				maxSeeds = merged.maxOf { it.seeds },
			)
		}.sortedByDescending { it.maxSeeds }
		_items.update { current -> current + items.associateBy { it.key } }
		// Only titles TMDB identified are shown; the rest are usually fakes or badly named releases.
		return items.filter { it.tmdb != null }
	}

	/** Adds a TMDB title (e.g. from a filmography) as an item without torrents, and returns its key. */
	fun registerTmdbItem(info: TmdbInfo): String {
		val type = info.mediaType ?: TorrentMovieDto.TYPE_MOVIE
		val key = "tmdb-$type-${info.id}"
		matchesByKey[key] = info
		_items.update { current ->
			if (key in current) current else current + (key to TorrentMovieDto(key = key, type = type, title = info.title, year = info.year, tmdb = info))
		}
		return key
	}

	suspend fun person(id: Int) = tmdb.person(id)

	suspend fun withoutShortFilms(credits: List<CreditDto>) = tmdb.withoutShortFilms(credits)

	// Jellyfin library: which titles are already there, and watched

	private val _library = MutableStateFlow<Map<String, LibraryStatus>>(emptyMap())

	/** Library status by "movie-<tmdbId>" / "tv-<tmdbId>". */
	val library: StateFlow<Map<String, LibraryStatus>> = _library.asStateFlow()
	private var libraryLoadedAt = 0L

	/** Jellyfin item ids by the same keys as [library]. */
	@Volatile
	private var libraryIds: Map<String, java.util.UUID> = emptyMap()

	/** The Jellyfin library item for [item], when it is in the library. */
	fun libraryItemId(item: TorrentMovieDto): java.util.UUID? = item.tmdb?.let { libraryIds["${item.type}-${it.id}"] }

	/** Reads the user's movies and shows with their TMDB ids and played state; refreshed at most every few minutes. */
	suspend fun refreshLibrary() {
		if (System.currentTimeMillis() - libraryLoadedAt < LIBRARY_CACHE.inWholeMilliseconds) return
		libraryLoadedAt = System.currentTimeMillis()
		val items = runCatching {
			withContext(Dispatchers.IO) {
				api.itemsApi.getItems(
					includeItemTypes = setOf(BaseItemKind.MOVIE, BaseItemKind.SERIES),
					recursive = true,
					fields = setOf(ItemFields.PROVIDER_IDS),
					enableUserData = true,
					enableImages = false,
				).content.items
			}
		}.onFailure {
			Timber.w(it, "Could not read the Jellyfin library")
			libraryLoadedAt = 0
		}.getOrNull() ?: return
		libraryIds = buildMap {
			for (item in items) {
				val tmdbId = item.providerIds?.entries?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value ?: continue
				val type = if (item.type == BaseItemKind.SERIES) TorrentMovieDto.TYPE_TV else TorrentMovieDto.TYPE_MOVIE
				if ("$type-$tmdbId" !in this) put("$type-$tmdbId", item.id)
			}
		}
		_library.value = buildMap {
			for (item in items) {
				val tmdbId = item.providerIds?.entries?.firstOrNull { it.key.equals("Tmdb", ignoreCase = true) }?.value ?: continue
				val type = if (item.type == BaseItemKind.SERIES) TorrentMovieDto.TYPE_TV else TorrentMovieDto.TYPE_MOVIE
				val status = if (item.userData?.played == true) LibraryStatus.WATCHED else LibraryStatus.IN_LIBRARY
				// A title can be in two libraries; watched wins.
				if (get("$type-$tmdbId") != LibraryStatus.WATCHED) put("$type-$tmdbId", status)
			}
		}
	}

	fun libraryStatus(item: TorrentMovieDto, library: Map<String, LibraryStatus>): LibraryStatus? =
		item.tmdb?.let { library["${item.type}-${it.id}"] }

	/** Item with full TMDB details (fetched once). */
	suspend fun itemWithDetails(key: String): TorrentMovieDto? {
		val item = _items.value[key] ?: return null
		if (item.details != null || item.tmdb == null) return item
		val details = tmdb.details(item.type, item.tmdb.id) ?: return item
		val updated = item.copy(details = details)
		_items.update { it + (key to updated) }
		return updated
	}

	// Downloads

	private var libraryPaths: Pair<String?, String?>? = null
	private var categoryReady = false

	/** Jellyfin's Movies and Shows library folders, read once (needs an admin user). */
	private suspend fun libraryPaths(): Pair<String?, String?> {
		libraryPaths?.let { return it }
		val folders = runCatching { api.libraryStructureApi.getVirtualFolders().content }
			.onFailure { Timber.w(it, "Could not read Jellyfin library folders") }
			.getOrNull().orEmpty()
		fun firstLocation(type: String) = folders
			.firstOrNull { it.collectionType?.toString()?.lowercase(Locale.ROOT)?.replace("_", "") == type }
			?.locations?.firstOrNull()
		val paths = (firstLocation("movies") ?: DEFAULT_MOVIES_PATH) to (firstLocation("tvshows") ?: DEFAULT_SHOWS_PATH)
		libraryPaths = paths
		return paths
	}

	/** Where unfinished downloads are kept when no folder is set: "incomplete" next to the movies library folder. */
	suspend fun defaultIncompleteFolder(): String {
		val movies = libraryPaths().first ?: DEFAULT_MOVIES_PATH
		return movies.replace('\\', '/').trimEnd('/').substringBeforeLast('/') + "/" + INCOMPLETE_FOLDER
	}

	/**
	 * Starts a download into the Jellyfin library folder for [item].
	 *
	 * Normally the data stays in [incompleteFolder] (or [defaultIncompleteFolder]) until it is complete, so the library
	 * only shows finished titles. With [streaming] it downloads in playback order straight into the library, so it can
	 * be played while it downloads.
	 */
	suspend fun startDownload(item: TorrentMovieDto, torrent: TorrentDto, streaming: Boolean, incompleteFolder: String) {
		if (!categoryReady) {
			qbit.ensureCategory(CATEGORY)
			categoryReady = true
		}
		val (movies, shows) = libraryPaths()
		val base = if (item.isTv) shows else movies
		val savePath = base?.let {
			JellyfinNaming.savePath(it, item.type, item.displayTitle, item.year, item.tmdb?.id ?: 0, torrent.parsed.season)
		}
		qbit.addTorrent(
			link = torrent.link,
			searchPlugin = torrent.searchPlugin,
			savePath = savePath,
			incompletePath = if (streaming) null else incompleteFolder.trim().ifEmpty { defaultIncompleteFolder() },
			category = CATEGORY,
			tags = listOf(TAG_PREFIX + torrent.id, if (item.isTv) TAG_TV else TAG_MOVIE),
		)
		_downloads.value = fetchDownloads()
		if (!QbitClient.isMagnet(torrent.link)) awaitAdded(torrent)
	}

	/**
	 * qBittorrent accepts a link before fetching it and reports a failed fetch only in its own log, so wait for the
	 * torrent to show up and fail when it doesn't.
	 */
	private suspend fun awaitAdded(torrent: TorrentDto) {
		val added = withTimeoutOrNull(ADD_TIMEOUT) {
			while (_downloads.value.none { it.torrentId == torrent.id }) {
				delay(ADD_POLL)
				_downloads.value = fetchDownloads()
			}
			true
		}
		if (added == null) {
			throw QbitException(
				"qBittorrent did not add this torrent. ${torrent.engine ?: "The site"} may not have returned a valid " +
					"torrent, or it is already in qBittorrent. Try another version.",
			)
		}
	}

	suspend fun setDownloadStopped(download: DownloadDto, stopped: Boolean) {
		qbit.setStopped(download.hash, stopped)
		_downloads.value = fetchDownloads()
	}

	/** Removes the torrent from qBittorrent; with [deleteFiles] also what it downloaded. */
	suspend fun deleteDownload(download: DownloadDto, deleteFiles: Boolean) {
		qbit.deleteTorrent(download.hash, deleteFiles)
		_downloads.value = fetchDownloads()
	}

	private val titleCache = java.util.concurrent.ConcurrentHashMap<String, TmdbInfo>()

	/**
	 * TMDB info (poster, backdrop) for a title known by name, such as a download or a library item.
	 * A known [tmdbId] is kept even when the lookup fails, so the title can still be opened.
	 */
	suspend fun findTitle(type: String, title: String, year: Int, tmdbId: Int = 0): TmdbInfo? {
		val cacheKey = "$type|$tmdbId|$title|$year"
		titleCache[cacheKey]?.let { return it }
		val known = matchesByKey["tmdb-$type-$tmdbId"]?.takeIf { tmdbId > 0 && it.posterUrl != null }
		val found = known ?: tmdb.find(type, title, year)?.takeIf { tmdbId == 0 || it.id == tmdbId }
		if (found != null) titleCache[cacheKey] = found
		return found ?: TmdbInfo(id = tmdbId, mediaType = type, title = title, year = year).takeIf { tmdbId > 0 }
	}

	private val _downloads = MutableStateFlow<List<DownloadDto>>(emptyList())

	/**
	 * Every qBittorrent download, with live progress. Polls qBittorrent while anything collects
	 * it, and asks Jellyfin to scan when a download reaches [EARLY_SCAN_PROGRESS] and when it finishes.
	 */
	val downloads: StateFlow<List<DownloadDto>> = flow {
		while (true) {
			val list = fetchDownloads()
			_downloads.value = list
			emit(list)
			renameVersions()
			scanIfNeeded(list)
			delay(if (list.any { it.isActive }) ACTIVE_POLL else IDLE_POLL)
		}
	}.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

	/** Latest download list without starting a poll. */
	val latestDownloads: StateFlow<List<DownloadDto>> = _downloads.asStateFlow()

	private suspend fun fetchDownloads(): List<DownloadDto> {
		if (!qbit.isConfigured) return emptyList()
		return try {
			qbit.torrents().also { lastInfos = it }.map(::toDownload)
		} catch (err: CancellationException) {
			throw err
		} catch (err: java.io.IOException) {
			Timber.w(err, "Could not read qBittorrent downloads")
			_downloads.value
		}
	}

	/**
	 * Every torrent in qBittorrent is listed. The ones this app added carry its tag and sit in a Jellyfin-named
	 * folder; for the rest the title is read from the release name.
	 */
	private fun toDownload(info: QbitTorrentInfo): DownloadDto {
		val tags = info.tagList
		val ownId = tags.firstOrNull { it.startsWith(TAG_PREFIX) }?.removePrefix(TAG_PREFIX)
		val external = ownId == null
		val torrentId = ownId ?: info.hash
		val parsed = if (external) ReleaseParser.parse(info.name) else null
		val folder = if (external) null else JellyfinNaming.parseItemFolder(info.savePath)
		val state = when {
			info.isComplete -> DownloadDto.STATE_COMPLETED
			info.state == "error" || info.state == "missingFiles" -> DownloadDto.STATE_ERROR
			info.state == "pausedDL" || info.state == "stoppedDL" -> DownloadDto.STATE_PAUSED
			info.state in setOf("metaDL", "queuedDL", "checkingDL", "allocating", "checkingResumeData") -> DownloadDto.STATE_QUEUED
			else -> DownloadDto.STATE_DOWNLOADING
		}
		return DownloadDto(
			torrentId = torrentId,
			hash = info.hash,
			name = info.name,
			state = state,
			progress = if (info.isComplete) 1.0 else info.progress,
			dlSpeed = info.dlspeed,
			etaSeconds = info.eta,
			size = info.size,
			error = if (state == DownloadDto.STATE_ERROR) "qBittorrent: ${info.state}" else null,
			type = parsed?.type ?: if (TAG_TV in tags) TorrentMovieDto.TYPE_TV else TorrentMovieDto.TYPE_MOVIE,
			title = folder?.title ?: parsed?.title?.takeIf { it.isNotBlank() },
			year = folder?.year ?: parsed?.year ?: 0,
			tmdbId = folder?.tmdbId ?: 0,
			addedOn = info.addedOn,
			completedOn = info.completionOn,
			external = external,
		)
	}

	@Volatile
	private var lastInfos: List<QbitTorrentInfo> = emptyList()
	private val versionNamed = mutableSetOf<String>()
	private val versionAttempts = mutableMapOf<String, Int>()
	private var scanAfterRename = false

	/**
	 * Gives each movie download the file name Jellyfin groups as a version: "<movie folder> - <label>.<ext>",
	 * directly in the movie folder. Several downloads of one movie then show as one library item with a version
	 * picker instead of duplicates. Runs as soon as qBittorrent knows the torrent's files; it renames while downloading.
	 */
	private suspend fun renameVersions() {
		for (info in lastInfos) {
			val tags = info.tagList
			if (TAG_MOVIE !in tags || tags.none { it.startsWith(TAG_PREFIX) } || info.hash in versionNamed) continue
			if ((versionAttempts[info.hash] ?: 0) >= RENAME_ATTEMPTS) continue
			try {
				// Empty until a magnet link has its metadata; try again on the next poll.
				val video = qbit.files(info.hash).filter { JellyfinNaming.isVideo(it.name) }.maxByOrNull { it.size } ?: continue
				val folder = JellyfinNaming.folderName(info.savePath)
				val label = JellyfinNaming.versionLabel(ReleaseParser.parse(info.name)).ifEmpty { info.hash.take(SHORT_HASH) }
				val newName = JellyfinNaming.versionFileName(folder, label, video.name)
				if (newName != null) {
					try {
						qbit.renameFile(info.hash, video.name, newName)
					} catch (err: QbitException) {
						if (err.message?.contains("HTTP 409") != true) throw err
						// Another version already has this name: tell them apart by the torrent hash.
						val unique = JellyfinNaming.versionFileName(folder, "$label ${info.hash.take(SHORT_HASH)}", video.name) ?: newName
						qbit.renameFile(info.hash, video.name, unique)
					}
					if (info.isComplete) scanAfterRename = true
				}
				versionNamed += info.hash
			} catch (err: CancellationException) {
				throw err
			} catch (err: java.io.IOException) {
				versionAttempts[info.hash] = (versionAttempts[info.hash] ?: 0) + 1
				Timber.w(err, "Could not rename %s to a Jellyfin version name", info.name)
			}
		}
	}

	private val earlyScanned = mutableSetOf<String>()
	private val completeScanned = mutableSetOf<String>()

	private suspend fun scanIfNeeded(list: List<DownloadDto>) {
		var scan = scanAfterRename
		scanAfterRename = false
		for (d in list.filterNot { it.external }) {
			if (d.isActive && d.progress >= EARLY_SCAN_PROGRESS && earlyScanned.add(d.hash)) scan = true
			// Only downloads we watched finishing; avoids a scan for old completed torrents on app start.
			if (d.isCompleted && d.hash in earlyScanned && completeScanned.add(d.hash)) scan = true
		}
		if (scan) {
			runCatching { api.libraryApi.refreshLibrary() }
				.onFailure { Timber.w(it, "Jellyfin library scan failed (needs an admin user)") }
		}
	}

	/** Active download for a TorrentDto shown on the item page. */
	fun downloadFor(torrentId: String, list: List<DownloadDto>) = list.firstOrNull { it.torrentId == torrentId }

	companion object {
		const val CATEGORY = "jellyfin-tv"
		private const val TAG_PREFIX = "ts-"
		private const val TAG_TV = "jf-tv"
		private const val TAG_MOVIE = "jf-movie"
		private const val DEFAULT_MOVIES_PATH = "E:/media/movies"
		private const val DEFAULT_SHOWS_PATH = "E:/media/series"
		private const val INCOMPLETE_FOLDER = "incomplete"
		private const val RENAME_ATTEMPTS = 3
		private const val SHORT_HASH = 6
		private const val TMDB_PARALLELISM = 6
		private const val EARLY_SCAN_PROGRESS = 0.02
		private const val STOP_TIMEOUT_MS = 10_000L
		private val SEARCH_POLL = 1.5.seconds
		private val SEARCH_TIMEOUT = 60.seconds
		private val ADD_POLL = 1.5.seconds
		private val ADD_TIMEOUT = 45.seconds
		private val DISCOVER_CACHE = 6.hours
		private val LIBRARY_CACHE = 5.minutes
		private val SEARCH_UNSAFE = Regex("[^\\p{L}\\p{N}']+")
		private val ACTIVE_POLL = 3.seconds
		private val IDLE_POLL = 30.seconds
		private val BTIH_REGEX = Regex("(?i)xt=urn:btih:([a-z0-9]+)")

		/** Info-hash for magnet links, otherwise a short hash of the link. */
		fun torrentId(link: String): String {
			BTIH_REGEX.find(link)?.let { return it.groupValues[1].lowercase(Locale.ROOT) }
			val digest = MessageDigest.getInstance("SHA-1").digest(link.toByteArray())
			return "u" + digest.joinToString("") { "%02x".format(it) }.take(HASH_ID_LENGTH)
		}

		private const val HASH_ID_LENGTH = 20
		private val NON_ALNUM = Regex("[^\\p{L}\\p{Nd}]+")

		/** One key per movie/show: TMDB id when matched, else normalized title (+ year for movies). */
		fun itemKey(type: String, info: ParsedInfo, match: TmdbInfo?): String {
			if (match != null) return "tmdb-$type-${match.id}"
			val title = info.title.lowercase(Locale.ROOT).replace(NON_ALNUM, "-").trim('-')
			return if (type == TorrentMovieDto.TYPE_TV) "t-tv-$title" else "t-movie-$title-${info.year}"
		}
	}
}

package org.jellyfin.androidtv.ui.torrents

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jellyfin.androidtv.preference.UserPreferences
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

@Serializable
data class QbitSearchResult(
	val fileName: String = "",
	val fileUrl: String = "",
	val fileSize: Long = 0,
	val nbSeeders: Int = 0,
	val nbLeechers: Int = 0,
	val siteUrl: String = "",
	val descrLink: String = "",
	val engineName: String? = null,
)

@Serializable
data class QbitTorrentInfo(
	val hash: String = "",
	val name: String = "",
	val size: Long = 0,
	val progress: Double = 0.0,
	val dlspeed: Long = 0,
	val eta: Long = 0,
	val state: String = "",
	@SerialName("save_path") val savePath: String = "",
	@SerialName("content_path") val contentPath: String = "",
	val category: String = "",
	val tags: String = "",
	@SerialName("completion_on") val completionOn: Long = 0,
	@SerialName("added_on") val addedOn: Long = 0,
) {
	val tagList get() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }

	val isComplete
		get() = progress >= 1.0 || state in setOf("uploading", "stalledUP", "pausedUP", "stoppedUP", "queuedUP", "forcedUP")
}

@Serializable
data class QbitFile(
	/** Path inside the torrent's save folder, with forward slashes. */
	val name: String = "",
	val size: Long = 0,
)

class QbitException(message: String) : IOException(message)

/** Minimal qBittorrent Web API (v2) client. Address and login come from [UserPreferences]. */
class QbitClient(
	private val userPreferences: UserPreferences,
) {
	private val json = Json {
		ignoreUnknownKeys = true
		coerceInputValues = true
		explicitNulls = false
	}
	private val loginMutex = Mutex()
	/** Session cookie as "name=value"; qBittorrent 5 names it QBT_SID_<port> instead of SID. */
	private var sid: String? = null
	private var sidForUrl: String? = null

	val baseUrl get() = normalizeUrl(userPreferences[UserPreferences.qbittorrentUrl])
	val isConfigured get() = baseUrl.isNotEmpty()

	// Search

	suspend fun startSearch(pattern: String, category: String = "all", plugins: String = "enabled"): Int {
		val body = call("/api/v2/search/start", mapOf("pattern" to pattern, "plugins" to plugins, "category" to category))
		return json.decodeFromString<SearchStart>(body).id
	}

	/** True while the search job is still running. */
	suspend fun isSearchRunning(id: Int): Boolean {
		val body = call("/api/v2/search/status", mapOf("id" to id.toString()))
		return json.decodeFromString<List<SearchStatus>>(body).firstOrNull()?.status == "Running"
	}

	suspend fun searchResults(id: Int, offset: Int): List<QbitSearchResult> {
		val body = call("/api/v2/search/results", mapOf("id" to id.toString(), "limit" to "0", "offset" to offset.toString()))
		return json.decodeFromString<SearchResults>(body).results
	}

	suspend fun stopAndDeleteSearch(id: Int) {
		runCatching { call("/api/v2/search/stop", mapOf("id" to id.toString())) }
		runCatching { call("/api/v2/search/delete", mapOf("id" to id.toString())) }
	}

	// Torrents

	/**
	 * Adds a torrent that ends up in [savePath].
	 *
	 * With an [incompletePath] the data is kept there until the download is complete and only then moved, so nothing
	 * half-downloaded shows up in [savePath]. Without one it downloads straight into [savePath], in playback order
	 * and with the first and last pieces first, so the file can be played while it downloads.
	 *
	 * [searchPlugin] is the search plugin that found [link]. Links that aren't magnets often lead to a page or a
	 * protected file that only the plugin can turn into a torrent, so qBittorrent is told to fetch them through it.
	 */
	suspend fun addTorrent(
		link: String,
		searchPlugin: String?,
		savePath: String?,
		incompletePath: String?,
		category: String,
		tags: List<String>,
	) {
		val streaming = incompletePath.isNullOrBlank()
		val params = buildMap {
			put("urls", link)
			if (!searchPlugin.isNullOrBlank() && !isMagnet(link)) put("downloader", searchPlugin)
			put("category", category)
			put("tags", tags.joinToString(","))
			// Files go straight into the Jellyfin-named folder, without the torrent's own subfolder.
			put("contentLayout", "NoSubfolder")
			if (streaming) {
				put("useDownloadPath", "false")
				put("sequentialDownload", "true")
				put("firstLastPiecePrio", "true")
			} else {
				put("useDownloadPath", "true")
				put("downloadPath", incompletePath.orEmpty())
			}
			if (!savePath.isNullOrBlank()) put("savepath", savePath)
		}
		call("/api/v2/torrents/add", params)
	}

	/** Torrents in [category], or every torrent in qBittorrent without one. */
	suspend fun torrents(category: String? = null): List<QbitTorrentInfo> {
		val params = if (category == null) emptyMap() else mapOf("category" to category)
		return json.decodeFromString(call("/api/v2/torrents/info", params, get = true))
	}

	suspend fun deleteTorrent(hash: String, deleteFiles: Boolean) {
		call("/api/v2/torrents/delete", mapOf("hashes" to hash, "deleteFiles" to deleteFiles.toString()))
	}

	/** Files of a torrent; empty while a magnet link is still fetching its metadata. */
	suspend fun files(hash: String): List<QbitFile> =
		json.decodeFromString(call("/api/v2/torrents/files", mapOf("hash" to hash), get = true))

	/** Renames (and moves, inside the save folder) one file of a torrent; works while it downloads. */
	suspend fun renameFile(hash: String, oldPath: String, newPath: String) {
		call("/api/v2/torrents/renameFile", mapOf("hash" to hash, "oldPath" to oldPath, "newPath" to newPath))
	}

	/** Stops or continues a torrent. qBittorrent 5 calls this stop/start, older versions pause/resume. */
	suspend fun setStopped(hash: String, stopped: Boolean) {
		val params = mapOf("hashes" to hash)
		try {
			call(if (stopped) "/api/v2/torrents/stop" else "/api/v2/torrents/start", params)
		} catch (err: QbitException) {
			if (err.message?.contains("HTTP 404") != true) throw err
			call(if (stopped) "/api/v2/torrents/pause" else "/api/v2/torrents/resume", params)
		}
	}

	/** Creates the category; an existing category (HTTP 409) is fine. */
	suspend fun ensureCategory(name: String) {
		try {
			call("/api/v2/torrents/createCategory", mapOf("category" to name, "savePath" to ""))
		} catch (err: QbitException) {
			if (err.message?.contains("409") != true) throw err
		}
	}

	// HTTP

	private suspend fun login() = loginMutex.withLock {
		val (code, body, cookie) = rawRequest(
			"/api/v2/auth/login",
			mapOf(
				"username" to userPreferences[UserPreferences.qbittorrentUsername],
				"password" to userPreferences[UserPreferences.qbittorrentPassword],
			),
			get = false,
			sidCookie = null,
		)
		val ok = code == HttpURLConnection.HTTP_NO_CONTENT || (code == HttpURLConnection.HTTP_OK && body.trim() == "Ok.")
		if (!ok) throw QbitException("qBittorrent login failed. Check the username and password.")
		// Some setups (auth bypass for local network) send no cookie; that's fine.
		sid = cookie
		sidForUrl = baseUrl
	}

	private suspend fun call(path: String, params: Map<String, String>, get: Boolean = false): String {
		if (!isConfigured) throw QbitException("qBittorrent address is not set")
		if (sidForUrl != baseUrl) login()
		var (code, body, _) = rawRequest(path, params, get, sid)
		if (code == HttpURLConnection.HTTP_FORBIDDEN) {
			login()
			val retry = rawRequest(path, params, get, sid)
			code = retry.first
			body = retry.second
		}
		if (code !in 200..299) throw QbitException("qBittorrent $path returned HTTP $code ${body.take(200)}".trim())
		return body
	}

	private suspend fun rawRequest(
		path: String,
		params: Map<String, String>,
		get: Boolean,
		sidCookie: String?,
	): Triple<Int, String, String?> = withContext(Dispatchers.IO) {
		val form = params.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
		val url = URL(baseUrl + path + if (get && form.isNotEmpty()) "?$form" else "")
		val connection = url.openConnection() as HttpURLConnection
		try {
			connection.connectTimeout = TIMEOUT_MS
			connection.readTimeout = TIMEOUT_MS
			// qBittorrent's CSRF protection compares Referer/Origin with its own address.
			connection.setRequestProperty("Referer", baseUrl)
			connection.setRequestProperty("Origin", baseUrl)
			if (sidCookie != null) connection.setRequestProperty("Cookie", sidCookie)
			if (get) {
				connection.requestMethod = "GET"
			} else {
				connection.requestMethod = "POST"
				connection.doOutput = true
				connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
				connection.outputStream.use { it.write(form.toByteArray()) }
			}
			val code = connection.responseCode
			val stream = if (code in 200..299) connection.inputStream else connection.errorStream
			val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
			val cookie = connection.headerFields["Set-Cookie"].orEmpty()
				.firstNotNullOfOrNull { header -> SID_REGEX.find(header)?.value?.trim() }
			Triple(code, body, cookie)
		} finally {
			connection.disconnect()
		}
	}

	@Serializable
	private data class SearchStart(val id: Int = 0)

	@Serializable
	private data class SearchStatus(val id: Int = 0, val status: String = "")

	@Serializable
	private data class SearchResults(val results: List<QbitSearchResult> = emptyList(), val status: String = "")

	companion object {
		private const val TIMEOUT_MS = 15_000
		// Matches "SID=..." and qBittorrent 5's "QBT_SID_9092=..."; the whole name=value pair is sent back.
		private val SID_REGEX = Regex("^\\s*[^=;\\s]*SID[^=;\\s]*=[^;]+")

		private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

		fun isMagnet(link: String) = link.trimStart().startsWith("magnet:", ignoreCase = true)

		/** Adds http:// when missing and strips trailing slashes. */
		fun normalizeUrl(url: String): String {
			val trimmed = url.trim().trimEnd('/')
			if (trimmed.isEmpty()) return ""
			return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "http://$trimmed"
		}
	}
}

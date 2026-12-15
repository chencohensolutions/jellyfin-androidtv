package org.jellyfin.androidtv.ui.torrents

import java.util.Locale

/** Folder names Jellyfin recognises: "Title (Year) [tmdbid-123]" and "Season 01". */
object JellyfinNaming {
	private val invalid = Regex("[<>\"?*]")
	private val separators = Regex("[/\\\\|]")
	private val spaces = Regex("\\s+")
	private val itemFolderRegex = Regex("^(.*?)(?: \\((\\d{4})\\))?(?: \\[tmdbid-(\\d+)])?$")
	private val seasonFolderRegex = Regex("(?i)^season \\d+$")

	/** One Windows-safe folder name. */
	fun sanitize(name: String): String = name
		.replace(":", " -")
		.replace(invalid, "")
		.replace(separators, " ")
		.replace(spaces, " ")
		.trim()
		.trimEnd('.', ' ')

	fun itemFolder(title: String, year: Int, tmdbId: Int): String {
		var name = sanitize(title).ifEmpty { "Unknown" }
		if (year > 0) name += " ($year)"
		if (tmdbId > 0) name += " [tmdbid-$tmdbId]"
		return name
	}

	/**
	 * movies: <base>/Title (Year) [tmdbid-N]
	 * shows:  <base>/Title (Year) [tmdbid-N]/Season 01   (season folder when the season is known)
	 */
	@Suppress("LongParameterList")
	fun savePath(base: String, type: String, title: String, year: Int, tmdbId: Int, season: Int): String {
		var path = base.replace('\\', '/').trimEnd('/') + "/" + itemFolder(title, year, tmdbId)
		if (type == TorrentMovieDto.TYPE_TV && season > 0) path += String.format(Locale.US, "/Season %02d", season)
		return path
	}

	/**
	 * Short version name from the release tags, e.g. "2160p Remux DV HDR10" or "1080p WEB-DL".
	 * Empty when the release name says nothing about its quality.
	 */
	fun versionLabel(info: ParsedInfo): String =
		sanitize(listOfNotNull(info.resolution, info.source, info.hdr).joinToString(" ")).replace(" - ", " ")

	/**
	 * File name Jellyfin groups as one version of the movie in [folder]: "<folder> - <label>.<ext>".
	 * Null when [currentPath] already follows that pattern.
	 */
	fun versionFileName(folder: String, label: String, currentPath: String): String? {
		val current = currentPath.replace('\\', '/').substringAfterLast('/')
		if ('/' !in currentPath.replace('\\', '/') && current.startsWith("$folder - ")) return null
		val extension = current.substringAfterLast('.', "")
		return "$folder - $label" + if (extension.isEmpty()) "" else ".$extension"
	}

	/** Last folder of a save path. */
	fun folderName(savePath: String): String = savePath.replace('\\', '/').trimEnd('/').substringAfterLast('/')

	fun isVideo(path: String): Boolean = path.substringAfterLast('.', "").lowercase(Locale.ROOT) in videoExtensions

	private val videoExtensions = setOf("mkv", "mp4", "m4v", "avi", "ts", "m2ts", "mov", "wmv", "webm")

	data class ItemFolder(val title: String, val year: Int, val tmdbId: Int)

	/** Reads title, year and TMDB id back from a save path made by [savePath]. */
	fun parseItemFolder(savePath: String): ItemFolder? {
		val parts = savePath.replace('\\', '/').trimEnd('/').split('/').filter { it.isNotEmpty() }
		val folder = parts.lastOrNull()?.let { last ->
			if (seasonFolderRegex.matches(last)) parts.getOrNull(parts.size - 2) else last
		} ?: return null
		val match = itemFolderRegex.matchEntire(folder) ?: return null
		return ItemFolder(
			title = match.groupValues[1],
			year = match.groupValues[2].toIntOrNull() ?: 0,
			tmdbId = match.groupValues[3].toIntOrNull() ?: 0,
		)
	}
}

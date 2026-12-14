package org.jellyfin.androidtv.ui.torrents

import java.util.Locale

/** Extracts title, year, TV episode and quality tags from a torrent release name. */
object ReleaseParser {
	private val yearRe = Regex("(?:^|[^0-9])((?:19|20)\\d{2})(?=[^0-9]|$)")
	private val resRe = Regex("(?i)\\b(2160p|1080p|720p|480p|4k|uhd)\\b")
	private val srcRe = Regex("(?i)\\b(remux|blu-?ray|bdrip|brrip|web-?dl|webrip|web|hdtv|dvdrip|hdrip|cam|ts)\\b")
	private val codecRe = Regex("(?i)\\b(x265|x264|h[ .]?265|h[ .]?264|hevc|avc|av1)\\b")
	private val dvRe = Regex("(?i)\\b(dv|dovi|dolby[ .]?vision)\\b")
	private val hdrRe = Regex("(?i)\\b(hdr10(?:\\+|p(?:lus)?)?|hdr|hlg)(?=\\W|$)")
	private val stopRe = Regex(
		"(?i)\\b(2160p|1080p|720p|480p|4k|uhd|remux|blu-?ray|bdrip|brrip|web-?dl|webrip|hdtv|dvdrip|hdrip|x265|x264|hevc|proper|repack|extended|unrated)\\b",
	)
	private val bracketRe = Regex("^\\s*\\[[^\\]]*\\]\\s*")
	private val sxeRe = Regex("(?i)\\bS(\\d{1,2})(?:[ .-]?E(\\d{1,3}))?(?:E\\d{1,3})*\\b")
	private val nxnRe = Regex("(?i)\\b(\\d{1,2})x(\\d{2,3})\\b")
	private val seasonRe = Regex("(?i)\\bseasons?[ .]?(\\d{1,2})\\b")
	private val completeRe = Regex("(?i)\\b(complete[ .]series|the[ .]complete)\\b")
	private val spaceRe = Regex("\\s+")

	fun parse(name: String): ParsedInfo {
		val norm = name.replace(bracketRe, "").replace('.', ' ').replace('_', ' ')
		var cut = norm.length
		var type = TorrentMovieDto.TYPE_MOVIE
		var season = 0
		var episode = 0

		val sxe = sxeRe.find(norm)?.takeIf { it.range.first > 0 }
		val nxn = nxnRe.find(norm)?.takeIf { it.range.first > 0 }
		val seasonWord = seasonRe.find(norm)?.takeIf { it.range.first > 0 }
		val complete = completeRe.find(norm)?.takeIf { it.range.first > 0 }
		when {
			sxe != null -> {
				type = TorrentMovieDto.TYPE_TV
				cut = sxe.range.first
				season = sxe.groupValues[1].toIntOrNull() ?: 0
				episode = sxe.groupValues[2].toIntOrNull() ?: 0
			}
			nxn != null -> {
				type = TorrentMovieDto.TYPE_TV
				cut = nxn.range.first
				season = nxn.groupValues[1].toIntOrNull() ?: 0
				episode = nxn.groupValues[2].toIntOrNull() ?: 0
			}
			seasonWord != null -> {
				type = TorrentMovieDto.TYPE_TV
				cut = seasonWord.range.first
				season = seasonWord.groupValues[1].toIntOrNull() ?: 0
			}
			complete != null -> {
				type = TorrentMovieDto.TYPE_TV
				cut = complete.range.first
			}
		}

		// The last plausible year before the episode marker; a year at the very start is part of the title.
		var year = 0
		yearRe.findAll(norm)
			.map { it.groups[1]!! }
			.filter { it.range.first in 1 until cut }
			.lastOrNull()
			?.let {
				year = it.value.toInt()
				cut = it.range.first
			}
		stopRe.find(norm)?.takeIf { it.range.first in 1 until cut }?.let { cut = it.range.first }

		val title = norm.substring(0, cut).trim(' ', '-', '(', '[', '{').replace(spaceRe, " ")

		val resolution = resRe.find(norm)?.value?.lowercase(Locale.ROOT)?.let { if (it == "4k" || it == "uhd") "2160p" else it }
		// "BluRay REMUX" is a Remux, so a Remux tag anywhere in the name wins over the first source tag.
		val sources = srcRe.findAll(norm).map { normSource(it.value) }.toList()
		val source = if ("Remux" in sources) "Remux" else sources.firstOrNull()
		val codec = codecRe.find(norm)?.value?.let(::normCodec)
		// Each HDR format is its own token: "DV HDR10+" is "DV" and "HDR10+"; "HDR10P" and "HDR10Plus" are "HDR10+".
		val hdr = (
			listOfNotNull(if (dvRe.containsMatchIn(norm)) "DV" else null) +
				hdrRe.findAll(norm).map { normHdr(it.value) }.distinct()
			).joinToString(" ").ifEmpty { null }

		return ParsedInfo(
			title = title,
			year = year,
			type = type,
			season = season,
			episode = episode,
			resolution = resolution,
			source = source,
			codec = codec,
			hdr = hdr,
		)
	}

	/** "S01E02", "S01" for a season pack, or null for movies and complete series. */
	fun episodeLabel(info: ParsedInfo): String? = when {
		info.type != TorrentMovieDto.TYPE_TV || info.season == 0 -> null
		info.episode == 0 -> String.format(Locale.US, "S%02d", info.season)
		else -> String.format(Locale.US, "S%02dE%02d", info.season, info.episode)
	}

	private fun normSource(value: String) = when (value.lowercase(Locale.ROOT).replace("-", "")) {
		"remux" -> "Remux"
		"bluray", "bdrip", "brrip" -> "BluRay"
		"webdl", "web" -> "WEB-DL"
		"webrip" -> "WEBRip"
		else -> value.uppercase(Locale.ROOT)
	}

	private fun normHdr(value: String) = when (val upper = value.uppercase(Locale.ROOT)) {
		"HDR10+", "HDR10P", "HDR10PLUS" -> "HDR10+"
		else -> upper
	}

	private fun normCodec(value: String) = when (value.lowercase(Locale.ROOT).replace(".", "").replace(" ", "")) {
		"x265", "h265", "hevc" -> "H265"
		"x264", "h264", "avc" -> "H264"
		else -> value.uppercase(Locale.ROOT)
	}
}

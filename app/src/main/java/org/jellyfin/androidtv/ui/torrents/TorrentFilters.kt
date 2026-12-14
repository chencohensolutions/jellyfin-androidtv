package org.jellyfin.androidtv.ui.torrents

import java.util.Locale

/** A tag group the version list of a title page can be filtered by. */
enum class TagGroup(
	/** Whether a torrent can have more than one tag of this group, e.g. "Dolby Vision" and "HDR10+". */
	val multiValue: Boolean = false,
) {
	SEASON, RESOLUTION, SOURCE, HDR(multiValue = true), CODEC;

	/** Tag values in display order: best quality first where there is an order, otherwise alphabetical. */
	fun sort(values: Collection<String>): List<String> = when (this) {
		RESOLUTION -> values.sortedByDescending { it.removeSuffix("p").toIntOrNull() ?: 0 }
		SOURCE -> ordered(values, SOURCE_ORDER)
		HDR -> ordered(values, HDR_ORDER)
		else -> values.sorted()
	}

	/** Values in [order] first, in that order, then the others alphabetically. */
	private fun ordered(values: Collection<String>, order: List<String>) =
		order.filter { it in values } + values.filterNot { it in order }.sorted()

	companion object {
		const val SDR = "SDR"
		private val SOURCE_ORDER = listOf("Remux", "BluRay", "WEB-DL", "WEBRip")
		private val HDR_ORDER = listOf(ParsedInfo.DOLBY_VISION, "HDR10+", "HDR10", "HLG", "HDR", SDR)
	}
}

/** The tags of this torrent in [group]; a torrent without any HDR tag is "SDR". */
fun TorrentDto.tags(group: TagGroup): List<String> = when (group) {
	TagGroup.SEASON -> listOfNotNull(parsed.season.takeIf { it > 0 }?.let { "S%02d".format(Locale.US, it) })
	TagGroup.RESOLUTION -> listOfNotNull(parsed.resolution)
	TagGroup.SOURCE -> listOfNotNull(parsed.source)
	TagGroup.HDR -> parsed.hdrTags.ifEmpty { listOf(TagGroup.SDR) }
	TagGroup.CODEC -> listOfNotNull(parsed.codec)
}.filter { it.isNotBlank() }

/**
 * Selected filter tags per group. A torrent is shown when it has every selected tag. Groups whose torrents have one tag
 * each allow one selection; HDR allows several ("Dolby Vision" + "HDR10+"), except that "SDR" excludes the others.
 */
data class TagSelection(val selected: Map<TagGroup, Set<String>> = emptyMap()) {
	fun isSelected(group: TagGroup, value: String) = value in selected[group].orEmpty()

	fun matches(torrent: TorrentDto) = selected.all { (group, values) -> torrent.tags(group).containsAll(values) }

	/** This selection with [value] added to its group. */
	fun with(group: TagGroup, value: String): TagSelection {
		val current = selected[group].orEmpty()
		val values = when {
			!group.multiValue -> setOf(value)
			value == TagGroup.SDR -> setOf(value)
			else -> current - TagGroup.SDR + value
		}
		return TagSelection(selected + (group to values))
	}

	fun without(group: TagGroup, value: String): TagSelection {
		val values = selected[group].orEmpty() - value
		return TagSelection(if (values.isEmpty()) selected - group else selected + (group to values))
	}

	fun toggle(group: TagGroup, value: String) = if (isSelected(group, value)) without(group, value) else with(group, value)

	/** How many of [torrents] would be shown with [value] selected too: for a selected tag, how many are shown now. */
	fun count(torrents: List<TorrentDto>, group: TagGroup, value: String): Int {
		val selection = if (isSelected(group, value)) this else with(group, value)
		return torrents.count(selection::matches)
	}
}

/** Every tag group with more than one tag among [torrents], with its tags in display order. */
fun tagOptions(torrents: List<TorrentDto>): Map<TagGroup, List<String>> = TagGroup.entries
	.associateWith { group -> group.sort(torrents.flatMapTo(HashSet()) { it.tags(group) }) }
	// A group with one tag filters nothing, unless some torrents lack it (e.g. a season tag on some of them only).
	.filter { (group, values) -> values.size > 1 || (values.size == 1 && torrents.any { values.single() !in it.tags(group) }) }

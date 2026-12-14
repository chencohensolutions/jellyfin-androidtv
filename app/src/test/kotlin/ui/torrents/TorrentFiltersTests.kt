package org.jellyfin.androidtv.ui.torrents

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class TorrentFiltersTests : FunSpec({
	fun torrent(id: String, name: String) = TorrentDto(id = id, name = name, link = "", parsed = ReleaseParser.parse(name))

	val torrents = listOf(
		torrent("a", "Dune 2021 2160p WEB-DL DV HDR10 x265"),
		torrent("b", "Dune 2021 2160p BluRay DV HDR10+ x265"),
		torrent("c", "Dune 2021 2160p WEB-DL DV HDR10P x265"),
		torrent("d", "Dune 2021 2160p BluRay HDR x265"),
		torrent("e", "Dune 2021 1080p BluRay x264"),
	)

	test("each HDR format is its own tag") {
		ReleaseParser.parse("Dune 2021 2160p DV HDR10 x265").hdrTags shouldBe listOf("Dolby Vision", "HDR10")
		ReleaseParser.parse("Dune 2021 2160p DV HDR10+ x265").hdrTags shouldBe listOf("Dolby Vision", "HDR10+")
		ReleaseParser.parse("Dune 2021 2160p DV HDR10P x265").hdrTags shouldBe listOf("Dolby Vision", "HDR10+")
		ReleaseParser.parse("Dune 2021 2160p HDR10Plus x265").hdrTags shouldBe listOf("HDR10+")
		ReleaseParser.parse("Dune 2021 2160p DV HDR x265").hdrTags shouldBe listOf("Dolby Vision", "HDR")
		ReleaseParser.parse("Dune 2021 2160p HLG x265").hdrTags shouldBe listOf("HLG")
		ReleaseParser.parse("Dune 2021 1080p x264").hdrTags shouldBe emptyList()
	}

	test("HDR options are split and ordered") {
		tagOptions(torrents)[TagGroup.HDR] shouldBe listOf("Dolby Vision", "HDR10+", "HDR10", "HDR", "SDR")
		tagOptions(torrents)[TagGroup.RESOLUTION] shouldBe listOf("2160p", "1080p")
	}

	test("counts follow the other selected tags") {
		val none = TagSelection()
		none.count(torrents, TagGroup.HDR, "Dolby Vision") shouldBe 3
		none.count(torrents, TagGroup.HDR, "HDR10+") shouldBe 2
		none.count(torrents, TagGroup.SOURCE, "BluRay") shouldBe 3

		val bluRay = none.toggle(TagGroup.SOURCE, "BluRay")
		bluRay.count(torrents, TagGroup.HDR, "Dolby Vision") shouldBe 1
		bluRay.count(torrents, TagGroup.HDR, "SDR") shouldBe 1
		// A selected tag counts what is shown now.
		bluRay.count(torrents, TagGroup.SOURCE, "BluRay") shouldBe 3
		bluRay.count(torrents, TagGroup.SOURCE, "WEB-DL") shouldBe 2
	}

	test("HDR tags combine, SDR excludes them") {
		val dvPlus = TagSelection().toggle(TagGroup.HDR, "Dolby Vision").toggle(TagGroup.HDR, "HDR10+")
		torrents.filter(dvPlus::matches).map { it.id } shouldBe listOf("b", "c")
		val sdr = dvPlus.toggle(TagGroup.HDR, "SDR")
		torrents.filter(sdr::matches).map { it.id } shouldBe listOf("e")
		sdr.toggle(TagGroup.HDR, "Dolby Vision").selected[TagGroup.HDR] shouldBe setOf("Dolby Vision")
		sdr.toggle(TagGroup.HDR, "SDR").selected shouldBe emptyMap()
	}

	test("one tag per group for single-tag groups") {
		val selection = TagSelection().toggle(TagGroup.SOURCE, "BluRay").toggle(TagGroup.SOURCE, "WEB-DL")
		selection.selected[TagGroup.SOURCE] shouldBe setOf("WEB-DL")
	}
})

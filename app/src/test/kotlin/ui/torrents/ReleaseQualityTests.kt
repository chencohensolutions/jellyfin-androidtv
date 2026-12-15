package org.jellyfin.androidtv.ui.torrents

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe

class ReleaseQualityTests : FunSpec({
	fun score(name: String) = ReleaseParser.parse(name).qualityScore

	test("BluRay ranks above WEB-DL at the same resolution") {
		score("Dune 2021 1080p BluRay x264") shouldBeGreaterThan score("Dune 2021 1080p WEB-DL x264")
	}

	test("Remux ranks above BluRay") {
		score("Dune 2021 2160p UHD BluRay REMUX HDR HEVC") shouldBeGreaterThan score("Dune 2021 2160p BluRay HDR x265")
	}

	test("HDR ranks above SDR, and DV HDR above HDR") {
		score("Dune 2021 2160p WEB-DL HDR x265") shouldBeGreaterThan score("Dune 2021 2160p BluRay x265")
		score("Dune 2021 2160p WEB-DL DV HDR x265") shouldBeGreaterThan score("Dune 2021 2160p WEB-DL HDR x265")
	}

	test("resolution comes first") {
		score("Dune 2021 2160p WEBRip x265") shouldBeGreaterThan score("Dune 2021 1080p BluRay REMUX DV HDR")
	}

	test("HDR labels") {
		ReleaseParser.parse("Dune 2021 2160p WEB-DL DV HDR10 x265").hdrLabel shouldBe "DV HDR"
		ReleaseParser.parse("Dune 2021 2160p WEB-DL DoVi x265").hdrLabel shouldBe "DV"
		ReleaseParser.parse("Dune 2021 2160p BluRay HDR10+ x265").hdrLabel shouldBe "HDR"
		ReleaseParser.parse("Dune 2021 1080p BluRay x264").hdrLabel shouldBe null
	}

	test("HDR formats are split, and HDR10P is HDR10+") {
		fun formats(name: String) = ReleaseParser.parse(name).hdrFormats
		formats("Dune 2021 2160p WEB-DL DV HDR x265") shouldBe listOf(HdrFormat.DOLBY_VISION, HdrFormat.HDR)
		formats("Dune 2021 2160p WEB-DL DV HDR10 x265") shouldBe listOf(HdrFormat.DOLBY_VISION, HdrFormat.HDR10)
		formats("Dune 2021 2160p WEB-DL DV HDR10+ x265") shouldBe listOf(HdrFormat.DOLBY_VISION, HdrFormat.HDR10_PLUS)
		formats("Dune.2021.2160p.WEB-DL.DV.HDR10P.x265") shouldBe listOf(HdrFormat.DOLBY_VISION, HdrFormat.HDR10_PLUS)
		formats("Dune 2021 2160p BluRay HDR10Plus x265") shouldBe listOf(HdrFormat.HDR10_PLUS)
		formats("Dune 2021 1080p BluRay x264") shouldBe emptyList()
	}

	test("best version picks the highest quality, not the most seeded") {
		fun torrent(id: String, name: String, seeds: Int) =
			TorrentDto(id = id, name = name, link = "", seeds = seeds, parsed = ReleaseParser.parse(name))
		val movie = TorrentMovieDto(
			key = "dune",
			torrents = listOf(
				torrent("a", "Dune 2021 2160p WEB-DL HDR x265", seeds = 900),
				torrent("b", "Dune 2021 2160p BluRay DV HDR x265", seeds = 20),
				torrent("c", "Dune 2021 1080p BluRay x264", seeds = 2000),
			),
		)
		val best = movie.bestQuality!!
		best.resolution shouldBe "2160p"
		best.source shouldBe "BluRay"
		best.hdrLabel shouldBe "DV HDR"
	}

	test("version file names group in Jellyfin") {
		val folder = "Dune (2021) [tmdbid-438631]"
		val label = JellyfinNaming.versionLabel(ReleaseParser.parse("Dune.2021.2160p.WEB-DL.DV.HDR10P.x265-GRP"))
		label shouldBe "2160p WEB-DL DV HDR10+"
		JellyfinNaming.versionFileName(folder, label, "Dune.2021.2160p.WEB-DL.DV.HDR10P.x265-GRP/dune.mkv") shouldBe
			"$folder - 2160p WEB-DL DV HDR10+.mkv"
		JellyfinNaming.versionFileName(folder, label, "$folder - 2160p WEB-DL DV HDR10+.mkv") shouldBe null
		JellyfinNaming.folderName("E:\\media\\movies\\$folder\\") shouldBe folder
	}
})

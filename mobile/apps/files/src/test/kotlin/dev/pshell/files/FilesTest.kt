package dev.pshell.files

import dev.pshell.files.data.Download
import dev.pshell.files.data.Downloads
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Format
import dev.pshell.files.data.Kind
import dev.pshell.files.data.Library
import dev.pshell.files.data.Move
import dev.pshell.files.data.PcsView
import dev.pshell.files.data.Repo
import dev.pshell.files.data.Shelves
import dev.pshell.files.data.Summary
import dev.pshell.files.data.Torrents
import dev.pshell.files.data.Transfers
import dev.pshell.files.data.idArg
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.link.PcState
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class FormatTest {
	@Test
	fun sizes() {
		assertEquals("840 KB", Format.size(840 * 1024))
		assertEquals("3.8 MB", Format.size((3.8 * 1024 * 1024).toLong()))
		assertEquals("18 MB", Format.size(18L * 1024 * 1024))
		assertEquals("1.26 GB", Format.size((1.26 * 1024 * 1024 * 1024).toLong()))
		assertEquals("512 B", Format.size(512))
	}

	@Test
	fun partOfWhole() {
		val gb = 1024L * 1024 * 1024
		assertEquals("0.8 of 1.26 GB", Format.of(782L * 1024 * 1024, (1.26 * gb).toLong()))
		assertEquals("0.4 of 1.4 MB", Format.of((0.4 * 1024 * 1024).toLong(), (1.4 * 1024 * 1024).toLong()))
		assertEquals("4.2 of 5.9 GB", Format.of((4.2 * gb).toLong(), (5.9 * gb).toLong()))
		assertEquals("210 of 520 MB", Format.of(210L * 1024 * 1024, 520L * 1024 * 1024))
	}

	@Test
	fun etas() {
		assertEquals("41 s", Format.eta(41.0))
		assertEquals("4 min", Format.eta(250.0))
		assertEquals("1 h 32 min", Format.eta(5520.0))
		assertEquals("2 h", Format.eta(7200.0))
		assertEquals("", Format.eta(-1.0))
	}

	@Test
	fun times() {
		val zone = ZoneOffset.UTC
		val today = LocalDate.of(2026, 12, 9)
		val evening = today.atTime(19, 40).toInstant(zone).toEpochMilli()
		assertEquals("19:40", Format.time(evening, zone, today))
		assertEquals("Dec 7, 14:20", Format.time(LocalDate.of(2026, 12, 7).atTime(14, 20).toInstant(zone).toEpochMilli(), zone, today))
		assertEquals(1_700_000_000_000L, Format.millis(1_700_000_000.0))
		assertEquals(1_700_000_000_000L, Format.millis(1_700_000_000_000.0))
	}

	@Test
	fun torrents() {
		assertTrue(Format.isTorrent("magnet:?xt=urn:btih:9f3c&dn=debian"))
		assertTrue(Format.isTorrent("https://example.org/a/debian.torrent"))
		assertFalse(Format.isTorrent("https://example.org/a/debian.iso"))
		assertEquals("debian 13", Format.torrentName("magnet:?xt=urn:btih:9f3c&dn=debian+13"))
		assertEquals("~/Pictures", Format.short("/home/pj/Pictures", "/home/pj"))
		assertEquals("/etc", Format.short("/etc", "/home/pj"))
	}
}

class ModelTest {
	@Test
	fun library() {
		val library = Library.of(parseJson("""{"home":"/home/pj","favorites":[{"path":"/home/pj/Work/Kunden","name":"Kunden","dir":true,"favorite":true,"tags":[]}],
			"recent":[{"path":"/home/pj/Pictures/s.png","at":1765300000000}],"tags":[{"id":"t1","name":"Taxes","color":"danger","count":12}],
			"collections":[{"id":"c1","name":"Course","count":5}]}"""))!!
		assertEquals(4, library.places.size)
		assertEquals("/home/pj/Downloads", library.places[1].path)
		assertEquals("Kunden", library.favorites[0].name)
		assertEquals(Kind.Folder, library.favorites[0].kind)
		assertEquals("s.png", library.recent[0].name)
		assertEquals(Kind.Image, library.recent[0].kind)
		assertEquals(12, library.tags[0].count)
		assertNull(Library.of(parseJson("null")))
		val placed = Library.of(parseJson("""{"home":"/home/pj","places":[{"name":"Bilder","path":"/home/pj/Bilder","icon":"picture"}]}"""))!!
		assertEquals("image_outline", placed.places.single().icon)
	}

	@Test
	fun entries() {
		val entry = Entry.of(parseJson("""{"name":"alps-01.jpg","path":"/home/pj/Pictures/alps-01.jpg","size":3984588,"mtime":1765117200,"tags":["t1"],"collections":["c1"]}"""))!!
		assertEquals("/home/pj/Pictures", entry.parent)
		assertEquals(1_765_117_200_000L, entry.mtime)
		assertEquals(listOf("c1"), entry.collections)
		assertEquals(Kind.Pdf, Kind.of("scan.pdf", ""))
		assertEquals(Kind.Archive, Kind.of("raw.zip", ""))
		assertEquals(Kind.Disc, Kind.of("arch.iso", ""))
		assertEquals(Kind.Video, Kind.of("x", "video/mp4"))
	}

	@Test
	fun downloadsAndTorrents() {
		val downloads = Downloads.of(parseJson("""{"connected":true,"speed":1000,"items":[
			{"key":"firefox/1","name":"a.iso","state":"running","received":50,"total":100,"source":"firefox"},
			{"key":"torrent/abc","name":"b","state":"running","source":"torrent"},
			{"key":"firefox/2","name":"c.zip","state":"done"}]}"""))!!
		assertEquals(2, downloads.running.size)
		assertEquals(0.5f, downloads.items[0].fraction)
		assertFalse(downloads.items[0].torrent)
		assertTrue(downloads.items[1].torrent)
		assertTrue(Download.of(parseJson("""{"key":"torrent/x"}""")).torrent)
		val torrents = Torrents.of(parseJson("""{"down":5,"up":1,"torrents":[{"hash":"h","name":"debian","phase":"seeding","ratio":1.4,"size":-1}]}"""))!!
		assertTrue(torrents.list[0].seeding)
		assertTrue(torrents.list[0].finished)
		assertEquals(-1L, torrents.list[0].size)
	}

	@Test
	fun shelves() {
		val shelves = Shelves.of(parseJson("""{"shelves":[{"id":3,"name":"Shelf","items":[
			{"id":1,"kind":"file","name":"offer.pdf","path":"/home/pj/offer.pdf"},
			{"id":2,"kind":"link","url":"https://www.github.com/x"},
			{"id":"t","kind":"text","text":"IBAN DE12\nmore"}]}],"recent":[{"id":4,"name":"Course","count":5}]}"""))!!
		val items = shelves.open[0].items
		assertEquals("3", shelves.open[0].id)
		assertEquals("offer.pdf", items[0].label)
		assertEquals("github.com", items[1].label)
		assertEquals("IBAN DE12", items[2].label)
		assertEquals(JsonPrimitive(3L), idArg("3"))
		assertEquals(JsonPrimitive("t"), idArg("t"))
		assertEquals("Course", shelves.closed[0].name)
	}

	@Test
	fun summary() {
		val downloads = Downloads(true, 2048.0, listOf(Download("k", "a.iso", "", "", "", "running", 62, 100, 2048.0, 41.0, "", "firefox", 0, 0)))
		val summary = Summary.of(downloads)
		assertEquals("a.iso", summary.name)
		assertEquals(Summary.of(summary.json()).copy(at = summary.at), summary)
	}
}

class TransfersTest {
	private val pcs = listOf(
		PcState("a", "cogi", "pc", true, false, emptyMap(), 0.0),
		PcState("b", "iseeu", "laptop", false, null, emptyMap(), 0.0),
	)

	@Test
	fun choosing() {
		assertEquals("b", Repo.choose("b", pcs)?.id)
		assertEquals("a", Repo.choose("", pcs)?.id)
		assertEquals("a", Repo.choose("gone", pcs)?.id)
		assertNull(Repo.choose("", emptyList()))
	}

	@Test
	fun oneTransferToldByBothEnds() {
		val cogi = PcsView.of(parseJson("""{"name":"cogi","devices":[{"id":"d1","name":"iseeu"}],"transfers":[],
			"recent":[{"transfer":"7","id":"d1","name":"iseeu","direction":"out","label":"Photos Dec","count":84,"at":1765300000000}]}"""))!!
		val iseeu = PcsView.of(parseJson("""{"name":"iseeu","devices":[{"id":"d2","name":"cogi"}],"transfers":[],
			"recent":[{"transfer":"3","id":"d2","name":"cogi","direction":"in","label":"Photos Dec","count":84,"at":1765300030000,"paths":["/home/pj/Downloads/Photos Dec"]}]}"""))!!
		val phone = listOf(Move("m", "scan.pdf", "Phone", "cogi", 10, at = 1765300100000, state = Move.DONE))
		val lines = Repo.recent(mapOf("a" to cogi, "b" to iseeu), mapOf("a" to "cogi", "b" to "iseeu"), phone)
		assertEquals(listOf("scan.pdf", "Photos Dec"), lines.map { it.label })
		assertEquals("cogi", lines[1].from)
		assertEquals("iseeu", lines[1].to)
		// the receiving end's line, which knows where the files are
		assertEquals("/home/pj/Downloads/Photos Dec", lines[1].path)
		assertEquals("b", lines[1].pc)
	}

	@Test
	fun runningTransfersOfAPc() {
		val view = PcsView.of(parseJson("""{"name":"cogi","devices":[{"id":"d1","name":"iseeu","connected":true}],
			"transfers":[{"transfer":1,"id":"d1","direction":"out","count":84,"files":39,"size":2400,"done":1100,"name":"x.jpg","label":"Photos Dec"}]}"""))!!
		val running = view.running.single()
		assertEquals("iseeu", running.peerName)
		assertEquals("Photos Dec", running.label)
		assertEquals("1", running.id)
		assertTrue(view.devices.single().connected)
	}

	@Test
	fun keepsTheNewest() {
		var list = emptyList<Move>()
		repeat(40) { list = Transfers.merge(list, Move("m$it", "f$it", "cogi", "Phone", 1)) }
		assertEquals(Transfers.KEEP, list.size)
		assertEquals("m39", list.first().id)
		list = Transfers.merge(list, Move("m39", "again", "cogi", "Phone", 1))
		assertEquals(Transfers.KEEP, list.size)
		assertEquals("again", list.first().label)
		val back = Move.of(list.first().json())
		assertEquals("again", back.label)
		assertEquals(Move.RUNNING, back.state)
	}
}

class LayoutsTest {
	@Test
	fun `a folder of pictures shows as thumbnails, documents as a list`() {
		org.junit.Assert.assertTrue(dev.pshell.files.data.Layouts.media(listOf(dev.pshell.files.data.Kind.Image, dev.pshell.files.data.Kind.Image, dev.pshell.files.data.Kind.Pdf)))
		org.junit.Assert.assertFalse(dev.pshell.files.data.Layouts.media(listOf(dev.pshell.files.data.Kind.Pdf, dev.pshell.files.data.Kind.Image)))
		org.junit.Assert.assertFalse(dev.pshell.files.data.Layouts.media(emptyList()))
	}
}

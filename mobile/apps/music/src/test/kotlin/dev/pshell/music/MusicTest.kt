package dev.pshell.music

import dev.pshell.lib.core.parseJson
import dev.pshell.music.data.Grouping
import dev.pshell.music.data.Handover
import dev.pshell.music.data.Keep
import dev.pshell.music.data.Kept
import dev.pshell.music.data.Library
import dev.pshell.music.data.Line
import dev.pshell.music.data.Lrc
import dev.pshell.music.data.OfflineSet
import dev.pshell.music.data.PcPlay
import dev.pshell.music.data.Playlist
import dev.pshell.music.data.Song
import dev.pshell.music.data.Words
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTest {
	private fun song(path: String, title: String, artist: String = "A", album: String = "X", albumArtist: String = "", track: Int = 0, disc: Int = 0, year: Int = 0, cover: Boolean = false, size: Long = 100, mtime: Double = 10.0) =
		Song(path, title, artist, albumArtist, album, track, disc, year, "", 60.0, cover, false, size, mtime).let { it.copy(albumId = Grouping.albumId(it)) }

	// ── library model and grouping (music.py's rules) ─────────────────────
	@Test
	fun idsAreThePcs() {
		// scripts/sync/test_music.py and nas/server/tests/test_units.py hold the same values
		assertEquals("f:2e3a6d803a3d850e", Grouping.foundId("Night Drive", "The Motels"))
		assertEquals(Grouping.foundId("Night Drive", "The Motels"), Grouping.foundId(" night drive ", "the motels"))
		assertEquals("bc216bba9a1e", Grouping.albumId(song("/Songs/Blue Hour/x.mp3", "x", albumArtist = "Aurora Lane", album = "Blue Hour")))
		assertEquals("b345c4023c46", Grouping.albumId(song("/Songs/Hits A/01.mp3", "One", album = "Greatest Hits")))
		assertEquals("Untitled Take", Grouping.titleOfName("/a/03 - Untitled Take.flac"))
		assertEquals("Intro", Grouping.titleOfName("/a/01. Intro.mp3"))
		assertEquals("2024 Song", Grouping.titleOfName("/a/2024 Song.mp3"))
	}

	@Test
	fun albumsArtistsAndSearch() {
		val songs = listOf(
			song("/S/Blue/02.mp3", "Paper Moon", "Aurora Lane", "Blue Hour", "Aurora Lane", track = 2, year = 2024, cover = true),
			song("/S/Blue/01.mp3", "Morning Static", "Aurora Lane", "Blue Hour", "Aurora Lane", track = 1, year = 2024),
			song("/S/Hits A/01.mp3", "One", "A", "Greatest Hits", track = 1),
			song("/S/Hits B/01.mp3", "Two", "B", "Greatest Hits", track = 1),
			song("/S/Mix/a.mp3", "X", "C", "Mix", track = 1),
			song("/S/Mix/b.mp3", "Y", "D", "Mix", track = 2),
			song("/S/Box/2-1.mp3", "Late", "E", "Box", "E", track = 1, disc = 2),
			song("/S/Box/1-9.mp3", "Early", "E", "Box", "E", track = 9, disc = 1),
		)
		val own = listOf(Song("/Lyrics/.pshell/kiesel/Kiesel.flac", "Kiesel", "Kiesel", album = "Kiesel", albumId = "own:x", own = "s:kiesel", mtime = 5.0))
		val library = Library(songs, own)
		val blue = library.albums.first { it.title == "Blue Hour" }
		assertEquals(listOf("Morning Static", "Paper Moon"), blue.songs.map { it.title })
		assertEquals("/S/Blue/02.mp3", blue.cover)       // the one with its own picture
		assertEquals(2, library.albums.count { it.title == "Greatest Hits" })   // two folders, no album artist
		assertEquals(Grouping.VARIOUS, library.albums.first { it.title == "Mix" }.artist)
		assertEquals(listOf("Early", "Late"), library.albums.first { it.title == "Box" }.songs.map { it.title })
		assertTrue(library.albums.last().own)
		val artists = library.artists.associateBy { it.name }
		assertEquals(2, artists.getValue("Aurora Lane").songs)
		assertEquals(1, artists.getValue("Aurora Lane").albums.size)
		assertFalse("own songs are no artist of the NAS", artists.containsKey("Kiesel"))
		assertEquals(listOf("Paper Moon"), library.search("paper aurora").songs.map { it.title })
		assertEquals(listOf("Blue Hour"), library.search("blue").albums.map { it.title })
		assertEquals(listOf("Kiesel"), library.search("kiesel").songs.map { it.title })
		assertTrue(library.search("  ").empty)
		assertEquals("/S/Blue/02.mp3", library.match("Paper Moon", "Aurora Lane feat. Kim")?.path)
		assertEquals("/S/Blue/02.mp3", library.match("paper moon", "")?.path)
		assertNull(library.match("Paper Moon", "Somebody Else"))
		assertEquals(blue, library.albumOf(songs[0]))
	}

	@Test
	fun libraryFromTheNas() {
		val json = parseJson("""{"songs": [{"path": "/S/a.flac", "title": "A", "artist": "B", "albumartist": "", "album": "C", "track": 3, "disc": 1,
			"year": 2020, "genre": "Pop", "duration": 245.5, "cover": true, "lrc": true, "size": 1234, "mtime": 99.5, "albumId": "abc"}], "version": "1-2"}""")
		val song = Library.of(json).songs.single()
		assertEquals(Song("/S/a.flac", "A", "B", "", "C", 3, 1, 2020, "Pop", 245.5, true, true, 1234, 99.5, "abc"), song)
		assertEquals("4:05", Grouping.clock(245.5))
		assertEquals("1 h 2 min", Grouping.minutes(3720.0))
		assertEquals("41 min", Grouping.minutes(41 * 60.0 + 30))
		assertEquals("98 MB", Grouping.bytes(98L shl 20))
		assertEquals("3.2 GB", Grouping.bytes((3.2 * (1L shl 30)).toLong()))
	}

	// ── lyrics ───────────────────────────────────────────────────────────
	@Test
	fun lrcAsLyricsPyReadsIt() {
		val lines = Lrc.timed("[00:01.5]a\n[00:03.00][00:10.25]chorus <00:03.50>word\n\n[00:05.00]\n[00:06.123]b\nno stamp")
		// scripts/lyrics.py timed() gives the same
		assertEquals(listOf(Line(1.5, "a"), Line(3.0, "chorus word"), Line(5.0, ""), Line(6.12, "b"), Line(10.25, "chorus word")), lines)
		assertEquals(-1, Lrc.index(lines, 0.5))
		assertEquals(0, Lrc.index(lines, 1.5))
		assertEquals(1, Lrc.index(lines, 4.9))
		assertEquals(2, Lrc.index(lines, 5.2))
		assertEquals("chorus word", Lrc.current(lines, 5.2))      // a pause shows the line before
		assertEquals(4, Lrc.index(lines, 400.0))
		val plain = Lrc.words("first\n\n\nsecond\n\n")
		assertFalse(plain.synced)
		assertEquals(listOf(Line(-1.0, "first"), Line(-1.0, ""), Line(-1.0, "second")), plain.lines)
		assertEquals(-1, Lrc.index(plain.lines, 3.0))
		assertEquals(Words.None, Lrc.words(" \n "))
	}

	@Test
	fun ownSongWordsFromRhymes() {
		val timed = parseJson("""[["Verse one", 12.5], ["no time yet", null], ["hook", {"ref": [3]}], ["", 30], ["Verse two", 31]]""")
		val words = Words.ofTimed(timed)
		assertTrue(words.synced)
		assertEquals(listOf(12.5, 12.5, 12.5, 30.0, 31.0), words.lines.map { it.t })
		assertEquals("hook", Lrc.current(words.lines, 13.0))
		assertEquals("Verse two", Lrc.current(words.lines, 40.0))
		assertEquals(Words.None, Words.ofTimed(JsonArray(emptyList())))
		val roundTrip = Words.of(words.json())
		assertEquals(words, roundTrip)
	}

	// ── hand-over ────────────────────────────────────────────────────────
	@Test
	fun positionsAndHandOver() {
		assertEquals(94.0, Handover.position(90.0, 1_000, true, 1.0, 5_000, 245.0), 1e-9)
		assertEquals(90.0, Handover.position(90.0, 1_000, false, 1.0, 5_000, 245.0), 1e-9)
		assertEquals(98.0, Handover.position(90.0, 1_000, true, 2.0, 5_000, 0.0), 1e-9)
		assertEquals(245.0, Handover.position(240.0, 1_000, true, 1.0, 60_000, 245.0), 1e-9)
		assertEquals(90.0, Handover.position(90.0, 9_000, true, 1.0, 5_000, 245.0), 1e-9)  // a clock ahead: not backwards

		val take = Handover.fromPc(parseJson("""{"nas": "/S/b.mp3", "position": 94.3, "queue": ["/S/a.mp3", "/S/b.mp3", "/S/c.mp3"], "index": 1}"""))!!
		assertEquals(Handover.Take("/S/b.mp3", 94.3, listOf("/S/a.mp3", "/S/b.mp3", "/S/c.mp3"), 1), take)
		// the index does not fit (a song twice, a list cut): found by the path
		assertEquals(2, Handover.fromPc(parseJson("""{"nas": "/S/c.mp3", "position": 1, "queue": ["/S/a.mp3", "/S/b.mp3", "/S/c.mp3"], "index": 0}"""))!!.index)
		// the song alone when the queue does not hold it
		assertEquals(listOf("/S/z.mp3"), Handover.fromPc(parseJson("""{"nas": "/S/z.mp3", "position": 1, "queue": ["/S/a.mp3"]}"""))!!.queue)
		assertNull("a browser's video is no NAS song", Handover.fromPc(parseJson("""{"url": "https://youtube.com/watch?v=x", "position": 3}""")))

		val args = Handover.toPc("/S/b.mp3", listOf("/S/a.mp3", "/S/b.mp3"), 1, 94_368)
		assertEquals("/S/b.mp3", args["path"]!!.jsonPrimitive.content)
		assertEquals(94.3, args["start"]!!.jsonPrimitive.content.toDouble(), 1e-9)
		assertEquals(2, (args["list"] as JsonArray).size)
		val long = (0 until 1000).map { "/S/$it.mp3" }
		val window = (Handover.toPc("/S/900.mp3", long, 900, 0)["list"] as JsonArray).map { it.jsonPrimitive.content }
		assertEquals(Handover.MAX_LIST, window.size)
		assertEquals("/S/600.mp3", window.first())
		assertEquals("/S/999.mp3", window.last())
		val early = (Handover.toPc("/S/150.mp3", long, 150, 0)["list"] as JsonArray).map { it.jsonPrimitive.content }
		assertEquals(Handover.MAX_LIST / 4, early.indexOf("/S/150.mp3"))
		assertEquals(listOf("/S/q.mp3"), (Handover.toPc("/S/q.mp3", emptyList(), -1, 0)["list"] as JsonArray).map { it.jsonPrimitive.content })

		fun pc(id: String, playing: Boolean, title: String) = PcPlay(id, id, true, playing, title, "", "", "", 0.0, 0, 0.0, 1.0, "", false, false, false, false, false)
		assertEquals("b", Handover.shown(listOf(pc("a", false, "x"), pc("b", true, "y")))?.pc)
		assertEquals("a", Handover.shown(listOf(pc("a", false, "x"), pc("b", false, "")))?.pc)
		assertNull(PcPlay.of("a", "A", parseJson("""{"has": false}""")))
		assertEquals("/S/b.mp3", PcPlay.of("a", "A", parseJson("""{"has": true, "playing": true, "title": "T", "nas": "/S/b.mp3", "position": 3, "positionAt": 1000, "length": 200, "rate": 1}"""))!!.nas)
	}

	// ── offline ──────────────────────────────────────────────────────────
	@Test
	fun offlineSetFollowsWhatIsKept() {
		val a1 = song("/S/A/1.mp3", "a1", albumArtist = "A", album = "A", track = 1)
		val a2 = song("/S/A/2.mp3", "a2", albumArtist = "A", album = "A", track = 2)
		val b1 = song("/S/B/1.mp3", "b1", albumArtist = "B", album = "B", track = 1)
		val c1 = song("/S/C/1.mp3", "c1", albumArtist = "C", album = "C", track = 1)
		val library = Library(listOf(a1, a2, b1, c1))
		val album = Keep(Keep.Kind.Album, a1.albumId, "A")
		val running = Keep(Keep.Kind.Playlist, "p:run", "Running")
		var lists = listOf(Playlist("p:run", "Running", listOf(b1.path, a1.path)))

		val (wanted, complete) = OfflineSet.wanted(listOf(album, running), library, lists)
		assertTrue(complete)
		assertEquals(listOf(a1.path, a2.path, b1.path), wanted.keys.toList())   // once each, in order
		var have = mapOf<String, Kept>()
		var plan = OfflineSet.plan(wanted, complete, have)
		assertEquals(listOf(a1, a2, b1), plan.fetch)
		assertEquals(300L, plan.bytes)
		have = plan.fetch.associate { it.path to Kept(it.path, "/f/${it.title}", it.size, it.mtime) }
		assertTrue(OfflineSet.plan(wanted, complete, have).fetch.isEmpty())

		// the playlist changed on a PC: c1 comes, b1 goes; a1 stays for the album
		lists = listOf(Playlist("p:run", "Running", listOf(c1.path, a1.path)))
		val next = OfflineSet.wanted(listOf(album, running), library, lists)
		plan = OfflineSet.plan(next.first, next.second, have)
		assertEquals(listOf(c1), plan.fetch)
		assertEquals(listOf(b1.path), plan.drop)

		// a song changed on the NAS: fetched again
		val changed = Library(listOf(a1.copy(size = 999), a2, b1, c1))
		assertEquals(listOf(a1.path), OfflineSet.plan(OfflineSet.wanted(listOf(album), changed, lists).first, true, have).fetch.map { it.path })

		// the library not loaded yet (or a playlist unknown): nothing is let go
		val empty = OfflineSet.wanted(listOf(album, running), Library(), lists)
		assertFalse(empty.second)
		assertTrue(OfflineSet.plan(empty.first, empty.second, have).drop.isEmpty())
		val gone = OfflineSet.wanted(listOf(album, running), library, emptyList())
		assertFalse(gone.second)

		// let go of everything: everything goes
		assertEquals(have.keys.toSet(), OfflineSet.plan(OfflineSet.wanted(emptyList(), library, lists).first, true, have).drop.toSet())
		assertEquals(2 to 2, OfflineSet.progress(listOf(a1, a2), have))
		assertEquals(1 to 2, OfflineSet.progress(listOf(a1, c1), have))
		assertEquals(Keep.list(Keep.json(listOf(album, running))), listOf(album, running))
	}
}

package dev.pshell.rhymes

import dev.pshell.rhymes.audio.Metronome
import dev.pshell.rhymes.audio.TakeMath
import dev.pshell.rhymes.data.B64
import dev.pshell.rhymes.data.BeatWay
import dev.pshell.rhymes.data.FileRef
import dev.pshell.rhymes.data.Library
import dev.pshell.rhymes.data.LineTime
import dev.pshell.rhymes.data.Lyrics
import dev.pshell.rhymes.data.Merge
import dev.pshell.rhymes.data.Records
import dev.pshell.rhymes.data.Remote
import dev.pshell.rhymes.data.TextDoc
import dev.pshell.rhymes.data.Timed
import dev.pshell.rhymes.data.json
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class RhymesTest {
	// ── the words as Automerge text, the same documents as the PCs' ──────────
	@Test
	fun genesisIsThePcsFirstChange() {
		// scripts/sync/textdoc.py genesis("rhymes/song-x").get_heads()
		val doc = TextDoc.genesis("rhymes/song-x", ByteArray(16) { 7 })
		assertEquals(listOf("119ee747f13f8967259d8e9aa8d408b3d2cb996110cfe6aec7e3f01058bc98b8"), doc.heads().map(Records::hex))
	}

	@Test
	fun changesOfThePcApplyAndOursGoBack() {
		// TextDoc("rhymes/song-x", aa…).set_text(…) on the PC, its changes since genesis
		val python = "hW9KgyLWbRcBkwEBEZ7nR/E/iWclnY6aqNQIs9LLmWEQz+aux+PwEFi8mLgQqqqqqqqqqqqqqqqqqqqqqgECAAABELiUvYBx3fHW1p9MMeEUV6oJAQICAhEEEwU0AkICVghXHXACGQEZAQABGAB+AAIXAQAZGQEMFn0mFkYKFkNvbGQgYnJpY2tzIMOpIPCfjqQKbGluZSB0d28KGQA="
		val doc = TextDoc.genesis("rhymes/song-x", ByteArray(16) { 1 })
		assertTrue(doc.apply(B64.decode(python)))
		assertEquals("Cold bricks é 🎤\nline two\n", doc.text())
		val before = doc.heads()
		assertTrue(doc.setText("Cold bricks é 🎤\nthe ñ line two\n"))
		val blob = doc.changesSince(before)
		val other = TextDoc.genesis("rhymes/song-x", ByteArray(16) { 2 })
		other.apply(B64.decode(python))
		other.apply(blob)
		assertEquals("Cold bricks é 🎤\nthe ñ line two\n", other.text())
	}

	@Test
	fun spliceCountsCodePoints() {
		assertEquals(Triple(1, 0, "x"), TextDoc.splice("🎤a", "🎤xa"))
		assertEquals(Triple(1, 1, "b"), TextDoc.splice("🎤a", "🎤b"))
	}

	// ── the records ────────────────────────────────────────────────────────
	private class FakeRemote : Remote {
		val pushed = ArrayList<JsonElement>()
		var page: JsonElement = json(mapOf("records" to emptyList<Any>(), "changes" to emptyList<Any>(), "cursor" to 0, "more" to false))
		override suspend fun pull(since: Long) = page
		override suspend fun push(records: List<Map<String, Any?>>, changes: List<Map<String, Any?>>): JsonElement {
			val body = json(mapOf("records" to records, "changes" to changes))
			pushed += body
			return json(mapOf("records" to emptyList<Any>(), "seqs" to changes.indices.map { it + 1 }))
		}
		override suspend fun document(id: String): JsonElement? = null
	}

	@Test
	fun aSongMadeHereGoesOutWithItsWords() = runBlocking {
		val dir = Files.createTempDirectory("rhymes").toFile()
		val remote = FakeRemote()
		val records = Records(dir, remote, "test", actor = ByteArray(16) { 3 })
		records.setText("s:cold-bricks-ab12", "[Verse]\nCold bricks")
		records.put("s:cold-bricks-ab12", mapOf("folder" to "cold-bricks-ab12", "title" to "Cold Bricks", "_text" to true))
		val sent = remote.pushed.last()
		assertEquals("s:cold-bricks-ab12", sent["records"].list[0]["id"].str)
		assertEquals("cold-bricks-ab12", sent["records"].list[0]["fields"]["folder"].str)
		assertEquals(1, sent["changes"].list.size)
		// the PC's side: genesis + what went out says the words
		val pc = TextDoc.genesis("rhymes/s:cold-bricks-ab12", ByteArray(16) { 9 })
		pc.apply(B64.decode(sent["changes"].list[0]["data"].str))
		assertEquals("[Verse]\nCold bricks", pc.text())
		// nothing new: nothing sent again
		val count = remote.pushed.size
		records.flush()
		assertEquals(count, remote.pushed.size)
		// kept across a restart
		val again = Records(dir, remote, "test", actor = ByteArray(16) { 3 })
		assertEquals("[Verse]\nCold bricks", again.text("s:cold-bricks-ab12"))
	}

	@Test
	fun recordsBecomeTheLibrary() {
		val song = json(mapOf(
			"folder" to "cold-bricks", "title" to "Cold Bricks", "bpm" to 92, "bar" to 4, "key" to mapOf("name" to "A minor", "camelot" to "8A"),
			"timed" to listOf(listOf("[Verse]", null), listOf("Walking where the streetlights fade", 12.0), listOf("Every promise", 15.2)),
			"beat" to mapOf("name" to "beat.mp3", "nas" to "/Lyrics/.pshell/cold-bricks/beat.mp3", "size" to 100),
			"takes" to listOf(mapOf("file" to "a.wav", "name" to "Take 1", "start" to 11.5, "length" to 20, "on" to false, "nas" to "/x", "size" to 9)),
			"_text" to true,
		)) as JsonObject
		val day = json(mapOf("folder" to ".daily/2026-12-08", "title" to "Lantern", "daily" to mapOf("word" to "lantern", "category" to "\$uicideboy\$", "video" to mapOf("id" to "abc")))) as JsonObject
		val library = Library.of(
			mapOf("s:cold-bricks" to song, "d:2026-12-08" to day, "i:1" to json(mapOf("text" to "Paper planes", "created" to 5)) as JsonObject,
				"log:2026-12-07" to json(mapOf("word" to "velvet", "words" to 12)) as JsonObject, "s:gone" to json(mapOf("_deleted" to true)) as JsonObject),
			mapOf("s:cold-bricks" to "[Verse]\nWalking where the streetlights fade\nEvery promise", "d:2026-12-08" to "a lantern"),
		)
		val bricks = library.byId.getValue("s:cold-bricks")
		assertEquals("8A", bricks.camelot)
		assertEquals(listOf(null, LineTime.At(12.0), LineTime.At(15.2)), bricks.times)
		assertEquals(false, bricks.takes[0].on)
		assertEquals("/Lyrics/.pshell/cold-bricks/beat.mp3", bricks.beat?.nas)
		assertEquals("lantern", library.today?.day?.word)
		assertEquals(1, library.songs.size)
		assertEquals(2, library.streak(java.time.LocalDate.parse("2026-12-08")))
		assertTrue(Lyrics.used("a Lanterns glow", "lantern"))
	}

	// ── line starts that survive merged words ──────────────────────────────
	@Test
	fun timesFollowTheirLines() {
		val timed = listOf("a" to LineTime.At(1.0), "b" to LineTime.At(2.0), "c" to null)
		assertEquals(listOf(null, LineTime.At(1.0), LineTime.At(2.0), null), Timed.align(timed, listOf("new", "a", "b", "c")))
		assertEquals(listOf(LineTime.At(1.0), null), Timed.align(timed, listOf("a", "x")))
	}

	@Test
	fun anEditHereCarriesTheTimes() {
		val times = listOf(LineTime.At(1.0), LineTime.At(2.0), LineTime.At(3.0))
		// a word fixed in the middle line
		assertEquals(times, Timed.carry(listOf("a", "bb", "c"), times, listOf("a", "b", "c")))
		// a line cut in two: the first half keeps it
		assertEquals(listOf(LineTime.At(1.0), LineTime.At(2.0), null, LineTime.At(3.0)), Timed.carry(listOf("a", "b b", "c"), times, listOf("a", "b", "b", "c")))
		// a line taken out
		assertEquals(listOf(LineTime.At(1.0), LineTime.At(3.0)), Timed.carry(listOf("a", "b", "c"), times, listOf("a", "c")))
	}

	@Test
	fun bothEditsAreKept() {
		assertEquals("Zabc X", Merge.three("abc ", "abc X", "Zabc "))
		assertEquals("one two\nthree four", Merge.three("one\nthree", "one two\nthree", "one\nthree four"))
		// the same place: theirs stays, ours goes in
		assertTrue(Merge.three("abc", "aXc", "aYc").contains("Y"))
		assertEquals(4, Merge.cursor("abc", "Zabc", 3))
	}

	@Test
	fun hooksRepeatUnderTheirHeading() {
		val lines = listOf("[Hook]", "one", "two", "[Verse]", "x", "[Hook]")
		assertEquals(listOf(1, 2), Lyrics.repeated(lines, 5))
		val marks = Lyrics.marks(lines, listOf(null, LineTime.At(1.0), LineTime.At(2.0), null, LineTime.At(3.0), LineTime.Ref(listOf(9.0, null))))
		assertEquals(listOf(1.0 to 1, 2.0 to 2, 3.0 to 4, 9.0 to 1), marks.map { it.t to it.shows })
	}

	@Test
	fun folderNamesAreSafeAndUnique() {
		val picks = ArrayDeque(listOf("aaaa", "bbbb"))
		val name = Lyrics.folder("Über Cold Bricks!", setOf("ber-cold-bricks-aaaa")) { picks.removeFirst() }
		assertEquals("ber-cold-bricks-bbbb", name)
		assertTrue(Regex("^[A-Za-z0-9_.:-]{1,80}$").matches("s:$name"))
	}

	// ── the take's place in the beat ───────────────────────────────────────
	@Test
	fun takeLatency() {
		assertEquals(2.087, TakeMath.countIn(115.0, 4), 0.001)
		assertEquals(9.913, TakeMath.from(12.0, TakeMath.countIn(115.0, 4)), 0.001)
		assertEquals(0.0, TakeMath.from(1.0, 2.0), 0.0)
		// the beat began 0.12 s after the recording; what was heard came 30 ms late
		assertEquals(9.913 - 0.12 - 0.03, TakeMath.start(9.913, 1_000_000_000L, 1_120_000_000L, 30.0), 0.0005)
		assertEquals(4, TakeMath.counting(10.0, 12.0, 120.0))
		assertEquals(0, TakeMath.counting(12.0, 12.0, 120.0))
	}

	@Test
	fun barsAndTaps() {
		assertEquals(listOf(0.5, 2.5, 4.5), Metronome.bars(5.0, 120.0, 0.5, 4))
		assertTrue(Metronome.accent(4, 4))
		assertEquals(120.0, Metronome.tapped(listOf(0L, 500L, 1000L, 1500L))!!, 0.01)
		assertNull(Metronome.tapped(listOf(0L, 500L)))
	}

	@Test
	fun barAndBeatCounter() {
		// 120 BPM from 0.5 s: a beat every half second, four to the bar
		assertEquals("1.1", Metronome.counter(0.5, 120.0, 0.5, 4))
		assertEquals("1.4", Metronome.counter(2.4, 120.0, 0.5, 4))
		assertEquals("2.1", Metronome.counter(2.5, 120.0, 0.5, 4))
		assertEquals("3.2", Metronome.counter(5.0, 120.0, 0.5, 4))
		assertEquals("", Metronome.counter(0.2, 120.0, 0.5, 4))
		assertEquals("", Metronome.counter(3.0, 0.0, 0.0, 4))
	}

	@Test
	fun whereTheBeatComesFrom() {
		// the record as the PCs wrote it while their NAS client was broken: a name and a size, no path on the NAS
		val pending = FileRef("beat.mp3", "", 3255124)
		val ready = FileRef("beat.mp3", "/Lyrics/.pshell/untitled/beat.mp3", 3255124)
		assertEquals(BeatWay.Missing(BeatWay.NOT_ON_NAS), BeatWay.of(pending, null, null))
		assertEquals(BeatWay.Here("beat.mp3"), BeatWay.of(pending, null, 3255124))
		assertEquals(BeatWay.Nas("/Lyrics/.pshell/untitled/beat.mp3", "beat.mp3"), BeatWay.of(ready, null, null))
		// a copy cut short is fetched again
		assertEquals(BeatWay.Nas("/Lyrics/.pshell/untitled/beat.mp3", "beat.mp3"), BeatWay.of(ready, null, 1000))
		// a day without a kept beat: its video through core
		assertEquals(BeatWay.Stream("-nqQNqtwDUU"), BeatWay.of(null, "-nqQNqtwDUU", null))
		assertEquals(BeatWay.Missing(BeatWay.NO_BEAT), BeatWay.of(null, "", null))
	}
}

class SectionStripTest {
	@Test
	fun `a song's sections in order, numbers dropped`() {
		org.junit.Assert.assertEquals(listOf("verse", "hook", "verse", "hook"), dev.pshell.rhymes.ui.sectionStrip("[Verse 1]\nline\n[Hook]\nline\n[Verse 2]\n[Hook]"))
		org.junit.Assert.assertEquals(emptyList<String>(), dev.pshell.rhymes.ui.sectionStrip("just lines\nno heads"))
	}
}

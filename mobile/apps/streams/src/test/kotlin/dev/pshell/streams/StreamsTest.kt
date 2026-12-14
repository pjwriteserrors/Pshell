package dev.pshell.streams

import dev.pshell.lib.core.parseJson
import dev.pshell.streams.data.Continue
import dev.pshell.streams.data.Format
import dev.pshell.streams.data.Ordering
import dev.pshell.streams.data.Playback
import dev.pshell.streams.data.Progress
import dev.pshell.streams.data.Segment
import dev.pshell.streams.data.Snapshot
import dev.pshell.streams.data.Tonight
import dev.pshell.streams.data.Week
import dev.pshell.streams.widget.Notify
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class StreamsTest {
	private val zone = ZoneId.of("Europe/Berlin")

	// Tuesday, December 8 2026, 20:14 in Berlin
	private val now = Instant.parse("2026-12-08T19:14:00Z")
	private val monday = Instant.parse("2026-12-06T23:00:00Z").epochSecond

	private fun records(vararg extra: Pair<String, String>): Map<String, JsonElement> {
		val base = mapOf(
			"pc" to """{"at": ${now.epochSecond}, "sponsorBlock": true, "autoNext": true}""",
			"ch:yt:a" to """{"name": "Rewinside", "kind": "youtube", "ref": "UCa", "favorite": true, "notify": "live", "avatar": "https://yt3/a.jpg"}""",
			"ch:tw:g" to """{"name": "Gronkh", "kind": "twitch", "ref": "gronkh", "favorite": true, "notify": "live"}""",
			"se:s1" to """{"name": "Horror Minecraft", "sources": ["yt:a"], "channels": ["Rewinside"], "status": "active", "notify": "all", "created": 1, "lastWatched": 5, "rule": {"title": ["Horror Minecraft"], "not": ["Reaction"]}}""",
			// two parts, the second first: the order comes from n
			"ep:s1:1" to """{"items": [{"i": "ep3xxxxxxxx", "n": 3, "e": 15, "t": "Das Ende", "d": 1862, "p": ${now.epochSecond - 3 * 3600}, "th": "", "nw": 1}]}""",
			"ep:s1:0" to """{"items": [{"i": "ep1xxxxxxxx", "n": 1, "e": 13, "t": "Stille", "d": 1664, "p": 1000, "th": "https://x/1.jpg"}, {"i": "ep2xxxxxxxx", "n": 2, "e": 14, "t": "Etwas im Schacht", "d": 1450, "p": 2000}]}""",
			"w:ep1xxxxxxxx" to """{"pos": 1664, "dur": 1664, "watched": true, "at": 100}""",
			"w:ep2xxxxxxxx" to """{"pos": 550, "dur": 1450, "watched": false, "at": 200}""",
			"live" to """{"items": [{"source": "tw:g", "name": "Gronkh", "title": "Elden Ring", "viewers": 12400, "started": ${now.epochSecond - 600}, "favorite": true, "platform": "twitch"}]}""",
			"plan" to """{"monday": $monday, "items": [
				{"source": "tw:p", "name": "Papaplatte", "starts": ${now.epochSecond - 4 * 3600}, "ends": ${now.epochSecond - 600}, "sure": true, "past": true, "missed": true},
				{"source": "tw:g", "name": "Gronkh", "starts": ${now.epochSecond - 6000}, "sure": true, "live": true},
				{"source": "tw:s", "name": "PietSmiet", "starts": ${now.epochSecond + 2760}, "title": "Pen & Paper", "sure": true},
				{"source": "yt:a", "name": "Rewinside", "starts": ${now.epochSecond + 86400}, "sure": false}
			]}""",
			"tonight" to """{"minutes": 120, "items": [{"id": "ep2xxxxxxxx", "series": "s1", "seriesName": "Horror Minecraft", "n": 2, "seconds": 900, "recap": 100}, {"id": "ep3xxxxxxxx", "series": "s1", "seriesName": "Horror Minecraft", "n": 3, "seconds": 1862}]}""",
			"mk:ep3xxxxxxxx" to """{"intro": [3, 33], "silences": [[100, 104], [7, 3]]}""",
			"feed:0" to """{"items": [{"i": "feedvideo01", "t": "Minecraft aber verflucht", "s": "yt:a", "d": 1120, "p": 5000, "wl": 0}]}""",
			"maybe" to """{"items": [{"series": "s1", "seriesName": "Horror Minecraft", "video": "feedvideo01", "title": "Minecraft aber verflucht", "why": "Description", "hit": {"before": "…ein bisschen", "word": "Horror Minecraft", "after": "mit neuen Mods…"}}]}""",
		)
		return (base + extra.toMap()).mapValues { parseJson(it.value) }
	}

	@Test
	fun parsesTheRecords() {
		val snapshot = Snapshot.of(records())
		val series = snapshot.seriesById.getValue("s1")
		assertEquals(listOf("ep1xxxxxxxx", "ep2xxxxxxxx", "ep3xxxxxxxx"), series.episodes.map { it.id })
		assertEquals("https://x/1.jpg", series.episodes[0].picture)
		assertEquals("https://i.ytimg.com/vi/ep2xxxxxxxx/mqdefault.jpg", series.episodes[1].picture)
		assertEquals("Ep. 15", Format.episode(series.episodes[2]))
		assertEquals(listOf("Reaction"), series.rule.not)
		assertTrue(series.rule.noShorts)
		assertEquals(listOf("Gronkh", "Rewinside"), snapshot.channels.map { it.name })
		assertEquals(3.0..33.0, snapshot.marks.getValue("ep3xxxxxxxx").intro)
		// a broken stretch is dropped
		assertEquals(1, snapshot.marks.getValue("ep3xxxxxxxx").silences.size)
		assertEquals("Horror Minecraft", snapshot.maybe[0].hit?.word)
		assertTrue(snapshot.settings.autoNext)
		assertEquals(Snapshot.Empty, Snapshot.of(emptyMap()).copy())
	}

	@Test
	fun nextUpFollowsEveryDevice() {
		val snapshot = Snapshot.of(records())
		val series = snapshot.seriesById.getValue("s1")
		assertEquals("ep2xxxxxxxx", Ordering.nextUp(series, snapshot.progress)?.id)
		// watched on the phone: the next one
		val phone = snapshot.progress + ("ep2xxxxxxxx" to Progress(1400.0, 1450.0, true, 300.0))
		assertEquals("ep3xxxxxxxx", Ordering.nextUp(series, phone)?.id)
		assertEquals("ep3xxxxxxxx", Ordering.after(series, "ep1xxxxxxxx", phone)?.id)
		assertNull(Ordering.after(series, "ep3xxxxxxxx", phone))
		val begun = Continue.of(snapshot)
		assertEquals(listOf("ep2xxxxxxxx"), begun.map { it.video })
		assertEquals("Horror Minecraft · Ep. 14", begun[0].title)
	}

	@Test
	fun progressMerges() {
		val pc = Progress(100.0, 1000.0, false, 50.0)
		val phone = Progress(400.0, 1000.0, false, 60.0)
		assertEquals(phone, Progress.newer(pc, phone))
		assertEquals(phone, Progress.newer(phone, pc))
		assertEquals(pc, Progress.newer(pc, null))
		// the same moment: the one further along
		assertEquals(phone, Progress.newer(pc.copy(at = 60.0), phone))
		// 90 % is watched, and once watched it stays so while it plays again
		assertTrue(Progress.at(910.0, 1000.0, 70.0, null).watched)
		assertFalse(Progress.at(500.0, 1000.0, 70.0, null).watched)
		assertTrue(Progress.at(10.0, 1000.0, 70.0, Progress(0.0, 1000.0, true, 1.0)).watched)
		assertEquals(0.4, phone.fraction, 1e-9)
	}

	@Test
	fun theWeek() {
		val snapshot = Snapshot.of(records())
		val days = Week.of(snapshot.plan, now, zone)
		assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), days.map { Format.weekday(it.date) })
		assertEquals(listOf(7, 8, 9, 10, 11, 12, 13), days.map { it.date.dayOfMonth })
		assertEquals(1, Week.initial(days))
		assertTrue(days[0].past && !days[1].past && days[1].today)
		assertEquals(listOf("Papaplatte", "Gronkh", "PietSmiet"), days[1].slots.map { it.name })
		assertTrue(days[1].slots[0].missed)
		assertEquals(listOf("Rewinside"), days[2].slots.map { it.name })
		assertFalse(days[2].slots[0].sure)
		assertEquals("21:00", Format.time(days[1].slots[2].starts, zone))
		// the widget: running first, then what comes
		assertEquals(listOf("Gronkh", "PietSmiet", "Rewinside"), Week.upcoming(snapshot.plan, now.epochSecond.toDouble()).map { it.name })
		val fresh = Week.newEpisodes(snapshot.series, now, zone)
		assertEquals(listOf("ep3xxxxxxxx"), fresh.map { it.second.id })
	}

	@Test
	fun tonightKeepsThePhonesOrder() {
		val today = Format.today(now, zone)
		val snapshot = Snapshot.of(records())
		assertEquals(listOf("ep2xxxxxxxx", "ep3xxxxxxxx"), Tonight.of(snapshot, today).map { it.id })
		val ordered = Snapshot.of(records("tn:order" to """{"day": "$today", "items": ["ep3xxxxxxxx", "ep2xxxxxxxx"]}"""))
		assertEquals(listOf("ep3xxxxxxxx", "ep2xxxxxxxx"), Tonight.of(ordered, today).map { it.id })
		// yesterday's order is gone
		assertEquals(listOf("ep2xxxxxxxx", "ep3xxxxxxxx"), Tonight.of(ordered, "2026-12-07").map { it.id })
		assertEquals(listOf("b", "a", "c"), Tonight.move(listOf("a", "b", "c"), 1, 0))
		assertEquals(listOf("a", "b", "c"), Tonight.move(listOf("a", "b", "c"), 5, 0))
		// the next of the list, then the evening ends
		assertEquals("ep3xxxxxxxx", Playback.next(snapshot, "ep2xxxxxxxx", today))
		assertNull(Playback.next(snapshot, "ep3xxxxxxxx", today))
		// not on the list: the next episode of its series
		assertEquals("ep2xxxxxxxx", Playback.next(snapshot, "ep1xxxxxxxx", today))
	}

	@Test
	fun playerDecisions() {
		assertEquals(0.0, Playback.start(null, null), 0.0)
		assertEquals(547.0, Playback.start(Progress(550.0, 1450.0, false, 1.0), null), 0.0)
		assertEquals(0.0, Playback.start(Progress(1400.0, 1450.0, false, 1.0), null), 0.0)
		assertEquals(0.0, Playback.start(Progress(500.0, 1450.0, true, 1.0), null), 0.0)
		assertEquals(61.5, Playback.start(Progress(500.0, 1450.0, false, 1.0), 61.5), 0.0)
		val segments = listOf(Segment(10.0, 40.0, "sponsor"), Segment(0.0, 8.0, "intro"))
		val done = HashSet<Segment>()
		assertEquals(40.0, Playback.skip(12.0, segments, done)!!, 0.0)
		// jumped back into it: it plays
		assertNull(Playback.skip(12.0, segments, done))
		assertNull(Playback.skip(3.0, segments, HashSet()))
		val snapshot = Snapshot.of(records())
		assertEquals(3.0..33.0, Playback.intro(snapshot.marks["ep3xxxxxxxx"], segments))
		assertEquals(0.0..8.0, Playback.intro(null, segments))
		assertTrue(Playback.silent(101.0, snapshot.marks["ep3xxxxxxxx"]))
		assertFalse(Playback.silent(105.0, snapshot.marks["ep3xxxxxxxx"]))
	}

	@Test
	fun notifications() {
		val snapshot = Snapshot.of(records())
		val tells = Notify.fresh(snapshot, (now.epochSecond - 86400).toDouble(), emptySet())
		assertEquals(listOf("ep:ep3xxxxxxxx", "live:tw:g:${now.epochSecond - 600}"), tells.map { it.key })
		assertEquals("Horror Minecraft · Ep. 15", tells[0].title)
		assertEquals("Gronkh is live", tells[1].title)
		// told once
		assertTrue(Notify.fresh(snapshot, (now.epochSecond - 86400).toDouble(), tells.map { it.key }.toSet()).isEmpty())
		// core sees a favourite live the PC's list does not know yet
		val quiet = Snapshot.of(records("live" to """{"items": []}"""))
		assertEquals(listOf("live:tw:g:core"), Notify.fresh(quiet, now.epochSecond.toDouble(), emptySet(), setOf("gronkh")).map { it.key })
		assertTrue(Notify.fresh(quiet, now.epochSecond.toDouble(), emptySet(), setOf("gronkh"), setOf("gronkh")).isEmpty())
	}

	@Test
	fun formats() {
		assertEquals("31:02", Format.clock(1862.0))
		assertEquals("1:02:44", Format.clock(3764.0))
		assertEquals("12.4k", Format.viewers(12400))
		assertEquals("21k", Format.viewers(21000))
		assertEquals("3.1k", Format.viewers(3100))
		assertEquals("15 min left", Format.left(Progress(550.0, 1450.0, false, 1.0), 1450.0))
		assertEquals("3 h 40", Format.span(13200.0))
		assertEquals("yesterday", Format.day((now.epochSecond - 86400).toDouble(), now, zone))
		assertEquals("Dec 2", Format.day(Instant.parse("2026-12-02T12:00:00Z").epochSecond.toDouble(), now, zone))
		assertEquals("Today 17:00", Format.day(Instant.parse("2026-12-08T16:00:00Z").epochSecond.toDouble(), now, zone, withTime = true))
	}
}

class PauseMenuTest {
	private fun episode(id: String, n: Int) = dev.pshell.streams.data.Episode(id, n, n, id, 600.0, 0.0, "", false, false)

	@Test
	fun `previous and next follow the series order, watched or not`() {
		val series = dev.pshell.streams.data.Series.of("s", null, listOf(episode("c", 3), episode("a", 1), episode("b", 2)))
		assertEquals("a", dev.pshell.streams.data.Playback.neighbour(series, "b", -1)?.id)
		assertEquals("c", dev.pshell.streams.data.Playback.neighbour(series, "b", 1)?.id)
		assertEquals(null, dev.pshell.streams.data.Playback.neighbour(series, "c", 1))
		assertEquals(null, dev.pshell.streams.data.Playback.neighbour(series, "x", 1))
	}

	@Test
	fun `speed and sleep go round`() {
		assertEquals(1.25f, dev.pshell.streams.data.Playback.nextSpeed(1f))
		assertEquals(1f, dev.pshell.streams.data.Playback.nextSpeed(0.75f))
		assertEquals(15, dev.pshell.streams.data.Playback.nextSleep(0))
		assertEquals(dev.pshell.streams.data.Playback.END, dev.pshell.streams.data.Playback.nextSleep(60))
		assertEquals(0, dev.pshell.streams.data.Playback.nextSleep(dev.pshell.streams.data.Playback.END))
	}
}

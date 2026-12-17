package dev.pshell.games

import dev.pshell.games.data.Format
import dev.pshell.games.data.FreeGame
import dev.pshell.games.data.Game
import dev.pshell.games.data.Launch
import dev.pshell.games.data.Library
import dev.pshell.games.data.Live
import dev.pshell.games.data.Pic
import dev.pshell.games.data.Pictures
import dev.pshell.games.data.Session
import dev.pshell.games.data.Share
import dev.pshell.games.data.Stats
import dev.pshell.games.data.Stop
import dev.pshell.games.data.Tells
import dev.pshell.games.data.Wish
import dev.pshell.lib.core.parseJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

private fun records(text: String): Map<String, JsonObject> = (parseJson(text) as JsonObject).mapValues { it.value as JsonObject }

class LibraryTest {
	private val sync = records(
		"""{
		"pc:iseeu": {"name": "iseeu", "kind": "pc", "at": 10, "steam": true, "partydeck": true, "count": 2},
		"pc:cogi": {"name": "cogi", "kind": "laptop", "count": 1},
		"g:iseeu:steam:1245620": {"pc": "iseeu", "id": "steam:1245620", "name": "ELDEN RING", "kind": "steam", "appid": "1245620",
			"cover": "https://cdn/c.jpg", "art": ["cover", "hero"], "playtime": 8880, "last": 100, "coop": ["online"],
			"sessions": [[10, 70, ""], [100, 200, "PJ's A55"], ["x", 1]],
			"guides": [{"url": "https://eldenring.wiki.fextralife.com/", "title": "Wiki", "host": "fextralife"}, {"url": "file:///x"}]},
		"g:iseeu:custom:ab": {"pc": "iseeu", "id": "custom:ab", "name": "Tiny Glade", "kind": "custom", "runner": "proton:GE", "hidden": true, "last": 300},
		"g:cogi:steam:2": {"pc": "cogi", "id": "steam:2", "name": "Hades II", "kind": "steam", "last": 50, "installed": false}
		}""",
	)

	@Test
	fun `records become PCs and games, newest first`() {
		val library = Library.of(sync)
		assertEquals(listOf("cogi", "iseeu"), library.pcs.map { it.name })
		assertTrue(library.pc("ISEEU")!!.partydeck)
		assertEquals(listOf("custom:ab", "steam:1245620", "steam:2"), library.games.map { it.id })
		val elden = library.game("iseeu/steam:1245620")!!
		assertEquals(listOf(Session(10, 70, ""), Session(100, 200, "PJ's A55")), elden.sessions)
		assertEquals(1, elden.guides.size)
		assertTrue(elden.party)
		assertEquals("Steam", elden.store)
		assertEquals("https://store.steampowered.com/app/1245620/", elden.storeUrl)
		// hidden ones are not in a PC's library
		assertEquals(listOf("steam:1245620"), library.of("iseeu").map { it.id })
		assertFalse(library.game("cogi/steam:2")!!.installed)
		assertEquals("Proton", library.game("iseeu/custom:ab")!!.store)
	}

	@Test
	fun `a PC's own answer wins over the sync's records of that PC`() {
		val live = mapOf("iseeu" to (parseJson("""{"pc:iseeu": {"name": "iseeu"}, "g:iseeu:steam:9": {"pc": "iseeu", "id": "steam:9", "name": "New"}}""") as JsonObject))
		val library = Library.of(sync, live)
		assertEquals(setOf("steam:9", "steam:2"), library.games.map { it.id }.toSet())
	}

	@Test
	fun `a cover goes on to the next way when one fails`() {
		val small = java.util.Base64.getEncoder().encodeToString(ByteArray(300) { it.toByte() })
		val records = records(
			"""{
			"g:iseeu:steam:3527290": {"pc": "iseeu", "id": "steam:3527290", "name": "PEAK", "kind": "steam",
				"cover": "https://cdn/c.jpg", "hero": "https://cdn/h.jpg", "header": "https://cdn/head.jpg", "art": ["cover", "header", "hero"]},
			"g:iseeu:custom:de": {"pc": "iseeu", "id": "custom:de", "name": "Disco Elysium", "kind": "custom", "art": ["cover", "hero"], "thumb": "$small"},
			"g:iseeu:custom:no": {"pc": "iseeu", "id": "custom:no", "name": "Nothing", "kind": "custom"}
			}""",
		)
		val library = Library.of(records)
		val peak = library.game("iseeu/steam:3527290")!!
		assertEquals(listOf(Pic.Url("https://cdn/c.jpg"), Pic.Own("cover"), Pic.Url("https://cdn/head.jpg"), Pic.Own("header")), Pictures.cover(peak))
		assertEquals(listOf(Pic.Url("https://cdn/h.jpg"), Pic.Own("hero"), Pic.Url("https://cdn/head.jpg"), Pic.Own("header"), Pic.Url("https://cdn/c.jpg"), Pic.Own("cover")),
			Pictures.hero(peak))
		// no public picture: the PC's own while it is linked, the small one in the record while it is off
		val disco = library.game("iseeu/custom:de")!!
		assertEquals(listOf(Pic.Own("cover"), Pic.Thumb), Pictures.cover(disco))
		assertEquals(listOf(Pic.Own("hero"), Pic.Own("cover"), Pic.Thumb), Pictures.hero(disco))
		assertEquals(300, Pictures.thumb(disco.thumb)!!.size)
		assertNull(Pictures.thumb("not base64 !"))
		assertNull(Pictures.thumb(""))
		assertEquals(emptyList<Pic>(), Pictures.cover(library.game("iseeu/custom:no")!!))
	}

	@Test
	fun `the live look and the lobby are read`() {
		val live = Live.of(parseJson("""{"running": ["steam:1"], "party": null, "partydeck": true, "lobby": {"game": {"id": "steam:1", "name": "It Takes Two"},
			"pads": [{"id": "aa", "name": "DualSense", "kind": "playstation", "player": 1}], "players": [{"pad": "aa", "profile": "Anna", "name": "DualSense", "here": true}],
			"layout": "columns", "layouts": ["columns", "rows"], "rects": [[0, 0, 1, 1]], "ready": true, "missing": [], "starting": false, "error": ""}}"""))
		assertEquals(setOf("steam:1"), live.running)
		assertNull(live.party)
		assertEquals("Anna", live.lobby!!.players.single().profile)
		assertEquals(listOf(0.0, 0.0, 1.0, 1.0), live.lobby!!.rects.single())
		assertEquals(Live.Empty, Live.of(null))
	}
}

class StatsTest {
	private val zone: ZoneId = ZoneOffset.UTC

	private fun at(date: String, hour: Int, minute: Int = 0) = LocalDate.parse(date).atTime(hour, minute).toEpochSecond(ZoneOffset.UTC)

	private fun game(id: String, vararg sessions: Session) = Game("iseeu", id, id, "steam", "steam", "", "", "", "", emptyList(), 0, 0, 0, true, null,
		false, false, emptyList(), sessions.toList(), emptyList())

	@Test
	fun `a week from Monday, a session over midnight split between its days`() {
		// Wednesday 2026-12-09
		val now = at("2026-12-09", 20)
		val elden = game("elden", Session(at("2026-12-07", 23), at("2026-12-08", 1)), Session(at("2026-12-09", 18, 12), at("2026-12-09", 20, 2)))
		val hades = game("hades", Session(at("2026-12-06", 10), at("2026-12-06", 11)), Session(at("2026-12-08", 9), at("2026-12-08", 9, 30)))
		val week = Stats.week(listOf(elden, hades), now, zone)
		assertEquals(LocalDate.parse("2026-12-07"), week.start)
		assertEquals(listOf(3600L, 3600L + 1800, 6600L, 0, 0, 0, 0), week.days)
		assertEquals(2, week.today)
		assertEquals(listOf("elden", "hades"), week.most.map { it.game.id })
		assertEquals(7200L + 6600, week.most.first().seconds)
		// last week has Sunday's Hades
		val last = Stats.week(listOf(elden, hades), now, zone, 1)
		assertEquals(3600L, last.days[6])
		assertEquals(-1, last.today)
		assertEquals(6600L, Stats.day(listOf(elden, hades), LocalDate.parse("2026-12-09"), zone))
		assertEquals(7200L + 6600, Stats.thisWeek(elden, now, zone))
	}

	@Test
	fun `durations and prices as the mockup says them`() {
		assertEquals("1 h 50", Format.duration(6600))
		assertEquals("9 h", Format.duration(9 * 3600))
		assertEquals("45 min", Format.duration(45 * 60))
		assertEquals("148 h", Format.playtime(148 * 60 + 20))
		assertEquals("2 h ago", Format.ago(1000, 1000 + 7300))
		assertEquals("14,99 €", Format.euros(1499))
		assertEquals("39 €", Format.target(3900))
		assertEquals(3950L, Format.cents("39,5"))
		assertEquals(3900L, Format.cents("39 €"))
		assertNull(Format.cents("x"))
		assertEquals("Today 18:12 – 20:02", Format.span(Session(at("2026-12-09", 18, 12), at("2026-12-09", 20, 2)), at("2026-12-09", 21), zone))
	}
}

class LaunchTest {
	private class Fake(var up: Boolean, val comes: Boolean = true, val fails: String? = null, var pairedNow: Boolean = true) : Launch.Ops {
		val done = ArrayList<String>()
		override suspend fun awake() = up.also { done += "awake?" }
		override suspend fun wake(stream: Boolean): Boolean {
			done += "wake:$stream"
			up = comes
			return comes
		}
		override suspend fun start(): Launch.Started {
			done += "start"
			fails?.let { throw IllegalStateException(it) }
			return Launch.Started("Steam", true)
		}
		override suspend fun sunshine() = true.also { done += "sunshine" }
		override fun paired() = pairedNow
		override suspend fun open() = true.also { done += "open" }
	}

	@Test
	fun `play here - woken with Sunshine, started, Sunshine, Moonlight`() = runBlocking {
		val seen = ArrayList<List<Launch.Step>>()
		val launch = Launch("iseeu", stream = true) { seen += it }
		val ops = Fake(up = false)
		assertEquals(Launch.Result.Done, launch.run(ops))
		assertEquals(listOf("awake?", "wake:true", "start", "sunshine", "open"), ops.done)
		assertEquals(listOf("woken", "game mode on", "", ""), launch.steps.map { it.note })
		assertTrue(launch.steps.all { it.phase == Launch.Phase.Done })
		// the awake step was shown going on first
		assertEquals(Launch.Phase.Current, seen.first().first().phase)
	}

	@Test
	fun `on the PC - two steps, no stream`() = runBlocking {
		val launch = Launch("iseeu", stream = false)
		val ops = Fake(up = true)
		assertEquals(Launch.Result.Done, launch.run(ops))
		assertEquals(listOf(Launch.Kind.Awake, Launch.Kind.Game), launch.steps.map { it.kind })
		assertEquals(listOf("awake?", "start"), ops.done)
	}

	@Test
	fun `a PC that does not wake, a game that does not start`() = runBlocking {
		val asleep = Launch("iseeu", stream = true)
		assertEquals(Launch.Result.Failed(Launch.Kind.Awake, "iseeu did not wake"), asleep.run(Fake(up = false, comes = false)))
		val broken = Launch("iseeu", stream = true)
		val ops = Fake(up = true, fails = "The game's program is not there any more")
		assertEquals(Launch.Result.Failed(Launch.Kind.Game, "The game's program is not there any more"), broken.run(ops))
		assertFalse("sunshine" in ops.done)
	}

	@Test
	fun `not paired - it waits for the PIN, then goes on without starting again`() = runBlocking {
		val launch = Launch("iseeu", stream = true)
		val ops = Fake(up = true, pairedNow = false)
		assertEquals(Launch.Result.Pair, launch.run(ops))
		assertEquals(Launch.Phase.Todo, launch.phase(Launch.Kind.Moonlight))
		ops.pairedNow = true
		assertEquals(Launch.Result.Done, launch.connect(ops))
		assertEquals(listOf("awake?", "start", "sunshine", "open"), ops.done)
	}
}

class ShareTest {
	@Test
	fun `store pages of Steam, GOG and Epic`() {
		val steam = Share.parse("Save 50% on Lies of P on Steam https://store.steampowered.com/app/1627720/Lies_of_P/?snr=1_5", "")!!
		assertEquals(Share.WishRequest("steam", "1627720", "Lies of P", "https://store.steampowered.com/app/1627720/"), steam)
		val subject = Share.parse("https://store.steampowered.com/app/1030300/Hollow_Knight_Silksong/", "Hollow Knight: Silksong on Steam")!!
		assertEquals("Hollow Knight: Silksong", subject.title)
		assertEquals("Hollow Knight Silksong", Share.parse("https://store.steampowered.com/app/1030300/Hollow_Knight_Silksong/")!!.title)
		val gog = Share.parse("https://www.gog.com/en/game/the_witcher_3_wild_hunt")!!
		assertEquals(listOf("gog", "the_witcher_3_wild_hunt", "The Witcher 3 Wild Hunt"), listOf(gog.store, gog.key, gog.title))
		val epic = Share.parse("Check this out https://store.epicgames.com/en-US/p/control", "Control | Download and Buy Today - Epic Games Store")!!
		assertEquals(listOf("epic", "control", "Control"), listOf(epic.store, epic.key, epic.title))
		assertNull(Share.parse("https://example.com/app/1"))
		assertNull(Share.parse("no link"))
	}
}

class TellsTest {
	private fun free(id: String, now: Boolean = true, until: Long = 0) = FreeGame(id, "epic", id, "https://store/$id", "", 5, until, now)
	private fun wish(id: String, discount: Int, final: Long?, target: Long? = null) = Wish(id, "steam", "1", id, "https://s/$id", "", discount, final, 1000, "x", target, null)

	@Test
	fun `the first time nothing, then what is new once`() {
		assertEquals(emptyList<Tells.Tell>(), Tells.fresh(listOf(free("a")), emptyList(), emptySet(), emptyMap(), first = true, now = 100))
		val (told, discounts) = Tells.remember(listOf(free("a")), listOf(wish("w", 0, 1000)), emptySet())
		val tells = Tells.fresh(listOf(free("a"), free("b"), free("soon", now = false), free("gone", until = 50)), listOf(wish("w", 25, 750)), told, discounts, false, 100)
		assertEquals(listOf("free:b@5", "sale:w:25"), tells.map { it.key })
		val (told2, discounts2) = Tells.remember(listOf(free("a"), free("b")), listOf(wish("w", 25, 750)), told)
		assertEquals(emptyList<Tells.Tell>(), Tells.fresh(listOf(free("a"), free("b")), listOf(wish("w", 25, 750)), told2, discounts2, false, 100))
		// deeper: told again; a target reached: once
		assertEquals(listOf("sale:w:50"), Tells.fresh(emptyList(), listOf(wish("w", 50, 500)), told2, discounts2, false, 100).map { it.key })
		val target = Tells.fresh(emptyList(), listOf(wish("w", 25, 750, target = 800)), told2, discounts2, false, 100)
		assertEquals(listOf("target:w"), target.map { it.key })
		val (told3, discounts3) = Tells.remember(emptyList(), listOf(wish("w", 25, 750, target = 800)), told2)
		assertEquals(emptyList<Tells.Tell>(), Tells.fresh(emptyList(), listOf(wish("w", 25, 750, target = 800)), told3, discounts3, false, 100))
	}

	@Test
	fun `wishes are read with their prices`() {
		val wishes = Wish.list(parseJson("""{"wishes": [{"id": "gw_1", "store": "steam", "key": "620", "title": "Portal 2", "url": "u",
			"price": {"discount": 50, "final": 484, "initial": 969, "text": "4,84€"}, "target": 500, "low": 484},
			{"id": "gw_2", "store": "epic", "key": "x", "title": "X", "price": null, "target": null}]}"""))
		assertTrue(wishes[0].onSale && wishes[0].lowest && wishes[0].atTarget)
		assertFalse(wishes[1].onSale || wishes[1].atTarget)
		val (now, soon) = FreeGame.lists(parseJson("""{"free": [{"id": "epic:1", "title": "Control", "until": 9, "now": true}], "soon": [{"id": "epic:2", "title": "D", "from": 9}]}"""))
		assertEquals(listOf("Control"), now.map { it.title })
		assertEquals(9L, soon.single().from)
	}
}

class StopTest {
	@Test
	fun theLiveLookSaysSinceWhenAndSunshine() {
		val live = Live.of(parseJson("""{"running": ["steam:1"], "since": {"steam:1": 1700000000, "x": "no"}, "sunshine": true, "partydeck": false}"""))
		assertEquals(mapOf("steam:1" to 1700000000L), live.since)
		assertTrue(live.sunshine)
		assertFalse(Live.of(parseJson("""{"running": []}""")).sunshine)
	}

	@Test
	fun theRunLine() {
		assertEquals("Running on iseeu for 1 h 28 · Sunshine on", Stop.runLine("iseeu", 1000, 1000 + 88 * 60, true))
		assertEquals("Running on iseeu for 1 min", Stop.runLine("iseeu", 1000, 1010, false))
		assertEquals("Running on iseeu", Stop.runLine("iseeu", 0, 1000, false))
	}

	@Test
	fun theChoices() {
		assertEquals(listOf(Stop.Choice.Both, Stop.Choice.Game, Stop.Choice.Sunshine), Stop.choices(sunshine = true))
		assertEquals(listOf(Stop.Choice.Game), Stop.choices(sunshine = false))
		assertEquals("Close Elden Ring and Sunshine", Stop.label(Stop.Choice.Both, "Elden Ring", true))
		assertEquals("Close only Elden Ring", Stop.label(Stop.Choice.Game, "Elden Ring", true))
		assertEquals("Close Elden Ring", Stop.label(Stop.Choice.Game, "Elden Ring", false))
		assertEquals("Stop only Sunshine", Stop.label(Stop.Choice.Sunshine, "Elden Ring", true))
		assertTrue(Stop.Choice.Both.game && Stop.Choice.Both.sunshine)
		assertFalse(Stop.Choice.Game.sunshine || !Stop.Choice.Game.game)
		assertFalse(Stop.Choice.Sunshine.game)
	}

	@Test
	fun whatIsSaid() {
		fun report(text: String) = Stop.Report.of(parseJson(text))
		val closed = report("""{"running": true, "ended": true, "closed": 1, "terminated": 0, "killed": 0, "left": 0}""")
		val forced = report("""{"running": true, "ended": false, "closed": 1, "terminated": 4, "killed": 1, "left": 0}""")
		val stuck = report("""{"running": true, "ended": false, "terminated": 4, "killed": 1, "left": 1}""")
		val none = report("""{"running": false}""")
		assertEquals("Elden Ring closed · Sunshine stopped", Stop.said("Elden Ring", closed, true))
		assertEquals("Elden Ring force-closed", Stop.said("Elden Ring", forced, null))
		assertEquals("Elden Ring did not close", Stop.said("Elden Ring", stuck, null))
		assertEquals("Elden Ring was not running", Stop.said("Elden Ring", none, null))
		assertEquals("Sunshine stopped", Stop.said("Elden Ring", null, true))
		assertEquals("Sunshine still runs", Stop.said("Elden Ring", null, false))
	}
}

class MergedTest {
	private fun game(pc: String, name: String, last: Long, hidden: Boolean = false) = Game(pc, name.lowercase(), name, "steam", "steam", "", "", "", "", emptyList(), 0, last, 0, true, null,
		false, hidden, emptyList(), emptyList(), emptyList())

	@Test
	fun `one game per name, the default PC's copy first, hidden left out`() {
		val lib = Library(emptyList(), listOf(game("cogi", "Divinity", 50), game("iseeu", "Divinity", 10), game("iseeu", "Hades", 30), game("cogi", "Gone", 99, hidden = true)))
		assertEquals(listOf("iseeu/hades", "iseeu/divinity"), lib.merged("iseeu").map { it.key })
		assertEquals(listOf("cogi/divinity", "iseeu/hades"), lib.merged(null).map { it.key })
		assertEquals(listOf("cogi", "iseeu"), lib.copies(lib.games[1]).map { it.pc })
	}
}

package dev.pshell.smarthome

import dev.pshell.lib.core.parseJson
import dev.pshell.smarthome.data.ColorOrder
import dev.pshell.smarthome.data.Colors
import dev.pshell.smarthome.data.Effects
import dev.pshell.smarthome.data.Gate
import dev.pshell.smarthome.data.Home
import dev.pshell.smarthome.data.Hsv
import dev.pshell.smarthome.data.Libraries
import dev.pshell.smarthome.data.Rgb
import dev.pshell.smarthome.data.Scene
import dev.pshell.smarthome.data.StripDetail
import dev.pshell.smarthome.data.StripState
import dev.pshell.smarthome.data.When
import dev.pshell.smarthome.data.Wheel
import dev.pshell.smarthome.data.jsonOf
import dev.pshell.smarthome.data.mergeState
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SmartHomeTest {
	// ── colours ────────────────────────────────────────────────────────────
	@Test
	fun hueMapsToTheRightColours() {
		assertEquals(Rgb(255, 0, 0), Colors.hsvToRgb(Hsv(0f, 1f, 1f)))
		assertEquals(Rgb(0, 255, 0), Colors.hsvToRgb(Hsv(120f, 1f, 1f)))
		assertEquals(Rgb(0, 0, 255), Colors.hsvToRgb(Hsv(240f, 1f, 1f)))
		assertEquals(Rgb(255, 255, 0), Colors.hsvToRgb(Hsv(60f, 1f, 1f)))
		for (rgb in listOf(Rgb(255, 0, 0), Rgb(0, 255, 0), Rgb(0, 0, 255), Rgb(12, 200, 99), Rgb(255, 128, 0))) {
			assertEquals(rgb, Colors.hsvToRgb(Colors.rgbToHsv(rgb)))
		}
	}

	@Test
	fun theWheelReadsBackWhatItDraws() {
		// drawn: the sweep starts at 3 o'clock and turns clockwise on screen (y down)
		assertEquals(0f, Wheel.hueAt(1f, 0f), 0.01f)          // right: red
		assertEquals(90f, Wheel.hueAt(0f, 1f), 0.01f)         // below: 90°
		assertEquals(180f, Wheel.hueAt(-1f, 0f), 0.01f)       // left: cyan
		assertEquals(270f, Wheel.hueAt(0f, -1f), 0.01f)       // above
		for (hue in listOf(0f, 33f, 120f, 200f, 240f, 359f)) {
			val (dx, dy) = Wheel.position(hue, 1f, 100f)
			assertEquals(hue, Wheel.hueAt(dx, dy), 0.05f)
			assertEquals(1f, Wheel.saturationAt(dx, dy, 100f), 0.001f)
		}
		// the sweep's stop at a fraction is the colour the finger reads at that angle
		for ((fraction, colour) in Wheel.stops(12)) {
			val (dx, dy) = Wheel.position(fraction * 360f, 1f, 50f)
			val read = Colors.hsvToRgb(Hsv(Wheel.hueAt(dx, dy), 1f, 1f))
			assertTrue("$fraction: $colour vs $read", abs(read.r - colour.r) <= 1 && abs(read.g - colour.g) <= 1 && abs(read.b - colour.b) <= 1)
		}
		// green sits a third of the way round, blue two thirds – not mirrored
		val green = Wheel.position(120f, 1f, 1f)
		assertTrue(green.second > 0 && green.first < 0)
		assertEquals(Rgb(0, 255, 0), Colors.hsvToRgb(Hsv(Wheel.hueAt(green.first, green.second), 1f, 1f)))
	}

	@Test
	fun parsesColours() {
		assertEquals(Rgb(255, 153, 113), Rgb.parse("#FF9971"))
		assertEquals(Rgb(255, 255, 255), Rgb.parse("fff"))
		assertNull(Rgb.parse("#12345"))
		assertEquals("#ff9971", Rgb(255, 153, 113).hex)
		assertEquals(Rgb(255, 55, 55), Rgb.of(parseJson("[200, 0, 0, 55]")))
		val warm = Colors.kelvin(2700)
		assertTrue(warm.r == 255 && warm.g in 150..190 && warm.b in 80..130)
	}

	// ── colour order ───────────────────────────────────────────────────────
	@Test
	fun derivesTheColourOrder() {
		val rgb = ColorOrder.NAMES.indexOf("RGB")
		// right already
		assertEquals(rgb, ColorOrder.derive(rgb, mapOf('R' to 'R', 'G' to 'G', 'B' to 'B')))
		// set to RGB, the LEDs are GRB: red shows green, green shows red
		assertEquals(ColorOrder.NAMES.indexOf("GRB"), ColorOrder.derive(rgb, mapOf('R' to 'G', 'G' to 'R', 'B' to 'B')))
		// set to GRB, the LEDs are RGB
		val grb = ColorOrder.NAMES.indexOf("GRB")
		assertEquals(rgb, ColorOrder.derive(grb, mapOf('R' to 'G', 'G' to 'R', 'B' to 'B')))
		// a mixed answer or two the same: the order cannot fix it
		assertNull(ColorOrder.derive(rgb, mapOf('R' to 'Y', 'G' to 'G', 'B' to 'B')))
		assertNull(ColorOrder.derive(rgb, mapOf('R' to 'R', 'G' to 'R', 'B' to 'B')))
		// every true order is found from every set one
		for (set in ColorOrder.NAMES.indices) for (truth in ColorOrder.NAMES.indices) {
			val setName = ColorOrder.NAMES[set]
			val trueName = ColorOrder.NAMES[truth]
			// channel c goes on wire byte setName.indexOf(c), the LED shows that byte as trueName[byte]
			val seen = "RGB".associate { c -> c to trueName[setName.indexOf(c)] }
			assertEquals("$setName → $trueName", truth, ColorOrder.derive(set, seen))
		}
	}

	// ── throttle ───────────────────────────────────────────────────────────
	@Test
	fun theGateSendsTheNewestAtMostEveryInterval() {
		val gate = Gate<Int>(30)
		assertEquals(1, gate.offer(1, 0))
		assertNull(gate.offer(2, 5))
		assertNull(gate.offer(3, 10))
		assertEquals(30L, gate.nextAt())
		assertNull(gate.due(20))
		assertEquals(3, gate.due(30))
		assertNull(gate.due(31))
		assertNull(gate.nextAt())
		assertNull(gate.offer(4, 40))     // 10 ms after the last send
		assertEquals(4, gate.due(60))
		assertEquals(5, gate.offer(5, 200))
	}

	@Test
	fun changesMergeWhileTheyWait() {
		val gate = Gate<JsonObject>(30, ::mergeState)
		gate.offer(jsonOf("bri" to 10), 0)
		gate.offer(jsonOf("bri" to 20, "seg" to listOf(mapOf("id" to 0, "col" to listOf(Rgb(255, 0, 0))))), 5)
		gate.offer(jsonOf("bri" to 30, "seg" to listOf(mapOf("id" to 0, "fx" to 9))), 10)
		val sent = gate.due(30)!!
		assertEquals("30", sent["bri"].toString())
		val seg = parseJson(sent["seg"].toString()).let { (it as kotlinx.serialization.json.JsonArray)[0] as JsonObject }
		assertEquals("9", seg["fx"].toString())
		assertEquals("[[255,0,0]]", seg["col"].toString())
	}

	// ── models ─────────────────────────────────────────────────────────────
	@Test
	fun readsAStripState() {
		val state = StripState.of(parseJson("""{"on":true,"bri":178,"mainseg":0,"seg":[{"id":0,"start":0,"stop":154,"col":[[233,246,255],[230,149,194],[174,163,9]],"fx":9,"sx":102,"ix":165,"pal":0},{"id":1,"stop":0}]}"""))!!
		assertEquals(1, state.segs.size)
		assertEquals(9, state.main?.fx)
		assertEquals(Rgb(230, 149, 194), state.main?.col?.get(1))
	}

	@Test
	fun mostUsedEffectsComeFirst() {
		val effects = listOf("Solid", "Blink", "Breathe", "Wipe", "Colorwaves@!,!", "Aurora", "Rainbow")
		assertEquals(listOf(4, 3, 0, 2), Effects.mostUsed(effects, listOf(3 to 2, 4 to 7), null))
		// the effect it shows now is always there
		assertTrue(6 in Effects.mostUsed(effects, listOf(3 to 2, 4 to 7), 6))
		assertEquals("Colorwaves", Effects.name(effects[4]))
		assertEquals(listOf(5, 4), Effects.search(effects, "o").filter { it in setOf(4, 5) }.sortedDescending())
	}

	@Test
	fun readsAStripDetail() {
		val detail = StripDetail.of(parseJson("""{"effects":["Solid","Blink"],"palettes":["Default"],"presets":{"0":{},"1":{"n":"Warm","on":true}},
			"links":{"base":"wallpaper","on":["notify"],"opts":{}},"sources":[{"id":"music","kind":"base","name":"Music","icon":"music_note"}],
			"used":[{"fx":1,"n":4}],"info":{"count":154,"ip":"192.168.178.59"},"online":true}"""))
		assertEquals(listOf("Warm"), detail.presets.map { it.name })
		assertEquals("wallpaper", detail.links.base)
		assertEquals(listOf(1 to 4), detail.used)
		assertEquals(154, detail.leds)
	}

	@Test
	fun groupsDevicesByPlug() {
		val home = Home.of(parseJson("""{"devices":[{"id":"sh_1","name":"Desk","online":true,"on":true,"reading":{"power":286}}],
			"nodes":[{"id":"hn_1","kind":"wled","host":"192.168.178.59","socket":"sh_1","view":{"name":"Kitchen","on":true}},
			{"id":"hn_2","kind":"ha","socket":null,"view":{"name":"Connor","ui":"vacuum"}}],
			"provider":{"now":412,"plugs":[{"id":"sh_1","kwh":48}]}}"""))
		assertEquals(listOf("hn_1"), home.on("sh_1").map { it.id })
		assertEquals(listOf("hn_2"), home.loose.map { it.id })
		assertEquals(48.0, home.provider.plugs["sh_1"]!!, 0.01)
		assertEquals(286.0, home.plugs[0].watts, 0.01)
	}

	// ── scenes ─────────────────────────────────────────────────────────────
	@Test
	fun aSceneRoundTrips() {
		val json = parseJson("""{"id":"sc_1","name":"Movie","icon":"movie_open_outline","back":true,
			"lights":[{"kind":"wled","node":"hn_1","on":true,"bri":40,"col":[[255,0,0]],"fx":0,"follow":null,"pal":3},
			{"kind":"ha","entity":"light.living","on":true,"bri":25,"kelvin":2700},{"kind":"pc","pc":"dev_1","mode":"live"}],
			"when":{"time":{"from":"sunset","to":"23:30","days":[0,1,2,3,4]},"series":["se:abc"],"games":"any"}}""")
		val scene = Scene.of(json)
		assertEquals(2, scene.lights.size) // a lamp of Home Assistant is dropped
		assertTrue(scene.whenever.sunset)
		assertTrue(scene.whenever.anyGame)
		assertEquals(listOf("se:abc"), scene.whenever.series)
		val back = Scene.of(parseJson(scene.json().toString()).let { JsonObject((it as JsonObject) + ("id" to kotlinx.serialization.json.JsonPrimitive("sc_1"))) })
		assertEquals(scene.copy(lights = back.lights), back)
		assertEquals(scene.lights.map { it.json() }, back.lights.map { it.json() })
		assertEquals("Severance · 2 lights", Scene.describe(scene, mapOf("se:abc" to "Severance")::get, 6))
		assertEquals("Mo–Fr", When.days(listOf(4, 3, 2, 1, 0)))
	}

	@Test
	fun aSceneWithoutTriggerSendsNulls() {
		val json = Scene.blank().copy(name = "Bright").json().toString()
		assertTrue(json, json.contains("\"time\":null") && json.contains("\"series\":null") && json.contains("\"games\":null"))
		val any = Scene.blank().copy(whenever = When.None.copy(anySeries = true)).json().toString()
		assertTrue(any.contains("\"series\":\"any\""))
	}

	@Test
	fun picksFromTheSyncedLibraries() {
		val streams = mapOf(
			"se:a" to parseJson("""{"name":"The Bear","channels":["Disney+"]}""") as JsonObject,
			"se:b" to parseJson("""{"name":"Arcane","channels":["Netflix"]}""") as JsonObject,
			"ep:a:0" to parseJson("""{"items":[]}""") as JsonObject,
		)
		assertEquals(listOf("se:b", "se:a"), Libraries.series(streams).map { it.key })
		val games = mapOf(
			"g:iseeu:steam:1" to parseJson("""{"id":"steam:1","pc":"iseeu","name":"Elden Ring"}""") as JsonObject,
			"g:cogi:steam:1" to parseJson("""{"id":"steam:1","pc":"cogi","name":"Elden Ring"}""") as JsonObject,
			"g:iseeu:x" to parseJson("""{"id":"x","pc":"iseeu","name":"Hidden","hidden":true}""") as JsonObject,
		)
		assertEquals(listOf("g:cogi:steam:1", "g:iseeu:steam:1"), Libraries.games(games).map { it.key })
	}
}

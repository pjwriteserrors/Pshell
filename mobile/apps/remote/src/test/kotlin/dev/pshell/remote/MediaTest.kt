package dev.pshell.remote

import dev.pshell.lib.core.parseJson
import dev.pshell.remote.data.Media
import dev.pshell.remote.data.Sound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `media` and `sound` topics as core/phone/MediaTopic.qml and SoundTopic.qml publish them, through the daemon. */
class MediaTest {
	private val playing = """
		{"has":true,"playing":true,"title":"Teardrop","artist":"Massive Attack","album":"Mezzanine","art":"/blob/3f9a",
		 "length":331.5,"position":12.25,"positionAt":1765200000000,"rate":1,"canSeek":true,"canNext":true,"canPrevious":true,
		 "canControl":true,"canHandoff":false,"player":"Spotify",
		 "players":[{"name":"Spotify","playing":true,"current":true},{"name":"Mozilla Firefox","playing":false,"current":false}]}
	""".trimIndent()

	@Test
	fun `a playing track counts on from its anchor`() {
		val media = Media.of(parseJson(playing))!!
		assertTrue(media.has)
		assertEquals("/blob/3f9a", media.art)
		assertEquals(22.25, media.positionAt(1765200010000), 1e-9)
		assertEquals(2, media.players.size)
		assertEquals(22.25f / 331.5f, media.progress(1765200010000), 1e-6f)
		// never past the end
		assertEquals(1f, media.progress(1765209999999), 0f)
	}

	@Test
	fun `nothing playing has no art and no length`() {
		val json = """{"has":false,"playing":false,"title":"","artist":"","album":"","art":null,"length":0,"position":0,"positionAt":1765200000000,
			"rate":1,"canSeek":false,"canNext":false,"canPrevious":false,"canControl":false,"canHandoff":false,"player":"","players":[]}"""
		val media = Media.of(parseJson(json))!!
		assertFalse(media.has)
		assertNull(media.art)
		assertEquals(0f, media.progress(1765200010000), 0f)
	}

	@Test
	fun `art the daemon could not wrap is no picture`() {
		// an empty art path: the shell's {"$blob": ""} as it came, or a plain file path
		assertNull(Media.of(parseJson("""{"has":true,"art":{"${'$'}blob":""}}"""))!!.art)
		assertNull(Media.of(parseJson("""{"has":true,"art":"file:///tmp/cover.jpg"}"""))!!.art)
	}

	@Test
	fun `numbers that are not, or strings, do not break the slider`() {
		for (bad in listOf("NaN", "Infinity", "-Infinity", "null", "\"x\"")) {
			val media = Media.of(parseJson("""{"has":true,"playing":true,"length":$bad,"position":$bad,"positionAt":$bad,"rate":$bad}"""))
				?: continue // a parser that refuses the text: no media, no crash
			val progress = media.progress(1765200010000)
			assertTrue("$bad: $progress", progress.isFinite() && progress in 0f..1f)
			assertTrue(media.positionAt(1765200010000).isFinite())
		}
		// numbers as text count (a daemon in between that wrote them so)
		assertEquals(100.0, Media.of(parseJson("""{"length":"100","position":"50"}"""))!!.length, 0.0)
	}

	@Test
	fun `a position that went past the length stays at the end`() {
		val media = Media.of(parseJson("""{"has":true,"playing":false,"length":10,"position":25,"positionAt":1}"""))!!
		assertEquals(10.0, media.positionAt(5), 0.0)
		assertEquals(1f, media.progress(5), 0f)
	}

	@Test
	fun `odd players are skipped fields, not a crash`() {
		val media = Media.of(parseJson("""{"has":true,"players":["Spotify",null,{"name":"mpv","playing":true}]}"""))!!
		assertEquals(listOf("", "", "mpv"), media.players.map { it.name })
		assertNull(Media.of(parseJson("[]")))
		assertNull(Media.of(null))
	}

	@Test
	fun `the sound topic as the shell publishes it`() {
		val json = """
			{"volume":0.42,"muted":false,"mic":0.8,"micMuted":true,"sink":"alsa_output.usb-headset",
			 "sinks":[{"name":"alsa_output.usb-headset","title":"Headset","active":true,"headphones":true},
			          {"name":"alsa_output.hdmi","title":"","active":false,"headphones":false}],
			 "streams":[{"id":57,"name":"Firefox","title":"YouTube","volume":1.0,"muted":false},
			            {"id":"61","name":"mpv","title":"","volume":null,"muted":true}]}
		""".trimIndent()
		val sound = Sound.of(parseJson(json))
		assertNotNull(sound)
		sound!!
		assertEquals(0.42, sound.volume, 1e-9)
		assertEquals("alsa_output.hdmi", sound.sinks[1].title)
		assertEquals(61L, sound.streams[1].id)
		assertEquals(0.0, sound.streams[1].volume, 0.0)
	}

	@Test
	fun `a volume that is no number is none`() {
		val sound = Sound.of(parseJson("""{"volume":NaN,"streams":[{"id":1,"volume":Infinity}]}""")) ?: return
		assertEquals(0.0, sound.volume, 0.0)
		assertEquals(0.0, sound.streams[0].volume, 0.0)
	}
}

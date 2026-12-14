package dev.pshell.remote

import dev.pshell.lib.core.parseJson
import dev.pshell.remote.data.Media
import dev.pshell.remote.data.PowerPc
import dev.pshell.remote.data.Quick
import dev.pshell.remote.data.Recording
import dev.pshell.remote.data.Session
import dev.pshell.remote.data.Sound
import dev.pshell.remote.data.Tiles
import dev.pshell.remote.data.UserCommand
import dev.pshell.remote.data.Windows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicsTest {
	@Test
	fun `media counts the position on while it plays`() {
		val media = Media.of(parseJson("""{"has":true,"playing":true,"title":"Midnight City","artist":"M83","album":"Hurry Up",
			"art":"/blob/abc","length":243,"position":100,"positionAt":1000,"rate":1,"canSeek":true,"canNext":true,
			"players":[{"name":"Spotify","playing":true,"current":true}]}"""))!!
		assertEquals("/blob/abc", media.art)
		assertEquals(110.0, media.positionAt(11_000), 0.001)
		assertEquals(243.0, media.positionAt(1_000_000), 0.001)
		assertEquals(100.0, media.copy(playing = false).positionAt(11_000), 0.001)
		assertEquals("Spotify", media.players.single().name)
		assertNull(Media.of(null))
		// art not yet a blob URL (the shell's {"${'$'}blob"} unwrapped by the daemon) is no picture
		assertNull(Media.of(parseJson("""{"art":{"${'$'}blob":"/tmp/x.png"}}"""))!!.art)
	}

	@Test
	fun `sound has the mixer and the outputs`() {
		val sound = Sound.of(parseJson("""{"volume":0.62,"muted":false,"sink":"alsa.a","sinks":[{"name":"alsa.a","title":"Speakers","active":true},
			{"name":"bt.b","title":"","headphones":true}],"streams":[{"id":42,"name":"Spotify","title":"Song","volume":0.8,"muted":false}]}"""))!!
		assertEquals(0.62, sound.volume, 0.001)
		assertEquals("bt.b", sound.sinks[1].title)
		assertTrue(sound.sinks[1].headphones)
		assertEquals(42L, sound.streams.single().id)
	}

	@Test
	fun `windows know their workspace`() {
		val windows = Windows.of(parseJson("""{"outputs":[{"name":"DP-1","x":0,"y":0,"width":2560,"height":1440}],
			"workspaces":[{"id":5,"idx":1,"name":"","output":"DP-1","active":true,"focused":true}],
			"windows":[{"id":9,"title":"GitHub","app":"firefox","icon":null,"workspace":5,"focused":true}]}"""))!!
		assertEquals(1, windows.workspace(windows.windows.single().workspace)?.idx)
		assertNull(windows.windows.single().icon)
		assertEquals(2560, windows.outputs.single().width)
	}

	@Test
	fun `quick says what the PC has, null for what it has not`() {
		val quick = Quick.of(parseJson("""{"dnd":{"on":true},"keepAwake":null,"backlight":{"value":0.4},
			"monitors":[{"bus":7,"label":"Dell","value":0.5}],"bluetooth":{"powered":false}}"""))!!
		assertEquals(true, quick.dnd)
		assertNull(quick.keepAwake)
		assertEquals(0.4, quick.backlight!!, 0.001)
		assertEquals("7", quick.monitors.single().bus.toString())
		assertEquals(false, quick.bluetooth)
	}

	@Test
	fun `session with the laser and running slides`() {
		val session = Session.of(parseJson("""{"locked":false,"host":"iseeu","canLock":true,"canLaser":true,"laser":false,
			"slides":{"title":"Quartalszahlen.pdf","page":7,"pages":18}}"""))!!
		assertEquals(Session.Slides("Quartalszahlen.pdf", 7, 18), session.slides)
		assertTrue(session.canLaser)
		assertNull(Session.of(parseJson("""{"locked":true}"""))!!.slides)
	}

	@Test
	fun `the member's commands with their states, terminal ones left out`() {
		val list = UserCommand.list(parseJson("""{"tiles":[{"id":"deploy","label":"Deploy","icon":"rocket_launch","confirm":true,
			"fields":[{"id":"TAG","label":"Tag","type":"text"}]},{"id":"vpn","label":"VPN","state":"x"},{"id":"top","terminal":true}],
			"states":{"vpn":{"on":true,"text":"up"}}}"""))
		assertEquals(listOf("deploy", "vpn"), list.map { it.id })
		assertEquals("TAG", list[0].fields.single().id)
		assertNull(list[0].on)
		assertEquals(true, list[1].on)
		assertEquals("cmd:vpn", Tiles.of(list[1]).id)
	}

	@Test
	fun `tiles are lit by what the PC says`() {
		val quick = Quick(dnd = true, keepAwake = false, backlight = null, monitors = emptyList(), bluetooth = null)
		assertEquals(true, Tiles.active("dnd", quick, null, emptyList()))
		assertEquals(false, Tiles.active("awake", quick, null, emptyList()))
		assertNull(Tiles.active("bluetooth", quick, null, emptyList()))
		assertEquals(true, Tiles.active("record", null, Recording(true), emptyList()))
		assertEquals(listOf("a", "b"), Tiles.decode(" a,b,,a "))
		assertEquals("a,b", Tiles.encode(listOf("a", "b", "a")))
	}

	@Test
	fun `power lists the PCs with their stream`() {
		val pcs = PowerPc.list(parseJson("""{"devices":[{"id":"d1","name":"iseeu","kind":"pc","ip":"192.168.178.30","online":true,
			"session":true,"stream":true,"host":"iseeu","waking":false}]}"""))
		assertTrue(pcs.single().stream)
		assertEquals("192.168.178.30", pcs.single().ip)
	}
}

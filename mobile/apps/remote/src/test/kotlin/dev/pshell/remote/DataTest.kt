package dev.pshell.remote

import dev.pshell.lib.core.parseJson
import dev.pshell.remote.data.CanvasMap
import dev.pshell.remote.data.CanvasState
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

class CanvasTest {
	private val state = CanvasState.of(parseJson("""{"devices":[{"id":"d1","name":"iseeu","online":true,"outputs":[
		{"output":"DP-1","mode":"canvas","view":[2000,1000],"zoom":0.5,"camera":[1000,0],
		 "windows":[{"id":1,"app_id":"firefox","title":"x","pos":[1000,0],"size":[1000,1000],"focused":true},
		            {"id":2,"app_id":"kitty","title":"y","pos":[-5000,0],"size":[100,100]}]},
		{"output":"HDMI-1","mode":"tiling","view":[1920,1080],"workspaces":[{"id":3,"idx":1,"active":true,
		 "windows":[{"id":4,"app_id":"spotify","pos":[0,0],"size":[1920,1080]}]}]}],
		"history":[{"id":"s1","at":1765000000,"windows":3}]}],"scenes":[{"id":"w","name":"Work"}]}"""))

	@Test
	fun `canvas and tiling monitors are read`() {
		val device = state.device("d1")!!
		val canvas = device.outputs[0]
		assertTrue(canvas.canvas)
		assertEquals(4000.0, canvas.worldW, 0.001)
		assertEquals("spotify", device.outputs[1].windows.single().app)
		assertEquals("1", device.outputs[1].workspace)
		assertEquals("s1", device.history.single().id)
		assertEquals("Work", state.scenes.single().name)
	}

	@Test
	fun `monitors are scaled into the map, side by side without positions`() {
		val outputs = state.device("d1")!!.outputs
		val boxes = CanvasMap.monitors(outputs, emptyList(), 400.0, 300.0, 10.0)
		assertEquals(2, boxes.size)
		assertTrue(boxes[1].x > boxes[0].x + boxes[0].w)
		assertTrue(boxes.all { it.x >= 9.99 && it.x + it.w <= 390.01 && it.y >= 0 && it.y + it.h <= 300.0 })
		// placed as niri arranges them
		val placed = listOf(Windows.Output("DP-1", 0, 0, 2000, 1000), Windows.Output("HDMI-1", 0, 1000, 1920, 1080))
		val stacked = CanvasMap.monitors(outputs, placed, 400.0, 300.0, 10.0)
		assertTrue(stacked[1].y >= stacked[0].y + stacked[0].h - 0.01)
	}

	@Test
	fun `windows the camera sees, and where a tap sends it`() {
		val output = state.device("d1")!!.outputs[0]
		val on = dev.pshell.remote.data.Box(0.0, 0.0, 400.0, 100.0)
		val seen = CanvasMap.window(output, output.windows[0], on)!!
		assertEquals(0.0, seen.x, 0.001)
		assertEquals(100.0, seen.w, 0.001)
		assertNull(CanvasMap.window(output, output.windows[1], on))
		val (x, y) = CanvasMap.cameraFor(output, on, 200.0, 50.0)
		assertEquals(1000.0, x, 0.001)
		assertEquals(0.0, y, 0.001)
	}
}

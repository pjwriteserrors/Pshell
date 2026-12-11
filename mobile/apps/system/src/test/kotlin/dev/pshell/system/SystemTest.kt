package dev.pshell.system

import dev.pshell.lib.core.parseJson
import dev.pshell.lib.link.AlarmPush
import dev.pshell.lib.link.AgentPush
import dev.pshell.lib.link.AppPush
import dev.pshell.system.data.Alert
import dev.pshell.system.data.Daily
import dev.pshell.system.data.Format
import dev.pshell.system.data.Look
import dev.pshell.system.data.Plugins
import dev.pshell.system.data.Sounds
import dev.pshell.system.data.Stats
import dev.pshell.system.data.TaskList
import dev.pshell.system.data.Updates
import dev.pshell.system.data.Vpn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemTest {
	@Test
	fun statsWithTheTaskManager() {
		val stats = Stats.of(parseJson("""{"cpu":0.38,"cores":16,"memory":0.35,"memoryUsed":11744051,"memoryTotal":33554432,
			"disks":[{"name":"/","usage":0.64,"usedText":"310 GB","totalText":"480 GB"}],
			"tasks":{"temp":91,"gpu":0.23,"gpuTemp":58,"net":{"down":4300000,"up":300000},
			"top":[{"key":"app:ffmpeg","name":"ffmpeg","cpu":6.12,"mem":1181116006}],
			"alarms":{"plugin":true,"heat":true,"busy":false},
			"alerts":[{"id":"heat-1","kind":"heat","key":"cpu","text":"The processor is at 91 °C","at":1000}]}}"""))!!
		assertTrue(stats.tasks)
		assertEquals(16, stats.cores)
		assertEquals(91.0, stats.temp!!, 0.01)
		assertEquals("612 %", Format.cores(stats.top[0].cpu))
		assertFalse(stats.alarms!!.on("busy"))
		assertTrue(stats.alarms!!.on("leak"))
		assertEquals("The processor is at 91 °C", stats.alerts[0].text)
		assertEquals("310 GB", stats.disks[0].used)
	}

	@Test
	fun statsWithoutTheTaskManager() {
		val stats = Stats.of(parseJson("""{"cpu":0.1,"tasks":null}"""))!!
		assertFalse(stats.tasks)
		assertNull(stats.alarms)
		assertNull(Stats.of(parseJson("null")))
	}

	@Test
	fun taskList() {
		val list = TaskList.of(parseJson("""{"counts":{"apps":14,"all":412,"paused":1},"items":[{"key":"p:1","name":"x","cpu":0.5,"mem":10,"paused":true}]}"""))
		assertEquals(412, list.all)
		assertTrue(list.items[0].paused)
	}

	@Test
	fun updatesAndVpn() {
		val updates = Updates.of(parseJson("""{"count":2,"packages":[{"name":"linux","current":"1","next":"2","source":"repo"},{"name":"q","source":"aur"}],"news":[{"title":"t"}]}"""))!!
		assertTrue(updates.packages[1].aur)
		assertEquals(1, updates.news.size)
		val vpn = Vpn.of(parseJson("""{"host":"cogi","tunnel":{"configured":true,"active":true,"autoconnect":true,"address":"10.8.0.2"},"network":"10.8.0.0/24",
			"server":{"address":"10.8.0.1","ping":4},"clients":[{"name":"cogi","self":true},{"name":"a55","online":true},{"name":"iseeu"}]}"""))!!
		assertEquals(2, vpn.online)
		assertEquals(4.0, vpn.serverPing, 0.01)
	}

	@Test
	fun pluginsInOrderWithDifferences() {
		val cogi = Plugins.of(parseJson("""{"categories":["Panels"],"plugins":[
			{"id":"task-manager","name":"Task manager","category":"Panels","on":true,"wanted":true},
			{"id":"updates","name":"Updates","category":"Panels","on":true,"wanted":true},
			{"id":"task-manager-alerts","name":"Alerts","category":"Panels","requires":["task-manager"],"on":true,"wanted":true}]}"""))!!
		val order = cogi.ordered("Panels").map { it.first.id to it.second }
		assertEquals(listOf("task-manager" to false, "task-manager-alerts" to true, "updates" to false), order)
		val iseeu = Plugins.of(parseJson("""{"plugins":[{"id":"task-manager-alerts","category":"Panels","on":false}]}"""))
		assertEquals(mapOf("task-manager-alerts" to false), Plugins.differences(cogi, iseeu))
	}

	@Test
	fun looksByDeviceNewestWins() {
		val page = parseJson("""{"records":[
			{"id":"look:iseeu","fields":{"device":"iseeu","wallpaperName":"northern-lights.jpg","at":1}},
			{"id":"look:iseeu2","fields":{"device":"iseeu","wallpaperName":"dusk.jpg","branch":"glass","at":5}},
			{"id":"look:old","fields":{"device":"old","_deleted":true}}]}""")
		val looks = Look.all(page)
		assertEquals(setOf("iseeu"), looks.keys)
		assertEquals("Dusk · Glass", looks.getValue("iseeu").title)
	}

	@Test
	fun dailiesInProviderOrder() {
		val (list, auto) = Daily.of(parseJson("""{"providers":[{"provider":"apod","title":"Nebula","picture":"/blob/x"}],"auto":"apod"}"""))
		assertEquals("bing", list[0].provider)
		assertEquals("NASA", list[1].name)
		assertEquals("apod", auto)
	}

	@Test
	fun formats() {
		assertEquals("1.1 GB", Format.bytes(1181116006))
		assertEquals("780 M", Format.short(780L * 1024 * 1024))
		assertEquals("1 h 12 min", Format.duration(4320))
		assertEquals("40 s", Format.duration(40))
	}

	@Test
	fun soundsOfThePc() {
		val sounds = Sounds.of(parseJson("""{"mode":"all","volume":0.6,"quietDnd":true,"pack":"gibson",
			"packs":[{"id":"gibson","name":"Universal UI","author":"Nathan Gibson","description":"Soft sine pops"},{"id":"glass","name":"Glass","author":"Someone","description":""}],
			"moments":[{"id":"click","kind":"buttons","title":"Buttons","pack":"Universal UI","on":true},{"id":"workspace","kind":"buttons","title":"Workspaces","pack":"Universal UI","on":false}],
			"modified":false}"""))!!
		assertEquals("all", sounds.mode)
		assertEquals(0.6f, sounds.volume, 0.001f)
		assertEquals(1, sounds.on)
		assertEquals("Soft sine pops", sounds.packs[0].line)
		assertEquals("Someone", sounds.packs[1].line)
		assertEquals("Universal UI", sounds.moments[0].pack)
		val switched = sounds.switched("workspace", true)
		assertEquals(2, switched.on)
		assertTrue(switched.modified)
		assertNull(Sounds.of(parseJson("null")))
		assertEquals(listOf("off", "buttons", "all"), Sounds.MODES.map { it.first })
	}

	private fun alert(kind: String, at: Long) = Alert("$kind-$at", kind, "", "", "", "", at)

	@Test
	fun alertsAreToldOnceWhetherReadOrPushed() {
		val now = 10_000_000L
		// the first look only remembers where it stands
		assertEquals(now - 5 to emptyList<Alert>(), Alert.fresh(-1, listOf(alert("heat", now - 5), alert("busy", now - 9)), now))
		// pushed is new by itself, also on the first look
		assertEquals(now - 5 to listOf(alert("heat", now - 5)), Alert.fresh(-1, listOf(alert("heat", now - 5)), now, pushed = true))
		// the poll after the push: nothing again
		assertEquals(now - 5 to emptyList<Alert>(), Alert.fresh(now - 5, listOf(alert("heat", now - 5), alert("busy", now - 9)), now))
		// the push after the poll: nothing again either
		assertEquals(now - 5 to emptyList<Alert>(), Alert.fresh(now - 5, listOf(alert("heat", now - 5)), now, pushed = true))
		// newer ones oldest first; older than half an hour stays quiet
		val (seen, fresh) = Alert.fresh(100, listOf(alert("busy", now - 1), alert("heat", now - 3), alert("leak", now - Alert.FRESH - 1)), now)
		assertEquals(now - 1, seen)
		assertEquals(listOf("heat", "busy"), fresh.map { it.kind })
		assertEquals(5L to emptyList<Alert>(), Alert.fresh(5, emptyList(), now))
	}

	@Test
	fun theBaseAppHandsAlarmsToSystemAndAgentsToWork() {
		assertEquals(AlarmPush.ROUTE, AppPush.ALL.first { it.wants("system", "alert") })
		assertEquals("dev.pshell.system", AlarmPush.ROUTE.pkg)
		assertEquals(AgentPush.ROUTE, AppPush.ALL.first { it.wants("agents", "resolved") })
		assertNull(AppPush.ALL.firstOrNull { it.wants("system", "other") })
	}
}

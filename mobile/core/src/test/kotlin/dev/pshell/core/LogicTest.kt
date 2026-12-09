package dev.pshell.core

import dev.pshell.lib.core.Account
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.Device
import dev.pshell.lib.core.LogEntry
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.Sample
import dev.pshell.lib.core.Service
import dev.pshell.lib.core.Session
import dev.pshell.lib.core.SyncPage
import dev.pshell.lib.core.VaultState
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.Addresses
import dev.pshell.core.ui.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class AddressesTest {
	@Test
	fun homeThenVpn() {
		assertEquals(listOf(Addresses.HOME, Addresses.VPN), Addresses.candidates(null, null, false))
		assertEquals(listOf(Addresses.HOME, Addresses.VPN, Addresses.EMULATOR), Addresses.candidates("", null, true))
	}

	@Test
	fun lastAnsweredGoesFirst() {
		assertEquals(listOf(Addresses.VPN, Addresses.HOME), Addresses.candidates(null, Addresses.VPN, false))
		assertEquals(listOf("http://pi:8097", Addresses.HOME, Addresses.VPN), Addresses.candidates(" ", "http://pi:8097", false))
	}

	@Test
	fun fixedReplacesTheSearch() {
		assertEquals(listOf("http://pi.lan:9000"), Addresses.candidates("http://pi.lan:9000", Addresses.VPN, true))
	}

	@Test
	fun typedAddresses() {
		assertEquals("http://192.168.178.22:8097", Addresses.normalize(" 192.168.178.22 "))
		assertEquals("http://pi:1234", Addresses.normalize("pi:1234/"))
		assertEquals("https://core.example", Addresses.normalize("https://core.example"))
		assertNull(Addresses.normalize("  "))
		assertTrue(Addresses.isDefault(Addresses.VPN))
		assertEquals(Addresses.Where.Vpn, Addresses.where(Addresses.VPN))
		assertEquals(Addresses.Where.Vpn, Addresses.where(Addresses.HOME, vpn = true))
		assertEquals(Addresses.Where.Home, Addresses.where(Addresses.HOME))
	}
}

/** Answers shaped like pcore/server/pshell_core's. */
class ParsingTest {
	@Test
	fun account() {
		val me = Account.of(parseJson("""{"user": {"name": "lu", "role": "admin", "totp": true}, "device": null, "confirmed_until": 0}"""))
		assertEquals(Account("lu", "admin", true), me)
		assertNull(Account.of(parseJson("""{"user": null, "device": {"id": "dev_x"}}""")))
	}

	@Test
	fun power() {
		val pcs = Pc.list(parseJson("""{"devices": [{"id": "dev_a", "name": "iseeu", "kind": "pc", "mac": "aa:bb:cc:dd:ee:ff", "ip": "10.8.0.3",
			"online": true, "since": 1.0, "last_seen": null, "session": true, "user": "lu", "stream": false, "host": "iseeu", "waking": false, "ticket": null},
			{"id": "dev_b", "name": "cogi", "kind": "laptop", "mac": "", "ip": "", "online": false, "session": false, "user": "", "waking": true}]}"""))
		assertEquals(2, pcs.size)
		assertTrue(pcs[0].online && pcs[0].session)
		assertEquals("10.8.0.3", pcs[0].ip)
		assertTrue(pcs[1].waking)
		assertFalse(pcs[1].online)
	}

	@Test
	fun devicesAndSessions() {
		val devices = Device.list(parseJson("""{"devices": [{"id": "dev_p", "name": "Pixel", "kind": "phone", "scopes": {"core": ["read"]}, "mac": "",
			"created": 1700000000.5, "by": "lu", "owner": "lu", "last_seen": null, "last_ip": "", "last_service": "", "online": false, "imported": false}]}"""))
		assertEquals("Pixel", devices[0].name)
		assertNull(devices[0].lastSeen)
		assertEquals(1700000000.5, devices[0].created!!, 0.0)
		val sessions = Session.list(parseJson("""{"sessions": [{"id": "h", "user": "lu", "created": 1, "expires": 2, "ip": "192.168.178.5",
			"agent": "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0", "last_seen": 3, "confirmed_until": 0, "current": true}]}"""))
		assertEquals("Firefox", sessions[0].browser)
		assertTrue(sessions[0].current)
	}

	@Test
	fun vault() {
		val state = VaultState.of(parseJson("""{"exists": true, "epoch": 3, "rekey": false, "recovery": true, "recovery_pub": "AAAA",
			"me": {"state": "active", "epoch": 3, "wrapped": "c2VhbGVk"},
			"devices": [{"device": "dev_me", "name": "Galaxy", "state": "active", "epoch": 3, "pubkey": "k1", "created": 10.0, "approved_by": "created"},
			{"device": "dev_t", "name": "Tablet", "state": "pending", "epoch": 0, "pubkey": "k2", "created": 20.0, "approved_by": ""}]}"""))
		assertTrue(state.inVault)
		assertEquals(3, state.epoch)
		assertEquals(listOf("dev_t"), state.pending.map { it.device })
		assertEquals(1, state.active.size)
		val outside = VaultState.of(parseJson("""{"exists": false, "epoch": 0, "rekey": false, "recovery": false, "recovery_pub": "", "me": null, "devices": []}"""))
		assertNull(outside.meState)
		assertFalse(outside.inVault)
		val waiting = VaultState.of(parseJson("""{"exists": true, "epoch": 1, "me": {"state": "pending", "epoch": 0, "wrapped": ""}, "devices": []}"""))
		assertEquals("pending", waiting.meState)
		assertFalse(waiting.inVault)
	}

	@Test
	fun syncPage() {
		val page = SyncPage.of(parseJson("""{"records": [{"id": "a", "seq": 1, "fields": {"user": {"v": 1}}, "clocks": {}},
			{"id": "b", "seq": 2, "fields": {"_deleted": true}, "clocks": {}}], "changes": [], "cursor": 2, "more": true, "reset": false}"""))
		assertEquals(setOf("a"), page.live)
		assertEquals(setOf("b"), page.gone)
		assertEquals(2L, page.cursor)
		assertTrue(page.more)
	}

	@Test
	fun services() {
		val list = Service.list(parseJson("""{"services": [{"name": "nas", "title": "NAS", "icon": "folder", "state": "up",
			"container": {"state": "running", "mem": 325058560, "mem_limit": 734003200}},
			{"name": "wg-easy", "title": "", "icon": "vpn", "state": "down", "container": null}]}"""))
		assertEquals("NAS", list[0].title)
		assertEquals(0.44f, list[0].fill!!, 0.01f)
		assertEquals("wg-easy", list[1].title)
		assertNull(list[1].fill)
		assertEquals("310 MB", Format.mb(list[0].mem!!))
	}

	@Test
	fun health() {
		val sample = Sample.of(parseJson("""{"at": 5, "mem_total": 7987, "mem_available": 5837, "temp": 51.2, "load1": 0.52,
			"disk": {"used": 61, "total": 100}, "containers": {}}"""))!!
		assertEquals(2150.0, sample.memUsedMb!!, 0.1)
		assertEquals(0.61f, sample.diskFill!!, 0.001f)
		assertEquals("2.1 / 7.8 GB", Format.gb(sample.memUsedMb!!, sample.memTotal!!))
		assertNull(Sample.of(parseJson("null")))
		assertEquals(1, Sample.history(parseJson("""{"samples": [{"at": 1, "mem_total": 1}], "step": 0}""")).size)
	}

	@Test
	fun logAndErrors() {
		val log = LogEntry.list(parseJson("""{"log": [{"at": 1765185120, "kind": "login", "who": "lu", "ip": "192.168.178.5", "detail": {"address": "192.168.178.22"}}]}"""))
		assertEquals("lu", log[0].who)
		assertEquals("9:12", Format.time(1765185120.0, zone = ZoneOffset.UTC))
		val error = ApiError.of(403, parseJson("""{"error": "Confirm with your password first", "code": "confirm"}"""))
		assertEquals("confirm", error.code)
		assertEquals("totp", ApiError.of(401, parseJson("""{"need": "totp", "error": "The code from the app", "code": "totp"}""")).code)
	}

	@Test
	fun ago() {
		assertEquals("Just now", Format.ago(100.0, now = 130.0))
		assertEquals("3 min ago", Format.ago(0.5, now = 180.5))
		assertEquals("2 h ago", Format.ago(1.0, now = 7201.0))
		assertEquals("Never", Format.ago(null))
		assertEquals("Nov 12", Format.date(1762905600.0, ZoneOffset.UTC))
	}
}

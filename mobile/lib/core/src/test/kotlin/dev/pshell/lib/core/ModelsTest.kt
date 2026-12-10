package dev.pshell.lib.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
	@Test
	fun devicesCarryAccessAndGrants() {
		val list = Device.list(parseJson("""{"devices": [
			{"id": "d1", "name": "windows", "kind": "pc", "access": "own", "member": "lu",
			 "grants": [{"user": "ev", "level": "control", "by": "lu", "created": 1}]},
			{"id": "d2", "name": "tower", "kind": "pc", "access": "view", "member": "lu"},
			{"id": "d3", "name": "old", "kind": "phone"}
		]}"""))
		assertEquals(listOf(Grant("ev", "control")), list[0].grants)
		assertTrue(list[0].own)
		assertTrue(list[1].granted)
		assertEquals("lu", list[1].member)
		assertEquals(emptyList<Grant>(), list[1].grants)
		assertEquals("own", list[2].access)
	}

	@Test
	fun viewOnlyPcsDoNotSteer() {
		val pcs = Pc.list(parseJson("""{"devices": [{"id": "a", "access": "view"}, {"id": "b", "access": "control"}, {"id": "c"}]}"""))
		assertFalse(pcs[0].steer)
		assertTrue(pcs[1].steer)
		assertTrue(pcs[2].steer)
	}
}

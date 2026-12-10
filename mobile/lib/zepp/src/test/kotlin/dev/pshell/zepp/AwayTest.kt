package dev.pshell.zepp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AwayTest {
	private val now = 1_000_000_000L
	private val idle = Away.Phone(inUse = false, since = now - 60_000)
	private val atPhone = Away.Phone(inUse = true, since = now - 600_000)
	private val justPut = Away.Phone(inUse = false, since = now - 5_000)
	private val atPc = Away.Pc(linked = true, away = false)
	private val pcAway = Away.Pc(linked = true, away = true)
	private val pcOff = Away.Pc(linked = false, away = false)

	@Test
	fun phoneNotificationsOnlyWhenAwayFromBoth() {
		assertTrue(Away.phoneNotification(true, idle, listOf(pcAway, pcOff), now))
		assertTrue(Away.phoneNotification(true, idle, emptyList(), now))
		assertFalse(Away.phoneNotification(true, atPhone, listOf(pcAway), now))
		assertFalse(Away.phoneNotification(true, idle, listOf(pcAway, atPc), now))
		// just put down: not yet
		assertFalse(Away.phoneNotification(true, justPut, listOf(pcAway), now))
		// the link is not the phone's: the PC delivers
		assertFalse(Away.phoneNotification(false, idle, listOf(pcAway), now))
	}

	@Test
	fun pcNotificationsWhenThePhoneIsAway() {
		assertTrue(Away.pcNotification(true, idle, pcAway, now))
		assertFalse(Away.pcNotification(true, atPhone, pcAway, now))
		assertFalse(Away.pcNotification(true, idle, atPc, now))
		assertFalse(Away.pcNotification(false, idle, pcAway, now))
	}

	@Test
	fun eachNotificationOnce() {
		val f = Forwarded()
		val id = f.post("0|com.whatsapp|1|null|10", "WhatsApp", "Anna", "Hi", now)
		assertNotNull(id)
		// re-posted unchanged: nothing
		assertNull(f.post("0|com.whatsapp|1|null|10", "WhatsApp", "Anna", "Hi", now + 1000))
		// a new line in the same chat: the same watch id again
		assertEquals(id, f.post("0|com.whatsapp|1|null|10", "WhatsApp", "Anna", "Hi\nThere", now + 2000))
		// the same text by another path within a minute: nothing
		assertNull(f.post("pc:cogi:100012", "WhatsApp", "Anna", "Hi\nThere", now + 3000))
		// a minute later it may come again
		assertNotNull(f.post("pc:cogi:100013", "WhatsApp", "Anna", "Hi\nThere", now + 70_000))
	}

	@Test
	fun removalsAndDismissalsFindTheirOtherEnd() {
		val f = Forwarded()
		val phone = f.post("k1", "Mail", "Bill", "Due", now)!!
		val pc = f.post("pc:cogi:100001", "Shell", "Update done", "", now)!!
		assertTrue(pc and 0x40000000 != 0)
		assertFalse(phone and 0x40000000 != 0)
		assertEquals(phone, f.removed("k1"))
		assertNull(f.removed("k1"))
		assertEquals("pc:cogi:100001", f.dismissed(pc))
		assertNull(f.dismissed(pc))
	}

	@Test
	fun thePcsCopiesOnThePhoneAreNotPhoneNotifications() {
		// the base app (netcore) shows a PC's notification with the tag "pc";
		// the PC path already sends it, the listener must not send it again
		assertTrue(Away.pcCopy("dev.pshell.core", "pc"))
		assertTrue(Away.pcCopy("dev.pshell.app", "pc"))
		assertFalse(Away.pcCopy("dev.pshell.core", "ask"))
		assertFalse(Away.pcCopy("com.whatsapp", "pc"))
		assertFalse(Away.pcCopy("com.whatsapp", null))
		// as it was: the two copies differ in their app label, so the text
		// check alone lets both through
		val f = Forwarded()
		assertNotNull(f.post("pc:cogi:100012", "Thunderbird", "Bill", "Due", now))
		assertNotNull(f.post("0|dev.pshell.core|77|pc|10321", "pshell", "Bill", "Due", now + 500))
	}

	@Test
	fun anUnlockEndsTheAwayTheLockStarted() {
		// locked, topic not heard yet: away
		assertTrue(Away.pcAway(null, true))
		// the topic says away (idle), session unlocked: still away
		assertTrue(Away.pcAway(true, false))
		// back at the PC: the topic says present and the lock is gone
		assertFalse(Away.pcAway(false, false))
		// nothing known: present (the watch gets nothing rather than too much)
		assertFalse(Away.pcAway(null, null))
	}

	@Test
	fun aLockedPcIsPresentAgainAfterTheUnlock() {
		// as it was (WatchService): away = the last away || locked, so without a
		// word of the topic (its plugin off, not delivered) an unlock never ended it
		var old = false
		old = old || true // locked
		old = old || false // unlocked
		assertTrue(old)
		val p = Presence()
		p.locked("cogi", true)
		assertTrue(p.pcs().getValue("cogi").away)
		p.locked("cogi", false)
		assertFalse(p.pcs().getValue("cogi").away)
		// the topic's word and the lock each count, in either order
		p.said("cogi", true)
		assertTrue(p.pcs().getValue("cogi").away)
		p.locked("cogi", true)
		p.said("cogi", false)
		assertTrue(p.pcs().getValue("cogi").away)
		p.locked("cogi", false)
		assertFalse(p.pcs().getValue("cogi").away)
		p.gone("cogi")
		assertTrue(p.pcs().isEmpty())
	}
}

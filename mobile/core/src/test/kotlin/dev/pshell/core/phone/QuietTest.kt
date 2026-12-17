package dev.pshell.core.phone

import dev.pshell.core.phone.QuietRule.Pc
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietTest {
	private val now = 1_800_000_000_000L
	private val atPc = Pc("away", away = false, watch = false, locked = false)
	private val awayNoWatch = Pc("away", away = true, watch = false, locked = false)
	private val awayWatch = Pc("away", away = true, watch = true, locked = false)

	@Test fun thePhoneInHandRings() {
		assertFalse(QuietRule.quiet(true, now - 60_000, listOf(atPc), now))
		assertFalse(QuietRule.quiet(false, now - 10_000, listOf(atPc), now))
	}

	@Test fun atThePcThePhoneIsQuiet() {
		assertTrue(QuietRule.quiet(false, now - 60_000, listOf(atPc), now))
		assertTrue(QuietRule.quiet(false, now - 60_000, listOf(awayNoWatch, atPc), now))
	}

	@Test fun aLockedPcIsNobodyThere() {
		assertFalse(QuietRule.quiet(false, now - 60_000, listOf(atPc.copy(locked = true)), now))
	}

	@Test fun awayFromAllTheWatchHasThem() {
		assertTrue(QuietRule.quiet(false, now - 60_000, listOf(awayWatch), now))
		assertFalse(QuietRule.quiet(false, now - 60_000, listOf(awayNoWatch), now))
	}

	@Test fun noWordOfAnyPcRingsAsAlways() {
		assertFalse(QuietRule.quiet(false, now - 60_000, emptyList(), now))
		assertFalse(QuietRule.quiet(false, now - 60_000, listOf(Pc("away", null, true, false)), now))
	}

	@Test fun coresWordComesFirst() {
		// core says quiet though no PC is linked (out of the house, the watch on the phone)
		assertTrue(QuietRule.decide(false, now - 60_000, true, emptyList(), now))
		// core says ring though a linked PC says the user sits there
		assertFalse(QuietRule.decide(false, now - 60_000, false, listOf(atPc), now))
		// in hand: rings whatever core said last
		assertFalse(QuietRule.decide(true, now - 60_000, true, listOf(atPc), now))
		// core not reached: the link's word
		assertTrue(QuietRule.decide(false, now - 60_000, null, listOf(atPc), now))
	}

	@Test fun mirrorAlwaysKeepsThePhoneRingingAtThePc() {
		assertFalse(QuietRule.quiet(false, now - 60_000, listOf(atPc.copy(mode = "always")), now))
	}
}

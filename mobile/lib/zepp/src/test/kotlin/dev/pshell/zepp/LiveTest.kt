package dev.pshell.zepp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Live heart rate and buzz, against what scripts/amazfit/zepp/protocol.py sends. */
class LiveTest {
	private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
	private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

	@Test
	fun commands() {
		assertEquals("0401", HeartRate.command(HeartRate.START).hex())
		assertEquals("0402", HeartRate.command(HeartRate.CONTINUE).hex())
		assertEquals("0400", HeartRate.command(HeartRate.STOP).hex())
	}

	@Test
	fun measurement() {
		assertEquals(72, HeartRate.parse(hex("0048")))
		assertEquals(180, HeartRate.parse(hex("00b4")))
		assertEquals(45, HeartRate.parse(hex("002d")))
		assertEquals(130, HeartRate.parse(hex("018200")))
		assertNull(HeartRate.parse(hex("0000")))
		assertNull(HeartRate.parse(hex("00")))
		assertNull(HeartRate.parse(hex("0182")))
		assertNull(HeartRate.parse(hex("01ff01")))
	}

	@Test
	fun buzzMatchesThePc() {
		// protocol.py vibration(4, [150], test=True) and vibration(4, [250, 120, 250, 120, 500], test=True)
		assertEquals("030401010196000000", Buzz.command(listOf(150)).hex())
		assertEquals("030401010196000000", Buzz.command(Buzz.Kind.SET_DONE.onOff).hex())
		assertEquals("0304010103fa007800fa007800f4010000", Buzz.command(Buzz.Kind.REST_OVER.onOff).hex())
		assertEquals("030401010110270000", Buzz.command(listOf(20_000)).hex())
	}
}

package dev.pshell.work

import dev.pshell.work.data.Agent
import dev.pshell.work.data.Pushed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PushedTest {
	@Test
	fun waitingFromThePc() {
		val agent = Pushed.waiting("pc-1", "cogi", """{"window":42,"agent":"Claude","topic":"pshell","question":"Run the tests?","waitingSince":1765400000000,"host":"cogi-laptop"}""")!!
		assertEquals(Agent("pc-1", "cogi-laptop", 42, "Claude", "waiting", "pshell", "Run the tests?", 0, 1765400000000), agent)
		val bare = Pushed.waiting("pc-1", "cogi", """{"window":7}""")!!
		assertEquals("cogi", bare.pcName)
		assertEquals("Agent", bare.agent)
		assertNull(Pushed.waiting("pc-1", "cogi", """{"agent":"Claude"}"""))
		assertNull(Pushed.waiting("pc-1", "cogi", "nonsense"))
	}

	@Test
	fun resolvedWindow() {
		assertEquals(42, Pushed.window("""{"window":42}"""))
		assertNull(Pushed.window("{}"))
		assertNull(Pushed.window(""))
	}

	@Test
	fun theListFollows() {
		val busy = Agent("pc-1", "cogi", 42, "Claude", "busy", "pshell", "", 1000, 0)
		val other = Agent("pc-2", "box", 42, "Codex", "busy", "api", "", 2000, 0)
		val pushed = Agent("pc-1", "cogi", 42, "Claude", "waiting", "pshell", "Deploy?", 0, 3000)
		val taken = Pushed.take(listOf(other, busy), pushed)
		assertEquals(listOf(pushed.copy(since = 1000), other), taken)
		val back = Pushed.resolve(taken, "pc-1", 42)
		assertEquals(Agent("pc-1", "cogi", 42, "Claude", "busy", "pshell", "", 1000, 0), back[0])
		assertEquals(other, back[1])
		// another PC's window of the same number stays as it is
		assertEquals(taken, Pushed.resolve(taken, "pc-3", 42))
	}
}

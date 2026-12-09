package dev.pshell.chat

import dev.pshell.chat.data.Answer
import dev.pshell.chat.data.Ref
import dev.pshell.chat.data.Stream
import dev.pshell.lib.core.parseJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The events of the topic `chat` as each provider's answer comes through chat.py. */
class StreamTest {
	private fun run(ref: Ref, vararg events: Pair<String, String>): Answer {
		var answer = Answer("a1", "chat-1", ref, 0)
		var now = 1_000L
		for ((name, data) in events) {
			answer = Stream.apply(answer, name, parseJson(data), now)
			now += 1_000
		}
		return answer
	}

	@Test
	fun ollamaThinksThenAnswers() {
		val answer = run(
			Ref("ollama", "qwen3:14b", "iseeu"),
			"thinking" to """{"id":"a1","text":"The user "}""",
			"thinking" to """{"id":"a1","text":"asks about caches."}""",
			"thinking" to """{"id":"a1","text":" Fine."}""",
			"delta" to """{"id":"a1","text":"Run "}""",
			"delta" to """{"id":"a1","text":"`cache:clear`."}""",
			"done" to """{"id":"a1"}""",
		)
		assertEquals("Run `cache:clear`.", answer.text)
		assertEquals("The user asks about caches. Fine.", answer.thinking)
		assertEquals(3L, answer.thought)
		assertTrue(answer.done)
		assertFalse(answer.stopped)
		assertEquals("", answer.error)
	}

	@Test
	fun ollamaThinkingInline() {
		val answer = run(
			Ref("ollama", "deepseek-r1:14b", "iseeu"),
			"delta" to """{"id":"a1","text":"<think>\nhm"}""",
			"delta" to """{"id":"a1","text":"m</think>\n\nYes."}""",
			"done" to """{"id":"a1"}""",
		)
		assertEquals("Yes.", answer.text)
		assertEquals("hmm", answer.thinking)
	}

	@Test
	fun claudeThinkingThenText() {
		val answer = run(
			Ref("claude", "sonnet", "cogi"),
			"thinking" to """{"id":"a1","text":"Short greeting."}""",
			"delta" to """{"id":"a1","text":"Hello, fri"}""",
			"delta" to """{"id":"a1","text":"endly world!"}""",
			"done" to """{"id":"a1"}""",
		)
		assertEquals("Hello, friendly world!", answer.text)
		assertEquals("Short greeting.", answer.thinking)
		assertEquals(1L, answer.thought)
	}

	@Test
	fun codexWholeMessage() {
		val answer = run(
			Ref("codex", "", "cogi"),
			"delta" to """{"id":"a1","text":"Hello to you!"}""",
			"done" to """{"id":"a1"}""",
		)
		assertEquals("Hello to you!", answer.text)
		assertEquals("", answer.thinking)
		assertEquals(0L, answer.thought)
	}

	@Test
	fun otherIdsAndLateEventsDoNothing() {
		val answer = run(
			Ref("ollama", "llama3.1:8b", "iseeu"),
			"delta" to """{"id":"other","text":"no"}""",
			"delta" to """{"id":"a1","text":"yes"}""",
			"done" to """{"id":"a1"}""",
			"delta" to """{"id":"a1","text":" late"}""",
		)
		assertEquals("yes", answer.text)
	}

	@Test
	fun doneWithErrorOrStopped() {
		val failed = run(Ref("claude", "opus", "cogi"), "done" to """{"id":"a1","error":"Not logged in"}""")
		assertTrue(failed.done)
		assertEquals("Not logged in", failed.error)
		val stopped = run(Ref("ollama", "llama3.1:8b", "iseeu"), "delta" to """{"id":"a1","text":"Half"}""", "done" to """{"id":"a1","stopped":true}""")
		assertTrue(stopped.stopped)
		assertEquals("Half", stopped.text)
	}
}

package dev.pshell.chat

import dev.pshell.chat.data.Defaults
import dev.pshell.chat.data.Ref
import dev.pshell.chat.data.Setting
import dev.pshell.chat.data.json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultsTest {
	private val qwen = Ref("ollama", "qwen2.5-coder:14b", "iseeu")
	private val sonnet = Ref("claude", "sonnet", "cogi")
	private val llava = Ref("ollama", "llava:7b", "cogi")
	private val cli = mapOf("claude" to listOf("cogi", "iseeu"), "codex" to listOf("cogi"))

	@Test
	fun defaultWhenItsPcIsOn() {
		val use = Defaults.resolve(Setting(qwen, sonnet), listOf("iseeu", "cogi"), cli)!!
		assertEquals(qwen, use.ref)
		assertFalse(use.fallback)
		assertFalse(use.wake)
	}

	@Test
	fun fallbackWhenTheDefaultsPcIsOff() {
		val use = Defaults.resolve(Setting(qwen, llava), listOf("cogi"), cli)!!
		assertEquals(llava, use.ref)
		assertTrue(use.fallback)
	}

	@Test
	fun bothOffTheDefaultToWake() {
		val use = Defaults.resolve(Setting(qwen, llava), emptyList(), cli)!!
		assertEquals(qwen, use.ref)
		assertTrue(use.wake)
	}

	@Test
	fun claudeRunsOnAnyPcWithTheCli() {
		val use = Defaults.resolve(Setting(sonnet, qwen), listOf("ISEEU"), cli)!!
		assertEquals(Ref("claude", "sonnet", "iseeu"), use.ref)
		assertFalse(use.fallback)
		assertEquals(sonnet, Defaults.usable(sonnet, listOf("cogi", "iseeu"), cli))
		assertNull(Defaults.usable(Ref("codex", "", "cogi"), listOf("iseeu"), cli))
	}

	@Test
	fun noneSetOrOnlyAFallback() {
		assertNull(Defaults.resolve(Setting.None, listOf("iseeu"), cli))
		assertEquals(llava, Defaults.resolve(Setting(null, llava), listOf("cogi"), cli)!!.ref)
	}

	@Test
	fun theRecord() {
		val fields = Defaults.fields(Setting(qwen, sonnet), 42)
		assertEquals(mapOf("kind" to "default", "provider" to "ollama", "model" to "qwen2.5-coder:14b", "pc" to "iseeu",
			"fbProvider" to "claude", "fbModel" to "sonnet", "fbPc" to "cogi", "at" to 42L), fields)
		assertEquals(Setting(qwen, sonnet), Defaults.of(json(fields) as JsonObject))
		// Codex's default model has no name
		val codex = Defaults.of(json(Defaults.fields(Setting(Ref("codex", "", "cogi"), null), 1)) as JsonObject)
		assertEquals(Ref("codex", "", "cogi"), codex.default)
		assertNull(codex.fallback)
	}
}

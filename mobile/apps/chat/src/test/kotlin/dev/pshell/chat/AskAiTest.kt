package dev.pshell.chat

import dev.pshell.chat.data.AskAction
import dev.pshell.chat.data.AskAi
import dev.pshell.chat.data.LocalModel
import dev.pshell.chat.data.Names
import dev.pshell.chat.data.PcModels
import dev.pshell.chat.data.Pull
import dev.pshell.chat.data.Ref
import dev.pshell.chat.data.Tool
import dev.pshell.chat.data.ToolModel
import dev.pshell.lib.core.parseJson
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class AskAiTest {
	@Test
	fun promptsAsTheLaunchersAi() {
		assertEquals(
			"Verbessere Formulierung, Rechtschreibung und Grammatik des Textes aus der Zwischenablage. Behalte Sprache, Bedeutung und Ton bei und gib nur den verbesserten Text aus.\n\n<attached_file name=\"Clipboard\">\nThanks for the reply.\nBye\n</attached_file>",
			AskAi.content(AskAction.Improve, "Thanks for the reply.\r\nBye"),
		)
		assertEquals(
			"Erkläre den Text aus der Zwischenablage verständlich. Antworte auf Deutsch.\n\n<attached_file name=\"Clipboard\">\nx\n</attached_file>",
			AskAi.content(AskAction.Explain, "x"),
		)
		assertEquals("Fasse den Text aus der Zwischenablage kurz und präzise zusammen. Antworte auf Deutsch.", AskAction.Summarize.prompt)
		assertEquals("Schreibe einen passenden Antwortentwurf auf die Nachricht aus der Zwischenablage. Antworte auf Deutsch.", AskAction.Reply.prompt)
		assertEquals(
			"Is this polite?\n\n(Bezieht sich auf den Text aus der Zwischenablage. Antworte auf Deutsch, sofern nicht anders verlangt.)\n\n<attached_file name=\"Clipboard\">\nx\n</attached_file>",
			AskAi.content(AskAi.custom(" Is this polite? "), "x"),
		)
		assertEquals(listOf("Explain", "Summarize", "Improve wording", "Reply draft"), AskAction.entries.map { it.label })
	}

	@Test
	fun prettyNames() {
		assertEquals("qwen2.5-coder 14B", Names.pretty("qwen2.5-coder:14b"))
		assertEquals("llava 7B", Names.pretty("llava:7b"))
		assertEquals("gemma2", Names.pretty("gemma2:latest"))
		assertEquals("gemma2", Names.pretty("gemma2"))
		assertEquals("qwen3 30b-a3b", Names.pretty("qwen3:30b-a3b"))
		assertEquals("phi3 3.8B", Names.pretty("hf.co/me/phi3:3.8b"))
		val tools = listOf(Tool("claude", "Claude Code", listOf(ToolModel("opus", "Opus 5.5", ""))), Tool("codex", "Codex", listOf(ToolModel("", "Default model", "from Codex's config"))))
		assertEquals("Opus 5.5", Names.model(Ref("claude", "opus", "cogi"), tools))
		assertEquals("Sonnet", Names.model(Ref("claude", "sonnet", "cogi"), tools))
		assertEquals("Default model", Names.model(Ref("codex", "", "cogi"), tools))
		assertEquals("qwen2.5-coder", Names.short(Ref("ollama", "qwen2.5-coder:14b", "iseeu")))
		assertEquals("Opus", Names.short(Ref("claude", "opus", "cogi"), tools))
	}

	@Test
	fun sizesAndTimes() {
		assertEquals("9.0 GB", Names.bytes(9L * 1073741824))
		assertEquals("5.6 of 9.0 GB · 38 MB/s · 1 min", Names.pull(Pull("deepseek-r1:14b", "pulling", (5.6 * 1073741824).toLong(), 9L * 1073741824, 38.0 * 1048576, 70.0)))
		assertEquals("last used Nov 2", Names.lastUsed(java.time.LocalDate.of(2026, 11, 2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), ZoneOffset.UTC))
	}

	@Test
	fun modelsAnswer() {
		val pc = PcModels.of(parseJson("""{"host":"cogi","gpu":"CPU","ollama":true,
			"models":[{"name":"llava:7b","size":4700000000,"vision":true,"loaded":true,"used":5}],
			"disk":{"used":22,"free":148},
			"tools":[{"provider":"codex","label":"Codex","models":[{"id":"","name":"Default model","note":"from Codex's config"}]}],
			"pulls":[{"model":"gemma2:9b","status":"pulling","completed":1,"total":2,"speed":3,"eta":4}]}"""))!!
		assertEquals("cogi", pc.host)
		assertEquals(LocalModel("llava:7b", 4700000000, "", "", true, false, true, 5), pc.models[0])
		assertEquals(148L, pc.free)
		assertEquals("Default model", pc.tool("codex")!!.models[0].name)
		assertEquals(0.5f, pc.pulls[0].fraction)
	}
}

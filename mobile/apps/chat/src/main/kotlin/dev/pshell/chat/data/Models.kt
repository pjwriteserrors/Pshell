package dev.pshell.chat.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import java.util.Locale

/** A model somewhere: Ollama's on a PC, or Claude Code's / Codex's run on a PC. */
data class Ref(val provider: String, val model: String, val pc: String) {
	val isCli get() = provider == CLAUDE || provider == CODEX

	companion object {
		const val OLLAMA = "ollama"
		const val CLAUDE = "claude"
		const val CODEX = "codex"
	}
}

/** One of Ollama's models on a PC (`chat models` › models). */
data class LocalModel(
	val name: String, val size: Long, val parameters: String, val family: String,
	val vision: Boolean, val thinking: Boolean, val loaded: Boolean, val used: Long,
)

/** A model of Claude Code or Codex (`chat models` › tools › models). */
data class ToolModel(val id: String, val name: String, val note: String)

data class Tool(val provider: String, val label: String, val models: List<ToolModel>)

/** An install that runs (`ollama pull`). */
data class Pull(val model: String, val status: String, val completed: Long, val total: Long, val speed: Double, val eta: Double, val error: String = "") {
	val fraction: Float get() = if (total > 0) (completed.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** What a PC's phone daemon said to `chat models`. */
data class PcModels(
	val host: String, val gpu: String, val ollama: Boolean, val models: List<LocalModel>,
	val used: Long, val free: Long, val tools: List<Tool>, val pulls: List<Pull>,
) {
	fun tool(provider: String): Tool? = tools.firstOrNull { it.provider == provider }

	companion object {
		fun of(json: JsonElement?): PcModels? {
			val host = json["host"].str
			if (host.isEmpty()) return null
			return PcModels(
				host, json["gpu"].str, json["ollama"].bool,
				json["models"].list.mapNotNull {
					val name = it["name"].str
					if (name.isEmpty()) null
					else LocalModel(name, it["size"].long, it["parameters"].str, it["family"].str, it["vision"].bool, it["thinking"].bool, it["loaded"].bool, it["used"].long)
				},
				json["disk"]["used"].long, json["disk"]["free"].long,
				json["tools"].list.mapNotNull { tool ->
					val provider = tool["provider"].str
					if (provider.isEmpty()) null
					else Tool(provider, tool["label"].str.ifEmpty { Names.toolLabel(provider) }, tool["models"].list.map { ToolModel(it["id"].str, it["name"].str, it["note"].str) })
				},
				json["pulls"].list.map(::pullOf).filter { it.model.isNotEmpty() },
			)
		}

		fun pullOf(json: JsonElement?) = Pull(json["model"].str, json["status"].str, json["completed"].long, json["total"].long, json["speed"].num ?: 0.0, json["eta"].num ?: 0.0, json["error"].str)
	}
}

/** How models, sizes and times are written in the app. */
object Names {
	private val size = Regex("^\\d+(\\.\\d+)?[bmkBMK]$")

	/** "qwen2.5-coder:14b" → "qwen2.5-coder 14B", "gemma2:latest" → "gemma2" */
	fun pretty(name: String): String {
		val at = name.lastIndexOf(':')
		if (at < 0) return name
		val base = name.substring(0, at).substringAfterLast('/')
		val tag = name.substring(at + 1)
		return when {
			tag.isEmpty() || tag == "latest" -> base
			size.matches(tag) -> "$base ${tag.uppercase(Locale.ROOT)}"
			else -> "$base $tag"
		}
	}

	/** the widget's chip: "qwen2.5-coder", "Sonnet" */
	fun short(ref: Ref, tools: List<Tool> = emptyList()): String = when (ref.provider) {
		Ref.OLLAMA -> ref.model.substringBefore(':').substringAfterLast('/')
		else -> toolModel(ref, tools).substringBefore(' ')
	}

	fun toolLabel(provider: String) = when (provider) {
		Ref.CLAUDE -> "Claude Code"
		Ref.CODEX -> "Codex"
		else -> provider
	}

	/** a model of Claude/Codex by what the PCs said ("Opus 5.5"), else from its id */
	fun toolModel(ref: Ref, tools: List<Tool>): String {
		tools.firstOrNull { it.provider == ref.provider }?.models?.firstOrNull { it.id == ref.model }?.name?.takeIf { it.isNotEmpty() }?.let { return it }
		return when {
			ref.model.isEmpty() -> if (ref.provider == Ref.CODEX) "Codex" else toolLabel(ref.provider)
			else -> ref.model.replaceFirstChar { it.titlecase(Locale.ROOT) }
		}
	}

	/** the name a model goes by in a pill: "qwen2.5-coder 14B", "Sonnet 5.5" */
	fun model(ref: Ref, tools: List<Tool> = emptyList()): String = if (ref.provider == Ref.OLLAMA) pretty(ref.model) else toolModel(ref, tools)

	/** "9.0 GB", "650 MB" */
	fun bytes(value: Long): String = when {
		value >= 1L shl 30 -> String.format(Locale.ROOT, "%.1f GB", value / 1073741824.0)
		value >= 1L shl 20 -> String.format(Locale.ROOT, "%.0f MB", value / 1048576.0)
		value > 0 -> String.format(Locale.ROOT, "%.0f KB", value / 1024.0)
		else -> "0 GB"
	}

	/** "22 GB" for whole sizes */
	fun gigabytes(value: Long): String = String.format(Locale.ROOT, "%.0f GB", value / 1073741824.0)

	/** "38 MB/s" */
	fun speed(bytesPerSecond: Double): String = if (bytesPerSecond >= 1048576) String.format(Locale.ROOT, "%.0f MB/s", bytesPerSecond / 1048576) else String.format(Locale.ROOT, "%.0f KB/s", bytesPerSecond / 1024)

	/** "1 min", "40 s", "1 h 5 min" */
	fun duration(seconds: Double): String {
		val s = seconds.toLong().coerceAtLeast(0)
		return when {
			s < 60 -> "$s s"
			s < 3600 -> "${(s + 30) / 60} min"
			else -> "${s / 3600} h ${(s % 3600) / 60} min"
		}
	}

	/** "5.6 of 9.0 GB · 38 MB/s · 1 min" */
	fun pull(pull: Pull): String {
		if (pull.total <= 0) return pull.status
		val parts = mutableListOf(tr("%.1f of %s", pull.completed / 1073741824.0, bytes(pull.total)))
		if (pull.speed > 0) parts += speed(pull.speed)
		if (pull.eta > 0) parts += duration(pull.eta)
		return parts.joinToString(" · ")
	}

	/** "now", "5 min", "2 h", "Mon", "3 Dec" */
	fun ago(at: Long, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
		if (at <= 0) return ""
		val seconds = (now - at) / 1000
		return when {
			seconds < 60 -> tr("now")
			seconds < 3600 -> "${seconds / 60} min"
			seconds < 86_400 -> "${seconds / 3600} h"
			seconds < 6 * 86_400 -> java.time.Instant.ofEpochMilli(at).atZone(zone).dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Lang.locale)
			else -> java.time.format.DateTimeFormatter.ofPattern("d MMM", Lang.locale).format(java.time.Instant.ofEpochMilli(at).atZone(zone))
		}
	}

	/** "last used Nov 2" */
	fun lastUsed(at: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
		if (at <= 0) "" else tr("last used %s", java.time.format.DateTimeFormatter.ofPattern("MMM d", Lang.locale).format(java.time.Instant.ofEpochMilli(at).atZone(zone)))
}

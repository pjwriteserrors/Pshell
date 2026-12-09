package dev.pshell.chat.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject

/** The default model for other apps and its fallback (record `default` of `chats`). */
data class Setting(val default: Ref?, val fallback: Ref?) {
	companion object {
		val None = Setting(null, null)
	}
}

/** What to use now: [ref] (its PC may have been swapped for one with the same CLI), from the fallback, its PC to be woken. */
data class Use(val ref: Ref, val fallback: Boolean, val wake: Boolean)

object Defaults {
	fun of(fields: JsonObject?): Setting {
		fields ?: return Setting.None
		fun ref(provider: String, model: String, pc: String) =
			if (provider.isEmpty() || (provider == Ref.OLLAMA && model.isEmpty())) null else Ref(provider, model, pc)
		return Setting(
			ref(fields["provider"].str, fields["model"].str, fields["pc"].str),
			ref(fields["fbProvider"].str, fields["fbModel"].str, fields["fbPc"].str),
		)
	}

	fun fields(setting: Setting, now: Long): Map<String, Any?> = mapOf(
		"kind" to "default",
		"provider" to setting.default?.provider.orEmpty(), "model" to setting.default?.model.orEmpty(), "pc" to setting.default?.pc.orEmpty(),
		"fbProvider" to setting.fallback?.provider.orEmpty(), "fbModel" to setting.fallback?.model.orEmpty(), "fbPc" to setting.fallback?.pc.orEmpty(),
		"at" to now,
	)

	/**
	 * An Ollama model where its PC is linked; Claude/Codex on its PC when
	 * linked, else on any linked PC that has the CLI (the same account).
	 * [linked]: the hosts linked now; [cli]: provider → the hosts that have it.
	 */
	fun usable(ref: Ref, linked: Collection<String>, cli: Map<String, Collection<String>>): Ref? {
		fun on(host: String) = linked.any { it.equals(host, ignoreCase = true) }
		if (!ref.isCli) return ref.takeIf { on(it.pc) }
		val hosts = cli[ref.provider].orEmpty().filter(::on)
		if (hosts.any { it.equals(ref.pc, ignoreCase = true) }) return ref
		return hosts.firstOrNull()?.let { ref.copy(pc = it) }
	}

	/** The default when it can be used, else the fallback, else the default with its PC to wake; null when none is set. */
	fun resolve(setting: Setting, linked: Collection<String>, cli: Map<String, Collection<String>>): Use? {
		val first = setting.default ?: setting.fallback ?: return null
		usable(first, linked, cli)?.let { return Use(it, false, false) }
		val second = setting.fallback?.takeIf { setting.default != null }
		if (second != null) usable(second, linked, cli)?.let { return Use(it, true, false) }
		return Use(first, false, true)
	}
}

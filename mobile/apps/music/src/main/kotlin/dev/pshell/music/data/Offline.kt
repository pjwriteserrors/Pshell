package dev.pshell.music.data

import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * Songs kept on the phone: a copy in the app's storage (`offline/songs/`)
 * with what the NAS said of it, plus its words and wave (`offline/meta/`),
 * so a kept song plays, shows its lyrics and its wave without the NAS.
 * Which songs belong here is OfflineSet's business; this only holds them.
 */
class Offline(private val folder: File, private val nas: Nas) {
	val kept = MutableStateFlow<Map<String, Kept>>(emptyMap())

	/** songs being fetched now, with how far (0..1) */
	val busy = MutableStateFlow<Map<String, Float>>(emptyMap())

	private val index = File(folder, "index.json")

	init {
		kept.value = runCatching { parseJson(index.readText()).list.map(Kept::of) }.getOrDefault(emptyList())
			.filter { File(it.file).exists() }.associateBy { it.path }
	}

	private fun save() {
		folder.mkdirs()
		val temporary = File(folder, "index.json.tmp")
		temporary.writeText(JsonArray(kept.value.values.map { it.json() }).toString())
		temporary.renameTo(index)
	}

	fun has(path: String) = path in kept.value

	fun file(path: String): File? = kept.value[path]?.let { File(it.file) }?.takeIf { it.exists() }

	fun bytes(): Long = kept.value.values.sumOf { it.size }

	private fun name(path: String) = Grouping.sha1(path).take(20)

	private fun meta(path: String, kind: String) = File(folder, "meta/${name(path)}.$kind")

	/** Fetches a song (again), with its `.lrc` when it has one. */
	suspend fun fetch(song: Song) {
		busy.value += song.path to 0f
		try {
			val extension = song.path.substringAfterLast('.', "audio").take(8)
			val target = File(folder, "songs/${name(song.path)}.$extension")
			nas.download(song.path, target) { done, total -> if (total > 0) busy.value += song.path to done.toFloat() / total }
			if (song.lrc) runCatching {
				nas.text(song.path.substringBeforeLast('.') + ".lrc")?.let { text -> meta(song.path, "lrc").also { it.parentFile?.mkdirs() }.writeText(text) }
			}
			synchronized(this) {
				kept.value += song.path to Kept(song.path, target.path, target.length(), song.mtime)
				save()
			}
		} finally {
			busy.value -= song.path
		}
	}

	fun drop(path: String) {
		val gone = kept.value[path] ?: return
		File(gone.file).delete()
		for (kind in listOf("lrc", "words.json", "wave.json")) meta(path, kind).delete()
		synchronized(this) {
			kept.value -= path
			save()
		}
	}

	/** The words of a kept song: its `.lrc`, else what was kept of the NAS's answer. */
	fun words(path: String): Words? {
		if (!has(path)) return null
		meta(path, "lrc").takeIf { it.exists() }?.let { return Lrc.words(it.readText()) }
		return meta(path, "words.json").takeIf { it.exists() }?.let { Words.of(parseJson(it.readText())) }
	}

	fun keepWords(path: String, words: Words) {
		if (!has(path) || !words.found) return
		runCatching { meta(path, "words.json").also { it.parentFile?.mkdirs() }.writeText(words.json().toString()) }
	}

	fun wave(path: String): List<Float>? =
		meta(path, "wave.json").takeIf { has(path) && it.exists() }?.let { file -> runCatching { parseJson(file.readText()).list.map { (it.num ?: 0.0).toFloat() } }.getOrNull() }

	fun keepWave(path: String, points: List<Float>) {
		if (!has(path) || points.isEmpty()) return
		runCatching { meta(path, "wave.json").also { it.parentFile?.mkdirs() }.writeText(JsonArray(points.map { JsonPrimitive(it) }).toString()) }
	}
}

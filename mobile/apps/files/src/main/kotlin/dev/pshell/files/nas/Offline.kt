package dev.pshell.files.nas

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import java.io.File
import java.io.IOException

/**
 * NAS files kept on the phone (Files › NAS, Phone › Offline): a copy in the app's storage and what the NAS said
 * of it (size, mtime). Opening one checks the NAS first and fetches it again
 * when it changed there; offline the copy opens.
 */
class NasOffline(private val folder: File, private val nas: Nas) {
	data class Pin(val path: String, val size: Long, val mtime: Long, val file: String)

	val pinned = MutableStateFlow<Map<String, Pin>>(emptyMap())

	/** paths being fetched right now, with how far (0..1) */
	val busy = MutableStateFlow<Map<String, Float>>(emptyMap())

	init {
		pinned.value = runCatching {
			parseJson(File(folder, "pins.json").readText()).list.map { Pin(it["path"].str, it["size"].long, it["mtime"].long, it["file"].str) }
		}.getOrDefault(emptyList()).filter { File(it.file).exists() }.associateBy { it.path }
	}

	private fun save() {
		folder.mkdirs()
		val text = JsonArray(pinned.value.values.map { json("path" to it.path, "size" to it.size, "mtime" to it.mtime, "file" to it.file) }).toString()
		val temporary = File(folder, "pins.json.tmp")
		temporary.writeText(text)
		temporary.renameTo(File(folder, "pins.json"))
	}

	fun has(path: String) = path in pinned.value

	fun file(path: String): File? = pinned.value[path]?.let { File(it.file) }?.takeIf { it.exists() }

	/** how many and how much ("12 files · 3.4 GB") */
	fun total(): Pair<Int, Long> = pinned.value.size to pinned.value.values.sumOf { it.size }

	suspend fun pin(path: String, size: Long, mtime: Long) {
		busy.value += path to 0f
		try {
			val target = File(folder, "${Nas.hash(path)}/${path.substringAfterLast('/')}")
			nas.download(path, target) { done, total -> if (total > 0) busy.value += path to done.toFloat() / total }
			pinned.value += path to Pin(path, size, mtime, target.path)
			save()
		} finally {
			busy.value -= path
		}
	}

	fun unpin(path: String) {
		val pin = pinned.value[path] ?: return
		File(pin.file).parentFile?.deleteRecursively()
		pinned.value -= path
		save()
	}

	/** The kept copy, fetched again first when the NAS has another one; null when not kept. */
	suspend fun fresh(path: String): File? {
		val pin = pinned.value[path] ?: return null
		val stat = try {
			nas.stat(path)
		} catch (error: IOException) {
			return File(pin.file) // offline: what there is
		} ?: return File(pin.file) // gone on the NAS: the copy stays until it is let go
		if (stat.size != pin.size || stat.mtime / 1000 != pin.mtime) {
			busy.value += path to 0f
			try {
				nas.download(path, File(pin.file))
				pinned.value += path to pin.copy(size = stat.size, mtime = stat.mtime / 1000)
				save()
			} finally {
				busy.value -= path
			}
		}
		return File(pin.file)
	}
}

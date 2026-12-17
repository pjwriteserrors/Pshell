package dev.pshell.files.data

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Thumbnails of PC files and shelf pictures: made by the PC's file manager
 * (`library thumb`), fetched as blobs through the base app, kept in memory
 * and on disk (by PC, path and mtime: a changed file gets a new one).
 */
class Thumbs(context: Context, private val repo: Repo) {
	private val memory = LruCache<String, ImageBitmap>(300)
	private val none = HashSet<String>()
	private val folder = File(context.cacheDir, "thumbs").apply { mkdirs() }
	private val gate = Semaphore(6)

	fun peek(key: String): ImageBitmap? = memory.get(key)

	fun keyOf(pc: String, entry: Entry) = "$pc|${entry.path}|${entry.mtime}"

	/** A file's thumbnail, null when the PC has none. */
	suspend fun of(pc: String, entry: Entry): ImageBitmap? =
		if (pc == Repo.NAS) load(keyOf(pc, entry), fetch = { repo.nas.bytes(repo.nas.thumbUrl(entry.path)) }) { "" }
		else load(keyOf(pc, entry)) { repo.thumb(pc, entry.path) }

	/** A picture a snapshot already offers as `/blob/…` (a shelf's). */
	suspend fun blob(pc: String, blob: String, key: String): ImageBitmap? = load("$pc|shelf|$key") { blob }

	private suspend fun load(key: String, fetch: (suspend () -> ByteArray?)? = null, where: suspend () -> String): ImageBitmap? {
		memory.get(key)?.let { return it }
		synchronized(none) { if (key in none) return null }
		return gate.withPermit {
			withContext(Dispatchers.IO) {
				memory.get(key)?.let { return@withContext it }
				val file = File(folder, Repo.digest(key))
				val bytes = if (file.isFile) file.readBytes() else if (fetch != null) {
					val fetched = runCatching { fetch() }.getOrNull()
					if (fetched == null) {
						synchronized(none) { none += key }
						return@withContext null
					}
					runCatching { file.writeBytes(fetched) }
					fetched
				} else {
					val blob = runCatching { where() }.getOrDefault("")
					val pc = key.substringBefore('|')
					val fetched = if (blob.isEmpty()) null else repo.core.blob(pc, blob, 4 shl 20)
					if (fetched == null) {
						if (blob.isEmpty()) synchronized(none) { none += key }
						return@withContext null
					}
					runCatching { file.writeBytes(fetched) }
					fetched
				}
				val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
				bitmap?.also { memory.put(key, it) }
			}
		}
	}

	/** On disk at most 200 MB, the oldest go. */
	fun trim() {
		val files = folder.listFiles().orEmpty().sortedBy { it.lastModified() }.toMutableList()
		var total = files.sumOf { it.length() }
		while (total > 200L shl 20 && files.isNotEmpty()) {
			val oldest = files.removeAt(0)
			total -= oldest.length()
			oldest.delete()
		}
	}
}

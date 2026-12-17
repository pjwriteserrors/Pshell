package dev.pshell.kitchen.data

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * A dish's picture: `img:<recipe id>` in `kitchen` (a saved recipe) or
 * `ki:<rid>:<n>` in `ai` (one Claude chose from a video or post, until the
 * import is saved); base64 JPEG, one record each.
 */
object Pictures {
	/** the base64 data of a key (set by Repo) */
	var source: (String) -> String? = { null }
	/** bumped when pictures may have changed, for what shows them */
	var version by mutableIntStateOf(0)
	private val cache = LruCache<String, ImageBitmap>(48)

	fun get(key: String): ImageBitmap? {
		if (key.isEmpty()) return null
		val data = source(key)?.takeIf { it.isNotEmpty() } ?: return null
		val id = "$key:${data.length}:${data.hashCode()}"
		cache.get(id)?.let { return it }
		val bytes = runCatching { Base64.decode(data, Base64.DEFAULT) }.getOrNull() ?: return null
		val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() ?: return null
		cache.put(id, bmp)
		return bmp
	}
}

package dev.pshell.chat.ui

import dev.pshell.lib.ui.tr
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import dev.pshell.chat.data.Repo
import java.io.ByteArrayOutputStream
import java.io.IOException

/** What was picked to send along: pictures made small enough (JPEG, 1280 px), text files read. */
object Attach {
	fun name(context: Context, uri: Uri): String = runCatching {
		context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
	}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: tr("file")

	fun read(context: Context, uri: Uri): Repo.Pending {
		val name = name(context, uri)
		val type = context.contentResolver.getType(uri).orEmpty()
		if (type.startsWith("image/")) {
			val full = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: throw IOException(tr("Not a picture"))
			val scale = 1280f / maxOf(full.width, full.height).coerceAtLeast(1280)
			val small = Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true)
			val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
			return Repo.Pending(name, image = Base64.encodeToString(bytes, Base64.NO_WRAP))
		}
		val bytes = context.contentResolver.openInputStream(uri)?.use { it.readNBytes(200 * 1024) } ?: throw IOException(tr("Could not be read"))
		val text = bytes.toString(Charsets.UTF_8)
		if (text.count { it == '�' || it == '\u0000' } > text.length / 50) throw IOException(tr("Only pictures and text files"))
		return Repo.Pending(name, text = text)
	}
}

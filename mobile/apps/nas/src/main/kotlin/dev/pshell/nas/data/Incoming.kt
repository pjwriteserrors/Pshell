package dev.pshell.nas.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import dev.pshell.nas.work.CameraBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Files handed to the app (a share, the file picker): what they are, and a copy where the app could not read them later. */
object Incoming {
	fun uris(intent: Intent): List<Uri> = when (intent.action) {
		Intent.ACTION_SEND -> listOfNotNull(intent.parcelable(Intent.EXTRA_STREAM))
		Intent.ACTION_SEND_MULTIPLE -> intent.parcelables(Intent.EXTRA_STREAM)
		else -> emptyList()
	}

	@Suppress("DEPRECATION")
	private fun Intent.parcelable(key: String): Uri? = getParcelableExtra(key) as? Uri

	@Suppress("DEPRECATION")
	private fun Intent.parcelables(key: String): List<Uri> = getParcelableArrayListExtra<Uri>(key).orEmpty()

	fun isMedia(uri: Uri) = uri.authority == MediaStore.AUTHORITY

	/** Name, size and dates of each (MediaStore's DATE_TAKEN for pictures). */
	suspend fun describe(context: Context, uris: List<Uri>): List<Shared> = withContext(Dispatchers.IO) {
		uris.mapNotNull { uri ->
			var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
			var size = -1L
			var taken = 0L
			var modified = 0L
			runCatching {
				context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
					if (cursor.moveToFirst()) {
						cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { cursor.getString(it) }?.let { name = it }
						cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let { size = cursor.getLong(it) }
						cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN).takeIf { it >= 0 }?.let { taken = cursor.getLong(it) }
						cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED).takeIf { it >= 0 }?.let { modified = cursor.getLong(it) * 1000 }
					}
				}
			}
			if (uri.scheme == "file") uri.path?.let { File(it) }?.let { file ->
				name = file.name
				size = file.length()
				modified = file.lastModified()
			}
			if (size < 0) size = runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: -1L
			val time = taken.takeIf { it > 0 } ?: modified.takeIf { it > 0 } ?: System.currentTimeMillis()
			Shared(uri.toString(), name, size, time, modified, isMedia(uri))
		}
	}

	/**
	 * What the upload can read later: a MediaStore item the app may read
	 * anyway, or a document it could keep a grant for; everything else is
	 * copied into the app's storage first (a share's grant ends with the sheet).
	 */
	suspend fun keep(context: Context, files: List<Shared>, folder: File): List<Shared> = withContext(Dispatchers.IO) {
		files.map { file ->
			val uri = Uri.parse(file.uri)
			val readable = (file.media && CameraBackup.mayRead(context)) || uri.scheme == "file" ||
				runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
			if (readable && file.size >= 0) return@map file
			folder.mkdirs()
			val copy = File(folder, "${System.nanoTime()}-${file.name.replace('/', '_')}")
			val bytes = context.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it, 256 * 1024) } } ?: -1L
			file.copy(uri = Uri.fromFile(copy).toString(), size = if (bytes >= 0) bytes else copy.length(), origin = file.uri)
		}
	}
}

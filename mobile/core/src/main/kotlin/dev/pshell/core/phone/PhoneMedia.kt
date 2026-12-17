package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Size
import android.webkit.MimeTypeMap
import dev.pshell.core.App
import dev.pshell.core.link.PcLink
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.ByteArrayOutputStream

/**
 * The phone's pictures, videos, downloads and WhatsApp media for the PC's
 * file manager (`phone.files` browse, thumbs, upload; core/services/PhoneDrive.qml):
 * lists of what is there (newest first), small pictures of them, and the
 * files themselves sent up to a folder the PC chose (it hands a ticket for
 * it; the phone never picks a place on the PC).
 */
object PhoneMedia {
	private lateinit var app: App

	/** what the PC may look into, each a question to MediaStore */
	private class Collection(val uri: Uri, val where: String?, val args: Array<String>?)

	private fun collection(name: String): Collection {
		val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
		val path = MediaStore.MediaColumns.RELATIVE_PATH
		val type = MediaStore.Files.FileColumns.MEDIA_TYPE
		return when (name) {
			"photos" -> Collection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "$path LIKE ? AND $path NOT LIKE ?", arrayOf("DCIM/%", "%Screenshots%"))
			"camera" -> Collection(files, "$path LIKE ? AND ($type = ${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE} OR $type = ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})", arrayOf("DCIM/Camera%"))
			"pictures" -> Collection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null, null)
			"videos" -> Collection(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, null)
			"screenshots" -> Collection(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "$path LIKE ?", arrayOf("%Screenshots%"))
			"downloads" -> Collection(MediaStore.Downloads.EXTERNAL_CONTENT_URI, null, null)
			// with every file in sight, the documents sent in chats too
			"whatsapp" -> if (allFiles()) Collection(files, "$path LIKE ? AND ${MediaStore.MediaColumns.MIME_TYPE} IS NOT NULL", arrayOf("%WhatsApp/Media/%"))
			else Collection(files, "$path LIKE ? AND $type != ${MediaStore.Files.FileColumns.MEDIA_TYPE_NONE}", arrayOf("%WhatsApp/Media/%"))
			"music" -> Collection(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null, null)
			"documents" -> Collection(files, "${MediaStore.Files.FileColumns.MIME_TYPE} IN (${documentTypes.joinToString { "?" }})", documentTypes)
			else -> throw LinkError("no-collection", tr("Nothing called %s on the phone", name))
		}
	}

	private val documentTypes = arrayOf(
		"application/pdf", "text/plain", "text/csv", "application/epub+zip", "application/rtf",
		"application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
		"application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
		"application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
		"application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet", "application/vnd.oasis.opendocument.presentation",
	)

	/** Android shows an app only pictures, videos and music of other apps; a PDF in Downloads needs the access to all files. */
	fun allFiles(): Boolean = Environment.isExternalStorageManager()

	fun allowed(context: Context): Boolean {
		fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
		return if (Build.VERSION.SDK_INT >= 33) has(Manifest.permission.READ_MEDIA_IMAGES) && has(Manifest.permission.READ_MEDIA_VIDEO)
		else has(Manifest.permission.READ_EXTERNAL_STORAGE)
	}

	val permissions: Array<String>
		get() = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
		else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

	private fun check() {
		if (!allowed(app) && !allFiles()) throw LinkError("permission", tr("Allow netcore to see photos and videos (on the phone: Settings › Apps › netcore › Permissions)"))
	}

	fun install(app: App) {
		this.app = app

		// { collection, since (seconds), offset, limit } → { items: [{ id, name, size, modified, mime, folder, width, height }], total, allFiles }
		Phone.serve(app, "phone.files", "browse") { _, args ->
			check()
			withContext(Dispatchers.IO) {
				val wanted = collection(args["collection"].str)
				val since = args["since"].long
				val limit = args["limit"].long.takeIf { it > 0 }?.coerceAtMost(2000) ?: 300
				val offset = args["offset"].long.coerceAtLeast(0)
				val columns = arrayOf(
					MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
					MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.RELATIVE_PATH,
					MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.DATE_TAKEN,
				)
				var where = wanted.where
				var whereArgs = wanted.args ?: emptyArray()
				if (since > 0) {
					where = listOfNotNull(where, "${MediaStore.MediaColumns.DATE_ADDED} > ?").joinToString(" AND ")
					whereArgs = whereArgs + since.toString()
				}
				val items = mutableListOf<Map<String, Any?>>()
				var total = 0
				app.contentResolver.query(wanted.uri, columns, where, whereArgs.takeIf { it.isNotEmpty() }, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { cursor ->
					total = cursor.count
					if (cursor.moveToPosition(offset.toInt())) {
						do {
							val id = cursor.getLong(0)
							val taken = if (cursor.isNull(8)) 0L else cursor.getLong(8) / 1000
							items += mapOf(
								"id" to "${args["collection"].str}:$id",
								"name" to (cursor.getString(1) ?: "file"),
								"size" to cursor.getLong(2),
								"modified" to (taken.takeIf { it > 0 } ?: cursor.getLong(3)),
								"mime" to (cursor.getString(4) ?: ""),
								"folder" to (cursor.getString(5) ?: "").trimEnd('/'),
								"width" to cursor.getInt(6),
								"height" to cursor.getInt(7),
							)
						} while (items.size < limit && cursor.moveToNext())
					}
				}
				json("items" to items, "total" to total, "allFiles" to allFiles())
			}
		}

		// { ids } → { thumbs: { id: base64 JPEG } }, small pictures of the files (about 256 px)
		Phone.serve(app, "phone.files", "thumbs") { _, args ->
			check()
			withContext(Dispatchers.IO) {
				val out = mutableMapOf<String, String>()
				for (raw in args["ids"].list.take(60)) {
					val id = raw.str
					val uri = uriOf(id) ?: continue
					runCatching {
						val bitmap = app.contentResolver.loadThumbnail(uri, Size(256, 256), null)
						val bytes = ByteArrayOutputStream()
						bitmap.compress(Bitmap.CompressFormat.JPEG, 78, bytes)
						bitmap.recycle()
						out[id] = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
					}
				}
				json("thumbs" to out)
			}
		}

		// { ids, ticket } → the files go up to the folder the PC's ticket stands for; answered at once
		Phone.serve(app, "phone.files", "upload") { link, args ->
			check()
			val ticket = args["ticket"].str
			if (ticket.isEmpty()) throw LinkError("no-ticket", tr("The PC gave no folder"))
			val uris = args["ids"].list.mapNotNull { uriOf(it.str) }
			if (uris.isEmpty()) throw LinkError("no-file", tr("Those files are gone"))
			app.links.scope.launch(Dispatchers.IO) { for (uri in uris) runCatching { upload(link, uri, ticket) } }
			json("accepted" to uris.size)
		}
	}

	private suspend fun upload(link: PcLink, uri: Uri, ticket: String) {
		val resolver = app.contentResolver
		var name = uri.lastPathSegment ?: "file"
		var size = -1L
		resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
			if (it.moveToFirst()) {
				name = it.getString(0) ?: name
				size = if (it.isNull(1)) -1L else it.getLong(1)
			}
		}
		val type = resolver.getType(uri) ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
		val descriptor = resolver.openFileDescriptor(uri, "r") ?: return
		if (size < 0) size = descriptor.statSize
		val body = object : RequestBody() {
			override fun contentType() = type.toMediaTypeOrNull()
			override fun contentLength() = size
			override fun isOneShot() = true
			override fun writeTo(sink: BufferedSink) {
				ParcelFileDescriptor.AutoCloseInputStream(descriptor).source().use { sink.writeAll(it) }
			}
		}
		try {
			link.upload(name, body, mapOf("ticket" to ticket))
		} finally {
			runCatching { descriptor.close() }
		}
	}

	private fun uriOf(id: String): Uri? {
		val kind = id.substringBefore(':')
		val number = id.substringAfter(':').toLongOrNull() ?: return null
		val base = when (kind) {
			"photos", "pictures", "screenshots" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
			"videos" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
			"music" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
			"downloads" -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
			else -> MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
		}
		return ContentUris.withAppendedId(base, number)
	}
}

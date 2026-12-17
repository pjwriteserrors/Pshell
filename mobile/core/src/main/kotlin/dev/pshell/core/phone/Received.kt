package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.DownloadManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Intent
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import dev.pshell.core.App
import dev.pshell.core.link.PcLink
import dev.pshell.core.link.Protocol
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.Receive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A file a PC sends (`phone.files receive`) when the Files app is not
 * installed (it takes them when it is, Links): fetched into Downloads, with
 * a notification that shows where it lies.
 */
object Received {
	fun install(app: App) {
		Phone.serve(app, "phone.files", "receive") { link, args ->
			val path = Receive.blobOf(args["url"].str) ?: throw LinkError("bad-url", tr("Nothing to fetch"))
			val name = Protocol.safeName(args["name"].str)
			// answered at once; the download goes on
			app.links.scope.launch { download(app, link, name, path) }
			json("accepted" to true)
		}
	}

	private fun mime(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

	private suspend fun download(app: App, link: PcLink, name: String, path: String) = withContext(Dispatchers.IO) {
		val resolver = app.contentResolver
		val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
			put(MediaStore.Downloads.DISPLAY_NAME, name)
			put(MediaStore.Downloads.MIME_TYPE, mime(name))
			put(MediaStore.Downloads.IS_PENDING, 1)
		}) ?: return@withContext
		try {
			link.blob(path, resolver.openOutputStream(target) ?: throw java.io.IOException(tr("No place to save to")))
			resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
			// a tap shows where the file lies; without a files app that can, the file itself opens
			val show = folderIntent(app) ?: Intent(Intent.ACTION_VIEW).setDataAndType(target, mime(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
			val open = PendingIntent.getActivity(app, name.hashCode(), show, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
			app.getSystemService(NotificationManager::class.java).notify("file", name.hashCode(), Channels.builder(app, Channels.FILES)
				.setContentTitle(name).setContentText(tr("Received from %s · in Downloads", link.peer.name)).setContentIntent(open).setAutoCancel(true).build())
		} catch (error: Exception) {
			runCatching { resolver.delete(target, null, null) }
			app.say("$name: ${error.message ?: tr("failed")}")
		}
	}

	/** The Downloads folder in the phone's files app: Samsung's own where there is one, else whichever shows a folder, else the system's list. */
	private fun folderIntent(app: App): Intent? {
		val folder = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
		val candidates = listOf(
			Intent("samsung.myfiles.intent.action.LAUNCH_MY_FILES").setPackage("com.sec.android.app.myfiles").putExtra("samsung.myfiles.intent.extra.START_PATH", folder.absolutePath),
			Intent(Intent.ACTION_VIEW).setDataAndType(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:${Environment.DIRECTORY_DOWNLOADS}"), DocumentsContract.Document.MIME_TYPE_DIR),
			Intent(DownloadManager.ACTION_VIEW_DOWNLOADS),
		)
		return candidates.firstOrNull { it.resolveActivity(app.packageManager) != null }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
	}
}

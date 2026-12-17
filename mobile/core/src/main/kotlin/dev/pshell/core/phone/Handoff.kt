package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.core.App
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What a PC sends to continue here (`phone.handoff open`): a link opens in
 * its app, a video at the second it was at on the PC, a text lands in the
 * clipboard. Android lets an app in the background open something only if it
 * may "display over other apps"; without that, the link waits in a
 * notification, and so it does with "Open at once" off ([PhoneSettings]). The other way, "Continue on PC" ([park]) leaves the page the
 * phone was on waiting on the PCs (`phone.handoff` state, core/services/PhoneTab.qml).
 */
object Handoff {
	private val youtube = Regex("""(?:youtube\.com/(?:watch\?(?:.*&)?v=|shorts/|live/)|youtu\.be/)([\w-]{6,})""")

	fun install(app: App) {
		Phone.serve(app, "phone.handoff", "open") { link, args ->
			val text = args["text"].str
			val url = args["url"].str
			if (url.isEmpty() && text.isNotEmpty()) {
				withContext(Dispatchers.Main) { app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PC", text)) }
				ClipHistory.add(text, link.peer.name)
				notify(app, tr("Text from the PC"), text, null)
				return@serve json("copied" to true)
			}
			val intent = intent(url, args["position"].long, chosen(app)) ?: throw LinkError("bad-url", tr("Not a link"))
			// the PC let its headphones go: they come along
			args["headset"]["address"].str.takeIf { it.isNotEmpty() }?.let { Headset.connect(app, it) }
			val front = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
			val opened = PhoneSettings.openLinks.value && (front || Settings.canDrawOverlays(app)) && runCatching { app.startActivity(intent) }.isSuccess
			if (!opened) notify(app, args["title"].str.ifEmpty { tr("Link from the PC") }, url, intent)
			json("opened" to opened)
		}
	}

	/** The app chosen for videos ([PhoneSettings.videoApp]) while it is installed; "" lets Android ask. */
	private fun chosen(app: App): String =
		PhoneSettings.videoApp.value.takeIf { it.isNotEmpty() && app.packageManager.getLaunchIntentForPackage(it) != null }.orEmpty()

	/** A YouTube link becomes one with the position, for [player] when one is chosen. */
	fun intent(url: String, position: Long, player: String = ""): Intent? {
		if (!url.startsWith("http://") && !url.startsWith("https://")) return null
		val video = youtube.find(url)?.groupValues?.get(1)
		val target = if (video != null) "https://youtu.be/$video" + (if (position > 0) "?t=$position" else "") else url
		return Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
			if (video != null && player.isNotEmpty()) setPackage(player)
		}
	}

	private fun notify(app: App, title: String, text: String, intent: Intent?) {
		val builder = Channels.builder(app, Channels.LINKS).setContentTitle(title).setContentText(text).setAutoCancel(true)
		if (intent != null) builder.setContentIntent(PendingIntent.getActivity(app, text.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
		app.getSystemService(NotificationManager::class.java).notify("link", text.hashCode(), builder.build())
	}

	// ── Continue on PC ─────────────────────────────────────────────────────
	data class Page(val url: String, val title: String)

	private val link = Regex("""https?://[^\s<>"]+""")
	private val edges = Regex("""^[\s\-–—:|.,]+|[\s\-–—:|.,]+$""")

	/** The link of a share and its title: the subject, else the text around the link. */
	fun page(text: String, subject: String?): Page? {
		val url = link.find(text)?.value?.trimEnd('.', ',', ';', '!', '?') ?: return null
		val rest = text.replace(url, " ").lineSequence().map { it.replace(edges, "") }.firstOrNull { it.isNotEmpty() }.orEmpty()
		val title = subject?.trim()?.takeIf { it.isNotEmpty() } ?: rest
		return Page(url, title.take(200))
	}

	/** The page waits on every PC (`phone.handoff {page: {url, title, at}}`), kept while the app runs. */
	fun park(app: App, page: Page, now: Long = System.currentTimeMillis()) {
		app.links.publish("phone.handoff", json("page" to json("url" to page.url, "title" to page.title, "at" to now)))
	}
}

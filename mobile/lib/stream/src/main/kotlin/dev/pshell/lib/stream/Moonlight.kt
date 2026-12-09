package dev.pshell.lib.stream

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.util.UUID

/**
 * The hand-over to Moonlight (moonlight-stream/moonlight-android, package
 * com.limelight). Its exported `ShortcutTrampoline` is what its own home
 * screen shortcuts open: string extras `UUID` (the host's uniqueid as
 * Sunshine's /serverinfo says it), `Name` (the host's name, looked up when
 * there is no UUID), `AppName` (an app of the host's list; without one
 * Moonlight opens the list) and `HDR`. The host must be known to Moonlight
 * and paired with it; a sleeping one is woken by Moonlight itself.
 */
object Moonlight {
	const val PACKAGE = "com.limelight"
	const val TRAMPOLINE = "com.limelight.ShortcutTrampoline"
	const val EXTRA_UUID = "UUID"
	const val EXTRA_NAME = "Name"
	const val EXTRA_APP_NAME = "AppName"
	const val EXTRA_HDR = "HDR"

	/** Sunshine's own apps; "Desktop" is in every fresh install */
	const val DESKTOP = "Desktop"

	/** A host as Sunshine introduces itself (`GET http://<ip>:47989/serverinfo`, no pairing needed). */
	data class Host(val uuid: String, val name: String)

	/** What to start: kept apart from android.content.Intent so the JVM tests can read it. */
	data class Launch(val packageName: String, val className: String, val extras: Map<String, Any>)

	/** The trampoline for [host]; [app] null opens the host's app list. */
	fun launch(host: Host, app: String?, hdr: Boolean = false): Launch {
		val extras = LinkedHashMap<String, Any>()
		validUuid(host.uuid)?.let { extras[EXTRA_UUID] = it }
		extras[EXTRA_NAME] = host.name
		if (!app.isNullOrBlank()) {
			extras[EXTRA_APP_NAME] = app
			extras[EXTRA_HDR] = hdr
		}
		return Launch(PACKAGE, TRAMPOLINE, extras)
	}

	/** Moonlight checks the UUID with UUID.fromString: anything else would end in its error dialog. */
	fun validUuid(text: String): String? {
		val trimmed = text.trim()
		if (trimmed.length != 36) return null
		return runCatching { UUID.fromString(trimmed); trimmed }.getOrNull()
	}

	/** `<root …><hostname>…</hostname>…<uniqueid>…</uniqueid>…</root>`; null without a name. */
	fun serverInfo(xml: String): Host? {
		fun tag(name: String) = Regex("<$name>\\s*([^<]*?)\\s*</$name>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.let(::unescape).orEmpty()
		val name = tag("hostname")
		if (name.isEmpty()) return null
		return Host(tag("uniqueid"), name)
	}

	private fun unescape(text: String) =
		text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

	fun intent(launch: Launch): Intent = Intent(Intent.ACTION_DEFAULT).apply {
		component = ComponentName(launch.packageName, launch.className)
		addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		for ((key, value) in launch.extras) when (value) {
			is Boolean -> putExtra(key, value)
			else -> putExtra(key, value.toString())
		}
	}

	fun installed(context: Context): Boolean = try {
		context.packageManager.getPackageInfo(PACKAGE, 0)
		true
	} catch (error: PackageManager.NameNotFoundException) {
		false
	}

	/** Moonlight's own list of PCs (to add one and pair). */
	fun open(context: Context): Intent? = context.packageManager.getLaunchIntentForPackage(PACKAGE)

	/** Its page in the app store, else on the web. */
	fun install(context: Context): Intent {
		val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PACKAGE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		return if (market.resolveActivity(context.packageManager) != null) market
		else Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PACKAGE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
	}
}

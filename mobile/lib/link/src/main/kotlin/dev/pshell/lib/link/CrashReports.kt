package dev.pshell.lib.link

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * A feature app's crashes, read on the PC since nobody reads a phone's log:
 * the trace is written down when the app dies and handed to the preferred
 * PC through the base app at the next start (`link crash`, the daemon's
 * crashes.log, as the older app does). In the Application's onCreate, after
 * the [CoreConnection]:
 *
 *     CrashReports.install(this, core)
 */
object CrashReports {
	const val FILE = "crash.txt"

	/** what goes to the daemon: the trace (cut to what it keeps), the version, the app */
	fun args(trace: String, version: String, app: String): JsonObject = JsonObject(mapOf(
		"trace" to JsonPrimitive(trace.take(MAX)),
		"version" to JsonPrimitive(version),
		"app" to JsonPrimitive(app),
	))

	/** the app's short name for the log: dev.pshell.remote → remote */
	fun appName(packageName: String): String = packageName.substringAfterLast('.')

	fun install(context: Context, core: CoreConnection, scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) {
		val app = context.applicationContext
		val file = File(app.filesDir, FILE)
		val previous = Thread.getDefaultUncaughtExceptionHandler()
		Thread.setDefaultUncaughtExceptionHandler { thread, error ->
			runCatching { file.writeText("thread ${thread.name}\n" + Log.getStackTraceString(error)) }
			previous?.uncaughtException(thread, error)
		}
		if (!file.exists()) return
		val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
		scope.launch {
			val trace = runCatching { file.readText() }.getOrDefault("")
			if (trace.isBlank()) {
				file.delete()
				return@launch
			}
			// the base app first, then the PC it prefers; kept for the next start when none answers
			core.status.first { it == CoreConnection.Status.Connected }
			runCatching { core.call("", "link", "crash", args(trace, version, appName(app.packageName)), 20) }
				.onSuccess { file.delete() }
		}
	}

	/** the daemon keeps 20000 characters of a trace */
	const val MAX = 20_000
}

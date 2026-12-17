package dev.pshell.core.apps

import dev.pshell.lib.ui.tr
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.core.App
import dev.pshell.core.MainActivity
import dev.pshell.core.R
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** A build in pcore's app store (pcore/server/pshell_core/appstore.py). */
data class StoreApp(
	val pkg: String, val name: String, val code: Long, val version: String, val size: Long, val at: Long,
	val sha256: String, val notes: List<Pair<Long, String>>,
	/** what it was built from (publish.py `source`), the last commit there (ms), whether uncommitted changes went in */
	val source: String = "", val sourceAt: Long = 0, val dirty: Boolean = true,
)

/** What is on the phone: its versionCode, name and when it was installed or last updated. */
data class Installed(val code: Long, val version: String, val updated: Long, val ours: Boolean)

/** A running install: 0…1 while downloading, then installing; or waiting in the queue. */
sealed interface AppJob {
	data object Waiting : AppJob
	data class Downloading(val fill: Float) : AppJob
	data object Installing : AppJob

	/** Android wants a yes: [intent] shows its dialog */
	data class Confirm(val intent: Intent) : AppJob
}

/**
 * The app store on the phone (docs/mockups/netcore-apps.html): pcore's list,
 * what is installed, one install after another through the PackageInstaller.
 * Once netcore installed an app it is its installer, and Android lets it
 * update that app without asking (Android 12+); otherwise Android asks, in
 * front at once, in the background through a notification.
 */
class AppStore(private val context: Context) {
	private val app get() = App.instance
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private val prefs = context.getSharedPreferences("apps", Context.MODE_PRIVATE)
	private val http = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

	val apps = MutableStateFlow<List<StoreApp>>(emptyList())
	val installed = MutableStateFlow<Map<String, Installed>>(emptyMap())
	val jobs = MutableStateFlow<Map<String, AppJob>>(emptyMap())
	val size = MutableStateFlow(0L)
	val checked = MutableStateFlow(prefs.getLong("checked", 0))
	private val queue = Mutex()
	private val results = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
	private val sessions = ConcurrentHashMap<Int, String>()
	private var running: Job? = null
	/** what waits to be installed, in order; one runner works it off (see [install]) */
	private val pending = ArrayList<StoreApp>()
	/** packages someone asked for in front: Android's dialog may open at once for them */
	private val front = HashSet<String>()

	var auto: Boolean
		get() = prefs.getBoolean("auto", true)
		set(value) { prefs.edit().putBoolean("auto", value).apply(); schedule(context) }
	var wifiOnly: Boolean
		get() = prefs.getBoolean("wifi", true)
		set(value) { prefs.edit().putBoolean("wifi", value).apply(); schedule(context) }
	var notifyAfter: Boolean
		get() = prefs.getBoolean("notify", true)
		set(value) = prefs.edit().putBoolean("notify", value).apply()

	fun autoFor(pkg: String) = pkg !in prefs.getStringSet("manual", emptySet()).orEmpty()
	fun setAutoFor(pkg: String, on: Boolean) {
		val manual = prefs.getStringSet("manual", emptySet()).orEmpty().toMutableSet()
		if (on) manual.remove(pkg) else manual.add(pkg)
		prefs.edit().putStringSet("manual", manual).apply()
	}

	/** Updates: on pcore a newer build of other code than what is here (a rebuild of the same code is none). */
	fun updates(): List<StoreApp> = apps.value.filter { a -> installed.value[a.pkg]?.let { isNew(a, it) } == true }

	fun isNew(a: StoreApp, mine: Installed): Boolean {
		if (mine.code >= a.code) return false
		val known = prefs.getString("src-${a.pkg}", null)
		if (known != null && a.source.isNotEmpty()) return known != a.source
		// installed by hand: the same if nothing was committed there since and the build had no uncommitted changes
		if (a.source.isNotEmpty() && !a.dirty && a.sourceAt in 1 until mine.updated) {
			prefs.edit().putString("src-${a.pkg}", a.source).apply()
			return false
		}
		return true
	}

	fun canInstall() = context.packageManager.canRequestPackageInstalls()

	fun allowIntent(): Intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

	fun readInstalled() {
		val pm = context.packageManager
		val out = HashMap<String, Installed>()
		for (pkg in apps.value.map { it.pkg } + context.packageName) {
			val info: PackageInfo = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull() ?: continue
			val installer = runCatching { pm.getInstallSourceInfo(pkg).installingPackageName }.getOrNull()
			out[pkg] = Installed(info.longVersionCode, info.versionName.orEmpty(), info.lastUpdateTime, installer == context.packageName)
		}
		installed.value = out
	}

	suspend fun refresh(): Boolean {
		val answer = runCatching { app.core.call("GET", "/api/apps", auth = dev.pshell.lib.core.As.Device) }.getOrNull() ?: return false
		apps.value = answer["apps"].list.map { a ->
			StoreApp(
				a["package"].str, a["name"].str.ifEmpty { a["package"].str.substringAfterLast('.') }, a["code"].long, a["version"].str, a["size"].long,
				((a["at"].num ?: 0.0) * 1000).toLong(), a["sha256"].str,
				a["notes"].list.map { ((it["at"].num ?: 0.0) * 1000).toLong() to it["text"].str },
				a["source"].str, a["source_at"].long * 1000, a["dirty"].bool,
			)
		}.sortedBy { it.name.lowercase() }
		size.value = answer["size"].long
		checked.value = System.currentTimeMillis()
		prefs.edit().putLong("checked", checked.value).apply()
		readInstalled()
		return true
	}

	private fun job(pkg: String, value: AppJob?) {
		jobs.value = if (value == null) jobs.value - pkg else jobs.value + (pkg to value)
	}

	/**
	 * [list] one after another (netcore itself last: it ends this process).
	 * An app that already waits or installs is not queued again – a second
	 * tap, "Update all" after "Update" or the background check meanwhile
	 * would otherwise download it once more; asked for in front, it only
	 * becomes a front one. There is one runner for the whole queue.
	 */
	fun install(list: List<StoreApp>, inFront: Boolean = true) {
		for (a in list) {
			if (inFront) front += a.pkg
			if (a.pkg in jobs.value) continue
			job(a.pkg, AppJob.Waiting)
			pending += a
		}
		pending.sortBy { it.pkg == context.packageName }
		if (running?.isActive == true) return
		running = scope.launch {
			val done = ArrayList<String>()
			var anyFront = false
			while (true) {
				val a = pending.removeFirstOrNull() ?: break
				if (jobs.value[a.pkg] == null) continue
				val inFrontNow = a.pkg in front
				anyFront = anyFront || inFrontNow
				val ok = queue.withLock { runCatching { installOne(a, inFrontNow) }.getOrDefault(false) }
				job(a.pkg, null)
				front -= a.pkg
				readInstalled()
				if (ok) done += a.name
			}
			if (!anyFront && done.isNotEmpty() && notifyAfter) notifyUpdated(done)
		}
	}

	/** Stops everything: the waiting ones and the running install (its session abandoned). */
	fun stop() {
		running?.cancel()
		pending.clear()
		front.clear()
		for (id in sessions.keys.toList()) {
			runCatching { context.packageManager.packageInstaller.abandonSession(id) }
			finished(id, false)
		}
		jobs.value = emptyMap()
	}

	/** Android asked for a yes for session [id]: in front its dialog at once, the row shows "Confirm" either way. */
	internal fun confirm(id: Int, intent: Intent, inFront: Boolean): Boolean {
		val pkg = sessions[id] ?: return false
		job(pkg, AppJob.Confirm(intent))
		if (!inFront) return false
		return runCatching { context.startActivity(intent) }.isSuccess
	}

	private suspend fun installOne(a: StoreApp, inFront: Boolean): Boolean {
		// already there (installed meanwhile, by another round or by hand): nothing to do
		readInstalled()
		if ((installed.value[a.pkg]?.code ?: -1) >= a.code) return true
		job(a.pkg, AppJob.Downloading(0f))
		val file = download(a) ?: run {
			if (inFront) app.say(tr("%s: download failed", a.name))
			return false
		}
		job(a.pkg, AppJob.Installing)
		val ok = withContext(Dispatchers.IO) { commit(a, file) }
		// kept when it failed or was not confirmed: trying again needs no new download
		if (ok) file.delete()
		if (ok && a.source.isNotEmpty()) prefs.edit().putString("src-${a.pkg}", a.source).apply()
		return ok
	}

	private suspend fun download(a: StoreApp): File? = withContext(Dispatchers.IO) {
		val core = app.core
		val base = core.base.value ?: core.find() ?: return@withContext null
		val token = core.deviceToken ?: return@withContext null
		val dir = File(context.cacheDir, "apks").apply { mkdirs() }
		val file = File(dir, "${a.pkg}-${a.code}.apk")
		// older builds of this app left behind go; a complete download of this one is used as it is
		dir.listFiles { f -> f.name.startsWith("${a.pkg}-") && f != file }?.forEach { it.delete() }
		if (file.isFile && a.sha256.isNotEmpty() && sha256(file) == a.sha256) return@withContext file
		val request = Request.Builder().url("$base/api/apps/${a.pkg}/apk?code=${a.code}").header("Authorization", "Bearer $token").header("X-Pshell", "1").build()
		runCatching {
			http.newCall(request).execute().use { response ->
				if (!response.isSuccessful) return@runCatching null
				val total = response.body.contentLength().takeIf { it > 0 } ?: a.size
				val digest = MessageDigest.getInstance("SHA-256")
				var read = 0L
				var shown = 0L
				response.body.byteStream().use { input ->
					file.outputStream().use { out ->
						val buffer = ByteArray(1 shl 16)
						while (true) {
							val n = input.read(buffer)
							if (n < 0) break
							out.write(buffer, 0, n)
							digest.update(buffer, 0, n)
							read += n
							if (read - shown > total / 50) {
								shown = read
								val fill = (read.toFloat() / total).coerceIn(0f, 1f)
								withContext(Dispatchers.Main) { job(a.pkg, AppJob.Downloading(fill)) }
							}
						}
					}
				}
				val sha = digest.digest().joinToString("") { "%02x".format(it) }
				if (a.sha256.isNotEmpty() && sha != a.sha256) null else file
			}
		}.getOrNull().also { if (it == null) file.delete() }
	}

	private fun sha256(file: File): String {
		val digest = MessageDigest.getInstance("SHA-256")
		file.inputStream().use { input ->
			val buffer = ByteArray(1 shl 16)
			while (true) {
				val n = input.read(buffer)
				if (n < 0) break
				digest.update(buffer, 0, n)
			}
		}
		return digest.digest().joinToString("") { "%02x".format(it) }
	}

	private suspend fun commit(a: StoreApp, file: File): Boolean {
		val installer = context.packageManager.packageInstaller
		val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
			setAppPackageName(a.pkg)
			setSize(file.length())
			if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
			if (Build.VERSION.SDK_INT >= 34) setRequestUpdateOwnership(true)
		}
		val id = installer.createSession(params)
		val result = CompletableDeferred<Boolean>()
		results[id] = result
		sessions[id] = a.pkg
		installer.openSession(id).use { session ->
			session.openWrite("base.apk", 0, file.length()).use { out ->
				file.inputStream().use { it.copyTo(out) }
				session.fsync(out)
			}
			val intent = Intent(context, InstallReceiver::class.java).putExtra(EXTRA_NAME, a.name).putExtra(EXTRA_PKG, a.pkg)
			val pending = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
			session.commit(pending.intentSender)
		}
		// asking the user may take a while; the queue goes on after 10 minutes at the latest
		return withTimeoutOrNull(10 * 60_000L) { result.await() } ?: false.also {
			results.remove(id)
			sessions.remove(id)
			runCatching { installer.abandonSession(id) }
		}
	}

	internal fun finished(id: Int, ok: Boolean) {
		sessions.remove(id)
		results.remove(id)?.complete(ok)
	}

	fun uninstall(pkg: String) {
		context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
	}

	fun open(pkg: String) {
		context.packageManager.getLaunchIntentForPackage(pkg)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
	}

	/** In the background: the updates of the apps set to auto. */
	suspend fun autoUpdate() {
		if (!auto || !refresh()) return
		val list = updates().filter { autoFor(it.pkg) && it.pkg !in jobs.value }
		if (list.isEmpty() || !canInstall()) {
			running?.join()
			return
		}
		// the queue lives on the main thread (the screen adds to it from there too)
		withContext(Dispatchers.Main) { install(list, inFront = false) }
		running?.join()
	}

	private fun notifyUpdated(names: List<String>) {
		if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("App updates"), NotificationManager.IMPORTANCE_LOW))
		val open = PendingIntent.getActivity(context, 7, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "Apps")
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		val text = names.joinToString(", ").let { list -> if (names.size == 1) tr("%d app updated · %s", 1, list) else tr("%d apps updated · %s", names.size, list) }
		manager.notify(NOTIFY_UPDATED, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_launcher_monochrome)
			.setContentTitle(text).setContentIntent(open).setAutoCancel(true).build())
	}

	companion object {
		const val CHANNEL = "apps"
		const val NOTIFY_UPDATED = 7301
		const val EXTRA_NAME = "name"
		const val EXTRA_PKG = "pkg"

		/** the background check: every hour, on Wi‑Fi unless set otherwise */
		fun schedule(context: Context) {
			val prefs = context.getSharedPreferences("apps", Context.MODE_PRIVATE)
			val work = WorkManager.getInstance(context)
			if (!prefs.getBoolean("auto", true)) {
				work.cancelUniqueWork("apps-check")
				return
			}
			val constraints = Constraints.Builder().setRequiredNetworkType(if (prefs.getBoolean("wifi", true)) NetworkType.UNMETERED else NetworkType.CONNECTED).build()
			work.enqueueUniquePeriodicWork("apps-check", ExistingPeriodicWorkPolicy.UPDATE,
				PeriodicWorkRequestBuilder<AppsCheck>(1, TimeUnit.HOURS).setConstraints(constraints).build())
		}

		/** a new build was published (the event `apps`): look soon */
		fun soon(context: Context) {
			val prefs = context.getSharedPreferences("apps", Context.MODE_PRIVATE)
			if (!prefs.getBoolean("auto", true)) return
			val constraints = Constraints.Builder().setRequiredNetworkType(if (prefs.getBoolean("wifi", true)) NetworkType.UNMETERED else NetworkType.CONNECTED).build()
			WorkManager.getInstance(context).enqueueUniqueWork("apps-soon", ExistingWorkPolicy.APPEND_OR_REPLACE,
				OneTimeWorkRequestBuilder<AppsCheck>().setInitialDelay(20, TimeUnit.SECONDS).setConstraints(constraints).build())
		}
	}
}

class AppsCheck(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		if (app.core.deviceToken == null) return Result.success()
		runCatching { app.appStore.autoUpdate() }
		return Result.success()
	}
}

/** The PackageInstaller's answer: done, failed, or Android wants a yes. */
class InstallReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
		val name = intent.getStringExtra(AppStore.EXTRA_NAME).orEmpty()
		val app = App.instance
		when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
			PackageInstaller.STATUS_PENDING_USER_ACTION -> {
				@Suppress("DEPRECATION")
				val confirm = (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
				confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
				if (!app.appStore.confirm(id, confirm, app.foreground.value)) ask(context, id, name, confirm)
			}
			PackageInstaller.STATUS_SUCCESS -> app.appStore.finished(id, true)
			else -> {
				if (status != PackageInstaller.STATUS_FAILURE_ABORTED) app.say("$name: " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: tr("not installed")))
				app.appStore.finished(id, false)
			}
		}
	}

	private fun ask(context: Context, id: Int, name: String, confirm: Intent) {
		if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(AppStore.CHANNEL, tr("App updates"), NotificationManager.IMPORTANCE_LOW))
		val pending = PendingIntent.getActivity(context, id, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		manager.notify(7400 + (id and 0xff), NotificationCompat.Builder(context, AppStore.CHANNEL).setSmallIcon(R.drawable.ic_launcher_monochrome)
			.setContentTitle(tr("Update %s", name)).setContentIntent(pending).setAutoCancel(true).build())
	}
}

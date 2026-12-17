package dev.pshell.remote

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.remote.data.Remote
import dev.pshell.remote.ui.decodeImage
import dev.pshell.remote.widget.WidgetCache
import dev.pshell.remote.widget.Widgets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** Remote: everything through the base app (CoreConnection), no sign-in of its own. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var remote: Remote
	lateinit var cache: WidgetCache

	/** the base app's colours, kept for the widgets and the next start */
	val palette = MutableStateFlow(Palette.Default)

	/** pictures the PCs offered (album art, app icons), by their `/blob/…` path */
	val images = ConcurrentHashMap<String, ImageBitmap>()

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("remote", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		remote = Remote(this, core)
		cache = WidgetCache(this)
		val scope = remote.scope
		scope.launch {
			core.palette.collect { text ->
				val decoded = Palette.decode(text) ?: return@collect
				if (decoded == palette.value) return@collect
				palette.value = decoded
				Lang.followCore(decoded.lang)
				prefs.edit().putString("palette", text).apply()
				Widgets.update(this@App)
			}
		}
		scope.launch { Lang.changes.drop(1).collect { Widgets.update(this@App) } }
		// the widgets show the PCs as they last were
		scope.launch {
			remote.pcs.map { list -> list.map { Triple(it.id, it.name, it.awake) } }.distinctUntilChanged().drop(1).collect {
				cache.pcs(remote.pcs.value)
				Widgets.update(this@App)
			}
		}
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				scope.launch { remote.refreshPower() }
			}
		})
	}

	/** A picture a PC offers, fetched once through the base app. */
	suspend fun image(path: String): ImageBitmap? {
		images[path]?.let { return it }
		val bytes = core.blob(remote.pcId, path) ?: return null
		val image = decodeImage(bytes) ?: return null
		if (images.size > 120) images.clear()
		images[path] = image
		return image
	}

	companion object {
		lateinit var instance: App
	}
}

package dev.pshell.core.phone

import android.content.ClipData
import android.content.ClipboardManager
import dev.pshell.core.App
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The shared clipboard, PC → phone: what is copied on a PC (its `clipboard`
 * topic, `from: "pc"`) is put into the phone's clipboard at once. The other
 * way Android lets only the app in front read the clipboard: the widget, the
 * tile, the share and the app's buttons send it (Links.clipboard…).
 */
object ClipboardSync {
	@Volatile private var lastFromPc = ""

	@OptIn(ExperimentalCoroutinesApi::class)
	fun watch(app: App, scope: CoroutineScope) {
		scope.launch {
			app.links.views.map { it.keys }.distinctUntilChanged().flatMapLatest { ids ->
				val flows = ids.mapNotNull { app.links.link(it)?.topic("clipboard") }
				if (flows.isEmpty()) emptyFlow() else merge(*flows.toTypedArray())
			}.collect { clip ->
				val text = clip["text"].str
				if (Legacy.active || text.isEmpty() || clip["from"].str != "pc" || text == lastFromPc) return@collect
				lastFromPc = text
				withContext(Dispatchers.Main) {
					runCatching { app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PC", text)) }
				}
			}
		}
	}
}

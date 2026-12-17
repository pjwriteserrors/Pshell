package dev.pshell.files

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import dev.pshell.files.data.Format
import dev.pshell.files.data.Library
import dev.pshell.files.data.Outgoing
import dev.pshell.files.data.Repo
import dev.pshell.files.data.idArg
import dev.pshell.files.data.obj
import dev.pshell.files.ui.PcChips
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import kotlinx.serialization.json.JsonObject

/**
 * Share → Files (PC): files go to a place on a PC (its downloads, a place or
 * favorite of its file manager, by a ticket) or onto a shelf; a magnet or
 * torrent link opens the app with the "Add torrent" card; a link opens on
 * the PC or goes onto a shelf, a text onto a shelf.
 */
class ShareActivity : ComponentActivity() {
	private val app get() = application as App
	private var files: List<Outgoing> = emptyList()

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		val intent = intent
		if (savedInstanceState != null || intent == null) return finish()
		val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
		val uris: List<Uri> = when (intent.action) {
			Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
			Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
			else -> emptyList()
		}
		if (uris.isEmpty() && Format.isTorrent(text)) {
			startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_MAGNET, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
			return finish()
		}
		// what another app shared may only be read while this activity lives: opened now
		files = uris.mapNotNull { MainActivity.outgoing(this, it) }
		if (files.isEmpty() && text.isEmpty()) {
			app.repo.say(tr("No access to the file"))
			return finish()
		}
		app.core.connect()
		setContent {
			val palette by app.palette.collectAsState()
			PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Files) { Sheet(text) }
		}
	}

	override fun onDestroy() {
		// not taken by an upload: closed
		if (isFinishing && !taken) files.forEach { runCatching { it.input.close() } }
		super.onDestroy()
	}

	private var taken = false

	private fun send(pc: String, folder: String = "", shelf: String = "", to: String) {
		val target = app.core.pcs.value.firstOrNull { it.id == pc } ?: return
		taken = true
		app.repo.upload(target, files, folder = folder, shelf = shelf, to = to)
		finish()
	}

	@Composable
	private fun Sheet(text: String) {
		val repo = app.repo
		val pcs by app.core.pcs.collectAsState()
		var chosen by remember { mutableStateOf(repo.pc()?.takeIf { it.linked }?.id.orEmpty()) }
		val pc = Repo.choose(chosen, pcs.filter { it.linked })
		var library by remember(pc?.id) { mutableStateOf<Library?>(null) }
		if (pc != null) LaunchedEffect(pc.id) { app.core.topic(pc.id, "library").collect { library = Library.of(it) } }
		val link = text.takeIf { Regex("^https?://\\S+$").matches(it) }
		Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(remember { MutableInteractionSource() }, null) { finish() }, contentAlignment = Alignment.BottomCenter) {
			Column(
				Modifier.fillMaxWidth().heightIn(max = 620.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Theme.colors.surface)
					.clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 20.dp),
			) {
				Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3))
				val title = when {
					files.size == 1 -> files[0].name
					files.size > 1 -> trn(files.size, "%d file", "%d files")
					else -> text
				}
				Text(title, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 12.dp), color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
				if (pcs.count { it.linked } > 1) PcChips(pcs.filter { it.linked }, pc?.id.orEmpty(), phone = false) { chosen = it }
				if (pc == null) {
					Text(tr("No PC is connected"), Modifier.padding(6.dp), color = Theme.colors.muted, style = Theme.text(13f))
					return@Column
				}
				Column(Modifier.verticalScroll(rememberScrollState())) {
					val shelf = repo.shelves.value.open.firstOrNull()
					if (files.isNotEmpty()) {
						Line("download_outline", tr("Downloads"), pc.name) { send(pc.id, to = pc.name) }
						Line("tray_arrow_down", shelf?.name ?: tr("Shelf"), pc.name) { send(pc.id, shelf = shelf?.id ?: "new", to = "Shelf") }
						val home = library?.home.orEmpty()
						for (place in library?.places.orEmpty().filter { !it.name.equals("Downloads", ignoreCase = true) })
							Line(place.icon, place.name, Format.short(place.path, home)) { send(pc.id, folder = place.path, to = "${pc.name} · ${place.name}") }
						for (favorite in library?.favorites.orEmpty())
							Line("star", favorite.name, Format.short(favorite.parent, home)) { send(pc.id, folder = favorite.path, to = "${pc.name} · ${favorite.name}") }
					} else {
						if (link != null) Line("monitor_screenshot", tr("Open on %s", pc.name)) {
							repo.act(pc.id, "handoff", "open", obj("url" to link), tr("Opened on %s", pc.name))
							finish()
						}
						Line("tray_arrow_down", shelf?.name ?: tr("Shelf"), pc.name) {
							val args: JsonObject = if (shelf != null) obj("text" to text, "id" to idArg(shelf.id)) else obj("text" to text)
							repo.act(pc.id, "shelves", "add", args, tr("On the shelf"))
							finish()
						}
					}
				}
			}
		}
	}

	@Composable
	private fun Line(icon: String, label: String, sub: String = "", onClick: () -> Unit) {
		Row(
			Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
		) {
			Glyph(icon, 22f, Theme.colors.primary)
			Column(Modifier.weight(1f)) {
				Text(label, color = Theme.colors.fg, style = Theme.text(15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (sub.isNotEmpty()) Text(sub, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

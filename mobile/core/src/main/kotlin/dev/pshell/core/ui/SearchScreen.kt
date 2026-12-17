package dev.pshell.core.ui

import dev.pshell.lib.ui.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.core.App
import dev.pshell.core.convert.Convert
import dev.pshell.core.convert.ConvertView

// Home's search (docs/mockups/redesign/structure-kit-netcore.html, structure-media.html
// "Convert → netcore"): a conversion first, then devices, apps and settings.

/** Where a setting lives, for the search. */
private class Spot(val label: String, val where: String, val page: Page)

private fun spots() = listOf(
	Spot(tr("Auto-update"), tr("Settings"), Page.Settings), Spot(tr("Only on Wi‑Fi"), tr("Settings"), Page.Settings),
	Spot(tr("Notify after updates"), tr("Settings"), Page.Settings), Spot(tr("Widgets"), tr("Settings"), Page.Settings),
	Spot(tr("Language"), tr("Settings"), Page.Settings), Spot(tr("Server"), tr("Settings"), Page.Settings), Spot(tr("Sign out"), tr("Settings"), Page.Settings),
	Spot(tr("Notifications"), tr("This phone"), Page.Phone), Spot(tr("Muted apps"), tr("This phone"), Page.Muted),
	Spot(tr("Clipboard"), tr("This phone"), Page.Clipboard), Spot(tr("Volume keys"), tr("This phone"), Page.Phone),
	Spot(tr("Videos in"), tr("This phone"), Page.Phone), Spot(tr("Fingerprint"), tr("This phone"), Page.Phone),
	Spot(tr("Recovery key"), tr("Vault"), Page.Recovery), Spot(tr("Security"), tr("Network"), Page.Log),
)

private const val WORDS = "dev.pshell.words"

@Composable
fun SearchScreen(app: App, shell: Shell, onBack: () -> Unit, onDevice: (String) -> Unit, onJump: (Page) -> Unit) {
	val context = LocalContext.current
	val store = app.store
	val devices by store.devices.collectAsState()
	val pcs by store.pcs.collectAsState()
	val apps by store.apps.collectAsState()
	val rates by app.converter.rates.collectAsState()
	var query by rememberSaveable { mutableStateOf("") }
	val q = query.trim()
	val result = remember(q, rates) { if (q.isEmpty()) Convert.Result(false) else app.converter.convert(q) }
	// money asks a PC for today's table
	LaunchedEffect(result.money) { if (result.money) app.converter.refreshRates() }

	Body(onRefresh = {}, dock = false) {
		Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			HeaderIcon("arrow_left", onBack, ghost = true)
			Field(query, { query = it }, tr("Find anything"), Modifier.weight(1f), icon = "magnify")
		}
		if (q.isEmpty()) return@Body
		val hit = { text: String -> text.contains(q, ignoreCase = true) }

		if (result.ok) Answer(context, result, if (result.money) rates?.let(ConvertView::rateLine).orEmpty() else result.note)
		else if (result.money) Text(
			if (app.links.preferred(onlyLinked = true) != null) tr("Asking for rates") else tr("No rates yet"),
			Modifier.padding(start = 4.dp, bottom = 10.dp), color = Theme.colors.muted, style = Theme.text(13f),
		)

		val shownDevices = devices.filter { hit(it.name) }
		val extraPcs = pcs.filter { pc -> hit(pc.name) && devices.none { it.id == pc.id } }
		if (shownDevices.isNotEmpty() || extraPcs.isNotEmpty()) SettingsGroup(label = tr("Devices")) {
			for (device in shownDevices) {
				val pc = pcs.firstOrNull { it.id == device.id }
				val self = device.id == app.core.deviceId
				SettingRow(Format.kindIcon(device.kind), device.name, sub = if (self) tr("This phone") else pc?.let { pcState(it, app.links.view(it)) },
					onClick = { if (self) onJump(Page.Phone) else onDevice(device.id) })
			}
			for (pc in extraPcs) SettingRow(Format.kindIcon(pc.kind), pc.name, sub = pcState(pc, app.links.view(pc)), onClick = { onDevice(pc.id) })
		}

		val shownApps = apps.filter { hit(it.label) }
		if (shownApps.isNotEmpty()) SettingsGroup(label = tr("Apps")) {
			for (item in shownApps) Row(
				Modifier.fillMaxWidth().background(Theme.colors.surface).clickable { shell.launch(item.pkg) }.padding(10.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp),
			) {
				Image(item.icon.asImageBitmap(), item.label, Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)))
				Text(item.label, color = Theme.colors.fg, style = Theme.text(15f, 620), maxLines = 1)
			}
		}

		// a word: its dictionary entry in Words
		val word = q.length >= 2 && q.all { it.isLetter() || it == '-' || it == '\'' } && apps.any { it.pkg == WORDS }
		if (word) SettingsGroup(label = tr("Dictionary")) {
			SettingRow("book_open_variant", q, sub = "Words", nav = true, onClick = {
				runCatching { context.startActivity(Intent().setClassName(WORDS, "$WORDS.MainActivity").putExtra("word", q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
			})
		}

		val shownSpots = spots().filter { hit(it.label) }
		if (shownSpots.isNotEmpty()) SettingsGroup(label = tr("Settings")) {
			for (spot in shownSpots) SettingRow("cog_outline", spot.label, sub = spot.where, nav = true, onClick = { onJump(spot.page) })
		}

		if (!result.ok && !result.money && shownDevices.isEmpty() && extraPcs.isEmpty() && shownApps.isEmpty() && !word && shownSpots.isEmpty())
			EmptyState("magnify", tr("Nothing found"))
	}
}

private fun copy(context: Context, text: String) {
	runCatching { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("pshell", text)) }
}

/** The conversion: what was typed, the answer (tap copies it), a few more units. */
@Composable
private fun Answer(context: Context, result: Convert.Result, meta: String) {
	val c = Theme.colors
	val first = result.rows.first()
	Column(
		Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.primary.copy(alpha = 0.16f))
			.clickable { copy(context, first.plain) }.padding(horizontal = 18.dp, vertical = 16.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Glyph("calculator_variant_outline", 16f, c.primary)
			Text(ConvertView.from(result), Modifier.weight(1f).padding(start = 8.dp), color = c.primary, style = Theme.text(12.5f, 600), maxLines = 1)
			Glyph("content_copy", 16f, c.primary)
		}
		Text(ConvertView.shown(first), Modifier.padding(top = 4.dp), color = c.fg, style = Theme.text(34f, 750, (-0.6).sp), maxLines = 2)
		if (meta.isNotEmpty()) Text(meta, Modifier.padding(top = 4.dp), color = c.muted, style = Theme.text(12f))
	}
	val others = result.rows.drop(1).take(3)
	if (others.isNotEmpty()) SettingsGroup(Modifier.padding(bottom = 4.dp)) {
		for (row in others) Row(
			Modifier.fillMaxWidth().background(c.surface).clickable { copy(context, row.plain) }.padding(horizontal = 14.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(row.symbol, Modifier.width(56.dp), color = c.muted, style = Theme.text(13f), maxLines = 1)
			val value = if (result.money) ConvertView.shown(row) else ConvertView.shown(row.copy(symbol = ""))
			Text(value, Modifier.weight(1f), color = c.fg, style = Theme.text(14.5f, 600), maxLines = 1)
			Glyph("content_copy", 18f, c.faint)
		}
	}
}

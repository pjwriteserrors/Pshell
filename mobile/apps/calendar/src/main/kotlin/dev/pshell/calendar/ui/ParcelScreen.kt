package dev.pshell.calendar.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Geo
import dev.pshell.calendar.data.Parcels
import dev.pshell.calendar.data.Place
import dev.pshell.calendar.data.Text as Say
import dev.pshell.calendar.data.Times
import dev.pshell.calendar.data.Watch
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

/** Mockup screen 5: a parcel with where it waits and its way so far. */
@Composable
fun ParcelScreen(app: App, shell: Shell, nav: Nav, id: String) {
	val repo = app.repo
	val watches by repo.watches.collectAsState()
	val parcel = watches.firstOrNull { it.id == id }
	val scope = rememberCoroutineScope()
	var menu by remember { mutableStateOf(false) }
	var renaming by remember { mutableStateOf(false) }
	var removing by remember { mutableStateOf(false) }
	if (parcel == null) {
		Body(onRefresh = { repo.refreshAll() }) { BackHead({ nav.pop() }) }
		return
	}
	val today = LocalDate.now()
	// where it waits: the place of the newest step while it is at a pickup point or out
	val where = parcel.events.firstOrNull { it.place.isNotBlank() }?.place.orEmpty()
	val waiting = parcel.state == "pickup" && where.isNotEmpty() && !parcel.done
	val place by produceState<Place?>(null, where, waiting) { value = if (waiting) repo.geocode(where) else null }
	val here = remember(place) { repo.location() }

	Body(onRefresh = { scope.launch { repo.checkWatch(parcel.id) } }) {
		BackHead({ nav.pop() }) {
			Box {
				IconBtn("dots_vertical") { menu = true }
				DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
					DropdownMenuItem({ Text(tr("Rename"), color = Theme.colors.fg) }, { menu = false; renaming = true })
					DropdownMenuItem({ Text(tr("Check now"), color = Theme.colors.fg) }, { menu = false; scope.launch { repo.checkWatch(parcel.id) } })
					if (parcel.url.isNotEmpty()) DropdownMenuItem({ Text(tr("Carrier page"), color = Theme.colors.fg) }, { menu = false; shell.open(parcel.url) })
					DropdownMenuItem({ Text(tr("Remove"), color = Theme.colors.red) }, { menu = false; removing = true })
				}
			}
		}
		Hero(Theme.colors.amber, parcel.carrierName + " · " + parcel.number, parcel.name, whenText(parcel, today))

		if (waiting) {
			Card {
				place?.let { MapView(it.lat, it.lon, 16, Modifier.fillMaxWidth().height(96.dp).padding(bottom = 2.dp), pin = "store_outline") }
				val distance = place?.let { p -> here?.let { Geo.distanceText(Geo.distance(it, p)) } }
				Kv("store_outline", where, listOfNotNull(place?.name?.takeIf { it.isNotBlank() && !where.contains(it, true) }, distance).joinToString(" · "))
			}
		}

		Card {
			Steps(parcel)
		}
		if (parcel.text.isNotBlank() && parcel.events.isEmpty()) Kv("package_variant_closed", parcel.text)

		Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (waiting) Btn(tr("Route"), { shell.route(where) }, Modifier.weight(1f), primary = false, icon = "navigation_variant_outline", height = 42.dp, size = 13.5f)
			if (!parcel.done && (parcel.state == "pickup" || parcel.state == "out")) {
				Btn(if (parcel.state == "pickup") tr("Picked up") else tr("Received"), { scope.launch { repo.pickedUp(parcel.id) } }, Modifier.weight(1f), icon = "check", height = 42.dp, size = 13.5f)
			} else if (parcel.state == "manual" && parcel.url.isNotEmpty()) {
				Btn(tr("Carrier page"), { shell.open(parcel.url) }, Modifier.weight(1f), primary = false, icon = "open_in_new", height = 42.dp, size = 13.5f)
			}
		}
	}
	if (renaming) {
		var label by remember { mutableStateOf(parcel.label.ifEmpty { parcel.title }) }
		Ask(tr("Name"), tr("Save"), {
			scope.launch { repo.changeWatch(parcel.id, mapOf("label" to JsonPrimitive(label.trim()))) }
			renaming = false
		}, { renaming = false }) {
			Field(label, { label = it }, tr("Name"), background = Theme.colors.surface2)
		}
	}
	if (removing) Ask(tr("Remove %s?", parcel.name), tr("Remove"), {
		removing = false
		scope.launch { if (repo.deleteWatch(parcel.id)) nav.pop() }
	}, { removing = false })
}

/** tr("At the pickup point"), tr("Out for delivery today"), "Delivered Dec 5", "Expected Thu" */
private fun whenText(parcel: Watch, today: LocalDate): String = when {
	parcel.done -> parcel.delivered?.let { tr("Delivered %s", Say.short(Times.ofEpoch(it).toLocalDate())) } ?: tr("Delivered")
	parcel.state == "pickup" -> tr("At the pickup point")
	parcel.state == "out" -> tr("Out for delivery today")
	parcel.state == "problem" -> parcel.text.ifBlank { tr("Problem") }
	parcel.expectedDay != null -> tr("Expected %s", Say.relative(parcel.expectedDay!!, today))
	else -> Parcels.stateText(parcel.state, parcel.stage).replaceFirstChar { it.uppercase() }
}

/** `.steps`: the carrier's steps, oldest first, then the one still to come */
@Composable
private fun Steps(parcel: Watch) {
	data class Step(val text: String, val sub: String, val state: Int) // 0 done, 1 current, 2 to come

	val steps = ArrayList<Step>()
	val events = parcel.events.reversed().takeLast(8)
	if (events.isNotEmpty()) {
		for ((i, e) in events.withIndex()) {
			val at = Times.parse(e.at)?.let { Say.short(it.toLocalDate()) + ", " + Say.time(it) } ?: e.at
			steps += Step(e.text.ifBlank { e.place }, listOf(at, e.place).filter { it.isNotBlank() }.joinToString(" · "), if (i == events.lastIndex && !parcel.done) 1 else 0)
		}
	} else {
		val stage = parcel.stage ?: -1
		for ((i, name) in Parcels.steps.withIndex()) {
			if (i == 5) break
			steps += Step(name, "", when {
				i < stage -> 0
				i == stage -> 1
				else -> 2
			})
		}
	}
	if (!parcel.done) steps += Step(if (parcel.state == "pickup") tr("Picked up") else tr("Delivered"), "", 2)
	Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
		for ((i, step) in steps.withIndex()) {
			Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
				Box(Modifier.width(28.dp).fillMaxHeight()) {
					// the line through the dots
					Box(Modifier.padding(start = 8.dp, top = if (i == 0) 9.dp else 0.dp)
						.width(2.dp).let { if (i == steps.lastIndex) it.height(9.dp) else it.fillMaxHeight() }.background(Theme.colors.surface3))
					val dot = if (step.state == 2) Theme.colors.surface3 else if (parcel.done) Theme.colors.green else Theme.colors.amber
					if (step.state == 1) Box(Modifier.padding(start = 1.dp, top = 5.dp).size(16.dp).clip(CircleShape).background(Theme.colors.amber.copy(alpha = 0.2f)))
					Box(Modifier.padding(start = 3.dp, top = 7.dp).size(12.dp).clip(CircleShape).background(Theme.colors.surface).padding(2.dp).clip(CircleShape).background(dot))
				}
				Column(Modifier.weight(1f).padding(top = 6.dp, bottom = 12.dp)) {
					Text(step.text, color = if (step.state == 2) Theme.colors.muted else Theme.colors.fg, style = Theme.text(13.5f))
					if (step.sub.isNotEmpty()) Text(step.sub, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(12f))
				}
			}
		}
	}
}

package dev.pshell.mind.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr
import dev.pshell.mind.App
import dev.pshell.mind.data.HEADACHE_TAKEN
import dev.pshell.mind.data.HEADACHE_WHERE
import dev.pshell.mind.data.Headache

/** what the headache sheet edits: a new one ([entry] null) or one logged before */
data class HeadacheEdit(val entry: Headache?)

/** A headache: strength, where, what was taken (sync `health`, as Health logged them). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HeadacheSheet(app: App, nav: Nav, entry: Headache?) {
	val repo = app.repo
	var strength by remember { mutableIntStateOf(entry?.strength?.takeIf { it > 0 } ?: 3) }
	var where by remember { mutableStateOf(entry?.where?.toSet() ?: emptySet()) }
	var taken by remember { mutableStateOf(entry?.taken?.toSet() ?: emptySet()) }
	var extra by remember { mutableStateOf(entry?.taken?.filter { it !in HEADACHE_TAKEN } ?: emptyList()) }
	var adding by remember { mutableStateOf(false) }
	var text by remember { mutableStateOf("") }
	KitSheet({ nav.headache = null }, if (entry == null) tr("Headache") else shortDay(entry.day()) + " · " + clock(entry.at)) {
		Small(tr("Strength"), Modifier.padding(bottom = 8.dp))
		Row(Modifier.padding(bottom = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (n in 1..5) {
				val on = n == strength
				Box(
					Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface2).clickable { strength = n },
					contentAlignment = Alignment.Center,
				) { Text("$n", color = if (on) Theme.colors.onPrimary else Theme.colors.fg, style = Theme.text(17f, if (on) 750 else 500)) }
			}
		}
		Small(tr("Where"), Modifier.padding(bottom = 8.dp))
		FlowRow(Modifier.padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			for (w in HEADACHE_WHERE) Pick(tr(w), w in where) { where = if (w in where) where - w else where + w }
		}
		Small(tr("Taken"), Modifier.padding(bottom = 8.dp))
		FlowRow(Modifier.padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			for (t in HEADACHE_TAKEN + extra) Pick(tr(t), t in taken) { taken = if (t in taken) taken - t else taken + t }
			Pick("", adding, icon = "plus") { adding = !adding }
		}
		if (adding) Row(Modifier.padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Tile(Modifier.weight(1f), radius = 999.dp) { Area(text, { text = it }, tr("Taken"), single = true) }
			IconBtn("check") {
				val t = text.trim()
				if (t.isNotEmpty()) {
					extra = extra + t
					taken = taken + t
				}
				text = ""
				adding = false
			}
		}
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (entry != null) Btn(tr("Delete"), {
				repo.deleteHeadache(entry)
				nav.headache = null
			}, Modifier.weight(1f), primary = false, height = 52.dp)
			Btn(tr("Save"), {
				val places = HEADACHE_WHERE.filter { it in where }
				if (entry == null) repo.logHeadache(strength, places, taken.toList()) else repo.editHeadache(entry, strength, places, taken.toList())
				nav.headache = null
				repo.say(if (entry == null) tr("Headache logged") else tr("Saved"))
			}, Modifier.weight(2f), height = 52.dp)
		}
	}
}

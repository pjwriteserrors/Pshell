package dev.pshell.mind.ui

import dev.pshell.lib.ui.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.mind.App
import dev.pshell.mind.data.CheckIn
import dev.pshell.mind.data.FEELINGS
import dev.pshell.mind.data.MOODS
import dev.pshell.mind.data.Slot
import dev.pshell.mind.data.TAGS
import dev.pshell.mind.data.newId
import dev.pshell.mind.data.tagIcon

@Composable
fun MoodPicker(mood: Int, size: Int = 52, onPick: (Int) -> Unit) {
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
		for (m in 1..5) {
			val on = m == mood
			Column(
				Modifier.width((size + 12).dp).clip(RoundedCornerShape(20.dp)).background(if (on) Theme.colors.surface2 else Theme.colors.bg)
					.clickable { onPick(m) }.padding(vertical = 8.dp),
				horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp),
			) {
				Face(m, size.dp, alpha = if (on) 1f else 0.45f)
				Text(tr(MOODS[m - 1]), color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(12f, if (on) 600 else 400))
			}
		}
	}
}

@Composable
private fun Scale(icon: String, name: String, value: Int, onChange: (Int) -> Unit) {
	Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Glyph(icon, 19f, Theme.colors.muted)
		Text(name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 600))
		Dots(value, onChange)
	}
}

/** Picks from [all] with "+" for an own one ([onAdd] keeps it). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Picks(all: List<String>, picked: MutableList<String>, icon: ((String) -> String)? = null, onAdd: (String) -> Unit) {
	var adding by remember { mutableStateOf(false) }
	var text by remember { mutableStateOf("") }
	FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
		for (item in all) Pick(tr(item), item in picked, icon?.invoke(item)) { if (item in picked) picked.remove(item) else picked.add(item) }
		Pick("", adding, "plus") { adding = !adding }
	}
	if (adding) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Tile(Modifier.weight(1f), radius = 999.dp, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
			Area(text, { text = it }, "", single = true)
		}
		Btn(tr("Add"), {
			val value = text.trim()
			if (value.isNotEmpty()) {
				onAdd(value)
				if (value !in picked) picked.add(value)
			}
			text = ""
			adding = false
		}, height = 40.dp, size = 13f, padding = 16.dp)
	}
}

@Composable
fun CheckInScreen(app: App, nav: Nav, page: Page.CheckIn) {
	val prefs by app.repo.mindPrefs.collectAsState()
	val slot = page.slot ?: Slot.of(System.currentTimeMillis())
	var step by remember { mutableIntStateOf(1) }
	var mood by remember { mutableIntStateOf(3) }
	var energy by remember { mutableIntStateOf(0) }
	var anxiety by remember { mutableIntStateOf(0) }
	var stress by remember { mutableIntStateOf(0) }
	val feelings = remember { mutableStateListOf<String>() }
	val tags = remember { mutableStateListOf<String>() }
	var note by remember { mutableStateOf("") }
	BackHandler(step == 2) { step = 1 }
	val title = checkInTitle(slot)
	Body {
		if (step == 1) {
			SubHead(title, "close", { nav.pop() }) { Text("1/2", Modifier.padding(end = 6.dp), color = Theme.colors.muted, style = Theme.text(13f)) }
			Text(tr("How are you?"), Modifier.padding(start = 4.dp, top = 14.dp, bottom = 18.dp), color = Theme.colors.fg, style = Theme.text(24f, 700))
			MoodPicker(mood) { mood = it }
			Box(Modifier.padding(top = 20.dp)) {
				Card(modifier = Modifier) {
					Scale("lightning_bolt", tr("Energy"), energy) { energy = it }
					HorizontalDivider(color = Theme.colors.line, thickness = 1.dp)
					Scale("weather_partly_cloudy", tr("Anxiety"), anxiety) { anxiety = it }
					HorizontalDivider(color = Theme.colors.line, thickness = 1.dp)
					Scale("thermometer", tr("Stress"), stress) { stress = it }
				}
			}
			Btn(tr("Next"), { step = 2 }, Modifier.fillMaxWidth().padding(top = 6.dp), height = 52.dp, size = 15f)
		} else {
			SubHead(title, "arrow_left", { step = 1 }) { Text("2/2", Modifier.padding(end = 6.dp), color = Theme.colors.muted, style = Theme.text(13f)) }
			Label(tr("Feelings"))
			Picks((FEELINGS + prefs.feelings).distinct(), feelings) { app.repo.savePrefs(prefs.copy(feelings = (prefs.feelings + it).distinct())) }
			Label(tr("What played a part"))
			Picks((TAGS.map { it.first } + prefs.tags).distinct(), tags, ::tagIcon) { app.repo.savePrefs(prefs.copy(tags = (prefs.tags + it).distinct())) }
			Tile(Modifier.padding(top = 16.dp, bottom = 16.dp), radius = 18.dp) { Area(note, { note = it }, tr("Note"), minHeight = 50.dp, size = 14f) }
			Btn(tr("Save"), {
				app.repo.save(CheckIn(newId("ci"), System.currentTimeMillis(), slot, mood, energy, anxiety, stress, feelings.toList(), tags.toList(), note.trim()))
				app.repo.say(tr("Saved"))
				nav.pop()
			}, Modifier.fillMaxWidth(), height = 52.dp, size = 15f)
		}
	}
}

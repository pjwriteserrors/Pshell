package dev.pshell.core

import dev.pshell.lib.ui.tr
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.core.phone.Asks
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Chip
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme
import kotlinx.serialization.json.JsonElement

/**
 * A question of a PC with a form (`phone.ask`, scripts/phone/ask): its
 * fields – text, choice, toggle – and its buttons, the first one the main
 * one. Opened from the question's notification; gone once it is answered
 * (here, on another way, or timed out). Closing leaves the question open.
 */
class AskActivity : ComponentActivity() {
	private var id by androidx.compose.runtime.mutableStateOf("")

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		id = intent.getStringExtra("ask").orEmpty()
		val app = application as App
		setContent {
			val palette by app.palette.collectAsState()
			val open by Asks.open.collectAsState()
			val ask = open.firstOrNull { it.id == id }
			LaunchedEffect(ask == null) { if (ask == null) finish() }
			PshellTheme(palette) {
				Box(Modifier.fillMaxSize().background(Theme.colors.bg)) {
					if (ask != null) Form(ask, onClose = ::finish) { action, values ->
						Asks.answer(ask.id, action = action, values = values)
						finish()
					}
				}
			}
		}
	}

	override fun onNewIntent(intent: android.content.Intent) {
		super.onNewIntent(intent)
		intent.getStringExtra("ask")?.let { id = it }
	}
}

/** The values a form starts with: a field's `default`, a toggle off. */
fun startValues(fields: List<JsonElement>): Map<String, String> = fields.associate { field ->
	val id = field["id"].str
	id to when {
		field["type"].str == "toggle" -> field["default"].bool.toString()
		else -> field["default"].str
	}
}.filterKeys { it.isNotEmpty() }

@Composable
private fun Form(ask: Asks.Ask, onClose: () -> Unit, onAnswer: (String, Map<String, String>) -> Unit) {
	val values = remember(ask.id) { mutableStateMapOf<String, String>().apply { putAll(startValues(ask.fields)) } }
	Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
		Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
			Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
				IconBtn("close", onClose)
				Spacer(Modifier.weight(1f))
				if (ask.pc.isNotEmpty()) Chip(ask.pc, "monitor")
			}
			Text(ask.title.ifEmpty { tr("Question from the PC") }, Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 4.dp), color = Theme.colors.fg, style = Theme.text(24f, 700, (-0.4).sp))
			if (ask.body.isNotEmpty()) Text(ask.body, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp), color = Theme.colors.muted, style = Theme.text(13.5f))
			else Spacer(Modifier.height(12.dp))
			for (field in ask.fields) FormField(field, values)
		}
		val actions = ask.actions.ifEmpty { listOf(dev.pshell.core.phone.json("id" to "ok", "label" to tr("Send"))) }
		Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			// the first is the main one: filled, at the end
			for (action in actions.drop(1).take(2)) {
				Btn(action["label"].str.ifEmpty { action["id"].str }, { onAnswer(action["id"].str, values.toMap()) }, Modifier.weight(1f), primary = false, height = 52.dp, size = 15f, padding = 12.dp)
			}
			val main = actions.first()
			Btn(main["label"].str.ifEmpty { main["id"].str }, { onAnswer(main["id"].str, values.toMap()) }, Modifier.weight(if (actions.size > 1) 2f else 1f), height = 52.dp, size = 15f, padding = 12.dp)
		}
	}
}

/** `.fld`: a label and a text field, the options as steps, or a toggle row. */
@Composable
private fun FormField(field: JsonElement, values: SnapshotStateMap<String, String>) {
	val id = field["id"].str
	val label = field["label"].str.ifEmpty { id }
	val type = field["type"].str
	val options = field["options"].list.map { it.str }
	Column(Modifier.padding(bottom = 12.dp)) {
		if (type == "toggle") {
			Row(
				Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).padding(horizontal = 14.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text(label, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f))
				dev.pshell.lib.ui.KitToggle(values[id] == "true", { values[id] = it.toString() })
			}
			return@Column
		}
		Text(label, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(12f))
		if (options.isNotEmpty()) {
			Row(Modifier.horizontalScroll(rememberScrollState())) { dev.pshell.lib.ui.SettingSteps(options, options.indexOf(values[id]), { values[id] = options[it] }) }
			return@Column
		}
		val area = type == "area"
		Box(
			Modifier.fillMaxWidth().heightIn(min = if (area) 72.dp else 46.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2)
				.padding(horizontal = 14.dp, vertical = if (area) 12.dp else 0.dp),
			contentAlignment = if (area) Alignment.TopStart else Alignment.CenterStart,
		) {
			val value = values[id].orEmpty()
			if (value.isEmpty() && field["placeholder"].str.isNotEmpty()) Text(field["placeholder"].str, color = Theme.colors.muted, style = Theme.text(14.5f))
			BasicTextField(
				value, { values[id] = it }, Modifier.fillMaxWidth(), singleLine = !area,
				textStyle = Theme.text(14.5f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
				keyboardOptions = KeyboardOptions(keyboardType = if (type == "number") KeyboardType.Number else KeyboardType.Text),
			)
		}
	}
}

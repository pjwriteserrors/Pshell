package dev.pshell.lib.stream

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme

/** `.step`: done, the one going on (its own [icon]), failed or still to come. */
@Composable
fun StepRow(text: String, phase: Stream.Phase, end: String = "", icon: String? = null, onClick: (() -> Unit)? = null) {
	val (glyph, color) = when (phase) {
		Stream.Phase.Done -> "check" to Theme.colors.green
		Stream.Phase.Current -> (icon ?: "progress_clock") to Theme.colors.primary
		Stream.Phase.Failed -> "alert_circle_outline" to Theme.colors.red
		Stream.Phase.Todo -> (icon ?: "circle_outline") to Theme.colors.muted
	}
	Row(
		Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { Glyph(glyph, 20f, color) }
		Text(text, Modifier.padding(start = 12.dp).weight(1f), color = if (phase == Stream.Phase.Todo) Theme.colors.muted else Theme.colors.fg, style = Theme.text(14f))
		if (end.isNotEmpty()) Text(end, color = Theme.colors.muted, style = Theme.text(12f))
	}
}

/** The PIN Moonlight shows, [onMoonlight] opens it to add the PC, [onPair] hands the PIN over. */
@Composable
fun PairRow(pin: String, onPin: (String) -> Unit, onPair: () -> Unit, onMoonlight: (() -> Unit)?) {
	Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Field(pin, { onPin(it.filter(Char::isDigit).take(4)) }, "PIN", Modifier.weight(1f), icon = "dialpad", keyboard = KeyboardType.NumberPassword, mono = true)
		if (onMoonlight != null) Btn("Moonlight", onMoonlight, primary = false, height = 48.dp, padding = 16.dp)
		Btn(tr("Pair"), onPair, height = 48.dp, padding = 16.dp, enabled = pin.length == 4)
	}
}

package dev.pshell.lib.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A text field in the shape of the mockup's `.search` pill. */
@Composable
fun Field(
	value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, icon: String? = null,
	password: Boolean = false, keyboard: KeyboardType = KeyboardType.Text, mono: Boolean = false, onDone: (() -> Unit)? = null,
	background: androidx.compose.ui.graphics.Color = Theme.colors.surface2,
) {
	Row(
		modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(background).padding(horizontal = 16.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		if (icon != null) Glyph(icon, 20f, Theme.colors.muted)
		Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
			val style = Theme.text(15f).let { if (mono) it.copy(fontFamily = Theme.mono) else it }
			if (value.isEmpty()) Text(placeholder, color = Theme.colors.muted, style = style)
			BasicTextField(
				value, onChange, Modifier.fillMaxWidth(), singleLine = true,
				textStyle = style.copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
				visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
				keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard, imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next),
				keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
			)
		}
	}
}

/** A dialog in the app's colours. */
@Composable
fun Ask(
	title: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, dismiss: String? = tr("Cancel"),
	enabled: Boolean = true, onDismissButton: (() -> Unit)? = null, content: (@Composable () -> Unit)? = null,
) {
	AlertDialog(
		onDismissRequest = onDismiss,
		containerColor = Theme.colors.surface,
		shape = RoundedCornerShape(26.dp),
		title = { Text(title, color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp)) },
		text = content?.let { { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { it() } } },
		confirmButton = { Btn(confirm, onConfirm, enabled = enabled, height = 40.dp, size = 14f, padding = 18.dp) },
		dismissButton = dismiss?.let { { Btn(it, onDismissButton ?: onDismiss, primary = false, height = 40.dp, size = 14f, padding = 18.dp) } },
	)
}

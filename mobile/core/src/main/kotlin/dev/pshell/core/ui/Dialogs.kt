package dev.pshell.core.ui

import dev.pshell.lib.ui.*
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import dev.pshell.core.App
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Admin actions want a recently confirmed session: on 403 `confirm` the
 * password (and the code with TOTP) is asked for, then the action runs again.
 */
class Confirmer(private val app: App, private val scope: CoroutineScope) {
	private var pending by mutableStateOf<(suspend () -> Unit)?>(null)
	private var password by mutableStateOf("")
	private var code by mutableStateOf("")
	private var error by mutableStateOf<String?>(null)

	fun run(action: suspend () -> Unit) {
		scope.launch {
			try {
				action()
			} catch (failure: ApiError) {
				if (failure.status == 403 && failure.code == "confirm") {
					password = ""
					code = ""
					error = null
					pending = action
				} else app.store.message.value = if (failure.status == 0) tr("Server not reachable") else failure.message
			}
		}
	}

	@Composable
	fun Dialog() {
		val action = pending ?: return
		val totp = app.core.account.value?.totp == true
		Ask(tr("Confirm"), tr("Confirm"), onConfirm = {
			scope.launch {
				try {
					app.core.confirm(password, code.takeIf { totp })
					pending = null
					run(action)
				} catch (failure: ApiError) {
					error = if (failure.status == 0) tr("Server not reachable") else failure.message
				}
			}
		}, onDismiss = { pending = null }, enabled = password.isNotEmpty()) {
			Field(password, { password = it }, tr("Password"), password = true, background = Theme.colors.surface2)
			if (totp) Field(code, { code = it.filter(Char::isDigit).take(8) }, tr("Code"), keyboard = KeyboardType.NumberPassword)
			error?.let { Text(it, color = Theme.colors.red, style = Theme.text(13f)) }
		}
	}
}

@Composable
fun rememberConfirmer(app: App): Confirmer {
	val scope = rememberCoroutineScope()
	return remember { Confirmer(app, scope) }
}

package dev.pshell.core.ui

import dev.pshell.lib.ui.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.core.App
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.Addresses
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

@Composable
private fun Centered(icon: String, title: String, content: @Composable () -> Unit) {
	Box(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
		Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) {
				Glyph(icon, 32f, Theme.colors.primary)
			}
			Text(title, color = Theme.colors.fg, style = Theme.text(26f, 700, (-0.5).sp), modifier = Modifier.padding(bottom = 10.dp))
			content()
		}
	}
}

@Composable
fun Login(app: App) {
	val scope = rememberCoroutineScope()
	var name by rememberSaveable { mutableStateOf("") }
	var password by remember { mutableStateOf("") }
	var code by remember { mutableStateOf("") }
	var needCode by rememberSaveable { mutableStateOf(false) }
	var error by remember { mutableStateOf<String?>(null) }
	var busy by remember { mutableStateOf(false) }
	val submit = {
		if (!busy && name.isNotBlank() && password.isNotEmpty()) {
			busy = true
			error = null
			scope.launch {
				try {
					app.core.login(name.trim(), password, code.takeIf { needCode })
				} catch (failure: ApiError) {
					when {
						failure.code == "totp" && !needCode -> needCode = true
						failure.status == 0 -> error = tr("Server not reachable")
						else -> error = failure.message
					}
				} finally {
					busy = false
				}
			}
		}
	}
	Centered("server_network", "netcore") {
		Field(name, { name = it }, tr("Name"))
		Field(password, { password = it }, tr("Password"), password = true, onDone = if (needCode) null else submit)
		if (needCode) Field(code, { code = it.filter(Char::isDigit).take(8) }, tr("Code"), keyboard = KeyboardType.NumberPassword, onDone = submit)
		error?.let { Text(it, color = Theme.colors.red, style = Theme.text(13f)) }
		Btn(tr("Sign in"), submit, Modifier.fillMaxWidth().padding(top = 6.dp), enabled = !busy && name.isNotBlank() && password.isNotEmpty())
	}
}

/** No address answered: one can be typed in. */
@Composable
fun Offline(app: App) {
	val scope = rememberCoroutineScope()
	val searching by app.core.searching.collectAsState()
	var address by rememberSaveable { mutableStateOf(app.core.fixedAddress ?: app.core.prefs.getString("last", null) ?: Addresses.HOME) }
	androidx.compose.runtime.LaunchedEffect(Unit) {
		while (true) {
			kotlinx.coroutines.delay(15_000)
			if (!app.core.searching.value) app.core.find()
		}
	}
	Centered("lan_disconnect", tr("Server not reachable")) {
		Field(address, { address = it }, Addresses.HOME, keyboard = KeyboardType.Uri, onDone = {
			app.core.useAddress(Addresses.normalize(address))
			scope.launch { app.core.find() }
		})
		Btn(tr("Connect"), {
			app.core.useAddress(Addresses.normalize(address))
			scope.launch { app.core.find() }
		}, Modifier.fillMaxWidth().padding(top = 6.dp), enabled = !searching)
		Btn(tr("Search again"), {
			app.core.useAddress(null)
			scope.launch { app.core.find() }
		}, Modifier.fillMaxWidth(), primary = false, enabled = !searching)
	}
}

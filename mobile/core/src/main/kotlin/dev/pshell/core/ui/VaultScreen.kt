package dev.pshell.core.ui

import dev.pshell.core.vault.devicePublic
import dev.pshell.lib.ui.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.core.App
import dev.pshell.core.crypto.Box as Sealed
import dev.pshell.core.crypto.Words
import dev.pshell.lib.core.VaultMember
import dev.pshell.lib.core.VaultState
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

private fun wordsOf(app: App, pubkey: String): List<String> = runCatching { Words.of(app.words, Sealed.unb64(pubkey)) }.getOrDefault(emptyList())

private fun plural(count: Int, one: String, many: String) = if (count == 1) one else many

@Composable
fun VaultScreen(app: App, onReview: (VaultMember) -> Unit, onRecovery: () -> Unit) {
	val store = app.store
	val vault by store.vault.collectAsState()
	val entries by store.entries.collectAsState()
	val devices by store.devices.collectAsState()
	val scope = rememberCoroutineScope()
	var busy by remember { mutableStateOf(false) }
	var recoveryKey by remember { mutableStateOf<String?>(null) }
	rememberMinute()
	val me = app.core.deviceId
	val state = vault ?: VaultState.Empty
	val names = state.devices.associate { it.device to it.name } + devices.associate { it.id to it.name }

	fun run(block: suspend () -> Unit) {
		if (busy) return
		busy = true
		scope.launch {
			store.act(block)
			busy = false
			store.refreshVault()
		}
	}

	Body(onRefresh = { store.refreshVault() }) {
		Head("Vault")
		Card {
			// .vault-hero
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
				Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) {
					Glyph(if (state.inVault) "shield_check_outline" else "shield_lock_outline", 32f, Theme.colors.primary)
				}
				Column {
					Text(if (vault == null) "–" else if (state.exists) "Encrypted" else "No vault", color = Theme.colors.fg, style = Theme.text(18f, 700))
					val since = state.devices.mapNotNull { it.created }.minOrNull()
					val line = when {
						!state.exists -> ""
						state.meState == "pending" -> "Waiting for approval"
						else -> listOfNotNull("Key ${state.epoch}", since?.let { "since ${Format.date(it)}" }).joinToString(" · ")
					}
					if (line.isNotEmpty()) Text(line, color = Theme.colors.muted, style = Theme.text(12.5f))
				}
			}
			if (state.exists) {
				// .stats
				Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					val count = entries
					val waiting = state.pending.count { it.device != me }
					Stat(count?.toString() ?: "–", plural(count ?: 2, "Entry", "Entries"), Modifier.weight(1f))
					Stat(state.active.size.toString(), plural(state.active.size, "Device", "Devices"), Modifier.weight(1f))
					Stat(waiting.toString(), plural(waiting, "Request", "Requests"), Modifier.weight(1f))
				}
			}
			when {
				vault == null -> {}
				!state.exists -> Btn("Create vault", { run { recoveryKey = store.vaultOps.create() } }, Modifier.fillMaxWidth().padding(top = 14.dp), icon = "plus", enabled = !busy)
				state.meState == null -> Btn("Join", { run { store.vaultOps.join() } }, Modifier.fillMaxWidth().padding(top = 14.dp), icon = "login", enabled = !busy)
				state.meState == "pending" -> WordGrid(Words.of(app.words, app.core.devicePublic()), Modifier.padding(top = 14.dp))
			}
		}

		val requests = state.pending.filter { it.device != me }
		if (requests.isNotEmpty()) {
			Label(plural(requests.size, "Request", "Requests"))
			Card(tight = true) {
				for (member in requests) {
					ListRow("cellphone", member.name, iconColor = Theme.colors.amber, subtitle = { Sub(Format.ago(member.created)) }) {
						if (state.inVault) Btn("Review", { onReview(member) }, height = 36.dp, size = 13f)
					}
				}
			}
		}

		if (state.active.isNotEmpty()) {
			Label("Devices in the vault")
			Card(tight = true) {
				for (member in state.active) {
					val kind = devices.firstOrNull { it.id == member.device }?.kind ?: "phone"
					val line = when {
						member.device == me -> "This device"
						member.approvedBy == "created" -> "Created the vault"
						member.approvedBy == "recovery" -> "Recovered"
						else -> "Approved by ${names[member.approvedBy] ?: member.approvedBy}"
					}
					ListRow(Format.kindIcon(kind), member.name, subtitle = { Sub(line) })
				}
			}
		}

		if (state.exists) {
			Card(tight = true) {
				ListRow("key_variant", "Recovery key", onClick = onRecovery) { Chevron() }
			}
		}
	}

	recoveryKey?.let { key ->
		val context = LocalContext.current
		Ask("Recovery key", "Done", onConfirm = { recoveryKey = null }, onDismiss = {}, dismiss = "Copy", onDismissButton = { copy(context, key) }) {
			Text(key, color = Theme.colors.fg, style = Theme.text(16f, 600, 0.5.sp).copy(fontFamily = Theme.mono))
			Text("Shown only once", color = Theme.colors.muted, style = Theme.text(12.5f))
		}
	}
}

private fun copy(context: Context, key: String) {
	val clip = ClipData.newPlainText("Recovery key", key)
	clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
	context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

/** `.stats div` */
@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
	Column(modifier.clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(horizontal = 12.dp, vertical = 10.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(20f, 700))
		Text(label, color = Theme.colors.muted, style = Theme.text(11.5f))
	}
}

/** Mockup screen 4: a device asks to be let in. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApproveSheet(app: App, shell: Shell, member: VaultMember, onClose: () -> Unit) {
	val store = app.store
	val scope = rememberCoroutineScope()
	val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
	val devices by store.devices.collectAsState()
	var busy by remember { mutableStateOf(false) }
	val device = devices.firstOrNull { it.id == member.device }
	val words = remember(member.pubkey) { wordsOf(app, member.pubkey) }

	fun close() {
		scope.launch {
			sheet.hide()
			onClose()
		}
	}

	fun allow() {
		if (busy) return
		shell.authenticate(member.name) { ok ->
			if (!ok) return@authenticate
			busy = true
			scope.launch {
				if (store.act { store.vaultOps.approve(member) }) close()
				busy = false
				store.refreshVault()
			}
		}
	}

	ModalBottomSheet(
		onDismissRequest = onClose, sheetState = sheet, containerColor = Theme.colors.surface,
		shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), scrimColor = Color.Black.copy(alpha = 0.55f),
		dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 18.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.line)) },
	) {
		Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 30.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
					Glyph(Format.kindIcon(device?.kind ?: "phone"), 26f, Theme.colors.amber)
				}
				Column {
					Text(member.name, color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp))
					val meta = listOfNotNull("New device", device?.lastIp?.takeIf { it.isNotEmpty() }, Format.ago(member.created).lowercase().takeIf { member.created != null })
					Text(meta.joinToString(" · "), Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
				}
			}
			WordGrid(words, Modifier.padding(top = 20.dp, bottom = 22.dp))
			Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Btn("Deny", {
					if (!busy) {
						busy = true
						scope.launch {
							if (store.act { store.vaultOps.deny(member) }) close()
							busy = false
							store.refreshVault()
						}
					}
				}, Modifier.weight(1f), primary = false, icon = "close", height = 52.dp, size = 15f, enabled = !busy)
				Btn("Allow", ::allow, Modifier.weight(1f), icon = "check", height = 52.dp, size = 15f, enabled = !busy)
			}
			Column(
				Modifier.fillMaxWidth().padding(top = 22.dp).clip(RoundedCornerShape(16.dp)).clickable(enabled = !busy, onClick = ::allow),
				horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Glyph("fingerprint", 40f, Theme.colors.primary)
				Text("Fingerprint", color = Theme.colors.muted, style = Theme.text(12.5f))
			}
		}
	}
}

/** The recovery key typed in: this device lets itself into the vault. */
@Composable
fun RecoveryScreen(app: App, onBack: () -> Unit) {
	val store = app.store
	val scope = rememberCoroutineScope()
	var text by remember { mutableStateOf("") }
	var busy by remember { mutableStateOf(false) }
	val vault by store.vault.collectAsState()
	Body(onRefresh = { store.refreshVault() }) {
		BackHead("Recovery key", onBack)
		if (vault?.inVault == true) {
			Card {
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					Glyph("shield_check_outline", 24f, Theme.colors.green)
					Text("In the vault", color = Theme.colors.fg, style = Theme.text(14.5f, 600))
				}
			}
		} else {
			Field(text, { text = it.uppercase() }, "XXXX-XXXX-…", mono = true, keyboard = androidx.compose.ui.text.input.KeyboardType.Ascii)
			Btn("Recover", {
				busy = true
				scope.launch {
					if (store.act { store.vaultOps.recover(text) }) {
						store.refreshVault()
						onBack()
					}
					busy = false
				}
			}, Modifier.fillMaxWidth().padding(top = 14.dp), icon = "key_variant", enabled = !busy && text.count { it.isLetterOrDigit() } >= 52)
		}
	}
}

/** `.head` with a way back */
@Composable
fun BackHead(title: String, onBack: () -> Unit) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
		IconBtn("arrow_left", onBack)
		Box(Modifier.width(12.dp).height(1.dp))
		Text(title, color = Theme.colors.fg, style = Theme.text(26f, 700, (-0.5).sp))
	}
}

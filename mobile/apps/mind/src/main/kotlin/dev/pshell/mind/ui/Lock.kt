package dev.pshell.mind.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.WordGrid
import dev.pshell.mind.App
import dev.pshell.mind.crypto.Recovery
import dev.pshell.mind.crypto.Seal
import kotlinx.coroutines.launch

@Composable
private fun Mark() {
	Box(Modifier.size(76.dp).clip(RoundedCornerShape(26.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) {
		Glyph("brain", 38f, Theme.colors.primary)
	}
}

/** `.lockscr`: the fingerprint or the phone's PIN opens the key. */
@Composable
fun LockScreen(app: App, shell: Shell) {
	var failed by remember { mutableStateOf(false) }
	var recover by remember { mutableStateOf(false) }
	if (recover) return EnterKey(app, shell) { recover = false }
	fun unlock() = shell.authenticate("Mind") { ok ->
		if (!ok) return@authenticate
		if (!app.repo.unlock()) failed = true
	}
	LaunchedEffect(Unit) { unlock() }
	Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(top = 150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
		Mark()
		Text("Mind", Modifier.padding(top = 14.dp), color = Theme.colors.fg, style = Theme.text(22f, 700))
		Spacer(Modifier.weight(1f))
		Box(Modifier.size(74.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { unlock() }, contentAlignment = Alignment.Center) {
			Glyph("fingerprint", 40f, Theme.colors.primary)
		}
		Text(if (failed) tr("Recovery key") else tr("Use PIN"), Modifier.padding(top = 14.dp, bottom = 60.dp).clickable { if (failed) recover = true else unlock() },
			color = Theme.colors.muted, style = Theme.text(13f))
	}
}

/** The first start: a new key, or the recovery key of the entries another phone made. */
@Composable
fun SetupScreen(app: App, shell: Shell) {
	var remote by remember { mutableStateOf<Boolean?>(null) }
	var created by remember { mutableStateOf<ByteArray?>(null) }
	var entering by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) { remote = app.repo.remoteHasKey() }
	val seed = created
	when {
		entering -> EnterKey(app, shell) { entering = false }
		seed != null -> Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp, vertical = 24.dp)) {
			Text(tr("Recovery key"), color = Theme.colors.fg, style = Theme.text(24f, 700))
			Text(tr("Write these down"), Modifier.padding(top = 6.dp, bottom = 22.dp), color = Theme.colors.muted, style = Theme.text(14f))
			WordGrid(Recovery.words(app.repo.table, seed))
			Spacer(Modifier.weight(1f))
			Btn(tr("Done"), {
				shell.authenticate("Mind") { ok -> if (ok) runCatching { app.repo.adopt(seed) }.onFailure { app.repo.say(tr("Could not keep the key")) } }
			}, Modifier.fillMaxWidth(), height = 52.dp, size = 15f)
		}
		else -> Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(start = 22.dp, end = 22.dp, top = 150.dp, bottom = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Mark()
			Text("Mind", Modifier.padding(top = 14.dp), color = Theme.colors.fg, style = Theme.text(22f, 700))
			Spacer(Modifier.weight(1f))
			if (remote == false) Btn(tr("Create key"), { created = Seal.newSeed() }, Modifier.fillMaxWidth(), height = 52.dp, size = 15f)
			if (remote != null) Btn(tr("Enter recovery key"), { entering = true }, Modifier.fillMaxWidth().padding(top = 10.dp), primary = remote == true, height = 52.dp, size = 15f)
		}
	}
}

@Composable
private fun EnterKey(app: App, shell: Shell, onBack: () -> Unit) {
	var text by remember { mutableStateOf("") }
	val scope = rememberCoroutineScope()
	Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
		SubHead(tr("Recovery key"), onBack = onBack)
		Tile(radius = 20.dp) { Area(text, { text = it }, tr("%d words", Seal.SEED), minHeight = 140.dp, size = 16f) }
		Spacer(Modifier.height(16.dp))
		Spacer(Modifier.weight(1f))
		Btn(tr("Open"), {
			val seed = Recovery.parse(app.repo.table, text)
			when {
				seed == null -> app.repo.say(tr("That is not a recovery key"))
				else -> scope.launch {
					app.repo.remoteHasKey()
					if (!app.repo.fits(seed)) app.repo.say(tr("Wrong recovery key"))
					else shell.authenticate("Mind") { ok -> if (ok) runCatching { app.repo.adopt(seed) }.onFailure { app.repo.say(tr("Could not keep the key")) } }
				}
			}
		}, Modifier.fillMaxWidth().padding(bottom = 16.dp), height = 52.dp, size = 15f)
	}
}

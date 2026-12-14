package dev.pshell.core.ui

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.sp

import dev.pshell.lib.ui.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.core.App
import dev.pshell.core.LauncherApp
import dev.pshell.core.link.LinkView
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.VaultMember
import dev.pshell.lib.core.Addresses
import dev.pshell.lib.ui.Theme

@Composable
fun HomeScreen(app: App, shell: Shell, onReview: (VaultMember) -> Unit, onBell: () -> Unit) {
	val store = app.store
	val account by app.core.account.collectAsState()
	val base by app.core.base.collectAsState()
	val vpn by app.core.vpn.collectAsState()
	val live by store.live.collectAsState()
	val vault by store.vault.collectAsState()
	val pcs by store.pcs.collectAsState()
	val apps by store.apps.collectAsState()
	val views by app.links.views.collectAsState()
	var query by rememberSaveable { mutableStateOf("") }
	val me = app.core.deviceId
	val request = vault?.takeIf { it.inVault }?.pending?.firstOrNull { it.device != me }

	Body(onRefresh = { store.refreshStart() }) {
		// .hello
		Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			val name = account?.name.orEmpty()
			Box(
				Modifier.size(42.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Theme.colors.primary, Theme.colors.pink), Offset.Zero, Offset.Infinite)),
				contentAlignment = Alignment.Center,
			) {
				Text(name.take(1).uppercase(), color = Theme.colors.onPrimary, style = Theme.text(16f, 700))
			}
			Column(Modifier.weight(1f)) {
				Text(name, color = Theme.colors.fg, style = Theme.text(22f, 750, (-0.5).sp))
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Dot(if (live) DotState.On else DotState.Warn)
					val where = when (Addresses.where(base, vpn)) {
						Addresses.Where.Home -> "Home"
						Addresses.Where.Vpn -> "VPN"
						else -> base?.removePrefix("http://")?.removePrefix("https://").orEmpty()
					}
					Text(if (live) "$where · all in sync" else where, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
				}
			}
			IconBtn("bell_outline", onBell)
		}

		Field(query, { query = it }, "Search", Modifier.padding(bottom = 14.dp), icon = "magnify")

		if (request != null) {
			// .ask
			Row(
				Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.primarySoft).padding(start = 14.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Glyph("shield_lock_outline", 24f, Theme.colors.primary)
				Column(Modifier.weight(1f)) {
					Text(request.name, color = Theme.colors.fg, style = Theme.text(14.5f, 700))
					Text("wants into the vault", color = Theme.colors.fg, style = Theme.text(13.5f))
				}
				Btn("Review", { onReview(request) }, height = 36.dp, size = 13f, padding = 14.dp)
			}
		}

		if (pcs.isNotEmpty()) {
			Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
				pcs.chunked(2).forEach { row ->
					Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						row.forEach { pc -> PcCard(app, shell, pc, app.links.view(pc, views), Modifier.weight(1f)) }
						if (row.size == 1) Spacer(Modifier.weight(1f))
					}
				}
			}
		}

		val shown = apps.filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }
		if (shown.isNotEmpty()) {
			dev.pshell.lib.ui.Section("Apps")
			Column(Modifier.padding(horizontal = 2.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
				shown.chunked(4).forEach { row ->
					Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						row.forEach { item -> AppTile(item, Modifier.weight(1f)) { shell.launch(item.pkg) } }
						repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
					}
				}
			}
		}
	}
}

/** `.pc` */
@Composable
private fun PcCard(app: App, shell: Shell, pc: Pc, view: LinkView?, modifier: Modifier) {
	val awake = pc.online || view?.linked == true
	// the state reads before the text: green wash when open, amber when locked, flat asleep
	val tone = when {
		awake && view?.locked == true -> Theme.colors.amber
		awake -> Theme.colors.green
		pc.waking -> Theme.colors.amber
		else -> null
	}
	val background = if (tone != null) Brush.linearGradient(listOf(tone.copy(alpha = 0.22f).compositeOver(Theme.colors.surface), Theme.colors.surface), Offset.Zero, Offset(500f, 700f))
	else Brush.linearGradient(listOf(Theme.colors.surface, Theme.colors.surface))
	Column(modifier.clip(RoundedCornerShape(26.dp)).background(background).padding(horizontal = 16.dp, vertical = 15.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Box(Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background((tone ?: Theme.colors.faint).copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
				Glyph(Format.kindIcon(pc.kind), 21f, tone ?: Theme.colors.muted)
			}
			Text(pc.name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Text(pcState(pc, view), Modifier.padding(top = 10.dp, bottom = 12.dp), color = tone ?: Theme.colors.muted, style = Theme.text(12.5f, 600), maxLines = 1)
		Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			if (awake) {
				Act("content_paste", view?.clipboard == true) { app.links.forPc(pc)?.let { app.links.clipboard(it, shell.clipboardText()) } }
				Act("file_send_outline", view?.files == true) { app.links.forPc(pc)?.let { link -> shell.pickFiles { app.links.send(link, it) } } }
				if (pc.steer) Act("lock_outline", view?.canLock == true || pc.online) { app.store.lock(pc) }
			} else if (pc.steer) Act("power_plug", !pc.waking) { app.store.wake(pc) }
		}
	}
}

fun pcDot(pc: Pc, view: LinkView? = null) = when {
	pc.online || view?.linked == true -> DotState.On
	pc.waking -> DotState.Warn
	else -> DotState.Off
}

/** Locked or not from the PC's own link; core's remote power without one. */
fun pcState(pc: Pc, view: LinkView? = null) = when {
	view?.locked == true -> "Awake · locked"
	view?.locked == false -> "Awake · unlocked"
	pc.online && pc.session -> "Awake · signed in"
	pc.online || view?.linked == true -> "Awake"
	pc.waking -> "Waking"
	else -> "Asleep"
}

/** `.pc .acts span` */
@Composable
private fun Act(icon: String, enabled: Boolean, onClick: () -> Unit) {
	Box(
		Modifier.size(36.dp).clip(RoundedCornerShape(13.dp)).background(Theme.colors.surface3).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.4f),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, 17f) }
}

/** `.app` */
@Composable
private fun AppTile(item: LauncherApp, modifier: Modifier, onClick: () -> Unit) {
	Column(modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
		Box(Modifier.size(60.dp).clip(RoundedCornerShape(21.dp)).background(Theme.colors.surface2)) {
			Image(item.icon.asImageBitmap(), item.label, Modifier.size(58.dp), contentScale = ContentScale.Crop)
		}
		Text(item.label, color = Theme.colors.fg, style = Theme.text(11.5f), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

package dev.pshell.core.ui

import dev.pshell.lib.ui.*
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.core.App
import dev.pshell.lib.core.Device
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder

/** `.badge.ctl` / `.badge.view`: what another member granted this phone's user */
@Composable
fun AccessBadge(level: String) {
	val color = if (level == "control") Theme.colors.blue else Theme.colors.green
	Text(
		if (level == "control") tr("Control") else tr("View"),
		Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 3.dp),
		color = color, style = Theme.text(11.5f),
	)
}

/** `.av`: a member's initials on a colour of its own */
@Composable
fun Avatar(name: String, size: Float = 30f) {
	val colors = listOf(Theme.colors.pink, Theme.colors.blue, Theme.colors.green, Theme.colors.amber, Theme.colors.cyan, Theme.colors.primary)
	val color = colors[Math.floorMod(name.hashCode(), colors.size)]
	Box(Modifier.size(size.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
		Text(initials(name), color = Theme.colors.onPrimary, style = Theme.text(size * 0.4f, 700))
	}
}

fun initials(name: String): String {
	val words = name.trim().split(' ').filter { it.isNotEmpty() }
	return when {
		words.size >= 2 -> "${words[0][0]}${words[1][0]}".uppercase()
		else -> name.trim().take(2)
	}
}

/** The owner's sheet of one device: whom it is shared with, at which level. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(app: App, device: Device, pc: Pc?, confirmer: Confirmer, onClose: () -> Unit) {
	val store = app.store
	val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
	val account by app.core.account.collectAsState()
	var users by remember { mutableStateOf<List<String>>(emptyList()) }
	var picking by remember { mutableStateOf(false) }
	LaunchedEffect(device.id) {
		store.act { users = app.core.call("GET", "/api/users")["users"].list.map { it["name"].str }.filter { it.isNotEmpty() } }
	}
	val owner = device.member.ifEmpty { device.owner }
	val candidates = users.filter { it != owner && it != account?.name && device.grants.none { g -> g.user == it } }

	fun grant(user: String, level: String) = confirmer.run {
		app.core.call("POST", "/api/devices/${device.id}/grants", JsonObject(mapOf("user" to JsonPrimitive(user), "level" to JsonPrimitive(level))))
		store.refreshDevices()
	}

	fun drop(user: String) = confirmer.run {
		app.core.call("DELETE", "/api/devices/${device.id}/grants/${URLEncoder.encode(user, "UTF-8").replace("+", "%20")}")
		store.refreshDevices()
	}

	ModalBottomSheet(
		onDismissRequest = onClose, sheetState = sheet, containerColor = Theme.colors.surface,
		shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), scrimColor = Color.Black.copy(alpha = 0.55f),
		dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 18.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.line)) },
	) {
		Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 30.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
					Glyph(Format.kindIcon(device.kind), 26f)
				}
				Column {
					Text(device.name, color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
					val state = when {
						pc != null -> pcState(pc).lowercase()
						device.online -> tr("online")
						else -> Format.ago(device.lastSeen).lowercase()
					}
					val meta = listOfNotNull(Format.kind(device.kind), state, owner.takeIf { device.access == "admin" && it.isNotEmpty() })
					Text(meta.joinToString(" · "), Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
				}
			}
			if (device.grants.isNotEmpty()) {
				Text(tr("Shared with"), Modifier.padding(top = 18.dp, bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(12f))
				for (grant in device.grants) {
					Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						Avatar(grant.user)
						Text(grant.user, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Levels(grant.level) { if (it != grant.level) grant(grant.user, it) }
						Box(Modifier.size(30.dp).clip(CircleShape).clickable { drop(grant.user) }, contentAlignment = Alignment.Center) {
							Glyph("close", 18f, Theme.colors.faint)
						}
					}
				}
			}
			// .addrow
			Box(Modifier.padding(top = if (device.grants.isEmpty()) 18.dp else 10.dp)) {
				val line = Theme.colors.line
				Row(
					Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(14.dp))
						.drawBehind {
							drawRoundRect(line, cornerRadius = CornerRadius(14.dp.toPx()),
								style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
						}
						.clickable(enabled = candidates.isNotEmpty()) { picking = true }.padding(horizontal = 14.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
				) {
					Glyph("account_plus", 18f, Theme.colors.muted)
					Text(tr("Share with…"), color = Theme.colors.muted, style = Theme.text(13.5f))
				}
				DropdownMenu(picking, { picking = false }, containerColor = Theme.colors.surface2, shape = RoundedCornerShape(16.dp)) {
					for (user in candidates) {
						DropdownMenuItem({ Text(user, color = Theme.colors.fg, style = Theme.text(14.5f)) }, {
							picking = false
							grant(user, "view")
						}, leadingIcon = { Avatar(user, 26f) })
					}
				}
			}
		}
	}
}

/** `.lv2`: View | Control */
@Composable
private fun Levels(level: String, onPick: (String) -> Unit) {
	Row(Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(3.dp)) {
		for ((value, label) in listOf("view" to tr("View"), "control" to tr("Control"))) {
			val on = value == level
			Text(
				label,
				Modifier.clip(CircleShape).background(if (on) Theme.colors.surface3 else Color.Transparent).clickable { onPick(value) }
					.padding(horizontal = 10.dp, vertical = 5.dp),
				color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(12f, if (on) 600 else 400),
			)
		}
	}
}

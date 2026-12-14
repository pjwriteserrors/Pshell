package dev.pshell.core.ui

import androidx.compose.ui.Alignment

import dev.pshell.lib.ui.*
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.pshell.core.App
import dev.pshell.lib.core.Sample
import dev.pshell.lib.core.Service
import dev.pshell.lib.ui.Theme

@Composable
fun ServerScreen(app: App, onSecurity: () -> Unit) {
	val store = app.store
	val sample by store.sample.collectAsState()
	val history by store.history.collectAsState()
	val services by store.services.collectAsState()
	val guard by store.guard.collectAsState()
	val last by store.lastLogin.collectAsState()
	val base by app.core.base.collectAsState()
	val h24 = DateFormat.is24HourFormat(LocalContext.current)

	Body(onRefresh = { store.refreshServer() }) {
		Head("netcore") {
			when {
				base == null -> Chip("Offline", "lan_disconnect", Theme.colors.faint)
				guard == "ok" -> Chip("All good", "check", Theme.colors.green)
				guard == "tight" -> Chip("Tight", "alert_outline", Theme.colors.amber)
				guard == "critical" -> Chip("Critical", "alert", Theme.colors.red)
			}
		}
		dev.pshell.lib.ui.Hero(Modifier.padding(bottom = 12.dp)) {
			val now = sample
			// the Pi at a glance: memory as the ring, temperature as the number
			Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
				val hot = (now?.temp ?: 0.0) >= 70
				dev.pshell.lib.ui.Ring(
					listOf((now?.memFill ?: 0f) to Theme.colors.primary, (now?.diskFill ?: 0f) to Theme.colors.blue), size = 96.dp, stroke = 10.dp,
				) { Text(now?.memFill?.let(Format::percent) ?: "–", color = Theme.colors.fg, style = Theme.text(15f, 700)) }
				Column(Modifier.weight(1f)) {
					dev.pshell.lib.ui.BigNumber(now?.temp?.let { "${it.toInt()}" } ?: "–", unit = "°C", size = 44f, color = if (hot) Theme.colors.amber else Theme.colors.fg)
					Text("Load ${now?.load1?.let(Format::decimal) ?: "–"}", color = Theme.colors.muted, style = Theme.text(13f))
				}
			}
			Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Gauge("Memory", now?.memUsedMb?.let { used -> now.memTotal?.let { total -> Format.gb(used, total) } } ?: "–", now?.memFill ?: 0f, Modifier.weight(1f))
				Gauge("SSD", now?.diskFill?.let(Format::percent) ?: "–", now?.diskFill ?: 0f, Modifier.weight(1f))
			}
			Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Gauge("Temperature", now?.temp?.let { "${it.toInt()} °C" } ?: "–", ((now?.temp ?: 0.0) / 100).toFloat(), Modifier.weight(1f), Theme.colors.amber)
				Gauge("Load", now?.load1?.let(Format::decimal) ?: "–", ((now?.load1 ?: 0.0) / 4).toFloat(), Modifier.weight(1f))
			}
			Spark(history, Modifier.padding(top = 14.dp).fillMaxWidth().height(64.dp))
		}

		if (services.isNotEmpty()) {
			Label("Services")
			Card(tight = true) {
				services.forEachIndexed { index, service -> ServiceRow(service, index) }
			}
		}

		val storeApps by app.appStore.apps.collectAsState()
		val storeSize by app.appStore.size.collectAsState()
		if (storeApps.isNotEmpty()) {
			Label("App store")
			Card(tight = true) {
				ListRow("package_variant_closed", "${storeApps.size} apps", subtitle = { Sub("%.1f GB".format(storeSize / 1e9) + " · the last 3 builds each") })
				storeApps.maxByOrNull { it.at }?.let { newest ->
					ListRow("upload", "Newest", subtitle = { Sub("${newest.name} · build ${newest.version.ifEmpty { newest.code.toString() }} · ${Format.time(newest.at / 1000.0, h24)}") })
				}
			}
		}

		Card(tight = true) {
			ListRow("history", "Security", subtitle = {
				val entry = last
				if (entry != null) Sub(listOf("Last sign-in", entry.who, Format.time(entry.at, h24)).filter { it.isNotEmpty() }.joinToString(" · "))
			}, onClick = onSecurity) { Chevron() }
		}
	}
}

/** `.pi .gauge` */
@Composable
private fun Gauge(label: String, value: String, fill: Float, modifier: Modifier, color: androidx.compose.ui.graphics.Color = Theme.colors.primary) {
	Column(modifier) {
		Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
			Text(label, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
			Text(value, color = Theme.colors.fg, style = Theme.text(12f, 600), maxLines = 1)
		}
		Bar(fill, Modifier.fillMaxWidth(), color)
	}
}

/** `.spark`: memory in use over the last day */
@Composable
private fun Spark(history: List<Sample>, modifier: Modifier) {
	val values = history.sortedBy { it.at }.mapNotNull { it.memFill }
	val line = Theme.colors.primary
	val fill = Theme.colors.primarySoft
	Canvas(modifier) {
		if (values.size < 2) return@Canvas
		val low = (values.min() - 0.05f).coerceAtLeast(0f)
		val high = (values.max() + 0.05f).coerceAtMost(1f)
		val span = (high - low).coerceAtLeast(0.01f)
		val points = values.mapIndexed { index, value ->
			Offset(size.width * index / (values.size - 1), size.height * (1f - (value - low) / span))
		}
		val path = Path().apply {
			moveTo(points[0].x, points[0].y)
			points.drop(1).forEach { lineTo(it.x, it.y) }
		}
		val area = Path().apply {
			addPath(path)
			lineTo(size.width, size.height)
			lineTo(0f, size.height)
			close()
		}
		drawPath(area, fill)
		drawPath(path, line, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
	}
}

@Composable
private fun ServiceRow(service: Service, index: Int) {
	val colors = Theme.colors
	val (icon, tint) = when (service.name) {
		"nas" -> "nas" to colors.cyan
		"baikal" -> "calendar_month" to colors.amber
		"homeassistant" -> "home_automation" to colors.green
		"wg-easy" -> "vpn" to colors.blue
		"pihole" -> "shield_outline" to colors.red
		else -> {
			val name = when (service.icon) {
				"folder" -> "folder_outline"
				"home" -> "home_outline"
				"calendar" -> "calendar_month"
				"globe" -> "web"
				"" -> "server"
				else -> service.icon
			}
			name to listOf(colors.pink, colors.blue, colors.cyan, colors.amber, colors.green)[index % 5]
		}
	}
	val fill = service.fill
	val full = fill != null && fill >= 0.7f
	ListRow(icon, service.title, iconColor = tint, subtitle = {
		if (fill != null) Bar(fill, Modifier.width(70.dp), if (full) colors.amber else colors.primary)
		service.mem?.let { Sub(Format.mb(it)) }
	}) {
		when (service.state) {
			"up" -> if (full) StatePill("full", colors.amber) else StatePill("running", colors.green)
			"degraded" -> StatePill("degraded", colors.amber)
			"down" -> StatePill("down", colors.red)
			"stopped" -> StatePill("stopped", colors.faint)
			else -> StatePill("unknown", colors.faint)
		}
	}
}

/** The security log. */
@Composable
fun LogScreen(app: App, onBack: () -> Unit) {
	val store = app.store
	val log by store.log.collectAsState()
	val h24 = DateFormat.is24HourFormat(LocalContext.current)
	androidx.compose.runtime.LaunchedEffect(Unit) { store.refreshLog() }
	Body(onRefresh = { store.refreshLog() }) {
		BackHead("Security", onBack)
		if (log.isNotEmpty()) Card(tight = true) {
			for (entry in log) {
				val icon = when (entry.kind) {
					"login" -> "login"
					"logout" -> "logout"
					"login_failed", "locked", "service_down", "pressure" -> "alert_circle_outline"
					"device_added", "device_revoked", "device_changed", "token_rotated", "device_token" -> "devices"
					else -> "history"
				}
				val tint = if (entry.kind in setOf("login_failed", "locked", "service_down", "pressure")) Theme.colors.amber else Theme.colors.fg
				val now = System.currentTimeMillis() / 1000.0
				val stamp = if (now - entry.at < 86400) Format.time(entry.at, h24) else Format.date(entry.at)
				ListRow(icon, Format.logKind(entry.kind), iconColor = tint, subtitle = {
					Sub(listOf(entry.who, entry.ip, stamp).filter { it.isNotEmpty() }.joinToString(" · "))
				})
			}
		}
	}
}

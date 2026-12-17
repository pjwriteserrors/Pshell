package dev.pshell.smarthome.ui

import dev.pshell.lib.ui.tr
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Chip
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.DevEntities
import dev.pshell.smarthome.data.VacNote
import dev.pshell.smarthome.data.vacuumDismiss
import dev.pshell.smarthome.data.Repo
import dev.pshell.smarthome.data.VacAction
import dev.pshell.smarthome.data.VacBox
import dev.pshell.smarthome.data.VacMap
import dev.pshell.smarthome.data.VacRoom
import dev.pshell.smarthome.data.VacRow
import dev.pshell.smarthome.data.VacTool
import dev.pshell.smarthome.data.Vacuum
import dev.pshell.smarthome.data.VacuumInfo
import dev.pshell.smarthome.data.jsonOf
import dev.pshell.smarthome.data.vacuum
import dev.pshell.smarthome.data.vacuumCall
import dev.pshell.smarthome.data.vacuumMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.min
import kotlin.math.roundToInt

// docs/mockups/smarthome-app.html "Vacuum" and "Vacuum · settings (all, compact)".

/** The robot as both pages see it: loaded, kept fresh by event `hass`, its map again when the map camera moves on. */
private class VacModel(val repo: Repo, val id: String, val scope: CoroutineScope) {
	var info by mutableStateOf<VacuumInfo?>(null)
	var map by mutableStateOf<VacMap?>(null)
	var failed by mutableStateOf<String?>(null)
	private var mapJob: Job? = null

	val e: DevEntities get() = info?.entities ?: DevEntities.Empty

	suspend fun load() {
		try {
			info = repo.vacuum(id)
			failed = null
		} catch (error: ApiError) {
			failed = if (error.status == 0) tr("Offline") else error.message?.ifEmpty { null } ?: tr("Failed")
		} catch (error: LinkError) {
			failed = tr("Offline")
		}
		if (info != null) repo.vacuumMap(id)?.let { map = it }
	}

	fun onEvent(event: JsonObject) {
		when (event["type"].str) {
			"hass" -> {
				val now = info ?: return
				val before = now.entities.st("camera.map_data")
				val next = now.entities.merge(event["states"]) ?: return
				info = now.copy(entities = next)
				// while it cleans the map moves every few seconds: at most every 2.5 s here
				if (next.st("camera.map_data") != before && mapJob?.isActive != true) mapJob = scope.launch {
					delay(2_500)
					repo.vacuumMap(id)?.let { map = it }
				}
			}
			"vacuum_notes" -> if (event["node"].str == id) info?.let { info = it.copy(notes = VacNote.list(event["notes"])) }
			"hello" -> scope.launch { load() }
		}
	}

	/** while the robot drives the map comes every few seconds even when Home Assistant's camera state lags */
	suspend fun follow() {
		while (true) {
			delay(3_000)
			if (info != null && Vacuum.busy(Vacuum.phase(e)) && mapJob?.isActive != true) repo.vacuumMap(id)?.let { map = it }
		}
	}

	/** gone at once, back when core refuses */
	fun dismiss(note: VacNote) {
		val before = info ?: return
		info = before.copy(notes = before.notes - note)
		scope.launch { if (!repo.vacuumDismiss(id, note.id)) info?.let { info = it.copy(notes = before.notes) } }
	}

	/** a service; [optimistic] shows the entity's new state at once and takes it back on failure */
	fun call(service: String, key: String?, data: JsonObject = JsonObject(emptyMap()), optimistic: Pair<String, String>? = null) {
		val before = info
		if (optimistic != null && before != null) info = before.copy(entities = before.entities.with(optimistic.first, optimistic.second))
		scope.launch {
			val ok = repo.vacuumCall(id, service, key?.let { e[it]?.id }, data)
			if (!ok && optimistic != null) info?.let { now -> before?.entities?.get(optimistic.first)?.s?.let { info = now.copy(entities = now.entities.with(optimistic.first, it)) } }
		}
	}

	fun select(key: String, option: String) = call(Vacuum.selectService(key), key, jsonOf("option" to option), key to option)
	fun toggle(key: String, on: Boolean) = call(Vacuum.switchService(key, on), key, JsonObject(emptyMap()), key to if (on) "on" else "off")
	fun number(key: String, value: Double) = call("number.set_value", key, jsonOf("value" to value), key to formatNumber(value))
	fun press(key: String) = call("button.press", key)
	fun robot(service: String, data: JsonObject = JsonObject(emptyMap())) = call(service, null, data)
	fun time(key: String, hhmm: String) = call(
		if (key.startsWith("input_datetime.")) "input_datetime.set_datetime" else "time.set_value", key, jsonOf("time" to "$hhmm:00"), key to "$hhmm:00",
	)
}

@Composable
private fun rememberVacModel(app: App, id: String): VacModel {
	val scope = rememberCoroutineScope()
	val model = remember(id) { VacModel(app.repo, id, scope) }
	LaunchedEffect(id) { model.load() }
	LaunchedEffect(id) { app.repo.events.collect { model.onEvent(it) } }
	LaunchedEffect(id) { model.follow() }
	return model
}

private enum class VacSheet { Suction, Water }

@Composable
fun VacuumScreen(app: App, nav: Nav, id: String) {
	val m = rememberVacModel(app, id)
	var tool by remember { mutableStateOf(VacTool.Rooms) }
	var rooms by remember { mutableStateOf(emptyList<Int>()) }
	var zone by remember { mutableStateOf<VacBox?>(null) }
	var pin by remember { mutableStateOf<Pair<Float, Float>?>(null) }
	var repeats by remember { mutableStateOf(1) }
	var sheet by remember { mutableStateOf<VacSheet?>(null) }
	val info = m.info
	val e = m.e
	val phase = Vacuum.phase(e)

	Body(onRefresh = { m.load() }) {
		PageHead(info?.name ?: tr("Vacuum"), nav::pop) {
			if (info != null) {
				val battery = e.num("sensor.battery_level")
				val charging = e.on("binary_sensor.charging_state") || phase == "docked"
				Chip("${battery?.roundToInt()?.let { "$it % · " } ?: ""}${Vacuum.phaseWord(phase)}", Vacuum.batteryIcon(battery, charging && (battery ?: 0.0) < 100))
			}
		}
		if (info == null) {
			Quiet(m.failed ?: "")
			return@Body
		}
		val map = m.map
		// the rooms that are gone from a new map fall out of the pick
		val picked = rooms.filter { r -> map?.rooms?.any { it.id == r } != false }
		MapView(
			map, e, phase, tool, picked, zone, pin,
			onTool = { next ->
				tool = if (tool == next) VacTool.Rooms else next
				zone = null
				pin = null
			},
			onLocate = { m.robot("vacuum.locate") },
			onTap = { x, y ->
				when (tool) {
					VacTool.Rooms -> map?.roomAt(x, y)?.let { rooms = Vacuum.toggle(picked, it.id) }
					VacTool.Point -> pin = x to y
					VacTool.Zone -> {}
				}
			},
			onZone = { zone = it },
		)
		if (e.has("select.cleaning_mode")) {
			val options = e["select.cleaning_mode"]!!.options
			Segmented(options.map(Vacuum::word), options.indexOf(e.st("select.cleaning_mode")), Modifier.padding(bottom = 10.dp)) {
				m.select("select.cleaning_mode", options[it])
			}
		}
		Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (e.has("select.suction_level")) PickCell(Vacuum.word(e.st("select.suction_level")), tr("Suction"), e.live("select.suction_level"), Modifier.weight(1f)) {
				sheet = VacSheet.Suction
			}
			if (e.has("select.mop_pad_humidity") || e.has("number.wetness_level")) PickCell(
				if (e.has("select.mop_pad_humidity")) Vacuum.word(e.st("select.mop_pad_humidity")) else e.st("number.wetness_level").orEmpty(),
				tr("Water"), e.live("select.mop_pad_humidity") || e.live("number.wetness_level"), Modifier.weight(1f),
			) { sheet = VacSheet.Water }
			PickCell("$repeats×", tr("Passes"), true, Modifier.weight(1f)) { repeats = repeats % 3 + 1 }
		}
		val (action, icon, label) = Vacuum.mainAction(phase, tool, picked.size, zone != null, pin != null)
		Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(label, {
				when (action) {
					VacAction.Start -> when {
						tool == VacTool.Zone && zone != null && map != null -> m.robot("dreame_vacuum.vacuum_clean_zone", Vacuum.zoneData(map, zone!!, repeats))
						tool == VacTool.Point && pin != null && map != null -> m.robot("dreame_vacuum.vacuum_goto", Vacuum.gotoData(map, pin!!.first, pin!!.second))
						tool == VacTool.Rooms && picked.isNotEmpty() -> m.robot("dreame_vacuum.vacuum_clean_segment", Vacuum.segmentData(picked, repeats))
						else -> m.robot("vacuum.start")
					}
					VacAction.Pause -> m.robot("vacuum.pause")
					VacAction.Resume -> m.robot("vacuum.start")
					VacAction.Stop -> m.robot("vacuum.stop")
					VacAction.WashStop -> m.press("button.self_clean")
					VacAction.DryStop -> m.press("button.manual_drying")
					VacAction.Clear -> if (e.live("button.clear_warning")) m.press("button.clear_warning") else m.robot("vacuum.stop")
				}
			}, Modifier.weight(1f), icon = icon, height = 48.dp, enabled = phase != "offline")
			Btn("", { m.robot("vacuum.pause") }, Modifier.weight(1f), primary = false, icon = "pause", height = 48.dp,
				enabled = phase == "cleaning" || phase == "mapping" || phase == "returning")
			Btn("", { m.robot("vacuum.return_to_base") }, Modifier.weight(1f), primary = false, icon = "home_outline", height = 48.dp,
				enabled = phase != "offline" && phase != "docked" && phase != "returning")
		}
		if (Vacuum.busy(phase)) e.num("sensor.cleaning_progress")?.let { Bar((it / 100).toFloat(), Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 12.dp)) }
		for (note in m.info?.notes.orEmpty()) NoteRow(note) { m.dismiss(note) }
		val station = Vacuum.STATION.filter { e.live(it.first) }
		if (station.isNotEmpty()) Grid(station, 3, 6.dp) { (key, name), modifier ->
			val (value, fill) = Vacuum.level(e, key)
			Column(modifier.clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface).padding(horizontal = 10.dp, vertical = 8.dp)) {
				Text(value, color = Theme.colors.fg, style = Theme.text(13f, 700), maxLines = 1)
				Text(tr(name), color = Theme.colors.muted, style = Theme.text(10.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3)) {
					val good = Vacuum.good(e.st(key))
					Box(Modifier.fillMaxHeight().fillMaxWidth(fill ?: 1f).background(if (good) Theme.colors.primary else Theme.colors.amber))
				}
			}
		}
		Spacer(Modifier.height(10.dp))
		Mini {
			when (phase) {
				"washing", "drying", "emptying" -> MiniRow(
					Vacuum.phaseWord(phase).replaceFirstChar { it.uppercaseChar() },
					if (phase == "drying" && e.live("sensor.drying_left")) tr("%s left", Vacuum.minutes(e.num("sensor.drying_left"))) else e.num("sensor.drying_progress")?.let { "${it.roundToInt()} %" },
					first = true,
				)
				"error" -> MiniRow(tr("Error"), e.at("sensor.error")["description"].str.ifEmpty { Vacuum.word(e.st("sensor.error")) }, first = true)
			}
			val first = phase !in setOf("washing", "drying", "emptying", "error")
			if (Vacuum.busy(phase)) MiniRow(
				listOfNotNull(e.st("sensor.current_room")?.takeIf { e.live("sensor.current_room") }, tr("Now")).first(),
				listOfNotNull(e.num("sensor.cleaned_area")?.let { "${it.roundToInt()} m²" }, e.num("sensor.cleaning_time")?.let { "${it.roundToInt()} min" }).joinToString(" · "),
				first = first,
			) else MiniRow(tr("Last run"), Vacuum.history(e).lastOrNull()?.let { Vacuum.runLine(it) } ?: tr("None"), first = first)
			MiniRow(tr("Settings · care · schedule"), onClick = { nav.push(Page.VacuumSettings(id)) }) { Glyph("chevron_right", 18f, Theme.colors.faint) }
		}
	}

	when (sheet) {
		VacSheet.Suction -> e["select.suction_level"]?.let { entity ->
			OptionSheet(tr("Suction"), entity.options, entity.s, { sheet = null }) { m.select("select.suction_level", it); sheet = null }
		}
		VacSheet.Water -> {
			var wet by remember { mutableStateOf(false) }
			val humidity = e["select.mop_pad_humidity"]
			val wetness = e["number.wetness_level"]
			dev.pshell.lib.ui.KitSheet({ sheet = null }, tr("Water")) {
				if (humidity != null) Segmented(humidity.options.map(Vacuum::word), humidity.options.indexOf(humidity.s), Modifier.padding(bottom = 10.dp)) {
					m.select("select.mop_pad_humidity", humidity.options[it])
				}
				if (wetness != null) Mini { MiniRow(tr("Wetness"), wetness.s.orEmpty(), first = true, onClick = { wet = true }) }
			}
			if (wet && wetness != null) NumberSheet(tr("Wetness"), wetness, { wet = false }) { m.number("number.wetness_level", it); wet = false }
		}
		null -> {}
	}
}

/** docs/mockups/redesign/vacuum-care.html A: a note of Home Assistant, ✓ dismisses it there */
@Composable
private fun NoteRow(note: VacNote, onDone: () -> Unit) {
	val c = Theme.colors
	Row(
		Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.amber.copy(alpha = 0.14f).compositeOver(c.surface))
			.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
		verticalAlignment = Alignment.CenterVertically,
	) {
		Glyph(note.icon, 22f, c.amber)
		Column(Modifier.weight(1f).padding(start = 12.dp, top = 4.dp, bottom = 4.dp)) {
			Text(note.title, color = c.fg, style = Theme.text(14f, 650))
			val sub = listOf(note.text.lineSequence().firstOrNull().orEmpty(), noteTime(note.at)).filter { it.isNotEmpty() }.joinToString(" · ")
			if (sub.isNotEmpty()) Text(sub, color = c.muted, style = Theme.text(12f), maxLines = 2, overflow = TextOverflow.Ellipsis)
		}
		Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onDone), contentAlignment = Alignment.Center) { Glyph("check", 19f, c.muted) }
	}
}

/** ISO time → "10:00", "yesterday 10:00", "12 Dec" */
private fun noteTime(at: String): String {
	val time = runCatching { java.time.OffsetDateTime.parse(at).atZoneSameInstant(java.time.ZoneId.systemDefault()) }.getOrNull() ?: return ""
	val days = java.time.temporal.ChronoUnit.DAYS.between(time.toLocalDate(), java.time.LocalDate.now())
	val hhmm = "%02d:%02d".format(time.hour, time.minute)
	return when (days) {
		0L -> hhmm
		1L -> tr("yesterday %s", hhmm)
		else -> "${time.dayOfMonth} ${time.month.getDisplayName(java.time.format.TextStyle.SHORT, dev.pshell.lib.ui.Lang.locale)}"
	}
}

@Composable
private fun PickCell(value: String, caption: String, live: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Column(modifier.clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).clickable(enabled = live, onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp)) {
		Text(value.ifEmpty { "–" }, color = if (live) Theme.colors.fg else Theme.colors.faint, style = Theme.text(15f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(caption, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
	}
}

/** a few options in a row, many in a list */
@Composable
private fun OptionSheet(title: String, options: List<String>, selected: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
	if (options.size > 4) ChoiceList(title, options, selected, onDismiss, Vacuum::word, onPick)
	else dev.pshell.lib.ui.KitSheet(onDismiss, title) {
		Segmented(options.map(Vacuum::word), options.indexOf(selected), Modifier.padding(bottom = 8.dp)) { onPick(options[it]) }
	}
}

// ── the map ────────────────────────────────────────────────────────────────
private data class Fit(val scale: Float, val ox: Float, val oy: Float) {
	fun toMap(p: Offset) = (p.x - ox) / scale to (p.y - oy) / scale
	fun toScreen(x: Float, y: Float) = Offset(x * scale + ox, y * scale + oy)
}

private fun fit(box: VacBox, width: Float, height: Float): Fit {
	val scale = min(width / box.w, height / box.h).coerceAtLeast(0.01f)
	return Fit(scale, (width - box.w * scale) / 2 - box.x * scale, (height - box.h * scale) / 2 - box.y * scale)
}

private fun runsPath(runs: List<dev.pshell.smarthome.data.VacRun>) = Path().apply {
	for (r in runs) addRect(Rect(r.x.toFloat(), r.y.toFloat(), (r.x + r.length).toFloat(), r.y + 1f))
}

@Composable
private fun MapView(
	map: VacMap?, e: DevEntities, phase: String, tool: VacTool, rooms: List<Int>, zone: VacBox?, pin: Pair<Float, Float>?,
	onTool: (VacTool) -> Unit, onLocate: () -> Unit, onTap: (Float, Float) -> Unit, onZone: (VacBox?) -> Unit,
) {
	val tones = listOf(Theme.colors.blue, Theme.colors.pink, Theme.colors.green, Theme.colors.amber, Theme.colors.cyan, Theme.colors.primary)
	val measurer = rememberTextMeasurer()
	val paths = remember(map) { map?.rooms?.associate { it.id to runsPath(it.runs) }.orEmpty() }
	val walls = remember(map) { map?.let { runsPath(it.walls) } }
	val tap by rememberUpdatedState(onTap)
	val zoned by rememberUpdatedState(onZone)
	Box(Modifier.padding(bottom = 12.dp).fillMaxWidth().height(190.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF111111))) {
		if (map == null) Glyph("map_outline", 30f, Color.White.copy(alpha = 0.3f), Modifier.align(Alignment.Center))
		else Canvas(
			Modifier.fillMaxSize()
				.pointerInput(map, tool) {
					detectTapGestures { p ->
						val (x, y) = fit(map.box(), size.width.toFloat(), size.height.toFloat()).toMap(p)
						tap(x, y)
					}
				}
				.pointerInput(map, tool) {
					if (tool != VacTool.Zone) return@pointerInput
					var start = 0f to 0f
					var box: VacBox? = null
					detectDragGestures(
						onDragStart = { p -> start = fit(map.box(), size.width.toFloat(), size.height.toFloat()).toMap(p) },
						onDragEnd = { zoned(box?.takeIf { it.w >= 4 && it.h >= 4 }) },
					) { change, _ ->
						val (x, y) = fit(map.box(), size.width.toFloat(), size.height.toFloat()).toMap(change.position)
						box = VacBox.between(start.first, start.second, x, y)
						zoned(box)
					}
				},
		) {
			val f = fit(map.box(), size.width, size.height)
			withTransform({
				translate(f.ox, f.oy)
				scale(f.scale, f.scale, Offset.Zero)
			}) {
				map.rooms.forEachIndexed { index, room ->
					val tone = tones[(room.colour ?: index) % tones.size]
					paths[room.id]?.let { drawPath(it, tone.copy(alpha = if (room.id in rooms) 0.95f else if (rooms.isEmpty()) 0.6f else 0.35f)) }
				}
				walls?.let { drawPath(it, Color(0xFF9A9A9A)) }
				val line = 1.2.dp.toPx() / f.scale
				for (stroke in map.path) {
					if (stroke.size < 4) continue
					val p = Path().apply {
						moveTo(stroke[0], stroke[1])
						var i = 2
						while (i + 1 < stroke.size) {
							lineTo(stroke[i], stroke[i + 1])
							i += 2
						}
					}
					drawPath(p, Color.White.copy(alpha = 0.35f), style = Stroke(line))
				}
				zone?.let {
					drawRect(Color.White.copy(alpha = 0.18f), Offset(it.x, it.y), Size(it.w, it.h))
					drawRect(Color.White, Offset(it.x, it.y), Size(it.w, it.h), style = Stroke(line * 1.4f))
				}
			}
			for (o in map.obstacles) if (!o.ignored) drawCircle(Color(0xFFFFC671), 3.dp.toPx(), f.toScreen(o.x, o.y))
			map.charger?.let {
				val c = f.toScreen(it.x, it.y)
				val s = 10.dp.toPx()
				drawRoundRect(Color(0xFF84D487), Offset(c.x - s / 2, c.y - s / 2), Size(s, s), CornerRadius(3.dp.toPx()))
			}
			val docked = phase in setOf("docked", "washing", "drying", "emptying")
			((if (docked) map.charger else null) ?: map.robot ?: map.charger)?.let {
				val c = f.toScreen(it.x, it.y)
				drawCircle(Color.White.copy(alpha = 0.25f), 11.dp.toPx(), c)
				drawCircle(Color.White, 7.dp.toPx(), c)
			}
			pin?.let { (x, y) ->
				val c = f.toScreen(x, y)
				drawCircle(Color.White.copy(alpha = 0.3f), 10.dp.toPx(), c)
				drawCircle(Color(0xFFFF7A7A), 5.dp.toPx(), c)
			}
			val style = TextStyle(color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
			for (room in map.rooms) {
				if (room.name.isEmpty()) continue
				val n = rooms.indexOf(room.id)
				val text = if (n >= 0) "${n + 1}  ${room.name}" else room.name
				val laid = measurer.measure(text, style)
				val (lx, ly) = room.labelAt
				val c = f.toScreen(lx, ly)
				val at = Offset(c.x - laid.size.width / 2f, c.y - laid.size.height / 2f)
				if (n >= 0) drawRoundRect(
					Color.Black.copy(alpha = 0.45f), at - Offset(4.dp.toPx(), 2.dp.toPx()),
					Size(laid.size.width + 8.dp.toPx(), laid.size.height + 4.dp.toPx()), CornerRadius(6.dp.toPx()),
				)
				drawText(laid, topLeft = at)
			}
		}
		Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			MapTool("vector_square", tool == VacTool.Zone) { onTool(VacTool.Zone) }
			MapTool("map_marker_outline", tool == VacTool.Point) { onTool(VacTool.Point) }
			MapTool("crosshairs_gps", false, onLocate)
		}
	}
}

/** `.maptools span` */
@Composable
private fun MapTool(icon: String, on: Boolean, onClick: () -> Unit) {
	Box(
		Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Theme.colors.primary else Color.Black.copy(alpha = 0.5f)).clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, 17f, if (on) Theme.colors.onPrimary else Color.White) }
}

// ── settings ───────────────────────────────────────────────────────────────
private sealed interface VacEdit {
	data class Choose(val key: String, val label: String) : VacEdit
	data class Number(val key: String, val label: String) : VacEdit
	data class Time(val key: String, val label: String) : VacEdit
	data class Room(val room: VacRoom) : VacEdit
	data object Drive : VacEdit
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VacuumSettingsScreen(app: App, nav: Nav, id: String) {
	val m = rememberVacModel(app, id)
	var edit by remember { mutableStateOf<VacEdit?>(null) }
	val e = m.e
	Body(onRefresh = { m.load() }) {
		dev.pshell.lib.ui.BackHeader(tr("%s · settings", m.info?.name ?: tr("Vacuum")), nav::pop)
		if (m.info == null) {
			Quiet(m.failed ?: "")
			return@Body
		}
		for (group in Vacuum.GROUPS) {
			val rows = group.rows.filter { Vacuum.shows(it, e, m.map) }
			if (rows.isEmpty()) continue
			Grp(tr(group.title))
			Mini {
				var first = true
				for (row in rows) {
					SettingRow(row, m, first, 0) { edit = it }
					first = false
				}
			}
		}
	}

	when (val now = edit) {
		is VacEdit.Choose -> e[now.key]?.let { entity ->
			OptionSheet(tr(now.label), entity.options, entity.s, { edit = null }) { m.select(now.key, it); edit = null }
		}
		is VacEdit.Number -> e[now.key]?.let { entity -> NumberSheet(tr(now.label), entity, { edit = null }) { m.number(now.key, it); edit = null } }
		is VacEdit.Time -> TimeAsk(tr(now.label), Vacuum.hhmm(e.st(now.key)), { edit = null }) { m.time(now.key, it); edit = null }
		is VacEdit.Room -> RoomSheet(now.room, m) { edit = null }
		VacEdit.Drive -> DriveSheet(m) { edit = null }
		null -> {}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingRow(row: VacRow, m: VacModel, first: Boolean, depth: Int, onEdit: (VacEdit) -> Unit) {
	val e = m.e
	if (!Vacuum.shows(row, e, m.map)) return
	val indent = Modifier.padding(start = (depth * 14).dp)
	Box(indent) {
		when (row) {
			is VacRow.Toggle -> MiniRow(tr(row.label), first = first, muted = !e.live(row.key)) {
				Switch(e.on(row.key), 0.75f) { if (e.live(row.key)) m.toggle(row.key, it) }
			}
			is VacRow.Choice -> MiniRow(tr(row.label), Vacuum.word(e.st(row.key)), first = first, muted = !e.live(row.key), onClick = { if (e.live(row.key)) onEdit(VacEdit.Choose(row.key, row.label)) })
			is VacRow.Number -> MiniRow(tr(row.label), e.st(row.key)?.let { it + row.unit }.orEmpty(), first = first, muted = !e.live(row.key), onClick = { if (e.live(row.key)) onEdit(VacEdit.Number(row.key, row.label)) })
			is VacRow.Times -> MiniRow(tr(row.label), "${Vacuum.hhmm(e.st(row.start))}–${Vacuum.hhmm(e.st(row.end))}", first = first) {
				Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Pill(Vacuum.hhmm(e.st(row.start)).ifEmpty { "–" }) { onEdit(VacEdit.Time(row.start, tr("From"))) }
					Pill(Vacuum.hhmm(e.st(row.end)).ifEmpty { "–" }) { onEdit(VacEdit.Time(row.end, tr("To"))) }
				}
			}
			is VacRow.Info -> MiniRow(tr(row.label), Vacuum.info(e, row.key), first = first)
			is VacRow.Buttons -> Column {
				if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
				FlowRow(Modifier.padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
					for ((key, label, icon) in row.buttons) {
						if (key == "locate") Pill(tr(label), icon = icon) { m.robot("vacuum.locate") }
						else if (e.has(key)) Pill(tr(label), icon = icon) { m.press(key); m.repo.say(tr(label)) }
					}
				}
			}
			VacRow.Parts -> Column {
				var firstPart = first
				for (part in Vacuum.PARTS) {
					if (!e.has("sensor.${part.key}_left")) continue
					PartRow(tr(part.name), e.num("sensor.${part.key}_left"), e.num("sensor.${part.key}_time_left"), e["sensor.${part.key}_time_left"]?.unit ?: "h", firstPart,
						resettable = e.has(part.reset)) { m.press(part.reset); m.repo.say(tr("%s reset", tr(part.name))) }
					firstPart = false
				}
			}
			VacRow.Rooms -> Column {
				var firstRoom = first
				for (room in m.map?.ordered.orEmpty()) {
					val keys = Vacuum.ROOM_SELECTS.map { "select.room_${room.id}_${it.first}" }.filter { e.has(it) }
					if (keys.isEmpty()) continue
					Box(Modifier.padding(start = 14.dp)) {
						MiniRow(room.name, keys.joinToString(" · ") { Vacuum.word(e.st(it)) }, first = firstRoom, onClick = { onEdit(VacEdit.Room(room)) })
					}
					firstRoom = false
				}
			}
			VacRow.Schedule -> Column {
				MiniRow(tr("Schedule"), first = first) { Switch(e.on("input_boolean.schedule_enabled"), 0.75f) { m.toggle("input_boolean.schedule_enabled", it) } }
				if (e.has("input_datetime.schedule_time")) MiniRow(tr("Daily"), Vacuum.hhmm(e.st("input_datetime.schedule_time")), onClick = { onEdit(VacEdit.Time("input_datetime.schedule_time", tr("Daily"))) })
				if (e.has("input_select.schedule_target")) MiniRow(tr("Rooms"), e.st("input_select.schedule_target").orEmpty(), onClick = { onEdit(VacEdit.Choose("input_select.schedule_target", tr("Rooms"))) })
			}
			VacRow.Drive -> MiniRow(tr("Drive"), first = first, onClick = { onEdit(VacEdit.Drive) }) { Glyph("chevron_right", 18f, Theme.colors.faint) }
		}
	}
	if (row is VacRow.Toggle && e.on(row.key)) for (kid in row.kids) SettingRow(kid, m, false, depth + 1, onEdit)
}

/** a part that wears: how much is left; held 0.9 s it is reset */
@Composable
private fun PartRow(name: String, left: Double?, hours: Double?, unit: String, first: Boolean, resettable: Boolean, onReset: () -> Unit) {
	val scope = rememberCoroutineScope()
	val hold = remember { Animatable(0f) }
	val reset by rememberUpdatedState(onReset)
	Column(
		Modifier.pointerInput(resettable) {
			if (!resettable) return@pointerInput
			detectTapGestures(onPress = {
				val job = scope.launch {
					hold.animateTo(1f, tween(900, easing = LinearEasing))
					reset()
					hold.snapTo(0f)
				}
				tryAwaitRelease()
				if (job.isActive) {
					job.cancel()
					scope.launch { hold.animateTo(0f, tween(200)) }
				}
			})
		},
	) {
		if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
		Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Text(name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13f), maxLines = 1)
			if (hours != null) Text("${formatNumber(hours)} $unit", color = Theme.colors.faint, style = Theme.text(11.5f))
			Bar(if (hold.value > 0) hold.value else ((left ?: 0.0) / 100).toFloat(), Modifier.width(70.dp), if (hold.value > 0) Theme.colors.green else if ((left ?: 100.0) < 10) Theme.colors.amber else Theme.colors.primary)
			Text(left?.let { "${it.roundToInt()} %" } ?: "–", Modifier.width(38.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		}
	}
}

@Composable
private fun RoomSheet(room: VacRoom, m: VacModel, onDismiss: () -> Unit) {
	val e = m.e
	dev.pshell.lib.ui.KitSheet(onDismiss, room.name) {
		for ((name, label) in Vacuum.ROOM_SELECTS) {
			val key = "select.room_${room.id}_$name"
			val entity = e[key] ?: continue
			Sec(tr(label))
			Segmented(entity.options.map(Vacuum::word), entity.options.indexOf(entity.s)) { if (entity.live) m.select(key, entity.options[it]) }
		}
	}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeAsk(title: String, now: String, onDismiss: () -> Unit, onSet: (String) -> Unit) {
	val parts = now.split(":")
	val state = rememberTimePickerState(parts.getOrNull(0)?.toIntOrNull() ?: 22, parts.getOrNull(1)?.toIntOrNull() ?: 0, true)
	dev.pshell.lib.ui.ConfirmSheet(title, tr("Set"), onConfirm = { onSet("%02d:%02d".format(state.hour, state.minute)) }, onDismiss = onDismiss) {
		TimeInput(
			state, colors = TimePickerDefaults.colors(
				timeSelectorSelectedContainerColor = Theme.colors.primarySoft, timeSelectorUnselectedContainerColor = Theme.colors.surface2,
				timeSelectorSelectedContentColor = Theme.colors.primary, timeSelectorUnselectedContentColor = Theme.colors.fg,
			),
		)
	}
}

/** the remote control: a step every 300 ms while an arrow is held */
@Composable
private fun DriveSheet(m: VacModel, onDismiss: () -> Unit) {
	dev.pshell.lib.ui.KitSheet({
		m.robot("dreame_vacuum.vacuum_remote_control_move_step", Vacuum.driveData(0f, 0f))
		onDismiss()
	}) {
		SheetTitle(tr("Drive"))
		Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
			DriveKey("arrow_up", m, 0f, -1f)
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				DriveKey("arrow_left", m, -1f, 0f)
				Spacer(Modifier.size(64.dp))
				DriveKey("arrow_right", m, 1f, 0f)
			}
			DriveKey("arrow_down", m, 0f, 1f)
		}
	}
}

@Composable
private fun DriveKey(icon: String, m: VacModel, x: Float, y: Float) {
	val scope = rememberCoroutineScope()
	var held by remember { mutableStateOf(false) }
	Box(
		Modifier.size(64.dp).clip(CircleShape).background(if (held) Theme.colors.primarySoft else Theme.colors.surface2).pointerInput(Unit) {
			detectTapGestures(onPress = {
				held = true
				val job = scope.launch {
					while (isActive) {
						m.robot("dreame_vacuum.vacuum_remote_control_move_step", Vacuum.driveData(x, y))
						delay(300)
					}
				}
				tryAwaitRelease()
				job.cancel()
				held = false
				m.robot("dreame_vacuum.vacuum_remote_control_move_step", Vacuum.driveData(0f, 0f))
			})
		},
		contentAlignment = Alignment.Center,
	) { Glyph(icon, 26f, if (held) Theme.colors.primary else Theme.colors.fg) }
}

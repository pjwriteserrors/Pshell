package dev.pshell.remote.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.remote.data.Remote
import dev.pshell.remote.input.Frames
import dev.pshell.remote.input.Pad
import dev.pshell.remote.input.Typing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Screen 3: the touchpad, its two buttons, keys and the keyboard. */
@Composable
fun TouchpadScreen(app: App, shell: Shell, nav: Nav) {
	val remote = app.remote
	val context = LocalContext.current
	val metrics = context.resources.displayMetrics
	val pcState by remote.pc.collectAsState()
	val pcId = pcState?.id.orEmpty()
	val linked = pcState?.linked == true
	val pad = remember { Pad(remote, metrics.density, metrics.xdpi, metrics.ydpi) }
	var air by remember { mutableStateOf(false) }
	var launcher by remember { mutableStateOf(false) }
	var gestures by remember { mutableStateOf(false) }
	val keys = remember(pcId) { Keys(remote, pad) }
	val preview = remember { remote.prefs.getBoolean("preview-on", true) }
	var started by remember { mutableStateOf(true) }
	val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
	DisposableEffect(owner) {
		val watch = androidx.lifecycle.LifecycleEventObserver { _, event ->
			if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) started = false
			if (event == androidx.lifecycle.Lifecycle.Event.ON_START) started = true
		}
		owner.lifecycle.addObserver(watch)
		onDispose { owner.lifecycle.removeObserver(watch) }
	}

	// the PC's touchpad exists while this screen is open
	val pcName = pcState?.name.orEmpty()
	LaunchedEffect(pcId, linked) { if (pcId.isNotEmpty() && linked) pad.open(pcId, pcName) else pad.waiting(pcId, pcName) }
	DisposableEffect(pcId) {
		shell.keepScreenOn(true)
		onDispose {
			pad.airMouse(context, false)
			keys.release()
			pad.close()
			shell.keepScreenOn(false)
		}
	}
	LaunchedEffect(air, pad.mode) { pad.airMouse(context, air && pad.mode == Pad.Mode.Relative) }
	LaunchedEffect(pad) { while (true) withFrameNanos { pad.frame() } }

	Column(Modifier.fillMaxSize().imePadding().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp)) {
		dev.pshell.lib.ui.PageHeader(tr("Trackpad"), Modifier.padding(bottom = 8.dp), listOf(
			dev.pshell.lib.ui.HeaderAction("keyboard_outline") { nav.typing = !nav.typing },
			dev.pshell.lib.ui.HeaderAction("gesture_swipe") { gestures = true },
		))
		if (preview && linked && pcId.isNotEmpty() && pcState?.on("screenshot") == true) ScreenPreview(app, pcId, started)
		// one glass surface with a faint click strip at its bottom, like a laptop's pad
		Surface(pad, Modifier.weight(1f).fillMaxWidth())
		Row(Modifier.fillMaxWidth().padding(top = 3.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
			MouseButton(0, Modifier.weight(1f), pad, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 22.dp, bottomEnd = 6.dp))
			MouseButton(1, Modifier.weight(1f), pad, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 6.dp, bottomEnd = 22.dp))
		}
		KeyRow(keys)
		Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (pad.mode == Pad.Mode.Relative && pad.hasGyro(context)) KbButton(tr("Air mouse"), "rotate_3d_variant", air, Modifier.weight(1f)) { air = !air }
			KbButton(tr("Paste"), "content_paste", false, Modifier.weight(1f)) {
				val text = shell.clipboardText()
				if (!text.isNullOrEmpty()) remote.fire("keyboard", "text", JsonObject(mapOf("text" to JsonPrimitive(text))))
			}
			KbButton(tr("Launcher"), "magnify", false, Modifier.weight(1f)) { launcher = true }
		}
		if (nav.typing) KeyboardField(keys, Modifier.padding(top = 10.dp))
	}
	if (launcher) LauncherSheet(app) { launcher = false }
	if (gestures) GestureSheet { gestures = false }
}

/** `.pad`: the large surface, no strip: everything is a gesture. */
@Composable
private fun Surface(pad: Pad, modifier: Modifier) {
	val fingers = remember { mutableStateMapOf<Long, Offset>() }
	val primary = Theme.colors.primary
	val dots = Theme.colors.faint
	Box(
		modifier.clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp, bottomStart = 6.dp, bottomEnd = 6.dp))
			.background(Brush.linearGradient(listOf(Theme.colors.primary.copy(alpha = 0.10f).compositeOver(Theme.colors.surface), Theme.colors.surface), Offset.Zero, Offset(400f, 1400f)))
			.pointerInput(pad.mode) {
				val raw = pad.mode == Pad.Mode.Raw
				val slots = HashMap<Long, Int>()
				awaitPointerEventScope {
					while (true) {
						val event = awaitPointerEvent()
						pad.surfaceWidth = size.width
						pad.surfaceHeight = size.height
						if (event.changes.any { it.pressed && !it.previousPressed }) pad.touched()
						if (pad.mode == Pad.Mode.Relative) {
							for (change in event.changes) {
								val id = change.id.value
								val time = change.uptimeMillis
								when {
									change.pressed && !change.previousPressed -> pad.gestures.down(id, change.position.x, change.position.y, time)
									change.pressed && change.positionChanged() -> pad.gestures.move(id, change.position.x, change.position.y, time)
									!change.pressed && change.previousPressed -> pad.gestures.up(id, time)
								}
								if (change.pressed) fingers[id] = change.position else fingers.remove(id)
								change.consume()
							}
						} else if (raw) {
							val geometry = pad.geometry ?: continue
							val contacts = ArrayList<Frames.Contact>()
							for (change in event.changes) {
								val id = change.id.value
								val known = slots[id]
								if (change.pressed) {
									val slot = known ?: (0 until geometry.slots).firstOrNull { it !in slots.values } ?: continue
									slots[id] = slot
									fingers[id] = change.position
									val (x, y) = pad.raw(change.position.x, change.position.y, size.width, size.height)
									contacts += Frames.Contact(slot, true, x, y)
								} else if (known != null) {
									slots.remove(id)
									fingers.remove(id)
									contacts += Frames.Contact(known, false, 0, 0)
								}
								change.consume()
							}
							if (contacts.isNotEmpty()) pad.send(Frames.contacts(contacts))
						}
					}
				}
			},
	) {
		Canvas(Modifier.fillMaxSize()) {
			val step = 28.dp.toPx()
			var y = step
			while (y < size.height) {
				var x = step
				while (x < size.width) {
					drawCircle(dots, 1.dp.toPx(), Offset(x, y), alpha = 0.18f)
					x += step
				}
				y += step
			}
			for (finger in fingers.values) {
				drawCircle(Brush.radialGradient(listOf(primary.copy(alpha = 0.35f), primary.copy(alpha = 0f)), finger, 46.dp.toPx()), 46.dp.toPx(), finger)
				drawCircle(primary.copy(alpha = 0.8f), 5.dp.toPx(), finger)
			}
		}
		if (pad.mode != Pad.Mode.Waiting && pad.mode != Pad.Mode.Failed && pad.error.isNotEmpty()) Text(
			pad.error, Modifier.align(Alignment.TopCenter).padding(16.dp).clip(CircleShape).background(Theme.colors.surface3).padding(horizontal = 14.dp, vertical = 6.dp),
			color = Theme.colors.fg, style = Theme.text(12.5f), textAlign = TextAlign.Center,
		)
		if (pad.mode == Pad.Mode.Waiting || pad.mode == Pad.Mode.Failed) Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Glyph(if (pad.mode == Pad.Mode.Failed) "lan_disconnect" else "gesture_tap", 40f, Theme.colors.faint)
			if (pad.error.isNotEmpty()) Text(pad.error, Modifier.padding(top = 12.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center)
		}
	}
}

/** `.btns span`: a mouse button, held as long as the finger is on it */
@Composable
private fun MouseButton(index: Int, modifier: Modifier, pad: Pad, shape: androidx.compose.ui.graphics.Shape) {
	var held by remember { mutableStateOf(false) }
	val feedback = LocalHapticFeedback.current
	Box(
		modifier.height(48.dp).clip(shape).background(if (held) Theme.colors.primary.copy(alpha = 0.3f) else Theme.colors.surface2)
			.pointerInput(index) {
				awaitEachGesture {
					awaitFirstDown().consume()
					held = true
					feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
					pad.button(index, true)
					waitForUpOrCancellation()
					held = false
					pad.button(index, false)
				}
			},
	)
}

/**
 * Keys and typing: a modifier tapped is held down on the PC until the next
 * key (or a second tap), so it also works with the mouse.
 */
class Keys(private val remote: Remote, private val pad: Pad) {
	val held = mutableStateMapOf<String, Boolean>()
	private val index = mapOf("Super" to 0, "Ctrl" to 1, "Alt" to 2, "Shift" to 3)

	fun toggle(name: String) {
		val down = held[name] != true
		index[name]?.let { pad.modifier(it, down) }
		if (down) held[name] = true else held.remove(name)
	}

	fun release() {
		for (name in held.keys.toList()) index[name]?.let { pad.modifier(it, false) }
		held.clear()
	}

	fun key(name: String) {
		remote.fire("keyboard", "key", JsonObject(mapOf("key" to JsonPrimitive(name), "mods" to JsonArray(emptyList<JsonElement>()))))
		if (held.isNotEmpty()) remote.scope.launch {
			delay(120)
			kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { release() }
		}
	}

	fun text(value: String) {
		if (held.isNotEmpty() && value.length == 1) key(value)
		else remote.fire("keyboard", "text", JsonObject(mapOf("text" to JsonPrimitive(value))))
	}
}

/** `.keys` */
@Composable
private fun KeyRow(keys: Keys) {
	val all = listOf(
		Triple("Esc", null, "Escape"), Triple("Tab", null, "Tab"), Triple("Ctrl", null, null), Triple("Alt", null, null), Triple("Super", null, null),
		Triple("", "arrow_left", "Left"), Triple("", "arrow_up", "Up"), Triple("", "arrow_down", "Down"), Triple("", "arrow_right", "Right"),
	)
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for ((label, icon, key) in all) {
			val on = key == null && keys.held[label] == true
			Box(
				Modifier.weight(if (icon != null) 0.8f else 1f).height(38.dp).clip(RoundedCornerShape(12.dp))
					.background(if (on) Theme.colors.primary else Theme.colors.surface2)
					.clickable { if (key == null) keys.toggle(label) else keys.key(key) },
				contentAlignment = Alignment.Center,
			) {
				if (icon != null) Glyph(icon, 18f)
				else Text(label, color = if (on) Theme.colors.onPrimary else Theme.colors.fg, style = Theme.text(13f, 600), maxLines = 1)
			}
		}
	}
}

/** `.kbbar .btn` */
@Composable
private fun KbButton(text: String, icon: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
	Row(
		modifier.height(44.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface3).clickable(onClick = onClick),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
	) {
		Glyph(icon, 18f, if (on) Theme.colors.primary else Theme.colors.fg)
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 1)
	}
}

/**
 * Typing with the phone's keyboard: every change of the field goes to the
 * PC as it happens (what autocorrect takes back is taken back there too),
 * see [Typing].
 */
@Composable
private fun KeyboardField(keys: Keys, modifier: Modifier) {
	val typing = remember { Typing() }
	fun shown(): TextFieldValue = typing.next.let { TextFieldValue(it.text, TextRange(it.selectionStart, it.selectionEnd)) }
	var field by remember { mutableStateOf(shown()) }
	val focus = remember { FocusRequester() }
	val keyboard = LocalSoftwareKeyboardController.current
	fun typed(next: TextFieldValue) {
		val out = typing.change(next.text, next.selection.min, next.selection.max)
		repeat(out.backspaces) { keys.key("BackSpace") }
		if (out.text.isNotEmpty()) keys.text(out.text)
		val want = typing.next
		// the keyboard's own value (with its composing word) when nothing had to be put back
		field = if (want.text == next.text && want.selectionStart == next.selection.min && want.selectionEnd == next.selection.max) next else shown()
	}
	LaunchedEffect(Unit) {
		focus.requestFocus()
		keyboard?.show()
	}
	Row(modifier.fillMaxWidth().height(52.dp).clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
		Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
			BasicTextField(
				field, ::typed, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
				textStyle = Theme.text(15f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
				keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Send),
				keyboardActions = KeyboardActions(onAny = {
					keys.key("Return")
					typing.reset()
					field = shown()
				}),
			)
		}
	}
}

/** The PC's programs to start (topic `apps`). */
@Composable
private fun LauncherSheet(app: App, onDismiss: () -> Unit) {
	val remote = app.remote
	var all by remember { mutableStateOf<List<JsonElement>>(emptyList()) }
	var query by remember { mutableStateOf("") }
	LaunchedEffect(Unit) {
		all = runCatching { remote.call("apps", "list")["apps"].list }.getOrElse {
			remote.say(remote.describe(it))
			emptyList()
		}
	}
	dev.pshell.lib.ui.KitSheet(onDismiss, scroll = false) {
		Field(query, { query = it }, tr("Search"), icon = "magnify")
		val shown = all.filter { query.isBlank() || it["name"].str.contains(query, true) || it["comment"].str.contains(query, true) }
		LazyColumn(Modifier.heightIn(max = 460.dp).padding(top = 10.dp)) {
			items(shown, key = { it["id"].str }) { entry ->
				ListRow(appGlyph(entry["id"].str), entry["name"].str, subtitle = entry["comment"].str.takeIf { it.isNotEmpty() }?.let { { Sub(it) } }, onClick = {
					remote.run("apps", "launch", JsonObject(mapOf("id" to JsonPrimitive(entry["id"].str))))
					onDismiss()
				})
			}
		}
	}
}

/** What the pad does with how many fingers (the gesture button's sheet). */
@Composable
private fun GestureSheet(onDismiss: () -> Unit) {
	val gestures = listOf(
		Triple("gesture_tap", tr("Tap"), tr("Click")),
		Triple("gesture_double_tap", tr("Tap, then drag"), tr("Drag")),
		Triple("gesture_two_tap", tr("Two-finger tap"), tr("Right click")),
		Triple("gesture_tap_hold", tr("Three-finger tap"), tr("Middle click")),
		Triple("gesture_swipe_vertical", tr("Two fingers"), tr("Scroll")),
		Triple("gesture_pinch", tr("Pinch"), tr("Zoom")),
		Triple("gesture_swipe_horizontal", tr("Three fingers sideways"), tr("Workspaces · columns")),
		Triple("gesture_swipe_up", tr("Three fingers up/down"), tr("Workspace above · below")),
		Triple("view_dashboard_variant_outline", tr("Four fingers"), tr("Overview")),
	)
	dev.pshell.lib.ui.KitSheet(onDismiss, tr("Gestures")) {
		for ((icon, how, what) in gestures) Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
			Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Glyph(icon, 21f, Theme.colors.primary) }
			Text(how, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1)
			Text(what, color = Theme.colors.muted, style = Theme.text(13f), maxLines = 1)
		}
	}
}

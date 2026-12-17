package dev.pshell.system.ui

import dev.pshell.lib.ui.tr
import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import kotlinx.serialization.json.JsonElement

private fun hex(color: androidx.compose.ui.graphics.Color) = "#%06X".format(color.toArgb() and 0xFFFFFF)

/** xterm.js's colours as kitty has them on the PC: the theme's sixteen, else the app's palette. */
private fun themeJson(palette: Palette, theme: JsonElement?): String {
	val names = listOf("black", "red", "green", "yellow", "blue", "magenta", "cyan", "white", "brightBlack", "brightRed", "brightGreen", "brightYellow", "brightBlue", "brightMagenta", "brightCyan", "brightWhite")
	val colors = theme["colors"].list.map { it.str }
	fun valid(text: String) = runCatching { AndroidColor.parseColor(text) }.isSuccess
	val background = theme["background"].str.takeIf(::valid) ?: hex(palette.bg)
	val foreground = theme["foreground"].str.takeIf(::valid) ?: hex(palette.fg)
	val ansi = names.mapIndexed { index, name -> "\"$name\": \"${colors.getOrNull(index)?.takeIf(::valid) ?: foreground}\"" }
	return """{"background": "$background", "foreground": "$foreground", "cursor": "$foreground", "cursorAccent": "$background", "selectionBackground": "$foreground", "selectionForeground": "$background", ${ansi.joinToString(", ")}}"""
}

/**
 * The PC's login shell (netcore's ICore 5 `terminal`, the daemon's
 * `/stream/terminal`): xterm.js in a WebView, the bytes through the base app.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TerminalPage(app: App, nav: Nav, page: Page.Terminal) {
	val view = LocalView.current
	val palette = Theme.colors
	val pcs by app.core.pcs.collectAsState()
	val linked = pcs.any { it.id == page.pc && it.linked }
	var theme by remember { mutableStateOf<JsonElement?>(null) }
	LaunchedEffect(page.pc) { app.core.topic(page.pc, "theme").collect { theme = it } }
	var web by remember { mutableStateOf<WebView?>(null) }
	var terminal by remember { mutableStateOf<CoreConnection.Terminal?>(null) }
	var status by remember { mutableStateOf(tr("Connecting")) }
	var ctrl by remember { mutableStateOf(false) }
	var alt by remember { mutableStateOf(false) }
	var attempt by remember { mutableIntStateOf(0) }

	fun js(code: String) {
		web?.post { web?.evaluateJavascript(code, null) }
	}

	fun send(bytes: ByteArray) {
		terminal?.write(bytes)
	}

	val bridge = remember {
		object {
			/** what was typed, base64 of its UTF-8 */
			@JavascriptInterface
			fun input(data: String) {
				var bytes = Base64.decode(data, Base64.DEFAULT)
				if (ctrl && bytes.size == 1) {
					bytes = byteArrayOf((bytes[0].toInt() and 0x1f).toByte())
					ctrl = false
				}
				if (alt) {
					bytes = byteArrayOf(0x1b) + bytes
					alt = false
				}
				send(bytes)
			}

			@JavascriptInterface
			fun resize(columns: Int, rows: Int) {
				terminal?.resize(columns, rows)
			}
		}
	}

	LaunchedEffect(web, theme, palette) { js("setTheme('${themeJson(palette, theme)}')") }
	LaunchedEffect(web, linked, attempt) {
		if (web == null || !linked) return@LaunchedEffect
		terminal?.close()
		status = tr("Connecting")
		val query = "cols=80&rows=24" + if (page.query.isNotEmpty()) "&${page.query}" else ""
		terminal = app.core.terminal(page.pc, query, object : CoreConnection.TerminalListener {
			override fun opened() {
				status = ""
				js("refit(); focus();")
			}

			override fun output(data: ByteArray) {
				js("write('${Base64.encodeToString(data, Base64.NO_WRAP)}')")
			}

			override fun closed(code: Int, reason: String) {
				status = when (code) {
					403 -> tr("The terminal is off on the PC")
					0 -> tr("No connection")
					else -> tr("The shell ended")
				}
			}
		})
		if (terminal == null) status = if (app.core.coreVersion.value in 1..4) tr("Update netcore") else tr("Not connected")
	}
	DisposableEffect(Unit) {
		view.keepScreenOn = true
		onDispose {
			view.keepScreenOn = false
			terminal?.close()
		}
	}

	Column(Modifier.fillMaxSize().background(palette.bg).imePadding().navigationBarsPadding()) {
		Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("chevron_left") { nav.pop() }
			Column(Modifier.weight(1f)) {
				Text(page.title, color = palette.fg, style = Theme.text(17f, 700), maxLines = 1)
				Text(status.ifEmpty { app.repo.name(page.pc) }, color = palette.muted, style = Theme.text(12f), maxLines = 1)
			}
			if (status.isNotEmpty() && status != "Connecting") IconBtn("refresh") {
				js("term.reset()")
				attempt++
			}
		}
		AndroidView(
			factory = { context ->
				WebView(context).apply {
					layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
					setBackgroundColor(AndroidColor.TRANSPARENT)
					settings.javaScriptEnabled = true
					settings.allowFileAccess = true
					settings.domStorageEnabled = true
					addJavascriptInterface(bridge, "Bridge")
					webViewClient = object : WebViewClient() {
						override fun onPageFinished(view: WebView, url: String) {
							web = view
						}
					}
					loadUrl("file:///android_asset/term/index.html")
				}
			},
			modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(18.dp)),
		)
		// a line typed here goes as one piece: surer than typing into the page, and right for a password
		var line by remember { mutableStateOf("") }
		Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Field(line, { line = it }, tr("Line"), Modifier.weight(1f), icon = "keyboard_return", onDone = {
				send((line + "\n").toByteArray())
				line = ""
			})
			IconBtn("send") {
				send((line + "\n").toByteArray())
				line = ""
			}
		}
		// the keys a phone's keyboard lacks
		Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Pill("Esc") { js("send('\\u001b')") }
			Pill("Tab") { js("send('\\t')") }
			Pill("Ctrl", on = ctrl) { ctrl = !ctrl }
			Pill("Alt", on = alt) { alt = !alt }
			Pill("↑") { js("send('\\u001b[A')") }
			Pill("↓") { js("send('\\u001b[B')") }
			Pill("←") { js("send('\\u001b[D')") }
			Pill("→") { js("send('\\u001b[C')") }
			Pill("Home") { js("send('\\u001b[H')") }
			Pill("End") { js("send('\\u001b[F')") }
			Pill("^C") { send(byteArrayOf(3)) }
			Pill("^D") { send(byteArrayOf(4)) }
			Pill("^Z") { send(byteArrayOf(26)) }
			Pill("|") { js("send('|')") }
			Pill("~") { js("send('~')") }
			Pill("⌨") { js("focus()") }
		}
	}
}

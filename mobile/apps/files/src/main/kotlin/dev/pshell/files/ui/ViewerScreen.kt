package dev.pshell.files.ui

import dev.pshell.lib.ui.tr
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.files.App
import dev.pshell.files.data.Format
import dev.pshell.files.data.Kind
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.viewer.ImageViewer
import dev.pshell.lib.viewer.PdfActions
import dev.pshell.lib.viewer.PdfViewer
import dev.pshell.lib.viewer.Picture
import dev.pshell.lib.viewer.Video
import dev.pshell.lib.viewer.VideoActions
import dev.pshell.lib.viewer.VideoViewer
import dev.pshell.lib.viewer.imageLoader
import okhttp3.OkHttpClient
import java.io.File

private val client by lazy { OkHttpClient() }

/**
 * A PC's file in its viewer (`:lib:viewer`, as in the NAS app): pictures,
 * video and audio, PDF. The file comes into the app's cache first (through
 * the base app's link, `library read`); anything else then opens in another app.
 */
@Composable
fun ViewerScreen(app: App, shell: Shell, nav: Nav, page: Page.View) {
	val entry = page.entry
	var file by remember(page) { mutableStateOf<File?>(null) }
	var progress by remember(page) { mutableFloatStateOf(0f) }
	var failed by remember(page) { mutableStateOf("") }
	LaunchedEffect(page) {
		try {
			file = app.repo.cached(page.pc, entry) { progress = it }
		} catch (error: Exception) {
			failed = app.repo.describe(error)
		}
	}
	val local = file
	if (local == null) {
		Column(Modifier.fillMaxSize().background(Color.Black).padding(32.dp), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
			horizontalAlignment = Alignment.CenterHorizontally) {
			Glyph(entry.kind.icon, 44f, Color.White.copy(alpha = 0.8f))
			Text(entry.name, color = Color.White, style = Theme.text(15f, 600), maxLines = 2, overflow = TextOverflow.Ellipsis)
			if (failed.isNotEmpty()) {
				Text(failed, color = Color.White.copy(alpha = 0.7f), style = Theme.text(13f))
				Btn(tr("Back"), { nav.pop() }, primary = false)
			} else {
				Bar(progress, Modifier.width(220.dp))
				Text(if (entry.size > 0) Format.of((progress * entry.size).toLong(), entry.size) else "", color = Color.White.copy(alpha = 0.7f), style = Theme.text(12f))
			}
		}
		return
	}
	val context = LocalContext.current
	when (entry.kind) {
		Kind.Image -> {
			val loader = remember { imageLoader(context, client) }
			ImageViewer(listOf(Picture(Uri.fromFile(local).toString(), null, entry.name)), 0, loader, onBack = nav::pop) {
				Glyph("share_variant_outline", 22f, Color.White, Modifier.clickable { shell.share(local, entry.name) }.padding(horizontal = 10.dp))
				Glyph("monitor_screenshot", 22f, Color.White, Modifier.clickable { Actions.openOnPc(app, page.pc, entry) }.padding(horizontal = 10.dp))
			}
		}
		Kind.Video, Kind.Audio -> VideoViewer(
			Video(Uri.fromFile(local).toString(), entry.name, listOf(app.repo.name(page.pc), Format.size(entry.size)).filter { it.isNotEmpty() }.joinToString(" · ")),
			client, false, VideoActions(onPc = { Actions.openOnPc(app, page.pc, entry) }),
		)
		Kind.Pdf -> PdfViewer(local, entry.name, PdfActions(onBack = nav::pop))
		else -> {
			LaunchedEffect(local) {
				shell.openFile(local, entry.name)
				nav.pop()
			}
			Box(Modifier.fillMaxSize().background(Color.Black))
		}
	}
}

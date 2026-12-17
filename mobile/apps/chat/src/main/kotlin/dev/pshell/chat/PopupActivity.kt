package dev.pshell.chat

import dev.pshell.lib.ui.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.chat.data.AskAction
import dev.pshell.chat.data.AskAi
import dev.pshell.chat.data.Names
import dev.pshell.chat.data.Use
import dev.pshell.chat.ui.WakeButton
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.Theme

/**
 * Text selection in any app (mockup screen 5): "Ask AI" shows the actions of
 * the PC's >ai in a popup at the bottom, over the app the text is in; the
 * answer streams in from the default model (or its fallback).
 */
class PopupActivity : ComponentActivity() {
	private val app get() = application as App
	private val key = "popup-" + System.nanoTime()

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
		if (text.isEmpty()) {
			finish()
			return
		}
		setContent {
			val palette by app.palette.collectAsState()
			PshellTheme(palette, dev.pshell.lib.ui.AppAccent.Chat) {
				Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { finish() }) {
					Column(
						Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(start = 10.dp, end = 10.dp, bottom = 16.dp).fillMaxWidth()
							.shadow(18.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface)
							.clickable(remember { MutableInteractionSource() }, null) {}.padding(14.dp),
					) { Pop(text) }
				}
			}
		}
	}

	override fun onStop() {
		super.onStop()
		if (!isChangingConfigurations) {
			app.repo.stop(key)
			finish()
		}
	}

	@Composable
	private fun Pop(text: String) {
		val repo = app.repo
		val pcs by repo.pcs.collectAsState()
		val setting by repo.setting.collectAsState()
		val live by repo.live.collectAsState()
		var use by remember { mutableStateOf<Use?>(null) }
		var ready by remember { mutableStateOf(false) }
		var chosen by remember { mutableStateOf<AskAction?>(null) }
		var asked by remember { mutableStateOf("") }
		var question by remember { mutableStateOf("") }
		LaunchedEffect(Unit) {
			repo.awaitPcs(3_000)
			if (pcs.any { it.linked && it.models == null } || repo.pcs.value.none { it.models != null }) repo.refreshModels()
			ready = true
		}
		LaunchedEffect(pcs, setting, ready) { if (ready) use = repo.use() }
		val answer = live[key]
		val tools = remember(pcs) { repo.tools() }

		fun ask(content: String) {
			val target = use ?: return
			if (target.wake) return
			asked = content
			repo.request(key, target.ref, listOf(mapOf("role" to "user", "content" to content)), think = false, short = false)
		}

		Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Glyph("creation", 14f, Theme.colors.primary)
			val ref = use?.ref
			Text(
				listOfNotNull(tr("Ask AI"), ref?.let { Names.model(it, tools) }, ref?.pc?.takeIf { it.isNotEmpty() }).joinToString(" · "),
				Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis,
			)
			if (!answer?.text.isNullOrEmpty()) Box(Modifier.size(30.dp).clip(CircleShape).clickable { copy(answer!!.text) }, contentAlignment = Alignment.Center) {
				Glyph("content_copy", 18f)
			}
		}
		Text(
			"“$text”", Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).padding(12.dp, 9.dp),
			color = Theme.colors.muted, style = Theme.text(13f), maxLines = 2, overflow = TextOverflow.Ellipsis,
		)
		val target = use
		when {
			!ready -> CircularProgressIndicator(Modifier.padding(4.dp).size(18.dp), color = Theme.colors.primary, strokeWidth = 2.dp)
			target == null -> Row(verticalAlignment = Alignment.CenterVertically) {
				Text(tr("No default model"), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13.5f))
				Text(tr("Choose"), Modifier.clip(CircleShape).clickable { openApp { putExtra(MainActivity.EXTRA_FOCUS, "models") } }.padding(10.dp, 6.dp), color = Theme.colors.primary, style = Theme.text(13.5f, 600))
			}
			target.wake -> Row(verticalAlignment = Alignment.CenterVertically) {
				Text(tr("%s is off", repo.pcOf(target.ref.pc)?.name ?: target.ref.pc), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13.5f))
				WakeButton { repo.wake(target.ref.pc) }
			}
			else -> {
				// `.acts2`
				Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
					for (row in AskAction.entries.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						for (action in row) {
							val on = chosen == action
							Row(
								Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2)
									.clickable {
										if (answer?.running == true) return@clickable
										chosen = action
										ask(AskAi.content(action, text))
									}.padding(horizontal = 12.dp),
								verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
							) {
								Glyph(action.icon, 18f, Theme.colors.primary)
								Text(tr(action.label), color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 1)
							}
						}
					}
				}
				if (answer != null) {
					// `.ans`: a tap keeps it as a chat in the app
					Column(
						Modifier.fillMaxWidth().heightIn(max = 280.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2)
							.clickable(enabled = !answer.running && answer.text.isNotEmpty()) {
								val id = repo.keepAsChat(answer.ref, asked, answer.text, answer.thinking)
								openApp { putExtra(MainActivity.EXTRA_CHAT, id) }
							}.verticalScroll(rememberScrollState()).padding(12.dp, 10.dp),
					) {
						when {
							answer.text.isNotEmpty() -> Text(answer.text + if (answer.running) " ▍" else "", color = Theme.colors.fg, style = Theme.text(13.5f))
							answer.error.isNotEmpty() -> Text(answer.error, color = Theme.colors.red, style = Theme.text(13.5f))
							else -> CircularProgressIndicator(Modifier.size(16.dp), color = Theme.colors.primary, strokeWidth = 2.dp)
						}
					}
				}
				// keeps the selection (and the answer, when there is one) as a chat
				Row(
					Modifier.padding(top = 8.dp).fillMaxWidth().height(42.dp).clip(CircleShape).background(Theme.colors.primarySoft).clickable {
						val done = answer?.takeIf { !it.running && it.text.isNotEmpty() }
						if (done != null) {
							val id = repo.keepAsChat(done.ref, asked, done.text, done.thinking)
							openApp { putExtra(MainActivity.EXTRA_CHAT, id) }
						} else openApp { action = Intent.ACTION_SEND; type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
					},
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
				) {
					Glyph("chat_outline", 17f, Theme.colors.primary)
					Spacer(Modifier.size(8.dp))
					Text(tr("Continue in chat"), color = Theme.colors.primary, style = Theme.text(13.5f, 650))
				}
				// `.ask2`
				Row(
					Modifier.padding(top = 8.dp).fillMaxWidth().height(42.dp).clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 14.dp),
					verticalAlignment = Alignment.CenterVertically,
				) {
					Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
						if (question.isEmpty()) Text(tr("Ask something else about it"), color = Theme.colors.faint, style = Theme.text(13.5f), maxLines = 1)
						BasicTextField(
							question, { question = it }, Modifier.fillMaxWidth(), singleLine = true,
							textStyle = Theme.text(13.5f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
							keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
							keyboardActions = KeyboardActions(onSend = {
								if (question.isNotBlank() && answer?.running != true) {
									chosen = null
									ask(AskAi.content(AskAi.custom(question), text))
									question = ""
								}
							}),
						)
					}
					if (question.isNotBlank()) {
						Spacer(Modifier.size(6.dp))
						Box(Modifier.size(30.dp).clip(CircleShape).background(Theme.colors.primary).clickable {
							if (answer?.running != true) {
								chosen = null
								ask(AskAi.content(AskAi.custom(question), text))
								question = ""
							}
						}, contentAlignment = Alignment.Center) { Glyph("send", 16f, Theme.colors.onPrimary) }
					}
				}
			}
		}
	}

	private fun copy(text: String) {
		getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("AI answer", text))
	}

	private fun openApp(configure: Intent.() -> Unit) {
		startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure))
		finish()
	}
}

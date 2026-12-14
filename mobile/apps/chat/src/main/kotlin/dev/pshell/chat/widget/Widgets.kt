package dev.pshell.chat.widget

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import dev.pshell.chat.App
import dev.pshell.chat.MainActivity
import dev.pshell.chat.data.Chat
import dev.pshell.chat.data.Names
import dev.pshell.chat.data.Use
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLabel
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Ask (docs/mockups/redesign/chat-widgets.html): 1×1 a cookie to ask,
 * 2×1 a pill with the mic, 4×1 the bar with the model and its state (Wake
 * when its PC sleeps), 4×2 with the recent questions, 4×4 with the last
 * answer and a copy button.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			runCatching { AskWidget().updateAll(app) }
		}
	}

	fun open(context: Context, focus: String): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_FOCUS, focus)

	fun chat(context: Context, id: String): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_CHAT, id)
}

private val HOST = ActionParameters.Key<String>("host")

class AskWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsState().value
			val setting = app.repo.setting.collectAsState().value
			val pcs = app.repo.pcs.collectAsState().value
			val chats = app.repo.chats.collectAsState().value
			val colors = WColors(palette, AppAccent.Chat)
			val use = app.repo.use()
			val model = (use?.ref ?: setting.default ?: setting.fallback)?.let { Names.short(it, app.repo.tools()) }
			val asleep = use?.takeIf { it.wake }?.let { app.repo.pcOf(it.ref.pc)?.name ?: it.ref.pc }
			val lastModel = chats.firstOrNull()?.let { Names.model(it.ref, app.repo.tools()) }.orEmpty()
			Ask(context, colors, use, model, asleep, chats, lastModel)
		}
	}

	@Composable
	private fun Ask(context: Context, c: WColors, use: Use?, model: String?, asleep: String?, chats: List<Chat>, lastModel: String) {
		val ask = actionStartActivity(Widgets.open(context, "ask"))
		val voice = actionStartActivity(Widgets.open(context, "voice"))
		when (WSize.current) {
			WSize.S11 -> WSurface(c, WLook.Solid, WShape.Cookie, onClick = ask, padding = 0.dp) {
				Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("creation", 30.dp, c.onAccent) }
			}
			WSize.S21, WSize.S12 -> WSurface(c, WLook.Solid, WShape.Pill, onClick = ask, padding = 10.dp) {
				Row(GlanceModifier.fillMaxSize().padding(start = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
					WGlyph("creation", 22.dp, c.onAccent)
					Spacer(GlanceModifier.width(10.dp))
					WText("Ask AI", c.onAccent, 15f, bold = true, modifier = GlanceModifier.defaultWeight())
					Round(context, "microphone", c.onAccent.copy(alpha = 0.16f), c.onAccent, voice)
				}
			}
			WSize.S41, WSize.S31 -> Bar(context, c, model, asleep, use, ask, voice)
			WSize.S22, WSize.S32 -> WSurface(c, WLook.Ink, onClick = ask) {
				Round(context, "creation", c.accent, c.onAccent, ask, 44.dp)
				Spacer(GlanceModifier.defaultWeight())
				WText("Ask AI", c.content(WLook.Ink), 17f, bold = true)
				WText(asleep?.let { "$it sleeps" } ?: model ?: "Choose a model", c.secondary(WLook.Ink), 12.5f)
			}
			WSize.S42, WSize.S43 -> WSurface(c, WLook.Card, padding = 12.dp) {
				Bar(context, c, model, asleep, use, ask, voice, inner = true)
				Spacer(GlanceModifier.height(8.dp))
				for (chat in chats.take(if (WSize.current == WSize.S43) 4 else 2)) Recent(context, c, chat)
			}
			WSize.S44 -> WSurface(c, WLook.Card, padding = 12.dp) {
				Bar(context, c, model, asleep, use, ask, voice, inner = true)
				val last = chats.firstOrNull()
				val answer = last?.messages?.lastOrNull { it.role != "user" }
				val question = last?.messages?.lastOrNull { it.role == "user" }
				if (last != null && answer != null) {
					Spacer(GlanceModifier.height(12.dp))
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(question?.content?.take(60) ?: last.title, c.muted, "chat_outline")
					}
					Spacer(GlanceModifier.height(6.dp))
					Column(GlanceModifier.fillMaxWidth().defaultWeight().clickable(actionStartActivity(Widgets.chat(context, last.id)))) {
						WText(answer.content.take(600), c.fg, 13.5f, maxLines = 9)
					}
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WText(lastModel, c.faint, 11.5f, modifier = GlanceModifier.defaultWeight())
						Round(context, "content_copy", c.accentSoft, c.accent, actionRunCallback<CopyLast>(), 34.dp)
					}
				} else {
					Spacer(GlanceModifier.defaultWeight())
					WText("No chats yet", c.muted, 13f)
				}
			}
		}
	}

	/** the bar: the model and whether it can answer; Wake when its PC sleeps */
	@Composable
	private fun Bar(context: Context, c: WColors, model: String?, asleep: String?, use: Use?, ask: androidx.glance.action.Action, voice: androidx.glance.action.Action, inner: Boolean = false) {
		val content: @Composable () -> Unit = {
			Row(GlanceModifier.fillMaxWidth().height(if (inner) 52.dp else 56.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
				WGlyph("creation", 22.dp, c.accent)
				Spacer(GlanceModifier.width(12.dp))
				Column(GlanceModifier.defaultWeight().clickable(ask)) {
					WText("Ask AI", c.fg, 15f, bold = true)
					WText(asleep?.let { "$it sleeps" } ?: model ?: "Choose a model", if (asleep != null) c.amber else c.muted, 12f)
				}
				if (asleep != null && use != null) Round(context, "power", c.accent, c.onAccent, actionRunCallback<Wake>(actionParametersOf(HOST to use.ref.pc)))
				else Round(context, "microphone", c.accentSoft, c.accent, voice)
			}
		}
		if (inner) Box(GlanceModifier.fillMaxWidth().clickable(ask)) { Pill(context, c, content) }
		else WSurface(c, WLook.Glass, WShape.Pill, onClick = ask, padding = 6.dp) { content() }
	}

	@Composable
	private fun Pill(context: Context, c: WColors, content: @Composable () -> Unit) {
		Box(GlanceModifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.CenterStart) {
			Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(300.dp, 56.dp), c.palette.surface2, WShape.Pill, null, false, c.accent)), null, GlanceModifier.fillMaxSize(), contentScale = androidx.glance.layout.ContentScale.FillBounds)
			Box(GlanceModifier.fillMaxSize().padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) { content() }
		}
	}

	@Composable
	private fun Recent(context: Context, c: WColors, chat: Chat) {
		Row(GlanceModifier.fillMaxWidth().padding(vertical = 6.dp, horizontal = 6.dp).clickable(actionStartActivity(Widgets.chat(context, chat.id))), verticalAlignment = Alignment.CenterVertically) {
			WGlyph(chat.icon, 17.dp, c.muted)
			Spacer(GlanceModifier.width(10.dp))
			WText(chat.title.ifEmpty { "Chat" }, c.fg, 13.5f, modifier = GlanceModifier.defaultWeight())
		}
	}

	@Composable
	private fun Round(context: Context, icon: String, background: androidx.compose.ui.graphics.Color, color: androidx.compose.ui.graphics.Color, action: androidx.glance.action.Action, size: androidx.compose.ui.unit.Dp = 40.dp) {
		Box(GlanceModifier.size(size).clickable(action), contentAlignment = Alignment.Center) {
			Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Round, size, background)), null, GlanceModifier.size(size))
			WGlyph(icon, size * 0.5f, color)
		}
	}
}

/** wakes the default model's PC */
class Wake : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		parameters[HOST]?.let { app.repo.wake(it) }
	}
}

/** the last answer to the clipboard: its code block when it has one */
class CopyLast : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		val answer = app.repo.chats.value.firstOrNull()?.messages?.lastOrNull { it.role != "user" }?.content ?: return
		val text = Regex("```[^\\n]*\\n([\\s\\S]*?)```").find(answer)?.groupValues?.get(1)?.trimEnd() ?: answer
		context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("AI answer", text))
	}
}

class AskWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = AskWidget()
}

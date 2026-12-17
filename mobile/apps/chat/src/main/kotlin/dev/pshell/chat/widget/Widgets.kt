package dev.pshell.chat.widget

import dev.pshell.lib.ui.tr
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
import androidx.glance.layout.fillMaxHeight
import androidx.glance.unit.ColorProvider
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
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
 * Ask (docs/mockups/redesign/chat-widgets.html, One UI 5×6): 1×1 ask,
 * 2×1 ask · speak, 3×1 a pill, 5×1 the field with the model and its state
 * (Wake when its PC sleeps), 2×2/3×2 a card, 5×2 with the recent questions,
 * 5×3+ with the last answer and a copy button.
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
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S44)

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
		val wake = if (asleep != null && use != null) actionRunCallback<Wake>(actionParametersOf(HOST to use.ref.pc)) else null
		val line = asleep?.let { tr("%s sleeps", it) } ?: model ?: tr("Choose a model")
		val lineColor = if (asleep != null) c.amber else c.muted
		when (val size = WSize.current) {
			WSize.S11, WSize.S12 -> WSurface(c, WLook.Solid, onClick = ask, padding = 4.dp) {
				Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("creation", 28.dp, c.onAccent) }
			}
			// two halves: ask · speak (a label would not fit)
			WSize.S21 -> WSurface(c, WLook.Solid, padding = 0.dp) {
				Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
					Box(GlanceModifier.defaultWeight().fillMaxHeight().clickable(ask), contentAlignment = Alignment.Center) { WGlyph("creation", 26.dp, c.onAccent) }
					Box(GlanceModifier.width(1.dp).height(32.dp).background(ColorProvider(c.onAccent.copy(alpha = 0.18f)))) {}
					Box(GlanceModifier.defaultWeight().fillMaxHeight().clickable(wake ?: voice), contentAlignment = Alignment.Center) { WGlyph(if (wake != null) "power" else "microphone", 24.dp, c.onAccent) }
				}
			}
			WSize.S31 -> WSurface(c, WLook.Solid, WShape.Pill, onClick = ask, padding = 8.dp) {
				Row(GlanceModifier.fillMaxSize().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
					WGlyph("creation", 22.dp, c.onAccent)
					Spacer(GlanceModifier.width(10.dp))
					WText(tr("Ask AI"), c.onAccent, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
					Round(context, if (wake != null) "power" else "microphone", c.onAccent.copy(alpha = 0.14f), c.onAccent, wake ?: voice, 36.dp)
				}
			}
			WSize.S41 -> WSurface(c, WLook.Card, onClick = ask, padding = 12.dp) {
				Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) { Bar(context, c, line, lineColor, wake, ask, voice) }
			}
			WSize.S22, WSize.S32 -> WSurface(c, WLook.Ink, onClick = ask, padding = 14.dp) {
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					Square(context, "creation", c.accent, c.onAccent, 42.dp)
					Spacer(GlanceModifier.defaultWeight())
					if (size == WSize.S32) Round(context, if (wake != null) "power" else "microphone", c.content(WLook.Ink).copy(alpha = 0.14f), c.content(WLook.Ink), wake ?: voice, 34.dp)
				}
				Spacer(GlanceModifier.defaultWeight())
				WText(tr("Ask AI"), c.content(WLook.Ink), 17f, bold = true)
				if (size == WSize.S22) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					WText(line, if (asleep != null) c.amber else c.secondary(WLook.Ink), 11.5f, modifier = GlanceModifier.defaultWeight())
					Round(context, if (wake != null) "power" else "microphone", c.content(WLook.Ink).copy(alpha = 0.14f), c.content(WLook.Ink), wake ?: voice, 34.dp)
				} else {
					WText(line, if (asleep != null) c.amber else c.secondary(WLook.Ink), 11.5f)
					chats.firstOrNull()?.let {
						Spacer(GlanceModifier.height(8.dp))
						Row(GlanceModifier.fillMaxWidth().clickable(actionStartActivity(Widgets.chat(context, it.id))), verticalAlignment = Alignment.CenterVertically) {
							WGlyph("history", 13.dp, c.secondary(WLook.Ink))
							Spacer(GlanceModifier.width(5.dp))
							WText(it.title.ifEmpty { tr("Chat") }, c.secondary(WLook.Ink), 11.5f)
						}
					}
				}
			}
			WSize.S42 -> WSurface(c, WLook.Card, padding = 12.dp) {
				Bar(context, c, line, lineColor, wake, ask, voice)
				Spacer(GlanceModifier.defaultWeight())
				for (chat in chats.take(2)) Recent(context, c, chat)
			}
			else -> WSurface(c, WLook.Card, padding = 12.dp) {
				Bar(context, c, line, lineColor, wake, ask, voice)
				val last = chats.firstOrNull()
				val answer = last?.messages?.lastOrNull { it.role != "user" }
				val question = last?.messages?.lastOrNull { it.role == "user" }
				if (last != null && answer != null) {
					Spacer(GlanceModifier.height(12.dp))
					WLabel(question?.content?.take(60) ?: last.title, c.muted, "chat_outline")
					Spacer(GlanceModifier.height(6.dp))
					Column(GlanceModifier.fillMaxWidth().defaultWeight().clickable(actionStartActivity(Widgets.chat(context, last.id)))) {
						WText(answer.content.take(600), c.fg, 13.5f, maxLines = if (size == WSize.S43) 5 else 9)
					}
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WText(lastModel, c.faint, 11.5f, modifier = GlanceModifier.defaultWeight())
						Round(context, "content_copy", c.accentSoft, c.accent, actionRunCallback<CopyLast>(), 34.dp)
					}
				} else {
					Spacer(GlanceModifier.defaultWeight())
					for (chat in chats.take(4)) Recent(context, c, chat)
					if (chats.isEmpty()) WText(tr("No chats yet"), c.muted, 13f)
				}
			}
		}
	}

	/** `.field`: the model and whether it can answer; Wake when its PC sleeps */
	@Composable
	private fun Bar(context: Context, c: WColors, line: String, lineColor: androidx.compose.ui.graphics.Color, wake: androidx.glance.action.Action?, ask: androidx.glance.action.Action, voice: androidx.glance.action.Action) {
		Row(
			GlanceModifier.fillMaxWidth().height(50.dp).background(ColorProvider(c.palette.surface2.copy(alpha = c.palette.widgetAlpha))).cornerRadius(25.dp).padding(start = 16.dp, end = 6.dp).clickable(ask),
			verticalAlignment = Alignment.CenterVertically,
		) {
			WGlyph("creation", 20.dp, c.accent)
			Spacer(GlanceModifier.width(10.dp))
			Column(GlanceModifier.defaultWeight()) {
				WText(tr("Ask AI"), c.fg, 14f, bold = true)
				WText(line, lineColor, 11.5f)
			}
			if (wake != null) Round(context, "power", c.accent, c.onAccent, wake, 36.dp)
			else Round(context, "microphone", c.accent, c.onAccent, voice, 36.dp)
		}
	}

	@Composable
	private fun Recent(context: Context, c: WColors, chat: Chat) {
		Row(GlanceModifier.fillMaxWidth().padding(vertical = 5.dp, horizontal = 6.dp).clickable(actionStartActivity(Widgets.chat(context, chat.id))), verticalAlignment = Alignment.CenterVertically) {
			WGlyph(chat.icon, 16.dp, c.muted)
			Spacer(GlanceModifier.width(10.dp))
			WText(chat.title.ifEmpty { tr("Chat") }, c.fg, 13f, modifier = GlanceModifier.defaultWeight())
		}
	}

	@Composable
	private fun Round(context: Context, icon: String, background: androidx.compose.ui.graphics.Color, color: androidx.compose.ui.graphics.Color, action: androidx.glance.action.Action, size: androidx.compose.ui.unit.Dp = 40.dp) {
		Box(GlanceModifier.size(size).clickable(action), contentAlignment = Alignment.Center) {
			Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Round, size, background)), null, GlanceModifier.size(size))
			WGlyph(icon, size * 0.5f, color)
		}
	}

	@Composable
	private fun Square(context: Context, icon: String, background: androidx.compose.ui.graphics.Color, color: androidx.compose.ui.graphics.Color, size: androidx.compose.ui.unit.Dp) {
		Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
			Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Rounded, size, background)), null, GlanceModifier.size(size))
			WGlyph(icon, size * 0.55f, color)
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

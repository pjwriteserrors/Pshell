package dev.pshell.core.widget

import dev.pshell.lib.ui.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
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
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pshell.core.App
import dev.pshell.core.MainActivity
import dev.pshell.core.R
import dev.pshell.core.ToPcActivity
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.Sample
import dev.pshell.lib.core.get
import dev.pshell.lib.core.As
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/**
 * Two home screen widgets (mockup screen 6): the PCs with wake or lock, and
 * netcore's memory, temperature and disk. They draw what the app last
 * heard (kept in the preferences) and ask core again when they update.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

	private fun prefs(context: Context) = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

	fun savePcs(context: Context, pcs: List<Pc>) {
		val text = JsonObject(mapOf("devices" to JsonArray(pcs.map {
			JsonObject(mapOf("id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name), "kind" to JsonPrimitive(it.kind),
				"online" to JsonPrimitive(it.online), "waking" to JsonPrimitive(it.waking), "access" to JsonPrimitive(it.access)))
		}))).toString()
		if (prefs(context).getString("pcs", null) == text) return
		prefs(context).edit().putString("pcs", text).apply()
		scope.launch { runCatching { PcsWidget().updateAll(context) } }
	}

	fun saveSample(context: Context, sample: Sample?) {
		sample ?: return
		val text = JsonObject(mapOf(
			"mem" to JsonPrimitive(sample.memFill), "temp" to JsonPrimitive(sample.temp), "disk" to JsonPrimitive(sample.diskFill),
		)).toString()
		if (prefs(context).getString("sample", null) == text) return
		prefs(context).edit().putString("sample", text).apply()
		scope.launch { runCatching { NetcoreWidget().updateAll(context) } }
	}

	fun pcs(context: Context): List<Pc> = Pc.list(dev.pshell.lib.core.parseJson(prefs(context).getString("pcs", null) ?: "{}"))

	/** RAM, temperature and SSD as numbers, null where unknown. */
	fun numbers(context: Context): Triple<Float?, Double?, Float?> {
		val json = dev.pshell.lib.core.parseJson(prefs(context).getString("sample", null) ?: "{}")
		return Triple(json["mem"].let { (it as? JsonPrimitive)?.content?.toFloatOrNull() }, json["temp"].let { (it as? JsonPrimitive)?.content?.toDoubleOrNull() },
			json["disk"].let { (it as? JsonPrimitive)?.content?.toFloatOrNull() })
	}

	/** Fresh numbers from core with the device token (no session needed). */
	suspend fun refresh(app: App) {
		if (app.core.deviceToken == null) return
		withTimeoutOrNull(8000) {
			runCatching { savePcs(app, Pc.list(app.core.call("GET", "/api/power", auth = As.Device))) }
			runCatching { saveSample(app, Sample.of(app.core.call("GET", "/api/health/now", auth = As.Device)["sample"])) }
		}
	}
}

/** An icon of the shell as a picture: widgets cannot use the app's icon font. */
fun glyph(context: Context, name: String, size: Dp, color: Color): ImageProvider {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = ResourcesCompat.getFont(context, dev.pshell.lib.ui.R.font.symbols)
		textSize = pixels * 0.92f
		this.color = color.toArgb()
		textAlign = Paint.Align.CENTER
	}
	val metrics = paint.fontMetrics
	Canvas(bitmap).drawText(Icons[name], pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
	return ImageProvider(bitmap)
}

private fun provider(color: Color) = ColorProvider(color)

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun openApp(context: Context) = actionStartActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

/** `.w`: the widget's surface */
@Composable
private fun Surface(palette: Palette, content: @Composable () -> Unit) {
	Box(GlanceModifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).padding(14.dp)) { content() }
}

/** `.w .wt` */
@Composable
private fun Title(palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(LocalContext.current, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f))
	}
}

@Composable
private fun Dot(palette: Palette, pc: Pc) {
	val color = when {
		pc.online -> palette.green
		pc.waking -> palette.amber
		else -> palette.faint
	}
	Box(GlanceModifier.size(8.dp).background(provider(color)).cornerRadius(4.dp)) {}
}

// ── PCs, 2×2 ────────────────────────────────────────────────────────────────
class PcsWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		Widgets.refresh(app)
		val pcs = Widgets.pcs(context)
		val palette = app.palette.value
		provideContent {
			Surface(palette) {
				Column(GlanceModifier.fillMaxSize().clickable(openApp(context))) {
					Title(palette, "devices", "PCs")
					for (pc in pcs.take(4)) {
						Spacer(GlanceModifier.height(9.dp))
						// .pcl
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							Image(glyph(context, if (pc.kind == "laptop") "laptop" else "monitor", 17.dp, palette.muted), null, GlanceModifier.size(17.dp))
							Spacer(GlanceModifier.width(8.dp))
							Text(pc.name, GlanceModifier.defaultWeight(), style = style(palette.fg, 13.5f), maxLines = 1)
							Dot(palette, pc)
							Spacer(GlanceModifier.width(8.dp))
							val action = if (pc.online) "lock" else "wake"
							if (pc.steer) Box(
								GlanceModifier.size(30.dp).background(provider(palette.surface3)).cornerRadius(11.dp)
									.clickable(actionRunCallback<PcAction>(actionParametersOf(PcAction.id to pc.id, PcAction.action to action))),
								contentAlignment = Alignment.Center,
							) {
								Image(glyph(context, if (pc.online) "lock_outline" else "power_plug", 15.dp, palette.fg), null, GlanceModifier.size(15.dp))
							}
						}
					}
				}
			}
		}
	}
}

class PcAction : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		val pc = parameters[id] ?: return
		runCatching {
			if (parameters[action] == "lock") app.core.call("POST", "/api/power/$pc/command", JsonObject(mapOf("action" to JsonPrimitive("lock"))), As.Device)
			else app.core.call("POST", "/api/power/$pc/wake", JsonObject(mapOf("login" to JsonPrimitive(true), "stream" to JsonPrimitive(false))), As.Device)
		}
		Widgets.refresh(app)
		PcsWidget().updateAll(context)
	}

	companion object {
		val id = ActionParameters.Key<String>("id")
		val action = ActionParameters.Key<String>("action")
	}
}

class PcsWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = PcsWidget()
}

// ── netcore, 2×1 ────────────────────────────────────────────────────────────
class NetcoreWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		Widgets.refresh(app)
		val (mem, temp, disk) = Widgets.numbers(context)
		val palette = app.palette.value
		provideContent {
			Surface(palette) {
				Column(GlanceModifier.fillMaxSize().clickable(openApp(context))) {
					Title(palette, "server_network", "netcore")
					Spacer(GlanceModifier.height(8.dp))
					// .twin
					Row(GlanceModifier.fillMaxWidth()) {
						Number(palette, mem?.let { "${(it * 100).roundToInt()} %" } ?: "–", "RAM")
						Spacer(GlanceModifier.width(14.dp))
						Number(palette, temp?.let { "${it.roundToInt()}°" } ?: "–", "Temp")
						Spacer(GlanceModifier.width(14.dp))
						Number(palette, disk?.let { "${(it * 100).roundToInt()} %" } ?: "–", "SSD")
					}
				}
			}
		}
	}
}

@Composable
private fun Number(palette: Palette, value: String, label: String) {
	Column {
		Text(value, style = style(palette.fg, 15f, bold = true))
		Text(label, style = style(palette.muted, 12f))
	}
}

class NetcoreWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = NetcoreWidget()
}

// ── Clipboard to PC and Send to PC, 1×1 ────────────────────────────────────
/** One icon that opens [ToPcActivity] with [action]: it sends to the preferred PC and closes. */
abstract class ToPcWidget(private val icon: String, private val action: String) : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val palette = (context.applicationContext as App).palette.value
		val intent = Intent(context, ToPcActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
		provideContent {
			Box(
				GlanceModifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).clickable(actionStartActivity(intent)),
				contentAlignment = Alignment.Center,
			) {
				Image(glyph(context, icon, 24.dp, palette.fg), null, GlanceModifier.size(24.dp))
			}
		}
	}
}

class ClipboardWidget : ToPcWidget("content_paste", ToPcActivity.ACTION_CLIPBOARD)

class SendWidget : ToPcWidget("file_send_outline", ToPcActivity.ACTION_FILES)

class ClipboardWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ClipboardWidget()
}

class SendWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = SendWidget()
}

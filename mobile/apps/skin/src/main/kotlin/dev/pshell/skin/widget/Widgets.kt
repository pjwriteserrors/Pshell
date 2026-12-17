package dev.pshell.skin.widget

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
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
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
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
import androidx.glance.unit.ColorProvider
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLabel
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WNumber
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import dev.pshell.skin.App
import dev.pshell.skin.MainActivity
import dev.pshell.skin.data.DAY_LETTERS
import dev.pshell.skin.data.Slot

private val SH = Color(0xFF5EC8F0)
private val SLOT_COLORS = mapOf(Slot.Am to Color(0xFFFFC671), Slot.Pm to Color(0xFFA9A4FF), Slot.Sh to SH)

private fun open(context: Context): Intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "today")
	.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

@Composable
private fun Round(icon: String, fill: Color, fg: Color, size: androidx.compose.ui.unit.Dp, onClick: androidx.glance.action.Action) {
	val context = LocalContext.current
	Box(GlanceModifier.size(size).clickable(onClick), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Round, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, fg)
	}
}

/** The slot that is due, its products to tick, "All done" (docs/mockups/redesign/skin.html › Home screen). */
class RoutineGlance : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42, WSize.S43)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.value, AppAccent.Skin)
			val repo = app.repo
			val slot = repo.dueSlot()
			val state = repo.slot(slot)
			val products = repo.products.value
			val openApp = actionStartActivity(open(context))
			val size = WSize.current
			val slotColor = SLOT_COLORS.getValue(slot)
			when {
				size == WSize.S11 || size == WSize.S12 -> WSurface(colors, WLook.Card, onClick = openApp, padding = 8.dp) {
					Column(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
						WGlyph(slot.icon, 24.dp, slotColor)
						Spacer(GlanceModifier.height(4.dp))
						WText("${state.done}/${state.total}", colors.fg, 14f, bold = true)
					}
				}
				size.rows == 1 -> WSurface(colors, WLook.Card, onClick = openApp, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph(slot.icon, 26.dp, slotColor)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(slot.label, colors.fg, 14.5f, bold = true)
							WText(if (state.full) tr("All done") else "${state.done} / ${state.total}", colors.muted, 12f)
						}
						if (size.wide && state.total > 0 && !state.full) Round("check", colors.accent, colors.onAccent, 40.dp, actionRunCallback<AllDone>(actionParametersOf(AllDone.slot to slot.key)))
					}
				}
				size == WSize.S22 -> WSurface(colors, WLook.Card, onClick = openApp, padding = 12.dp) {
					WLabel(slot.label, colors.muted, slot.icon)
					Box(GlanceModifier.defaultWeight().fillMaxWidth(), contentAlignment = Alignment.Center) {
						WNumber("${state.done}/${state.total}", 34f, colors.fg)
					}
					if (state.total > 0 && !state.full) Box(GlanceModifier.fillMaxWidth().height(38.dp).background(ColorProvider(colors.accent)).cornerRadius(19.dp)
						.clickable(actionRunCallback<AllDone>(actionParametersOf(AllDone.slot to slot.key))), contentAlignment = Alignment.Center) {
						WText(tr("All done"), colors.onAccent, 13.5f, bold = true)
					}
				}
				else -> WSurface(colors, WLook.Card, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth().clickable(openApp), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.defaultWeight()) { WLabel(slot.label, colors.muted, slot.icon) }
						WText("${state.done} / ${state.total}", colors.muted, 12f, bold = true)
					}
					Spacer(GlanceModifier.height(4.dp))
					val rows = if (size.tall) 6 else 3
					if (state.total == 0) WText(tr("Nothing planned"), colors.muted, 13f)
					for (pid in state.ids.take(rows)) {
						val p = products[pid] ?: continue
						val done = state.marks[pid] == "d"
						Row(GlanceModifier.fillMaxWidth().padding(vertical = 5.dp).clickable(actionRunCallback<Tick>(actionParametersOf(Tick.slot to slot.key, Tick.product to pid))), verticalAlignment = Alignment.CenterVertically) {
							val context2 = LocalContext.current
							Box(GlanceModifier.size(24.dp), contentAlignment = Alignment.Center) {
								Image(ImageProvider(Pics.shape(context2, WShape.Round, 24.dp, if (done) colors.accent else colors.track)), null, GlanceModifier.size(24.dp))
								if (done) WGlyph("check", 15.dp, colors.onAccent)
							}
							Spacer(GlanceModifier.width(10.dp))
							WText(p.name, if (done) colors.muted else colors.fg, 13.5f, bold = !done, modifier = GlanceModifier.defaultWeight())
						}
					}
					Spacer(GlanceModifier.defaultWeight())
					if (state.total > 0 && !state.full) Box(GlanceModifier.fillMaxWidth().height(38.dp).background(ColorProvider(colors.accent)).cornerRadius(19.dp)
						.clickable(actionRunCallback<AllDone>(actionParametersOf(AllDone.slot to slot.key))), contentAlignment = Alignment.Center) {
						WText(tr("All done"), colors.onAccent, 13.5f, bold = true)
					}
				}
			}
		}
	}
}

/** One tap: today is a shower day; the last days and the planned ones. */
class ShowerGlance : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val colors = WColors(app.palette.value, AppAccent.Skin)
			val repo = app.repo
			val today = repo.today()
			val on = repo.day(today).shower
			val plan = repo.showerPlan()
			val toggle = actionRunCallback<ShowerToggle>()
			val size = WSize.current
			val next = plan?.next?.let { if (it == today) tr("today") else dev.pshell.skin.data.DAY_NAMES[it.dayOfWeek.value - 1] }
			when {
				size == WSize.S11 || size == WSize.S12 -> WSurface(colors, WLook.Card, padding = 6.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { Round(if (on) "check" else "shower_head", if (on) colors.track else SH, if (on) colors.fg else Color(0xFF04202B), 50.dp, toggle) }
				}
				size.rows == 1 -> WSurface(colors, WLook.Card, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Round(if (on) "check" else "shower_head", if (on) colors.track else SH, if (on) colors.fg else Color(0xFF04202B), 44.dp, toggle)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("Shower"), colors.fg, 14.5f, bold = true)
							WText(if (on) tr("Today ✓") else next?.let { tr("Next: %s", it) } ?: "", colors.muted, 12f)
						}
					}
				}
				else -> WSurface(colors, WLook.Card, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.defaultWeight()) { WLabel(tr("Shower"), colors.muted, "shower_head") }
						WText(if (next != null && !on) tr("Next: %s", next) else "", colors.muted, 12f, bold = true)
					}
					Spacer(GlanceModifier.height(8.dp))
					Row(GlanceModifier.fillMaxWidth()) {
						for (i in -3..3) {
							val d = today.plusDays(i.toLong())
							val did = repo.day(d).shower
							val planned = !did && repo.planned(d)
							Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
								WText(DAY_LETTERS[d.dayOfWeek.value - 1], if (i == 0) colors.accent else colors.muted, 10.5f, bold = i == 0)
								Spacer(GlanceModifier.height(3.dp))
								val ctx = LocalContext.current
								Box(GlanceModifier.size(26.dp), contentAlignment = Alignment.Center) {
									Image(ImageProvider(Pics.shape(ctx, WShape.Round, 26.dp, when { did -> SH.copy(alpha = 0.4f); planned -> SH.copy(alpha = 0.14f); else -> colors.track })), null, GlanceModifier.size(26.dp))
									if (did) WGlyph("check", 14.dp, SH)
								}
							}
						}
					}
					Spacer(GlanceModifier.defaultWeight())
					Box(GlanceModifier.fillMaxWidth().height(38.dp).background(ColorProvider(if (on) colors.track else SH)).cornerRadius(19.dp).clickable(toggle), contentAlignment = Alignment.Center) {
						WText(if (on) tr("Showered today ✓") else tr("Showered today"), if (on) colors.fg else Color(0xFF04202B), 13.5f, bold = true)
					}
				}
			}
		}
	}
}

class Tick : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		val slot = Slot.of(parameters[slot].orEmpty()) ?: return
		app.repo.tick(slot, parameters[product] ?: return)
		RoutineGlance().update(context, glanceId)
	}

	companion object {
		val slot = ActionParameters.Key<String>("slot")
		val product = ActionParameters.Key<String>("product")
	}
}

class AllDone : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		val slot = Slot.of(parameters[slot].orEmpty()) ?: return
		app.repo.markAll(slot, "d")
		RoutineGlance().update(context, glanceId)
	}

	companion object {
		val slot = ActionParameters.Key<String>("slot")
	}
}

class ShowerToggle : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val repo = (context.applicationContext as App).repo
		repo.setShower(!repo.day(repo.today()).shower)
		ShowerGlance().update(context, glanceId)
	}
}

class RoutineWidget : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = RoutineGlance()
}

class ShowerWidget : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ShowerGlance()
}

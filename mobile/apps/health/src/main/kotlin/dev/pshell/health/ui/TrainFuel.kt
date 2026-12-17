package dev.pshell.health.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.Lang
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.health.App
import dev.pshell.health.train.FOOD
import dev.pshell.health.train.Food
import dev.pshell.health.train.Fuel
import dev.pshell.health.train.FuelDay
import dev.pshell.health.train.Optimizer
import dev.pshell.health.train.Put
import dev.pshell.health.train.TRAINING
import dev.pshell.health.train.Targets
import dev.pshell.health.train.Trainer
import dev.pshell.health.train.plain
import dev.pshell.lib.core.get
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private fun k(v: Double) = Fuel.count(v)

private fun pct(have: Double, of: Int?): Float = if (of == null || of <= 0) 0f else (have / of).toFloat().coerceIn(0f, 1f)

/** Food › the card on top: today's kcal against the target, protein, training or rest day. */
@Composable
fun FuelCard(app: App, nav: Nav, trainer: Trainer) {
	val totals = remember(trainer) { trainer.totals() }
	val t = remember(trainer) { trainer.targets }
	val kcal = totals["kcal"] ?: 0.0
	val protein = totals["protein"] ?: 0.0
	// kcal and protein against today's target: two rings in their own colours, the numbers beside them
	Panel(onClick = { nav.push(Page.FuelToday) }) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
			dev.pshell.lib.ui.Ring(
				listOf(pct(kcal, t.kcal) to Metric.kcal, pct(protein, t.protein) to Metric.protein),
				size = 112.dp, stroke = 12.dp, gap = 4.dp,
			)
			Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
				val left = t.kcal?.let { it - kcal }
				MetricLine(Metric.kcal, if (left != null && left >= 0) k(left) else k(kcal), if (left != null && left >= 0) tr("kcal left") else "kcal")
				MetricLine(Metric.protein, "${protein.toInt()}" + (t.protein?.let { " / $it g" } ?: " g"), tr("protein"))
				Text(if (t.trainingDay) tr("Training day") else tr("Rest day"), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
	val summary = remember(trainer) { weekSummary(app, trainer) }
	Panel(tight = true, modifier = Modifier.padding(top = 0.dp)) {
		Line("chart_bar", tr("This week"), summary, onClick = { nav.push(Page.FuelWeek) }) { Glyph("chevron_right", 19f, Theme.colors.muted) }
	}
}

/** "On track · protein short twice" from the tree's statuses. */
private fun weekSummary(app: App, trainer: Trainer): String {
	val tree = tree(app, trainer)
	val energy = tree.firstOrNull { it.key == "energy" }?.status
	val protein = tree.firstOrNull { it.key == "protein" }
	val short = protein?.line?.substringAfter(" on ", "")?.split(", ", " and ")?.filter { it.isNotEmpty() }?.size ?: 0
	return listOfNotNull(
		energy?.lowercase()?.replaceFirstChar { it.uppercase() }?.let { tr(it) },
		when {
			protein?.status == "LOW" -> tr("protein low")
			short == 1 -> tr("protein short once")
			short == 2 -> tr("protein short twice")
			short > 2 -> tr("protein short %d times", short)
			else -> null
		},
	).joinToString(" · ")
}

private fun tree(app: App, trainer: Trainer) = run {
	val train = app.repo.train
	val training = app.repo.training.all()
	val days = train.days()
	Fuel.tree(trainer, training, trainer.ruleStates(days, train.headaches()), days, Food.days(training), ZoneId.systemDefault())
}

/** `.mbar`: a nutrient against its target */
@Composable
private fun MacroBar(label: String, have: Double, of: Int?, unit: String, color: Color = Theme.colors.primary, value: String = have.toInt().toString(), target: String? = of?.toString()) {
	Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(label, Modifier.width(66.dp), color = Theme.colors.fg, style = Theme.text(13f))
		Box(Modifier.weight(1f).height(8.dp).clip(CircleShape).background(Theme.colors.surface3)) {
			Box(Modifier.fillMaxWidth(pct(have, of)).height(8.dp).clip(CircleShape).background(color))
		}
		Row(Modifier.width(96.dp), horizontalArrangement = Arrangement.End) {
			Text(value, color = Theme.colors.fg, style = Theme.text(13f, 600))
			if (target != null) Text(" / $target $unit", color = Theme.colors.muted, style = Theme.text(13f))
		}
	}
}

/** Today: is it enough – the ring with goal and training, macros and water, what is still to eat, today's workout. */
@Composable
fun FuelTodayPage(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val trainer = remember(version) { repo.train.trainer() }
	val totals = remember(trainer) { trainer.totals() }
	val t = remember(trainer) { trainer.targets }
	val day = remember(trainer) { trainer.today() }
	val kcal = totals["kcal"] ?: 0.0
	val protein = totals["protein"] ?: 0.0
	Screen {
		SubHead(tr("Today"), nav)
		Row(
			Modifier.padding(bottom = 10.dp).clip(CircleShape).background(if (t.trainingDay) Theme.colors.primarySoft else Theme.colors.surface2).padding(horizontal = 12.dp, vertical = 6.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
		) {
			Glyph(if (t.trainingDay) "dumbbell" else "sofa_outline", 15f, if (t.trainingDay) Theme.colors.primary else Theme.colors.muted)
			Text(
				if (t.trainingDay) tr("Training day · %s", tr(day.name).let { if (Lang.de) it else it.lowercase() }) else tr("Rest day"),
				color = if (t.trainingDay) Theme.colors.primary else Theme.colors.muted, style = Theme.text(12.5f, 600),
			)
		}
		Row(
			Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(14.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
		) {
			Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
				RingArc(pct(kcal, t.kcal), Theme.colors.primary, Modifier.size(104.dp), 9f)
				Column(horizontalAlignment = Alignment.CenterHorizontally) {
					Text(k(kcal), color = Theme.colors.fg, style = Theme.text(22f, 700))
					Text(t.kcal?.let { tr("of %s kcal", k(it.toDouble())) } ?: "kcal", color = Theme.colors.muted, style = Theme.text(11f))
				}
			}
			Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				val p = trainer.profile
				Column {
					Text(Fuel.goalLabel(p.goal), color = Theme.colors.muted, style = Theme.text(13f))
					Text(
						when {
							t.goal > 0 -> tr("+%d kcal over what you use", t.goal)
							t.goal < 0 -> tr("−%d kcal under what you use", -t.goal)
							else -> tr("What you use")
						},
						color = Theme.colors.fg, style = Theme.text(15f, 700),
					)
				}
				Column {
					Text(if (t.trainingDay) tr("Training today") else tr("No training today"), color = Theme.colors.muted, style = Theme.text(13f))
					if (t.trainingDay) Text("+${t.training} kcal", color = Theme.colors.fg, style = Theme.text(15f, 700))
				}
			}
		}
		if (t.kcal == null) Muted(tr("Weight, height and born in the profile give the target"), Modifier.padding(6.dp))
		Gap(10)
		Panel(tight = true, onClick = { nav.push(Page.Nutrients) }) {
			MacroBar(tr("Protein"), protein, t.protein, "g")
			MacroBar(tr("Carbs"), totals["carbs"] ?: 0.0, t.carbs, "g")
			MacroBar(tr("Fat"), totals["fat"] ?: 0.0, t.fat, "g")
			val water = repo.waterToday()
			val goal = t.water ?: repo.goal()
			MacroBar(tr("Water"), water.toDouble(), goal, "l", Theme.colors.blue, "%.1f".format(Locale.ROOT, water / 1000.0), "%.1f".format(Locale.ROOT, goal / 1000.0))
		}
		val (stillKcal, stillProtein) = Fuel.still(t, kcal, protein)
		if (t.kcal != null && (stillKcal > 0 || stillProtein > 0)) {
			val usual = remember(trainer) { Fuel.usual(repo.training.all(), System.currentTimeMillis(), 4, proteinFirst = stillProtein > 20) }
			Panel(tight = true) {
				Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Glyph("silverware_fork_knife", 18f, Theme.colors.muted)
					Text(tr("Still to eat"), color = Theme.colors.muted, style = Theme.text(13.5f))
					Text(tr("≈ %s kcal · %d g protein", k(stillKcal.toDouble()), stillProtein), color = Theme.colors.fg, style = Theme.text(13.5f, 700))
				}
				if (usual.isNotEmpty()) Row(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					for (o in usual) {
						val n = o["nutrients"]
						Column(
							Modifier.clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).clickable {
								val fields = (o.plain() as Map<String, Any?>).filterKeys { it in setOf("ref", "name", "grams", "portion", "factor", "nutrients") }
								repo.train.apply(Put(TRAINING, "ate:${System.currentTimeMillis()}", fields))
								repo.say(tr("Logged · %s", Food.label(o["name"].str, o["ref"].str.takeIf { it.isNotEmpty() }?.let { repo.food.get(it) })))
							}.padding(horizontal = 12.dp, vertical = 8.dp),
						) {
							Text(Food.label(o["name"].str, o["ref"].str.takeIf { it.isNotEmpty() }?.let { repo.food.get(it) }), color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1)
							Text("${Math.round(n["kcal"].num ?: 0.0)} · ${Math.round(n["protein"].num ?: 0.0)} g", color = Theme.colors.muted, style = Theme.text(11f))
						}
					}
				}
			}
		}
		if (!day.rest) Panel(tight = true) {
			Line("dumbbell", tr("Today's workout"), tr("%s · about %d min · eat 1–4 h before", tr(day.name), day.minutes), onClick = { nav.tab = TabId.Plan; nav.pop() }) {
				Glyph("chevron_right", 19f, Theme.colors.muted)
			}
		}
		Panel(tight = true) { Line("chart_bar", tr("This week"), "", onClick = { nav.push(Page.FuelWeek) }) { Glyph("chevron_right", 19f, Theme.colors.muted) } }
	}
}

/** This week: kcal and protein per day against the target (training days marked), then the goal down to the plan. */
@Composable
fun FuelWeekPage(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val trainer = remember(version) { repo.train.trainer() }
	val week = remember(trainer) { Fuel.week(trainer, Food.days(repo.training.all())) }
	val tree = remember(trainer) { tree(app, trainer) }
	Screen {
		SubHead(tr("This week"), nav)
		Panel(tight = true) {
			WeekBars(week, trainer)
			Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				for (l in listOf("▬ target", "bar: kcal", "dot: protein", "top line: training day")) Text(tr(l), color = Theme.colors.muted, style = Theme.text(11f))
			}
		}
		Label(tr("What it means"))
		Box(Modifier.fillMaxWidth()) {
			Box(Modifier.matchParentSize().padding(start = 7.dp, top = 14.dp, bottom = 22.dp)) { Box(Modifier.width(2.dp).fillMaxHeight().background(Theme.colors.surface3)) }
			Column(Modifier.padding(start = 18.dp)) {
				for (n in tree) {
					val dot = when {
						n.key == "goal" -> Theme.colors.fg
						n.warn -> Theme.colors.amber
						else -> Theme.colors.primary
					}
					Box(Modifier.padding(bottom = 8.dp).fillMaxWidth()) {
						Box(Modifier.offset(x = (-16).dp, y = 15.dp).size(10.dp).clip(CircleShape).background(dot))
						Column(
							Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface)
								.then(if (n.key == "goal") Modifier.clickable { nav.push(Page.Profile) } else Modifier).padding(horizontal = 12.dp, vertical = 10.dp),
						) {
							Row(verticalAlignment = Alignment.Top) {
								Text(n.title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f, 600))
								if (n.status != null) Text(tr(n.status), color = if (n.warn) Theme.colors.amber else Theme.colors.primary, style = Theme.text(11.5f, 700))
							}
							if (n.line.isNotEmpty()) Text(n.line, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(13f))
							if (n.means.isNotEmpty()) {
								Box(Modifier.padding(top = 6.dp, bottom = 6.dp).fillMaxWidth().height(1.dp).background(Theme.colors.surface3))
								for (m in n.means) Text("→ $m", color = Theme.colors.muted, style = Theme.text(12.5f))
							}
						}
					}
				}
			}
		}
	}
}

@Composable
private fun WeekBars(week: List<FuelDay>, trainer: Trainer) {
	val primary = Theme.colors.primary
	val amber = Theme.colors.amber
	val fg = Theme.colors.fg
	val muted = Theme.colors.muted
	val top = week.maxOf { maxOf(it.kcal ?: 0.0, (it.target.kcal ?: 0).toDouble()) }.coerceAtLeast(1.0) * 1.08
	Canvas(Modifier.padding(start = 10.dp, end = 10.dp, top = 12.dp).fillMaxWidth().height(86.dp)) {
		val gap = 7.dp.toPx()
		val w = (size.width - gap * 6) / 7
		val dot = 3.5.dp.toPx()
		val h = size.height - dot * 3
		week.forEachIndexed { i, d ->
			val x = i * (w + gap)
			val target = d.target.kcal?.toDouble()
			val kcal = d.kcal ?: 0.0
			val low = target != null && d.kcal != null && kcal < target * Optimizer.FOOD_OK
			val bar = (kcal / top * h).toFloat()
			if (d.kcal != null) {
				drawRoundRect(if (low) amber else primary, Offset(x, size.height - bar), Size(w, bar), CornerRadius(6.dp.toPx(), 6.dp.toPx()))
				if (d.training) drawRect(fg, Offset(x, size.height - bar), Size(w, 3.dp.toPx()))
			} else if (d.training) drawRect(fg.copy(alpha = 0.4f), Offset(x, size.height - 3.dp.toPx()), Size(w, 3.dp.toPx()))
			if (target != null) {
				val y = (size.height - target / top * h).toFloat()
				drawLine(muted, Offset(x - 2, y), Offset(x + w + 2, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f)))
			}
			val pt = d.target.protein
			if (d.protein != null && pt != null) {
				val lowP = d.protein < pt * Optimizer.PROTEIN_OK
				drawCircle(if (lowP) amber else primary, dot, Offset(x + w / 2, size.height - bar - dot * 2))
			}
		}
	}
	Row(Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
		for (d in week) Text(
			d.date.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale).take(2), Modifier.weight(1f),
			color = if (d.date == trainer.today) Theme.colors.fg else Theme.colors.muted, style = Theme.text(10.5f), textAlign = TextAlign.Center,
		)
	}
}

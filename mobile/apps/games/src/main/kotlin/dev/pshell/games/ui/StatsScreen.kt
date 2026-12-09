package dev.pshell.games.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.games.App
import dev.pshell.games.data.Format
import dev.pshell.games.data.Stats
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import java.time.Instant
import java.time.ZoneId

/** Screen 4: play time of every PC – today, the week a bar a day, what was played most. */
@Composable
fun StatsScreen(app: App, nav: Nav) {
	val library by app.repo.library.collectAsState()
	var back by rememberSaveable { mutableIntStateOf(0) }
	val zone = ZoneId.systemDefault()
	val now = System.currentTimeMillis() / 1000
	val week = Stats.week(library.games, now, zone, back)
	val today = Stats.day(library.games, Instant.ofEpochSecond(now).atZone(zone).toLocalDate(), zone)
	val top = week.days.maxOrNull()?.coerceAtLeast(1) ?: 1

	Body({ app.repo.refresh() }) {
		Head("Stats") { Pill(if (back == 0) "This week" else "Last week", false) { back = 1 - back } }
		Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Big(Format.duration(today), "Today", Modifier.weight(1f))
			Big(Format.duration(week.total), if (back == 0) "This week" else "Last week", Modifier.weight(1f))
		}
		Card {
			Row(Modifier.fillMaxWidth().height(130.dp).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
				week.days.forEachIndexed { index, seconds ->
					Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
						val fill = seconds.toFloat() / top
						Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
							if (fill > 0f) Box(
								Modifier.fillMaxWidth().fillMaxHeight(fill.coerceIn(0.02f, 1f)).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
									.alpha(0.85f).background(if (index == week.today) Theme.colors.amber else Theme.colors.primary),
							)
						}
						Text(Format.weekday(week.start.plusDays(index.toLong())), Modifier.padding(top = 6.dp), color = Theme.colors.muted, style = Theme.text(10.5f))
					}
				}
			}
		}
		Label("Most played")
		if (week.most.isEmpty()) Quiet("Nothing played")
		else Card(tight = true) {
			val most = week.most.first().seconds.coerceAtLeast(1)
			for (played in week.most.take(6)) Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { nav.push(Page.Game(played.game.key)) }.padding(horizontal = 10.dp, vertical = 11.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Cover(app, played.game, Modifier.size(42.dp), radius = 14.dp, name = false)
				Column(Modifier.weight(1f)) {
					Text(played.game.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
					Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						Bar(played.seconds.toFloat() / most, Modifier.width(80.dp))
						Text(Format.duration(played.seconds), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
					}
				}
			}
		}
	}
}

/** `.big2 div` */
@Composable
private fun Big(value: String, label: String, modifier: Modifier) {
	Column(modifier.clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(14.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(26f, 700, (-0.6).sp), maxLines = 1)
		Text(label, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
	}
}

package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.ComponentName
import android.net.Uri
import android.service.notification.Condition
import android.service.notification.ZenPolicy
import android.util.Log
import dev.pshell.core.App
import dev.pshell.core.MainActivity
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import dev.pshell.lib.core.As

/**
 * Where notifications ring: on the PC while the user sits at it, on the
 * phone while it is in hand, on the watch while neither. So the phone keeps
 * quiet (a do-not-disturb rule of its own; calls and alarms still ring, the
 * notifications stay in the shade) while nobody holds it and the user sits
 * at a PC, or the watch gets the notifications. pshell-core decides that
 * for all of the member's devices (docs/core.md "Presence"): the phone tells
 * it whether it is in hand, and hears `quiet` back over the presence socket.
 * While core is out of reach the PCs' word over the link stands in (their
 * `notifications` topic, core/phone/NotificationsTopic.qml: `away`, `watch`).
 */
object QuietRule {
	/** the phone counts as in hand this long after it was put away (as Away.kt) */
	const val GRACE_MS = 30_000L

	/** A linked PC: its `notifications` topic ([mode], [away] null: not heard) and its lock. */
	data class Pc(val mode: String, val away: Boolean?, val watch: Boolean, val locked: Boolean)

	/** in hand, or put away less than [GRACE_MS] ago */
	fun inHand(inUse: Boolean, since: Long, now: Long): Boolean = inUse || now - since < GRACE_MS

	/** core's word ([core]: its `quiet`, null while not heard) before the PCs' over the link. */
	fun decide(inUse: Boolean, since: Long, core: Boolean?, pcs: Collection<Pc>, now: Long): Boolean {
		if (inHand(inUse, since, now)) return false
		return core ?: quiet(inUse, since, pcs, now)
	}

	fun quiet(inUse: Boolean, since: Long, pcs: Collection<Pc>, now: Long): Boolean {
		if (inHand(inUse, since, now)) return false
		val heard = pcs.filter { it.away != null }
		if (heard.isEmpty()) return false
		// at a PC: its notifications and the phone's show there ("always": the user wants them here too)
		if (heard.any { it.away == false && !it.locked && it.mode != "always" }) return true
		// at none: the watch has them
		return heard.any { it.watch }
	}
}

class Quiet(
	private val app: App,
	private val scope: CoroutineScope,
	private val use: StateFlow<Pair<Boolean, Long>>,
	private val core: StateFlow<JsonElement?>,
	private val open: StateFlow<Boolean>,
) {
	private val manager = app.getSystemService(NotificationManager::class.java)
	private val condition: Uri = Uri.Builder().scheme(Condition.SCHEME).authority(app.packageName).appendPath("quiet").build()
	private var job: Job? = null

	@OptIn(ExperimentalCoroutinesApi::class)
	fun start() {
		if (job?.isActive == true) return
		job = scope.launch {
			val pcs = app.links.views.flatMapLatest { views ->
				val links = views.filterValues { it.linked }.keys.mapNotNull { app.links.link(it) }
				if (links.isEmpty()) flowOf(emptyList())
				else combine(links.map { link ->
					combine(link.topic("notifications"), link.topic("session")) { said, session ->
						QuietRule.Pc(said["mode"].str.ifEmpty { "away" }, if (said == null) null else said["away"].bool, said["watch"].bool, session["locked"].bool)
					}
				}) { it.toList() }
			}
			// the grace after the phone was put away runs out by itself
			val clock = use.transformLatest { (inUse, since) ->
				emit(Unit)
				val left = since + QuietRule.GRACE_MS - System.currentTimeMillis()
				if (!inUse && left > 0) {
					delay(left + 500)
					emit(Unit)
				}
			}
			// core hears whether the phone is in hand: on every change, once the socket is up, and every minute while in hand
			launch {
				combine(use, open) { state, up -> state to up }.collectLatest { (state, up) ->
					if (!up) return@collectLatest
					while (true) {
						tell(state.first, state.second)
						if (!state.first) break
						delay(60_000)
					}
				}
			}
			val said = core.map { if (it == null) null else it["quiet"].bool }
			combine(pcs, use, clock, said) { list, (inUse, since), _, word -> QuietRule.decide(inUse, since, word, list, System.currentTimeMillis()) }
				.distinctUntilChanged()
				.collect { set(it) }
		}
	}

	private suspend fun tell(inUse: Boolean, since: Long) {
		runCatching {
			app.core.call("PUT", "/api/presence/self", JsonObject(mapOf("here" to JsonPrimitive(inUse), "since" to JsonPrimitive(since))), As.Device)
		}.onFailure { Log.w("pshell", "presence: $it") }
	}

	fun stop() {
		job?.cancel()
		job = null
		set(false)
	}

	private fun rule(): String? {
		manager.automaticZenRules.entries.firstOrNull { it.value.conditionId == condition }?.let { return it.key }
		val policy = ZenPolicy.Builder()
			.allowCalls(ZenPolicy.PEOPLE_TYPE_ANYONE)
			.allowRepeatCallers(true)
			.allowAlarms(true)
			.allowMedia(true)
			.allowSystem(false)
			.allowMessages(ZenPolicy.PEOPLE_TYPE_NONE)
			.allowConversations(ZenPolicy.CONVERSATION_SENDERS_NONE)
			.allowEvents(false)
			.allowReminders(false)
			.showPeeking(false)
			.showFullScreenIntent(false)
			.showLights(false)
			.showInAmbientDisplay(false)
			.showInNotificationList(true)
			.showStatusBarIcons(true)
			.showBadges(true)
			.build()
		val rule = AutomaticZenRule(
			tr("PC or watch"), null, ComponentName(app, MainActivity::class.java), condition, policy,
			NotificationManager.INTERRUPTION_FILTER_PRIORITY, true,
		)
		return manager.addAutomaticZenRule(rule)
	}

	private fun set(on: Boolean) {
		runCatching {
			val id = rule() ?: return
			manager.setAutomaticZenRuleState(id, Condition(condition, if (on) tr("Quiet") else "", if (on) Condition.STATE_TRUE else Condition.STATE_FALSE))
		}.onFailure { Log.w("pshell", "quiet rule: $it") }
	}
}

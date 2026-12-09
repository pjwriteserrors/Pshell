package dev.pshell.smarthome.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * At most one value per [interval] ms, the newest wins: the first goes out at
 * once, what comes while the gate is shut is merged into what waits and goes
 * when it opens. Pure (the time is given), so the tests drive it.
 */
class Gate<T>(private val interval: Long, private val merge: (T, T) -> T = { _, newer -> newer }) {
	private var last = Long.MIN_VALUE / 2
	private var pending: T? = null

	/** → the value to send now, or null when it waits for [nextAt] */
	@Synchronized
	fun offer(value: T, now: Long): T? {
		val waiting = pending
		if (waiting == null && now - last >= interval) {
			last = now
			return value
		}
		pending = if (waiting == null) value else merge(waiting, value)
		return null
	}

	/** → what waits, once its time has come */
	@Synchronized
	fun due(now: Long): T? {
		val waiting = pending ?: return null
		if (now - last < interval) return null
		pending = null
		last = now
		return waiting
	}

	@Synchronized
	fun nextAt(): Long? = pending?.let { last + interval }

	@Synchronized
	fun clear() {
		pending = null
	}
}

/** [Gate] on a coroutine scope: [offer] sends now or a little later, never more often than [interval]. */
class Throttle<T>(
	private val scope: CoroutineScope,
	interval: Long,
	merge: (T, T) -> T,
	private val clock: () -> Long = System::currentTimeMillis,
	private val send: suspend (T) -> Unit,
) {
	private val gate = Gate(interval, merge)
	private var timer: Job? = null

	fun offer(value: T) {
		val now = gate.offer(value, clock())
		if (now != null) {
			scope.launch { send(now) }
			return
		}
		if (timer?.isActive == true) return
		timer = scope.launch {
			while (true) {
				val at = gate.nextAt() ?: return@launch
				delay((at - clock()).coerceAtLeast(0))
				gate.due(clock())?.let { send(it) }
			}
		}
	}

	fun cancel() {
		timer?.cancel()
		gate.clear()
	}
}

/**
 * Two WLED state changes as one: the newer one's keys win, segments are
 * merged by their id (a brightness drag and a colour pick in the same 30 ms
 * both arrive).
 */
fun mergeState(older: JsonObject, newer: JsonObject): JsonObject {
	val out = LinkedHashMap<String, JsonElement>(older)
	for ((key, value) in newer) {
		val before = out[key]
		out[key] = if (key == "seg" && before != null) mergeSegments(before, value) else value
	}
	return JsonObject(out)
}

private fun segList(json: JsonElement): List<JsonObject> = when (json) {
	is JsonArray -> json.mapNotNull { it as? JsonObject }
	is JsonObject -> listOf(json)
	else -> emptyList()
}

private fun segId(seg: JsonObject): Int = (seg["id"] as? JsonPrimitive)?.intOrNull ?: 0

private fun mergeSegments(older: JsonElement, newer: JsonElement): JsonElement {
	val byId = LinkedHashMap<Int, JsonObject>()
	for (seg in segList(older)) byId[segId(seg)] = seg
	for (seg in segList(newer)) byId[segId(seg)] = JsonObject(byId[segId(seg)].orEmpty() + seg)
	return JsonArray(byId.values.toList())
}

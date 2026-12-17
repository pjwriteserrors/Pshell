package dev.pshell.core.convert

import android.content.Context
import dev.pshell.core.App
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * netcore's search answers conversions (docs/mockups/redesign/structure-media.html,
 * "Convert → netcore"): units offline, money at the rates a linked PC gave,
 * kept here for when no PC is there.
 */
class Converter(private val app: App) {
	private val prefs = app.getSharedPreferences("convert", Context.MODE_PRIVATE)
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private var asking: Job? = null

	/** the last table of rates, null until a PC gave one */
	val rates = MutableStateFlow(load())

	fun convert(query: String): Convert.Result = Convert.convert(query, rates.value?.rates)

	private fun load(): Rates? = runCatching {
		val json = parseJson(prefs.getString("rates", null) ?: return null)
		ConvertView.rates(json)?.copy(at = ((json as JsonObject)["at"] as? JsonPrimitive)?.longOrNull ?: 0L)
	}.getOrNull()

	/** Fresh rates from a linked PC: not when the table is of today, no more than once an hour. */
	fun refreshRates(force: Boolean = false) {
		val have = rates.value
		val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
		if (!force && have != null && (have.date == today || System.currentTimeMillis() - have.at < 3_600_000)) return
		if (asking?.isActive == true) return
		asking = scope.launch {
			val linked = app.links.peers.value.mapNotNull { app.links.link(it.device) }.filter { it.linked }
			for (link in linked) {
				val got = try {
					ConvertView.rates(link.call("convert", "rates", JsonObject(emptyMap()), 30))
				} catch (error: LinkError) {
					// a shell from before `rates`: what one euro is in every listed currency
					if (error.code == "unknown-action") runCatching {
						ConvertView.fromRows(link.call("convert", "convert", JsonObject(mapOf("query" to JsonPrimitive("1 eur"))), 30))
					}.getOrNull() else null
				} catch (error: kotlinx.coroutines.CancellationException) {
					throw error
				} catch (error: Exception) {
					null
				} ?: continue
				rates.value = got
				val table = JsonObject(got.rates.mapValues { JsonPrimitive(it.value) })
				prefs.edit().putString("rates", JsonObject(mapOf("date" to JsonPrimitive(got.date), "at" to JsonPrimitive(got.at), "rates" to table)).toString()).apply()
				return@launch
			}
		}
	}
}

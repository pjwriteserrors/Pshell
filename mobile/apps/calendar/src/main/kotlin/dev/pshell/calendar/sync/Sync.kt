package dev.pshell.calendar.sync

import dev.pshell.lib.ui.tr
import android.accounts.Account
import android.app.Service
import android.content.AbstractThreadedSyncAdapter
import android.content.ContentProviderClient
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.SyncResult
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import dev.pshell.calendar.App
import dev.pshell.calendar.data.CalendarInfo
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId

/** Android's sync of the account [PhoneCalendar.account]: [Sync] for each run. */
class SyncAdapter(context: Context) : AbstractThreadedSyncAdapter(context, true, false) {
	override fun onPerformSync(account: Account, extras: Bundle, authority: String, provider: ContentProviderClient, result: SyncResult) {
		val app = context.applicationContext as App
		if (!PhoneCalendar.enabled(app)) return
		try {
			runBlocking { Sync(app, provider, account, result).run() }
		} catch (error: ApiError) {
			if (error.status == 0) result.stats.numIoExceptions++ else result.stats.numAuthExceptions++
		} catch (error: Exception) {
			android.util.Log.w("calendar-sync", "sync failed", error)
			result.stats.numParseExceptions++
		}
	}
}

class SyncService : Service() {
	override fun onBind(intent: Intent?): IBinder? = adapter.syncAdapterBinder

	private val adapter by lazy { SyncAdapter(applicationContext) }
}

/**
 * One run: the Baikal calendars the app shows (without the ones DAVx5 already
 * brings) as calendars of the account; what was changed on the phone goes to
 * core first (`POST|DELETE /api/calendar/event`), then core's events come
 * back as series (`GET /api/calendar/objects`), only those whose etag moved.
 */
class Sync(private val app: App, private val provider: ContentProviderClient, private val account: Account, private val result: SyncResult) {
	private val api get() = app.core.api

	private fun Uri.asAdapter(): Uri = buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
		.appendQueryParameter(Calendars.ACCOUNT_NAME, account.name).appendQueryParameter(Calendars.ACCOUNT_TYPE, account.type).build()

	private fun events() = Events.CONTENT_URI.asAdapter()

	private fun event(id: Long) = ContentUris.withAppendedId(Events.CONTENT_URI, id).asAdapter()

	suspend fun run() {
		app.core.connect()
		withTimeoutOrNull(15_000) { app.core.where.first { it.base != null } } ?: throw ApiError(0, "offline", tr("Server not reachable"))
		val answer = api.call("GET", "/api/calendar/calendars")
		if (answer["need"].str == "password") return
		val all = CalendarInfo.list(answer)
		val davx5 = PhoneCalendar.davx5(app)
		val skipped = all.filter { PhoneEvents.davx5Has(it.href, davx5) }
		val hidden = app.repo.hidden.value
		val wanted = all.filter { "cal:" + it.href !in hidden && it !in skipped }
		app.repo.phoneSkipped.value = skipped.map { it.name }

		val local = calendars()
		for ((href, id) in local) if (wanted.none { it.href == href }) {
			provider.delete(ContentUris.withAppendedId(Calendars.CONTENT_URI, id).asAdapter(), null, null)
			result.stats.numDeletes++
		}
		for (info in wanted) {
			val values = values(PhoneEvents.calendar(info, account.name, account.type, ZoneId.systemDefault()))
			val id = local[info.href]?.also { provider.update(ContentUris.withAppendedId(Calendars.CONTENT_URI, it).asAdapter(), values, null, null) }
				?: ContentUris.parseId(provider.insert(Calendars.CONTENT_URI.asAdapter(), values) ?: continue)
			var objects = objects(info.href)
			val zone = runCatching { ZoneId.of(objects["zone"].str) }.getOrDefault(ZoneId.systemDefault())
			if (!info.readOnly && upload(info, id, zone)) objects = objects(info.href)
			download(objects, id, zone)
		}
	}

	private suspend fun objects(href: String): JsonElement =
		api.call("GET", "/api/calendar/objects?calendar=" + URLEncoder.encode(href, "UTF-8") + "&since=" + LocalDate.now().minusYears(1))

	private fun calendars(): Map<String, Long> = provider.query(
		Calendars.CONTENT_URI.asAdapter(), arrayOf(Calendars._ID, Calendars._SYNC_ID),
		"${Calendars.ACCOUNT_NAME}=? AND ${Calendars.ACCOUNT_TYPE}=?", arrayOf(account.name, account.type), null,
	)?.use { c -> buildMap { while (c.moveToNext()) put(c.getString(1).orEmpty(), c.getLong(0)) } }.orEmpty()

	// ── phone → core ───────────────────────────────────────────────────────
	private val columns = arrayOf(
		Events._ID, Events._SYNC_ID, Events.SYNC_DATA1, Events.DELETED, Events.ORIGINAL_SYNC_ID, Events.ORIGINAL_INSTANCE_TIME, Events.STATUS,
		Events.TITLE, Events.EVENT_LOCATION, Events.DESCRIPTION, Events.ALL_DAY, Events.DTSTART, Events.DTEND, Events.DURATION, Events.RRULE, Events.EXDATE,
	)

	private fun rows(selection: String, args: Array<String>): List<Map<String, Any?>> =
		provider.query(events(), columns, selection, args, null)?.use { c -> buildList { while (c.moveToNext()) add(row(c)) } }.orEmpty()

	private fun reminders(event: Long): List<Int> = provider.query(
		Reminders.CONTENT_URI.asAdapter(), arrayOf(Reminders.MINUTES), "${Reminders.EVENT_ID}=?", arrayOf(event.toString()), null,
	)?.use { c -> buildList { while (c.moveToNext()) add(c.getInt(0)) } }.orEmpty()

	/** → whether anything went to core */
	private suspend fun upload(info: CalendarInfo, calendar: Long, zone: ZoneId): Boolean {
		val dirty = rows("${Events.CALENDAR_ID}=? AND ${Events.DIRTY}=1", arrayOf(calendar.toString()))
		var sent = false
		for (row in dirty.sortedBy { if (it[Events.ORIGINAL_SYNC_ID] != null) 1 else 0 }) {
			val id = (row[Events._ID] as Number).toLong()
			val href = row[Events._SYNC_ID] as? String
			val original = row[Events.ORIGINAL_SYNC_ID] as? String
			val deleted = (row[Events.DELETED] as? Number)?.toInt() == 1
			try {
				when {
					// one repetition: deleted becomes an EXDATE of the series; a changed one core cannot keep, the series comes back
					original != null -> {
						val cancelled = deleted || (row[Events.STATUS] as? Number)?.toInt() == Events.STATUS_CANCELED
						val master = rows("${Events.CALENDAR_ID}=? AND ${Events._SYNC_ID}=?", arrayOf(calendar.toString(), original)).firstOrNull()
						val at = (row[Events.ORIGINAL_INSTANCE_TIME] as? Number)?.toLong()
						if (cancelled && master != null && at != null) {
							val masterId = (master[Events._ID] as Number).toLong()
							save(PhoneEvents.toCore(master, reminders(masterId), zone, listOf(at)) + mapOf("href" to JsonPrimitive(original), "etag" to JsonPrimitive((master[Events.SYNC_DATA1] as? String).orEmpty())))
						}
						provider.delete(event(id), null, null)
						master?.let { forget((it[Events._ID] as Number).toLong()) }
					}
					deleted -> {
						if (href != null) remove(href, (row[Events.SYNC_DATA1] as? String).orEmpty())
						provider.delete(event(id), null, null)
					}
					href == null -> {
						val made = save(PhoneEvents.toCore(row, reminders(id), zone) + ("calendar" to JsonPrimitive(info.href)))
						provider.update(event(id), ContentValues().apply {
							put(Events._SYNC_ID, made)
							put(Events.SYNC_DATA1, "")
							put(Events.DIRTY, 0)
						}, null, null)
					}
					else -> {
						save(PhoneEvents.toCore(row, reminders(id), zone) + mapOf("href" to JsonPrimitive(href), "etag" to JsonPrimitive((row[Events.SYNC_DATA1] as? String).orEmpty())))
						forget(id)
					}
				}
				sent = true
				result.stats.numEntries++
			} catch (error: ApiError) {
				// changed elsewhere, gone or refused: core's version wins
				if (error.status !in listOf(400, 403, 404, 409)) throw error
				if (deleted || original != null || (error.status == 404 && href != null)) provider.delete(event(id), null, null) else forget(id)
				result.stats.numSkippedEntries++
				sent = true
			}
		}
		return sent
	}

	/** not dirty and fetched again on the next look at core */
	private fun forget(id: Long) {
		provider.update(event(id), ContentValues().apply {
			put(Events.DIRTY, 0)
			put(Events.SYNC_DATA1, "")
		}, null, null)
	}

	private suspend fun save(fields: Map<String, JsonElement>): String =
		api.call("POST", "/api/calendar/event", JsonObject(fields))["href"].str

	private suspend fun remove(href: String, etag: String) {
		api.call("DELETE", "/api/calendar/event?href=" + URLEncoder.encode(href, "UTF-8") + "&etag=" + URLEncoder.encode(etag, "UTF-8"))
	}

	// ── core → phone ───────────────────────────────────────────────────────
	private fun download(objects: JsonElement, calendar: Long, zone: ZoneId) {
		data class Mine(val id: Long, val etag: String, val dirty: Boolean)
		val local = HashMap<String, Mine>()
		val orphans = ArrayList<Long>()
		provider.query(events(), arrayOf(Events._ID, Events._SYNC_ID, Events.SYNC_DATA1, Events.DIRTY),
			"${Events.CALENDAR_ID}=? AND ${Events.ORIGINAL_SYNC_ID} IS NULL", arrayOf(calendar.toString()), null)?.use { c ->
			while (c.moveToNext()) {
				val href = c.getString(1)
				val dirty = c.getInt(3) == 1
				if (href == null) {
					if (!dirty) orphans += c.getLong(0)
				} else local[href] = Mine(c.getLong(0), c.getString(2).orEmpty(), dirty)
			}
		}
		val seen = HashSet<String>()
		for (json in objects["objects"].list) {
			val mapped = PhoneEvents.fromCore(json, zone, calendar) ?: continue
			seen += mapped.href
			val mine = local[mapped.href]
			if (mine != null && (mine.dirty || mine.etag == mapped.etag)) continue
			val id = if (mine != null) {
				provider.update(event(mine.id), values(mapped.master.values), null, null)
				clearChildren(mine.id)
				result.stats.numUpdates++
				mine.id
			} else {
				result.stats.numInserts++
				ContentUris.parseId(provider.insert(events(), values(mapped.master.values)) ?: continue)
			}
			children(id, mapped.master)
			provider.delete(events(), "${Events.ORIGINAL_SYNC_ID}=? AND ${Events.CALENDAR_ID}=?", arrayOf(mapped.href, calendar.toString()))
			for (exception in mapped.exceptions) {
				val made = provider.insert(events(), values(exception.values)) ?: continue
				children(ContentUris.parseId(made), exception)
			}
		}
		for ((href, mine) in local) if (href !in seen && !mine.dirty) {
			provider.delete(events(), "${Events.ORIGINAL_SYNC_ID}=? AND ${Events.CALENDAR_ID}=?", arrayOf(href, calendar.toString()))
			provider.delete(event(mine.id), null, null)
			result.stats.numDeletes++
		}
		for (id in orphans) provider.delete(event(id), null, null)
	}

	private fun clearChildren(id: Long) {
		provider.delete(Reminders.CONTENT_URI.asAdapter(), "${Reminders.EVENT_ID}=?", arrayOf(id.toString()))
		provider.delete(Attendees.CONTENT_URI.asAdapter(), "${Attendees.EVENT_ID}=?", arrayOf(id.toString()))
	}

	private fun children(id: Long, row: PhoneEvents.Row) {
		for (minutes in row.reminders) provider.insert(Reminders.CONTENT_URI.asAdapter(), ContentValues().apply {
			put(Reminders.EVENT_ID, id)
			put(Reminders.MINUTES, minutes)
			put(Reminders.METHOD, Reminders.METHOD_ALERT)
		})
		for (guest in row.guests) provider.insert(Attendees.CONTENT_URI.asAdapter(), values(guest + (Attendees.EVENT_ID to id)))
	}

	companion object {
		fun values(map: Map<String, Any?>) = ContentValues().apply {
			for ((key, value) in map) when (value) {
				null -> putNull(key)
				is Int -> put(key, value)
				is Long -> put(key, value)
				is Boolean -> put(key, value)
				is String -> put(key, value)
				else -> put(key, value.toString())
			}
		}

		fun row(c: Cursor): Map<String, Any?> = buildMap {
			for (i in 0 until c.columnCount) put(c.getColumnName(i), when (c.getType(i)) {
				Cursor.FIELD_TYPE_NULL -> null
				Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
				Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
				else -> c.getString(i)
			})
		}
	}
}

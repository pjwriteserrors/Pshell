package dev.pshell.calendar.sync

import dev.pshell.lib.ui.tr
import android.accounts.Account
import android.app.Service
import android.content.AbstractThreadedSyncAdapter
import android.content.ContentProviderClient
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.SyncResult
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.provider.ContactsContract
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Contact
import dev.pshell.calendar.data.ContactForm
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLEncoder

/** Android's contacts sync of the account [PhoneCalendar.account]: [ContactsSync] for each run. */
class ContactsSyncAdapter(context: Context) : AbstractThreadedSyncAdapter(context, true, false) {
	override fun onPerformSync(account: Account, extras: Bundle, authority: String, provider: ContentProviderClient, result: SyncResult) {
		val app = context.applicationContext as App
		if (!PhoneContacts.enabled(app)) return
		try {
			runBlocking { ContactsSync(app, provider, account, result).run() }
		} catch (error: ApiError) {
			if (error.status == 0) result.stats.numIoExceptions++ else result.stats.numAuthExceptions++
		} catch (error: Exception) {
			android.util.Log.w("contacts-sync", "sync failed", error)
			result.stats.numParseExceptions++
		}
	}
}

class ContactsSyncService : Service() {
	override fun onBind(intent: Intent?): IBinder? = adapter.syncAdapterBinder

	private val adapter by lazy { ContactsSyncAdapter(applicationContext) }
}

/**
 * One run: what was changed on the phone goes to core first (`POST|PATCH|
 * DELETE /api/contacts`, only the changed fields), then core's contacts come
 * back, only those whose etag moved. A raw contact keeps the vCard UID in
 * SOURCE_ID and the card's etag in SYNC1; on a conflict core's card wins.
 */
class ContactsSync(private val app: App, private val provider: ContentProviderClient, private val account: Account, private val result: SyncResult) {
	private val api get() = app.core.api

	private fun Uri.asAdapter(): Uri = buildUpon().appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true")
		.appendQueryParameter(RawContacts.ACCOUNT_NAME, account.name).appendQueryParameter(RawContacts.ACCOUNT_TYPE, account.type).build()

	private fun raw(id: Long) = ContentUris.withAppendedId(RawContacts.CONTENT_URI, id).asAdapter()

	private data class Mine(val id: Long, val uid: String?, val etag: String, val dirty: Boolean, val deleted: Boolean)

	private fun mine(): List<Mine> = provider.query(
		RawContacts.CONTENT_URI.asAdapter(), arrayOf(RawContacts._ID, RawContacts.SOURCE_ID, RawContacts.SYNC1, RawContacts.DIRTY, RawContacts.DELETED),
		"${RawContacts.ACCOUNT_NAME}=? AND ${RawContacts.ACCOUNT_TYPE}=?", arrayOf(account.name, account.type), null,
	)?.use { c -> buildList { while (c.moveToNext()) add(Mine(c.getLong(0), c.getString(1), c.getString(2).orEmpty(), c.getInt(3) == 1, c.getInt(4) == 1)) } }.orEmpty()

	private suspend fun contacts(): List<Contact> = Contact.list(api.call("GET", "/api/contacts"))

	suspend fun run() {
		app.core.connect()
		withTimeoutOrNull(15_000) { app.core.where.first { it.base != null } } ?: throw ApiError(0, "offline", tr("Server not reachable"))
		var server = contacts()
		if (upload(server)) server = contacts()
		val twice = PhoneContacts.davx5Has(server, PhoneContacts.davx5Ids(app))
		app.repo.contactsSkipped.value = twice
		if (twice) {
			// DAVx5 brings them: none of ours, so nothing shows twice
			provider.delete(RawContacts.CONTENT_URI.asAdapter(), "${RawContacts.ACCOUNT_NAME}=? AND ${RawContacts.ACCOUNT_TYPE}=?", arrayOf(account.name, account.type))
			return
		}
		download(server)
	}

	// ── phone → core ───────────────────────────────────────────────────────
	/** → whether anything went to core */
	private suspend fun upload(server: List<Contact>): Boolean {
		var sent = false
		val byUid = server.associateBy { it.uid }
		for (row in mine().filter { it.dirty || it.deleted }) {
			try {
				when {
					row.deleted -> {
						if (row.uid != null) api.call("DELETE", "/api/contacts/" + enc(row.uid) + "?etag=" + enc(row.etag))
						provider.delete(raw(row.id), null, null)
					}
					row.uid == null -> {
						val form = ContactRows.form(data(provider::query, row.id))
						if (form.valid) {
							val made = api.call("POST", "/api/contacts", form.json())
							mark(row.id, made["uid"].str, made["etag"].str)
						} else mark(row.id, null, "")
					}
					else -> {
						val original = byUid[row.uid]
						if (original == null) {
							provider.delete(raw(row.id), null, null)       // gone in Baikal: core wins
							continue
						}
						val fields = ContactRows.form(data(provider::query, row.id)).json(ContactForm.of(original))
						if (fields.isEmpty()) mark(row.id, row.uid, row.etag)
						else {
							val changed = api.call("PATCH", "/api/contacts/" + enc(row.uid), JsonObject(fields + ("etag" to JsonPrimitive(row.etag))))
							mark(row.id, row.uid, changed["etag"].str)
						}
					}
				}
				sent = true
				result.stats.numEntries++
			} catch (error: ApiError) {
				// changed elsewhere, gone or refused: core's card wins, it comes again below
				if (error.status !in listOf(400, 404, 409)) throw error
				if (row.deleted || error.status == 404) provider.delete(raw(row.id), null, null) else mark(row.id, row.uid, "")
				result.stats.numSkippedEntries++
				sent = true
			}
		}
		return sent
	}

	private fun mark(id: Long, uid: String?, etag: String) {
		provider.update(raw(id), android.content.ContentValues().apply {
			if (uid != null) put(RawContacts.SOURCE_ID, uid)
			put(RawContacts.SYNC1, etag)
			put(RawContacts.DIRTY, 0)
		}, null, null)
	}

	// ── core → phone ───────────────────────────────────────────────────────
	private fun download(server: List<Contact>) {
		val local = mine().filter { !it.deleted && it.uid != null }.associateBy { it.uid!! }
		val ops = ArrayList<ContentProviderOperation>()
		for (contact in server) {
			val have = local[contact.uid]
			if (have != null && (have.dirty || (contact.etag.isNotEmpty() && have.etag == contact.etag))) continue
			val start = ops.size
			if (have == null) {
				ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI.asAdapter())
					.withValue(RawContacts.ACCOUNT_NAME, account.name).withValue(RawContacts.ACCOUNT_TYPE, account.type)
					.withValue(RawContacts.SOURCE_ID, contact.uid).withValue(RawContacts.SYNC1, contact.etag).build()
				result.stats.numInserts++
			} else {
				ops += ContentProviderOperation.newUpdate(raw(have.id)).withValue(RawContacts.SYNC1, contact.etag).build()
				val marks = ContactRows.kinds.joinToString(",") { "?" }
				ops += ContentProviderOperation.newDelete(Data.CONTENT_URI.asAdapter())
					.withSelection("${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE} IN ($marks)", arrayOf(have.id.toString()) + ContactRows.kinds).build()
				result.stats.numUpdates++
			}
			for (row in ContactRows.rows(contact)) {
				val op = ContentProviderOperation.newInsert(Data.CONTENT_URI.asAdapter()).withValue(Data.MIMETYPE, row.mime)
				if (have == null) op.withValueBackReference(Data.RAW_CONTACT_ID, start) else op.withValue(Data.RAW_CONTACT_ID, have.id)
				for ((key, value) in row.values) op.withValue(key, value)
				ops += op.build()
			}
			if (ops.size > 300) flush(ops)
		}
		flush(ops)
		val uids = server.map { it.uid }.toSet()
		for ((uid, have) in local) if (uid !in uids && !have.dirty) {
			provider.delete(raw(have.id), null, null)
			result.stats.numDeletes++
		}
	}

	private fun flush(ops: ArrayList<ContentProviderOperation>) {
		if (ops.isNotEmpty()) provider.applyBatch(ops)
		ops.clear()
	}

	private fun enc(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

	companion object {
		private val columns = arrayOf(Data.MIMETYPE) + (1..15).map { "data$it" }

		/** a raw contact's data rows (the kinds [ContactRows] knows) */
		fun data(query: (Uri, Array<String>?, String?, Array<String>?, String?) -> Cursor?, id: Long): List<ContactRows.Row> =
			query(Data.CONTENT_URI, columns, "${Data.RAW_CONTACT_ID}=?", arrayOf(id.toString()), null)?.use { c ->
				buildList {
					while (c.moveToNext()) {
						val mime = c.getString(0) ?: continue
						if (mime !in ContactRows.kinds) continue
						add(ContactRows.Row(mime, buildMap { for (i in 1 until c.columnCount) put(c.getColumnName(i), c.getString(i)) }))
					}
				}
			}.orEmpty()
	}
}

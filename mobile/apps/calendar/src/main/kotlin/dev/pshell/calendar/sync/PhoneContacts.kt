package dev.pshell.calendar.sync

import android.Manifest
import android.accounts.AccountManager
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.ContactsContract.RawContacts
import dev.pshell.calendar.data.Contact
import dev.pshell.calendar.data.ContactForm

/**
 * Baikal's contacts in Android's contacts storage (docs/calendar-app.md
 * "Without DAVx5"): the raw contacts of the account [PhoneCalendar.account],
 * kept by [ContactsSync] in both directions. Off until the member turns it on
 * in the calendars menu (the contacts permission is asked then); while DAVx5
 * keeps the same address book on the phone, nothing is added.
 */
object PhoneContacts {
	const val AUTHORITY = ContactsContract.AUTHORITY
	private const val KEY = "phone_contacts"

	/** DAVx5's account types: the main account and its address books */
	val DAVX5 = listOf("bitfire.at.davdroid.address_book", "bitfire.at.davdroid")

	/** the phone's own address books (AOSP, Samsung, SIM) that may move to Baikal */
	val LOCAL = listOf("vnd.sec.contact.phone", "vnd.sec.contact.sim", "com.android.localphone", "com.android.sim", "local", "Local Phone Account")

	val permissions = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)

	private fun prefs(context: Context) = context.getSharedPreferences("calendar", Context.MODE_PRIVATE)

	fun granted(context: Context) = permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

	fun enabled(context: Context) = prefs(context).getBoolean(KEY, false) && granted(context)

	fun enable(context: Context) {
		prefs(context).edit().putBoolean(KEY, true).apply()
		val account = PhoneCalendar.account
		AccountManager.get(context).addAccountExplicitly(account, null, null)
		if (!PhoneCalendar.enabled(context)) ContentResolver.setIsSyncable(account, PhoneCalendar.AUTHORITY, 0)
		ContentResolver.setIsSyncable(account, AUTHORITY, 1)
		ContentResolver.setSyncAutomatically(account, AUTHORITY, true)
		ContentResolver.addPeriodicSync(account, AUTHORITY, Bundle.EMPTY, 3600)
		runCatching {
			// contacts without a group are shown (some contacts apps hide them otherwise)
			context.contentResolver.insert(ContactsContract.Settings.CONTENT_URI.buildUpon().appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true").build(), ContentValues().apply {
				put(ContactsContract.Settings.ACCOUNT_NAME, account.name)
				put(ContactsContract.Settings.ACCOUNT_TYPE, account.type)
				put(ContactsContract.Settings.UNGROUPED_VISIBLE, 1)
			})
		}
		sync(context)
	}

	/** off: the account's contacts go from the phone (the account too, when the calendar is off as well) */
	fun disable(context: Context) {
		prefs(context).edit().putBoolean(KEY, false).apply()
		val account = PhoneCalendar.account
		if (!PhoneCalendar.enabled(context)) {
			runCatching { AccountManager.get(context).removeAccountExplicitly(account) }
			return
		}
		ContentResolver.setIsSyncable(account, AUTHORITY, 0)
		if (granted(context)) runCatching {
			context.contentResolver.delete(
				RawContacts.CONTENT_URI.buildUpon().appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true").build(),
				"${RawContacts.ACCOUNT_NAME}=? AND ${RawContacts.ACCOUNT_TYPE}=?", arrayOf(account.name, account.type),
			)
		}
	}

	fun sync(context: Context) {
		if (!enabled(context)) return
		ContentResolver.requestSync(PhoneCalendar.account, AUTHORITY, Bundle().apply {
			putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
			putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
		})
	}

	/** what DAVx5 keeps of core's contacts: the ids of its raw contacts (file names and UIDs), empty without the permission */
	fun davx5Ids(context: Context): Set<String> {
		if (!granted(context)) return emptySet()
		val marks = DAVX5.joinToString(",") { "?" }
		return runCatching {
			context.contentResolver.query(
				RawContacts.CONTENT_URI, arrayOf(RawContacts.SOURCE_ID, RawContacts.SYNC1, RawContacts.SYNC2),
				"${RawContacts.ACCOUNT_TYPE} IN ($marks) AND ${RawContacts.DELETED}=0", DAVX5.toTypedArray(), null,
			)?.use { c -> buildSet { while (c.moveToNext()) for (i in 0 until 3) c.getString(i)?.takeIf { it.isNotBlank() }?.let { add(it.removeSuffix(".vcf")) } } }.orEmpty()
		}.getOrDefault(emptySet())
	}

	/** DAVx5 already brings this address book: one of core's contacts is among its raw contacts */
	fun davx5Has(contacts: List<Contact>, ids: Set<String>): Boolean = ids.isNotEmpty() && contacts.any { it.uid in ids || it.uid.removeSuffix(".vcf") in ids }

	/** the contacts of the phone's own address books, as forms for core */
	fun local(context: Context): List<ContactForm> {
		if (!granted(context)) return emptyList()
		val marks = LOCAL.joinToString(",") { "?" }
		val ids = context.contentResolver.query(
			RawContacts.CONTENT_URI, arrayOf(RawContacts._ID),
			"(${RawContacts.ACCOUNT_TYPE} IS NULL OR ${RawContacts.ACCOUNT_TYPE} IN ($marks)) AND ${RawContacts.DELETED}=0", LOCAL.toTypedArray(), null,
		)?.use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }.orEmpty()
		return ids.map { ContactRows.form(ContactsSync.data(context.contentResolver::query, it)) }.filter { it.valid }
	}
}

/** DAVx5 went (uninstalled): Baikal's calendars and contacts come on the next sync, now. */
class PackageGone : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val name = intent.data?.schemeSpecificPart ?: return
		if (name != "at.bitfire.davdroid") return
		PhoneCalendar.sync(context)
		PhoneContacts.sync(context)
	}
}

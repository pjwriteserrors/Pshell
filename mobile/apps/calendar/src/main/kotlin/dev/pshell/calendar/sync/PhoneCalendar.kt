package dev.pshell.calendar.sync

import android.Manifest
import android.accounts.Account
import android.accounts.AccountManager
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract

/**
 * Baikal's calendars in Android's calendar storage (docs/calendar-app.md
 * "Phone calendar"): an account of [TYPE] with one calendar per Baikal
 * calendar the app shows, kept by [SyncAdapter] in both directions. Off
 * until the member turns it on in the calendars menu (the calendar
 * permission is asked then); calendars DAVx5 already brings to the phone
 * are left out, so nothing shows twice – looked at again on every sync, so
 * they come once DAVx5 is gone. The account is shared with [PhoneContacts].
 */
object PhoneCalendar {
	const val TYPE = "dev.pshell.calendar"
	const val NAME = "Baikal"
	const val AUTHORITY = CalendarContract.AUTHORITY
	private const val KEY = "phone_calendar"

	val account = Account(NAME, TYPE)
	val permissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

	private fun prefs(context: Context) = context.getSharedPreferences("calendar", Context.MODE_PRIVATE)

	fun enabled(context: Context) = prefs(context).getBoolean(KEY, false) && granted(context)

	fun granted(context: Context) = permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

	fun enable(context: Context) {
		prefs(context).edit().putBoolean(KEY, true).apply()
		AccountManager.get(context).addAccountExplicitly(account, null, null)
		if (!PhoneContacts.enabled(context)) ContentResolver.setIsSyncable(account, PhoneContacts.AUTHORITY, 0)
		ContentResolver.setIsSyncable(account, AUTHORITY, 1)
		ContentResolver.setSyncAutomatically(account, AUTHORITY, true)
		ContentResolver.addPeriodicSync(account, AUTHORITY, Bundle.EMPTY, 3600)
		sync(context)
	}

	/** off: the account goes, and with it its calendars on the phone (only the calendars while it keeps the contacts) */
	fun disable(context: Context) {
		prefs(context).edit().putBoolean(KEY, false).apply()
		if (!PhoneContacts.enabled(context)) {
			runCatching { AccountManager.get(context).removeAccountExplicitly(account) }
			return
		}
		ContentResolver.setIsSyncable(account, AUTHORITY, 0)
		if (granted(context)) runCatching {
			context.contentResolver.delete(
				CalendarContract.Calendars.CONTENT_URI.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
					.appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, NAME).appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, TYPE).build(),
				"${CalendarContract.Calendars.ACCOUNT_NAME}=? AND ${CalendarContract.Calendars.ACCOUNT_TYPE}=?", arrayOf(NAME, TYPE),
			)
		}
	}

	/** a sync now (core said a calendar changed, the app's calendars changed) */
	fun sync(context: Context) {
		if (!enabled(context)) return
		ContentResolver.requestSync(account, AUTHORITY, Bundle().apply {
			putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
			putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
		})
	}

	/** the collection URLs of the calendars DAVx5 keeps on the phone (empty without the permission) */
	fun davx5(context: Context): List<String> {
		if (!granted(context)) return emptyList()
		return runCatching {
			context.contentResolver.query(
				CalendarContract.Calendars.CONTENT_URI, arrayOf(CalendarContract.Calendars.NAME),
				"${CalendarContract.Calendars.ACCOUNT_TYPE}=?", arrayOf(PhoneEvents.DAVX5), null,
			)?.use { c -> buildList { while (c.moveToNext()) c.getString(0)?.let(::add) } }.orEmpty()
		}.getOrDefault(emptyList())
	}
}

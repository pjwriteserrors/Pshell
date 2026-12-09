package dev.pshell.calendar.sync

import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import dev.pshell.calendar.data.Birthday
import dev.pshell.calendar.data.Contact
import dev.pshell.calendar.data.ContactForm

/**
 * A contact of core as rows of Android's contacts storage and back
 * (ContactsContract.Data); what the phone's apps add beyond these kinds
 * (a photo, a website) stays on the phone and never touches the card.
 */
object ContactRows {
	data class Row(val mime: String, val values: Map<String, Any?>)

	/** the kinds the sync writes; only these are replaced when core's card changed */
	val kinds = listOf(
		StructuredName.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, Organization.CONTENT_ITEM_TYPE,
		StructuredPostal.CONTENT_ITEM_TYPE, Note.CONTENT_ITEM_TYPE, Event.CONTENT_ITEM_TYPE,
	)

	fun phoneType(type: String): Int = when (type) {
		"mobile" -> Phone.TYPE_MOBILE
		"home" -> Phone.TYPE_HOME
		"work" -> Phone.TYPE_WORK
		"fax" -> Phone.TYPE_FAX_WORK
		"pager" -> Phone.TYPE_PAGER
		"main" -> Phone.TYPE_MAIN
		else -> Phone.TYPE_OTHER
	}

	/** Android's type → core's; "" leaves the card's own type as it is */
	fun typeOf(type: Int): String = when (type) {
		Phone.TYPE_MOBILE -> "mobile"
		Phone.TYPE_HOME -> "home"
		Phone.TYPE_WORK -> "work"
		Phone.TYPE_FAX_WORK, Phone.TYPE_FAX_HOME, Phone.TYPE_OTHER_FAX -> "fax"
		Phone.TYPE_PAGER, Phone.TYPE_WORK_PAGER -> "pager"
		else -> ""
	}

	fun rows(c: Contact): List<Row> = buildList {
		add(Row(StructuredName.CONTENT_ITEM_TYPE, mapOf(
			StructuredName.DISPLAY_NAME to c.name, StructuredName.GIVEN_NAME to c.given.ifEmpty { null }, StructuredName.FAMILY_NAME to c.family.ifEmpty { null },
		)))
		c.phones.forEachIndexed { i, number -> add(Row(Phone.CONTENT_ITEM_TYPE, mapOf(Phone.NUMBER to number, Phone.TYPE to phoneType(c.phoneType(i))))) }
		c.emails.forEach { add(Row(Email.CONTENT_ITEM_TYPE, mapOf(Email.ADDRESS to it, Email.TYPE to Email.TYPE_OTHER))) }
		if (c.org.isNotBlank()) add(Row(Organization.CONTENT_ITEM_TYPE, mapOf(Organization.COMPANY to c.org, Organization.TYPE to Organization.TYPE_WORK)))
		if (c.address.isNotBlank()) add(Row(StructuredPostal.CONTENT_ITEM_TYPE, mapOf(StructuredPostal.FORMATTED_ADDRESS to c.address, StructuredPostal.TYPE to StructuredPostal.TYPE_HOME)))
		if (c.note.isNotBlank()) add(Row(Note.CONTENT_ITEM_TYPE, mapOf(Note.NOTE to c.note)))
		Birthday.parse(c.birthday)?.let { add(Row(Event.CONTENT_ITEM_TYPE, mapOf(Event.START_DATE to it.api(), Event.TYPE to Event.TYPE_BIRTHDAY))) }
	}

	private fun Row.text(key: String) = (values[key] as? String)?.trim().orEmpty()

	private fun Row.int(key: String) = when (val v = values[key]) {
		is Number -> v.toInt()
		is String -> v.toIntOrNull()
		else -> null
	}

	/** a raw contact's rows as the form core takes (also for contacts of other accounts) */
	fun form(rows: List<Row>): ContactForm {
		val name = rows.firstOrNull { it.mime == StructuredName.CONTENT_ITEM_TYPE }
		var given = name?.let { listOf(it.text(StructuredName.GIVEN_NAME), it.text(StructuredName.MIDDLE_NAME)).filter { p -> p.isNotEmpty() }.joinToString(" ") }.orEmpty()
		val family = name?.text(StructuredName.FAMILY_NAME).orEmpty()
		if (given.isEmpty() && family.isEmpty()) given = name?.text(StructuredName.DISPLAY_NAME).orEmpty()
		val birthday = rows.filter { it.mime == Event.CONTENT_ITEM_TYPE && it.int(Event.TYPE) == Event.TYPE_BIRTHDAY }
			.firstNotNullOfOrNull { Birthday.parse(it.text(Event.START_DATE)) }
		return ContactForm(
			given = given, family = family, birthday = birthday?.api().orEmpty(),
			phones = rows.filter { it.mime == Phone.CONTENT_ITEM_TYPE }.map { it.text(Phone.NUMBER) to typeOf(it.int(Phone.TYPE) ?: Phone.TYPE_OTHER) }
				.filter { it.first.isNotEmpty() }.distinctBy { it.first },
			emails = rows.filter { it.mime == Email.CONTENT_ITEM_TYPE }.map { it.text(Email.ADDRESS) }.filter { it.isNotEmpty() }.distinct(),
			org = rows.firstOrNull { it.mime == Organization.CONTENT_ITEM_TYPE }?.text(Organization.COMPANY).orEmpty(),
			address = rows.firstOrNull { it.mime == StructuredPostal.CONTENT_ITEM_TYPE }?.let { postal ->
				postal.text(StructuredPostal.FORMATTED_ADDRESS).ifEmpty {
					listOf(postal.text(StructuredPostal.STREET), listOf(postal.text(StructuredPostal.POSTCODE), postal.text(StructuredPostal.CITY)).filter { it.isNotEmpty() }.joinToString(" "),
						postal.text(StructuredPostal.REGION), postal.text(StructuredPostal.COUNTRY)).filter { it.isNotEmpty() }.joinToString(", ")
				}
			}.orEmpty(),
			note = rows.firstOrNull { it.mime == Note.CONTENT_ITEM_TYPE }?.text(Note.NOTE).orEmpty(),
		)
	}
}

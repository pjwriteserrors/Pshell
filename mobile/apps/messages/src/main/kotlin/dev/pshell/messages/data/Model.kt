package dev.pshell.messages.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class Person(val name: String, val email: String) {
	val shown get() = name.ifEmpty { email }

	companion object {
		fun of(json: JsonElement?) = Person(json["name"].str, json["email"].str.lowercase())
	}
}

/** A mailbox of the PC's mail daemon (topic `messages`, core/phone/MessagesTopic.qml). */
data class Account(
	val id: String, val kind: String, val address: String, val name: String, val label: String,
	val state: String, val error: String, val own: List<String>, val notify: String,
) {
	/** "Work", "Private", … as the mockup's chips: Outlook is work, Gmail private, else where it is */
	val title get() = when (kind) {
		"outlook" -> tr("Work")
		"gmail" -> tr("Private")
		else -> label.ifEmpty { address.substringAfter('@').substringBefore('.').replaceFirstChar { it.uppercase() } }
	}

	val icon get() = when (kind) {
		"outlook" -> "microsoft_outlook"
		"gmail" -> "gmail"
		else -> null
	}

	/** what mail can be sent as: the address and the aliases the mailbox knows */
	val from get() = (listOf(address.lowercase()) + own.map { it.lowercase() }).filter { it.contains('@') }.distinct()

	companion object {
		fun of(json: JsonElement?) = Account(
			json["id"].str, json["kind"].str, json["address"].str, json["name"].str, json["label"].str, json["state"].str, json["error"].str,
			json["own"].list.map { it.str }, json["notify"].str.ifEmpty { Notify.IMPORTANT },
		)
	}
}

/** A conversation: a mail and everything that answers it. [date] in seconds, [until] (snoozed) in ms. */
data class Chat(
	val id: String, val account: String, val subject: String, val people: List<Person>, val group: Boolean, val date: Long,
	val preview: String, val sender: String, val mine: Boolean, val unread: Int, val count: Int, val flagged: Boolean,
	val attachments: Boolean, val snoozed: Boolean, val until: Long, val folders: List<String>, val important: Boolean,
	val customer: String, val from: String, val archived: Boolean = false,
) {
	/** who the chat is with, as the list says it */
	val title get() = people.firstOrNull()?.shown ?: subject

	companion object {
		fun of(json: JsonElement?, archived: Boolean = false) = Chat(
			json["id"].str, json["account"].str, json["subject"].str, json["people"].list.map(Person::of), json["group"].bool,
			json["date"].num?.toLong() ?: 0L, json["preview"].str, json["sender"].str, json["mine"].bool, json["unread"].long.toInt(),
			json["count"].long.toInt(), json["flagged"].bool, json["attachments"].bool, json["snoozed"].bool, json["until"].long,
			json["folders"].list.map { it.str }, json["important"].bool, json["customer"].str, json["from"].str.lowercase(), archived,
		)
	}
}

data class Attachment(val id: String, val name: String, val size: Long, val type: String)

/** One mail of the open chat. [date] in seconds. */
data class Mail(
	val id: String, val from: Person, val to: List<Person>, val cc: List<Person>, val date: Long, val mine: Boolean, val read: Boolean,
	val flagged: Boolean, val subject: String, val text: String, val attachments: List<Attachment>,
) {
	companion object {
		fun of(json: JsonElement?) = Mail(
			json["id"].str, Person.of(json["from"]), json["to"].list.map(Person::of), json["cc"].list.map(Person::of),
			json["date"].num?.toLong() ?: 0L, json["mine"].bool, json["read"].bool, json["flagged"].bool, json["subject"].str, json["text"].str,
			json["attachments"].list.map { Attachment(it["id"].str, it["name"].str, it["size"].long, it["type"].str) },
		)
	}
}

data class Open(val id: String, val loading: Boolean, val mails: List<Mail>)

data class Outgoing(val id: String, val key: String, val state: String, val error: String, val text: String)

/** The PC's topic `messages` as the app reads it; also what is kept for when no PC is on. */
data class Snapshot(
	val known: Boolean, val running: Boolean, val trouble: String, val accounts: List<Account>, val chats: List<Chat>,
	val archived: List<Chat>, val open: Open?, val outbox: List<Outgoing>, val assistant: Boolean, val helping: String,
) {
	val unread get() = chats.sumOf { it.unread }

	fun account(id: String) = accounts.firstOrNull { it.id == id }

	companion object {
		val Empty = Snapshot(false, false, "", emptyList(), emptyList(), emptyList(), null, emptyList(), false, "")

		fun of(json: JsonElement?): Snapshot? {
			if (json !is JsonObject) return null
			val open = json["open"] as? JsonObject
			return Snapshot(
				json["known"].bool, json["running"].bool, json["trouble"].str,
				json["accounts"].list.map(Account::of), json["chats"].list.map { Chat.of(it) }, json["archived"].list.map { Chat.of(it, true) },
				open?.let { Open(it["id"].str, it["loading"].bool, it["messages"].list.map(Mail::of)) },
				json["outbox"].list.map { Outgoing(it["id"].str, it["key"].str, it["state"].str, it["error"].str, it["text"].str) },
				json["assistant"].bool, json["helping"].str,
			)
		}
	}
}

/** A newsletter sender of the private mailboxes (topic `newsletters`). */
data class Sender(val id: String, val name: String, val domain: String, val count: Int, val last: Long, val mailbox: String) {
	companion object {
		fun of(json: JsonElement?) = Sender(json["id"].str, json["name"].str, json["domain"].str, json["count"].long.toInt(), json["last"].long, json["mailbox"].str)
	}
}

data class Letters(val senders: List<Sender>, val left: Int, val scanning: Boolean, val working: List<String>, val error: String) {
	companion object {
		val Empty = Letters(emptyList(), 0, false, emptyList(), "")

		fun of(json: JsonElement?): Letters? {
			if (json !is JsonObject) return null
			return Letters(json["senders"].list.map(Sender::of), json["left"].list.size, json["scanning"].bool, json["working"].list.map { it.str }, json["error"].str)
		}
	}
}

/** A made-up person from the vault (record `identities`, scripts/sync/identities_vault.py). */
data class Identity(
	val id: String, val title: String, val created: Long, val first: String, val last: String, val birthday: String, val city: String,
	val username: String, val password: String, val mail: String, val mailPassword: String, val mailGone: Boolean, val phone: String,
	val phoneGone: Boolean,
) {
	val name get() = "$first $last".trim()

	companion object {
		/** the record's fields (`i_<id>`), without the removed ones, newest first */
		fun all(fields: JsonObject?): List<Identity> = fields.orEmpty().values.mapNotNull { value ->
			if (value !is JsonObject || value["id"].str.isEmpty() || value["removed"].bool) return@mapNotNull null
			Identity(
				value["id"].str, value["title"].str, value["created"].long, value["first"].str, value["last"].str, value["birthday"].str,
				value["city"].str, value["username"].str, value["password"].str, value["mail"]["address"].str, value["mail"]["password"].str,
				value["mail"]["gone"].bool, value["phone"]["number"].str, value["phone"]["gone"].bool,
			)
		}.sortedByDescending { it.created }
	}
}

/** What an identity's inbox received last, from the PC (topic `identities`). */
data class Code(val code: String, val at: Long, val sms: Boolean)

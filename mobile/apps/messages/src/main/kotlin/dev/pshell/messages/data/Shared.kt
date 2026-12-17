package dev.pshell.messages.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

/** What is written in a chat ([key]: its id, or "new"), kept on every device. */
data class Draft(val key: String, val account: String, val to: List<String>, val subject: String, val text: String, val at: Long)

/** People put together under a name (customers.json of Customers.qml, the sync collection `customers`). */
data class Customer(val id: String, val name: String, val account: String, val people: List<String>, val declined: List<String>)

/**
 * The records of the sync collections `mail` and `customers`, the same ids
 * as scripts/sync/adapters.py (MailShared, Customers): `z:`/`d:`/`n:` and the
 * first 20 hex digits of the sha1 of the chat, the draft's key, the mailbox.
 */
object Shared {
	fun id(prefix: String, key: String): String {
		val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
		return "$prefix:${hash.take(20)}"
	}

	fun customerId(id: String) = if (Regex("^c:[A-Za-z0-9_.:-]{1,78}$").matches("c:$id")) "c:$id" else id("c", id)

	private fun live(records: Map<String, JsonObject>, kind: String) = records.values.filter { !it["_deleted"].bool && it["kind"].str == kind }

	/** chat → until (ms) */
	fun snoozed(records: Map<String, JsonObject>): Map<String, Long> =
		live(records, "snooze").filter { it["chat"].str.isNotEmpty() }.associate { it["chat"].str to it["until"].long }

	fun drafts(records: Map<String, JsonObject>): Map<String, Draft> =
		live(records, "draft").filter { it["key"].str.isNotEmpty() }.associate {
			it["key"].str to Draft(it["key"].str, it["account"].str, it["to"].list.map { to -> to.str }, it["subject"].str, it["text"].str, it["at"].long)
		}

	/** mailbox → important | all | never */
	fun levels(records: Map<String, JsonObject>): Map<String, String> =
		live(records, "notify").filter { it["level"].str in Notify.LEVELS }.associate { it["account"].str to it["level"].str }

	fun customers(records: Map<String, JsonObject>): List<Customer> = records.values.filter { !it["_deleted"].bool && it["id"].str.isNotEmpty() }.map {
		Customer(it["id"].str, it["name"].str, it["account"].str, it["people"].list.map { p -> p.str.lowercase() }, it["declined"].list.map { p -> p.str })
	}.sortedBy { it.name.lowercase() }

	fun snoozeFields(chat: String, until: Long): Map<String, Any?> = mapOf("kind" to "snooze", "chat" to chat, "until" to until)

	fun draftFields(draft: Draft): Map<String, Any?> = mapOf(
		"kind" to "draft", "key" to draft.key, "account" to draft.account, "to" to draft.to, "cc" to emptyList<String>(), "bcc" to emptyList<String>(),
		"subject" to draft.subject, "text" to draft.text, "html" to "", "at" to draft.at,
	)

	fun levelFields(account: String, level: String): Map<String, Any?> = mapOf("kind" to "notify", "account" to account, "level" to level)

	fun customerFields(customer: Customer): Map<String, Any?> = mapOf(
		"id" to customer.id, "name" to customer.name, "account" to customer.account,
		"people" to customer.people.map { it.lowercase() }.distinct().sorted(), "declined" to customer.declined,
	)
}

/** Which mail tells (per mailbox: Important only, All, Never) and which was told already. */
object Notify {
	const val IMPORTANT = "important"
	const val ALL = "all"
	const val NEVER = "never"
	val LEVELS = listOf(IMPORTANT, ALL, NEVER)

	fun label(level: String) = when (level) {
		ALL -> tr("All")
		NEVER -> tr("Never")
		else -> tr("Important only")
	}

	fun notifies(level: String, important: Boolean) = when (level) {
		ALL -> true
		NEVER -> false
		else -> important
	}

	/** important: what the PC's daemon said (scripts/messages/importance.py), or someone of a customer */
	fun important(chat: Chat, customers: List<Customer>): Boolean =
		chat.important || (chat.unread > 0 && !chat.mine && customers.any { c -> (c.account.isEmpty() || c.account == chat.account) && chat.from in c.people })

	/** what a chat was told for: it again when a newer mail came */
	fun key(chat: Chat) = "${chat.id}|${chat.date}"

	/** The chats to tell of now: unread, awake, let through by their mailbox's level, not told yet. */
	fun due(chats: List<Chat>, levels: Map<String, String>, snoozed: Map<String, Long>, customers: List<Customer>, told: Set<String>, now: Long): List<Chat> =
		chats.filter { chat ->
			chat.unread > 0 && !chat.mine && (snoozed[chat.id] ?: 0L) <= now && key(chat) !in told &&
				notifies(levels[chat.account] ?: IMPORTANT, important(chat, customers))
		}
}

package dev.pshell.mind.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/*
 * What Mind keeps. Each entry is one record of the sync collection `mind`;
 * pcore sees only {n, c} (nonce, ciphertext), the fields below are what is
 * sealed. Ids: `ci:` check-in, `jo:` journal, `gr:` gratitude, `th:` thought
 * record, `vo:` voice note; `key` proves the key, `prefs` the own feelings,
 * tags and sources.
 */

val MOODS = listOf("Awful", "Low", "Okay", "Good", "Great")

val FEELINGS = listOf("Calm", "Content", "Proud", "Grateful", "Hopeful", "Tired", "Restless", "Irritated", "Sad", "Lonely", "Anxious", "Overwhelmed")

val TAGS = listOf(
	"Work" to "briefcase_outline", "Sleep" to "sleep", "People" to "account_group_outline", "Training" to "dumbbell",
	"Health" to "heart_pulse", "Weather" to "weather_partly_cloudy", "Screen time" to "cellphone", "Coffee" to "coffee_outline",
)

fun tagIcon(tag: String) = TAGS.firstOrNull { it.first == tag }?.second ?: "tag_outline"

val PROMPTS = listOf(
	"What took most of your energy today?",
	"What would you tell a friend in your place?",
	"What went better than expected?",
	"What do you need more of this week?",
	"What has been on your mind today?",
	"What are you looking forward to?",
	"When did you feel most like yourself today?",
	"What would you like to let go of?",
)

fun newId(prefix: String) = "$prefix:" + UUID.randomUUID().toString().replace("-", "").take(20)

private fun JsonElement?.int(default: Int = 0) = (this as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: default
private fun JsonElement?.strings() = list.map { it.str }.filter { it.isNotEmpty() }

enum class Slot { Morning, Evening;
	companion object {
		fun of(at: Long, zone: ZoneId = ZoneId.systemDefault()): Slot = if (Instant.ofEpochMilli(at).atZone(zone).hour < 14) Morning else Evening
	}
}

sealed interface Entry {
	val id: String
	val at: Long
	fun fields(): Map<String, Any?>
	fun day(zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

	companion object {
		fun of(id: String, o: JsonObject): Entry? = when (o["kind"].str) {
			"checkin" -> CheckIn(id, o["at"].long, o["slot"].str.let { s -> Slot.entries.firstOrNull { it.name == s } } ?: Slot.of(o["at"].long),
				o["mood"].int(3).coerceIn(1, 5), o["energy"].int(), o["anxiety"].int(), o["stress"].int(), o["feelings"].strings(), o["tags"].strings(), o["note"].str)
			"journal" -> Journal(id, o["at"].long, o["prompt"].str, o["text"].str, o["mood"].int(), o["tags"].strings())
			"gratitude" -> Gratitude(id, o["at"].long, o["items"].strings())
			"thought" -> Thought(id, o["at"].long, o["situation"].str, o["thought"].str,
				o["feelings"].list.map { Feel(it["name"].str, it["before"].int(), it["after"].int(-1)) }, o["for"].str, o["against"].str, o["balanced"].str)
			"voice" -> Voice(id, o["at"].long, o["seconds"].int(), o["text"].str)
			else -> null
		}
	}
}

data class CheckIn(
	override val id: String, override val at: Long, val slot: Slot, val mood: Int,
	val energy: Int = 0, val anxiety: Int = 0, val stress: Int = 0,
	val feelings: List<String> = emptyList(), val tags: List<String> = emptyList(), val note: String = "",
) : Entry {
	override fun fields() = mapOf("kind" to "checkin", "at" to at, "slot" to slot.name, "mood" to mood, "energy" to energy, "anxiety" to anxiety,
		"stress" to stress, "feelings" to feelings, "tags" to tags, "note" to note)
}

data class Journal(override val id: String, override val at: Long, val prompt: String, val text: String, val mood: Int = 0, val tags: List<String> = emptyList()) : Entry {
	override fun fields() = mapOf("kind" to "journal", "at" to at, "prompt" to prompt, "text" to text, "mood" to mood, "tags" to tags)
}

data class Gratitude(override val id: String, override val at: Long, val items: List<String>) : Entry {
	override fun fields() = mapOf("kind" to "gratitude", "at" to at, "items" to items)
}

/** A feeling in a thought record: how strong before and after (0–100; after -1: not yet). */
data class Feel(val name: String, val before: Int, val after: Int = -1)

data class Thought(
	override val id: String, override val at: Long, val situation: String, val thought: String, val feelings: List<Feel>,
	val evidenceFor: String, val evidenceAgainst: String, val balanced: String,
) : Entry {
	override fun fields() = mapOf("kind" to "thought", "at" to at, "situation" to situation, "thought" to thought,
		"feelings" to feelings.map { mapOf("name" to it.name, "before" to it.before, "after" to it.after) },
		"for" to evidenceFor, "against" to evidenceAgainst, "balanced" to balanced)
}

data class Voice(override val id: String, override val at: Long, val seconds: Int, val text: String) : Entry {
	override fun fields() = mapOf("kind" to "voice", "at" to at, "seconds" to seconds, "text" to text)
}

/** The own feelings and tags and which sources Mind reads (sealed like the entries). */
data class MindPrefs(
	val feelings: List<String> = emptyList(),
	val tags: List<String> = emptyList(),
	val off: Set<String> = setOf("health.food"),
	val shareMood: Boolean = false,
) {
	fun reads(key: String) = key !in off && key.substringBefore('.') !in off

	fun fields() = mapOf("kind" to "prefs", "feelings" to feelings, "tags" to tags, "off" to off.sorted(), "shareMood" to shareMood)

	companion object {
		fun of(o: JsonObject?): MindPrefs = if (o == null) MindPrefs() else
			MindPrefs(o["feelings"].strings(), o["tags"].strings(), o["off"].strings().toSet(), (o["shareMood"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true")
	}
}

/** A day's mood: the mean of its check-ins. */
fun dailyMood(entries: Collection<Entry>, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, Double> =
	entries.filterIsInstance<CheckIn>().groupBy { it.day(zone) }.mapValues { (_, list) -> list.map { it.mood }.average() }

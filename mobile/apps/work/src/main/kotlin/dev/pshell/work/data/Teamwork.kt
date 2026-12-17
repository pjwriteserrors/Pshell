package dev.pshell.work.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** The Teamwork access from the vault (record `teamwork`, put there by `qtrack-local vault-put`). */
data class TeamworkAccess(val base: String, val apiKey: String = "", val bearer: String = "", val userId: Long? = null, val mention: String = "") {
	val usable get() = base.isNotBlank() && (apiKey.isNotBlank() || bearer.isNotBlank())

	fun auth(): String = if (bearer.isNotBlank()) "Bearer $bearer"
	else "Basic " + java.util.Base64.getEncoder().encodeToString("$apiKey:x".toByteArray())

	companion object {
		fun of(fields: JsonObject?): TeamworkAccess? {
			fields ?: return null
			return TeamworkAccess(
				base = fields["base_url"].str.trimEnd('/'), apiKey = fields["api_key"].str, bearer = fields["bearer"].str,
				userId = fields["user_id"].str.toLongOrNull(), mention = fields["mention"].str.removePrefix("@"),
			).takeIf { it.usable }
		}
	}
}

data class Ticket(
	val taskId: Long, val projectId: Long?, val taskName: String, val projectName: String, val listName: String, val url: String, val due: String = "",
) {
	val ref get() = TaskRef(taskId, projectId ?: 0, taskName, projectName, url)
}

class TeamworkError(message: String) : Exception(message)

/** Teamwork's API as qtrack-local's TeamworkClient uses it: tasks, the user, timelogs. */
class Teamwork(private val access: TeamworkAccess, private val http: OkHttpClient = client) {
	private suspend fun request(method: String, path: String, params: Map<String, Any?> = emptyMap(), payload: Any? = null): JsonElement =
		withContext(Dispatchers.IO) {
			val url = (access.base + path).toHttpUrlOrNull()?.newBuilder()?.apply {
				for ((key, value) in params) if (value != null && value.toString().isNotEmpty()) addQueryParameter(key, value.toString())
			}?.build() ?: throw TeamworkError(tr("Teamwork address is not valid"))
			val body = payload?.let { json(it).toString().toRequestBody("application/json".toMediaType()) }
			val request = Request.Builder().url(url).method(method, body)
				.header("Authorization", access.auth()).header("Accept", "application/json").build()
			try {
				http.newCall(request).execute().use { response ->
					val text = response.body.string()
					if (!response.isSuccessful) throw TeamworkError("Teamwork API returned HTTP ${response.code}: ${text.take(200).ifBlank { response.message }}")
					if (text.isBlank()) JsonObject(emptyMap()) else parseJson(text)
				}
			} catch (error: java.io.IOException) {
				throw TeamworkError("Teamwork API request failed: ${error.message}")
			}
		}

	suspend fun me(): Long = access.userId ?: request("GET", "/projects/api/v3/me.json")["person"]["id"].long.takeIf { it > 0 }
		?: throw TeamworkError(tr("Could not resolve the current Teamwork user id."))

	private val fields = mapOf(
		"include" to "projects,tasklists",
		"projectStatuses" to "active,current,late,upcoming",
		"fields[tasks]" to "id,name,status,tasklistId,dueDate",
		"fields[projects]" to "id,name",
		"fields[tasklists]" to "id,name,projectId",
	)

	/** Open tickets: the ones assigned to the user, or every one matching [query]. */
	suspend fun tickets(query: String): List<Ticket> {
		val params = if (query.isBlank()) fields + mapOf("responsiblePartyIds" to me(), "pageSize" to 100, "orderBy" to "updatedat", "orderMode" to "desc")
		else fields + mapOf("searchTerm" to query.trim(), "pageSize" to 50, "orderBy" to "updatedat", "orderMode" to "desc")
		return normalize(request("GET", "/projects/api/v3/tasks.json", params), access.base)
	}

	suspend fun create(projectId: Long, payload: Map<String, Any?>): Long? =
		timelogId(request("POST", "/projects/api/v3/projects/$projectId/time.json", payload = payload))

	suspend fun update(timelogId: Long, payload: Map<String, Any?>): Long =
		timelogId(request("PATCH", "/projects/api/v3/time/$timelogId.json", payload = payload)) ?: timelogId

	companion object {
		val client: OkHttpClient by lazy { OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build() }

		private fun id(value: JsonElement?): Long? = when (value) {
			is JsonObject -> id(value["id"]) ?: id(value["value"])
			is JsonPrimitive -> value.longOrNull ?: value.content.toDoubleOrNull()?.toLong()
			else -> null
		}

		fun timelogId(answer: JsonElement?): Long? = id(answer["id"]) ?: id(answer["timelog"]["id"]) ?: id(answer["data"]["id"])

		/** TeamworkClient.normalize_tasks */
		fun normalize(payload: JsonElement?, base: String): List<Ticket> {
			val projects = payload["included"]["projects"] as? JsonObject
			val lists = payload["included"]["tasklists"] as? JsonObject
			val tasks = payload["tasks"].list.ifEmpty { payload["data"].list }
			return tasks.mapNotNull { task ->
				val taskId = id(task["id"]) ?: return@mapNotNull null
				val listId = id(task["tasklist"]) ?: id(task["taskList"]) ?: id(task["tasklistId"])
				val list = listId?.let { lists?.get(it.toString()) }
				var projectId = id(task["project"]) ?: id(task["projectId"])
				if (projectId == null && list != null) projectId = id(list["project"]) ?: id(list["projectId"])
				val project = projectId?.let { projects?.get(it.toString()) }
				Ticket(
					taskId = taskId, projectId = projectId,
					taskName = norm(task["name"].str.ifEmpty { "Task $taskId" }),
					projectName = norm(project["name"].str.ifEmpty { "Teamwork" }),
					listName = norm(list["name"].str),
					url = if (base.isBlank()) "" else "$base/app/tasks/$taskId",
					due = task["dueDate"].str,
				)
			}
		}
	}
}

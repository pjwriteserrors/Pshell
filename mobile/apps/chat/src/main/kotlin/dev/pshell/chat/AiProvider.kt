package dev.pshell.chat

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.runBlocking

/**
 * The default model for the other pshell apps (docs/chat-app.md, "The default
 * for other apps"): `call("default")` → a Bundle with the default, the
 * fallback and what to use now; `query(content://dev.pshell.chat.ai/default)`
 * gives the same as one row. Only for apps with the pshell permission.
 */
class AiProvider : ContentProvider() {
	override fun onCreate() = true

	private fun check() {
		val context = context ?: throw SecurityException("not ready")
		if (context.checkCallingPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED && android.os.Binder.getCallingUid() != android.os.Process.myUid())
			throw SecurityException("$PERMISSION is needed")
	}

	private fun answer(): Map<String, String>? {
		val repo = App.instance.repo
		runBlocking { repo.awaitPcs(2_500) }
		val setting = repo.setting.value
		val first = setting.default ?: setting.fallback ?: return null
		val use = repo.use()
		val pc = use?.let { repo.pcOf(it.ref.pc) }
		return linkedMapOf(
			"provider" to first.provider, "model" to first.model, "pc" to first.pc,
			"fbProvider" to setting.fallback?.provider.orEmpty(), "fbModel" to setting.fallback?.model.orEmpty(), "fbPc" to setting.fallback?.pc.orEmpty(),
			"useProvider" to use?.ref?.provider.orEmpty(), "useModel" to use?.ref?.model.orEmpty(), "usePc" to use?.ref?.pc.orEmpty(),
			"usePcId" to (pc?.state?.id ?: ""), "useFallback" to (use?.fallback == true).toString(), "wake" to (use?.wake == true).toString(),
		)
	}

	override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
		check()
		if (method != "default") return null
		val values = answer() ?: return null
		return Bundle().apply {
			for ((key, value) in values) when (key) {
				"useFallback", "wake" -> putBoolean(key, value == "true")
				else -> putString(key, value)
			}
		}
	}

	override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
		check()
		val values = answer() ?: return MatrixCursor(arrayOf("provider"))
		return MatrixCursor(values.keys.toTypedArray()).apply { addRow(values.values.toTypedArray()) }
	}

	override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.dev.pshell.chat.default"
	override fun insert(uri: Uri, values: ContentValues?): Uri? = null
	override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
	override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

	companion object {
		const val PERMISSION = "dev.pshell.permission.CORE"
	}
}

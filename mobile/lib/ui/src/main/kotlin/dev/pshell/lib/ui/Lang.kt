package dev.pshell.lib.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * The apps' language: English (the texts in the code) or German. netcore's
 * choice reaches every app in the palette ([Palette.lang], set [core] from
 * it); an app may override it ([override], kept in its own preferences).
 *
 * The texts stay English in the code and go through [tr]; the German ones are
 * tables keyed by the English text, the app's own ([add] in its
 * Application) before the shared one of the libs. [tr] reads Compose state,
 * so a composable that shows translated text draws again when the language
 * changes.
 */
object Lang {
	val CODES = listOf("en", "de")
	private const val PREFS = "lang"

	/** netcore's language */
	var core by mutableStateOf("en")
		private set

	/** this app's own choice, "" follows netcore */
	var override by mutableStateOf("")
		private set

	/** the language in use */
	val code: String get() = override.ifEmpty { core }
	val de: Boolean get() = code == "de"

	/** for dates and numbers in the language in use */
	val locale: Locale get() = if (de) Locale.GERMAN else Locale.ENGLISH

	/** [code] as a flow, for what is not Compose (widgets, notifications) */
	val changes: StateFlow<String> get() = flow
	private val flow = MutableStateFlow("en")

	private val tables = mutableListOf<Map<String, String>>()
	private var prefs: android.content.SharedPreferences? = null

	/** The app's own choice from its preferences; once in Application.onCreate. */
	fun init(context: Context, vararg german: Map<String, String>) {
		prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		override = prefs?.getString("override", "")?.takeIf { it in CODES }.orEmpty()
		german.forEach(::add)
		changed()
	}

	/** a table English → German; the first one that knows a text wins */
	fun add(german: Map<String, String>) {
		tables.add(german)
	}

	/** netcore's language, from the palette it sent */
	fun followCore(lang: String) {
		if (lang !in CODES || lang == core) return
		core = lang
		changed()
	}

	/** the app's own choice ("" follows netcore) */
	fun choose(lang: String) {
		val next = lang.takeIf { it in CODES }.orEmpty()
		if (next == override) return
		override = next
		prefs?.edit()?.putString("override", next)?.apply()
		changed()
	}

	/** netcore itself: its choice is [core] for every app */
	fun chooseCore(lang: String) {
		if (lang !in CODES) return
		core = lang
		changed()
	}

	private fun changed() {
		flow.value = code
	}

	fun german(en: String): String? {
		for (table in tables) table[en]?.let { return it }
		return SharedGerman[en]
	}

}

/** [en] in the language in use */
fun tr(en: String): String = if (Lang.de) Lang.german(en) ?: en else en

/** [en] in the language in use, its `%s`/`%d` filled with [args] */
fun tr(en: String, vararg args: Any?): String = String.format(Lang.locale, tr(en), *args)

/** [one] for 1, else [many], both with `%d` for [n] (English keys: "%d update", "%d updates") */
fun trn(n: Int, one: String, many: String): String = tr(if (n == 1) one else many, n)

/** English | Deutsch, or netcore | English | Deutsch with [follow] (an app's own choice) */
@Composable
fun LanguagePicker(follow: Boolean, modifier: Modifier = Modifier, onCore: (String) -> Unit = Lang::chooseCore) {
	val options = (if (follow) listOf("") else emptyList()) + Lang.CODES
	val current = if (follow) Lang.override else Lang.core
	Segmented(
		options.map { when (it) { "" -> "netcore"; "de" -> "Deutsch"; else -> "English" } },
		options.indexOf(current).coerceAtLeast(0),
		{ i -> if (follow) Lang.choose(options[i]) else onCore(options[i]) },
		modifier.fillMaxWidth(),
	)
}

/** The settings sheet of an app that has no settings page: the language. */
@Composable
fun LanguageSheet(onClose: () -> Unit, extra: @Composable () -> Unit = {}) {
	KitSheet(onClose, tr("Settings")) {
		Text(tr("Language"), Modifier.padding(top = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(13f, 600))
		LanguagePicker(follow = true)
		extra()
	}
}

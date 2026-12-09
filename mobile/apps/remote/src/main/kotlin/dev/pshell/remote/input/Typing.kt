package dev.pshell.remote.input

/**
 * The phone's keyboard typing on the PC, read from a text field: what the
 * field gained goes as text, what it lost as that many BackSpaces, so the
 * keyboard's corrections (a word replaced, a selection typed over, the
 * composing word changed) are made on the PC too.
 *
 * The field always starts with [SENTINEL], an invisible character: a
 * BackSpace on a field that looks empty still deletes something, so it
 * reaches the PC (an empty field gets no change from a keyboard). The
 * sentinel is put back after each change. Pure, for the JVM tests.
 */
class Typing {
	/** what goes to the PC for one change of the field */
	data class Out(val backspaces: Int, val text: String) {
		val empty get() = backspaces == 0 && text.isEmpty()
	}

	/** the field's new text and its cursor (start, end) as the field is to show them */
	data class Field(val text: String, val selectionStart: Int, val selectionEnd: Int)

	/** what the PC has of this line since the field was last emptied (as far as the field keeps it) */
	var typed = ""
		private set

	/**
	 * The field changed to [text] with the cursor [selectionStart]..[selectionEnd]:
	 * what the PC must get; [next] is what the field shows now.
	 */
	fun change(text: String, selectionStart: Int = text.length, selectionEnd: Int = selectionStart): Out {
		// BackSpace with nothing typed: the sentinel went, one BackSpace for the PC
		val pastStart = typed.isEmpty() && text.isEmpty()
		var removedBefore = 0
		for (index in 0 until minOf(selectionStart, text.length)) if (text[index] == SENTINEL) removedBefore++
		val body = text.replace(SENTINEL.toString(), "")
		val common = typed.commonPrefixWith(body).length
		val out = Out(typed.length - common + if (pastStart) 1 else 0, body.substring(common))
		// the field only keeps enough for the keyboard to correct a word
		val kept = if (body.length > KEEP_OVER) body.takeLast(KEEP) else body
		val cut = body.length - kept.length
		typed = kept
		cursor = ((selectionStart - removedBefore - cut).coerceIn(0, kept.length) + 1) to
			((selectionEnd - removedBefore - cut).coerceIn(0, kept.length) + 1)
		return out
	}

	/** where the field's cursor goes after [change]: after the sentinel at least */
	var cursor: Pair<Int, Int> = 1 to 1
		private set

	val next: Field get() = Field(SENTINEL + typed, cursor.first, cursor.second)

	/** Return was pressed or the field was emptied: a new line. */
	fun reset() {
		typed = ""
		cursor = 1 to 1
	}

	companion object {
		const val SENTINEL = '​'
		const val KEEP_OVER = 200
		const val KEEP = 40
	}
}

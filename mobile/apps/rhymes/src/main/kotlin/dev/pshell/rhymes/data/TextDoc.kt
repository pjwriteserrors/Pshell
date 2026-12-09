package dev.pshell.rhymes.data

import org.automerge.AmValue
import org.automerge.ChangeHash
import org.automerge.Document
import org.automerge.ObjectId
import org.automerge.ObjectType
import java.security.MessageDigest

/**
 * Free text as an Automerge document, the same documents the PCs keep
 * (scripts/sync/textdoc.py): every document of one id starts from the same
 * first change on every device (a fixed actor from the id, one text object at
 * `text`, time 0), so devices that never met share the object their edits go
 * into. Positions are code points, as in Python.
 */
class TextDoc private constructor(val doc: Document) {
	private val obj: ObjectId = (doc.get(ObjectId.ROOT, "text").orElse(null) as? AmValue.Text)?.id
		?: throw IllegalStateException("no text in the document")

	fun text(): String = doc.text(obj).orElse("")

	fun heads(): List<ByteArray> = doc.heads.map { it.bytes }

	fun save(): ByteArray = doc.save()

	/** Makes the document say [new]; → whether anything changed. One splice for what differs. */
	fun setText(new: String): Boolean {
		val old = text()
		if (old == new) return false
		val (start, removed, inserted) = splice(old, new)
		val tx = doc.startTransaction()
		try {
			tx.spliceText(obj, start.toLong(), removed.toLong(), inserted)
			tx.commit()
		} finally {
			tx.close()
		}
		return true
	}

	/** The changes made after [heads] (one blob, changes back to back: pcore and the PCs take that). */
	fun changesSince(heads: List<ByteArray>): ByteArray = doc.encodeChangesSince(heads.map { Hash(it) }.toTypedArray())

	/** Changes or a whole document from elsewhere; repeats do nothing. */
	fun apply(blob: ByteArray): Boolean {
		val before = heads().map { it.toList() }.toSet()
		doc.applyEncodedChanges(blob)
		return heads().map { it.toList() }.toSet() != before
	}

	fun free() = runCatching { doc.free() }

	private class Hash(bytes: ByteArray) : ChangeHash(bytes)

	companion object {
		/** The first change every device makes for [key] (`"<col>/<id>"`). */
		fun genesis(key: String, actor: ByteArray): TextDoc {
			val fixed = MessageDigest.getInstance("SHA-256").digest(("pshell-sync|$key").toByteArray()).copyOf(16)
			val doc = Document(fixed)
			val tx = doc.startTransaction()
			try {
				tx.set(ObjectId.ROOT, "text", ObjectType.TEXT)
				tx.commit()
			} finally {
				tx.close()
			}
			// edits from here on are this device's
			return TextDoc(doc.fork(actor).also { doc.free() })
		}

		fun load(saved: ByteArray, actor: ByteArray): TextDoc {
			val loaded = Document.load(saved)
			return TextDoc(loaded.fork(actor).also { loaded.free() })
		}

		/**
		 * (start, removed, inserted) in code points: the common start and end
		 * kept, what lies between replaced.
		 */
		fun splice(old: String, new: String): Triple<Int, Int, String> {
			val a = old.codePoints().toArray()
			val b = new.codePoints().toArray()
			var prefix = 0
			while (prefix < a.size && prefix < b.size && a[prefix] == b[prefix]) prefix += 1
			var suffix = 0
			while (suffix < a.size - prefix && suffix < b.size - prefix && a[a.size - 1 - suffix] == b[b.size - 1 - suffix]) suffix += 1
			val inserted = String(b, prefix, b.size - prefix - suffix)
			return Triple(prefix, a.size - prefix - suffix, inserted)
		}
	}
}

package dev.pshell.lib.link

/**
 * A file a PC sends to the phone (`phone.files receive`, the shell's "To
 * phone"): the base app takes the call on the PC's link and hands it to the
 * Files app (dev.pshell.files) as this broadcast, which fetches it through
 * [CoreConnection.stream]. Without the Files app the base app fetches the
 * file into Downloads itself (or, while the old app is installed, leaves it
 * to that one).
 */
object Receive {
	const val PACKAGE = "dev.pshell.files"
	const val ACTION = "dev.pshell.files.RECEIVE"

	/** the PC's core device id */
	const val PC = "pc"
	const val PC_NAME = "pcName"
	const val NAME = "name"
	const val SIZE = "size"

	/** the file's `/blob/…` on that PC's link */
	const val PATH = "path"

	/** The `/blob/…` of a URL the daemon sends (`https://<id>.pc.pshell/blob/…`), null for anything else. */
	fun blobOf(url: String): String? {
		val path = runCatching { java.net.URI(url).rawPath }.getOrNull() ?: return null
		return path.takeIf { it.startsWith("/blob/") && !it.contains("..") && it.length > 6 }
	}
}

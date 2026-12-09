package dev.pshell.lib.link

/**
 * A link call that failed, by the daemon's code: `offline`, `timeout`,
 * `plugin-off`, `unknown-action`, `failed`, … (docs/mobile.md "Protocol").
 */
class LinkError(val code: String, message: String) : Exception(message.ifEmpty { code })

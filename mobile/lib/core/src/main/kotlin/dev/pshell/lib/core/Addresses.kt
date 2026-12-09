package dev.pshell.lib.core

import java.net.URI

/** Where core is: home first, then the VPN (docs/core.md › App). */
object Addresses {
	const val HOME = "http://192.168.178.22:8097"
	const val VPN = "http://10.8.0.1:8097"

	/** the PC as the emulator sees it, for the dev server */
	const val EMULATOR = "http://10.0.2.2:8097"

	val DEFAULTS = listOf(HOME, VPN)

	/**
	 * The addresses to try, in order: a fixed one alone; else the one that
	 * answered last, then home, then the VPN (and the PC on an emulator).
	 */
	fun candidates(fixed: String?, last: String?, emulator: Boolean): List<String> {
		if (!fixed.isNullOrBlank()) return listOf(fixed)
		return (listOfNotNull(last?.takeIf { it.isNotBlank() }) + DEFAULTS + if (emulator) listOf(EMULATOR) else emptyList()).distinct()
	}

	/** What was typed as an address: `host[:port]`, http and 8097 by default. Null for nothing. */
	fun normalize(input: String): String? {
		var address = input.trim().trimEnd('/')
		if (address.isEmpty()) return null
		if (!address.startsWith("http://") && !address.startsWith("https://")) address = "http://$address"
		val port = runCatching { URI(address).port }.getOrDefault(-1)
		if (port == -1 && address.startsWith("http://")) address += ":8097"
		return address
	}

	/** An address from the search is no fixed choice. */
	fun isDefault(address: String) = address in DEFAULTS || address == EMULATOR

	fun where(base: String?, vpn: Boolean = false): Where = when (base) {
		null -> Where.None
		HOME -> if (vpn) Where.Vpn else Where.Home
		VPN -> Where.Vpn
		else -> Where.Other
	}

	enum class Where { None, Home, Vpn, Other }
}

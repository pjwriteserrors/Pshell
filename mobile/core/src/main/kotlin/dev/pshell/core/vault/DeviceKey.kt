package dev.pshell.core.vault

import dev.pshell.core.crypto.Box
import dev.pshell.lib.core.Core

// This device's vault key pair, kept like the device token (lib/core Secrets).

/** The private half, made on first use. */
fun Core.deviceSecret(): ByteArray = synchronized(this) {
	secrets.get("device_x25519") ?: Box.keyPair().secret.also { secrets.put("device_x25519", it) }
}

fun Core.devicePublic(): ByteArray = Box.publicOf(deviceSecret())

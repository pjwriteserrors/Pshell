package dev.pshell.lib.link;

// The answer to ICore.call.
oneway interface ICoreResult {
	void ok(String data);

	// code as LinkError: offline, timeout, plugin-off, unknown-action, failed, …
	void failed(String code, String message);
}

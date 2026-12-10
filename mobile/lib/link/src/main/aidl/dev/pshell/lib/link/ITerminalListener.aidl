package dev.pshell.lib.link;

// What a terminal on a PC prints, and when it opens and ends.
oneway interface ITerminalListener {
	void opened();

	void output(in byte[] data);

	// code: 403 the terminal is switched off on the PC, 0 the link failed, else the WebSocket's close code
	void closed(int code, String reason);
}

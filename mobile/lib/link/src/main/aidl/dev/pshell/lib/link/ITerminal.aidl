package dev.pshell.lib.link;

// A terminal on a PC (ICore.terminal): the base app's WebSocket to the PC's
// `/stream/terminal`, held for the app that opened it.
oneway interface ITerminal {
	// what was typed, as it goes to the shell
	void write(in byte[] data);

	void resize(int columns, int rows);

	void close();
}

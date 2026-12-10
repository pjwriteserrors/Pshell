package dev.pshell.lib.link;

// What the base app tells a feature app (JSON text, lib/link Wire.kt).
oneway interface ICoreListener {
	void account(String json);

	void where(String json);

	void palette(String json);

	void pcs(String json);

	// a topic's snapshot; data null while the PC is not linked
	void state(String pc, String topic, String data);

	void event(String pc, String topic, String name, String data);

	// version 6: ICore.muted() changed (a JSON array of packages)
	void muted(String json);
}

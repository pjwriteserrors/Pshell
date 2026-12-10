package dev.pshell.lib.link;

import android.os.ParcelFileDescriptor;
import dev.pshell.lib.link.ICoreListener;
import dev.pshell.lib.link.ICoreResult;
import dev.pshell.lib.link.ITerminal;
import dev.pshell.lib.link.ITerminalListener;

// The base app's bound service (dev.pshell.core CoreService, docs/core.md ›
// App, "Feature apps"). Structured values are JSON text (lib/link Wire.kt).
interface ICore {
	// CoreConnection.VERSION of the base app
	int version();

	// {name, role, totp}, null while signed out
	String account();

	// {base, vpn}: core's address, null while none answers
	String where();

	// the base app's device token (Authorization: Bearer), null before it has one
	String deviceToken();

	// Palette.encode() of :lib:ui
	String palette();

	// [PcState]: the member's PCs and their links
	String pcs();

	// account, where, palette and pcs reach the listener from now on
	void listen(ICoreListener listener);

	void forget(ICoreListener listener);

	// state and events of these topics of a PC reach the listener (which listens from then on)
	void subscribe(ICoreListener listener, String pc, in String[] topics);

	void unsubscribe(ICoreListener listener, String pc, in String[] topics);

	// a call on a PC's link ("" = the preferred PC); args a JSON object; the answer through result
	void call(String pc, String topic, String action, String args, int timeoutSeconds, ICoreResult result);

	// ── version 2 ──
	// a call on a PC's link without an answer, for input that must not wait
	oneway void send(String pc, String topic, String action, String args);

	// a binary frame on a PC's link (the touchpad's 0x01–0x04, docs/mobile.md)
	oneway void sendBytes(String pc, in byte[] frame);

	// a file a PC's snapshot offers (`/blob/…`), streamed; null while the PC is not linked
	ParcelFileDescriptor blob(String pc, String path);

	// ── version 3 ──
	// a vault record's fields, decrypted (a JSON object, `_deleted` left out), for the apps the base app names;
	// failed: denied (not for this app), missing, vault (not in the vault, key does not open), offline
	void secret(String id, ICoreResult result);

	// ── version 4 ──
	// a file into a PC (`PUT /upload/<name>` of its phone daemon), read from data to its end; query the
	// upload's query string ("ticket=…" a folder the PC handed out, "shelf=…", "" the downloads folder);
	// size -1 when unknown. The daemon's answer {path, name} through result
	void upload(String pc, String name, String query, in ParcelFileDescriptor data, long size, String type, ICoreResult result);

	// ── version 5 ──
	// the login shell of a PC (its phone daemon's `/stream/terminal`, query "cols=…&rows=…[&run=…|&cmd=…]"),
	// printed to listener; null while the PC is not linked
	ITerminal terminal(String pc, String query, ITerminalListener listener);

	// ── version 6 ──
	// the apps whose notifications reach neither the PCs nor the watch (a JSON array of packages),
	// the one list the base app keeps for the PCs (phone.apps) and the Health app; changes reach
	// the listener (ICoreListener.muted)
	String muted();

	void setMuted(String pkg, boolean on);
}

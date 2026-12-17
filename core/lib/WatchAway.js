.pragma library

// When a notification goes to the Amazfit watch (core/services/Amazfit.qml):
// only while the user is at neither the PC nor the phone, and only by one
// way. The Health app on the phone tells the phone daemon (health.phone)
// whether it holds the watch's link and whether the phone is in use; while
// it holds the link the phone delivers everything, the PC's notifications
// included (they reach it through the topic "notifications"), and the PC
// sends nothing. Plain functions: scripts/amazfit/test_away.js runs them
// under node.

// what the phone said, if it said it within ten minutes (at: epoch seconds, now: ms)
function phoneState(phone, now) {
	const fresh = !!phone && typeof phone.at === "number" && now / 1000 - phone.at < 600 && now / 1000 - phone.at > -600;
	return { owner: fresh && phone.owner === true, inUse: fresh && phone.inUse === true };
}

// the phone counts as in use this long after it was put away (as Away.kt)
const PHONE_GRACE_MS = 30000;

// Whether the user is at the phone: its screen on and unlocked, or that
// ended less than PHONE_GRACE_MS ago. `status` is the base app's
// phone.status ({ inUse, since: epoch ms }, null when not reachable), `phone`
// the Health app's word (phoneState) for a base app that does not say it.
function atPhone(status, phone, now) {
	if (status && typeof status.inUse === "boolean") {
		if (status.inUse) return true;
		const since = Number(status.since);
		return since > 0 && now - since < PHONE_GRACE_MS;
	}
	return phoneState(phone, now).inUse;
}

// How long a held idle inhibitor (a video that plays) keeps counting as
// somebody at the PC without any input: a film, not a forgotten tab.
const INHIBITED_MAX_S = 3 * 3600;

// Whether the user is at the PC (core/services/Presence.qml): not locked,
// and input within the minute, or an idle inhibitor of a player held (and
// input within INHIBITED_MAX_S). The shell's own keep-awake inhibits idle
// too, but says nothing about where the user is. idle: a minute without
// input; idleHeld: the same, counting inhibitors; idleLong: INHIBITED_MAX_S
// without input.
function atPc(locked, idle, idleHeld, idleLong, keepAwake) {
	if (locked) return false;
	if (!idle) return true;
	return !keepAwake && !idleHeld && !idleLong;
}

// → "deliver", or why not: "phone-owns", "at-pc", "at-phone"
function decide(pcAway, phone, now, status) {
	const side = phoneState(phone, now);
	if (side.owner) return "phone-owns";
	if (!pcAway) return "at-pc";
	if (side.inUse || atPhone(status, null, now)) return "at-phone";
	return "deliver";
}

// the watch's id of a PC notification: below 2^30, apart from the phone's
function pcId(id) {
	return Math.abs(Math.trunc(Number(id)) || 0) % 0x40000000;
}

// the watch's id of a phone notification (its key): 2^30 and up
function phoneId(key) {
	let hash = 0;
	const text = String(key);
	for (let i = 0; i < text.length; i += 1)
		hash = (Math.imul(hash, 31) + text.charCodeAt(i)) | 0;
	return 0x40000000 + (hash & 0x3FFFFFFF);
}

// One way per notification: key → { id, signature }. A notification posted
// again unchanged is not sent again, a changed one replaces itself under the
// same id. → { sent: the new map, id, send }
function remember(sent, key, signature) {
	const map = Object.assign({}, sent);
	const before = map[key];
	const id = before ? before.id : phoneId(key);
	map[key] = { id: id, signature: signature };
	return { sent: map, id: id, send: !before || before.signature !== signature };
}

// → { sent, id } of a key that went (id -1: it never went to the watch)
function forget(sent, key) {
	const map = Object.assign({}, sent);
	const before = map[key];
	delete map[key];
	return { sent: map, id: before ? before.id : -1 };
}

// the key of a watch id (a dismissal on the watch), "" when none
function keyOf(sent, id) {
	for (const key of Object.keys(sent))
		if (sent[key].id === id) return key;
	return "";
}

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

// → "deliver", or why not: "phone-owns", "at-pc", "at-phone"
function decide(pcAway, phone, now) {
	const side = phoneState(phone, now);
	if (side.owner) return "phone-owns";
	if (!pcAway) return "at-pc";
	if (side.inUse) return "at-phone";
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

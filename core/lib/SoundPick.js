.pragma library

// Which file of which sound pack a moment plays (core/services/Sounds.qml):
// the pack's own mapping (`moments` in pack.json) or the moment's file, from
// the pack when it has that file, else from the shell's own pack (gibson).
// Tested by scripts/tests/test_sound_pick.js.

// pack: { id, name, dir, sounds: [file names], moments: { id: file } } or null
// fallback: the same of the shell's pack
// → { file, path, pack: the entry the file comes from }
function pick(pack, fallback, moment) {
	const file = (pack && pack.moments && pack.moments[moment.id]) || moment.file;
	const own = !!pack && Array.isArray(pack.sounds) && pack.sounds.indexOf(file) >= 0;
	const from = own ? pack : fallback;
	return { file: file, path: (from ? from.dir : "") + "/" + file + ".wav", pack: from };
}

// what is heard of a pack before it is chosen: a click, a switch, a notification
const DEMO = ["click", "toggleOn", "notification"];

function demo(pack, fallback, byId) {
	return DEMO.filter(function (id) { return !!byId[id]; }).map(function (id) { return pick(pack, fallback, byId[id]).path; });
}

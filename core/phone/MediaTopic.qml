import QtQuick
import Quickshell
import Quickshell.Services.Mpris
import qs.core.services

// media: the player the shell picked, and the others to pick from. The
// position is sent as an anchor (position at a time), so a playing track
// costs no message per second; the phone counts on by itself. A song of the
// shell's own player from the NAS mount carries its NAS path (`nas`), and
// `playNas` plays a NAS song here (the Music app's hand-over, docs/music-app.md).
Topic {
	id: topic

	name: "media"

	// { position, at } in seconds / ms since epoch
	property var anchor: ({ position: 0, at: Date.now() })

	// a stream has no length; the player then reports its position as one
	readonly property real length: (Media.player?.lengthSupported ?? false) ? Media.length : 0

	function mark() {
		topic.anchor = { position: Media.position, at: Date.now() };
	}

	// the shell's own player (Music) plays a song of the NAS mount: its NAS
	// path, so the Music app on the phone knows the song and takes it over
	readonly property bool ownPlayer: String(Media.player?.dbusName ?? "").includes("pshell_music")
	readonly property string nasPath: topic.ownPlayer && Music.current && Plugins.on("nas") ? Nas.nasPathOf(Music.path) : ""

	data: topic.wanted ? ({
		has: Media.hasPlayer,
		nas: topic.nasPath,
		playing: Media.playing,
		title: Media.title,
		artist: Media.artist,
		album: Media.player?.trackAlbum ?? "",
		art: { "$blob": Media.art },
		length: topic.length,
		position: topic.anchor.position,
		positionAt: topic.anchor.at,
		rate: Media.player?.rate ?? 1,
		canSeek: topic.length > 0 && (Media.player?.canSeek ?? false),
		canNext: Media.player?.canGoNext ?? false,
		canPrevious: Media.player?.canGoPrevious ?? false,
		canControl: Media.player?.canControl ?? false,
		canHandoff: topic.nasPath !== "" || /^https?:/.test(String(Media.player?.metadata?.["xesam:url"] ?? "")),
		player: Media.player?.identity ?? "",
		players: Media.players.map(player => ({
			name: player.identity || player.dbusName,
			playing: player.isPlaying,
			current: player === Media.player
		}))
	}) : null

	onWantedChanged: if (topic.wanted) topic.mark()
	onLengthChanged: topic.mark()

	Connections {
		target: Media
		enabled: topic.wanted

		function onPlayingChanged() {
			topic.mark();
		}
		function onTitleChanged() {
			topic.mark();
		}
		function onPlayerChanged() {
			topic.mark();
		}
		// a seek: the position is not where the anchor says it would be
		function onPositionChanged() {
			const expected = topic.anchor.position + (Media.playing ? (Date.now() - topic.anchor.at) / 1000 * (Media.player?.rate ?? 1) : 0);
			if (Math.abs(Media.position - expected) > 1.5) topic.mark();
		}
	}

	function call(action, args, done) {
		const player = Media.player;
		switch (action) {
		case "playPause":
			if (player?.canTogglePlaying) player.togglePlaying();
			return {};
		case "play":
			if (player?.canPlay) player.play();
			return {};
		case "pause":
			if (player?.canPause) player.pause();
			return {};
		case "next":
			if (player?.canGoNext) player.next();
			return {};
		case "previous":
			if (player?.canGoPrevious) player.previous();
			return {};
		case "seek":
			if (args.position !== undefined && Media.length > 0) Media.seek(Number(args.position) / Media.length);
			else if (args.ratio !== undefined) Media.seek(Number(args.ratio));
			topic.mark();
			return {};
		// what plays here continues on the phone: where it is, and it stops here.
		// The shell's own player names the song and the queue as NAS paths (the Music app)
		case "handoff": {
			if (!topic.link.allowed("handoff")) throw new Error("Hand-off is off");
			if (topic.nasPath !== "") {
				const queue = Music.queue.map(path => Nas.nasPathOf(path));
				const position = Music.positionNow();
				Music.pause();
				return { nas: topic.nasPath, position: position, queue: queue.filter(path => path !== ""), index: Math.max(0, queue.filter(path => path !== "").indexOf(topic.nasPath)), title: Media.title, headset: topic.link.releaseHeadset() };
			}
			const url = String(player?.metadata?.["xesam:url"] ?? "");
			if (!/^https?:/.test(url)) throw new Error("The player does not say what it plays");
			const position = Math.floor(Media.position);
			if (player.canPause) player.pause();
			return { url: url, position: position, title: Media.title, headset: topic.link.releaseHeadset() };
		}
		// a song of the NAS from the phone (the Music app's "Play on"): through the
		// mount, at the second it was at there, with the rest of the phone's queue
		case "playNas": {
			if (!Plugins.on("music")) throw new Error("Music is off on this PC");
			if (!Nas.mounted) throw new Error("The NAS is not mounted on this PC");
			const local = Nas.localPath(String(args.path || ""));
			if (!String(args.path || "").startsWith("/") || local === "") throw new Error("A NAS path is needed");
			const list = (Array.isArray(args.list) ? args.list : []).map(path => Nas.localPath(String(path))).filter(path => path !== "");
			Music.open(local, { list: list.length > 0 ? list : undefined, start: Math.max(0, Number(args.start) || 0), paused: !!args.paused });
			return {};
		}
		case "select": {
			const wanted = Media.players.find(p => (p.identity || p.dbusName) === String(args.player));
			if (!wanted) throw new Error("No such player");
			Media.select(wanted);
			return {};
		}
		}
		throw new Error("unknown-action");
	}
}

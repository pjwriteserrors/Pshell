import QtQuick
import Quickshell
import qs.core.services

// torrents: the PC's torrents for the phone (the Files app's Downloads ›
// Torrents). A magnet or a .torrent link shared to the phone is added
// straight away to the default folder, without the sheet on the PC.
Topic {
	id: topic

	name: "torrents"
	throttle: 1000

	data: topic.wanted ? ({
		connected: Torrents.connected,
		down: Torrents.down,
		up: Torrents.up,
		destination: String(Torrents.settings.destination || ""),
		torrents: Torrents.torrents.map(item => ({
			hash: String(item.hash),
			name: String(item.name || ""),
			phase: String(item.phase || ""),
			progress: Number(item.progress) || 0,
			done: Number(item.done) || 0,
			size: Number(item.size),
			down: Number(item.down) || 0,
			up: Number(item.up) || 0,
			seeds: Number(item.seeds) || 0,
			peers: Number(item.peers) || 0,
			eta: Number.isFinite(Number(item.eta)) ? Number(item.eta) : -1,
			ratio: Number(item.ratio) || 0,
			sequential: !!item.sequential,
			destination: String(item.destination || ""),
			added: Number(item.added) || 0,
			finished: Number(item.finished) || 0,
			error: String(item.error || "")
		}))
	}) : null

	function known(hash) {
		const value = String(hash || "");
		if (!Torrents.byHash[value]) throw new Error("That torrent is gone");
		return value;
	}

	function call(action, args, done) {
		switch (action) {
		case "pause":
			Torrents.pause(topic.known(args.hash));
			return {};
		case "resume":
			Torrents.resume(topic.known(args.hash));
			return {};
		case "remove":
			Torrents.remove(topic.known(args.hash), !!args.files);
			return {};
		case "sequential":
			Torrents.setSequential(topic.known(args.hash), !!args.on);
			return {};
		case "reveal":
			Torrents.reveal(topic.known(args.hash));
			return {};
		// a magnet or a link to a .torrent; into the default folder unless one is named
		case "add": {
			const uri = String(args.uri || "").trim();
			if (!/^(magnet:\?|https?:\/\/\S+)/i.test(uri)) throw new Error("Not a magnet or torrent link");
			let destination = "";
			if (args.destination) {
				destination = String(args.destination);
				if (!destination.startsWith("/") || destination.split("/").includes("..")) throw new Error("An absolute folder is needed");
			}
			Torrents.request("preview", { uri: uri }, (data, error) => {
				if (error || !data) return done.fail("failed", error || "The torrent daemon did not answer");
				if (data.exists) return done({ hash: String(data.exists), name: String(data.name || ""), exists: true });
				const args = { pid: String(data.pid), skip: [] };
				if (destination !== "") args.destination = destination;
				Torrents.request("confirm", args, (added, failure) => {
					if (failure || !added) return done.fail("failed", failure || "Could not add the torrent");
					done({ hash: String(added.hash), name: String(data.name || "") });
				});
			});
			return topic.link.later;
		}
		}
		throw new Error("unknown-action");
	}
}

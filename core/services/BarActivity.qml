pragma Singleton

import QtQuick
import Quickshell

// What runs for a while and is worth seeing in the bar: a screen recording,
// the browsers' downloads, the file manager's longer jobs. One entry per
// kind, most important first; the bar shows the first and the count.
Singleton {
	id: root

	readonly property bool recording: Plugins.on("recording") && Recorder.active

	readonly property string downloadPhase: Downloads.phase
	readonly property bool downloadBusy: root.downloadPhase === "running" || root.downloadPhase === "paused"
	readonly property bool downloading: Plugins.on("downloads") && (root.downloadPhase !== "idle" || !Downloads.hideWhenIdle)

	// a job shows once it ran a moment; quick ones never flicker by
	readonly property var jobs: Files.enabled ? Files.activeJobs.filter(job => Number(job.elapsed) > 1.2 && !["rename", "mkdir", "newfile", "batchrename", "link"].includes(job.kind)) : []
	readonly property real jobRatio: {
		let done = 0;
		let total = 0;
		for (const job of root.jobs) {
			if (job.bytesTotal > 0) {
				done += job.bytes;
				total += job.bytesTotal;
			}
		}
		if (total > 0) return done / total;
		const job = root.jobs[0];
		return job && job.filesTotal > 0 ? job.files / job.filesTotal : -1;
	}

	// { kind, icon, name, text, ratio (-1: none) }
	readonly property var items: {
		const out = [];
		if (root.recording) out.push({ kind: "recording", icon: "record_rec", name: "Recording", text: Recorder.elapsed, ratio: -1 });
		// an idle downloads button (kept by the settings) is no activity
		if (root.downloading && root.downloadPhase !== "idle") {
			const count = Downloads.active.length;
			const name = count === 1 ? String(Downloads.active[0].name) : (count > 1 ? `${count} downloads` : "Downloads");
			const text = root.downloadPhase === "done" ? "Done" : (root.downloadPhase === "paused" ? "Paused" : (Downloads.ratio >= 0 ? `${Math.floor(Downloads.ratio * 100)}%` : ""));
			out.push({ kind: "download", icon: "download", name: name, text: text, ratio: root.downloadBusy ? Downloads.ratio : -1 });
		}
		for (const job of root.jobs) {
			const ratio = job.bytesTotal > 0 ? job.bytes / job.bytesTotal : (job.filesTotal > 0 ? job.files / job.filesTotal : -1);
			out.push({ kind: "files", icon: "folder", name: String(job.title), text: job.state === "conflict" ? "A question" : (job.paused ? "Paused" : (ratio >= 0 ? `${Math.floor(ratio * 100)}%` : "")), ratio: ratio });
		}
		return out;
	}
	// kinds under way: the file jobs count as one
	readonly property var kinds: [...new Set(root.items.map(item => item.kind))]
	readonly property string lead: root.kinds[0] ?? ""
	readonly property int count: root.items.length
}

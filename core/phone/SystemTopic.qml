import QtQuick
import Quickshell
import qs.core.services

// system: what the system monitor shows.
Topic {
	id: topic

	name: "system"
	throttle: 500

	function rounded(values) {
		return values.map(value => Math.round(value * 1000) / 1000);
	}

	data: topic.wanted ? ({
		cpu: Math.round(SysStats.cpu * 1000) / 1000,
		cores: SysStats.cpuCores,
		cpuHistory: topic.rounded(SysStats.cpuHistory),
		memory: Math.round(SysStats.memory * 1000) / 1000,
		memoryUsed: SysStats.memoryUsedKiB,
		memoryTotal: SysStats.memoryTotalKiB,
		memoryHistory: topic.rounded(SysStats.memoryHistory),
		disks: SysStats.disks,
		battery: SysStats.batteryAvailable ? { percent: SysStats.batteryPercent, charging: SysStats.charging } : null,
		mouse: SysStats.mouseAvailable ? { name: SysStats.mouseName, level: SysStats.mouseLevel, text: SysStats.mouseText } : null,
		// from the task manager: what takes the machine, and what can be ended from the phone
		tasks: topic.tasks ? {
			temp: TaskManager.temps.cpu ?? null,
			gpu: TaskManager.hasGpu ? Math.round(TaskManager.gpu * 1000) / 1000 : null,
			top: TaskManager.top.slice(0, 6).map(item => ({ key: item.key, name: item.name, kind: item.kind, cpu: item.c, mem: item.m, paused: TaskManager.isPaused(item.key) })),
			alarms: topic.alarms(),
			alerts: TaskManager.recentAlerts,
			net: topic.net(),
			gpuTemp: TaskManager.temps.gpu ?? null,
			uptime: TaskManager.system?.uptime ?? null
		} : null
	}) : null

	readonly property var alarmKinds: ["heat", "memory", "leak", "busy", "oom"]

	function alarms() {
		const out = { plugin: Plugins.on("task-manager-alerts") };
		for (const kind of topic.alarmKinds) out[kind] = TaskManager.settings.alerts?.[kind] ?? true;
		return out;
	}

	// bytes per second over the real interfaces, like the task manager's history
	function net() {
		const real = TaskManager.network.filter(item => item.kind !== "virtual");
		return { down: real.reduce((sum, item) => sum + (item.down || 0), 0), up: real.reduce((sum, item) => sum + (item.upRate || 0), 0) };
	}

	function answer(op, args, done) {
		TaskManager.request(op, args, (data, error) => {
			if (data === null || data === undefined) done.fail(error === "gone" ? "gone" : "failed", String(error || "The task manager did not answer"));
			else done(data);
		});
		return topic.link.later;
	}

	function focus(ids, done) {
		if (ids.length === 0) return done.fail("no-window", "It has no window");
		Niri.focusWindow(ids[0]);
		done({});
	}

	readonly property bool tasks: Plugins.on("task-manager") && TaskManager.connected
	// the daemon keeps looking while the phone shows the page
	onWantedChanged: if (Plugins.on("task-manager")) TaskManager.watch(topic.wanted ? 1 : -1, false)

	Connections {
		target: TaskManager

		function onAlerted(alert) {
			if (topic.allowed && topic.tasks) topic.link.emit("system", "alert", alert);
		}
	}

	function call(action, args, done) {
		if (!topic.tasks) throw new Error("plugin-off");
		const key = String(args.key ?? "");
		switch (action) {
		case "end":
		case "kill":
		case "pause":
		case "resume":
			if (key === "" || key === "pshell") throw new Error("Not this one");
			TaskManager.act(key, action);
			return {};
		case "tasks":
			return topic.answer("list", { view: String(args.view ?? "apps"), sort: String(args.sort ?? "cpu"), limit: Number(args.limit ?? 200) }, done);
		case "task":
			return topic.answer("task", { key: key }, done);
		case "show": {
			const ids = TaskManager.appWindows(key);
			if (ids.length > 0) {
				topic.focus(ids, done);
				return topic.link.later;
			}
			TaskManager.request("task", { key: key }, (data, error) => {
				if (!data) done.fail(error === "gone" ? "gone" : "failed", String(error || "The task manager did not answer"));
				else topic.focus(data.windows ?? [], done);
			});
			return topic.link.later;
		}
		case "alarms": {
			const kind = String(args.kind ?? "");
			if (!topic.alarmKinds.includes(kind)) throw new Error("Unknown alarm");
			TaskManager.setSetting("alerts", Object.assign({}, TaskManager.settings.alerts ?? {}, { [kind]: args.on === true }));
			return topic.alarms();
		}
		}
		throw new Error("unknown-action");
	}
}

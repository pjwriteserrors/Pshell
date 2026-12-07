pragma ComponentBehavior: Bound

import QtQuick
import qs.style.theme

// One canvas of a snapshot as a small map: windows in their app's colour,
// the camera's view as an outline. The canvas with the most windows is shown.
Rectangle {
	id: root

	property var snap: null

	readonly property var canvas: {
		const outputs = (root.snap?.outputs ?? []).filter(o => o.mode === "canvas");
		return outputs.reduce((best, o) => !best || o.windows.length > best.windows.length ? o : best, null);
	}
	readonly property var view: root.canvas ? [root.canvas.camera[0], root.canvas.camera[1], root.canvas.view[0] / root.canvas.zoom, root.canvas.view[1] / root.canvas.zoom] : [0, 0, 1, 1]
	readonly property var bounds: {
		let [x0, y0, x1, y1] = [root.view[0], root.view[1], root.view[0] + root.view[2], root.view[1] + root.view[3]];
		for (const w of root.canvas?.windows ?? []) {
			if (w.pinned) continue;
			x0 = Math.min(x0, w.pos[0]);
			y0 = Math.min(y0, w.pos[1]);
			x1 = Math.max(x1, w.pos[0] + w.size[0]);
			y1 = Math.max(y1, w.pos[1] + w.size[1]);
		}
		return [x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0)];
	}
	readonly property real fit: Math.min((root.width - 16) / root.bounds[2], (root.height - 16) / root.bounds[3])

	function map(x, y, w, h) {
		const ox = (root.width - root.bounds[2] * root.fit) / 2;
		const oy = (root.height - root.bounds[3] * root.fit) / 2;
		return [ox + (x - root.bounds[0]) * root.fit, oy + (y - root.bounds[1]) * root.fit, w * root.fit, h * root.fit];
	}

	function hue(text) {
		let h = 0;
		for (let i = 0; i < text.length; i++) h = (h * 31 + text.charCodeAt(i)) % 360;
		return h / 360;
	}

	radius: 12
	color: Theme.layer2
	clip: true

	Repeater {
		model: (root.canvas?.windows ?? []).filter(w => !w.pinned)

		delegate: Rectangle {
			id: win

			required property var modelData
			readonly property var r: root.map(win.modelData.pos[0], win.modelData.pos[1], win.modelData.size[0], win.modelData.size[1])

			x: win.r[0]
			y: win.r[1]
			width: Math.max(3, win.r[2])
			height: Math.max(3, win.r[3])
			radius: 3
			color: Qt.hsla(root.hue(String(win.modelData.app_id)), 0.45, Theme.dark ? 0.55 : 0.45, win.modelData.focused ? 0.95 : 0.7)
		}
	}

	Rectangle {
		readonly property var r: root.map(root.view[0], root.view[1], root.view[2], root.view[3])

		visible: root.canvas !== null
		x: r[0]
		y: r[1]
		width: r[2]
		height: r[3]
		color: "transparent"
		radius: 4
		border.width: 1.5
		border.color: Theme.primary
	}
}

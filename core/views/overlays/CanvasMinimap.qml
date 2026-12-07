pragma ComponentBehavior: Bound

import QtQuick
import Quickshell
import Quickshell.Wayland
import qs.style.theme
import qs.core.services
import qs.style.widgets

// Minimap of a canvas monitor: its windows as rectangles and the part the
// camera shows. Comes up while the camera moves and fades after a moment;
// stays while the pointer is on it. A click on a window focuses it (the
// camera flies there).
PanelWindow {
	id: root

	required property var modelData
	screen: modelData

	readonly property var canvas: NiriCanvas.canvasOf(root.modelData.name)
	property real now: Date.now()
	readonly property bool moving: root.canvas !== null && root.now - (NiriCanvas.movedAt[root.modelData.name] ?? 0) < 1500
	readonly property bool here: root.canvas !== null && (root.moving || hover.hovered)
	property real reveal: root.here ? 1 : 0

	Behavior on reveal {
		SpatialAnim {
			duration: Motion.medium
		}
	}

	// keeps `moving` honest while it is up
	Timer {
		interval: 250
		repeat: true
		running: root.canvas !== null && (root.reveal > 0 || root.moving)
		onTriggered: root.now = Date.now()
	}
	Connections {
		target: NiriCanvas

		function onMovedAtChanged() {
			root.now = Date.now();
		}
	}

	anchors.bottom: true
	anchors.right: true
	margins.bottom: 20
	margins.right: 20
	implicitWidth: 232
	implicitHeight: 150
	exclusiveZone: 0
	color: "transparent"
	visible: root.reveal > 0.002
	WlrLayershell.namespace: "shell-canvas-minimap"
	WlrLayershell.layer: WlrLayer.Overlay
	WlrLayershell.exclusionMode: ExclusionMode.Ignore
	WlrLayershell.keyboardFocus: WlrKeyboardFocus.None
	mask: Region {
		item: root.reveal > 0.5 ? card : null
	}

	// what the map spans: every window and the camera's view
	readonly property var bounds: {
		const c = root.canvas;
		if (!c) return [0, 0, 1, 1];
		const view = [c.camera[0], c.camera[1], c.view[0] / c.zoom, c.view[1] / c.zoom];
		let [x0, y0, x1, y1] = [view[0], view[1], view[0] + view[2], view[1] + view[3]];
		for (const w of c.windows) {
			if (w.pinned) continue;
			x0 = Math.min(x0, w.pos[0]);
			y0 = Math.min(y0, w.pos[1]);
			x1 = Math.max(x1, w.pos[0] + w.size[0]);
			y1 = Math.max(y1, w.pos[1] + w.size[1]);
		}
		return [x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0)];
	}
	readonly property real fit: Math.min((card.width - 16) / root.bounds[2], (card.height - 16) / root.bounds[3])

	function mapRect(x, y, w, h) {
		const ox = (card.width - root.bounds[2] * root.fit) / 2;
		const oy = (card.height - root.bounds[3] * root.fit) / 2;
		return [ox + (x - root.bounds[0]) * root.fit, oy + (y - root.bounds[1]) * root.fit, w * root.fit, h * root.fit];
	}

	Rectangle {
		id: card

		anchors.fill: parent
		radius: 14
		color: Qt.alpha(Theme.layer3, 0.92)
		border.width: 1
		border.color: Theme.outline
		opacity: Math.min(1, root.reveal)
		scale: 0.9 + 0.1 * root.reveal
		transformOrigin: Item.BottomRight

		HoverHandler {
			id: hover
		}

		Repeater {
			model: root.canvas ? root.canvas.windows.filter(w => !w.pinned) : []

			delegate: Rectangle {
				id: win

				required property var modelData
				readonly property var r: root.mapRect(win.modelData.pos[0], win.modelData.pos[1], win.modelData.size[0], win.modelData.size[1])
				readonly property bool focused: win.modelData.id === Niri.focusedId

				x: win.r[0]
				y: win.r[1]
				width: Math.max(3, win.r[2])
				height: Math.max(3, win.r[3])
				radius: 3
				color: win.focused ? Theme.primary : Qt.alpha(Theme.fg, winMouse.containsMouse ? 0.45 : 0.28)

				MouseArea {
					id: winMouse

					anchors.fill: parent
					hoverEnabled: true
					cursorShape: Qt.PointingHandCursor
					onClicked: Niri.focusWindow(win.modelData.id)
				}
			}
		}

		// what the camera shows
		Rectangle {
			readonly property var c: root.canvas
			readonly property var r: c ? root.mapRect(c.camera[0], c.camera[1], c.view[0] / c.zoom, c.view[1] / c.zoom) : [0, 0, 0, 0]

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
}

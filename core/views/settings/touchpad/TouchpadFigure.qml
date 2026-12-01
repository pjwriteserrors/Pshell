pragma ComponentBehavior: Bound

import QtQuick
import qs.style.theme
import qs.style.widgets
import qs.core.services

// The touchpad drawn to scale, live: every contact as the firmware sees it
// (a palm in red), the click pressing the pad in, the zones the edge swipes
// and corner taps start from, and the last gesture the shell answered.
Item {
	id: root

	readonly property real mmW: Touchpad.caps.width ?? 112
	readonly property real mmH: Touchpad.caps.height ?? 62
	readonly property real scale: Math.min(root.width / root.mmW, 520 / root.mmW)
	// scripts/touchpad/gestures.py: EDGE, CORNER
	readonly property real edgeMm: 4
	readonly property real cornerMm: 12
	property bool zones: true
	property string flash: ""

	implicitHeight: pad.height + 30

	Connections {
		target: Touchpad

		function onFired(rule, control, trigger) {
			const c = Touchpad.controlInfo(control);
			const t = Touchpad.triggerInfo[trigger];
			const r = rule ? Touchpad.rules.find(x => x.id === rule) : null;
			root.flash = `${c?.label ?? control} · ${t?.label ?? trigger}${r ? ` → ${Touchpad.describe(r.action).label}` : ""}`;
			unflash.restart();
		}
	}

	Timer {
		id: unflash

		interval: 1600
		onTriggered: root.flash = ""
	}

	Rectangle {
		id: pad

		anchors.horizontalCenter: parent.horizontalCenter
		width: root.mmW * root.scale
		height: root.mmH * root.scale
		radius: 4 * root.scale
		color: Touchpad.button ? Theme.primaryContainer : Theme.layer2
		border.width: Touchpad.button ? 2 : 1
		border.color: Touchpad.button ? Theme.primary : Theme.outline
		scale: Touchpad.button ? 0.985 : 1
		opacity: Touchpad.surface === "off" ? 0.45 : 1

		Behavior on color {
			ColorAnim {}
		}

		Behavior on scale {
			Anim {}
		}

		// where edge swipes and corner taps start
		Repeater {
			model: root.zones ? [
				{ x: 0, y: root.cornerMm, w: root.edgeMm, h: root.mmH - 2 * root.cornerMm },
				{ x: root.mmW - root.edgeMm, y: root.cornerMm, w: root.edgeMm, h: root.mmH - 2 * root.cornerMm },
				{ x: root.cornerMm, y: 0, w: root.mmW - 2 * root.cornerMm, h: root.edgeMm },
				{ x: root.cornerMm, y: root.mmH - root.edgeMm, w: root.mmW - 2 * root.cornerMm, h: root.edgeMm }
			] : []

			Rectangle {
				required property var modelData

				x: modelData.x * root.scale
				y: modelData.y * root.scale
				width: modelData.w * root.scale
				height: modelData.h * root.scale
				radius: 2
				color: Qt.alpha(Theme.primary, 0.10)
			}
		}

		Repeater {
			model: root.zones ? [[0, 0], [1, 0], [0, 1], [1, 1]] : []

			Rectangle {
				required property var modelData

				x: modelData[0] ? pad.width - width : 0
				y: modelData[1] ? pad.height - height : 0
				width: root.cornerMm * root.scale
				height: root.cornerMm * root.scale
				radius: pad.radius
				color: Qt.alpha(Theme.tertiary, 0.10)
			}
		}

		StyledText {
			anchors.centerIn: parent
			visible: Touchpad.contacts.length === 0 && root.flash === ""
			text: !Touchpad.online ? "Not there" : (Touchpad.surface === "off" ? "Switched off" : (Touchpad.surface === "click" ? "Click only" : "Touch it"))
			tone: Theme.textFaint
		}

		StyledText {
			anchors.centerIn: parent
			visible: root.flash !== ""
			text: root.flash
			tone: Theme.primary
			font.weight: Font.DemiBold
		}

		Repeater {
			model: Touchpad.contacts

			Rectangle {
				id: dot

				required property var modelData

				readonly property real size: 11 * root.scale
				x: dot.modelData.x * pad.width - dot.size / 2
				y: dot.modelData.y * pad.height - dot.size / 2
				width: dot.size
				height: dot.size
				radius: dot.size / 2
				color: Qt.alpha(dot.modelData.palm ? Theme.danger : Theme.primary, 0.35)
				border.width: 2
				border.color: dot.modelData.palm ? Theme.danger : Theme.primary

				StyledText {
					anchors.centerIn: parent
					text: dot.modelData.palm ? "palm" : String(dot.modelData.id)
					tone: Theme.text
					font.pixelSize: dot.modelData.palm ? 10 : 13
				}
			}
		}
	}

	StyledText {
		anchors.top: pad.bottom
		anchors.topMargin: 8
		anchors.left: pad.left
		text: `${root.mmW.toFixed(0)} × ${root.mmH.toFixed(0)} mm · ${Touchpad.contacts.filter(c => !c.palm).length} finger${Touchpad.contacts.filter(c => !c.palm).length === 1 ? "" : "s"}${Touchpad.contacts.some(c => c.palm) ? " · palm" : ""}${Touchpad.button ? " · click" : ""}`
		tone: Theme.textSubtle
		font.pixelSize: 12
	}

	StyledText {
		anchors.top: pad.bottom
		anchors.topMargin: 8
		anchors.right: pad.right
		visible: Touchpad.rate > 0
		text: `${Touchpad.rate} reports/s while touched`
		tone: Theme.textSubtle
		font.pixelSize: 12
	}
}

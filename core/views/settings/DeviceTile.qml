pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import qs.style.theme
import qs.style.widgets
import qs.core.services

// One device on the Devices page: what it is and where it sits, and its
// settings when the shell knows it – or a Claude session that teaches it.
Rectangle {
	id: tile

	required property var device
	property string line: ""
	property bool busy: false
	// hide (found devices) or remove (own devices)
	property string dropIcon: "eye_off_outline"

	signal open(string page)
	signal teach
	signal drop

	readonly property var handler: tile.device.handler
	readonly property bool isKnown: !!tile.handler?.page
	readonly property bool pluginOn: !tile.handler?.plugin || Plugins.on(tile.handler.plugin)

	function icon(kind) {
		return ({ keyboard: "keyboard", mouse: "mouse_variant", trackball: "mouse_variant", touchpad: "gesture_tap", gamepad: "gamepad_variant", tablet: "draw", touchscreen: "gesture_tap", "media keys": "play_pause", numpad: "dialpad", presenter: "devices", headset: "headset", headphones: "headphones", speaker: "speaker", phone: "cellphone", computer: "monitor", camera: "camera", audio: "volume_high", fingerprint: "fingerprint", bluetooth: "bluetooth", storage: "harddisk", smartcard: "usb", printer: "printer", display: "television", network: "lan", router: "web", wifi: "wifi", tv: "television" })[kind] ?? "devices";
	}

	readonly property string rawName: tile.device.name || `${tile.device.vendor}:${tile.device.product}`
	// a bare id, or a driver name that ends in one: no name a person would use
	readonly property bool rawId: /^[0-9a-f]{4}:[0-9a-f]{4}$/i.test(tile.rawName) || /^[A-Za-z]+[0-9A-Fa-f]+:[0-9]+ [0-9a-f]{4}:[0-9a-f]{4}$/i.test(tile.rawName)
	readonly property string kindName: ({ keyboard: "Keyboard", mouse: "Mouse", trackball: "Trackball", touchpad: "Touchpad", gamepad: "Gamepad", tablet: "Tablet", touchscreen: "Touchscreen", "media keys": "Media keys", numpad: "Numpad", presenter: "Presenter", headset: "Headset", headphones: "Headphones", speaker: "Speaker", camera: "Camera", audio: "Audio device", fingerprint: "Fingerprint reader", bluetooth: "Bluetooth device", storage: "Storage", smartcard: "Smart card reader", printer: "Printer" })[tile.device.kind] ?? ""
	readonly property string displayName: tile.rawId && tile.kindName ? tile.kindName : tile.cleanName(tile.rawName)
	readonly property string subLine: tile.rawId && !tile.kindName && !tile.line.includes(tile.rawName) ? `${tile.rawName} · ${tile.line}` : tile.line

	// "Sennheiser Sennheiser PC 8.2" -> "Sennheiser PC 8.2"
	function cleanName(name) {
		const words = String(name).trim().split(/\s+/);
		return words.filter((w, i) => i === 0 || w.toLowerCase() !== words[i - 1].toLowerCase()).join(" ");
	}

	Layout.fillWidth: true
	implicitHeight: 64
	radius: Theme.radius.large
	color: Theme.layer2
	opacity: tile.device.online === false ? 0.6 : 1

	RowLayout {
		anchors.fill: parent
		anchors.leftMargin: 16
		anchors.rightMargin: 12
		spacing: 14

		Rectangle {
			Layout.preferredWidth: 38
			Layout.preferredHeight: 38
			radius: 19
			color: tile.isKnown && !tile.handler.partial ? Theme.primaryContainer : Theme.layer3

			Glyph {
				anchors.centerIn: parent
				icon: tile.icon(tile.device.kind)
				size: 19
				color: tile.isKnown && !tile.handler.partial ? Theme.primary : Theme.textMuted
			}
		}

		ColumnLayout {
			Layout.fillWidth: true
			spacing: 1

			StyledText {
				Layout.fillWidth: true
				text: tile.displayName
				font.weight: Font.DemiBold
				elide: Text.ElideRight

				HoverHandler {
					id: nameHover
				}

				ToolTip.visible: nameHover.hovered && tile.displayName !== tile.rawName
				ToolTip.text: tile.rawName
			}

			StyledText {
				Layout.fillWidth: true
				text: tile.subLine
				tone: Theme.textSubtle
				font.pixelSize: Theme.size.small
				elide: Text.ElideRight
			}
		}

		TextButton {
			visible: tile.isKnown && !tile.pluginOn
			variant: "tonal"
			icon: "power"
			text: "Enable"
			tip: "Enable support"
			onActivated: Plugins.set(tile.handler.plugin, true)
		}

		TextButton {
			visible: tile.isKnown && tile.pluginOn
			variant: tile.handler?.partial ? "tonal" : "filled"
			icon: "tune_variant"
			text: "Settings"
			onActivated: tile.open(tile.handler.page)
		}

		TextButton {
			visible: !tile.isKnown || tile.handler?.partial === true
			variant: tile.isKnown ? "ghost" : "filled"
			icon: "robot"
			text: tile.isKnown ? "Complete with Claude" : "Teach with Claude"
			enabled: !tile.busy
			onActivated: tile.teach()
		}

		IconButton {
			visible: !tile.isKnown || tile.device.source === "custom"
			implicitWidth: 30
			implicitHeight: 30
			icon: tile.dropIcon
			tip: tile.device.source === "custom" ? "Remove" : "Hide"
			variant: "ghost"
			onClicked: tile.drop()
		}
	}
}

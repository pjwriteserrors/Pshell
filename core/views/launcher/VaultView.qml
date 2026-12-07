pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import qs.style.theme
import qs.core.services
import qs.style.widgets

// Launcher >pw: Bitwarden's entries (services/Bitwarden.qml), read only.
// Enter copies the password, Ctrl+U the user name, Ctrl+O the code,
// Ctrl+Enter types the password into the window below. Locked, Enter unlocks.
Item {
	id: root

	property string argument: ""
	property bool active: false
	signal closeRequested

	readonly property bool open: Bitwarden.unlocked
	readonly property var rows: root.open ? Bitwarden.search(root.argument) : []
	property int currentIndex: 0
	readonly property var current: root.rows[root.currentIndex] ?? null
	readonly property string enterHint: !root.open ? (Bitwarden.ready ? "unlock" : "") : (root.current ? "password" : "")

	onArgumentChanged: root.currentIndex = 0
	onActiveChanged: if (root.active && !root.open && Bitwarden.ready && Bitwarden.busy === "") Qt.callLater(root.unlockFirst)

	// the prompt needs the keyboard: the launcher steps aside and comes back
	function unlockFirst() {
		if (!root.active || root.open) return;
		Bitwarden.unlockFromLauncher(`>pw ${root.argument.replace(/\s+$/, "")} `.replace(/\s+$/, " "));
		root.closeRequested();
	}

	function move(delta) {
		if (root.rows.length === 0) return;
		root.currentIndex = Math.max(0, Math.min(root.rows.length - 1, root.currentIndex + delta));
		list.positionViewAtIndex(root.currentIndex, ListView.Contain);
	}

	function handleKey(event) {
		if (!(event.modifiers & Qt.ControlModifier) || !root.current) return false;
		if (event.key === Qt.Key_U) {
			root.closeRequested();
			Bitwarden.copy(root.current.id, "username", "User name");
			return true;
		}
		if (event.key === Qt.Key_O && root.current.totp) {
			root.closeRequested();
			Bitwarden.copy(root.current.id, "totp", "Code");
			return true;
		}
		return false;
	}

	function cancel() {
		return false;
	}

	function activate(modifiers) {
		if (!root.open) {
			if (Bitwarden.ready) root.unlockFirst();
			return;
		}
		if (!root.current) return;
		root.closeRequested();
		if (modifiers & Qt.ControlModifier) Bitwarden.type(root.current.id, "password");
		else Bitwarden.copy(root.current.id, "password", "Password");
	}

	// locked, signed out or not set up
	Column {
		anchors.centerIn: parent
		visible: !root.open
		spacing: 10

		Glyph {
			anchors.horizontalCenter: parent.horizontalCenter
			icon: Bitwarden.busy === "unlock" ? "fingerprint" : "lock"
			size: 40
			color: Theme.textMuted
		}

		StyledText {
			anchors.horizontalCenter: parent.horizontalCenter
			text: {
				switch (Bitwarden.state) {
				case "absent": return "rbw is not installed";
				case "setup": return "Not set up";
				case "loggedout": return "Signed out";
				default: return "Locked";
				}
			}
			tone: Theme.textMuted
		}
	}

	StyledText {
		anchors.centerIn: parent
		visible: root.open && root.rows.length === 0
		text: Bitwarden.items.length === 0 ? "Empty" : "Nothing found"
		tone: Theme.textMuted
	}

	ListView {
		id: list

		anchors.fill: parent
		visible: root.open
		clip: true
		model: root.rows
		currentIndex: root.currentIndex
		boundsBehavior: Flickable.StopAtBounds
		highlightMoveDuration: Motion.short
		ScrollBar.vertical: ThinScrollBar {}

		delegate: Rectangle {
			id: row

			required property var modelData
			required property int index
			readonly property bool selected: row.index === root.currentIndex

			width: list.width - 6
			height: 50
			radius: Theme.radius.medium
			color: Qt.alpha(Theme.primary, row.selected ? 0.16 : (rowHover.hovered ? 0.07 : 0))

			Behavior on color {
				ColorAnim {}
			}
			HoverHandler {
				id: rowHover
			}
			TapHandler {
				onTapped: {
					root.currentIndex = row.index;
					root.activate(0);
				}
			}
			Glyph {
				id: rowIcon

				x: 14
				anchors.verticalCenter: parent.verticalCenter
				icon: "key_variant"
				color: row.selected ? Theme.primary : Theme.textMuted
			}
			Column {
				anchors.left: rowIcon.right
				anchors.leftMargin: 12
				anchors.right: badges.left
				anchors.rightMargin: 12
				anchors.verticalCenter: parent.verticalCenter

				StyledText {
					width: parent.width
					elide: Text.ElideRight
					text: row.modelData.name
				}
				StyledText {
					width: parent.width
					elide: Text.ElideRight
					text: [row.modelData.user, Bitwarden.hostOf(row.modelData)].filter(part => part !== "").join(" · ")
					tone: Theme.textSubtle
					font.pixelSize: Theme.size.small
				}
			}
			Row {
				id: badges

				anchors.right: parent.right
				anchors.rightMargin: 14
				anchors.verticalCenter: parent.verticalCenter
				spacing: 8

				StyledText {
					visible: row.modelData.folder !== ""
					anchors.verticalCenter: parent.verticalCenter
					text: row.modelData.folder
					tone: Theme.textSubtle
					font.pixelSize: Theme.size.small
				}
				Glyph {
					visible: row.modelData.totp
					anchors.verticalCenter: parent.verticalCenter
					icon: "timer_outline"
					size: 16
					color: Theme.textSubtle
				}
			}
		}
	}
}

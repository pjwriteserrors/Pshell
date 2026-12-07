pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import Quickshell
import Quickshell.Wayland
import qs.style.theme
import qs.style.widgets
import qs.core.services

// Bitwarden wants to be unlocked (services/Bitwarden.qml): a finger on the
// reader, or the master password. It covers the focused screen and keeps the
// keyboard until it is answered; Escape says no.
PanelWindow {
	id: root

	readonly property var prompt: Bitwarden.prompt
	readonly property bool fingerMode: root.prompt?.mode === "finger"
	property real reveal: 0

	screen: Popups.focusedScreen()
	visible: true
	color: "transparent"
	anchors {
		left: true
		right: true
		top: true
		bottom: true
	}
	exclusiveZone: 0
	WlrLayershell.namespace: "shell-vault"
	WlrLayershell.layer: WlrLayer.Overlay
	WlrLayershell.exclusionMode: ExclusionMode.Ignore
	WlrLayershell.keyboardFocus: WlrKeyboardFocus.Exclusive

	Component.onCompleted: {
		root.reveal = 1;
		Qt.callLater(root.focusNow);
	}

	function focusNow() {
		if (root.fingerMode) keys.forceActiveFocus();
		else password.focusInput();
	}

	onFingerModeChanged: Qt.callLater(root.focusNow)

	onPromptChanged: {
		if (!root.prompt) return;
		if (root.prompt.error !== "" || root.prompt.status === "nomatch") {
			password.text = "";
			Haptics.play("wrongPassword");
			shake.restart();
		}
	}

	Behavior on reveal {
		NumberAnimation {
			duration: Motion.long
			easing.type: Easing.BezierSpline
			easing.bezierCurve: Motion.decel
		}
	}

	Rectangle {
		anchors.fill: parent
		color: Theme.scrim
		opacity: root.reveal
	}

	MouseArea {
		anchors.fill: parent
		onClicked: Bitwarden.cancel()
	}

	Item {
		id: keys

		focus: true
		Keys.onEscapePressed: Bitwarden.cancel()
		Keys.onReturnPressed: if (root.fingerMode) Bitwarden.usePassword()
	}

	Rectangle {
		id: card

		anchors.centerIn: parent
		width: 400
		height: column.implicitHeight + 48
		radius: Theme.panelRadius
		color: Theme.base
		border.color: Theme.outline
		border.width: 1
		opacity: root.reveal
		scale: 0.94 + 0.06 * root.reveal

		MouseArea {
			anchors.fill: parent
		}

		transform: Translate {
			id: offset
		}

		SequentialAnimation {
			id: shake

			loops: 2
			NumberAnimation { target: offset; property: "x"; to: -10; duration: 45 }
			NumberAnimation { target: offset; property: "x"; to: 10; duration: 90 }
			NumberAnimation { target: offset; property: "x"; to: 0; duration: 45 }
		}

		ColumnLayout {
			id: column

			anchors.fill: parent
			anchors.margins: 24
			spacing: 14

			RowLayout {
				spacing: 12

				Glyph {
					icon: "shield_key"
					size: 30
					color: Theme.primary
				}

				ColumnLayout {
					Layout.fillWidth: true
					spacing: 2

					StyledText {
						text: root.prompt?.why === "login" ? "Sign in to Bitwarden" : "Unlock Bitwarden"
						font.pixelSize: Theme.size.title
						font.weight: Font.Bold
					}

					StyledText {
						Layout.fillWidth: true
						visible: text !== ""
						text: Bitwarden.email
						tone: Theme.textMuted
						font.pixelSize: Theme.size.small
						elide: Text.ElideRight
					}
				}
			}

			// a finger
			ColumnLayout {
				Layout.fillWidth: true
				visible: root.fingerMode
				spacing: 10

				Glyph {
					Layout.alignment: Qt.AlignHCenter
					icon: root.prompt?.status === "match" ? "lock_open_variant" : "fingerprint"
					size: 56
					color: root.prompt?.status === "nomatch" ? Theme.danger : (root.prompt?.status === "match" ? Theme.success : Theme.primary)

					SequentialAnimation on opacity {
						running: root.fingerMode && root.prompt?.status !== "match"
						loops: Animation.Infinite
						NumberAnimation { to: 0.45; duration: 900; easing.type: Easing.InOutSine }
						NumberAnimation { to: 1; duration: 900; easing.type: Easing.InOutSine }
					}
				}

				StyledText {
					Layout.alignment: Qt.AlignHCenter
					text: {
						switch (root.prompt?.status) {
						case "nomatch": return "Not recognised";
						case "retry": return "Again";
						case "match": return "";
						case "error": return "The reader is busy";
						default: return "Touch the sensor";
						}
					}
					tone: root.prompt?.status === "nomatch" || root.prompt?.status === "error" ? Theme.danger : Theme.textMuted
				}
			}

			// the master password
			Field {
				id: password

				Layout.fillWidth: true
				visible: !root.fingerMode
				password: true
				clearable: false
				icon: "key_variant"
				placeholder: "Master password"
				enabled: root.prompt?.status !== "checking"
				onAccepted: if (password.text !== "") Bitwarden.answer(password.text)
				onEscapePressed: Bitwarden.cancel()
			}

			StyledText {
				Layout.fillWidth: true
				visible: text !== "" && !root.fingerMode
				text: root.prompt?.error ?? ""
				tone: Theme.danger
				font.pixelSize: Theme.size.small
				wrapMode: Text.Wrap
			}

			RowLayout {
				Layout.fillWidth: true
				spacing: 8

				Item {
					Layout.fillWidth: true
				}

				TextButton {
					text: "Cancel"
					variant: "ghost"
					onActivated: Bitwarden.cancel()
				}

				TextButton {
					visible: root.fingerMode
					text: "Password"
					variant: "tonal"
					onActivated: Bitwarden.usePassword()
				}

				TextButton {
					visible: !root.fingerMode
					text: root.prompt?.why === "login" ? "Sign in" : "Unlock"
					variant: "filled"
					busy: root.prompt?.status === "checking"
					onActivated: if (password.text !== "") Bitwarden.answer(password.text)
				}
			}
		}
	}
}

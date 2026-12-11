pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import Quickshell
import Quickshell.Wayland
import qs.style.theme
import qs.core.services
import qs.style.widgets

// A new card from the Health app, big for a few seconds ("Show on the PC",
// TrainCoach.card): the rarity's colour, rays behind it from rare up. A click
// or Esc closes it.
PanelWindow {
	id: root

	required property var modelData
	readonly property var card: TrainCoach.card ?? ({})
	readonly property var colours: ({ common: "#b8b0a8", uncommon: "#84d487", rare: "#86b1ff", epic: "#c58bff", legendary: "#ffc671", mythic: "#ff6fb5" })
	readonly property color tint: root.colours[root.card.rarity] ?? root.colours.common
	readonly property bool special: ["rare", "epic", "legendary", "mythic"].includes(root.card.rarity)
	readonly property real zoom: Math.max(0.6, Math.min(width / 1600, height / 900))
	property real reveal: 0

	screen: root.modelData
	anchors {
		top: true
		bottom: true
		left: true
		right: true
	}
	exclusiveZone: 0
	color: "transparent"
	WlrLayershell.namespace: "shell-train-card"
	WlrLayershell.layer: WlrLayer.Overlay
	WlrLayershell.exclusionMode: ExclusionMode.Ignore
	WlrLayershell.keyboardFocus: WlrKeyboardFocus.OnDemand

	Component.onCompleted: root.reveal = 1

	Behavior on reveal {
		Anim {
			duration: Motion.long
		}
	}

	Rectangle {
		anchors.fill: parent
		color: Qt.rgba(0, 0, 0, 0.82)
		opacity: root.reveal
	}

	MouseArea {
		anchors.fill: parent
		onClicked: TrainCoach.closeCard()
	}

	Item {
		anchors.fill: parent
		focus: true
		Keys.onEscapePressed: TrainCoach.closeCard()

		// rays from rare up
		Repeater {
			model: root.special ? 18 : 0

			delegate: Rectangle {
				required property int index

				x: parent.width / 2 - width / 2
				y: parent.height / 2 - height
				width: 60 * root.zoom
				height: Math.max(parent.width, parent.height) * 0.6
				transformOrigin: Item.Bottom
				rotation: index * 20 + spin.angle
				opacity: 0.09 * root.reveal
				gradient: Gradient {
					GradientStop {
						position: 0
						color: "transparent"
					}
					GradientStop {
						position: 1
						color: root.tint
					}
				}
			}
		}

		QtObject {
			id: spin

			property real angle: 0

			NumberAnimation on angle {
				running: root.special && root.visible
				from: 0
				to: 360
				duration: 30000
				loops: Animation.Infinite
			}
		}

		ColumnLayout {
			anchors.centerIn: parent
			spacing: 26 * root.zoom
			opacity: root.reveal
			scale: 0.85 + 0.15 * root.reveal

			StyledText {
				Layout.alignment: Qt.AlignHCenter
				text: (root.card.kick || `${root.card.rarity ?? "common"} unlocked`).toUpperCase()
				tone: root.tint
				surface: "black"
				font.pixelSize: 22 * root.zoom
				font.weight: Font.Bold
				font.letterSpacing: 6 * root.zoom
			}

			Rectangle {
				Layout.alignment: Qt.AlignHCenter
				Layout.preferredWidth: 400 * root.zoom
				Layout.preferredHeight: 572 * root.zoom
				radius: 32 * root.zoom
				border.width: 4 * root.zoom
				border.color: root.tint
				gradient: Gradient {
					GradientStop {
						position: 0
						color: root.card.rarity === "mythic" ? "#3a1630" : "#2a2420"
					}
					GradientStop {
						position: 1
						color: root.card.rarity === "mythic" ? "#120a10" : "#15110f"
					}
				}

				SequentialAnimation on scale {
					running: root.special && root.visible
					loops: Animation.Infinite

					NumberAnimation {
						to: 1.025
						duration: 1200
						easing.type: Easing.InOutSine
					}
					NumberAnimation {
						to: 1
						duration: 1200
						easing.type: Easing.InOutSine
					}
				}

				RowLayout {
					anchors.top: parent.top
					anchors.left: parent.left
					anchors.right: parent.right
					anchors.margins: 22 * root.zoom

					StyledText {
						Layout.fillWidth: true
						text: String(root.card.rarity ?? "").toUpperCase()
						tone: root.tint
						surface: "#2a2420"
						font.pixelSize: 18 * root.zoom
						font.weight: Font.Bold
						font.letterSpacing: 2 * root.zoom
					}

					StyledText {
						text: root.card.number ?? ""
						tone: root.tint
						surface: "#2a2420"
						font.pixelSize: 18 * root.zoom
						font.weight: Font.Bold
					}
				}

				Rectangle {
					x: 22 * root.zoom
					y: 70 * root.zoom
					width: parent.width - 44 * root.zoom
					height: 260 * root.zoom
					radius: 20 * root.zoom
					color: Qt.rgba(1, 1, 1, 0.04)

					Glyph {
						anchors.centerIn: parent
						icon: "dumbbell"
						size: 150 * root.zoom
						color: root.tint
						surface: "transparent"
					}
				}

				ColumnLayout {
					x: 22 * root.zoom
					y: 352 * root.zoom
					width: parent.width - 44 * root.zoom
					spacing: 10 * root.zoom

					StyledText {
						Layout.fillWidth: true
						text: `${root.card.name ?? ""}${root.card.foil ? " ✦" : ""}`
						tone: "white"
						surface: "#1f1a17"
						font.pixelSize: 38 * root.zoom
						font.weight: Font.Bold
						wrapMode: Text.Wrap
						maximumLineCount: 2
						elide: Text.ElideRight
					}

					StyledText {
						Layout.fillWidth: true
						visible: text !== ""
						text: root.card.sub ?? ""
						tone: Qt.rgba(1, 1, 1, 0.6)
						surface: "#1f1a17"
						font.pixelSize: 22 * root.zoom
						elide: Text.ElideRight
					}
				}

				StyledText {
					anchors.left: parent.left
					anchors.bottom: parent.bottom
					anchors.margins: 22 * root.zoom
					visible: text !== ""
					text: root.card.frame ?? ""
					tone: Qt.rgba(1, 1, 1, 0.35)
					surface: "#15110f"
					font.pixelSize: 18 * root.zoom
				}
			}
		}
	}
}

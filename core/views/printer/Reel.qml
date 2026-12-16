import QtQuick
import qs.style.theme
import qs.core.services
import qs.style.widgets

// A spool of the stock seen from the front: the flange, the filament wound
// on it in its colour – the winding shrinks toward the hub as it is used –
// and the hub. An empty one is only the flange, faded.
Item {
	id: root

	property color colour: "#808080"
	// what is left, 0…1
	property real percent: 1
	property bool empty: root.percent <= 0.001
	// the one in the printer turns while it prints
	property bool turning: false

	implicitWidth: 44
	implicitHeight: 44
	opacity: root.empty ? 0.45 : 1

	Item {
		id: body

		anchors.fill: parent

		RotationAnimation on rotation {
			running: root.turning && root.visible
			from: 0
			to: 360
			duration: 5000
			loops: Animation.Infinite
		}

		// the flange
		Rectangle {
			anchors.fill: parent
			radius: width / 2
			color: Theme.layer3
			border.width: 1
			border.color: Qt.alpha(Theme.fg, 0.12)
		}

		// the filament: from the hub (0.34) out to the flange's rim (0.94)
		Rectangle {
			id: wound

			anchors.centerIn: parent
			width: body.width * (0.34 + 0.6 * Math.max(0, Math.min(1, root.percent)))
			height: width
			radius: width / 2
			visible: !root.empty
			color: root.colour
			border.width: Math.max(1, body.width * 0.02)
			border.color: Qt.darker(root.colour, 1.25)

			Behavior on width {
				SpatialAnim {}
			}

			// the windings
			Repeater {
				model: 2

				delegate: Rectangle {
					required property int index

					anchors.centerIn: parent
					width: wound.width - (index + 1) * Math.max(4, body.width * 0.12)
					height: width
					radius: width / 2
					visible: width > body.width * 0.36
					color: "transparent"
					border.width: 1
					border.color: Qt.rgba(0, 0, 0, 0.12)
				}
			}
		}

		// the hub, with a notch to see it turn
		Rectangle {
			anchors.centerIn: parent
			width: body.width * 0.34
			height: width
			radius: width / 2
			color: Theme.layer2
			border.width: 1
			border.color: Qt.alpha(Theme.fg, 0.16)

			Rectangle {
				anchors.centerIn: parent
				width: parent.width * 0.42
				height: width
				radius: width / 2
				color: Theme.bg
			}

			Rectangle {
				anchors.horizontalCenter: parent.horizontalCenter
				y: 1
				width: Math.max(2, parent.width * 0.12)
				height: parent.height * 0.2
				radius: width / 2
				color: Theme.textFaint
			}
		}
	}
}

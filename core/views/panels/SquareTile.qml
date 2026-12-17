import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.style.widgets

// Small square toggle: icon over a short label. A click toggles; with
// details, a right click or a press and hold opens them.
Clickable {
	id: root

	property string icon: ""
	property string title: ""
	property bool active: false
	property bool hasDetails: false
	signal detailsRequested

	implicitHeight: 72
	radius: Theme.radius.large
	color: root.active ? Theme.primaryContainer : Theme.layer1
	tint: Theme.text
	pressedScale: 0.94
	acceptedButtons: root.hasDetails ? Qt.LeftButton | Qt.RightButton : Qt.LeftButton
	sound: root.active ? "toggleOff" : "toggleOn"
	onRightClicked: root.detailsRequested()

	Connections {
		target: root.stateLayer
		enabled: root.hasDetails

		function onPressAndHold() {
			root.detailsRequested();
		}
	}

	ColumnLayout {
		anchors.centerIn: parent
		width: parent.width - 8
		spacing: 6

		Rectangle {
			Layout.alignment: Qt.AlignHCenter
			Layout.preferredWidth: 34
			Layout.preferredHeight: 34
			radius: Theme.radius.medium
			color: root.active ? Theme.primary : Theme.layer3

			Behavior on color {
				ColorAnim {}
			}

			Glyph {
				anchors.centerIn: parent
				icon: root.icon
				size: 18
				color: root.active ? Theme.onPrimary : Theme.text
			}
		}

		StyledText {
			Layout.fillWidth: true
			text: root.title
			horizontalAlignment: Text.AlignHCenter
			elide: Text.ElideRight
			font.pixelSize: Theme.size.small
			font.weight: Font.Medium
		}
	}
}

import QtQuick
import QtQuick.Layouts
import qs.style.theme

// Header row of a panel: icon tile, title with an optional subtitle, extra
// actions in the slot, and the close button last.
RowLayout {
	id: root

	property string icon: ""
	property string title: ""
	property string subtitle: ""
	property color subtitleTone: Theme.textMuted
	property bool closable: true
	default property alias actions: slot.data

	signal closeRequested

	Layout.fillWidth: true
	Layout.preferredHeight: 34
	spacing: Theme.gap.sm + 2

	Rectangle {
		Layout.preferredWidth: 34
		Layout.preferredHeight: 34
		radius: Theme.radius.medium
		color: Theme.layer2

		Glyph {
			anchors.centerIn: parent
			icon: root.icon
			size: 17
		}
	}

	ColumnLayout {
		Layout.fillWidth: true
		Layout.alignment: Qt.AlignVCenter
		spacing: 0

		StyledText {
			Layout.fillWidth: true
			text: root.title
			font.pixelSize: Theme.size.title
			font.weight: Font.DemiBold
			elide: Text.ElideRight
		}

		StyledText {
			Layout.fillWidth: true
			visible: root.subtitle !== ""
			text: root.subtitle
			tone: root.subtitleTone
			font.pixelSize: Theme.size.small
			elide: Text.ElideRight
		}
	}

	RowLayout {
		id: slot

		spacing: Theme.gap.xs
	}

	IconButton {
		visible: root.closable
		implicitWidth: 30
		implicitHeight: 30
		variant: "ghost"
		icon: "close"
		tip: "Close"
		onClicked: root.closeRequested()
	}
}

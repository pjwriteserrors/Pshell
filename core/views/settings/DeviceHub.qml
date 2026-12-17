pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.style.widgets

// Settings › Devices: a card for every device page whose plugin is on, in
// sections, with whether the device is there; the full list of what the PC
// sees (DevicesPage) first. SettingsWindow hands over the sections.
SettingsPage {
	id: root

	// [{ label, devices: [{ id, label, icon, online }] }]
	property var sections: []
	readonly property int columns: Math.max(1, Math.floor((root.cardsWidth + 10) / 210))
	readonly property real cardsWidth: Math.min(root.maxWidth, root.flickable.width - 64)

	signal open(string page)

	title: "Devices"

	component DeviceCard: Clickable {
		id: card

		property string page: ""
		property string label: ""
		property string icon: ""
		property bool online: true
		property bool status: true

		Layout.preferredWidth: Math.floor((root.cardsWidth - (root.columns - 1) * 10) / root.columns)
		implicitHeight: 104
		radius: Theme.radius.large
		color: Theme.layer1
		pressedScale: 0.97
		onClicked: root.open(card.page)

		ColumnLayout {
			anchors.fill: parent
			anchors.margins: 14
			spacing: 10

			Rectangle {
				Layout.preferredWidth: 36
				Layout.preferredHeight: 36
				radius: Theme.radius.medium
				color: card.online && card.status ? Theme.primaryContainer : Theme.layer2

				Glyph {
					anchors.centerIn: parent
					icon: card.icon
					size: 18
					color: card.online && card.status ? Theme.primary : Theme.textMuted
				}
			}

			ColumnLayout {
				Layout.fillWidth: true
				spacing: 2

				StyledText {
					Layout.fillWidth: true
					text: card.label
					font.weight: Font.DemiBold
					elide: Text.ElideRight
				}

				RowLayout {
					visible: card.status
					spacing: 6

					Rectangle {
						Layout.preferredWidth: 6
						Layout.preferredHeight: 6
						radius: 3
						color: card.online ? Theme.success : Theme.layer3
					}

					StyledText {
						text: card.online ? "Connected" : "Not connected"
						tone: Theme.textMuted
						font.pixelSize: Theme.size.small
					}
				}
			}

			Item {
				Layout.fillHeight: true
			}
		}
	}

	GridLayout {
		id: grid

		Layout.fillWidth: true
		columns: root.columns
		columnSpacing: 10
		rowSpacing: 10

		DeviceCard {
			page: "devices"
			label: "All devices"
			icon: "devices"
			status: false
		}
	}

	Repeater {
		model: root.sections

		delegate: ColumnLayout {
			id: section

			required property var modelData

			Layout.fillWidth: true
			spacing: 8

			SectionLabel {
				text: section.modelData.label
			}

			GridLayout {
				Layout.fillWidth: true
				columns: root.columns
				columnSpacing: 10
				rowSpacing: 10

				Repeater {
					model: section.modelData.devices

					delegate: DeviceCard {
						required property var modelData

						page: modelData.id
						label: modelData.label
						icon: modelData.icon
						online: modelData.online
					}
				}
			}
		}
	}
}

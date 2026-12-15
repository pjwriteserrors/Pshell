pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// One filament of the file and the ACE slot it is printed from: the colour
// and material the slicer had in mind on the left, the spools of the ACE on
// the right. A spool of another material is marked.
RowLayout {
	id: root

	required property var filament
	property int picked: -1
	// a model is sliced for the slot's material: another one is no mistake
	property bool adapts: false
	signal pick(int slot)

	readonly property var slot: Printer.slot(root.picked)
	readonly property string grams: root.filament.grams !== undefined ? `${root.filament.grams} g` : root.filament.type || "Filament"
	readonly property bool mismatch: !root.adapts && root.slot !== null && String(root.slot.type).toLowerCase().split(" ")[0] !== String(root.filament.type).toLowerCase().split(" ")[0]

	spacing: 10

	Rectangle {
		Layout.preferredWidth: 24
		Layout.preferredHeight: 24
		radius: 12
		color: Printer.rgb(root.filament.color)
		border.width: 1
		border.color: Qt.alpha(Theme.fg, 0.18)
	}

	ColumnLayout {
		Layout.fillWidth: true
		spacing: 0

		StyledText {
			Layout.fillWidth: true
			text: root.filament.type || "Filament"
			font.pixelSize: Theme.size.body
			font.weight: Font.DemiBold
		}

		StyledText {
			Layout.fillWidth: true
			text: {
				if (!root.slot) return root.grams;
				if (root.slot.direct && !root.slot.loaded) return "No filament in the printer";
				if (root.mismatch) return `${root.slot.direct ? "The printer" : "Slot"} holds ${root.slot.type}`;
				const from = root.slot.direct ? "" : ` from slot ${root.slot.slot + 1}`;
				if (root.adapts) return `printed as ${root.slot.type}${from}`;
				return from ? `${root.grams} ·${from}` : root.grams;
			}
			tone: root.mismatch || (root.slot?.direct && !root.slot.loaded) ? Theme.warning : Theme.textMuted
			font.pixelSize: Theme.size.small
		}
	}

	Repeater {
		model: Printer.slots

		delegate: Item {
			id: holder

			required property var modelData
			readonly property bool empty: holder.modelData.type === ""

			Layout.preferredWidth: 30
			Layout.preferredHeight: 30

			Spool {
				anchors.fill: parent
				slot: holder.modelData
				chosen: holder.modelData.slot === root.picked
				scale: mouse.pressed ? 0.88 : (mouse.containsMouse && !holder.empty ? 1.1 : 1)
				opacity: holder.empty ? 0.5 : 1

				Behavior on scale {
					SpatialAnim {}
				}
			}

			MouseArea {
				id: mouse

				anchors.fill: parent
				hoverEnabled: true
				enabled: !holder.empty
				cursorShape: Qt.PointingHandCursor
				onClicked: root.pick(holder.modelData.slot)
			}
		}
	}
}

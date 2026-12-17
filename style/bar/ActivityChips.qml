import QtQuick
import qs.style.theme
import qs.core.services
import qs.style.widgets

// What runs for a while and is worth seeing: a screen recording, browser
// downloads, the file manager's copies, unpacking and uploads. One kind
// shows its own chip; several fold into one chip with the most important
// one's icon and the count, whose panel (ActivityPanel) lists them all.
// Nothing while nothing runs.
Row {
	id: root

	required property var bar
	readonly property bool several: BarActivity.kinds.length > 1

	spacing: 4
	// no visible binding here: the chips hide themselves, and a hidden row would hide them for good

	RecordingChip {
		id: recording

		bar: root.bar
		allowed: !root.several
	}

	DownloadChip {
		id: download

		bar: root.bar
		// an idle downloads button stays
		allowed: !root.several || BarActivity.downloadPhase === "idle"
	}

	FileJobChip {
		id: fileJob

		bar: root.bar
		allowed: !root.several
	}

	BarButton {
		id: summary

		readonly property bool rec: BarActivity.lead === "recording"
		readonly property var first: BarActivity.items[0] ?? null

		bar: root.bar
		panelId: "activity"
		tooltip: BarActivity.items.map(item => item.text !== "" ? `${item.name} · ${item.text}` : item.name).join("\n")
		padding: 4
		visible: width > 0.5
		implicitWidth: root.several ? capsule.width + summary.padding * 2 : 0
		clip: true
		onClicked: toggle()

		Behavior on implicitWidth {
			SpatialAnim {
				duration: Motion.medium
			}
		}

		Rectangle {
			id: capsule

			anchors.verticalCenter: parent.verticalCenter
			height: 26
			width: content.implicitWidth + 20
			radius: 13
			color: summary.rec ? Theme.dangerContainer : Theme.layer2
			opacity: root.several ? 1 : 0

			Behavior on opacity {
				Anim {}
			}

			Row {
				id: content

				anchors.centerIn: parent
				spacing: 7

				Glyph {
					anchors.verticalCenter: parent.verticalCenter
					icon: summary.first?.icon ?? "progress_clock"
					size: 15
					color: summary.rec ? Theme.danger : Theme.primary
				}

				StyledText {
					anchors.verticalCenter: parent.verticalCenter
					text: `${BarActivity.count} activities`
					tabular: true
					font.pixelSize: Theme.size.body
					font.weight: Font.DemiBold
				}
			}
		}
	}
}

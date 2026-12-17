pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// The bar's activities when several run at once (ActivityChips): each with
// its progress or time; a row leads where its own chip did.
Drawer {
	id: root

	panelId: "activity"
	panelWidth: 300
	padding: 10
	keyboard: false
	contentHeight: content.implicitHeight

	onShownChanged: if (root.shown && BarActivity.count === 0) Popups.close()

	Connections {
		target: BarActivity

		function onCountChanged() {
			if (root.shown && BarActivity.count === 0) Popups.close();
		}
	}

	function activate(kind) {
		const screen = Popups.screen;
		if (kind === "recording") {
			Recorder.stop();
			Popups.close();
		} else if (kind === "download") {
			// hangs where this panel hung: its own chip is folded away
			Popups.registerAnchor(screen, "downloads", Popups.anchorFor(screen, "activity"));
			Popups.open("downloads", screen);
		} else if (kind === "files") {
			Popups.close();
			Files.show({ paths: [], kind: "folders", newTab: false });
		}
	}

	ColumnLayout {
		id: content

		anchors.left: parent.left
		anchors.right: parent.right
		spacing: 2

		Repeater {
			model: BarActivity.items

			delegate: Clickable {
				id: row

				required property var modelData
				readonly property bool rec: row.modelData.kind === "recording"

				Layout.fillWidth: true
				implicitHeight: 48
				radius: Theme.radius.medium
				pressedScale: 0.97
				tip: row.rec ? "Stop recording" : ""
				onClicked: root.activate(row.modelData.kind)

				RowLayout {
					anchors.fill: parent
					anchors.leftMargin: 10
					anchors.rightMargin: 10
					spacing: 10

					Glyph {
						icon: row.modelData.icon
						size: 18
						color: row.rec ? Theme.danger : Theme.primary
					}

					ColumnLayout {
						Layout.fillWidth: true
						spacing: 5

						RowLayout {
							Layout.fillWidth: true
							spacing: 8

							StyledText {
								Layout.fillWidth: true
								text: row.modelData.name
								elide: Text.ElideRight
								font.pixelSize: Theme.size.label
								font.weight: Font.Medium
							}

							StyledText {
								visible: text !== ""
								text: row.modelData.text
								tabular: true
								font.pixelSize: Theme.size.small
								tone: row.rec ? Theme.text : Theme.textMuted
							}
						}

						// thin progress line
						Rectangle {
							Layout.fillWidth: true
							visible: row.modelData.ratio >= 0
							implicitHeight: 3
							radius: 1.5
							color: Qt.alpha(Theme.text, 0.16)

							Rectangle {
								width: parent.width * Math.max(0, Math.min(1, row.modelData.ratio))
								height: parent.height
								radius: parent.radius
								color: Theme.primary
							}
						}
					}

					Glyph {
						visible: row.rec
						icon: "stop"
						size: 16
						color: Theme.danger
					}
				}
			}
		}
	}
}

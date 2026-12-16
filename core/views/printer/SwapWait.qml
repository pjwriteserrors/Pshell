pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// Paused for a swap (Filament's plan waits): which spool to load, how much
// is still to print; which spool is in now – the planned one first, then the
// stock's of the same material by colour – and Hold to resume, which tells
// core the spool and lets the printer go on.
ColumnLayout {
	id: root

	readonly property var waiting: Filament.waiting
	readonly property var wanted: Filament.spool(root.waiting?.spool ?? "")
	property string chosen: ""
	readonly property string picked: root.chosen || (root.waiting?.spool ?? "")
	readonly property var choices: {
		const like = root.wanted ?? Filament.loadedSpool;
		const score = spool => (spool.id === root.waiting?.spool ? -1e6 : 0) + (like && Filament.baseOf(spool.material) !== Filament.baseOf(like.material) ? 1000 : 0) + (like ? Filament.distance(spool.colour, like.colour) : 0);
		return Filament.spools.filter(spool => !spool.empty && spool.id !== Filament.loaded || spool.id === root.waiting?.spool).sort((a, b) => score(a) - score(b)).slice(0, 4);
	}
	readonly property real rest: Filament.restFrom(root.waiting?.layer ?? Printer.layer)

	onWaitingChanged: root.chosen = ""
	spacing: 10

	Card {
		Layout.fillWidth: true
		Layout.fillHeight: true
		order: 0
		radius: Theme.radius.large
		color: Qt.tint(Theme.layer1, Qt.alpha(Theme.warning, 0.07))

		ColumnLayout {
			anchors.fill: parent
			anchors.margins: 14
			spacing: 6

			StyledText {
				text: `Paused · layer ${root.waiting?.layer ?? Printer.layer}`
				tone: Theme.warning
				font.pixelSize: Theme.size.label
				font.weight: Font.Bold
			}

			StyledText {
				Layout.fillWidth: true
				text: `Load ${root.wanted ? Filament.label(root.wanted) : "a spool"}`
				elide: Text.ElideRight
				font.pixelSize: Theme.size.heading + 2
				font.weight: Font.Bold
			}

			StyledText {
				Layout.fillWidth: true
				text: `${Math.round(root.rest)} g to go${Printer.secondsLeft > 0 ? ` · ${Format.duration(Printer.secondsLeft)}` : ""}`
				tone: Theme.textMuted
				font.pixelSize: Theme.size.label
				tabular: true
			}

			SectionLabel {
				Layout.topMargin: 8
				text: "Now in the printer"
			}

			Repeater {
				model: root.choices

				delegate: Clickable {
					id: choice

					required property var modelData
					readonly property bool on: choice.modelData.id === root.picked

					Layout.fillWidth: true
					Layout.preferredHeight: 46
					radius: Theme.radius.medium
					pressedScale: 0.98
					color: choice.on ? Theme.primarySoft : (choice.hovered ? Theme.layer2 : "transparent")
					border.width: choice.on ? 1.5 : 0
					border.color: Qt.alpha(Theme.primary, 0.6)
					onClicked: root.chosen = choice.modelData.id

					RowLayout {
						anchors.fill: parent
						anchors.leftMargin: 8
						anchors.rightMargin: 12
						spacing: 10

						Reel {
							Layout.preferredWidth: 32
							Layout.preferredHeight: 32
							colour: Filament.colour(choice.modelData)
							percent: choice.modelData.percent
						}

						StyledText {
							Layout.fillWidth: true
							text: Filament.label(choice.modelData)
							elide: Text.ElideRight
							font.pixelSize: Theme.size.body
							font.weight: Font.DemiBold
						}

						StyledText {
							text: `${Math.round(choice.modelData.left)} g`
							tone: Theme.textMuted
							font.pixelSize: Theme.size.label
							tabular: true
						}

						Glyph {
							icon: "check"
							size: 16
							color: Theme.primary
							opacity: choice.on ? 1 : 0
						}
					}
				}
			}

			Item {
				Layout.fillHeight: true
			}
		}
	}

	RowLayout {
		Layout.fillWidth: true
		spacing: 8

		HoldButton {
			Layout.fillWidth: true
			Layout.preferredHeight: 46
			text: "Hold to resume"
			holdText: "Resuming…"
			icon: "play"
			hold: 900
			enabled: Filament.online && root.picked !== ""
			onActivated: Filament.putIn(root.picked, true)
		}

		HoldButton {
			Layout.preferredWidth: 150
			Layout.preferredHeight: 46
			text: "Hold to stop"
			holdText: "Stopping…"
			icon: "stop"
			accent: Theme.danger
			onAccent: Theme.bg
			filled: false
			hold: 1200
			onActivated: Printer.stop()
		}
	}
}

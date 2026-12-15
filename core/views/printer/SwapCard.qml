pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// While it prints from a plan (Filament): the spool feeding, emptying live,
// the next swap counting down with its layer and time of day, the spool that
// comes then; Swap now pauses at the next layer for another spool.
Card {
	id: root

	readonly property var plan: Filament.plan
	readonly property var swap: Filament.nextSwap
	readonly property var feeding: {
		const layer = Math.max(1, root.plan?.layer ?? 1);
		const part = (root.plan?.segments ?? []).find(seg => seg.from <= layer && layer <= seg.to);
		return Filament.spool(part?.spool ?? Filament.loaded);
	}
	readonly property var next: Filament.spool(root.swap?.spool ?? "")
	property real clock: Date.now()
	readonly property real ahead: root.swap?.at ? Math.max(0, root.swap.at - root.clock) / 1000 : -1

	radius: Theme.radius.large
	color: Qt.tint(Theme.layer1, Qt.alpha(root.ahead >= 0 && root.ahead < 900 ? Theme.warning : Printer.hot, 0.06))

	Timer {
		interval: 1000
		repeat: true
		running: root.visible && root.swap !== null
		onTriggered: root.clock = Date.now()
	}

	RowLayout {
		anchors.fill: parent
		anchors.leftMargin: 14
		anchors.rightMargin: 14
		spacing: 14

		Reel {
			Layout.preferredWidth: 56
			Layout.preferredHeight: 56
			colour: Filament.colour(root.feeding)
			percent: root.feeding?.percent ?? 0
			turning: Printer.printing && !Printer.paused
		}

		ColumnLayout {
			Layout.preferredWidth: 120
			spacing: 0

			StyledText {
				Layout.fillWidth: true
				text: Filament.label(root.feeding) || "Spool"
				elide: Text.ElideRight
				font.pixelSize: Theme.size.label
				font.weight: Font.DemiBold
			}

			StyledText {
				text: `${Math.round(root.feeding?.left ?? 0)} g`
				tone: (root.feeding?.low ?? false) ? Theme.warning : Theme.text
				font.pixelSize: Theme.size.heading + 2
				font.weight: Font.Bold
				tabular: true
			}
		}

		Rectangle {
			Layout.preferredWidth: 1
			Layout.fillHeight: true
			Layout.topMargin: 14
			Layout.bottomMargin: 14
			color: Theme.outline
			visible: root.swap !== null
		}

		ColumnLayout {
			Layout.fillWidth: true
			spacing: 0
			visible: root.swap !== null

			SectionLabel {
				text: root.swap?.change ? "Colour change" : "Spool swap"
			}

			StyledText {
				text: root.ahead < 0 ? "–" : (root.ahead < 60 ? "now" : Format.duration(Math.round(root.ahead / 60) * 60))
				tone: root.ahead >= 0 && root.ahead < 900 ? Theme.warning : Theme.text
				font.pixelSize: Theme.size.heading + 2
				font.weight: Font.Bold
				tabular: true
			}

			StyledText {
				Layout.fillWidth: true
				text: `layer ${root.swap?.layer ?? 0}${root.swap?.at ? ` · ${Filament.at(root.swap.at)}` : ""}`
				elide: Text.ElideRight
				tone: Theme.textMuted
				font.pixelSize: Theme.size.small
				tabular: true
			}
		}

		ColumnLayout {
			Layout.preferredWidth: 110
			spacing: 2
			visible: root.swap !== null

			StyledText {
				text: "next"
				tone: Theme.textMuted
				font.pixelSize: Theme.size.small
			}

			RowLayout {
				spacing: 6

				Reel {
					Layout.preferredWidth: 22
					Layout.preferredHeight: 22
					visible: root.next !== null
					colour: Filament.colour(root.next)
					percent: root.next?.percent ?? 0
				}

				StyledText {
					Layout.fillWidth: true
					text: root.next ? Filament.label(root.next) : "No spool"
					elide: Text.ElideRight
					tone: root.next ? Theme.text : Theme.danger
					font.pixelSize: Theme.size.label
					font.weight: Font.DemiBold
				}
			}
		}

		Item {
			Layout.fillWidth: true
			visible: root.swap === null
		}

		TextButton {
			Layout.preferredHeight: 38
			text: "Swap now"
			icon: "swap_horizontal"
			confirm: true
			enabled: Filament.online && Printer.printing && !Printer.paused
			onActivated: Filament.swapNow("")
		}
	}
}

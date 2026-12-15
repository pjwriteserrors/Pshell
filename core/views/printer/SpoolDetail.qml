pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// One spool of the stock: big, what is left in grams, metres and euros, when
// it was weighed, opened and dried, the jobs it still fits, what it printed;
// weigh it, put it in the printer, print its label, edit it.
ColumnLayout {
	id: root

	property var spool: null
	readonly property string colour: Filament.colour(root.spool)
	signal weigh
	signal edit

	spacing: 8

	Flickable {
		id: flick

		Layout.fillWidth: true
		Layout.fillHeight: true
		contentHeight: body.implicitHeight
		clip: true
		boundsBehavior: Flickable.StopAtBounds
		ScrollBar.vertical: ThinScrollBar {}

		ColumnLayout {
			id: body

			width: flick.width
			spacing: 4

			// the spool, in a glow of its colour
			Item {
				Layout.fillWidth: true
				Layout.preferredHeight: 108

				Rectangle {
					anchors.centerIn: parent
					width: 150
					height: 104
					radius: 52
					color: Qt.alpha(root.colour, 0.16)
				}

				Reel {
					anchors.centerIn: parent
					width: 96
					height: 96
					colour: root.colour
					percent: root.spool?.percent ?? 0
					turning: (root.spool?.loaded ?? false) && Printer.printing && !Printer.paused
				}
			}

			StyledText {
				Layout.fillWidth: true
				horizontalAlignment: Text.AlignHCenter
				text: root.spool?.name || root.spool?.material || ""
				elide: Text.ElideRight
				font.pixelSize: Theme.size.heading
				font.weight: Font.Bold
			}

			StyledText {
				Layout.fillWidth: true
				horizontalAlignment: Text.AlignHCenter
				text: [root.spool?.material, root.spool?.brand, root.spool?.loaded ? "in the printer" : ""].filter(part => !!part).join(" · ")
				elide: Text.ElideRight
				tone: (root.spool?.loaded ?? false) ? Theme.primary : Theme.textMuted
				font.pixelSize: Theme.size.label
			}

			RowLayout {
				Layout.fillWidth: true
				Layout.topMargin: 8
				spacing: 8

				StyledText {
					text: `${Math.round(root.spool?.left ?? 0)} g`
					font.pixelSize: Theme.size.display
					font.weight: Font.Bold
					tabular: true
				}

				StyledText {
					Layout.fillWidth: true
					Layout.alignment: Qt.AlignBottom
					Layout.bottomMargin: 5
					horizontalAlignment: Text.AlignRight
					text: `≈ ${Math.round(Filament.metres(root.spool))} m · ${Filament.money(root.spool?.value)}`
					tone: Theme.textMuted
					font.pixelSize: Theme.size.label
					tabular: true
				}
			}

			Item {
				Layout.fillWidth: true
				Layout.preferredHeight: 8

				Rectangle {
					anchors.fill: parent
					radius: 4
					color: Theme.layer3
				}

				Rectangle {
					width: parent.width * Math.max(0.02, root.spool?.percent ?? 0)
					height: parent.height
					radius: 4
					color: (root.spool?.low ?? false) ? Theme.warning : root.colour
					border.width: 1
					border.color: Qt.alpha(Theme.fg, 0.12)

					Behavior on width {
						SpatialAnim {}
					}
				}
			}

			RowLayout {
				Layout.fillWidth: true

				StyledText {
					Layout.fillWidth: true
					text: Filament.ago(root.spool?.weighed)
					tone: Theme.textMuted
					font.pixelSize: Theme.size.small
				}

				StyledText {
					text: `${Math.round(root.spool?.net ?? 0)} g`
					tone: Theme.textMuted
					font.pixelSize: Theme.size.small
					tabular: true
				}
			}

			Flow {
				Layout.fillWidth: true
				Layout.topMargin: 6
				spacing: 6

				Repeater {
					model: {
						const s = root.spool;
						if (!s) return [];
						const out = [{ text: `Opened ${Filament.day(s.opened)}` }, { text: `Dried ${Filament.day(s.dried)}`, warn: s.dry }];
						if (s.profile) out.push({ text: s.profile });
						if (s.dry) out.push({ text: "Dry first", warn: true });
						return out;
					}

					delegate: Rectangle {
						id: fact

						required property var modelData

						width: factText.implicitWidth + 18
						height: 26
						radius: 9
						color: fact.modelData.warn ? Qt.alpha(Theme.warning, 0.16) : Theme.layer2

						StyledText {
							id: factText

							anchors.centerIn: parent
							width: Math.min(implicitWidth, 260)
							text: fact.modelData.text
							elide: Text.ElideRight
							tone: fact.modelData.warn ? Theme.warning : Theme.text
							font.pixelSize: Theme.size.small
						}
					}
				}
			}

			SectionLabel {
				Layout.topMargin: 10
				visible: (root.spool?.fits ?? []).length > 0
				text: "Fits"
			}

			Repeater {
				model: (root.spool?.fits ?? []).slice(0, 4)

				delegate: RowLayout {
					id: fit

					required property string modelData
					readonly property var job: Printer.jobs.find(job => Printer.title(job) === fit.modelData) ?? null

					Layout.fillWidth: true
					spacing: 8

					StyledText {
						Layout.fillWidth: true
						text: fit.modelData
						elide: Text.ElideRight
						font.pixelSize: Theme.size.label
					}

					StyledText {
						visible: fit.job !== null
						text: `${Math.round(fit.job?.meta?.grams ?? 0)} g`
						tone: Theme.textMuted
						font.pixelSize: Theme.size.small
						tabular: true
					}
				}
			}

			SectionLabel {
				Layout.topMargin: 10
				visible: printed.count > 0
				text: "Last prints"
			}

			Repeater {
				id: printed

				model: (root.spool?.log ?? []).filter(entry => entry.kind === "print").slice(-3).reverse()

				delegate: RowLayout {
					id: entry

					required property var modelData

					Layout.fillWidth: true
					spacing: 8

					StyledText {
						Layout.fillWidth: true
						text: entry.modelData.name || "Print"
						elide: Text.ElideRight
						font.pixelSize: Theme.size.label
					}

					StyledText {
						text: `${Math.round(entry.modelData.grams)} g`
						tone: Theme.textMuted
						font.pixelSize: Theme.size.small
						tabular: true
					}
				}
			}
		}
	}

	GridLayout {
		Layout.fillWidth: true
		columns: 2
		columnSpacing: 8
		rowSpacing: 8

		TextButton {
			Layout.fillWidth: true
			icon: "scale"
			text: "Weigh"
			enabled: Filament.online && root.spool !== null
			onActivated: root.weigh()
		}

		TextButton {
			Layout.fillWidth: true
			icon: "swap_horizontal"
			text: (root.spool?.loaded ?? false) ? "In the printer" : "Swap"
			variant: (root.spool?.loaded ?? false) ? "ghost" : "tonal"
			enabled: Filament.online && root.spool !== null && !root.spool.loaded && !root.spool.empty && !Printer.printing
			onActivated: Filament.putIn(root.spool.id, false)
		}

		TextButton {
			Layout.fillWidth: true
			icon: "qrcode"
			text: "Label"
			enabled: root.spool !== null
			onActivated: Filament.labels([root.spool.id])
		}

		TextButton {
			Layout.fillWidth: true
			icon: "pencil_outline"
			text: "Edit"
			enabled: Filament.online && root.spool !== null
			onActivated: root.edit()
		}
	}
}

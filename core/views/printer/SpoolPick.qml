pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// A spool of the stock, picked for a print: its reel, name and a line about
// it; a click lists the others (the same material first, nearest colour).
Clickable {
	id: root

	property string spoolId: ""
	property string detail: ""
	property var exclude: []
	property bool warn: false
	// the spool to sort the list by (its material and colour first)
	property string like: root.spoolId
	readonly property var spool: Filament.spool(root.spoolId)
	signal picked(string id)

	implicitHeight: 48
	radius: Theme.radius.medium
	pressedScale: 0.98
	color: root.hovered ? Theme.layer2 : "transparent"
	onClicked: list.open()

	RowLayout {
		anchors.fill: parent
		anchors.leftMargin: 4
		anchors.rightMargin: 8
		spacing: 10

		Reel {
			Layout.preferredWidth: 38
			Layout.preferredHeight: 38
			visible: root.spool !== null
			colour: Filament.colour(root.spool)
			percent: root.spool?.percent ?? 0
		}

		Rectangle {
			Layout.preferredWidth: 38
			Layout.preferredHeight: 38
			visible: root.spool === null
			radius: 19
			color: "transparent"
			border.width: 1.5
			border.color: root.warn ? Theme.danger : Theme.textFaint

			Glyph {
				anchors.centerIn: parent
				icon: root.warn ? "alert_outline" : "plus"
				size: 16
				color: root.warn ? Theme.danger : Theme.textMuted
			}
		}

		ColumnLayout {
			Layout.fillWidth: true
			spacing: 0

			StyledText {
				Layout.fillWidth: true
				text: root.spool ? Filament.label(root.spool) : (root.warn ? "No spool" : "Spool")
				elide: Text.ElideRight
				font.pixelSize: Theme.size.body
				font.weight: Font.DemiBold
			}

			StyledText {
				Layout.fillWidth: true
				text: root.detail
				elide: Text.ElideRight
				tone: root.warn ? Theme.danger : Theme.textMuted
				font.pixelSize: Theme.size.small
			}
		}

		Glyph {
			icon: "chevron_down"
			size: 16
			color: Theme.textMuted
		}
	}

	PickList {
		id: list

		y: root.height + 4
		width: Math.max(280, root.width)
		current: root.spoolId
		placeholder: "Spool"
		entries: {
			const like = Filament.spool(root.like);
			const score = spool => like ? (Filament.baseOf(spool.material) === Filament.baseOf(like.material) ? 0 : 1000) + Filament.distance(spool.colour, like.colour) : -spool.left;
			return Filament.spools.filter(spool => !spool.empty && !root.exclude.includes(spool.id)).sort((a, b) => score(a) - score(b)).map(spool => ({
						value: spool.id,
						label: Filament.label(spool),
						detail: `${spool.material}${spool.brand ? ` · ${spool.brand}` : ""} · ${Math.round(spool.left)} g${spool.loaded ? " · in the printer" : ""}`,
						icon: spool.loaded ? "printer_3d" : "circle"
					}));
		}
		onPicked: value => root.picked(String(value))
	}
}

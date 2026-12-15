pragma ComponentBehavior: Bound

import QtQuick
import qs.style.theme
import qs.core.services
import qs.style.widgets

// The forecast along the time of the print: one band per spool in its
// colour (a part no spool covers striped red), the night shaded, a mark at
// each swap with its layer and time of day, the hours below.
Item {
	id: root

	// core's forecast { segments, swaps, seconds }, the curve { seconds per layer }, when it starts (ms)
	property var result: null
	property var curve: null
	property real start: Date.now()
	readonly property var seconds: root.curve?.seconds ?? []
	readonly property real total: Math.max(1, Number(root.result?.seconds ?? root.seconds[root.seconds.length - 1] ?? 1))

	function secondsAt(layer) {
		return layer <= 1 ? 0 : Number(root.seconds[layer - 2] ?? 0);
	}

	function pos(secs) {
		return Math.max(0, Math.min(1, secs / root.total)) * root.width;
	}

	implicitHeight: 30 + 22

	// the night, from 22:00 to 07:00
	Repeater {
		model: {
			const out = [];
			const end = root.start + root.total * 1000;
			const day = new Date(root.start);
			day.setHours(22, 0, 0, 0);
			for (let from = day.getTime() - 86400000; from < end; from += 86400000) {
				const to = from + 9 * 3600000;
				if (to <= root.start) continue;
				out.push({ from: Math.max(0, (from - root.start) / 1000), to: Math.min(root.total, (to - root.start) / 1000) });
			}
			return out;
		}

		delegate: Rectangle {
			required property var modelData

			x: root.pos(modelData.from)
			y: -4
			width: root.pos(modelData.to) - root.pos(modelData.from)
			height: 38
			radius: 8
			color: Qt.alpha("#7888ff", 0.14)
		}
	}

	Item {
		id: track

		width: parent.width
		height: 30

		Repeater {
			model: root.result?.segments ?? []

			delegate: Rectangle {
				id: band

				required property var modelData
				required property int index
				readonly property var spool: Filament.spool(band.modelData.spool)
				readonly property real from: root.secondsAt(band.modelData.from)
				readonly property real to: Number(root.seconds[band.modelData.to - 1] ?? root.total)
				readonly property bool first: band.index === 0
				readonly property bool last: band.index === (root.result?.segments ?? []).length - 1

				x: root.pos(band.from) + (band.first ? 0 : 1.5)
				width: Math.max(2, root.pos(band.to) - root.pos(band.from) - (band.first ? 0 : 1.5) - (band.last ? 0 : 1.5))
				height: track.height
				topLeftRadius: band.first ? 15 : 3
				bottomLeftRadius: band.first ? 15 : 3
				topRightRadius: band.last ? 15 : 3
				bottomRightRadius: band.last ? 15 : 3
				color: band.modelData.missing ? Qt.alpha(Theme.danger, 0.3) : Filament.colour(band.spool)
				border.width: 1
				border.color: band.modelData.missing ? Theme.danger : Qt.alpha(Theme.fg, 0.14)
				clip: true

				StyledText {
					anchors.verticalCenter: parent.verticalCenter
					x: 10
					width: parent.width - 16
					text: band.modelData.missing ? `${Math.round(band.modelData.grams)} g missing` : `${Filament.label(band.spool)} · ${Math.round(band.modelData.grams)} g`
					elide: Text.ElideRight
					visible: parent.width > 60
					color: band.modelData.missing ? Theme.danger : (Qt.color(Filament.colour(band.spool)).hslLightness > 0.6 ? "#202020" : "#ffffff")
					font.pixelSize: Theme.size.small
					font.weight: Font.Bold
				}
			}
		}
	}

	// a mark at each swap, its layer and time above it
	Repeater {
		model: root.result?.swaps ?? []

		delegate: Item {
			id: mark

			required property var modelData
			readonly property real at: root.start + mark.modelData.seconds * 1000

			x: root.pos(mark.modelData.seconds)
			width: 0
			height: track.height

			Rectangle {
				x: -1
				y: -8
				width: 2
				height: track.height + 16
				radius: 1
				color: Theme.fg
			}

			Rectangle {
				x: Math.max(-mark.x, Math.min(root.width - mark.x - width, -width / 2))
				y: -26
				width: markText.implicitWidth + 14
				height: 18
				radius: 7
				color: Theme.fg

				StyledText {
					id: markText

					anchors.centerIn: parent
					text: `${mark.modelData.change ? "Change" : "Swap"} · layer ${mark.modelData.layer} · ${Filament.at(mark.at)}`
					color: Theme.bg
					font.pixelSize: Theme.size.tiny
					font.weight: Font.Bold
				}
			}
		}
	}

	// the hours: start, three between, the end
	Repeater {
		model: 5

		delegate: StyledText {
			required property int index

			readonly property real secs: root.total * index / 4

			y: track.height + 6
			x: index === 0 ? 0 : (index === 4 ? root.width - width : root.pos(secs) - width / 2)
			text: Filament.at(root.start + secs * 1000)
			tone: Theme.textMuted
			font.pixelSize: Theme.size.tiny
			tabular: true
		}
	}
}

pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// Colour changes by height: the part as a stack of its colours beside the
// list – the spool it starts with, each change at its layer with the spool
// and when it comes – and a field for another layer. The same pause as a
// spool swap, on purpose.
RowLayout {
	id: root

	// the SpoolPlan this edits (spoolId, changes, curve, result)
	property var plan: null
	readonly property int layers: root.plan?.curve?.layers?.length ?? 0
	readonly property var parts: {
		const starts = [{ spool: root.plan?.spoolId ?? "", from: 1 }].concat(root.plan?.changes ?? []);
		return starts.map((part, i) => ({ spool: part.spool, from: part.from, to: i + 1 < starts.length ? starts[i + 1].from - 1 : root.layers }));
	}
	readonly property var materials: root.parts.map(part => Filament.baseOf(Filament.spool(part.spool)?.material ?? "")).filter((value, i, all) => all.indexOf(value) === i)

	function secondsAt(layer) {
		const seconds = root.plan?.curve?.seconds ?? [];
		return layer <= 1 ? 0 : Number(seconds[layer - 2] ?? 0);
	}

	function gramsOf(from) {
		return (root.plan?.result?.segments ?? []).filter(seg => seg.from >= from && seg.to <= (root.parts.find(part => part.from === from)?.to ?? from)).reduce((sum, seg) => sum + Number(seg.grams), 0);
	}

	function setSpool(from, id) {
		if (from === 1) root.plan.pickSpool(id);
		else root.plan.changes = root.plan.changes.map(change => change.from === from ? { spool: id, from } : change);
	}

	function add(layer) {
		const at = Math.round(layer);
		if (!(at > 1 && at <= root.layers) || root.plan.changes.some(change => change.from === at)) return;
		root.plan.changes = root.plan.changes.concat([{ spool: root.plan.spoolId, from: at }]).sort((a, b) => a.from - b.from);
	}

	spacing: 12

	// the part, bottom up
	Rectangle {
		Layout.preferredWidth: 96
		Layout.preferredHeight: 150
		Layout.alignment: Qt.AlignTop
		radius: 12
		color: Theme.layer2
		clip: true

		Repeater {
			model: root.parts

			delegate: Rectangle {
				id: band

				required property var modelData
				readonly property real share: root.layers > 0 ? (band.modelData.to - band.modelData.from + 1) / root.layers : 0
				readonly property real below: root.layers > 0 ? (band.modelData.from - 1) / root.layers : 0

				width: parent.width
				height: parent.height * band.share
				y: parent.height * (1 - band.below - band.share)
				color: Filament.colour(Filament.spool(band.modelData.spool))
				border.width: 1
				border.color: Qt.alpha(Theme.fg, 0.12)

				StyledText {
					anchors.centerIn: parent
					visible: parent.height > 16
					text: `${band.modelData.from}–${band.modelData.to}`
					color: Qt.color(band.color).hslLightness > 0.6 ? "#202020" : "#ffffff"
					font.pixelSize: Theme.size.tiny
					font.weight: Font.Bold
				}
			}
		}
	}

	ColumnLayout {
		Layout.fillWidth: true
		Layout.alignment: Qt.AlignTop
		spacing: 4

		Repeater {
			model: root.parts

			delegate: RowLayout {
				id: part

				required property var modelData
				required property int index
				readonly property var spool: Filament.spool(part.modelData.spool)

				Layout.fillWidth: true
				spacing: 6

				StyledText {
					Layout.preferredWidth: 40
					text: part.index === 0 ? "Start" : `L ${part.modelData.from}`
					font.pixelSize: Theme.size.small
					font.weight: Font.Bold
				}

				SpoolPick {
					Layout.fillWidth: true
					Layout.preferredHeight: 44
					spoolId: part.modelData.spool
					detail: {
						const grams = Math.round(root.gramsOf(part.modelData.from));
						if (part.index === 0) return `${grams} g of ${Math.round(part.spool?.left ?? 0)}`;
						return `+${Format.duration(root.secondsAt(part.modelData.from))} · ${grams} g`;
					}
					onPicked: id => root.setSpool(part.modelData.from, id)
				}

				IconButton {
					Layout.preferredWidth: 28
					Layout.preferredHeight: 28
					visible: part.index > 0
					icon: "close"
					onClicked: root.plan.changes = root.plan.changes.filter(change => change.from !== part.modelData.from)
				}
			}
		}

		StyledText {
			Layout.fillWidth: true
			visible: root.materials.length > 1
			text: {
				const baseOf = part => Filament.baseOf(Filament.spool(part.spool)?.material ?? "");
				const first = root.parts.length > 0 ? baseOf(root.parts[0]) : "";
				const odd = root.parts.filter(part => baseOf(part) !== first);
				if (odd.length === 0) return "";
				return `${odd.map(part => Filament.label(Filament.spool(part.spool))).join(", ")} ${odd.length > 1 ? "are" : "is"} ${baseOf(odd[0])} · the rest ${first}`;
			}
			tone: Theme.warning
			font.pixelSize: Theme.size.small
		}

		RowLayout {
			Layout.fillWidth: true
			Layout.topMargin: 4
			spacing: 6

			Field {
				id: layer

				Layout.fillWidth: true
				Layout.preferredHeight: 34
				color: Theme.layer2
				icon: "layers_outline"
				placeholder: `Change at layer (2–${root.layers})`
				clearable: false
				onAccepted: {
					root.add(Number(layer.text));
					layer.text = "";
				}
			}

			IconButton {
				Layout.preferredWidth: 34
				Layout.preferredHeight: 34
				icon: "plus"
				variant: "tonal"
				enabled: Number(layer.text) > 1 && Number(layer.text) <= root.layers
				onClicked: {
					root.add(Number(layer.text));
					layer.text = "";
				}
			}
		}
	}
}

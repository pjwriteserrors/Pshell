pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// Launcher >fil: the spools at home (Filament, pshell-core); typing narrows
// them by name, material, brand or colour ("black"). The one in the printer
// comes first. Enter shows a spool on the printer's Filament page; below
// them weighing the spool in the printer and adding one.
Item {
	id: root

	property string argument: ""
	property bool active: false
	property int currentIndex: 0

	readonly property string words: root.argument.trim().toLowerCase()

	function matches(spool) {
		if (root.words === "") return true;
		const text = `${spool.name} ${spool.material} ${spool.brand} ${Filament.colourWord(spool.colour)} ${spool.colour}`.toLowerCase();
		return root.words.split(/\s+/).every(word => text.includes(word));
	}

	readonly property var rows: {
		const spools = Filament.spools.filter(spool => root.matches(spool)).sort((a, b) => (b.loaded - a.loaded) || (a.empty - b.empty) || (a.left - b.left)).slice(0, 40).map(spool => ({ kind: "spool", spool }));
		const actions = [
			{ kind: "action", id: "weigh", title: "Weigh the spool in the printer", icon: "scale", words: "weigh scale left", shown: Filament.loadedSpool !== null },
			{ kind: "action", id: "add", title: "Add spool", icon: "plus", words: "add new spool buy", shown: true },
			{ kind: "action", id: "page", title: "Filament", icon: "printer_3d", words: "page stock printer", shown: true }
		].filter(action => action.shown && (root.words === "" || `${action.title} ${action.words}`.toLowerCase().includes(root.words)));
		return spools.concat(actions);
	}

	signal closeRequested

	onActiveChanged: {
		if (root.active) {
			root.currentIndex = 0;
			Filament.load();
		}
	}
	onRowsChanged: root.currentIndex = Math.max(0, Math.min(root.currentIndex, root.rows.length - 1))

	function move(delta) {
		root.select(root.currentIndex + delta);
	}

	function select(index) {
		if (root.rows.length === 0) return;
		root.currentIndex = Math.max(0, Math.min(root.rows.length - 1, index));
		list.positionViewAtIndex(root.currentIndex, ListView.Contain);
	}

	function handleKey(event) {
		return false;
	}

	function cancel() {
		return false;
	}

	function activate(modifiers) {
		const row = root.rows[root.currentIndex];
		if (row) root.run(row);
	}

	function run(row) {
		root.closeRequested();
		later.row = row;
		later.restart();
	}

	// once the launcher has gone, the panel takes the keyboard
	Timer {
		id: later

		property var row: null
		interval: Motion.medium
		onTriggered: {
			const row = later.row;
			if (!row) return;
			if (row.kind === "spool") Filament.show("show", row.spool.id);
			else if (row.id === "weigh") Filament.show("weigh", Filament.loaded);
			else if (row.id === "add") Filament.show("add", "");
			else Filament.show("show", "");
		}
	}

	ColumnLayout {
		anchors.fill: parent
		spacing: 8

		RowLayout {
			Layout.fillWidth: true
			Layout.leftMargin: 6
			Layout.rightMargin: 6
			spacing: 8

			Glyph {
				icon: Filament.online ? "printer_3d_nozzle" : "lan_disconnect"
				size: 16
				color: Filament.online ? Theme.primary : Theme.textSubtle
			}

			StyledText {
				Layout.fillWidth: true
				text: Filament.online ? `${Filament.stock.count ?? 0} spools · ${Filament.grams(Filament.stock.grams ?? 0)} · ${Filament.money(Filament.stock.value)}` : "Core is not reachable"
				tone: Theme.textMuted
				font.pixelSize: Theme.size.small
				elide: Text.ElideRight
			}
		}

		Item {
			Layout.fillWidth: true
			Layout.fillHeight: true

			EmptyState {
				anchors.centerIn: parent
				visible: root.rows.length === 0
				icon: "magnify"
				title: "No spool like that"
			}

			ListView {
				id: list

				anchors.fill: parent
				visible: root.rows.length > 0
				clip: true
				spacing: 2
				model: root.rows
				currentIndex: root.currentIndex
				boundsBehavior: Flickable.StopAtBounds
				ScrollBar.vertical: ThinScrollBar {}

				delegate: ListItem {
					id: row

					required property var modelData
					required property int index

					readonly property var spool: row.modelData.spool ?? null

					width: list.width
					selected: root.currentIndex === row.index
					icon: row.spool ? "" : row.modelData.icon
					leading: row.spool !== null ? spoolDot : null
					title: row.spool ? Filament.label(row.spool) : row.modelData.title
					subtitle: {
						const s = row.spool;
						if (!s) return "";
						const state = s.loaded ? "in the printer" : (s.empty ? "empty" : (s.opened ? `opened ${Filament.day(s.opened)}` : "sealed"));
						return [s.material, s.brand, state].filter(part => !!part).join(" · ");
					}
					onPointed: root.currentIndex = row.index
					onClicked: root.run(row.modelData)

					Component {
						id: spoolDot

						Rectangle {
							anchors.fill: parent
							radius: width / 2
							color: Filament.colour(row.spool)
							border.width: 1
							border.color: Qt.alpha(Theme.fg, 0.2)
							opacity: (row.spool?.empty ?? false) ? 0.4 : 1
						}
					}

					StyledText {
						visible: row.spool !== null
						text: `${Math.round(row.spool?.left ?? 0)} g`
						tone: (row.spool?.low ?? false) ? Theme.warning : Theme.textMuted
						font.pixelSize: Theme.size.label
						font.weight: Font.DemiBold
						tabular: true
					}
				}
			}
		}
	}
}

pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// The spools at home (Filament, pshell-core), in place of the ACE while none
// is connected: a list grouped by material – colour, brand, what is left,
// opened, worth – filtered (all, low, to dry), searched and sorted, the
// empty ones folded at the end; the picked spool on the right with what it
// fits and what it printed; weighing, adding and editing in a popover.
Item {
	id: root

	// the page shows: its cards rise in again
	property bool current: true
	property string filter: "all"
	property string sort: "left"
	property bool emptiesOpen: false
	property string selected: ""
	readonly property string query: search.text.trim().toLowerCase()

	readonly property var sorts: [
		{ value: "left", label: "Least left" },
		{ value: "name", label: "Name" },
		{ value: "colour", label: "Colour" },
		{ value: "new", label: "Newest" }
	]

	function matches(spool) {
		if (root.query === "") return true;
		const words = `${spool.name} ${spool.material} ${spool.brand} ${spool.colour} ${Filament.colourWord(spool.colour)} ${spool.profile} ${spool.note}`.toLowerCase();
		return root.query.split(/\s+/).every(word => words.includes(word));
	}

	function hue(hex) {
		return Qt.color(hex).hsvHue;
	}

	function ordered(list) {
		const by = {
			left: (a, b) => a.left - b.left,
			name: (a, b) => String(a.name).localeCompare(String(b.name)),
			colour: (a, b) => root.hue(a.colour) - root.hue(b.colour) || Qt.color(a.colour).hsvValue - Qt.color(b.colour).hsvValue,
			new: (a, b) => Number(b.created ?? 0) - Number(a.created ?? 0)
		}[root.sort];
		return list.slice().sort(by);
	}

	readonly property var found: Filament.spools.filter(spool => root.matches(spool))
	readonly property var lowCount: Filament.spools.filter(spool => spool.low).length
	readonly property var dryCount: Filament.spools.filter(spool => spool.dry).length
	readonly property var empties: root.found.filter(spool => spool.empty)

	// group heads, spools and the folded empty ones, as the list shows them
	readonly property var rows: {
		const full = root.found.filter(spool => !spool.empty && (root.filter === "all" || (root.filter === "low" ? spool.low : spool.dry)));
		const groups = {};
		for (const spool of full) {
			const key = spool.material || "Filament";
			groups[key] = groups[key] ?? [];
			groups[key].push(spool);
		}
		const out = [];
		// the material with the most on the shelf first
		const weight = name => groups[name].reduce((sum, spool) => sum + spool.left, 0);
		for (const name of Object.keys(groups).sort((a, b) => weight(b) - weight(a))) {
			const list = root.ordered(groups[name]);
			const grams = weight(name);
			out.push({ kind: "group", name, detail: `${list.length} ${list.length === 1 ? "spool" : "spools"} · ${Filament.grams(grams)}` });
			for (const spool of list) out.push({ kind: "spool", spool });
		}
		if (root.filter === "all" && root.empties.length > 0) {
			out.push({ kind: "empties", count: root.empties.length, names: root.empties.map(spool => `${spool.name || "Spool"} ${Filament.baseOf(spool.material)}`).join(", ") });
			if (root.emptiesOpen) for (const spool of root.ordered(root.empties)) out.push({ kind: "spool", spool });
		}
		return out;
	}

	// the spool on the right: the picked one, else the one in the printer, else the first
	readonly property var picked: Filament.spool(root.selected) ?? Filament.loadedSpool ?? (root.rows.find(row => row.kind === "spool")?.spool ?? null)

	function openPop(kind, spool) {
		pop.open(kind, spool ?? root.picked);
	}

	// what the launcher or a notification asked for (Filament.show)
	function consume() {
		const asked = Filament.pending;
		if (!asked) return;
		Filament.pending = null;
		if (asked.id) root.selected = asked.id;
		if (asked.kind === "add") root.openPop("add", null);
		else if ((asked.kind === "weigh" || asked.kind === "edit") && Filament.spool(asked.id)) root.openPop(asked.kind, Filament.spool(asked.id));
	}

	Component.onCompleted: root.consume()

	Connections {
		target: Filament

		function onPendingChanged() {
			root.consume();
		}
	}

	// the column widths of the list: the spool, colour, brand, bar, left, opened, worth
	readonly property real listWidth: list.width - 24
	readonly property var columns: {
		const fixed = 40 + 60 + 62 + 56 + 6 * 12;
		const rest = Math.max(120, root.listWidth - fixed);
		return [40, rest * 0.42, rest * 0.26, rest * 0.32, 60, 62, 56];
	}

	RowLayout {
		anchors.fill: parent
		spacing: 12

		ColumnLayout {
			Layout.fillWidth: true
			Layout.fillHeight: true
			spacing: 10

			// ── search, filters, the stock, sort, new ────────────────────
			RowLayout {
				Layout.fillWidth: true
				spacing: 8

				Field {
					id: search

					Layout.preferredWidth: 200
					Layout.preferredHeight: 36
					icon: "magnify"
					placeholder: "Search"
				}

				Repeater {
					model: [
						{ value: "all", text: "All" },
						{ value: "low", text: root.lowCount > 0 ? `Low · ${root.lowCount}` : "Low" },
						{ value: "dry", text: root.dryCount > 0 ? `Dry · ${root.dryCount}` : "Dry" }
					]

					delegate: Chip {
						required property var modelData

						text: modelData.text
						selected: root.filter === modelData.value
						onClicked: root.filter = modelData.value
					}
				}

				Item {
					Layout.fillWidth: true
				}

				StyledText {
					text: `${Filament.grams(Filament.stock.grams ?? 0)} · €${Math.round(Filament.stock.value ?? 0)}`
					tone: Theme.textMuted
					font.pixelSize: Theme.size.label
					font.weight: Font.DemiBold
					tabular: true
				}

				TextButton {
					Layout.preferredHeight: 34
					icon: "sort"
					text: root.sorts.find(entry => entry.value === root.sort)?.label ?? ""
					onActivated: {
						const at = root.sorts.findIndex(entry => entry.value === root.sort);
						root.sort = root.sorts[(at + 1) % root.sorts.length].value;
					}
				}

				IconButton {
					Layout.preferredWidth: 34
					Layout.preferredHeight: 34
					icon: "cog_outline"
					variant: "tonal"
					onClicked: root.openPop("settings", null)
				}

				TextButton {
					Layout.preferredHeight: 34
					icon: "plus"
					text: "Spool"
					variant: "filled"
					enabled: Filament.online
					onActivated: root.openPop("add", null)
				}
			}

			// ── the list ─────────────────────────────────────────────────
			Card {
				Layout.fillWidth: true
				Layout.fillHeight: true
				order: 0
				cue: root.current
				clip: true

				EmptyState {
					anchors.centerIn: parent
					visible: root.rows.length === 0
					icon: Filament.online ? "printer_3d_nozzle" : "lan_disconnect"
					title: !Filament.online ? "Core is not reachable" : (Filament.spools.length === 0 ? "No spools yet" : "Nothing found")
					subtitle: !Filament.online ? (Netcore.error || "") : ""
				}

				ListView {
					id: list

					anchors.fill: parent
					anchors.margins: 6
					visible: root.rows.length > 0
					clip: true
					model: root.rows
					boundsBehavior: Flickable.StopAtBounds
					ScrollBar.vertical: ThinScrollBar {}
					headerPositioning: ListView.OverlayHeader

					header: Rectangle {
						width: list.width
						height: 30
						color: Theme.layer1
						z: 2

						Row {
							x: 12
							anchors.verticalCenter: parent.verticalCenter
							spacing: 12

							Repeater {
								model: ["", "Colour", "Brand", "Left", "g", "Opened", "€"]

								delegate: StyledText {
									required property string modelData
									required property int index

									width: root.columns[index]
									horizontalAlignment: index >= 4 ? Text.AlignRight : Text.AlignLeft
									text: modelData
									tone: Theme.textMuted
									font.pixelSize: Theme.size.small
									font.weight: Font.DemiBold
								}
							}
						}
					}

					delegate: Item {
						id: row

						required property var modelData
						required property int index
						readonly property var spool: row.modelData.spool ?? null
						readonly property bool chosen: row.spool !== null && row.spool.id === root.picked?.id

						width: list.width
						height: row.modelData.kind === "group" ? 32 : (row.modelData.kind === "empties" ? 46 : 50)

						// a material's head
						Row {
							visible: row.modelData.kind === "group"
							x: 12
							anchors.bottom: parent.bottom
							anchors.bottomMargin: 6
							spacing: 8

							StyledText {
								text: row.modelData.name ?? ""
								font.pixelSize: Theme.size.label
								font.weight: Font.Bold
							}

							StyledText {
								text: row.modelData.detail ?? ""
								tone: Theme.textMuted
								font.pixelSize: Theme.size.small
							}
						}

						// the empty ones, folded
						Clickable {
							visible: row.modelData.kind === "empties"
							anchors.fill: parent
							anchors.topMargin: 8
							radius: Theme.radius.medium
							color: Theme.layer2
							onClicked: root.emptiesOpen = !root.emptiesOpen

							RowLayout {
								anchors.fill: parent
								anchors.leftMargin: 12
								anchors.rightMargin: 12
								spacing: 10

								Glyph {
									icon: "archive_outline"
									size: 15
									color: Theme.textMuted
								}

								StyledText {
									text: `Empty · ${row.modelData.count ?? 0}`
									font.pixelSize: Theme.size.label
									font.weight: Font.DemiBold
								}

								StyledText {
									Layout.fillWidth: true
									text: row.modelData.names ?? ""
									elide: Text.ElideRight
									tone: Theme.textMuted
									font.pixelSize: Theme.size.small
								}

								Glyph {
									icon: "chevron_down"
									size: 15
									color: Theme.textMuted
									rotation: root.emptiesOpen ? 180 : 0

									Behavior on rotation {
										SpatialAnim {}
									}
								}
							}
						}

						// a spool
						Clickable {
							visible: row.spool !== null
							anchors.fill: parent
							anchors.topMargin: 1
							anchors.bottomMargin: 1
							radius: Theme.radius.medium
							pressedScale: 0.99
							color: row.chosen ? Theme.primarySoft : "transparent"
							border.width: row.chosen ? 1.5 : 0
							border.color: Qt.alpha(Theme.primary, 0.5)
							onClicked: root.selected = row.spool.id

							Row {
								x: 12
								anchors.verticalCenter: parent.verticalCenter
								spacing: 12

								Item {
									width: root.columns[0]
									height: 38

									Reel {
										anchors.centerIn: parent
										width: 36
										height: 36
										colour: Filament.colour(row.spool)
										percent: row.spool?.percent ?? 0
										turning: (row.spool?.loaded ?? false) && Printer.printing && !Printer.paused
									}
								}

								Row {
									width: root.columns[1]
									anchors.verticalCenter: parent.verticalCenter
									spacing: 6

									StyledText {
										width: Math.min(implicitWidth, parent.width - tags.width - 6)
										text: row.spool?.name || row.spool?.material || "Spool"
										elide: Text.ElideRight
										font.pixelSize: Theme.size.body
										font.weight: Font.DemiBold
									}

									Row {
										id: tags

										anchors.verticalCenter: parent.verticalCenter
										spacing: 4

										Repeater {
											model: {
												const s = row.spool;
												if (!s) return [];
												const out = [];
												if (s.loaded) out.push({ icon: "printer_3d", tone: Theme.primary });
												if (s.low) out.push({ icon: "alert_outline", tone: Theme.warning });
												if (s.dry) out.push({ icon: "water_outline", tone: Theme.secondary });
												return out;
											}

											delegate: Glyph {
												required property var modelData

												icon: modelData.icon
												size: 13
												color: modelData.tone
											}
										}
									}
								}

								StyledText {
									width: root.columns[2]
									anchors.verticalCenter: parent.verticalCenter
									text: row.spool?.brand || "–"
									elide: Text.ElideRight
									tone: Theme.textMuted
									font.pixelSize: Theme.size.label
								}

								Item {
									width: root.columns[3]
									height: 6
									anchors.verticalCenter: parent.verticalCenter

									Rectangle {
										anchors.fill: parent
										radius: 3
										color: Theme.layer3
									}

									Rectangle {
										width: parent.width * Math.max(0.02, row.spool?.percent ?? 0)
										height: parent.height
										radius: 3
										color: (row.spool?.low ?? false) ? Theme.warning : Filament.colour(row.spool)
										border.width: 1
										border.color: Qt.alpha(Theme.fg, 0.12)
									}
								}

								StyledText {
									width: root.columns[4]
									anchors.verticalCenter: parent.verticalCenter
									horizontalAlignment: Text.AlignRight
									text: Math.round(row.spool?.left ?? 0)
									tone: (row.spool?.low ?? false) ? Theme.warning : Theme.text
									font.pixelSize: Theme.size.body
									font.weight: Font.DemiBold
									tabular: true
								}

								StyledText {
									width: root.columns[5]
									anchors.verticalCenter: parent.verticalCenter
									horizontalAlignment: Text.AlignRight
									text: Filament.day(row.spool?.opened)
									tone: Theme.textMuted
									font.pixelSize: Theme.size.label
								}

								StyledText {
									width: root.columns[6]
									anchors.verticalCenter: parent.verticalCenter
									horizontalAlignment: Text.AlignRight
									text: Number(row.spool?.value ?? 0).toFixed(2)
									tone: Theme.textMuted
									font.pixelSize: Theme.size.label
									tabular: true
								}
							}
						}
					}
				}
			}
		}

		// ── the spool picked ─────────────────────────────────────────────
		Card {
			Layout.preferredWidth: 320
			Layout.fillHeight: true
			order: 1
			cue: root.current
			clip: true

			EmptyState {
				anchors.centerIn: parent
				visible: root.picked === null
				icon: "printer_3d_nozzle"
				title: "No spool picked"
			}

			SpoolDetail {
				anchors.fill: parent
				anchors.margins: 14
				visible: root.picked !== null
				spool: root.picked
				onWeigh: root.openPop("weigh", root.picked)
				onEdit: root.openPop("edit", root.picked)
			}
		}
	}

	SpoolPopover {
		id: pop

		anchors.fill: parent
		z: 10
		onAdded: ids => {
			if (ids.length > 0) root.selected = ids[0];
		}
	}
}

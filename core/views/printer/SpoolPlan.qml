pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// Before a print without an ACE: the spool it starts with (the one in the
// printer when it suits), a hint when it was sliced in another colour, and
// the forecast – where the spool runs out (minus the buffer), the swap onto
// the next one at that layer and the time of day, the night marked; a swap
// at night offers the full spool or a later start. Below the buffer, how a
// swap pauses, colour changes by height, what it costs and when it ends.
// segments / swaps are what Hold to print hands to Filament.start.
ColumnLayout {
	id: root

	property var job: null
	property bool cue: true
	// the spool from layer 1, the spools picked to go on with, colour changes [{ spool, from }]
	property string spoolId: ""
	property var then: []
	property var changes: []
	property bool editing: false
	property var result: null
	property string error: ""
	readonly property var curve: Filament.curveOf(root.job)
	readonly property var segments: [{ spool: root.spoolId, from: 1, then: root.then }].concat(root.changes)
	readonly property var swaps: root.result?.swaps ?? []
	readonly property var spool: Filament.spool(root.spoolId)
	readonly property real total: root.curve ? Number(root.curve.seconds[root.curve.seconds.length - 1] || 0) : Number(root.job?.meta?.seconds ?? 0)
	readonly property var firstSwap: root.swaps.find(swap => !swap.change) ?? null
	readonly property real swapAt: root.firstSwap ? Filament.now + root.firstSwap.seconds * 1000 : 0
	readonly property bool nightSwap: root.firstSwap !== null && Filament.atNight(root.swapAt)
	readonly property var fullSpool: root.firstSwap ? Filament.fullFor(root.spoolId, root.result?.grams ?? root.job?.meta?.grams) : null
	readonly property var laterStart: root.nightSwap ? root.startFor(root.firstSwap.seconds) : null
	readonly property string sliced: Filament.slicedColour(root.job)
	readonly property bool recolour: root.spool !== null && root.sliced !== "" && Filament.distance(root.sliced, root.spool.colour) > 90

	readonly property string jobId: root.job?.id ?? ""
	onJobIdChanged: root.reset()
	Component.onCompleted: root.reset()

	function reset() {
		root.spoolId = Filament.suggestFor(root.job);
		root.then = [];
		root.changes = [];
		root.editing = false;
		root.result = null;
		// with an ACE the slots are picked instead: nothing to ask
		if (Printer.hasAce) return;
		Filament.askCurve(root.job);
		later.restart();
	}

	function pickSpool(id) {
		root.spoolId = String(id);
		root.then = [];
	}

	// the earliest start from now that is by day and puts the swap by day too
	function startFor(swapSeconds) {
		const step = 15 * 60000;
		let at = Math.ceil((Filament.now + 10 * 60000) / step) * step;
		for (let i = 0; i < 4 * 40; i += 1, at += step) {
			const hour = new Date(at).getHours() + new Date(at).getMinutes() / 60;
			if (hour < 7.5 || hour >= 22) continue;
			if (!Filament.atNight(at + swapSeconds * 1000)) return { start: at, swap: at + swapSeconds * 1000 };
		}
		return null;
	}

	// what the plug counted per hour of printing, from the prints that had it
	readonly property real kw: {
		let kwh = 0;
		let hours = 0;
		for (const print of Filament.prints) {
			if (print.kwh === null || print.kwh === undefined || !(print.ended > print.started)) continue;
			kwh += Number(print.kwh);
			hours += (print.ended - print.started) / 3600000;
		}
		return hours > 0.5 ? kwh / hours : 0;
	}

	function ask() {
		if (Printer.hasAce || !root.curve || root.spoolId === "" || !Filament.online) {
			root.result = null;
			return;
		}
		const asked = JSON.stringify(root.segments);
		Filament.forecast(root.curve, root.segments, (data, error) => {
			if (asked !== JSON.stringify(root.segments)) return;
			root.error = error ?? "";
			root.result = data;
		});
	}

	Timer {
		id: later

		interval: 250
		onTriggered: root.ask()
	}

	onSegmentsChanged: later.restart()
	onCurveChanged: later.restart()
	// the ACE went: this job's spool and forecast
	Connections {
		target: Printer

		function onHasAceChanged() {
			if (!Printer.hasAce) root.reset();
		}
	}

	Connections {
		target: Filament

		function onSpoolsChanged() {
			later.restart();
		}

		function onSettingsChanged() {
			later.restart();
		}
	}

	spacing: 10

	// ── the spool ────────────────────────────────────────────────────────
	Card {
		Layout.fillWidth: true
		Layout.preferredHeight: spoolColumn.implicitHeight + 24
		order: 2
		cue: root.cue
		radius: Theme.radius.large

		ColumnLayout {
			id: spoolColumn

			anchors.fill: parent
			anchors.margins: 12
			spacing: 10

			SectionLabel {
				text: "Spool"
			}

			SpoolPick {
				Layout.fillWidth: true
				spoolId: root.spoolId
				detail: root.spool ? `${Math.round(root.spool.left)} g${root.spool.loaded ? " · in the printer" : ""}` : (Filament.spools.length === 0 ? "No spools in the stock" : "Pick one")
				onPicked: id => root.pickSpool(id)
			}

			// sliced in another colour than the spool's
			Rectangle {
				Layout.fillWidth: true
				Layout.preferredHeight: 40
				visible: root.recolour
				radius: 12
				color: Qt.alpha(Theme.warning, 0.12)

				RowLayout {
					anchors.fill: parent
					anchors.leftMargin: 12
					anchors.rightMargin: 4
					spacing: 8

					Rectangle {
						Layout.preferredWidth: 14
						Layout.preferredHeight: 14
						radius: 7
						color: root.sliced || "transparent"
						border.width: 1
						border.color: Qt.alpha(Theme.fg, 0.2)
					}

					StyledText {
						Layout.fillWidth: true
						text: {
							const near = Filament.spools.filter(spool => Filament.distance(spool.colour, root.sliced) < 40)[0];
							return `Sliced as ${near ? Filament.label(near) : Filament.colourWord(root.sliced)}`;
						}
						elide: Text.ElideRight
						tone: Theme.warning
						font.pixelSize: Theme.size.label
					}

					TextButton {
						Layout.preferredHeight: 32
						text: "Recolour"
						icon: "palette"
						onActivated: {
							const colours = {};
							for (const filament of Printer.filamentsOf(root.job)) colours[String(filament.tool)] = Filament.rgbOf(root.spool.colour);
							Printer.send({ op: "recolor", id: root.job.id, mapping: [], colours });
						}
					}
				}
			}

			// the spools it goes on with
			Repeater {
				model: root.swaps.filter(swap => !swap.change)

				delegate: ColumnLayout {
					id: next

					required property var modelData
					required property int index
					readonly property var part: (root.result?.segments ?? []).find(seg => seg.from === next.modelData.layer) ?? null

					Layout.fillWidth: true
					spacing: 6

					StyledText {
						text: `then at layer ${next.modelData.layer}`
						tone: Theme.textMuted
						font.pixelSize: Theme.size.small
					}

					SpoolPick {
						Layout.fillWidth: true
						spoolId: next.modelData.spool
						exclude: [root.spoolId]
						detail: {
							const s = Filament.spool(next.modelData.spool);
							if (!s) return `${Math.round(next.part?.grams ?? 0)} g missing`;
							return `${Math.round(s.left)} g · ${Math.round(next.part?.grams ?? 0)} g used`;
						}
						warn: !next.modelData.spool
						// the n-th spool to go on with; the ones after it are found again
						onPicked: id => {
							const list = root.swaps.filter(swap => !swap.change).map(swap => swap.spool);
							list[next.index] = String(id);
							root.then = list.slice(0, next.index + 1).filter(entry => !!entry);
						}
					}
				}
			}

			StyledText {
				Layout.fillWidth: true
				visible: (root.result?.short ?? 0) > 0
				text: `${Math.round(root.result?.short ?? 0)} g short – no spool of that kind left`
				tone: Theme.danger
				font.pixelSize: Theme.size.small
				wrapMode: Text.Wrap
			}

			StyledText {
				Layout.fillWidth: true
				visible: root.error !== ""
				text: root.error
				tone: Theme.danger
				font.pixelSize: Theme.size.small
				wrapMode: Text.Wrap
			}
		}
	}

	// ── the forecast ─────────────────────────────────────────────────────
	Card {
		Layout.fillWidth: true
		Layout.preferredHeight: forecastColumn.implicitHeight + 24
		visible: root.result !== null
		order: 3
		cue: root.cue
		radius: Theme.radius.large

		ColumnLayout {
			id: forecastColumn

			anchors.fill: parent
			anchors.margins: 12
			spacing: 8

			SectionLabel {
				text: `Filament over the print from ${Filament.at(Filament.now)}`
			}

			Timeline {
				Layout.fillWidth: true
				Layout.topMargin: 18
				result: root.result
				curve: root.curve
				start: Filament.now
			}

			RowLayout {
				Layout.fillWidth: true
				visible: root.nightSwap
				spacing: 8

				Glyph {
					icon: "weather_night"
					size: 15
					color: Theme.warning
				}

				StyledText {
					Layout.fillWidth: true
					text: `Swap falls at ${Filament.at(root.swapAt)}`
					tone: Theme.warning
					font.pixelSize: Theme.size.label
					font.weight: Font.DemiBold
				}
			}

			Flow {
				Layout.fillWidth: true
				visible: root.nightSwap
				spacing: 6

				Chip {
					visible: root.fullSpool !== null
					icon: "printer_3d_nozzle"
					text: "Start with full spool · no swap"
					onClicked: root.pickSpool(root.fullSpool.id)
				}

				Chip {
					visible: root.laterStart !== null && Reminders.enabled
					icon: "bell_plus_outline"
					text: root.laterStart ? `Start ${Filament.at(root.laterStart.start)} · swap ${Filament.at(root.laterStart.swap)}` : ""
					onClicked: {
						const name = Printer.title(root.job);
						Reminders.create({ title: `Start ${name}`, at: Math.round(root.laterStart.start / 1000) }, (data, error) => {
							if (!error) Notifs.pushInternal("done", `Reminder at ${Filament.at(root.laterStart.start)}`, `Start ${name}`, { icon: "bell_outline", phone: false });
						});
					}
				}
			}
		}
	}

	// ── buffer, pause, colour changes, cost ──────────────────────────────
	Card {
		Layout.fillWidth: true
		Layout.preferredHeight: settingsColumn.implicitHeight + 24
		order: 4
		cue: root.cue
		radius: Theme.radius.large

		ColumnLayout {
			id: settingsColumn

			anchors.fill: parent
			anchors.margins: 12
			spacing: 10

			RowLayout {
				Layout.fillWidth: true
				spacing: 8

				Glyph {
					icon: "shield_outline"
					size: 15
					color: Theme.textMuted
				}

				StyledText {
					Layout.fillWidth: true
					text: `Buffer ${Math.round(Filament.settings.buffer ?? 15)} g`
					font.pixelSize: Theme.size.label
				}

				IconButton {
					Layout.preferredWidth: 28
					Layout.preferredHeight: 28
					icon: "minus"
					variant: "tonal"
					enabled: Filament.online && (Filament.settings.buffer ?? 0) >= 5
					onClicked: Filament.setSetting("buffer", Math.max(0, Number(Filament.settings.buffer) - 5))
				}

				IconButton {
					Layout.preferredWidth: 28
					Layout.preferredHeight: 28
					icon: "plus"
					variant: "tonal"
					enabled: Filament.online
					onClicked: Filament.setSetting("buffer", Number(Filament.settings.buffer) + 5)
				}
			}

			RowLayout {
				Layout.fillWidth: true
				spacing: 8

				Glyph {
					icon: "pause_circle_outline"
					size: 15
					color: Theme.textMuted
				}

				StyledText {
					Layout.fillWidth: true
					text: "Pause by"
					font.pixelSize: Theme.size.label
				}

				Segmented {
					Layout.preferredWidth: 170
					Layout.preferredHeight: 30
					color: Theme.layer2
					options: [{ value: "core", label: "Core" }, { value: "gcode", label: "G-code" }]
					current: String(Filament.settings.pauseBy ?? "core")
					onSelected: value => Filament.setSetting("pauseBy", value)
				}
			}

			RowLayout {
				Layout.fillWidth: true
				spacing: 8

				Glyph {
					icon: "layers_outline"
					size: 15
					color: Theme.textMuted
				}

				StyledText {
					text: "Colour changes"
					font.pixelSize: Theme.size.label
				}

				StyledText {
					Layout.fillWidth: true
					text: root.changes.length === 0 ? "None" : root.changes.map(change => `L ${change.from}`).join(" · ")
					elide: Text.ElideRight
					tone: Theme.textMuted
					font.pixelSize: Theme.size.label
				}

				TextButton {
					Layout.preferredHeight: 30
					text: root.editing ? "Done" : "Edit"
					enabled: root.curve !== null
					onActivated: root.editing = !root.editing
				}
			}

			ColourChanges {
				Layout.fillWidth: true
				visible: root.editing
				plan: root
			}

			Flow {
				Layout.fillWidth: true
				spacing: 6

				Repeater {
					model: {
						const out = [];
						if (root.result) out.push({ icon: "currency_eur", text: `Filament ${Filament.money(root.result.cost)}` });
						if (root.kw > 0 && root.total > 0) out.push({ icon: "flash", text: `Power ${Filament.money(root.kw * root.total / 3600 * Number(Filament.settings.kwh ?? 0))}` });
						if (root.total > 0) out.push({ icon: "flag_checkered", text: `Ends ${Qt.formatDateTime(new Date(Filament.now + root.total * 1000), "ddd HH:mm")}` });
						return out;
					}

					delegate: Rectangle {
						id: fact

						required property var modelData

						width: factRow.implicitWidth + 20
						height: 28
						radius: 14
						color: Theme.layer2

						Row {
							id: factRow

							anchors.centerIn: parent
							spacing: 6

							Glyph {
								anchors.verticalCenter: parent.verticalCenter
								icon: fact.modelData.icon
								size: 13
								color: Theme.primary
							}

							StyledText {
								anchors.verticalCenter: parent.verticalCenter
								text: fact.modelData.text
								font.pixelSize: Theme.size.small
								font.weight: Font.DemiBold
								tabular: true
							}
						}
					}
				}
			}
		}
	}
}

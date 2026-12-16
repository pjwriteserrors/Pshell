pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import qs.style.theme
import qs.core.services
import qs.style.widgets

// The Filament page's popover: weigh a spool (what the scale shows minus the
// empty spool of its brand), add spools, edit one, or the settings of the
// stock (when a spool is low, the buffer, the warning, how a swap pauses,
// the power price and plug, the tasks list).
Item {
	id: root

	property string mode: ""
	property var spool: null
	readonly property bool shown: root.mode !== ""
	signal added(var ids)

	visible: opacity > 0.01
	opacity: root.shown ? 1 : 0

	Behavior on opacity {
		Anim {
			duration: Motion.short
		}
	}

	function open(kind, spool) {
		root.spool = spool ?? null;
		root.mode = "";
		root.mode = kind;
	}

	function close() {
		root.mode = "";
	}

	function number(text) {
		const value = Number(String(text ?? "").replace(",", ".").replace(/[^\d.\-]/g, ""));
		return String(text ?? "").trim() === "" || !isFinite(value) ? null : value;
	}

	Keys.onEscapePressed: root.close()

	Rectangle {
		anchors.fill: parent
		radius: Theme.radius.huge
		color: Qt.alpha(Theme.bg, 0.6)

		MouseArea {
			anchors.fill: parent
			onClicked: root.close()
		}
	}

	Rectangle {
		id: card

		anchors.centerIn: parent
		width: root.mode === "weigh" ? 340 : 520
		height: Math.min(parent.height - 16, form.implicitHeight + 36)
		radius: 24
		color: Theme.layer1
		border.width: 1
		border.color: Theme.outline
		scale: root.shown ? 1 : 0.95

		Behavior on scale {
			SpatialAnim {}
		}

		MouseArea {
			anchors.fill: parent
		}

		Flickable {
			anchors.fill: parent
			anchors.margins: 18
			contentHeight: form.implicitHeight
			clip: true
			boundsBehavior: Flickable.StopAtBounds
			ScrollBar.vertical: ThinScrollBar {}

			Loader {
				id: form

				width: parent.width
				active: root.shown
				sourceComponent: ({ weigh: weighForm, add: spoolForm, edit: spoolForm, settings: settingsForm })[root.mode] ?? null
			}
		}
	}

	// ── weigh ────────────────────────────────────────────────────────────
	Component {
		id: weighForm

		ColumnLayout {
			id: weigh

			readonly property var gross: root.number(scaleField.text)
			readonly property var tare: root.number(emptyField.text)
			readonly property var rest: weigh.gross !== null && weigh.tare !== null ? Math.max(0, weigh.gross - weigh.tare) : null

			function save() {
				if (weigh.rest === null) return;
				Filament.weigh(root.spool.id, weigh.gross, weigh.tare, (data, error) => {
					if (!error) root.close();
				});
			}

			spacing: 10
			Component.onCompleted: scaleField.focusInput()

			StyledText {
				text: `Weigh · ${Filament.label(root.spool)}`
				font.pixelSize: Theme.size.title + 1
				font.weight: Font.Bold
			}

			StyledText {
				Layout.topMargin: -8
				text: [root.spool?.material, root.spool?.brand].filter(part => !!part).join(" · ")
				tone: Theme.textMuted
				font.pixelSize: Theme.size.label
			}

			Entry {
				id: scaleField

				Layout.fillWidth: true
				label: "On the scale"
				unit: "g"
				onAccepted: weigh.save()
			}

			Entry {
				id: emptyField

				Layout.fillWidth: true
				label: `Empty spool${root.spool?.brand ? ` · ${root.spool.brand}` : ""}`
				unit: "g"
				text: {
					const tare = root.spool?.tare ?? Filament.brands[root.spool?.brand ?? ""];
					return tare !== undefined && tare !== null ? String(Math.round(tare)) : "";
				}
				onAccepted: weigh.save()
			}

			RowLayout {
				Layout.fillWidth: true
				Layout.topMargin: 4

				StyledText {
					Layout.fillWidth: true
					text: "Left"
					tone: Theme.textMuted
					font.pixelSize: Theme.size.body
				}

				StyledText {
					text: weigh.rest !== null ? `${Math.round(weigh.rest)} g` : "–"
					font.pixelSize: Theme.size.display
					font.weight: Font.Bold
					tabular: true
				}
			}

			StyledText {
				Layout.alignment: Qt.AlignRight
				visible: weigh.rest !== null
				text: {
					const was = Math.round(root.spool?.left ?? 0);
					const diff = Math.round((weigh.rest ?? 0) - was);
					return `was ${was} g · ${diff >= 0 ? "+" : "−"}${Math.abs(diff)} g`;
				}
				tone: Theme.textMuted
				font.pixelSize: Theme.size.small
				tabular: true
			}

			RowLayout {
				Layout.fillWidth: true
				Layout.topMargin: 6
				spacing: 8

				TextButton {
					Layout.fillWidth: true
					text: "Cancel"
					onActivated: root.close()
				}

				TextButton {
					Layout.fillWidth: true
					text: "Save"
					variant: "filled"
					enabled: weigh.rest !== null
					onActivated: weigh.save()
				}
			}
		}
	}

	// ── add or edit a spool ──────────────────────────────────────────────
	Component {
		id: spoolForm

		ColumnLayout {
			id: edit

			readonly property bool adding: root.mode === "add"
			readonly property var s: edit.adding ? null : root.spool
			property int count: 1
			property bool labels: true
			property bool armed: false
			readonly property string hex: /^#?[0-9a-fA-F]{6}$/.test(hexField.text.trim()) ? `#${hexField.text.trim().replace("#", "").toLowerCase()}` : ""
			readonly property bool valid: edit.hex !== "" && material.text.trim() !== "" && root.number(net.text) !== null

			function fields() {
				const out = {
					material: material.text.trim(),
					brand: brand.text.trim(),
					name: nameField.text.trim(),
					colour: edit.hex,
					net: root.number(net.text),
					price: root.number(price.text) ?? 0,
					profile: profile.text.trim()
				};
				const tare = root.number(tareField.text);
				if (tare !== null) out.tare = tare;
				if (!edit.adding) {
					const left = root.number(leftField.text);
					if (left !== null && Math.round(left) !== Math.round(edit.s.left)) out.left = left;
					out.opened = opened.text.trim() || null;
					out.dried = dried.text.trim() || null;
				} else {
					out.count = edit.count;
				}
				return out;
			}

			function save() {
				if (!edit.valid) return;
				if (edit.adding) {
					Filament.add(edit.fields(), (data, error) => {
						if (error) return;
						const made = data?.made ?? [];
						root.added(made);
						if (edit.labels) Filament.labels(made);
						root.close();
					});
				} else {
					Filament.edit(edit.s.id, edit.fields(), (data, error) => {
						if (!error) root.close();
					});
				}
			}

			spacing: 10
			Component.onCompleted: {
				const s = edit.s ?? Filament.loadedSpool;
				material.text = s?.material ?? "PLA";
				brand.text = s?.brand ?? "";
				nameField.text = edit.adding ? "" : (s?.name ?? "");
				hexField.text = edit.adding ? "" : (s?.colour ?? "");
				net.text = String(Math.round(s?.net ?? 1000));
				tareField.text = s?.tare !== undefined && s?.tare !== null ? String(Math.round(s.tare)) : "";
				price.text = s?.price ? String(s.price) : "";
				profile.text = s?.profile ?? "";
				if (!edit.adding) {
					leftField.text = String(Math.round(s?.left ?? 0));
					opened.text = s?.opened ?? "";
					dried.text = s?.dried ?? "";
				}
				material.focusInput();
			}

			StyledText {
				text: edit.adding ? "Add spool" : `Edit · ${Filament.label(edit.s)}`
				font.pixelSize: Theme.size.title + 1
				font.weight: Font.Bold
			}

			GridLayout {
				Layout.fillWidth: true
				columns: 2
				columnSpacing: 10
				rowSpacing: 8

				Entry {
					id: material

					Layout.fillWidth: true
					label: "Material"
					choices: Filament.materials.concat(Filament.spools.map(spool => spool.material)).filter((value, i, all) => !!value && all.indexOf(value) === i)
				}

				Entry {
					id: brand

					Layout.fillWidth: true
					label: "Brand"
					choices: Object.keys(Filament.brands).concat(Filament.spools.map(spool => spool.brand)).filter((value, i, all) => !!value && all.indexOf(value) === i)
					onPicked: {
						const tare = Filament.brands[brand.text];
						if (tare !== undefined && tareField.text.trim() === "") tareField.text = String(Math.round(tare));
					}
				}

				Entry {
					id: nameField

					Layout.fillWidth: true
					label: "Name"
				}

				RowLayout {
					Layout.fillWidth: true
					spacing: 8

					Rectangle {
						Layout.preferredWidth: 38
						Layout.preferredHeight: 38
						Layout.alignment: Qt.AlignBottom
						radius: 19
						color: edit.hex || "transparent"
						border.width: 1
						border.color: edit.hex ? Qt.alpha(Theme.fg, 0.2) : Theme.textFaint
					}

					Entry {
						id: hexField

						Layout.fillWidth: true
						label: "Colour"
						placeholder: "#rrggbb"
					}
				}
			}

			// the usual colours: a click takes it (and its name while none is given)
			Row {
				Layout.fillWidth: true
				spacing: 6

				Repeater {
					model: Filament.palette

					delegate: Clickable {
						required property var modelData

						width: 26
						height: 26
						radius: 13
						color: modelData.hex
						border.width: edit.hex === modelData.hex ? 2.5 : 1
						border.color: edit.hex === modelData.hex ? Theme.primary : Qt.alpha(Theme.fg, 0.2)
						onClicked: {
							hexField.text = modelData.hex;
							if (nameField.text.trim() === "") nameField.text = modelData.name;
						}
					}
				}
			}

			GridLayout {
				Layout.fillWidth: true
				columns: 3
				columnSpacing: 10
				rowSpacing: 8

				Entry {
					id: net

					Layout.fillWidth: true
					label: "Filament"
					unit: "g"
				}

				Entry {
					id: tareField

					Layout.fillWidth: true
					label: "Empty spool"
					unit: "g"
				}

				Entry {
					id: price

					Layout.fillWidth: true
					label: "Price"
					unit: "€"
				}

				Entry {
					id: leftField

					Layout.fillWidth: true
					visible: !edit.adding
					label: "Left"
					unit: "g"
				}

				Entry {
					id: opened

					Layout.fillWidth: true
					visible: !edit.adding
					label: "Opened"
					placeholder: "YYYY-MM-DD"
				}

				Entry {
					id: dried

					Layout.fillWidth: true
					visible: !edit.adding
					label: "Dried"
					placeholder: "YYYY-MM-DD"
					choices: [Qt.formatDate(new Date(), "yyyy-MM-dd")]
				}
			}

			Entry {
				id: profile

				Layout.fillWidth: true
				label: "Orca profile"
				choices: Printer.filamentProfiles.map(entry => entry.name)
			}

			RowLayout {
				Layout.fillWidth: true
				visible: edit.adding
				spacing: 10

				StyledText {
					text: "Count"
					font.pixelSize: Theme.size.body
				}

				IconButton {
					Layout.preferredWidth: 30
					Layout.preferredHeight: 30
					icon: "minus"
					variant: "tonal"
					enabled: edit.count > 1
					onClicked: edit.count -= 1
				}

				StyledText {
					Layout.preferredWidth: 24
					horizontalAlignment: Text.AlignHCenter
					text: edit.count
					font.pixelSize: Theme.size.title
					font.weight: Font.DemiBold
					tabular: true
				}

				IconButton {
					Layout.preferredWidth: 30
					Layout.preferredHeight: 30
					icon: "plus"
					variant: "tonal"
					enabled: edit.count < 50
					onClicked: edit.count += 1
				}

				Item {
					Layout.fillWidth: true
				}

				StyledText {
					text: "Labels"
					font.pixelSize: Theme.size.body
				}

				Toggle {
					checked: edit.labels
					onToggled: checked => edit.labels = checked
				}
			}

			RowLayout {
				Layout.fillWidth: true
				Layout.topMargin: 6
				spacing: 8

				TextButton {
					visible: !edit.adding
					text: edit.armed ? "Sure?" : "Delete"
					icon: "delete_outline"
					variant: edit.armed ? "danger" : "ghost"
					onActivated: {
						if (!edit.armed) {
							edit.armed = true;
							disarm.restart();
							return;
						}
						Filament.remove(edit.s.id, (data, error) => {
							if (!error) root.close();
						});
					}

					Timer {
						id: disarm

						interval: 2600
						onTriggered: edit.armed = false
					}
				}

				Item {
					Layout.fillWidth: true
				}

				TextButton {
					Layout.preferredWidth: 110
					text: "Cancel"
					onActivated: root.close()
				}

				TextButton {
					Layout.preferredWidth: 110
					text: edit.adding ? "Add" : "Save"
					variant: "filled"
					enabled: edit.valid
					onActivated: edit.save()
				}
			}
		}
	}

	// ── settings ─────────────────────────────────────────────────────────
	Component {
		id: settingsForm

		ColumnLayout {
			id: prefs

			property var plugs: []
			property string pauseBy: String(Filament.settings.pauseBy ?? "core")
			property string plug: String(Filament.settings.plug ?? "")

			function save() {
				const fields = { low: root.number(low.text), buffer: root.number(buffer.text), warn: root.number(warn.text), kwh: root.number(kwh.text) };
				const body = {};
				for (const key of Object.keys(fields))
					if (fields[key] !== null && fields[key] !== Filament.settings[key]) body[key] = fields[key];
				if (prefs.pauseBy !== Filament.settings.pauseBy) body.pauseBy = prefs.pauseBy;
				if (prefs.plug !== Filament.settings.plug) body.plug = prefs.plug;
				Filament.setTaskGroup(tasks.text.trim() || Todos.inbox);
				if (Object.keys(body).length === 0) {
					root.close();
					return;
				}
				Filament.call("PATCH", "/settings", body, (data, error) => {
					if (!error) root.close();
				});
			}

			spacing: 10
			Component.onCompleted: {
				low.text = String(Filament.settings.low ?? 100);
				buffer.text = String(Filament.settings.buffer ?? 15);
				warn.text = String(Filament.settings.warn ?? 10);
				kwh.text = String(Filament.settings.kwh ?? 0.32);
				tasks.text = Filament.taskGroup;
				Netcore.call("GET", "/api/smarthome", null, data => {
					prefs.plugs = (data?.devices ?? []).map(device => ({ value: device.id, label: device.name || device.host || device.id, detail: device.kind ?? "", icon: "power_socket_eu" }));
				});
			}

			StyledText {
				text: "Filament"
				font.pixelSize: Theme.size.title + 1
				font.weight: Font.Bold
			}

			GridLayout {
				Layout.fillWidth: true
				columns: 2
				columnSpacing: 10
				rowSpacing: 8

				Entry {
					id: low

					Layout.fillWidth: true
					label: "Low under"
					unit: "g"
				}

				Entry {
					id: buffer

					Layout.fillWidth: true
					label: "Buffer"
					unit: "g"
				}

				Entry {
					id: warn

					Layout.fillWidth: true
					label: "Warn before a swap"
					unit: "min"
				}

				Entry {
					id: kwh

					Layout.fillWidth: true
					label: "Power"
					unit: "€/kWh"
				}

				ColumnLayout {
					Layout.fillWidth: true
					spacing: 4

					StyledText {
						text: "Pause by"
						tone: Theme.textMuted
						font.pixelSize: Theme.size.small
					}

					Segmented {
						Layout.fillWidth: true
						Layout.preferredHeight: 38
						options: [{ value: "core", label: "Core" }, { value: "gcode", label: "G-code" }]
						current: prefs.pauseBy
						onSelected: value => prefs.pauseBy = value
					}
				}

				ColumnLayout {
					Layout.fillWidth: true
					spacing: 4

					StyledText {
						text: "Printer plug"
						tone: Theme.textMuted
						font.pixelSize: Theme.size.small
					}

					TextButton {
						id: plugButton

						Layout.fillWidth: true
						Layout.preferredHeight: 38
						icon: "power_socket_eu"
						text: prefs.plugs.find(entry => entry.value === prefs.plug)?.label ?? (prefs.plug || "None")
						onActivated: plugList.open()

						PickList {
							id: plugList

							y: plugButton.height + 4
							current: prefs.plug
							entries: [{ value: "", label: "None", icon: "close" }].concat(prefs.plugs)
							onPicked: value => prefs.plug = String(value)
						}
					}
				}
			}

			Entry {
				id: tasks

				Layout.fillWidth: true
				label: "Tasks list for low spools"
				choices: Todos.groups.map(group => group.name)
			}

			RowLayout {
				Layout.fillWidth: true
				Layout.topMargin: 6
				spacing: 8

				Item {
					Layout.fillWidth: true
				}

				TextButton {
					Layout.preferredWidth: 110
					text: "Cancel"
					onActivated: root.close()
				}

				TextButton {
					Layout.preferredWidth: 110
					text: "Save"
					variant: "filled"
					onActivated: prefs.save()
				}
			}
		}
	}

	// a field with its label above, a unit after it and, given choices, a list to pick from
	component Entry: ColumnLayout {
		id: entry

		property alias label: caption.text
		property alias text: input.text
		property string unit: ""
		property string placeholder: ""
		property var choices: []
		signal accepted
		signal picked

		function focusInput() {
			input.focusInput();
		}

		spacing: 4

		StyledText {
			id: caption

			tone: Theme.textMuted
			font.pixelSize: Theme.size.small
		}

		Field {
			id: input

			Layout.fillWidth: true
			Layout.preferredHeight: 38
			color: Theme.layer2
			clearable: false
			placeholder: entry.placeholder
			onAccepted: entry.accepted()

			StyledText {
				anchors.right: parent.right
				anchors.rightMargin: entry.choices.length > 0 ? 36 : 12
				anchors.verticalCenter: parent.verticalCenter
				visible: entry.unit !== ""
				text: entry.unit
				tone: Theme.textSubtle
				font.pixelSize: Theme.size.label
			}

			IconButton {
				id: more

				anchors.right: parent.right
				anchors.rightMargin: 4
				anchors.verticalCenter: parent.verticalCenter
				width: 30
				height: 30
				visible: entry.choices.length > 0
				icon: "chevron_down"
				onClicked: list.open()

				PickList {
					id: list

					x: more.width - width
					y: more.height + 4
					current: input.text
					entries: entry.choices.map(choice => ({ value: choice, label: choice }))
					onPicked: value => {
						input.text = String(value);
						entry.picked();
					}
				}
			}
		}
	}
}

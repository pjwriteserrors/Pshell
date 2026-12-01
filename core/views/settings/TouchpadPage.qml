pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.style.widgets
import qs.core.services
import qs.core.views.settings.mouse
import qs.core.views.settings.touchpad

// The touchpad (core/services/Touchpad.qml): drawn live as the firmware
// sees it, its own settings (surface on / click only / off, power saving,
// waking the PC, recalibration), the gestures the shell answers – also per
// app –, libinput's pointing settings (niri's) and what the pad says about
// itself.
SettingsPage {
	id: root

	title: "Touchpad"
	description: ""
	recording: picker.recording

	property string app: ""

	onActiveChanged: Touchpad.watching = root.active
	Component.onDestruction: Touchpad.watching = false

	readonly property bool has: Touchpad.online && Touchpad.access
	readonly property var dev: Touchpad.device
	readonly property bool tapClick: NiriSettings.flag(["input", "touchpad", "tap"])
	readonly property bool edgeScroll: String(NiriSettings.arg(["input", "touchpad", "scroll-method"], "two-finger")) === "edge"

	// ── the pad, live ──────────────────────────────────────────────────────
	SettingCard {
		anchor: "touchpad-device"
		title: !Touchpad.scanned ? "Looking for the touchpad …" : (Touchpad.online ? (root.dev.name ?? "Touchpad") : "No touchpad")
		subtitle: !Touchpad.online ? "It may be off or not there; the settings come back with it" : [
			root.dev.bus === "i2c" ? "I²C" : (root.dev.bus ?? ""),
			Touchpad.elan ? `ELAN firmware ${Touchpad.elan.firmware}` : "",
			Touchpad.caps.padTypeName === "clickpad" ? "Clickpad" : (Touchpad.caps.padTypeName ?? ""),
			Touchpad.caps.contacts ? `${Touchpad.caps.contacts} fingers` : ""
		].filter(s => s).join(" · ")
		icon: "gesture_tap_button"

		trailing: TextButton {
			visible: Touchpad.online
			variant: "ghost"
			icon: "refresh"
			text: "Read"
			onActivated: Touchpad.refresh()
		}

		StyledText {
			Layout.fillWidth: true
			visible: Touchpad.online && !Touchpad.access
			text: `No access to ${root.dev.hidraw ?? "the touchpad"}: run scripts/setup.py rules once (it asks for the password), then Read`
			tone: Theme.danger
			wrapMode: Text.Wrap
		}

		StyledText {
			Layout.fillWidth: true
			visible: Touchpad.error !== ""
			text: Touchpad.error
			tone: Theme.danger
			wrapMode: Text.Wrap
		}

		TouchpadFigure {
			Layout.fillWidth: true
			Layout.topMargin: 6
			visible: root.has
		}
	}

	// ── the pad's own settings ─────────────────────────────────────────────
	SettingCard {
		anchor: "touchpad-hardware"
		visible: root.has
		title: "The pad itself"
		subtitle: "Set in the touchpad, written again each time it wakes"
		icon: "tune_vertical"

		RowLayout {
			Layout.fillWidth: true
			visible: Touchpad.caps.switches?.surface === true
			spacing: 12

			Glyph {
				icon: Touchpad.surface === "off" ? "hand_back_left_off_outline" : "gesture_tap"
				size: 18
				color: Theme.textMuted
			}

			ColumnLayout {
				Layout.fillWidth: true
				spacing: 2

				StyledText {
					text: "Touch"
				}

				StyledText {
					Layout.fillWidth: true
					text: ({
						on: "Touch and click as usual",
						click: "Touches are ignored, pressing the pad still clicks – for a mouse beside it",
						off: "The pad sends nothing at all, not even the click"
					})[Touchpad.surface] ?? ""
					tone: Theme.textSubtle
					font.pixelSize: 12
					wrapMode: Text.Wrap
				}
			}

			Segmented {
				options: [
					{ value: "on", label: "On" },
					{ value: "click", label: "Click only" },
					{ value: "off", label: "Off" }
				]
				current: Touchpad.surface
				onSelected: value => Touchpad.setSurface(value)
			}
		}

		FlagRow {
			visible: Touchpad.caps.latencyMode === true
			icon: "leaf"
			title: "Power saving"
			subtitle: "While nothing touches it the pad looks for fingers less often (PTP latency mode); once touched it reports as fast as before"
			checked: Touchpad.lowPower
			onToggled: on => Touchpad.set("latency", on ? "low" : "normal")
		}

		FlagRow {
			visible: Touchpad.wakeup !== null
			enabled: Touchpad.wakeup?.writable === true
			icon: "power_sleep"
			title: "Wakes the PC"
			subtitle: Touchpad.wakeup?.writable === true ? "Touching or clicking the pad wakes the PC from sleep" : "Touching the pad wakes the PC – to change it, run scripts/setup.py rules once"
			checked: Touchpad.wanted.wakeup ?? (Touchpad.wakeup?.on === true)
			onToggled: on => Touchpad.set("wakeup", on)
		}

		RowLayout {
			Layout.fillWidth: true
			visible: Touchpad.elan !== null
			spacing: 12

			Glyph {
				icon: "crosshairs"
				size: 18
				color: Theme.textMuted
			}

			ColumnLayout {
				Layout.fillWidth: true
				spacing: 2

				StyledText {
					text: "Recalibrate"
				}

				StyledText {
					Layout.fillWidth: true
					text: Touchpad.calibrating ? "Measuring – keep your hands off the pad …"
						: (Touchpad.calibration ? (Touchpad.calibration.ok ? `Done in ${Touchpad.calibration.ms} ms` : `Did not finish${Touchpad.calibration.message ? `: ${Touchpad.calibration.message}` : ""}`)
						: "The pad measures itself anew with nothing on it – for phantom touches or a jumpy pointer")
					tone: Touchpad.calibration && !Touchpad.calibration.ok ? Theme.danger : Theme.textSubtle
					font.pixelSize: 12
					wrapMode: Text.Wrap
				}
			}

			TextButton {
				icon: "crosshairs"
				text: "Calibrate"
				confirm: true
				confirmText: "Hands off – go"
				busy: Touchpad.calibrating
				enabled: !Touchpad.calibrating
				onActivated: Touchpad.calibrate()
			}
		}
	}

	// ── gestures ───────────────────────────────────────────────────────────
	SettingCard {
		anchor: "touchpad-gestures"
		visible: Touchpad.online
		title: "Gestures"
		subtitle: "What the shell does with more fingers, the edges and the corners. Three fingers and four up or down stay niri's"
		icon: "gesture_swipe"

		FlagRow {
			icon: "gesture_swipe"
			title: "Answer gestures"
			checked: Touchpad.option("gestures", true) !== false
			onToggled: on => Touchpad.setOption("gestures", on)
		}

		ValueSlider {
			from: 8
			to: 30
			step: 1
			icon: "ruler"
			label: "Swipe distance"
			format: v => `${Math.round(v)} mm`
			value: Touchpad.option("swipeMm", 15)
			onMoved: v => Touchpad.setOption("swipeMm", Math.round(v))
		}

		// where the rules apply
		Flow {
			Layout.fillWidth: true
			spacing: 6

			Repeater {
				model: [""].concat(Touchpad.apps)

				delegate: Chip {
					required property string modelData

					text: modelData === "" ? "Everywhere" : modelData
					icon: modelData === "" ? "earth" : "application_outline"
					selected: root.app === modelData
					acceptedButtons: Qt.LeftButton | Qt.RightButton
					onClicked: root.app = modelData
					onRightClicked: if (modelData !== "") {
						Touchpad.removeApp(modelData);
						if (root.app === modelData) root.app = "";
					}
				}
			}

			Chip {
				visible: Touchpad.focusApp !== "" && !Touchpad.apps.includes(Touchpad.focusApp)
				text: Touchpad.focusApp
				icon: "plus"
				onClicked: {
					Touchpad.addApp(Touchpad.focusApp);
					root.app = Touchpad.focusApp;
				}
			}
		}

		StyledText {
			Layout.fillWidth: true
			visible: root.tapClick && Touchpad.rules.some(r => r.control.startsWith("corner-"))
			text: "Tap to click is on: a corner tap also clicks where the pointer is"
			tone: Theme.warning
			font.pixelSize: 12
			wrapMode: Text.Wrap
		}

		StyledText {
			Layout.fillWidth: true
			visible: root.edgeScroll && Touchpad.rules.some(r => r.control.startsWith("edge-"))
			text: "Scrolling is on the edges: a swipe in from the right or bottom edge also scrolls"
			tone: Theme.warning
			font.pixelSize: 12
			wrapMode: Text.Wrap
		}

		Repeater {
			model: Touchpad.controls

			ColumnLayout {
				id: group

				required property var modelData

				Layout.fillWidth: true
				spacing: 6

				SectionLabel {
					text: group.modelData.label
				}

				Flow {
					Layout.fillWidth: true
					spacing: 8

					Repeater {
						model: group.modelData.triggers

						delegate: Clickable {
							id: tile

							required property string modelData
							readonly property var rule: Touchpad.ruleFor(group.modelData.id, tile.modelData, root.app)
							readonly property var used: Touchpad.effective(group.modelData.id, tile.modelData, root.app)
							readonly property var shown: Touchpad.describe(tile.used?.action ?? null, group.modelData.id)
							readonly property var info: Touchpad.triggerInfo[tile.modelData] ?? ({ label: tile.modelData, icon: "gesture_tap" })
							property bool lit: false

							width: 236
							implicitHeight: 52
							radius: Theme.radius.large
							color: tile.lit ? Theme.primaryContainer : Theme.layer2
							onClicked: picker.show(group.modelData.id, tile.modelData, root.app)

							Behavior on color {
								ColorAnim {}
							}

							Connections {
								target: Touchpad

								function onFired(rule, control, trigger) {
									if (control === group.modelData.id && trigger === tile.modelData) {
										tile.lit = true;
										unlight.restart();
									}
								}
							}

							Timer {
								id: unlight

								interval: 700
								onTriggered: tile.lit = false
							}

							RowLayout {
								anchors.fill: parent
								anchors.leftMargin: 14
								anchors.rightMargin: 12
								spacing: 10

								Glyph {
									icon: tile.info.icon
									size: 20
									color: tile.used ? Theme.primary : Theme.textMuted
								}

								ColumnLayout {
									Layout.fillWidth: true
									spacing: 0

									StyledText {
										text: tile.info.label
										font.pixelSize: 12
										tone: Theme.textSubtle
									}

									StyledText {
										Layout.fillWidth: true
										text: tile.used ? `${tile.shown.label}${tile.rule === null && root.app !== "" ? " (everywhere)" : ""}${tile.used.repeat ? " · again" : ""}` : "Nothing"
										tone: tile.used ? Theme.text : Theme.textFaint
										elide: Text.ElideRight
									}
								}
							}
						}
					}

					// niri's, shown so the four-finger set is whole
					Repeater {
						model: group.modelData.id === "fingers4" ? [["up", "gesture_swipe_up"], ["down", "gesture_swipe_down"]] : []

						delegate: Rectangle {
							id: niriTile

							required property var modelData

							width: 236
							height: 52
							radius: Theme.radius.large
							color: Theme.layer1

							RowLayout {
								anchors.fill: parent
								anchors.leftMargin: 14
								spacing: 10

								Glyph {
									icon: niriTile.modelData[1]
									size: 20
									color: Theme.textFaint
								}

								ColumnLayout {
									spacing: 0

									StyledText {
										text: `Swipe ${niriTile.modelData[0]}`
										font.pixelSize: 12
										tone: Theme.textFaint
									}

									StyledText {
										text: "niri: overview"
										tone: Theme.textFaint
									}
								}
							}
						}
					}
				}
			}
		}

		ActionPicker {
			id: picker

			store: Touchpad
			onChosen: (action, extra) => Touchpad.assign(picker.control, picker.trigger, picker.app, action.kind === "none" ? null : action, extra)
			onCleared: Touchpad.assign(picker.control, picker.trigger, picker.app, null)
		}
	}

	// ── libinput (niri) ────────────────────────────────────────────────────
	SettingCard {
		anchor: "touchpad-pointing"
		title: "Pointing, tapping, scrolling"
		subtitle: "libinput's settings, kept in niri's config – for every touchpad"
		icon: "cursor_default_click"
		modified: NiriSettings.has(["input", "touchpad"]) && NiriSettings.kids(["input", "touchpad"]).length > 0
		onReset: NiriSettings.reset(["input", "touchpad"])

		PointerPanel {
			Layout.fillWidth: true
			device: "touchpad"
			active: root.active
		}
	}

	// ── what it says about itself ──────────────────────────────────────────
	SettingCard {
		anchor: "touchpad-about"
		visible: Touchpad.online
		title: "This touchpad"
		icon: "information_outline"

		GridLayout {
			Layout.fillWidth: true
			columns: 2
			columnSpacing: 18
			rowSpacing: 4

			Repeater {
				model: {
					const c = Touchpad.caps;
					const e = Touchpad.elan;
					const rows = [
						["Device", `${root.dev.name ?? ""} (${root.dev.id ?? ""})`],
						["Connected", `${root.dev.bus === "i2c" ? "I²C" : root.dev.bus} · ${root.dev.driver ?? ""} · ${root.dev.hidraw ?? ""}`],
						["Surface", c.width ? `${c.width} × ${c.height} mm, ${c.maxX} × ${c.maxY} points` : ""],
						["Fingers", c.contacts ? `${c.contacts} at once` : ""],
						["Kind", c.padTypeName ? `${c.padTypeName}${c.hasButton ? " with its own click" : ""}` : ""],
						["Mode", c.inputModeName ? `${c.inputModeName} (input mode ${c.inputMode})` : ""],
						["Precision Touchpad", c.certified ? "certified (Microsoft's blob present)" : "no certificate"],
						["Hardware switches", [c.switches?.surface ? "surface" : "", c.switches?.button ? "click" : "", c.latencyMode ? "latency" : ""].filter(s => s).join(", ")]
					];
					if (e) rows.push(
						["Firmware", `${e.firmware} · checksum ${e.firmwareChecksum}`],
						["Chip", `ELAN IC ${e.icType}, module ${e.module}, pattern ${e.pattern}, SM ${e.smVersion}`],
						["Boot loader", `IAP ${e.iapVersion} · checksum ${e.iapChecksum} · ${e.mainMode ? "running the firmware" : "in the boot loader"}`],
						["Sensor", `${e.tracesX} × ${e.tracesY} traces, ${e.resX} points/mm`],
						["Extras", [e.clickpad ? "clickpad" : "", e.force ? "force sensing" : "", e.eeprom ? "haptic EEPROM" : "", e.pressureAdjusted ? "pressure offset" : ""].filter(s => s).join(", ") || "none"]
					);
					return rows.filter(r => r[1]);
				}

				delegate: Item {
					id: cell

					required property var modelData
					required property int index

					Layout.columnSpan: 2
					Layout.fillWidth: true
					implicitHeight: line.implicitHeight

					RowLayout {
						id: line

						width: parent.width
						spacing: 18

						StyledText {
							Layout.preferredWidth: 160
							text: cell.modelData[0]
							tone: Theme.textSubtle
						}

						StyledText {
							Layout.fillWidth: true
							text: cell.modelData[1]
							wrapMode: Text.Wrap
						}
					}
				}
			}
		}
	}
}

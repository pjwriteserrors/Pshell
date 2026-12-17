pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import Quickshell
import Quickshell.Wayland
import qs.style.theme
import qs.core.services
import qs.style.widgets

// The workout on the PC, readable from across the room (TrainCoach service): the
// exercise and its sets on the left, the rest countdown and the heart rate
// on the right, the next exercise and the playlist below.
// Space/Enter set done (in a pause: go on), + 30 s more rest, S skip the
// rest, P pause / go on, Esc hide.
PanelWindow {
	id: root

	required property var modelData
	readonly property var s: TrainCoach.session ?? ({})
	readonly property bool resting: TrainCoach.resting
	readonly property int secs: TrainCoach.restLeft
	readonly property bool paused: TrainCoach.paused
	readonly property real zoom: Math.max(0.6, Math.min(width / 1600, height / 900))
	readonly property bool focusedHere: String(Popups.focusedScreen()?.name ?? "") === String(root.modelData.name)

	screen: root.modelData
	anchors {
		top: true
		bottom: true
		left: true
		right: true
	}
	exclusiveZone: 0
	color: Theme.bg
	WlrLayershell.namespace: "shell-train-coach"
	WlrLayershell.layer: WlrLayer.Top
	WlrLayershell.exclusionMode: ExclusionMode.Ignore
	WlrLayershell.keyboardFocus: root.focusedHere ? WlrKeyboardFocus.OnDemand : WlrKeyboardFocus.None

	function amount(reps, kg, hold) {
		return `${reps}${hold ? " s" : ""}${kg > 0 ? ` · ${kg} kg` : ""}`;
	}

	function clock(seconds) {
		return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
	}

	Item {
		anchors.fill: parent
		focus: true

		Keys.onPressed: event => {
			event.accepted = true;
			switch (event.key) {
			case Qt.Key_Space:
			case Qt.Key_Return:
			case Qt.Key_Enter:
				TrainCoach.act(root.paused ? "resume" : "done");
				break;
			case Qt.Key_P:
				TrainCoach.act(root.paused ? "resume" : "pause");
				break;
			case Qt.Key_Plus:
				TrainCoach.act("more");
				break;
			case Qt.Key_S:
				TrainCoach.act("skip");
				break;
			case Qt.Key_Escape:
				TrainCoach.hide();
				break;
			default:
				event.accepted = false;
			}
		}

		RowLayout {
			anchors.fill: parent
			spacing: 0

			// ── the exercise ──────────────────────────────────────────────
			ColumnLayout {
				Layout.fillWidth: true
				Layout.fillHeight: true
				Layout.preferredWidth: 1
				Layout.margins: 64 * root.zoom
				spacing: 10 * root.zoom

				StyledText {
					Layout.fillWidth: true
					text: `Exercise ${(root.s.index ?? 0) + 1} of ${root.s.total ?? 0}${root.s.day ? " · " + root.s.day : ""}`
					tone: Theme.textMuted
					font.pixelSize: 24 * root.zoom
					elide: Text.ElideRight
				}

				StyledText {
					Layout.fillWidth: true
					text: root.s.name ?? ""
					font.pixelSize: 84 * root.zoom
					font.weight: Font.Bold
					font.letterSpacing: -2 * root.zoom
					wrapMode: Text.Wrap
					maximumLineCount: 2
					elide: Text.ElideRight
				}

				StyledText {
					Layout.fillWidth: true
					text: `${root.s.sets ?? 0} × ${root.amount(root.s.reps ?? 0, root.s.kg ?? 0, root.s.hold)}`
					tone: Theme.textMuted
					font.pixelSize: 34 * root.zoom
				}

				// the sets: done ones ticked, the current one lit
				Flow {
					Layout.fillWidth: true
					Layout.topMargin: 26 * root.zoom
					spacing: 14 * root.zoom

					Repeater {
						model: Math.max(root.s.sets ?? 0, (root.s.logged ?? []).length)

						delegate: Rectangle {
							id: chip

							required property int index
							readonly property var done: (root.s.logged ?? [])[chip.index] ?? null
							readonly property bool current: !chip.done && chip.index === (root.s.logged ?? []).length

							width: 190 * root.zoom
							height: 96 * root.zoom
							radius: 24 * root.zoom
							color: chip.current ? Theme.primaryContainer : Theme.layer1
							border.width: chip.current ? 2 : 0
							border.color: Theme.primary

							ColumnLayout {
								anchors.centerIn: parent
								spacing: 2 * root.zoom

								RowLayout {
									Layout.alignment: Qt.AlignHCenter
									spacing: 8 * root.zoom

									Glyph {
										visible: !!chip.done
										icon: "check"
										size: 24 * root.zoom
										color: Theme.success
									}

									StyledText {
										text: `Set ${chip.index + 1}`
										tone: Theme.textMuted
										font.pixelSize: 20 * root.zoom
									}
								}

								StyledText {
									Layout.alignment: Qt.AlignHCenter
									text: chip.done ? root.amount(chip.done.reps, chip.done.kg, root.s.hold) : (chip.current ? root.amount(root.s.reps ?? 0, root.s.kg ?? 0, root.s.hold) : "")
									font.pixelSize: 28 * root.zoom
									font.weight: Font.DemiBold
								}
							}
						}
					}
				}

				Item {
					Layout.fillHeight: true
				}

				StyledText {
					Layout.fillWidth: true
					visible: !!root.s.next
					text: root.s.next ? `Next: <b>${root.s.next.name}</b> · ${root.s.next.sets} × ${root.amount(root.s.next.reps, root.s.next.kg, root.s.next.hold)}` : ""
					textFormat: Text.StyledText
					tone: Theme.textMuted
					font.pixelSize: 28 * root.zoom
					elide: Text.ElideRight
				}

				// the workout's progress
				Rectangle {
					Layout.fillWidth: true
					Layout.topMargin: 14 * root.zoom
					Layout.preferredHeight: 10 * root.zoom
					radius: height / 2
					color: Theme.layer2

					Rectangle {
						width: parent.width * Math.min(1, (root.s.done_sets ?? 0) / Math.max(1, root.s.total_sets ?? 1))
						height: parent.height
						radius: height / 2
						color: Theme.primary

						Behavior on width {
							Anim {}
						}
					}
				}

				RowLayout {
					Layout.fillWidth: true
					Layout.topMargin: 18 * root.zoom
					visible: TrainCoach.musicStarted && Music.current
					spacing: 16 * root.zoom

					Rectangle {
						Layout.preferredWidth: 56 * root.zoom
						Layout.preferredHeight: 56 * root.zoom
						radius: 14 * root.zoom
						color: Theme.layer2
						clip: true

						Image {
							anchors.fill: parent
							source: Music.art
							fillMode: Image.PreserveAspectCrop
							visible: Music.art !== ""
						}

						Glyph {
							anchors.centerIn: parent
							visible: Music.art === ""
							icon: "music"
							size: 26 * root.zoom
						}
					}

					ColumnLayout {
						Layout.fillWidth: true
						spacing: 0

						StyledText {
							Layout.fillWidth: true
							text: Music.song?.title || Music.titleOf(Music.path)
							font.pixelSize: 22 * root.zoom
							font.weight: Font.DemiBold
							elide: Text.ElideRight
						}

						StyledText {
							Layout.fillWidth: true
							text: TrainCoach.musicName
							tone: Theme.textMuted
							font.pixelSize: 18 * root.zoom
							elide: Text.ElideRight
						}
					}

					IconButton {
						Layout.preferredWidth: 52 * root.zoom
						Layout.preferredHeight: 52 * root.zoom
						icon: Music.playing ? "pause" : "play"
						onClicked: Music.toggle()
					}

					IconButton {
						Layout.preferredWidth: 52 * root.zoom
						Layout.preferredHeight: 52 * root.zoom
						icon: "skip_next"
						onClicked: Music.next()
					}
				}
			}

			// ── the rest and the heart rate ───────────────────────────────
			Rectangle {
				Layout.fillHeight: true
				Layout.fillWidth: true
				Layout.preferredWidth: 1
				color: Theme.layer1

				IconButton {
					anchors.top: parent.top
					anchors.right: parent.right
					anchors.margins: 28 * root.zoom
					width: 52 * root.zoom
					height: 52 * root.zoom
					icon: "close"
					onClicked: TrainCoach.hide()
				}

				RowLayout {
					anchors.top: parent.top
					anchors.left: parent.left
					anchors.margins: 40 * root.zoom
					visible: (root.s.hr ?? 0) > 0
					spacing: 10 * root.zoom

					Glyph {
						icon: "heart_pulse"
						size: 40 * root.zoom
						color: Theme.danger
					}

					StyledText {
						text: String(root.s.hr ?? "")
						tone: Theme.danger
						font.pixelSize: 44 * root.zoom
						font.weight: Font.DemiBold
						tabular: true
					}
				}

				Item {
					id: dial

					anchors.centerIn: parent
					anchors.verticalCenterOffset: -50 * root.zoom
					width: Math.min(parent.width * 0.7, parent.height * 0.55)
					height: width

					Ring {
						anchors.fill: parent
						thickness: 22 * root.zoom
						animated: false
						value: root.paused ? 1 : root.resting ? root.secs / Math.max(1, root.s.rest_total ?? 1) : 0
						color: root.paused ? Theme.warning : Theme.primary
					}

					ColumnLayout {
						anchors.centerIn: parent
						spacing: 0

						StyledText {
							Layout.alignment: Qt.AlignHCenter
							text: root.paused ? root.clock(TrainCoach.pausedSecs) : root.resting ? root.clock(root.secs) : `${Math.min((root.s.logged ?? []).length + 1, root.s.sets ?? 0)}`
							tone: root.paused ? Theme.warning : Theme.text
							font.pixelSize: dial.width * 0.3
							font.weight: Font.Light
							font.letterSpacing: -4 * root.zoom
							tabular: true
						}

						StyledText {
							Layout.alignment: Qt.AlignHCenter
							text: root.paused ? (TrainCoach.restHeld > 0 ? `Paused · rest ${root.clock(TrainCoach.restHeld)} left` : "Paused") : root.resting ? "Rest" : `Set of ${root.s.sets ?? 0}`
							tone: Theme.textMuted
							font.pixelSize: 28 * root.zoom
						}
					}
				}

				RowLayout {
					anchors.horizontalCenter: parent.horizontalCenter
					anchors.bottom: parent.bottom
					anchors.bottomMargin: 56 * root.zoom
					spacing: 18 * root.zoom

					Repeater {
						model: [
							{ label: "+30 s", action: "more", wide: false, show: !root.paused && root.resting },
							{ label: "Skip", action: "skip", wide: false, show: !root.paused && root.resting },
							{ icon: "pause", action: "pause", wide: false, narrow: true, show: !root.paused },
							{ label: "Set done", action: "done", wide: true, show: !root.paused },
							{ label: "Resume", icon: "play", action: "resume", wide: true, show: root.paused }
						]

						delegate: Rectangle {
							id: button

							required property var modelData

							visible: button.modelData.show
							Layout.preferredWidth: (button.modelData.wide ? 300 : button.modelData.narrow ? 84 : 170) * root.zoom
							Layout.preferredHeight: 84 * root.zoom
							radius: height / 2
							color: button.modelData.wide ? Theme.primary : Theme.layer3
							opacity: area.pressed ? 0.8 : 1

							RowLayout {
								anchors.centerIn: parent
								spacing: 10 * root.zoom

								Glyph {
									visible: !!button.modelData.icon
									icon: button.modelData.icon ?? ""
									size: 34 * root.zoom
									color: button.modelData.wide ? Theme.onPrimary : Theme.text
								}

								StyledText {
									visible: !!button.modelData.label
									text: button.modelData.label ?? ""
									tone: button.modelData.wide ? Theme.onPrimary : Theme.text
									surface: button.color
									font.pixelSize: 30 * root.zoom
									font.weight: Font.DemiBold
								}
							}

							MouseArea {
								id: area

								anchors.fill: parent
								cursorShape: Qt.PointingHandCursor
								onClicked: TrainCoach.act(button.modelData.action)
							}
						}
					}
				}
			}
		}
	}
}

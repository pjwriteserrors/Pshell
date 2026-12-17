pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.style.widgets
import qs.core.services
import "../../lib/GameText.js" as GameText

// A game of another PC on its way here (Remote.play): woken, signed in, the
// game started there, Sunshine, Moonlight here. A step already true is
// ticked at once; once Moonlight's window is up the library gives way.
Item {
	id: root

	// the game as the library has it (cover, name)
	property var game: null

	readonly property bool up: Remote.wantGame !== "" && Remote.target !== "" && Remote.phase !== ""
	readonly property bool failed: Remote.phase === "failed"
	readonly property color accent: GameText.accent(root.game, Theme.primary)
	readonly property var device: Remote.targetDevice
	readonly property int at: Remote.phaseIndex(root.failed ? Remote.failedPhase : Remote.phase)
	property real now: Date.now()

	signal finished

	readonly property var steps: [
		{ title: "Wake", phases: ["packet", "power"] },
		{ title: "Sign in", phases: ["login"] },
		{ title: "Start game", phases: ["game"] },
		{ title: "Sunshine", phases: ["sunshine"] },
		{ title: Remote.pairing ? "Moonlight · pairing" : "Moonlight", phases: ["moonlight"] }
	]

	function stateOf(step) {
		if (Remote.phase === "done") return "done";
		const indexes = step.phases.map(phase => Remote.phaseIndex(phase));
		if (root.at > Math.max(...indexes)) return "done";
		if (indexes.indexOf(root.at) >= 0) return root.failed ? "failed" : "active";
		return "idle";
	}

	visible: opacity > 0.01
	opacity: root.up ? 1 : 0

	Behavior on opacity {
		Anim {}
	}

	Timer {
		interval: 1000
		repeat: true
		running: root.up && !root.failed
		onTriggered: root.now = Date.now()
	}

	// arrived: Moonlight's window is up, the library goes
	Connections {
		target: Remote

		function onArrived() {
			if (Remote.wantGame !== "") root.finished();
		}
	}

	Rectangle {
		anchors.fill: parent
		color: Qt.rgba(0, 0, 0, 0.55)

		MouseArea {
			anchors.fill: parent
			enabled: root.up
		}
	}

	Rectangle {
		id: card

		anchors.centerIn: parent
		width: 560
		height: column.implicitHeight + 60
		radius: 22
		color: Qt.rgba(0.1, 0.08, 0.07, 0.94)
		border.width: 1
		border.color: Qt.rgba(1, 1, 1, 0.12)
		scale: root.up ? 1 : 0.94

		Behavior on scale {
			SpatialAnim {}
		}

		ColumnLayout {
			id: column

			anchors.left: parent.left
			anchors.right: parent.right
			anchors.top: parent.top
			anchors.margins: 30
			spacing: 4

			RowLayout {
				Layout.bottomMargin: 20
				spacing: 18

				CoverArt {
					Layout.preferredWidth: 64
					Layout.preferredHeight: 96
					game: root.game
					radius: 10
				}

				ColumnLayout {
					spacing: 4

					StyledText {
						text: Remote.gameName
						tone: "white"
						surface: "transparent"
						font.pixelSize: 22
						font.weight: Font.Black
						elide: Text.ElideRight
						Layout.maximumWidth: 400
					}

					StyledText {
						text: `on ${root.device?.name ?? ""}`
						tone: Qt.rgba(1, 1, 1, 0.55)
						surface: "transparent"
						font.pixelSize: Theme.size.body
					}
				}
			}

			Repeater {
				model: root.steps

				delegate: ColumnLayout {
					id: step

					required property var modelData
					required property int index
					readonly property string state: root.stateOf(step.modelData)

					Layout.fillWidth: true
					spacing: 4

					Rectangle {
						Layout.fillWidth: true
						Layout.preferredHeight: 46
						radius: 12
						color: step.state === "active" ? Qt.alpha(root.accent, 0.12) : (step.state === "failed" ? Qt.alpha(Theme.danger, 0.12) : "transparent")

						RowLayout {
							anchors.fill: parent
							anchors.leftMargin: 14
							anchors.rightMargin: 14
							spacing: 14

							Item {
								Layout.preferredWidth: 26
								Layout.preferredHeight: 26

								Rectangle {
									anchors.fill: parent
									radius: 13
									visible: step.state !== "active"
									color: step.state === "done" ? Theme.success : (step.state === "failed" ? Theme.danger : "transparent")
									border.width: step.state === "idle" ? 2 : 0
									border.color: Qt.rgba(1, 1, 1, 0.2)

									Glyph {
										anchors.centerIn: parent
										visible: step.state !== "idle"
										icon: step.state === "failed" ? "alert" : "check"
										size: 15
										color: Qt.rgba(0, 0, 0, 0.75)
										surface: "transparent"
									}

									StyledText {
										anchors.centerIn: parent
										visible: step.state === "idle"
										text: step.index + 1
										tone: Qt.rgba(1, 1, 1, 0.4)
										surface: "transparent"
										font.pixelSize: Theme.size.small
										font.weight: Font.Black
									}
								}

								Spinner {
									anchors.fill: parent
									visible: step.state === "active"
									color: root.accent
								}
							}

							StyledText {
								Layout.fillWidth: true
								text: step.modelData.title
								tone: step.state === "idle" ? Qt.rgba(1, 1, 1, 0.4) : (step.state === "done" ? Qt.rgba(1, 1, 1, 0.75) : "white")
								surface: "transparent"
								font.pixelSize: Theme.size.title
								font.weight: step.state === "active" || step.state === "failed" ? Font.Bold : Font.Medium
							}

							StyledText {
								visible: step.state === "active"
								text: {
									const seconds = Math.max(0, Math.floor((root.now - Remote.phaseAt) / 1000));
									return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
								}
								tone: Qt.rgba(1, 1, 1, 0.55)
								surface: "transparent"
								font.pixelSize: Theme.size.body
							}
						}
					}

					StyledText {
						visible: step.state === "failed"
						Layout.fillWidth: true
						Layout.leftMargin: 54
						text: Remote.failure
						tone: "#ffb3b3"
						surface: "transparent"
						wrapMode: Text.WordWrap
						font.pixelSize: Theme.size.body
					}
				}
			}

			RowLayout {
				Layout.topMargin: 20
				spacing: 10

				Item {
					Layout.fillWidth: true
				}

				TextButton {
					implicitHeight: 42
					variant: "tonal"
					text: root.failed ? "Close" : "Cancel"
					onClicked: Remote.cancel()
				}

				TextButton {
					visible: root.failed && Remote.remedy === "moonlight"
					implicitHeight: 42
					variant: "filled"
					icon: "download"
					text: "Install Moonlight"
					onClicked: Remote.installMoonlight()
				}

				TextButton {
					visible: root.failed && Remote.remedy !== "moonlight"
					implicitHeight: 42
					variant: "filled"
					icon: "refresh"
					text: "Retry"
					onClicked: Remote.retry()
				}
			}
		}
	}
}

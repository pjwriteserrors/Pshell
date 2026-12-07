pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import Quickshell
import qs.style.theme
import qs.style.widgets
import qs.core.services

// The niri-canvas fork: per monitor, whether the canvas rule stays quiet,
// suggests (the mode icon in the bar lights up) or switches by itself, and
// the threshold it learned from manual switches.
SettingsPage {
	id: root

	title: "Canvas"

	Repeater {
		model: Quickshell.screens

		delegate: SettingCard {
			id: card

			required property var modelData
			readonly property string output: String(card.modelData.name)
			readonly property real threshold: CanvasRule.threshold(card.output)
			readonly property real ratio: CanvasRule.ratio[card.output] ?? 0

			anchor: `canvas-${card.output}`
			title: card.output
			subtitle: `R ${card.ratio.toFixed(2)} · threshold ${card.threshold.toFixed(2)}${NiriCanvas.isCanvas(card.output) ? " · canvas" : ""}`
			icon: NiriCanvas.isCanvas(card.output) ? "crop_free" : "view_column_outline"
			trailing: [
				TextButton {
					visible: card.threshold !== 1 || (CanvasRule.outputs[card.output]?.samples?.length ?? 0) > 0
					text: "Reset"
					icon: "restore"
					onActivated: CanvasRule.resetThreshold(card.output)
				}
			]

			Segmented {
				Layout.fillWidth: true
				options: [{ value: "off", label: "Off" }, { value: "suggest", label: "Suggest", icon: "lightbulb_outline" }, { value: "auto", label: "Automatic", icon: "auto_fix" }]
				current: CanvasRule.level(card.output)
				onSelected: value => CanvasRule.setLevel(card.output, value)
			}
		}
	}

	// rewinding: the slider picks a snapshot, its far right is now
	SettingCard {
		id: history

		readonly property int count: CanvasStore.history.length
		property int index: history.count
		readonly property var snap: history.index < history.count ? CanvasStore.history[history.index] : null
		readonly property var shown: history.snap ?? CanvasStore.snapshot()

		visible: history.count > 0
		anchor: "canvas-history"
		title: "History"
		subtitle: history.snap ? `${Format.stamp(history.snap.at / 1000)} ${Qt.formatTime(new Date(history.snap.at), "HH:mm")} · ${Format.ago(history.snap.at)} ago` : "Now"
		icon: "history"
		trailing: [
			TextButton {
				visible: history.snap !== null
				text: "Restore"
				icon: "restore"
				onActivated: {
					CanvasStore.restore(history.snap, false);
					history.index = CanvasStore.history.length;
				}
			}
		]
		onCountChanged: history.index = history.count

		CanvasPreview {
			Layout.fillWidth: true
			Layout.preferredHeight: 150
			snap: history.shown
		}

		PillSlider {
			Layout.fillWidth: true
			icon: "history"
			value: history.count > 0 ? history.index / history.count : 1
			stepSize: history.count > 0 ? 1 / history.count : 1
			valueText: history.snap ? Qt.formatTime(new Date(history.snap.at), "HH:mm") : "Now"
			onMoved: value => history.index = Math.round(value * history.count)
		}
	}

	SettingCard {
		id: scenes

		anchor: "canvas-scenes"
		title: "Scenes"
		icon: "view_dashboard_outline"

		RowLayout {
			Layout.fillWidth: true
			spacing: 8

			Field {
				id: sceneName

				Layout.fillWidth: true
				placeholder: "Name"
				icon: "view_dashboard_outline"
				onAccepted: save.activated()
			}

			TextButton {
				id: save

				enabled: sceneName.text.trim() !== "" && Object.keys(NiriCanvas.byOutput).length > 0
				text: CanvasStore.sceneNamed(sceneName.text) ? "Replace" : "Save"
				icon: "content_save_outline"
				onActivated: {
					if (CanvasStore.saveScene(sceneName.text)) sceneName.text = "";
				}
			}
		}

		Repeater {
			model: CanvasStore.scenes

			delegate: ListItem {
				id: scene

				required property var modelData

				Layout.fillWidth: true
				icon: "view_dashboard_outline"
				title: scene.modelData.name
				subtitle: [`${scene.modelData.outputs.reduce((n, o) => n + (o.windows?.length ?? 0), 0)} windows`, scene.modelData.from ?? "",
					scene.modelData.updated ? Format.day(scene.modelData.updated) : ""].filter(s => s).join(" · ")

				TextButton {
					text: "Open"
					icon: "play_outline"
					variant: "ghost"
					onActivated: CanvasStore.openScene(scene.modelData)
				}

				TextButton {
					text: "Delete"
					icon: "delete_outline"
					variant: "ghost"
					confirm: true
					onActivated: CanvasStore.deleteScene(scene.modelData)
				}
			}
		}
	}

	SettingCard {
		visible: CanvasStore.bookmarks.length > 0
		anchor: "canvas-bookmarks"
		title: "Bookmarks"
		icon: "bookmark_outline"

		Repeater {
			model: CanvasStore.bookmarks

			delegate: ListItem {
				id: mark

				required property var modelData

				Layout.fillWidth: true
				icon: "bookmark_outline"
				title: mark.modelData.name
				subtitle: `${mark.modelData.output} · ${Math.round(mark.modelData.zoom * 100)} %`

				TextButton {
					text: "Go"
					icon: "crosshairs_gps"
					variant: "ghost"
					onActivated: CanvasStore.jump(mark.modelData)
				}

				TextButton {
					text: "Delete"
					icon: "delete_outline"
					variant: "ghost"
					confirm: true
					onActivated: CanvasStore.deleteBookmark(mark.modelData)
				}
			}
		}
	}
}

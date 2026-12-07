pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import qs.style.theme
import qs.style.widgets
import qs.core.services

// LED strips (core/services/Wled.qml): every WLED strip pshell-core has, as
// soon as it is there – on, brightness, its presets, and the presets of the
// shell and the server it follows. Adding and the full settings live in
// netcore's portal (/smarthome/leds).
SettingsPage {
	id: root

	title: "LED strips"
	description: "WLED strips of pshell-core."

	onActiveChanged: if (root.active) root.refresh()
	Component.onCompleted: root.refresh()

	function refresh() {
		Wled.load();
		for (const strip of Wled.strips) Wled.loadDetails(strip.id);
	}

	Connections {
		target: Wled
		function onStripsChanged() {
			if (!root.active) return;
			for (const strip of Wled.strips) if (!Wled.details[strip.id]) Wled.loadDetails(strip.id);
		}
	}

	headerTrailing: TextButton {
		text: "netcore"
		icon: "open_in_new"
		visible: Netcore.url !== ""
		onActivated: Wled.open("")
	}

	SettingCard {
		visible: !Wled.online || Wled.strips.length === 0
		title: !Wled.online ? "pshell-core is not reachable" : (Wled.loaded ? "No LED strips yet" : "Loading …")
		icon: "led_strip_variant"
		subtitle: Wled.error

		trailing: TextButton {
			visible: Wled.online && Wled.loaded && Netcore.url !== ""
			text: "Search"
			icon: "radar"
			onActivated: Wled.open("")
		}
	}

	Repeater {
		model: Wled.strips

		delegate: SettingCard {
			id: card

			required property var modelData
			readonly property var view: card.modelData.view ?? {}
			readonly property var detail: Wled.details[card.modelData.id] ?? {}
			readonly property var presets: Object.entries(card.detail.presets ?? {}).filter(([key, p]) => key !== "0" && p && p.n).map(([key, p]) => ({ id: Number(key), name: p.n, playlist: !!p.playlist }))
			readonly property string colour: {
				const c = card.view.col?.[0];
				return c ? "#" + c.slice(0, 3).map(v => Number(v).toString(16).padStart(2, "0")).join("") : Theme.primary;
			}

			anchor: `wled-${card.modelData.id}`
			title: card.modelData.name
			subtitle: !card.view.online ? "Offline" : !card.view.on ? "Off" : [card.view.layer ? (Wled.sources.find(s => s.id === card.view.layer)?.name ?? card.view.layer) : String(card.view.fx ?? "").replace(/@.*$/, ""), `${Math.round((card.view.bri ?? 0) / 2.55)} %`].filter(s => s).join(" · ")
			icon: "led_strip_variant"

			trailing: RowLayout {
				spacing: 6

				IconButton {
					icon: "open_in_new"
					onClicked: Wled.open(card.modelData.id)
				}

				Toggle {
					checked: !!card.view.on
					enabled: !!card.view.online
					onToggled: on => Wled.setOn(card.modelData.id, on)
				}
			}

			Rectangle {
				Layout.fillWidth: true
				Layout.preferredHeight: 6
				radius: 3
				opacity: card.view.on && card.view.online ? 1 : 0.25
				gradient: Gradient {
					orientation: Gradient.Horizontal
					GradientStop { position: 0; color: card.colour }
					GradientStop { position: 1; color: card.view.col?.[1] ? "#" + card.view.col[1].slice(0, 3).map(v => Number(v).toString(16).padStart(2, "0")).join("") : card.colour }
				}
			}

			ValueSlider {
				Layout.fillWidth: true
				enabled: !!card.view.online
				icon: "brightness_6"
				label: "Brightness"
				from: 1
				to: 100
				step: 1
				unit: "%"
				value: Math.round((card.view.bri ?? 128) / 2.55)
				onMoved: value => briLater.pending = value
			}

			Timer {
				id: briLater

				property real pending: -1

				interval: 180
				running: briLater.pending >= 0
				onTriggered: {
					Wled.setBri(card.modelData.id, briLater.pending * 2.55);
					briLater.pending = -1;
				}
			}

			SectionLabel {
				visible: card.presets.length > 0
				text: "Presets"
			}

			Flow {
				Layout.fillWidth: true
				spacing: 8
				visible: card.presets.length > 0

				Repeater {
					model: card.presets

					delegate: Chip {
						required property var modelData

						text: modelData.name
						icon: modelData.playlist ? "play" : ""
						accent: card.colour
						onClicked: Wled.preset(card.modelData.id, modelData.id)
					}
				}
			}

			SectionLabel {
				text: "Shell & server"
			}

			Flow {
				Layout.fillWidth: true
				spacing: 8

				Repeater {
					model: Wled.sources

					delegate: Chip {
						required property var modelData

						text: modelData.name
						icon: modelData.icon
						selected: (card.modelData.sources ?? []).includes(modelData.id)
						onClicked: Wled.toggleSource(card.modelData.id, modelData.id)
					}
				}
			}
		}
	}
}

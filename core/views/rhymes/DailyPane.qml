pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls
import qs.style.theme
import qs.style.widgets
import qs.core.services

// Daily beats: today's beat and word, every day drawn so far (the words of
// the last days, the beats and words of all), the categories the beats are
// drawn from and the user's own words.
Item {
	id: pane

	readonly property var days: Rhymes.daily.days ?? []
	readonly property var todayEntry: pane.days.find(d => d.date === Rhymes.daily.today) ?? null
	property bool editing: false

	Component.onCompleted: Rhymes.refreshDaily()

	function dateText(date) {
		return Qt.formatDate(new Date(`${date}T12:00:00`), "ddd d MMM");
	}

	function open(entry) {
		if (entry.here) Rhymes.load(entry.id);
		else if (entry.kept) Rhymes.load(entry.kept);
		else if (entry.video?.url) Qt.openUrlExternally(entry.video.url);
	}

	ListView {
		id: list

		anchors.fill: parent
		clip: true
		spacing: 2
		visible: !pane.editing
		model: pane.days.filter(d => d.date !== Rhymes.daily.today)
		boundsBehavior: Flickable.StopAtBounds
		ScrollBar.vertical: ThinScrollBar {}

		header: Column {
			width: list.width
			spacing: 10
			bottomPadding: 10

			// today
			Clickable {
				id: today

				x: 12
				width: parent.width - 24
				height: todayColumn.implicitHeight + 28
				radius: Theme.radius.large
				color: Qt.alpha(Theme.primary, Rhymes.day?.date === Rhymes.daily.today ? 0.2 : 0.12)
				onClicked: Rhymes.openDaily()

				Column {
					id: todayColumn

					x: 16
					y: 14
					width: parent.width - 32
					spacing: 4

					Row {
						spacing: 8

						Glyph {
							anchors.verticalCenter: parent.verticalCenter
							icon: "calendar_today"
							size: 16
							color: Theme.primary
						}

						StyledText {
							anchors.verticalCenter: parent.verticalCenter
							text: pane.todayEntry ? (pane.todayEntry.title || pane.todayEntry.name || pane.todayEntry.category) : "Today's beat"
							font.weight: Font.DemiBold
							tone: Theme.primary
						}

						Spinner {
							anchors.verticalCenter: parent.verticalCenter
							width: 14
							height: 14
							visible: Rhymes.jobRunning("daily")
						}
					}

					StyledText {
						width: parent.width
						visible: text !== ""
						text: pane.todayEntry ? `${pane.todayEntry.category} · ${pane.todayEntry.word}` : (Rhymes.jobs.daily?.state === "running" ? (Rhymes.jobs.daily.text || "") : "")
						elide: Text.ElideRight
						font.pixelSize: Theme.size.small
						tone: Theme.textMuted
					}

					StyledText {
						width: parent.width
						visible: text !== ""
						text: pane.todayEntry?.first ?? ""
						elide: Text.ElideRight
						font.pixelSize: Theme.size.small
						tone: Theme.textSubtle
					}
				}
			}

			Row {
				x: 16
				spacing: 14

				Row {
					spacing: 4
					visible: (Rhymes.daily.streak ?? 0) > 0

					Glyph {
						anchors.verticalCenter: parent.verticalCenter
						icon: "fire"
						size: 14
						color: Theme.warning
					}

					StyledText {
						anchors.verticalCenter: parent.verticalCenter
						text: Rhymes.daily.streak === 1 ? "1 day" : `${Rhymes.daily.streak} days`
						font.pixelSize: Theme.size.small
						tone: Theme.textMuted
					}
				}

				StyledText {
					text: pane.days.length === 1 ? "1 beat" : `${pane.days.length} beats`
					font.pixelSize: Theme.size.small
					tone: Theme.textSubtle
				}
			}
		}

		footer: Item {
			width: list.width
			height: 52

			TextButton {
				x: 12
				y: 10
				text: "Categories and words"
				icon: "tag_outline"
				variant: "ghost"
				onActivated: pane.editing = true
			}
		}

		delegate: Clickable {
			id: entry

			required property var modelData
			readonly property bool current: Rhymes.day?.date === entry.modelData.date
			property bool renaming: false

			x: 8
			width: list.width - 16
			height: entryColumn.implicitHeight + 18
			radius: Theme.radius.medium
			color: entry.current ? Theme.layer2 : "transparent"
			acceptedButtons: Qt.LeftButton | Qt.RightButton
			onClicked: if (!entry.renaming) pane.open(entry.modelData)
			onRightClicked: mouse => {
				const day = entry.modelData;
				menu.entries = [
					{ text: "Rename", icon: "pencil_outline", action: () => entry.renaming = true },
					{ text: "Open the beat", icon: "youtube", enabled: !!day.video?.url, action: () => Qt.openUrlExternally(day.video.url) },
					{ text: "Keep", icon: "content_save_outline", enabled: day.here && day.words > 0, action: () => Rhymes.keepDay(day.date) }
				];
				menu.show(entry, mouse.x, mouse.y);
			}

			Column {
				id: entryColumn

				x: 16
				y: 9
				width: parent.width - 28
				spacing: 2

				Item {
					width: parent.width
					height: 26

					StyledText {
						anchors.verticalCenter: parent.verticalCenter
						width: parent.width - state.width - 10
						visible: !entry.renaming
						text: entry.modelData.title || entry.modelData.name || entry.modelData.category || ""
						elide: Text.ElideRight
						font.weight: entry.current ? Font.DemiBold : Font.Medium
					}

					RenameField {
						id: renamer

						anchors.verticalCenter: parent.verticalCenter
						width: parent.width - state.width - 10
						visible: entry.renaming
						text: entry.modelData.title || entry.modelData.name || ""
						onDone: title => {
							entry.renaming = false;
							Rhymes.renameDay(entry.modelData.date, title, entry.modelData.kept || "");
						}
						onCancelled: entry.renaming = false
					}

					Row {
						id: state

						anchors.right: parent.right
						anchors.verticalCenter: parent.verticalCenter
						spacing: 4

						StyledText {
							anchors.verticalCenter: parent.verticalCenter
							text: entry.modelData.kept ? "Kept" : (entry.modelData.here ? `${entry.modelData.left} d` : "Gone")
							font.pixelSize: Theme.size.tiny
							font.weight: Font.Medium
							tone: entry.modelData.kept ? Theme.primary : (entry.modelData.here && entry.modelData.left <= 5 ? Theme.danger : Theme.textFaint)
						}
					}
				}

				Row {
					width: parent.width
					spacing: 5

					Glyph {
						anchors.verticalCenter: parent.verticalCenter
						icon: entry.modelData.used ? "check_circle" : "check_circle_outline"
						size: 12
						color: entry.modelData.used ? Theme.success : Theme.textFaint
					}

					StyledText {
						anchors.verticalCenter: parent.verticalCenter
						width: parent.width - 17
						text: `${pane.dateText(entry.modelData.date)} · ${entry.modelData.category ?? ""} · ${entry.modelData.word ?? ""}`
						elide: Text.ElideRight
						font.pixelSize: Theme.size.small
						tone: Theme.textMuted
					}
				}

				StyledText {
					width: parent.width
					visible: text !== ""
					text: entry.modelData.first ?? ""
					elide: Text.ElideRight
					font.pixelSize: Theme.size.small
					tone: entry.modelData.here || entry.modelData.kept ? Theme.text : Theme.textFaint
				}
			}
		}
	}

	// ── categories and words ───────────────────────────────────────────────
	Flickable {
		id: settings

		anchors.fill: parent
		visible: pane.editing
		contentHeight: settingsColumn.implicitHeight + 24
		clip: true
		boundsBehavior: Flickable.StopAtBounds
		ScrollBar.vertical: ThinScrollBar {}

		readonly property var config: Rhymes.daily.config ?? { categories: [], words: [] }

		Column {
			id: settingsColumn

			x: 12
			y: 4
			width: settings.width - 24
			spacing: 10

			Row {
				spacing: 6

				IconButton {
					width: 30
					height: 30
					icon: "arrow_left"
					onClicked: pane.editing = false
				}

				StyledText {
					anchors.verticalCenter: parent.verticalCenter
					text: "Categories"
					font.weight: Font.DemiBold
				}
			}

			Repeater {
				model: settings.config.categories ?? []

				Item {
					id: category

					required property var modelData
					required property int index

					width: settingsColumn.width
					height: 40

					Column {
						x: 6
						anchors.verticalCenter: parent.verticalCenter
						width: parent.width - 46

						StyledText {
							width: parent.width
							text: category.modelData.name
							elide: Text.ElideRight
							font.weight: Font.Medium
						}

						StyledText {
							width: parent.width
							text: category.modelData.query
							elide: Text.ElideRight
							font.pixelSize: Theme.size.tiny
							tone: Theme.textSubtle
						}
					}

					IconButton {
						anchors.right: parent.right
						anchors.verticalCenter: parent.verticalCenter
						width: 28
						height: 28
						icon: "close"
						onClicked: Rhymes.setDailyConfig({ categories: settings.config.categories.filter((c, i) => i !== category.index) })
					}
				}
			}

			Field {
				id: newCategory

				width: parent.width
				icon: "plus"
				placeholder: "Category"
				onAccepted: {
					const text = newCategory.text.trim();
					if (text === "") return;
					const query = /type beat/i.test(text) ? text : `${text} type beat`;
					const name = text.replace(/\s*type beat\s*$/i, "").trim() || text;
					Rhymes.setDailyConfig({ categories: (settings.config.categories ?? []).concat([{ name: name, query: query }]) });
					newCategory.text = "";
				}
			}

			StyledText {
				topPadding: 10
				text: "Words"
				font.weight: Font.DemiBold
			}

			Flow {
				width: parent.width
				spacing: 6

				Repeater {
					model: settings.config.words ?? []

					Chip {
						required property string modelData

						text: modelData
						icon: "close"
						onClicked: Rhymes.setDailyConfig({ words: settings.config.words.filter(w => w !== modelData) })
					}
				}
			}

			Field {
				id: newWord

				width: parent.width
				icon: "plus"
				placeholder: "Word"
				onAccepted: {
					const words = newWord.text.split(/[,\s]+/).filter(w => w !== "");
					if (words.length === 0) return;
					Rhymes.setDailyConfig({ words: (settings.config.words ?? []).concat(words) });
					newWord.text = "";
				}
			}

			Row {
				topPadding: 10
				spacing: 10

				Toggle {
					anchors.verticalCenter: parent.verticalCenter
					checked: Rhymes.setting("dailyNotify", true)
					onToggled: checked => Rhymes.setSetting("dailyNotify", checked)
				}

				StyledText {
					anchors.verticalCenter: parent.verticalCenter
					text: "Notify from"
				}

				Clickable {
					anchors.verticalCenter: parent.verticalCenter
					width: hourLabel.implicitWidth + 20
					height: 28
					radius: Theme.radius.small
					color: Theme.layer1
					wheelEnabled: true
					onClicked: Rhymes.setSetting("dailyHour", (Rhymes.setting("dailyHour", 12) + 1) % 24)
					onScrolled: wheel => Rhymes.setSetting("dailyHour", (Rhymes.setting("dailyHour", 12) + (wheel.angleDelta.y > 0 ? 1 : 23)) % 24)

					StyledText {
						id: hourLabel

						anchors.centerIn: parent
						text: `${String(Rhymes.setting("dailyHour", 12)).padStart(2, "0")}:00`
						tabular: true
					}
				}
			}
		}
	}

	SmallMenu {
		id: menu

		parent: pane
	}
}

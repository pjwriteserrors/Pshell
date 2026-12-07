pragma ComponentBehavior: Bound

import QtQuick
import qs.style.theme
import qs.style.widgets
import qs.core.services

// Above a daily beat's words: the category, the word that has to be in them,
// who made the beat and on what terms, how long the day stays, and keeping it.
Column {
	id: strip

	readonly property var day: Rhymes.day
	readonly property bool empty: {
		void Rhymes.lines.count;
		void Rhymes.analysis;
		return Rhymes.textNow().trim() === "";
	}
	property bool terms: false

	visible: strip.day !== null
	spacing: 8

	component Pill: Clickable {
		id: pill

		property string icon: ""
		property string text: ""
		property color accent: Theme.textMuted
		property bool strong: false

		implicitWidth: pillRow.implicitWidth + 20
		implicitHeight: 28
		radius: height / 2
		color: pill.strong ? Qt.alpha(pill.accent, 0.18) : Theme.layer1
		interactive: false

		Row {
			id: pillRow

			anchors.centerIn: parent
			spacing: 6

			Glyph {
				anchors.verticalCenter: parent.verticalCenter
				visible: pill.icon !== ""
				icon: pill.icon
				size: 14
				color: pill.accent
			}

			StyledText {
				anchors.verticalCenter: parent.verticalCenter
				text: pill.text
				font.pixelSize: Theme.size.small
				font.weight: pill.strong ? Font.DemiBold : Font.Medium
				tone: pill.strong ? pill.accent : Theme.textMuted
			}
		}
	}

	Flow {
		width: parent.width
		spacing: 6

		Pill {
			icon: "calendar_today"
			text: strip.day ? Qt.formatDate(new Date(`${strip.day.date}T12:00:00`), "ddd d MMM") : ""
			accent: Theme.primary
			strong: true
		}

		Pill {
			icon: "tag_outline"
			text: strip.day?.category ?? ""
		}

		Pill {
			icon: Rhymes.wordUsed ? "check_circle" : "format_quote_open"
			text: strip.day?.word ?? ""
			accent: Rhymes.wordUsed ? Theme.success : Theme.warning
			strong: true
		}

		Pill {
			icon: "youtube"
			text: strip.day?.credit || strip.day?.video?.channel || ""
			interactive: true
			onClicked: if (strip.day?.video?.url) Qt.openUrlExternally(strip.day.video.url)
		}

		Pill {
			icon: "information_outline"
			text: strip.day?.limit || "Terms"
			interactive: (strip.day?.license ?? []).length > 0
			strong: strip.terms
			accent: strip.terms ? Theme.primary : Theme.textMuted
			onClicked: strip.terms = !strip.terms
		}

		Pill {
			icon: "timer_sand"
			text: Rhymes.dayLeft === 1 ? "1 day left" : `${Rhymes.dayLeft} days left`
			accent: Rhymes.dayLeft <= 5 ? Theme.danger : Theme.textMuted
			strong: Rhymes.dayLeft <= 5
		}

		Spinner {
			width: 18
			height: 28
			visible: Rhymes.jobRunning("dailyBeat") || Rhymes.jobRunning("daily") || Rhymes.jobRunning("dailyKeep")
		}

		IconButton {
			width: 28
			height: 28
			icon: "shuffle_variant"
			visible: strip.empty && !(strip.day?.redrawn?.beat ?? false) && !Rhymes.jobRunning("daily")
			onClicked: Rhymes.drawAgain("beat")
		}

		IconButton {
			width: 28
			height: 28
			icon: "dice_5"
			visible: strip.empty && !(strip.day?.redrawn?.word ?? false) && !Rhymes.jobRunning("daily")
			onClicked: Rhymes.drawAgain("word")
		}

		TextButton {
			height: 28
			text: "Keep"
			icon: "content_save_outline"
			visible: !strip.empty && !Rhymes.jobRunning("dailyKeep")
			onActivated: Rhymes.keepDay()
		}
	}

	Column {
		width: parent.width
		spacing: 2
		visible: strip.terms

		StyledText {
			text: strip.day?.creditRequired ? `Credit: ${strip.day?.credit ?? ""}` : ""
			visible: text !== ""
			font.pixelSize: Theme.size.small
			font.weight: Font.DemiBold
			tone: Theme.textMuted
		}

		Repeater {
			model: strip.day?.license ?? []

			StyledText {
				required property string modelData

				width: strip.width
				text: modelData
				wrapMode: Text.Wrap
				font.pixelSize: Theme.size.small
				tone: Theme.textSubtle
			}
		}
	}
}

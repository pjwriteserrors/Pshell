pragma ComponentBehavior: Bound

import QtQuick
import qs.style.theme
import qs.style.widgets
import qs.core.services

// Above a daily beat's words: the word that has to be in them, the beat's
// category and maker, its terms, how long the day stays, and keeping it.
Column {
	id: root

	readonly property var day: Rhymes.day
	readonly property bool empty: {
		void Rhymes.lines.count;
		void Rhymes.analysis;
		return Rhymes.textNow().trim() === "";
	}
	readonly property color accent: Rhymes.wordUsed ? Theme.success : Theme.warning
	readonly property bool busy: Rhymes.jobRunning("dailyBeat") || Rhymes.jobRunning("daily") || Rhymes.jobRunning("dailyKeep")
	property bool terms: false

	visible: root.day !== null

	Rectangle {
		id: card

		width: root.width
		height: body.implicitHeight + 28
		radius: Theme.radius.large
		color: Theme.layer1
		border.width: 1
		border.color: Qt.alpha(Theme.outline, 0.35)
		clip: true

		Behavior on height {
			SpatialAnim {}
		}

		// a soft wash of the word's colour from the left
		Rectangle {
			anchors.fill: parent
			radius: parent.radius
			gradient: Gradient {
				orientation: Gradient.Horizontal

				GradientStop {
					position: 0
					color: Qt.alpha(root.accent, 0.10)
				}

				GradientStop {
					position: 0.55
					color: "transparent"
				}
			}
		}

		Column {
			id: body

			x: 14
			y: 14
			width: parent.width - 28
			spacing: 12

			Item {
				width: parent.width
				height: Math.max(tile.height, info.implicitHeight, side.height)

				// the word
				Rectangle {
					id: tile

					anchors.verticalCenter: parent.verticalCenter
					width: Math.max(132, wordColumn.implicitWidth + 64)
					height: 64
					radius: Theme.radius.medium
					color: Qt.alpha(root.accent, 0.16)
					border.width: 1
					border.color: Qt.alpha(root.accent, 0.45)

					Behavior on color {
						ColorAnim {}
					}

					Behavior on border.color {
						ColorAnim {}
					}

					Column {
						id: wordColumn

						x: 14
						anchors.verticalCenter: parent.verticalCenter
						spacing: 1

						StyledText {
							text: "Word"
							font.pixelSize: Theme.size.tiny
							font.weight: Font.DemiBold
							font.letterSpacing: 1.2
							font.capitalization: Font.AllUppercase
							tone: root.accent
						}

						StyledText {
							text: root.day?.word ?? ""
							font.pixelSize: Theme.size.heading + 2
							font.weight: Font.Bold
							tone: Theme.text
						}
					}

					Glyph {
						anchors.right: parent.right
						anchors.rightMargin: 12
						anchors.verticalCenter: parent.verticalCenter
						icon: Rhymes.wordUsed ? "check_circle" : "check_circle_outline"
						size: 20
						color: root.accent
						opacity: Rhymes.wordUsed ? 1 : 0.45
						scale: Rhymes.wordUsed ? 1 : 0.85

						Behavior on scale {
							SpatialAnim {}
						}
					}
				}

				// the beat
				Column {
					id: info

					anchors.left: tile.right
					anchors.leftMargin: 16
					anchors.right: side.left
					anchors.rightMargin: 12
					anchors.verticalCenter: parent.verticalCenter
					spacing: 3

					StyledText {
						width: parent.width
						text: root.day ? `${root.day.category} · ${Qt.formatDate(new Date(`${root.day.date}T12:00:00`), "ddd d MMM")}` : ""
						elide: Text.ElideRight
						font.pixelSize: Theme.size.tiny
						font.weight: Font.DemiBold
						font.letterSpacing: 1.2
						font.capitalization: Font.AllUppercase
						tone: Theme.textSubtle
					}

					Clickable {
						id: maker

						x: -6
						width: Math.min(parent.width + 6, makerRow.implicitWidth + 12)
						height: 26
						radius: Theme.radius.small
						color: "transparent"
						onClicked: if (root.day?.video?.url) Qt.openUrlExternally(root.day.video.url)

						Row {
							id: makerRow

							x: 6
							anchors.verticalCenter: parent.verticalCenter
							spacing: 6

							Glyph {
								anchors.verticalCenter: parent.verticalCenter
								icon: "youtube"
								size: 15
								color: Theme.textMuted
							}

							StyledText {
								anchors.verticalCenter: parent.verticalCenter
								width: Math.min(implicitWidth, info.width - 60)
								text: root.day?.credit || root.day?.video?.channel || ""
								elide: Text.ElideRight
								font.pixelSize: Theme.size.title
								font.weight: Font.DemiBold
							}

							Glyph {
								anchors.verticalCenter: parent.verticalCenter
								icon: "open_in_new"
								size: 12
								color: Theme.textSubtle
								opacity: maker.hovered ? 1 : 0

								Behavior on opacity {
									Anim {
										duration: Motion.short
									}
								}
							}

							Spinner {
								anchors.verticalCenter: parent.verticalCenter
								width: 12
								height: 12
								visible: root.busy
							}
						}
					}

					Row {
						spacing: 12

						StyledText {
							anchors.verticalCenter: parent.verticalCenter
							visible: root.day?.creditRequired ?? false
							text: "Credit required"
							font.pixelSize: Theme.size.small
							tone: Theme.textMuted
						}

						StyledText {
							anchors.verticalCenter: parent.verticalCenter
							visible: text !== ""
							text: root.day?.limit ?? ""
							font.pixelSize: Theme.size.small
							tone: Theme.textMuted
						}

						Clickable {
							anchors.verticalCenter: parent.verticalCenter
							visible: (root.day?.license ?? []).length > 0
							width: termsRow.implicitWidth + 8
							height: 20
							radius: Theme.radius.small
							color: "transparent"
							onClicked: root.terms = !root.terms

							Row {
								id: termsRow

								x: 4
								anchors.verticalCenter: parent.verticalCenter
								spacing: 2

								StyledText {
									anchors.verticalCenter: parent.verticalCenter
									text: "Terms"
									font.pixelSize: Theme.size.small
									font.weight: Font.Medium
									tone: Theme.primary
								}

								Glyph {
									anchors.verticalCenter: parent.verticalCenter
									icon: root.terms ? "chevron_up" : "chevron_down"
									size: 14
									color: Theme.primary
								}
							}
						}
					}
				}

				// how long the day stays, and what can be done with it
				Row {
					id: side

					anchors.right: parent.right
					anchors.verticalCenter: parent.verticalCenter
					spacing: 14

					Row {
						anchors.verticalCenter: parent.verticalCenter
						spacing: 6
						visible: root.empty

						IconButton {
							width: 32
							height: 32
							icon: "shuffle_variant"
							variant: "tonal"
							enabled: !(root.day?.redrawn?.beat ?? false) && !root.busy
							opacity: enabled ? 1 : 0.35
							onClicked: Rhymes.drawAgain("beat")
						}

						IconButton {
							width: 32
							height: 32
							icon: "dice_5"
							variant: "tonal"
							enabled: !(root.day?.redrawn?.word ?? false) && !root.busy
							opacity: enabled ? 1 : 0.35
							onClicked: Rhymes.drawAgain("word")
						}
					}

					TextButton {
						anchors.verticalCenter: parent.verticalCenter
						visible: !root.empty
						text: "Keep"
						icon: "content_save_outline"
						variant: "filled"
						busy: Rhymes.jobRunning("dailyKeep")
						onActivated: Rhymes.keepDay()
					}

					Item {
						anchors.verticalCenter: parent.verticalCenter
						width: 52
						height: 52

						Ring {
							anchors.fill: parent
							thickness: 4
							value: Rhymes.dayLeft / Math.max(1, Rhymes.daily.keepDays ?? 30)
							color: Rhymes.dayLeft <= 5 ? Theme.danger : Theme.primary
							trackColor: Theme.layer3
						}

						Column {
							anchors.centerIn: parent
							spacing: -2

							StyledText {
								anchors.horizontalCenter: parent.horizontalCenter
								text: Rhymes.dayLeft
								tabular: true
								font.pixelSize: Theme.size.title
								font.weight: Font.Bold
								tone: Rhymes.dayLeft <= 5 ? Theme.danger : Theme.text
							}

							StyledText {
								anchors.horizontalCenter: parent.horizontalCenter
								text: "days"
								font.pixelSize: Theme.size.tiny - 1
								tone: Theme.textSubtle
							}
						}
					}
				}
			}

			// the maker's terms, in their words
			Column {
				width: parent.width
				spacing: 6
				visible: root.terms

				Rectangle {
					width: parent.width
					height: 1
					color: Qt.alpha(Theme.outline, 0.35)
				}

				Repeater {
					model: root.day?.license ?? []

					Row {
						required property string modelData

						spacing: 10

						Rectangle {
							width: 2
							height: termText.implicitHeight
							radius: 1
							color: Qt.alpha(Theme.primary, 0.5)
						}

						StyledText {
							id: termText

							width: body.width - 12
							text: modelData
							wrapMode: Text.Wrap
							font.pixelSize: Theme.size.small
							tone: Theme.textMuted
						}
					}
				}
			}
		}
	}
}

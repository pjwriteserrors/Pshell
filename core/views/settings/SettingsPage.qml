import QtQuick
import QtQuick.Controls
import QtQuick.Layouts
import qs.style.theme
import qs.style.widgets

// A page of the settings window: its title, then cards in a column that
// scrolls. The cards rise in one after the other each time the page opens;
// reveal(anchor) scrolls to one and lets it glow.
Item {
	id: root

	property string title: ""
	property string description: ""
	property string icon: ""
	property bool active: false
	property bool recording: false
	property real maxWidth: 1100
	default property alias content: column.data
	property alias flickable: flick
	property alias headerTrailing: trailing.data
	// a column on the right that stays while the cards scroll (a preview)
	property alias aside: asideHolder.data
	property real asideWidth: 0
	readonly property bool hasAside: root.asideWidth > 0 && !root.unavailable
	// about 40 % of the page, never under 320
	readonly property real asideW: Math.min(520, Math.max(320, root.width * 0.34))
	// too narrow to keep the controls usable next to it: the aside stacks above the cards
	readonly property bool asideBeside: root.hasAside && root.width - root.asideW - 28 >= 620
	readonly property bool asideStacked: root.hasAside && !root.asideBeside
	readonly property real asideStackHeight: 220
	// opened from another page (a device from the hub): a way back in the header
	property bool backable: false
	signal back()
	// the device is away: one line instead of the cards
	property bool unavailable: false
	// several pages shown as one: [{ value, label }], `pageTab` the one this is
	property var pageTabs: []
	property string pageTab: ""
	signal tabPicked(string tab)

	function cards() {
		const out = [];
		const walk = item => {
			for (const child of item.children) {
				if (typeof child.playEnter === "function" && child.anchor !== undefined) out.push(child);
				else walk(child);
			}
		};
		walk(column);
		return out;
	}

	function reveal(anchor) {
		const card = root.cards().find(item => item.anchor === anchor);
		if (!card) return;
		const y = card.mapToItem(column, 0, 0).y + column.y - 18;
		scroll.to = Math.max(0, Math.min(flick.contentHeight - flick.height, y));
		scroll.restart();
		card.flash();
	}

	onActiveChanged: {
		if (!root.active) return;
		let i = 0;
		for (const card of root.cards()) {
			const top = card.mapToItem(flick, 0, 0).y;
			if (top < flick.height + 40) card.playEnter(Math.min(i, 8) * 45);
			i += 1;
		}
	}

	NumberAnimation {
		id: scroll

		target: flick
		property: "contentY"
		duration: Motion.long
		easing.type: Easing.BezierSpline
		easing.bezierCurve: Motion.emphasized
	}

	Flickable {
		id: flick

		anchors.left: parent.left
		anchors.top: root.asideStacked ? asideHolder.bottom : parent.top
		anchors.topMargin: root.asideStacked ? 8 : 0
		anchors.bottom: parent.bottom
		width: parent.width - (root.asideBeside ? root.asideW + 28 : 0)
		contentWidth: width
		contentHeight: body.implicitHeight + 64
		boundsBehavior: Flickable.StopAtBounds
		clip: true
		ScrollBar.vertical: ThinScrollBar {}

		ColumnLayout {
			id: body

			x: root.asideBeside ? 32 : Math.max(32, (flick.width - root.maxWidth) / 2)
			y: 30
			width: Math.min(root.maxWidth, flick.width - (root.asideBeside ? 36 : 64))
			spacing: 22

			RowLayout {
				Layout.fillWidth: true
				spacing: 16

				IconButton {
					Layout.alignment: Qt.AlignVCenter
					visible: root.backable
					icon: "chevron_left"
					tip: "Back"
					onClicked: root.back()
				}

				ColumnLayout {
					Layout.fillWidth: true
					spacing: 4

					StyledText {
						Layout.fillWidth: true
						text: root.title
						font.pixelSize: 26
						font.weight: Font.Bold
					}

					StyledText {
						Layout.fillWidth: true
						visible: root.description !== ""
						text: root.description
						tone: Theme.textMuted
						wrapMode: Text.WordWrap
					}
				}

				Row {
					id: trailing

					Layout.alignment: Qt.AlignBottom
					visible: !root.unavailable
					spacing: 8
				}
			}

			Segmented {
				Layout.preferredWidth: Math.min(body.width, 120 * root.pageTabs.length)
				visible: root.pageTabs.length > 1
				options: root.pageTabs
				current: root.pageTab
				onSelected: value => {
					if (value !== root.pageTab) root.tabPicked(value);
				}
			}

			ColumnLayout {
				id: column

				Layout.fillWidth: true
				visible: !root.unavailable
				spacing: 16
			}
		}
	}

	Item {
		id: asideHolder

		visible: root.hasAside
		anchors.right: parent.right
		anchors.rightMargin: 28
		anchors.top: parent.top
		anchors.topMargin: 30
		height: root.asideStacked ? root.asideStackHeight : parent.height - 58
		clip: root.asideStacked
		width: root.asideStacked ? parent.width - 60 : root.asideW
		opacity: root.active ? 1 : 0
		transform: Translate {
			x: root.active ? 0 : 30

			Behavior on x {
				SpatialAnim {
					duration: Motion.long
				}
			}
		}

		Behavior on opacity {
			Anim {
				duration: Motion.medium
			}
		}
	}

	EmptyState {
		anchors.centerIn: parent
		visible: root.unavailable
		icon: "power_plug_off"
		title: "Not connected"
	}
}

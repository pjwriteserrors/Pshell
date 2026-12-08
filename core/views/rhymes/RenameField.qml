import QtQuick
import qs.style.theme
import qs.style.widgets

// A title edited in place in a list: Enter keeps it, Escape or leaving it drops it.
Rectangle {
	id: root

	property string text: ""

	signal done(string text)
	signal cancelled

	function start() {
		input.text = root.text;
		input.forceActiveFocus();
		input.selectAll();
	}

	// a moment after it shows, so the closing menu does not take the keyboard back
	onVisibleChanged: if (root.visible) startTimer.restart()
	height: 26

	Timer {
		id: startTimer

		interval: 120
		onTriggered: root.start()
	}
	radius: Theme.radius.small
	color: Theme.layer2
	border.width: 1
	border.color: Theme.primary

	TextInput {
		id: input

		anchors.fill: parent
		anchors.leftMargin: 8
		anchors.rightMargin: 8
		verticalAlignment: TextInput.AlignVCenter
		color: Theme.text
		font.family: Theme.fontFamily
		font.pixelSize: Theme.size.body
		font.weight: Font.Medium
		selectByMouse: true
		selectionColor: Qt.alpha(Theme.primary, 0.35)
		clip: true
		onAccepted: {
			const value = input.text.trim();
			if (value !== "" && value !== root.text) root.done(value);
			else root.cancelled();
		}
		Keys.onEscapePressed: root.cancelled()
		onActiveFocusChanged: if (!activeFocus && root.visible) root.cancelled()
	}
}

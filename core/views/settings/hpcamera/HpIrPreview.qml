import QtQuick
import qs.style.theme
import qs.style.widgets
import qs.core.services

// The IR camera's picture, live: a lit frame, a dark one, or lit minus dark
// (only what the emitter lights); a found face outlined, the spot its
// exposure aims at (HP 5MP Camera) drawn – while `aiming`, a click puts it there.
Item {
	id: root

	property bool aiming: false
	readonly property var frame: HpCamera.irFrame
	readonly property bool live: !!root.frame && HpCamera.irState.streaming === true
	readonly property var irSize: HpCamera.device.irSize ?? [16, 9]

	implicitHeight: width * root.irSize[1] / root.irSize[0]

	Rectangle {
		anchors.fill: parent
		radius: 12
		color: Theme.layer2
	}

	Item {
		anchors.fill: parent
		visible: root.live
		clip: true

		Image {
			anchors.fill: parent
			source: root.frame ? `file://${root.frame.path}?${root.frame.n}` : ""
			cache: false
			asynchronous: false
			fillMode: Image.PreserveAspectFit
			retainWhileLoading: true
		}

		Rectangle {
			readonly property var f: root.frame?.face ?? null
			visible: !!f
			x: f ? f[0] * parent.width : 0
			y: f ? f[1] * parent.height : 0
			width: f ? f[2] * parent.width : 0
			height: f ? f[3] * parent.height : 0
			color: "transparent"
			border.width: 1.5
			border.color: Theme.warning
			radius: width / 3
		}

		// the IR exposure's spot
		Rectangle {
			readonly property var s: HpCamera.irSpot
			visible: !!s && (HpCamera.shown("irroi", "auto", 1) & 1) === 1
			x: s ? s[0] * parent.width : 0
			y: s ? s[1] * parent.height : 0
			width: s ? s[2] * parent.width : 0
			height: s ? s[3] * parent.height : 0
			color: "transparent"
			border.width: 1.5
			border.color: Theme.text
			radius: 6
			opacity: root.aiming ? 0.95 : 0.55

			Glyph {
				anchors.centerIn: parent
				icon: "camera_iris"
				size: 16
				color: Theme.text
			}
		}

		StyledText {
			anchors.right: parent.right
			anchors.bottom: parent.bottom
			anchors.margins: 10
			text: root.frame ? `${Math.round(root.frame.lit)} / ${Math.round(root.frame.dark)}` : ""
			tone: Theme.textMuted
			tabular: true
		}
	}

	Column {
		anchors.centerIn: parent
		spacing: 8
		visible: !root.live

		Glyph {
			anchors.horizontalCenter: parent.horizontalCenter
			icon: "video_off"
			size: 34
			color: Theme.textMuted
		}

		StyledText {
			anchors.horizontalCenter: parent.horizontalCenter
			text: !HpCamera.online ? "Not connected"
				: (HpCamera.irState.busyBy ?? []).length ? `In use by ${HpCamera.irState.busyBy.join(", ")}`
				: "Starting …"
			tone: Theme.textMuted
		}
	}

	MouseArea {
		anchors.fill: parent
		enabled: root.live && root.aiming
		cursorShape: Qt.CrossCursor
		// a quarter of the picture around the click; a double click: all of it
		onPressed: mouse => {
			const fx = mouse.x / width;
			const fy = mouse.y / height;
			HpCamera.setIrSpot(Math.max(0, Math.min(0.75, fx - 0.125)), Math.max(0, Math.min(0.75, fy - 0.125)), 0.25, 0.25);
		}
		onDoubleClicked: HpCamera.setIrSpot(null)
	}
}

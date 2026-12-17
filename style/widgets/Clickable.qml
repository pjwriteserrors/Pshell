import QtQuick
import QtQuick.Controls
import qs.style.theme
import qs.core.services

// Base for every pressable surface. Presses sink the surface slightly and it
// eases back when released.
//
// The content sits above the interaction layer: plain content lets clicks
// fall through to the surface, while nested controls (a chevron, a toggle,
// a delete button) receive their own clicks.
Rectangle {
	id: root

	signal clicked(var mouse)
	signal rightClicked(var mouse)
	signal middleClicked(var mouse)
	signal scrolled(var wheel)
	signal entered
	signal exited
	// the pointer came or moved here itself (Pointer): what hover selects on
	signal pointed

	// stays true over nested controls, unlike the layer's containsMouse
	readonly property bool hovered: hoverHandler.hovered && root.interactive
	property alias pressed: layer.pressed
	property alias stateLayer: layer
	property alias showHover: layer.showHover
	property alias bloom: layer.bloom
	property color tint: Theme.text
	property bool interactive: true
	property real pressedScale: 0.94
	property int acceptedButtons: Qt.LeftButton
	property bool wheelEnabled: false
	// what a click sounds like (a moment of Sounds); "" is silent
	property string sound: "click"
	default property alias content: holder.data
	// short name shown after a moment of hover; for controls without a label
	property string tip: ""
	// off for parts that draw their own tooltip
	property bool tipShown: true

	color: "transparent"
	scale: layer.pressed ? root.pressedScale : 1

	Behavior on scale {
		NumberAnimation {
			duration: layer.pressed ? Motion.micro : Motion.long
			easing.type: Easing.BezierSpline
			easing.bezierCurve: layer.pressed ? Motion.standard : Motion.spatialFast
		}
	}

	Behavior on color {
		ColorAnim {}
	}

	StateLayer {
		id: layer

		z: 10
		enabled: root.interactive
		tint: root.tint
		acceptedButtons: root.acceptedButtons
		onClicked: mouse => {
			if (mouse.button === Qt.RightButton)
				root.rightClicked(mouse);
			else if (mouse.button === Qt.MiddleButton)
				root.middleClicked(mouse);
			else {
				if (root.sound !== "") Sounds.play(root.sound);
				root.clicked(mouse);
			}
		}
		onWheel: wheel => {
			if (!root.wheelEnabled) {
				wheel.accepted = false;
				return;
			}
			root.scrolled(wheel);
		}
		onEntered: {
			root.entered();
			if (Pointer.moved(layer, layer.mouseX, layer.mouseY)) root.pointed();
		}
		onPositionChanged: if (Pointer.moved(layer, layer.mouseX, layer.mouseY)) root.pointed()
		onExited: root.exited()
	}

	HoverHandler {
		id: hoverHandler
	}

	Item {
		id: holder

		z: 11
		anchors.fill: parent
	}

	Loader {
		active: root.tipShown && root.tip !== "" && root.hovered
		sourceComponent: ToolTip {
			parent: root
			visible: true
			delay: 500
			text: root.tip
			y: root.height + 6
			x: Math.round((root.width - width) / 2)
			padding: 0
			leftPadding: 12
			rightPadding: 12
			topPadding: 6
			bottomPadding: 6
			background: Rectangle {
				radius: height / 2
				color: Theme.layer3
			}
			contentItem: StyledText {
				text: root.tip
				font.pixelSize: Theme.size.small
				font.weight: Font.Medium
			}
		}
	}
}

package dev.pshell.health.ui

// The figures of the form guide that are not built in FormGuide.kt: two poses each (start, far end),
// lines for what is around (bench, bar, box …) and whether the figure faces the viewer.
// Made with a pose tool that keeps the limb lengths; edit the numbers by hand from here on.

internal val FIGURES: Map<String, Fig> = mapOf(
	"Superman" to Fig(
		mapOf(J.Head to o(82.7, 85.9), J.Shoulder to o(71.6, 88.3), J.Elbow to o(84.8, 88.7), J.Hand to o(97, 88.9), J.Hip to o(45.3, 88.3), J.Knee to o(27.4, 88.3), J.Ankle to o(9.5, 88.3), J.Toe to o(3, 92)),
		mapOf(J.Head to o(81.2, 77.8), J.Shoulder to o(71, 82.8), J.Elbow to o(83.4, 78.3), J.Hand to o(94.9, 74.1), J.Hip to o(45.3, 88.3), J.Knee to o(27.9, 84.2), J.Ankle to o(10.4, 80.2), J.Toe to o(3.1, 81.8)),
	),
	"BackExtension" to Fig(
		mapOf(J.Head to o(56.6, 77.2), J.Shoulder to o(53.7, 65.5), J.Elbow to o(53.2, 79.5), J.Hand to o(52.7, 92.5), J.Hip to o(45, 38.9), J.Knee to o(28.9, 49), J.Ankle to o(12.8, 59), J.Toe to o(17, 65.8)),
		mapOf(J.Head to o(84.5, 32.5), J.Shoulder to o(72.7, 35), J.Elbow to o(72.7, 49), J.Hand to o(72.7, 62), J.Hip to o(45, 38.9), J.Knee to o(28.9, 49), J.Ankle to o(12.8, 59), J.Toe to o(17, 65.8)),
		lines = listOf(floatArrayOf(45f, 42.9f, 33.1f, 50.3f, 5f), floatArrayOf(39.1f, 46.6f, 39.1f, 92.5f, 2.6f), floatArrayOf(17f, 56.4f, 8.5f, 61.7f, 3f), floatArrayOf(12.8f, 59f, 12.8f, 92.5f, 2.6f)),
	),
	"GoodMorning" to Fig(
		mapOf(J.Head to o(31.4, 14.6), J.Shoulder to o(31.4, 26.6), J.Elbow to o(24.4, 38.7), J.Hand to o(35.6, 32.2), J.Hip to o(31.4, 54.6), J.Knee to o(32.4, 73.5), J.Ankle to o(31.4, 92.5), J.Toe to o(39.4, 92.5)),
		mapOf(J.Head to o(68.6, 42.7), J.Shoulder to o(57.8, 47.7), J.Elbow to o(44.2, 44.1), J.Hand to o(53.4, 53.3), J.Hip to o(30.7, 55), J.Knee to o(34, 73.7), J.Ankle to o(31.4, 92.5), J.Toe to o(39.4, 92.5)),
	),
	"FrontRaise" to Fig(
		mapOf(J.Head to o(40.1, 14.6), J.Shoulder to o(40.1, 26.6), J.Elbow to o(41.3, 40.5), J.Hand to o(43.1, 53.4), J.Hip to o(40.1, 54.6), J.Knee to o(41.1, 73.5), J.Ankle to o(40.1, 92.5), J.Toe to o(48.1, 92.5)),
		mapOf(J.Head to o(40.1, 14.6), J.Shoulder to o(40.1, 26.6), J.Elbow to o(54, 25.3), J.Hand to o(66.9, 23.5), J.Hip to o(40.1, 54.6), J.Knee to o(41.1, 73.5), J.Ankle to o(40.1, 92.5), J.Toe to o(48.1, 92.5)),
	),
	"Raise" to Fig(
		mapOf(J.Head to o(50, 11.8), J.Shoulder to o(50, 23.8), J.Elbow to o(58.2, 37.7), J.Hand to o(58.7, 50.7), J.Elbow2 to o(41.8, 37.7), J.Hand2 to o(41.3, 50.7), J.Hip to o(50, 51.8), J.Knee to o(55.7, 70.8), J.Ankle to o(55.7, 89.8), J.Toe to o(63.2, 92.5), J.Knee2 to o(44.3, 70.8), J.Ankle2 to o(44.3, 89.8), J.Toe2 to o(36.8, 92.5)),
		mapOf(J.Head to o(50, 11.8), J.Shoulder to o(50, 23.8), J.Elbow to o(70.9, 22.6), J.Hand to o(83.8, 20.7), J.Elbow2 to o(29.1, 22.6), J.Hand2 to o(16.2, 20.7), J.Hip to o(50, 51.8), J.Knee to o(55.7, 70.8), J.Ankle to o(55.7, 89.8), J.Toe to o(63.2, 92.5), J.Knee2 to o(44.3, 70.8), J.Ankle2 to o(44.3, 89.8), J.Toe2 to o(36.8, 92.5)),
		front = true,
	),
	"PullApart" to Fig(
		mapOf(J.Head to o(50, 11.8), J.Shoulder to o(50, 23.8), J.Elbow to o(43.8, 19), J.Hand to o(56.8, 17.9), J.Elbow2 to o(56.2, 19), J.Hand2 to o(43.2, 19), J.Hip to o(50, 51.8), J.Knee to o(55.7, 70.8), J.Ankle to o(55.7, 89.8), J.Toe to o(63.2, 92.5), J.Knee2 to o(44.3, 70.8), J.Ankle2 to o(44.3, 89.8), J.Toe2 to o(36.8, 92.5)),
		mapOf(J.Head to o(50, 11.8), J.Shoulder to o(50, 23.8), J.Elbow to o(71, 23.3), J.Hand to o(84, 23.3), J.Elbow2 to o(29, 23.3), J.Hand2 to o(16, 23.3), J.Hip to o(50, 51.8), J.Knee to o(55.7, 70.8), J.Ankle to o(55.7, 89.8), J.Toe to o(63.2, 92.5), J.Knee2 to o(44.3, 70.8), J.Ankle2 to o(44.3, 89.8), J.Toe2 to o(36.8, 92.5)),
		front = true,
	),
	"Shrug" to Fig(
		mapOf(J.Head to o(49.5, 14.6), J.Shoulder to o(49.5, 26.6), J.Elbow to o(50, 40.5), J.Hand to o(50.4, 53.5), J.Hip to o(49.5, 54.6), J.Knee to o(50.5, 73.5), J.Ankle to o(49.5, 92.5), J.Toe to o(57.5, 92.5)),
		mapOf(J.Head to o(49.5, 10.6), J.Shoulder to o(49.5, 22.6), J.Elbow to o(50, 36.5), J.Hand to o(50.4, 49.5), J.Hip to o(49.5, 54.6), J.Knee to o(50.5, 73.5), J.Ankle to o(49.5, 92.5), J.Toe to o(57.5, 92.5)),
	),
	"UprightRow" to Fig(
		mapOf(J.Head to o(48.1, 14.6), J.Shoulder to o(48.1, 26.6), J.Elbow to o(48.6, 40.5), J.Hand to o(49.1, 53.5), J.Hip to o(48.1, 54.6), J.Knee to o(49.1, 73.5), J.Ankle to o(48.1, 92.5), J.Toe to o(56.1, 92.5)),
		mapOf(J.Head to o(48.1, 14.6), J.Shoulder to o(48.1, 26.6), J.Elbow to o(58.9, 17.6), J.Hand to o(47.1, 23), J.Hip to o(48.1, 54.6), J.Knee to o(49.1, 73.5), J.Ankle to o(48.1, 92.5), J.Toe to o(56.1, 92.5)),
	),
	"FacePull" to Fig(
		mapOf(J.Head to o(43.1, 14.6), J.Shoulder to o(43.1, 26.6), J.Elbow to o(57.1, 26.6), J.Hand to o(70.1, 26.6), J.Hip to o(43.1, 54.6), J.Knee to o(44.1, 73.5), J.Ankle to o(43.1, 92.5), J.Toe to o(51.1, 92.5)),
		mapOf(J.Head to o(43.1, 14.6), J.Shoulder to o(43.1, 26.6), J.Elbow to o(29.9, 21.8), J.Hand to o(39.9, 13.4), J.Hip to o(43.1, 54.6), J.Knee to o(44.1, 73.5), J.Ankle to o(43.1, 92.5), J.Toe to o(51.1, 92.5)),
	),
	"Rotation" to Fig(
		mapOf(J.Head to o(46.4, 11.8), J.Shoulder to o(46.4, 23.8), J.Elbow to o(53.9, 37.8), J.Hand to o(56.2, 50.6), J.Elbow2 to o(39, 37.8), J.Hand2 to o(36.7, 50.6), J.Hip to o(46.4, 51.8), J.Knee to o(52.1, 70.8), J.Ankle to o(52.1, 89.8), J.Toe to o(59.6, 92.5), J.Knee2 to o(40.8, 70.8), J.Ankle2 to o(40.8, 89.8), J.Toe2 to o(33.3, 92.5)),
		mapOf(J.Head to o(46.4, 11.8), J.Shoulder to o(46.4, 23.8), J.Elbow to o(53.9, 37.8), J.Hand to o(66.7, 40), J.Elbow2 to o(39, 37.8), J.Hand2 to o(36.7, 50.6), J.Hip to o(46.4, 51.8), J.Knee to o(52.1, 70.8), J.Ankle to o(52.1, 89.8), J.Toe to o(59.6, 92.5), J.Knee2 to o(40.8, 70.8), J.Ankle2 to o(40.8, 89.8), J.Toe2 to o(33.3, 92.5)),
		front = true,
	),
	"Crossover" to Fig(
		mapOf(J.Head to o(50, 11.8), J.Shoulder to o(50, 23.8), J.Elbow to o(70.2, 19), J.Hand to o(83, 16.7), J.Elbow2 to o(29.8, 19), J.Hand2 to o(17, 16.7), J.Hip to o(50, 51.8), J.Knee to o(55.7, 70.8), J.Ankle to o(55.7, 89.8), J.Toe to o(63.2, 92.5), J.Knee2 to o(44.3, 70.8), J.Ankle2 to o(44.3, 89.8), J.Toe2 to o(36.8, 92.5)),
		mapOf(J.Head to o(50, 11.8), J.Shoulder to o(50, 23.8), J.Elbow to o(49, 35.2), J.Hand to o(39, 43.6), J.Elbow2 to o(51, 35.2), J.Hand2 to o(61, 43.6), J.Hip to o(50, 51.8), J.Knee to o(55.7, 70.8), J.Ankle to o(55.7, 89.8), J.Toe to o(63.2, 92.5), J.Knee2 to o(44.3, 70.8), J.Ankle2 to o(44.3, 89.8), J.Toe2 to o(36.8, 92.5)),
		front = true,
	),
	"ArmsBack" to Fig(
		mapOf(J.Head to o(55.5, 14.6), J.Shoulder to o(55.5, 26.6), J.Elbow to o(50.8, 39.7), J.Hand to o(48.5, 52.5), J.Hip to o(55.5, 54.6), J.Knee to o(56.5, 73.5), J.Ankle to o(55.5, 92.5), J.Toe to o(63.5, 92.5)),
		mapOf(J.Head to o(54.5, 14.6), J.Shoulder to o(55.5, 26.6), J.Elbow to o(44.8, 35.6), J.Hand to o(36.5, 45.5), J.Hip to o(55.5, 54.6), J.Knee to o(56.5, 73.5), J.Ankle to o(55.5, 92.5), J.Toe to o(63.5, 92.5)),
	),
	"Pushdown" to Fig(
		mapOf(J.Head to o(47.5, 14.6), J.Shoulder to o(47.5, 26.6), J.Elbow to o(47, 40.5), J.Hand to o(59.5, 37.2), J.Hip to o(47.5, 54.6), J.Knee to o(48.5, 73.5), J.Ankle to o(47.5, 92.5), J.Toe to o(55.5, 92.5)),
		mapOf(J.Head to o(47.5, 14.6), J.Shoulder to o(47.5, 26.6), J.Elbow to o(47, 40.5), J.Hand to o(46.5, 53.5), J.Hip to o(47.5, 54.6), J.Knee to o(48.5, 73.5), J.Ankle to o(47.5, 92.5), J.Toe to o(55.5, 92.5)),
	),
	"Kickback" to Fig(
		mapOf(J.Head to o(64.8, 38.9), J.Shoulder to o(54.2, 44.5), J.Elbow to o(41.2, 49.7), J.Hand to o(40.1, 62.7), J.Hip to o(28.2, 55), J.Knee to o(31.5, 73.7), J.Ankle to o(28.9, 92.5), J.Toe to o(36.9, 92.5)),
		mapOf(J.Head to o(64.8, 38.9), J.Shoulder to o(54.2, 44.5), J.Elbow to o(40.9, 48.8), J.Hand to o(28.3, 52.2), J.Hip to o(28.2, 55), J.Knee to o(31.5, 73.7), J.Ankle to o(28.9, 92.5), J.Toe to o(36.9, 92.5)),
	),
	"RearDelt" to Fig(
		mapOf(J.Head to o(60.2, 38.9), J.Shoulder to o(49.6, 44.5), J.Elbow to o(48.4, 58.4), J.Hand to o(47.9, 71.4), J.Hip to o(23.6, 55), J.Knee to o(26.9, 73.7), J.Ankle to o(24.3, 92.5), J.Toe to o(32.3, 92.5)),
		mapOf(J.Head to o(60.2, 38.9), J.Shoulder to o(49.6, 44.5), J.Elbow to o(63.5, 43.3), J.Hand to o(76.4, 41.5), J.Hip to o(23.6, 55), J.Knee to o(26.9, 73.7), J.Ankle to o(24.3, 92.5), J.Toe to o(32.3, 92.5)),
	),
	"Skull" to Fig(
		mapOf(J.Head to o(14.1, 65.7), J.Shoulder to o(26, 67), J.Elbow to o(26, 53), J.Hand to o(26, 40), J.Hip to o(54, 67), J.Knee to o(72.9, 68.7), J.Ankle to o(72.9, 87.7), J.Toe to o(80.9, 87.7)),
		mapOf(J.Head to o(14.1, 65.7), J.Shoulder to o(26, 67), J.Elbow to o(24.5, 53.1), J.Hand to o(12.8, 47.6), J.Hip to o(54, 67), J.Knee to o(72.9, 68.7), J.Ankle to o(72.9, 87.7), J.Toe to o(80.9, 87.7)),
		lines = listOf(floatArrayOf(10f, 71f, 60f, 71f, 4f), floatArrayOf(20f, 71f, 20f, 92f, 2f), floatArrayOf(52f, 71f, 52f, 92f, 2f)),
	),
	"Pullover" to Fig(
		mapOf(J.Head to o(14.1, 65.7), J.Shoulder to o(26, 67), J.Elbow to o(13.9, 60), J.Hand to o(1.7, 55.6), J.Hip to o(54, 67), J.Knee to o(72.9, 68.7), J.Ankle to o(72.9, 87.7), J.Toe to o(80.9, 87.7)),
		mapOf(J.Head to o(14.1, 65.7), J.Shoulder to o(26, 67), J.Elbow to o(26.5, 53), J.Hand to o(26.9, 40), J.Hip to o(54, 67), J.Knee to o(72.9, 68.7), J.Ankle to o(72.9, 87.7), J.Toe to o(80.9, 87.7)),
		lines = listOf(floatArrayOf(10f, 71f, 60f, 71f, 4f), floatArrayOf(20f, 71f, 20f, 92f, 2f), floatArrayOf(52f, 71f, 52f, 92f, 2f)),
	),
	"WristCurl" to Fig(
		mapOf(J.Head to o(46.4, 31.4), J.Shoulder to o(46, 43.4), J.Elbow to o(50.8, 56.5), J.Hand to o(63.8, 56.5), J.Hip to o(45, 71.3), J.Knee to o(64, 72), J.Ankle to o(64, 91), J.Toe to o(72, 91)),
		mapOf(J.Head to o(46.4, 31.4), J.Shoulder to o(46, 43.4), J.Elbow to o(50.8, 56.5), J.Hand to o(62.6, 51), J.Hip to o(45, 71.3), J.Knee to o(64, 72), J.Ankle to o(64, 91), J.Toe to o(72, 91)),
		lines = listOf(floatArrayOf(32f, 69f, 52f, 69f, 4f), floatArrayOf(42f, 69f, 42f, 92f, 2f)),
	),
	"Pulldown" to Fig(
		mapOf(J.Head to o(46.4, 31.4), J.Shoulder to o(46, 43.4), J.Elbow to o(47.5, 29.4), J.Hand to o(47.9, 16.4), J.Hip to o(45, 71.3), J.Knee to o(64, 72), J.Ankle to o(64, 91), J.Toe to o(72, 91)),
		mapOf(J.Head to o(44.9, 31.4), J.Shoulder to o(46, 43.4), J.Elbow to o(40.1, 56), J.Hand to o(46.6, 44.8), J.Hip to o(45, 71.3), J.Knee to o(64, 72), J.Ankle to o(64, 91), J.Toe to o(72, 91)),
		lines = listOf(floatArrayOf(32f, 69f, 52f, 69f, 4f), floatArrayOf(42f, 69f, 42f, 92f, 2f), floatArrayOf(30f, 2f, 70f, 2f, 2.6f)),
	),
	"SeatedRow" to Fig(
		mapOf(J.Head to o(50.6, 54.2), J.Shoulder to o(46.5, 65.5), J.Elbow to o(60.4, 66.7), J.Hand to o(73.4, 67.9), J.Hip to o(36.9, 91.8), J.Knee to o(55.9, 92.5), J.Ankle to o(74.9, 92.5), J.Toe to o(76.3, 84.6)),
		mapOf(J.Head to o(33.4, 52), J.Shoulder to o(34.5, 63.9), J.Elbow to o(23.7, 72.9), J.Hand to o(36.5, 70.7), J.Hip to o(36.9, 91.8), J.Knee to o(55.9, 92.5), J.Ankle to o(74.9, 92.5), J.Toe to o(76.3, 84.6)),
	),
	"Rower" to Fig(
		mapOf(J.Head to o(64.7, 53.4), J.Shoulder to o(58.7, 63.8), J.Elbow to o(72.5, 66.3), J.Hand to o(85.3, 68.1), J.Hip to o(44.7, 88.1), J.Knee to o(58.1, 74.6), J.Ankle to o(64.6, 92.5), J.Toe to o(68.6, 85.6)),
		mapOf(J.Head to o(16.3, 49.4), J.Shoulder to o(19.4, 61), J.Elbow to o(10.4, 71.8), J.Hand to o(23, 68.4), J.Hip to o(26.7, 88.1), J.Knee to o(45.7, 87.4), J.Ankle to o(64.7, 88.1), J.Toe to o(67.4, 80.6)),
		lines = listOf(floatArrayOf(14.7f, 92.1f, 90.7f, 92.1f, 2f)),
	),
	"InvertedRow" to Fig(
		mapOf(J.Head to o(17.8, 52.9), J.Shoulder to o(29.1, 57), J.Elbow to o(29.5, 43), J.Hand to o(30, 30), J.Hip to o(55.4, 66.6), J.Knee to o(71.4, 76.8), J.Ankle to o(84, 91), J.Toe to o(86.7, 83.5)),
		mapOf(J.Head to o(21.4, 28.9), J.Shoulder to o(32.9, 32.2), J.Elbow to o(20.8, 39.2), J.Hand to o(30, 30), J.Hip to o(59.2, 41.8), J.Knee to o(67.9, 58.7), J.Ankle to o(84, 91), J.Toe to o(86.7, 83.5)),
		lines = listOf(floatArrayOf(14f, 30f, 50f, 30f, 2.6f), floatArrayOf(14f, 30f, 14f, 92f, 2f)),
	),
	"Hang" to Fig(
		mapOf(J.Head to o(51.5, 21.7), J.Shoulder to o(51.5, 32.3), J.Elbow to o(50.4, 20), J.Hand to o(50, 8.6), J.Hip to o(51.5, 56.8), J.Knee to o(48.6, 73.2), J.Ankle to o(35.8, 83.9), J.Toe to o(39.3, 90)),
		mapOf(J.Head to o(51.5, 19.1), J.Shoulder to o(51.5, 29.6), J.Elbow to o(50.4, 17.4), J.Hand to o(50, 6), J.Hip to o(51.5, 54.2), J.Knee to o(48.6, 70.6), J.Ankle to o(35.8, 81.3), J.Toe to o(39.3, 87.4)),
		lines = listOf(floatArrayOf(25.4f, 8.6f, 74.6f, 8.6f, 2.6f)),
	),
	"HangingRaise" to Fig(
		mapOf(J.Head to o(43.7, 19.5), J.Shoulder to o(43.7, 30.4), J.Elbow to o(42.6, 17.8), J.Hand to o(42.2, 6), J.Hip to o(43.7, 55.7), J.Knee to o(40.7, 72.7), J.Ankle to o(27.5, 83.7), J.Toe to o(31.1, 90)),
		mapOf(J.Head to o(42.1, 19.6), J.Shoulder to o(43, 30.4), J.Elbow to o(42.6, 17.8), J.Hand to o(42.2, 6), J.Hip to o(45.2, 55.7), J.Knee to o(62.4, 54.2), J.Ankle to o(79.6, 54.2), J.Toe to o(83.2, 47.9)),
		lines = listOf(floatArrayOf(16.8f, 6f, 67.5f, 6f, 2.6f)),
	),
	"LegExtension" to Fig(
		mapOf(J.Head to o(42.5, 26.2), J.Shoulder to o(43.6, 38.1), J.Elbow to o(46, 51.9), J.Hand to o(55.9, 60.3), J.Hip to o(46, 66), J.Knee to o(65, 66.7), J.Ankle to o(65.7, 85.7), J.Toe to o(73.7, 85.7)),
		mapOf(J.Head to o(42.5, 26.2), J.Shoulder to o(43.6, 38.1), J.Elbow to o(46, 51.9), J.Hand to o(55.9, 60.3), J.Hip to o(46, 66), J.Knee to o(65, 64.7), J.Ankle to o(83.8, 62.7), J.Toe to o(85.2, 54.8)),
		lines = listOf(floatArrayOf(32f, 69f, 52f, 69f, 4f), floatArrayOf(42f, 69f, 42f, 92f, 2f), floatArrayOf(40f, 66f, 34f, 38f, 4f)),
	),
	"LegCurl" to Fig(
		mapOf(J.Head to o(84.3, 84.2), J.Shoulder to o(72.9, 85.8), J.Elbow to o(84.5, 92.5), J.Hand to o(97, 92.5), J.Hip to o(46.1, 85.8), J.Knee to o(27.9, 85.8), J.Ankle to o(9.6, 85.8), J.Toe to o(3, 89.6)),
		mapOf(J.Head to o(84.3, 84.2), J.Shoulder to o(72.9, 85.8), J.Elbow to o(84.5, 92.5), J.Hand to o(97, 92.5), J.Hip to o(46.1, 85.8), J.Knee to o(27.9, 85.8), J.Ankle to o(37, 70), J.Toe to o(33.1, 63.4)),
	),
	"LegPress" to Fig(
		mapOf(J.Head to o(19.8, 75), J.Shoulder to o(31.3, 78.1), J.Elbow to o(38.3, 90.2), J.Hand to o(51.1, 92.5), J.Hip to o(57.3, 88.6), J.Knee to o(63.8, 70.8), J.Ankle to o(81.9, 76.6), J.Toe to o(85.9, 69.7)),
		mapOf(J.Head to o(19.8, 75), J.Shoulder to o(31.3, 78.1), J.Elbow to o(38.3, 90.2), J.Hand to o(51.1, 92.5), J.Hip to o(57.3, 88.6), J.Knee to o(72.3, 76.9), J.Ankle to o(87.2, 65.2), J.Toe to o(86.6, 57.2)),
		lines = listOf(floatArrayOf(31.3f, 96.6f, 63.3f, 96.6f, 4f), floatArrayOf(47.3f, 96.6f, 47.3f, 92.5f, 2f)),
	),
	"StepUp" to Fig(
		mapOf(J.Head to o(48.3, 13.1), J.Shoulder to o(48.3, 25.1), J.Elbow to o(49.5, 39), J.Hand to o(50.7, 52), J.Hip to o(48.3, 53.1), J.Knee to o(66.7, 58), J.Ankle to o(57.2, 74.5), J.Toe to o(65.2, 74.5), J.Knee2 to o(46.7, 72), J.Ankle2 to o(46, 91), J.Toe2 to o(54, 91)),
		mapOf(J.Head to o(68, -1), J.Shoulder to o(68, 11), J.Elbow to o(69.2, 25), J.Hand to o(70.4, 37.9), J.Hip to o(68, 39), J.Knee to o(67.3, 58), J.Ankle to o(68, 77), J.Toe to o(76, 77), J.Knee2 to o(61.5, 56.9), J.Ankle2 to o(43.6, 63.4), J.Toe2 to o(47.6, 70.3)),
		lines = listOf(floatArrayOf(60f, 78f, 86f, 78f, 2f), floatArrayOf(60f, 78f, 60f, 92f, 2f), floatArrayOf(86f, 78f, 86f, 92f, 2f)),
	),
	"Abduction" to Fig(
		mapOf(J.Head to o(13.9, 83.4), J.Shoulder to o(25.7, 85.5), J.Elbow to o(13.6, 92.5), J.Hand to o(12.5, 79.5), J.Hip to o(53.7, 85.5), J.Knee to o(72.7, 86.2), J.Ankle to o(91.7, 86.2), J.Toe to o(93.1, 78.3), J.Knee2 to o(72.7, 85.5), J.Ankle2 to o(91.7, 85.5), J.Toe2 to o(93.1, 77.6)),
		mapOf(J.Head to o(13.9, 83.4), J.Shoulder to o(25.7, 85.5), J.Elbow to o(13.6, 92.5), J.Hand to o(12.5, 79.5), J.Hip to o(53.7, 85.5), J.Knee to o(69.8, 75.4), J.Ankle to o(85.9, 65.4), J.Toe to o(83.2, 57.8), J.Knee2 to o(72.7, 85.5), J.Ankle2 to o(91.7, 85.5), J.Toe2 to o(93.1, 77.6)),
	),
	"HipMachine" to Fig(
		mapOf(J.Head to o(50, 13), J.Shoulder to o(50, 25), J.Elbow to o(55.8, 38.9), J.Hand to o(58, 51.7), J.Elbow2 to o(44.2, 38.9), J.Hand2 to o(42, 51.7), J.Hip to o(50, 53), J.Knee to o(73.9, 51.3), J.Ankle to o(73.3, 70.3), J.Toe to o(80.8, 73.1), J.Knee2 to o(26.1, 51.3), J.Ankle2 to o(26.7, 70.3), J.Toe2 to o(19.2, 73.1)),
		mapOf(J.Head to o(50, 13), J.Shoulder to o(50, 25), J.Elbow to o(55.8, 38.9), J.Hand to o(58, 51.7), J.Elbow2 to o(44.2, 38.9), J.Hand2 to o(42, 51.7), J.Hip to o(50, 53), J.Knee to o(70.6, 42.1), J.Ankle to o(69.9, 61.1), J.Toe to o(77.4, 63.8), J.Knee2 to o(29.4, 42.1), J.Ankle2 to o(30.1, 61.1), J.Toe2 to o(22.6, 63.8)),
		lines = listOf(floatArrayOf(34f, 70f, 66f, 70f, 4f)), front = true,
	),
	"DonkeyKick" to Fig(
		mapOf(J.Head to o(79.1, 54.8), J.Shoulder to o(67.3, 56.9), J.Elbow to o(67.3, 70.9), J.Hand to o(67.3, 83.9), J.Hip to o(40.7, 65.5), J.Knee to o(40, 84.5), J.Ankle to o(21, 84.5), J.Toe to o(21, 92.5)),
		mapOf(J.Head to o(79.1, 54.8), J.Shoulder to o(67.3, 56.9), J.Elbow to o(67.3, 70.9), J.Hand to o(67.3, 83.9), J.Hip to o(40.7, 65.5), J.Knee to o(21.9, 62.9), J.Ankle to o(21.9, 43.9), J.Toe to o(13.9, 43.9), J.Knee2 to o(40, 84.5), J.Ankle2 to o(21, 84.5), J.Toe2 to o(21, 92.5)),
	),
	"StandingKickback" to Fig(
		mapOf(J.Head to o(47.4, 9.4), J.Shoulder to o(47.4, 21.4), J.Elbow to o(61.4, 22.6), J.Hand to o(74.4, 22.6), J.Hip to o(47.4, 49.4), J.Knee to o(48.4, 68.4), J.Ankle to o(47.4, 87.4), J.Toe to o(55.4, 87.4), J.Knee2 to o(47.4, 68.4), J.Ankle2 to o(47.4, 87.4), J.Toe2 to o(55.4, 87.4)),
		mapOf(J.Head to o(47.4, 9.4), J.Shoulder to o(47.4, 21.4), J.Elbow to o(61.4, 22.6), J.Hand to o(74.4, 22.6), J.Hip to o(47.4, 49.4), J.Knee to o(36.5, 64.9), J.Ankle to o(25.6, 80.5), J.Toe to o(31.8, 85.6), J.Knee2 to o(47.4, 68.4), J.Ankle2 to o(47.4, 87.4), J.Toe2 to o(53.6, 92.5)),
	),
	"Run" to Fig(
		mapOf(J.Head to o(54.2, 10.2), J.Shoulder to o(52.9, 22.2), J.Elbow to o(47, 34.8), J.Hand to o(57, 43.2), J.Elbow2 to o(59.9, 34.3), J.Hand2 to o(69.9, 25.9), J.Hip to o(50, 50), J.Knee to o(66.5, 59.5), J.Ankle to o(60, 77.4), J.Toe to o(67.8, 78.7), J.Knee2 to o(42, 67.2), J.Ankle2 to o(27.4, 79.4), J.Toe2 to o(28.8, 87.3)),
		mapOf(J.Head to o(54.2, 10.2), J.Shoulder to o(52.9, 22.2), J.Elbow to o(59.9, 34.3), J.Hand to o(69.9, 25.9), J.Elbow2 to o(47, 34.8), J.Hand2 to o(57, 43.2), J.Hip to o(50, 50), J.Knee to o(42, 67.2), J.Ankle to o(27.4, 79.4), J.Toe to o(28.8, 87.3), J.Knee2 to o(66.5, 59.5), J.Ankle2 to o(60, 77.4), J.Toe2 to o(67.8, 78.7)),
	),
	"Walk" to Fig(
		mapOf(J.Head to o(50.9, 15.2), J.Shoulder to o(50.9, 27.2), J.Elbow to o(47.2, 40.7), J.Hand to o(47.2, 53.7), J.Elbow2 to o(55.6, 40.4), J.Hand2 to o(60.1, 52.6), J.Hip to o(50.9, 55.2), J.Knee to o(55.8, 73.6), J.Ankle to o(54.1, 92.5), J.Toe to o(62.1, 91.8), J.Knee2 to o(45.9, 73.6), J.Ankle2 to o(37.9, 90.8), J.Toe2 to o(45.9, 90.1)),
		mapOf(J.Head to o(50.9, 15.2), J.Shoulder to o(50.9, 27.2), J.Elbow to o(55.6, 40.4), J.Hand to o(60.1, 52.6), J.Elbow2 to o(47.2, 40.7), J.Hand2 to o(47.2, 53.7), J.Hip to o(50.9, 55.2), J.Knee to o(45.9, 73.6), J.Ankle to o(37.9, 90.8), J.Toe to o(45.9, 90.1), J.Knee2 to o(55.8, 73.6), J.Ankle2 to o(54.1, 92.5), J.Toe2 to o(62.1, 91.8)),
	),
	"Cycle" to Fig(
		mapOf(J.Head to o(71.1, 29.2), J.Shoulder to o(60.7, 35.2), J.Elbow to o(65.5, 48.3), J.Hand to o(78.5, 48.3), J.Hip to o(42, 56), J.Knee to o(59.9, 62.5), J.Ankle to o(53.4, 80.4), J.Toe to o(61.4, 80.4), J.Knee2 to o(50, 73.2), J.Ankle2 to o(46.7, 91.9), J.Toe2 to o(54.6, 93.3)),
		mapOf(J.Head to o(71.1, 29.2), J.Shoulder to o(60.7, 35.2), J.Elbow to o(65.5, 48.3), J.Hand to o(78.5, 48.3), J.Hip to o(42, 56), J.Knee to o(50, 73.2), J.Ankle to o(46.7, 91.9), J.Toe to o(54.6, 93.3), J.Knee2 to o(59.9, 62.5), J.Ankle2 to o(53.4, 80.4), J.Toe2 to o(61.4, 80.4)),
		lines = listOf(floatArrayOf(36f, 59f, 48f, 59f, 3f), floatArrayOf(42f, 59f, 56f, 80f, 2f), floatArrayOf(56f, 80f, 72f, 42f, 2f), floatArrayOf(68f, 42f, 76f, 42f, 3f)),
	),
	"JumpingJack" to Fig(
		mapOf(J.Head to o(50, 13.2), J.Shoulder to o(50, 25), J.Elbow to o(58.1, 38.7), J.Hand to o(58.5, 51.5), J.Elbow2 to o(41.9, 38.7), J.Hand2 to o(41.5, 51.5), J.Hip to o(50, 52.5), J.Knee to o(55.6, 71.1), J.Ankle to o(55.6, 89.8), J.Toe to o(62.9, 92.5), J.Knee2 to o(44.4, 71.1), J.Ankle2 to o(44.4, 89.8), J.Toe2 to o(37.1, 92.5)),
		mapOf(J.Head to o(50, 13.2), J.Shoulder to o(50, 25), J.Elbow to o(63.8, 13.1), J.Hand to o(66, 0.5), J.Elbow2 to o(36.2, 13.1), J.Hand2 to o(34, 0.5), J.Hip to o(50, 52.5), J.Knee to o(61.3, 70), J.Ankle to o(67.1, 87.8), J.Toe to o(74.4, 90.5), J.Knee2 to o(38.7, 70), J.Ankle2 to o(32.9, 87.8), J.Toe2 to o(25.6, 90.5)),
		front = true,
	),
	"Ropes" to Fig(
		mapOf(J.Head to o(45.7, 26.5), J.Shoulder to o(42.6, 38.1), J.Elbow to o(54.7, 45.1), J.Hand to o(64.7, 36.7), J.Hip to o(35.3, 65.1), J.Knee to o(51.8, 74.6), J.Ankle to o(45.3, 92.5), J.Toe to o(53.3, 92.5)),
		mapOf(J.Head to o(45.7, 26.5), J.Shoulder to o(42.6, 38.1), J.Elbow to o(51.6, 48.8), J.Hand to o(60.8, 58), J.Hip to o(35.3, 65.1), J.Knee to o(51.8, 74.6), J.Ankle to o(45.3, 92.5), J.Toe to o(53.3, 92.5)),
	),
	"SledPush" to Fig(
		mapOf(J.Head to o(71.9, 38.7), J.Shoulder to o(60.7, 42.8), J.Elbow to o(73.8, 38), J.Hand to o(86.4, 34.6), J.Hip to o(36.4, 56.8), J.Knee to o(42.9, 74.7), J.Ankle to o(33.4, 91.1), J.Toe to o(41.3, 92.5), J.Knee2 to o(24.2, 71.4), J.Ankle2 to o(9.6, 83.6), J.Toe2 to o(13.6, 90.5)),
		mapOf(J.Head to o(75.9, 38.7), J.Shoulder to o(64.7, 42.8), J.Elbow to o(77.8, 38), J.Hand to o(90.4, 34.6), J.Hip to o(40.4, 56.8), J.Knee to o(28.2, 71.4), J.Ankle to o(13.6, 83.6), J.Toe to o(17.6, 90.5), J.Knee2 to o(46.9, 74.7), J.Ankle2 to o(37.4, 91.1), J.Toe2 to o(45.3, 92.5)),
	),
	"MountainClimber" to Fig(
		mapOf(J.Head to o(86.1, 50.3), J.Shoulder to o(74.3, 52.4), J.Elbow to o(74.3, 66.4), J.Hand to o(74.3, 79.4), J.Hip to o(47.1, 59.1), J.Knee to o(28.4, 62.4), J.Ankle to o(9.7, 65.7), J.Toe to o(6.9, 73.3), J.Knee2 to o(28.4, 62.4), J.Ankle2 to o(9.7, 65.7), J.Toe2 to o(6.9, 73.3)),
		mapOf(J.Head to o(86.1, 50.3), J.Shoulder to o(74.3, 52.4), J.Elbow to o(74.3, 66.4), J.Hand to o(74.3, 79.4), J.Hip to o(47.1, 59.1), J.Knee to o(63.5, 68.6), J.Ankle to o(60.2, 87.4), J.Toe to o(66.4, 92.5), J.Knee2 to o(28.4, 62.4), J.Ankle2 to o(9.7, 65.7), J.Toe2 to o(6.9, 73.3)),
	),
	"SitUp" to Fig(
		mapOf(J.Head to o(18, 85.5), J.Shoulder to o(30, 86.3), J.Elbow to o(43.2, 81.5), J.Hand to o(55.4, 77.1), J.Hip to o(58, 86.3), J.Knee to o(71.5, 72.9), J.Ankle to o(81, 89.4), J.Toe to o(89, 89.4)),
		mapOf(J.Head to o(52.1, 46.8), J.Shoulder to o(53.2, 58.8), J.Elbow to o(67.2, 58.8), J.Hand to o(80.2, 58.8), J.Hip to o(58, 86.3), J.Knee to o(71.5, 72.9), J.Ankle to o(81, 89.4), J.Toe to o(89, 89.4)),
	),
	"ReverseCrunch" to Fig(
		mapOf(J.Head to o(20.4, 85.5), J.Shoulder to o(32.3, 86.3), J.Elbow to o(46.3, 86.3), J.Hand to o(59.3, 86.3), J.Hip to o(60.3, 86.3), J.Knee to o(63.6, 67.6), J.Ankle to o(82.6, 67.6), J.Toe to o(86.6, 60.7)),
		mapOf(J.Head to o(20.4, 84.5), J.Shoulder to o(32.3, 85.3), J.Elbow to o(46.3, 85.3), J.Hand to o(59.3, 85.3), J.Hip to o(60.2, 82.9), J.Knee to o(50.7, 66.4), J.Ankle to o(68.6, 59.9), J.Toe to o(70, 52.1)),
	),
	"RussianTwist" to Fig(
		mapOf(J.Head to o(25.5, 52.6), J.Shoulder to o(28.6, 64.1), J.Elbow to o(39.3, 73.1), J.Hand to o(51.5, 68.7), J.Hip to o(42.6, 88.4), J.Knee to o(59.1, 78.9), J.Ankle to o(73.6, 91.1), J.Toe to o(81.5, 92.5)),
		mapOf(J.Head to o(30, 50.6), J.Shoulder to o(32.1, 62.4), J.Elbow to o(27.3, 75.6), J.Hand to o(31.8, 87.8), J.Hip to o(42.6, 88.4), J.Knee to o(59.1, 78.9), J.Ankle to o(73.6, 91.1), J.Toe to o(81.5, 92.5)),
	),
	"Rollout" to Fig(
		mapOf(J.Head to o(65.7, 60.4), J.Shoulder to o(54.8, 63.9), J.Elbow to o(55.3, 77.2), J.Hand to o(55.3, 89.6), J.Hip to o(30.2, 73.9), J.Knee to o(28.6, 91.9), J.Ankle to o(10.6, 92.5), J.Toe to o(3, 92.5)),
		mapOf(J.Head to o(82.7, 80.3), J.Shoulder to o(71.5, 81.9), J.Elbow to o(84.7, 81), J.Hand to o(97, 79.7), J.Hip to o(45, 84.2), J.Knee to o(28.6, 91.9), J.Ankle to o(10.6, 92.5), J.Toe to o(3, 92.5)),
	),
	"KneelingCrunch" to Fig(
		mapOf(J.Head to o(42.3, 33.5), J.Shoulder to o(42.3, 45.5), J.Elbow to o(49.3, 33.4), J.Hand to o(36.5, 31.1), J.Hip to o(42.3, 73.5), J.Knee to o(43, 92.5), J.Ankle to o(24, 92.5), J.Toe to o(16, 92.5)),
		mapOf(J.Head to o(77, 65.5), J.Shoulder to o(66.6, 59.5), J.Mid to o(56.5, 70), J.Elbow to o(80.6, 59.5), J.Hand to o(76.2, 47.3), J.Hip to o(42.3, 73.5), J.Knee to o(43, 92.5), J.Ankle to o(24, 92.5), J.Toe to o(16, 92.5)),
	),
	"SideBend" to Fig(
		mapOf(J.Head to o(47.2, 11.8), J.Shoulder to o(47.2, 23.8), J.Elbow to o(55.4, 37.7), J.Hand to o(55.9, 50.7), J.Elbow2 to o(39, 37.7), J.Hand2 to o(38.5, 50.7), J.Hip to o(47.2, 51.8), J.Knee to o(52.8, 70.8), J.Ankle to o(52.8, 89.8), J.Toe to o(60.4, 92.5), J.Knee2 to o(41.5, 70.8), J.Ankle2 to o(41.5, 89.8), J.Toe2 to o(34, 92.5)),
		mapOf(J.Head to o(59, 13.6), J.Shoulder to o(54.9, 24.9), J.Elbow to o(60.7, 38.8), J.Hand to o(61.1, 51.8), J.Elbow2 to o(46.7, 38.8), J.Hand2 to o(46.2, 51.8), J.Hip to o(47.2, 51.8), J.Knee to o(52.8, 70.8), J.Ankle to o(52.8, 89.8), J.Toe to o(60.4, 92.5), J.Knee2 to o(41.5, 70.8), J.Ankle2 to o(41.5, 89.8), J.Toe2 to o(34, 92.5)),
		front = true,
	),
	"WoodChop" to Fig(
		mapOf(J.Head to o(47, 12.3), J.Shoulder to o(48, 24.2), J.Elbow to o(64, 13.5), J.Hand to o(70.5, 2.2), J.Elbow2 to o(53.1, 17.2), J.Hand2 to o(62.3, 8), J.Hip to o(50.5, 52.1), J.Knee to o(58.7, 70.8), J.Ankle to o(57.1, 89.8), J.Toe to o(64.6, 92.5), J.Knee2 to o(42.2, 70.8), J.Ankle2 to o(43.8, 89.8), J.Toe2 to o(36.3, 92.5)),
		mapOf(J.Head to o(53.9, 12.3), J.Shoulder to o(52.9, 24.2), J.Elbow to o(52.9, 36.4), J.Hand to o(50.6, 49.2), J.Elbow2 to o(36, 34.1), J.Hand2 to o(29.5, 45.4), J.Hip to o(50.5, 52.1), J.Knee to o(58.7, 70.8), J.Ankle to o(57.1, 89.8), J.Toe to o(64.6, 92.5), J.Knee2 to o(42.2, 70.8), J.Ankle2 to o(43.8, 89.8), J.Toe2 to o(36.3, 92.5)),
		front = true,
	),
	"Windmill" to Fig(
		mapOf(J.Head to o(64.3, 15), J.Shoulder to o(64.3, 26.5), J.Elbow to o(71.5, 13), J.Hand to o(71.5, 0.5), J.Elbow2 to o(56.3, 40), J.Hand2 to o(55.9, 52.5), J.Hip to o(64.3, 53.6), J.Knee to o(72.3, 71.6), J.Ankle to o(70.7, 89.9), J.Toe to o(77.9, 92.5), J.Knee2 to o(56.3, 71.6), J.Ankle2 to o(57.9, 89.9), J.Toe2 to o(50.6, 92.5)),
		mapOf(J.Head to o(32, 32.6), J.Shoulder to o(40.9, 40), J.Mid to o(51.6, 48.5), J.Elbow to o(54.4, 28.3), J.Hand to o(60.7, 17.5), J.Elbow2 to o(27.4, 51.7), J.Hand2 to o(22.1, 63.1), J.Hip to o(64.3, 53.6), J.Knee to o(72.3, 71.6), J.Ankle to o(70.7, 89.9), J.Toe to o(77.9, 92.5), J.Knee2 to o(56.3, 71.6), J.Ankle2 to o(57.9, 89.9), J.Toe2 to o(50.6, 92.5)),
		front = true,
	),
	"SidePlank" to Fig(
		mapOf(J.Head to o(14.7, 77.7), J.Shoulder to o(26.7, 78.7), J.Elbow to o(29.1, 92.5), J.Hand to o(42.1, 92.5), J.Hip to o(54.4, 74.8), J.Knee to o(73.4, 74.8), J.Ankle to o(92.4, 74.8), J.Toe to o(92.4, 66.8)),
		mapOf(J.Head to o(14.6, 55.9), J.Shoulder to o(26.4, 57.9), J.Elbow to o(28.9, 71.7), J.Hand to o(41.9, 71.7), J.Hip to o(53.6, 64.7), J.Knee to o(72, 69.6), J.Ankle to o(90.3, 74.5), J.Toe to o(92.4, 66.8)),
	),
	"HollowHold" to Fig(
		mapOf(J.Head to o(17.4, 84.5), J.Shoulder to o(28.6, 81.5), J.Elbow to o(15.3, 83.8), J.Hand to o(3, 86), J.Hip to o(55.1, 76.8), J.Knee to o(72.7, 72.1), J.Ankle to o(90.3, 67.4), J.Toe to o(97, 63.5)),
		mapOf(J.Head to o(17.7, 85.8), J.Shoulder to o(28.7, 82.4), J.Elbow to o(15.6, 85.2), J.Hand to o(3.4, 87.8), J.Hip to o(55.1, 76.8), J.Knee to o(72.5, 71.5), J.Ankle to o(90, 66.1), J.Toe to o(96.6, 62.3)),
	),
	"BenchDip" to Fig(
		mapOf(J.Head to o(31.9, 31.1), J.Shoulder to o(32.4, 43.1), J.Elbow to o(31.1, 57), J.Hand to o(30, 70), J.Hip to o(33.3, 71.1), J.Knee to o(50.3, 79.7), J.Ankle to o(72, 91), J.Toe to o(79.9, 89.6)),
		mapOf(J.Head to o(40, 43), J.Shoulder to o(40.4, 55), J.Elbow to o(26.6, 57.4), J.Hand to o(30, 70), J.Hip to o(41.4, 83), J.Knee to o(59.4, 76.8), J.Ankle to o(72, 91), J.Toe to o(79.9, 89.6)),
		lines = listOf(floatArrayOf(14f, 70f, 36f, 70f, 4f), floatArrayOf(18f, 70f, 18f, 92f, 2f)),
	),
	"Handstand" to Fig(
		mapOf(J.Head to o(52.8, 71.8), J.Shoulder to o(52.8, 60.8), J.Elbow to o(52.4, 73.6), J.Hand to o(52.8, 85.5), J.Hip to o(52.8, 35.2), J.Knee to o(52.8, 17.9), J.Ankle to o(52.8, 0.5), J.Toe to o(60.1, 0.5)),
		mapOf(J.Head to o(54.5, 86.1), J.Shoulder to o(54.5, 75.1), J.Elbow to o(42.5, 79.5), J.Hand to o(52.8, 85.5), J.Hip to o(54.5, 49.6), J.Knee to o(54.5, 32.2), J.Ankle to o(54.5, 14.8), J.Toe to o(61.8, 14.8)),
		lines = listOf(floatArrayOf(38.2f, 4.1f, 38.2f, 92.5f, 2.6f)),
	),
	"ChestPass" to Fig(
		mapOf(J.Head to o(40, 14.9), J.Shoulder to o(40, 26.9), J.Elbow to o(35.2, 40), J.Hand to o(46.5, 33.5), J.Hip to o(40, 54.9), J.Knee to o(43.3, 73.6), J.Ankle to o(41.6, 92.5), J.Toe to o(49.6, 92.5)),
		mapOf(J.Head to o(40, 14.9), J.Shoulder to o(40, 26.9), J.Elbow to o(54, 26.9), J.Hand to o(67, 26.9), J.Hip to o(40, 54.9), J.Knee to o(43.3, 73.6), J.Ankle to o(41.6, 92.5), J.Toe to o(49.6, 92.5)),
	),
	"Slam" to Fig(
		mapOf(J.Head to o(33.3, 15.2), J.Shoulder to o(34.3, 27), J.Elbow to o(36.7, 13.4), J.Hand to o(37.8, 0.5), J.Hip to o(34.3, 54.8), J.Knee to o(35.3, 73.7), J.Ankle to o(34.3, 92.5), J.Toe to o(42.2, 92.5)),
		mapOf(J.Head to o(66.7, 37.7), J.Shoulder to o(55.5, 41.7), J.Elbow to o(58, 55.4), J.Hand to o(60.2, 68.1), J.Hip to o(32.8, 57.7), J.Knee to o(40.7, 74.8), J.Ankle to o(34.3, 92.5), J.Toe to o(42.2, 92.5)),
	),
	"Clean" to Fig(
		mapOf(J.Head to o(66.1, 36.3), J.Shoulder to o(55.3, 41.4), J.Elbow to o(55.8, 55.4), J.Hand to o(55.8, 68.4), J.Hip to o(32.3, 57.4), J.Knee to o(40.4, 74.6), J.Ankle to o(33.9, 92.5), J.Toe to o(41.9, 92.5)),
		mapOf(J.Head to o(33.9, 14.6), J.Shoulder to o(33.9, 26.6), J.Elbow to o(44.6, 35.6), J.Hand to o(38.1, 24.3), J.Hip to o(33.9, 54.6), J.Knee to o(34.9, 73.5), J.Ankle to o(33.9, 92.5), J.Toe to o(41.9, 92.5)),
	),
	"Snatch" to Fig(
		mapOf(J.Head to o(66.9, 36.3), J.Shoulder to o(56, 41.4), J.Elbow to o(56.5, 55.4), J.Hand to o(56.5, 68.4), J.Hip to o(33, 57.4), J.Knee to o(41.1, 74.6), J.Ankle to o(34.6, 92.5), J.Toe to o(42.6, 92.5)),
		mapOf(J.Head to o(34.5, 26.7), J.Shoulder to o(32, 38.4), J.Elbow to o(29.5, 24.6), J.Hand to o(28.4, 11.7), J.Hip to o(26.1, 65.8), J.Knee to o(42.6, 75.3), J.Ankle to o(34.6, 92.5), J.Toe to o(42.6, 92.5)),
	),
	"PushPress" to Fig(
		mapOf(J.Head to o(48.2, 18.2), J.Shoulder to o(48.2, 30.1), J.Elbow to o(58.8, 39), J.Hand to o(52.3, 27.8), J.Hip to o(48.2, 57.8), J.Knee to o(56.1, 74.8), J.Ankle to o(49.7, 92.5), J.Toe to o(57.6, 92.5)),
		mapOf(J.Head to o(49.7, 15.3), J.Shoulder to o(49.7, 27.2), J.Elbow to o(49.2, 13.4), J.Hand to o(49.2, 0.5), J.Hip to o(49.7, 54.9), J.Knee to o(50.7, 73.7), J.Ankle to o(49.7, 92.5), J.Toe to o(57.6, 92.5)),
	),
	"Thruster" to Fig(
		mapOf(J.Head to o(52.8, 34.6), J.Shoulder to o(48.7, 45.8), J.Elbow to o(60.7, 52.7), J.Hand to o(56.3, 40.6), J.Hip to o(39.3, 71.8), J.Knee to o(57.8, 75.1), J.Ankle to o(50.7, 92.5), J.Toe to o(58.7, 92.5)),
		mapOf(J.Head to o(50.7, 15.3), J.Shoulder to o(50.7, 27.2), J.Elbow to o(50.3, 13.4), J.Hand to o(50.3, 0.5), J.Hip to o(50.7, 54.9), J.Knee to o(51.7, 73.7), J.Ankle to o(50.7, 92.5), J.Toe to o(58.7, 92.5)),
	),
	"GetUp" to Fig(
		mapOf(J.Head to o(16.1, 77.7), J.Shoulder to o(28, 79), J.Elbow to o(28, 65), J.Hand to o(28, 52), J.Elbow2 to o(15.9, 86), J.Hand2 to o(4.6, 92.5), J.Hip to o(56, 79), J.Knee to o(68.2, 64.4), J.Ankle to o(77.7, 80.9), J.Toe to o(85.7, 80.9), J.Knee2 to o(75, 79), J.Ankle2 to o(94, 79), J.Toe2 to o(95.4, 71.1)),
		mapOf(J.Head to o(33.9, 46.3), J.Shoulder to o(38, 57.6), J.Elbow to o(36.8, 43.6), J.Hand to o(35.6, 30.7), J.Elbow2 to o(35.6, 71.3), J.Hand2 to o(34.4, 84.3), J.Hip to o(56, 79), J.Knee to o(68.2, 64.4), J.Ankle to o(77.7, 80.9), J.Toe to o(85.7, 80.9), J.Knee2 to o(75, 79), J.Ankle2 to o(94, 79), J.Toe2 to o(95.4, 71.1)),
	),
	"Inchworm" to Fig(
		mapOf(J.Head to o(13.3, 76.9), J.Shoulder to o(17.4, 65.6), J.Elbow to o(16.2, 79.5), J.Hand to o(15.1, 92.5), J.Hip to o(24.7, 38.6), J.Knee to o(24, 57.5), J.Ankle to o(24.7, 76.5), J.Toe to o(32.7, 76.5)),
		mapOf(J.Head to o(86.7, 57.2), J.Shoulder to o(74.8, 58.9), J.Elbow to o(74.8, 72.9), J.Hand to o(74.8, 85.9), J.Hip to o(47.4, 64.7), J.Knee to o(29, 69.6), J.Ankle to o(10.7, 74.5), J.Toe to o(8, 82.1)),
	),
	"FoamRoll" to Fig(
		mapOf(J.Head to o(20.9, 60.1), J.Shoulder to o(31.3, 66.1), J.Elbow to o(24.3, 78.2), J.Hand to o(22, 91), J.Hip to o(56.6, 77.9), J.Knee to o(75.6, 79.6), J.Ankle to o(94.5, 80.6), J.Toe to o(98.5, 73.6)),
		mapOf(J.Head to o(26, 62.9), J.Shoulder to o(36.3, 68.9), J.Elbow to o(26.4, 78.8), J.Hand to o(22, 91), J.Hip to o(61.7, 80.7), J.Knee to o(80.7, 82.4), J.Ankle to o(99.6, 83.4), J.Toe to o(103.6, 76.4)),
	),
	"SupineHamstring" to Fig(
		mapOf(J.Head to o(13.8, 85.5), J.Shoulder to o(25.8, 86.3), J.Elbow to o(36.5, 77.3), J.Hand to o(44.9, 67.4), J.Hip to o(53.8, 86.3), J.Knee to o(58.7, 68), J.Ankle to o(63.6, 49.6), J.Toe to o(71.5, 48.2), J.Knee2 to o(72.8, 86.3), J.Ankle2 to o(91.8, 86.3), J.Toe2 to o(93.2, 78.5)),
		mapOf(J.Head to o(13.8, 85.5), J.Shoulder to o(25.8, 86.3), J.Elbow to o(35.7, 76.4), J.Hand to o(43.1, 65.8), J.Hip to o(53.8, 86.3), J.Knee to o(52.1, 67.4), J.Ankle to o(50.5, 48.5), J.Toe to o(57.4, 44.5), J.Knee2 to o(72.8, 86.3), J.Ankle2 to o(91.8, 86.3), J.Toe2 to o(93.2, 78.5)),
	),
	"KneeToChest" to Fig(
		mapOf(J.Head to o(13.8, 85.5), J.Shoulder to o(25.8, 86.3), J.Elbow to o(37.9, 79.3), J.Hand to o(49.2, 72.8), J.Hip to o(53.8, 86.3), J.Knee to o(47.3, 68.5), J.Ankle to o(66.3, 68.5), J.Toe to o(69, 61), J.Knee2 to o(72.8, 86.3), J.Ankle2 to o(91.8, 86.3), J.Toe2 to o(93.2, 78.5)),
		mapOf(J.Head to o(13.8, 85.5), J.Shoulder to o(25.8, 86.3), J.Elbow to o(38.5, 80.4), J.Hand to o(48.4, 72.1), J.Hip to o(53.8, 86.3), J.Knee to o(41.6, 71.8), J.Ankle to o(59.4, 65.3), J.Toe to o(60.8, 57.4), J.Knee2 to o(72.8, 86.3), J.Ankle2 to o(91.8, 86.3), J.Toe2 to o(93.2, 78.5)),
	),
	"Figure4" to Fig(
		mapOf(J.Head to o(20, 85.5), J.Shoulder to o(32, 86.3), J.Elbow to o(44.1, 79.3), J.Hand to o(55.4, 72.8), J.Hip to o(60, 86.3), J.Knee to o(69.5, 69.9), J.Ankle to o(79, 86.3), J.Toe to o(87, 86.3), J.Knee2 to o(58.3, 67.4), J.Ankle2 to o(77, 64.1), J.Toe2 to o(81, 57.2)),
		mapOf(J.Head to o(20, 85.5), J.Shoulder to o(32, 86.3), J.Elbow to o(42.7, 77.3), J.Hand to o(51.1, 67.4), J.Hip to o(60, 86.3), J.Knee to o(64.9, 68), J.Ankle to o(77.1, 82.5), J.Toe to o(85.1, 82.5), J.Knee2 to o(53.5, 68.5), J.Ankle2 to o(71.8, 63.6), J.Toe2 to o(75.8, 56.6)),
	),
	"LyingQuad" to Fig(
		mapOf(J.Head to o(88.9, 82.3), J.Shoulder to o(77.1, 84.4), J.Elbow to o(63.5, 88.1), J.Hand to o(51.3, 92.5), J.Hip to o(49.1, 84.4), J.Knee to o(30.1, 84.4), J.Ankle to o(36.6, 66.6), J.Toe to o(32.6, 59.6), J.Knee2 to o(30.1, 84.4), J.Ankle2 to o(11.1, 84.4), J.Toe2 to o(4.1, 88.4)),
		mapOf(J.Head to o(88.9, 82.3), J.Shoulder to o(77.1, 84.4), J.Elbow to o(63.3, 86.9), J.Hand to o(50.7, 90.2), J.Hip to o(49.1, 84.4), J.Knee to o(30.1, 83.1), J.Ankle to o(39.6, 66.7), J.Toe to o(36.9, 59.1), J.Knee2 to o(30.1, 84.4), J.Ankle2 to o(11.1, 84.4), J.Toe2 to o(4.1, 88.4)),
	),
	"Butterfly" to Fig(
		mapOf(J.Head to o(50, 48.1), J.Shoulder to o(50, 60.1), J.Elbow to o(52.2, 73.3), J.Hand to o(50, 86.1), J.Elbow2 to o(47.8, 73.3), J.Hand2 to o(50, 86.1), J.Hip to o(50, 88.1), J.Knee to o(72.9, 81.6), J.Ankle to o(55.6, 89.7), J.Toe to o(63.2, 92.4), J.Knee2 to o(27.1, 81.6), J.Ankle2 to o(44.4, 89.7), J.Toe2 to o(36.8, 92.4)),
		mapOf(J.Head to o(50.1, 48.2), J.Shoulder to o(49, 60.2), J.Elbow to o(50.8, 73.1), J.Hand to o(48.1, 85.9), J.Elbow2 to o(47.3, 73.1), J.Hand2 to o(50, 85.9), J.Hip to o(50, 88.1), J.Knee to o(73.7, 84.8), J.Ankle to o(55.4, 89.8), J.Toe to o(62.9, 92.5), J.Knee2 to o(26.3, 84.8), J.Ankle2 to o(44.6, 89.8), J.Toe2 to o(37.1, 92.5)),
		front = true,
	),
	"SeatedTwist" to Fig(
		mapOf(J.Head to o(37.9, 52.7), J.Shoulder to o(36.9, 64.6), J.Elbow to o(43.9, 76.7), J.Hand to o(52.3, 86.7), J.Elbow2 to o(39.3, 78.4), J.Hand2 to o(40.5, 91.3), J.Hip to o(34.5, 92.5), J.Knee to o(53.4, 91.8), J.Ankle to o(72.4, 92.5), J.Toe to o(73.8, 84.6)),
		mapOf(J.Head to o(33.4, 52.7), J.Shoulder to o(35.4, 64.5), J.Elbow to o(28.4, 76.6), J.Hand to o(26.2, 89.4), J.Elbow2 to o(48.6, 69.3), J.Hand2 to o(61.6, 69.3), J.Hip to o(34.5, 92.5), J.Knee to o(53.4, 91.8), J.Ankle to o(72.4, 92.5), J.Toe to o(73.8, 84.6)),
	),
	"SideStretch" to Fig(
		mapOf(J.Head to o(47.7, 14.7), J.Shoulder to o(47.7, 26.3), J.Elbow to o(53.3, 12.8), J.Hand to o(51.1, 0.5), J.Elbow2 to o(39.8, 39.7), J.Hand2 to o(39.4, 52.2), J.Hip to o(47.7, 53.3), J.Knee to o(53.2, 71.6), J.Ankle to o(53.2, 89.9), J.Toe to o(60.4, 92.5), J.Knee2 to o(42.3, 71.6), J.Ankle2 to o(42.3, 89.9), J.Toe2 to o(35, 92.5)),
		mapOf(J.Head to o(58.2, 16.2), J.Shoulder to o(54.3, 27.1), J.Elbow to o(52.3, 16.7), J.Hand to o(41.5, 10.5), J.Elbow2 to o(46.3, 40.5), J.Hand2 to o(45.9, 53), J.Hip to o(47.7, 53.3), J.Knee to o(53.2, 71.6), J.Ankle to o(53.2, 89.9), J.Toe to o(60.4, 92.5), J.Knee2 to o(42.3, 71.6), J.Ankle2 to o(42.3, 89.9), J.Toe2 to o(35, 92.5)),
		front = true,
	),
	"WristStretch" to Fig(
		mapOf(J.Head to o(84, 60.3), J.Shoulder to o(72.2, 62.4), J.Elbow to o(72.2, 76.4), J.Hand to o(72.2, 89.4), J.Hip to o(45.6, 71), J.Knee to o(44.9, 90), J.Ankle to o(25.9, 90), J.Toe to o(17.9, 90)),
		mapOf(J.Head to o(76.9, 60.4), J.Shoulder to o(65.2, 63.3), J.Elbow to o(68.9, 76.8), J.Hand to o(72.2, 89.4), J.Hip to o(39.3, 73.8), J.Knee to o(36, 92.5), J.Ankle to o(17, 92.5), J.Toe to o(9, 92.5)),
	),
	"AnkleCircle" to Fig(
		mapOf(J.Head to o(46.9, 9.4), J.Shoulder to o(46.9, 21.4), J.Elbow to o(48.2, 35.3), J.Hand to o(49.3, 48.3), J.Hip to o(46.9, 49.4), J.Knee to o(56.4, 65.8), J.Ankle to o(53.1, 84.5), J.Toe to o(59.3, 89.7), J.Knee2 to o(46.9, 68.4), J.Ankle2 to o(46.9, 87.4), J.Toe2 to o(53.1, 92.5)),
		mapOf(J.Head to o(46.9, 9.4), J.Shoulder to o(46.9, 21.4), J.Elbow to o(48.2, 35.3), J.Hand to o(49.3, 48.3), J.Hip to o(46.9, 49.4), J.Knee to o(56.4, 65.8), J.Ankle to o(53.1, 84.5), J.Toe to o(60.1, 80.5), J.Knee2 to o(46.9, 68.4), J.Ankle2 to o(46.9, 87.4), J.Toe2 to o(53.9, 83.4)),
	),
	"KneeCircle" to Fig(
		mapOf(J.Head to o(56.5, 23.6), J.Shoulder to o(49.6, 33.5), J.Elbow to o(52.1, 47.3), J.Hand to o(54.3, 60.1), J.Hip to o(36.5, 58.2), J.Knee to o(46, 74.6), J.Ankle to o(39.5, 92.5), J.Toe to o(47.5, 92.5)),
		mapOf(J.Head to o(56.1, 20.7), J.Shoulder to o(49.7, 30.9), J.Elbow to o(51.7, 44.8), J.Hand to o(53.5, 57.7), J.Hip to o(37.9, 56.3), J.Knee to o(44.4, 74.1), J.Ankle to o(39.5, 92.5), J.Toe to o(47.5, 92.5)),
	),
	"Nordic" to Fig(
		mapOf(J.Head to o(32.8, 33.5), J.Shoulder to o(32.8, 45.5), J.Elbow to o(35.2, 59.3), J.Hand to o(41.7, 48), J.Hip to o(32.8, 73.5), J.Knee to o(32.8, 92.5), J.Ankle to o(13.8, 92.5), J.Toe to o(5.8, 92.5)),
		mapOf(J.Head to o(81.7, 59.5), J.Shoulder to o(71.3, 65.5), J.Elbow to o(82, 74.5), J.Hand to o(94.2, 70.1), J.Hip to o(48.3, 81.6), J.Knee to o(32.8, 92.5), J.Ankle to o(13.8, 92.5), J.Toe to o(5.8, 92.5)),
	),
	"HipSideStanding" to Fig(
		mapOf(J.Head to o(39.2, 11.8), J.Shoulder to o(39.2, 23.8), J.Elbow to o(47.4, 37.7), J.Hand to o(47.8, 50.7), J.Elbow2 to o(31, 37.7), J.Hand2 to o(30.5, 50.7), J.Hip to o(39.2, 51.8), J.Knee to o(44.2, 70.8), J.Ankle to o(44.2, 89.8), J.Toe to o(51.7, 92.5), J.Knee2 to o(33.5, 70.8), J.Ankle2 to o(33.5, 89.8), J.Toe2 to o(26, 92.5)),
		mapOf(J.Head to o(39.3, 10.8), J.Shoulder to o(39.3, 22.8), J.Elbow to o(47.6, 36.7), J.Hand to o(48, 49.7), J.Elbow2 to o(31.1, 36.7), J.Hand2 to o(30.7, 49.7), J.Hip to o(39.3, 50.8), J.Knee to o(55.2, 66.3), J.Ankle to o(66.1, 81.9), J.Toe to o(74, 80.5), J.Knee2 to o(33.7, 69.8), J.Ankle2 to o(33.7, 88.8), J.Toe2 to o(26.2, 91.5)),
		front = true,
	),
	"KneeRaise" to Fig(
		mapOf(J.Head to o(39.2, 14.5), J.Shoulder to o(39.2, 26.5), J.Elbow to o(53.2, 27.7), J.Hand to o(66.2, 27.7), J.Hip to o(39.2, 54.5), J.Knee to o(40.2, 73.5), J.Ankle to o(39.2, 92.4), J.Toe to o(47.2, 92.4), J.Knee2 to o(39.2, 73.5), J.Ankle2 to o(39.2, 92.5), J.Toe2 to o(47.2, 92.5)),
		mapOf(J.Head to o(39.2, 14.4), J.Shoulder to o(39.2, 26.4), J.Elbow to o(53.2, 27.7), J.Hand to o(66.2, 27.7), J.Hip to o(39.2, 54.4), J.Knee to o(58.1, 52.8), J.Ankle to o(59.8, 71.7), J.Toe to o(67.8, 71.7), J.Knee2 to o(39.2, 73.4), J.Ankle2 to o(39.2, 92.4), J.Toe2 to o(47.2, 92.4)),
	),
	"StandTall" to Fig(
		mapOf(J.Head to o(49.5, 14.6), J.Shoulder to o(49.5, 26.6), J.Elbow to o(42.5, 38.7), J.Hand to o(54.7, 43.1), J.Hip to o(49.5, 54.6), J.Knee to o(50.5, 73.5), J.Ankle to o(49.5, 92.5), J.Toe to o(57.5, 92.5)),
		mapOf(J.Head to o(49.5, 14.6), J.Shoulder to o(49.5, 26.6), J.Mid to o(48, 40.6), J.Elbow to o(42.5, 38.7), J.Hand to o(54.7, 43.1), J.Hip to o(49.5, 54.6), J.Knee to o(50.5, 73.5), J.Ankle to o(49.5, 92.5), J.Toe to o(57.5, 92.5)),
	),
	"ReachUp" to Fig(
		mapOf(J.Head to o(49.3, 14.5), J.Shoulder to o(49.3, 25.7), J.Elbow to o(49.8, 12.6), J.Hand to o(49.8, 0.5), J.Hip to o(49.3, 51.8), J.Knee to o(50.3, 69.6), J.Ankle to o(49.3, 87.3), J.Toe to o(56.8, 87.3)),
		mapOf(J.Head to o(50.7, 19.7), J.Shoulder to o(50.7, 30.9), J.Elbow to o(50.7, 17.8), J.Hand to o(50.3, 5.7), J.Hip to o(50.7, 57.1), J.Knee to o(51.6, 74.8), J.Ankle to o(50.7, 92.5), J.Toe to o(56.8, 88.2)),
	),
	"KneelingArch" to Fig(
		mapOf(J.Head to o(64.2, 33.5), J.Shoulder to o(64.2, 45.5), J.Elbow to o(63, 59.4), J.Hand to o(61.8, 72.4), J.Hip to o(64.2, 73.5), J.Knee to o(64.2, 92.5), J.Ankle to o(45.2, 92.5), J.Toe to o(37.2, 92.5)),
		mapOf(J.Head to o(35.8, 43.7), J.Shoulder to o(46.2, 49.7), J.Mid to o(49.8, 63.8), J.Elbow to o(41.4, 62.8), J.Hand to o(38.1, 75.4), J.Hip to o(60.2, 73.9), J.Knee to o(64.2, 92.5), J.Ankle to o(45.2, 92.5), J.Toe to o(37.2, 92.5)),
	),
	"ReachForward" to Fig(
		mapOf(J.Head to o(40, 14.6), J.Shoulder to o(40, 26.6), J.Elbow to o(54, 27.8), J.Hand to o(67, 27.8), J.Hip to o(40, 54.6), J.Knee to o(41, 73.5), J.Ankle to o(40, 92.5), J.Toe to o(48, 92.5)),
		mapOf(J.Head to o(42.1, 14.7), J.Shoulder to o(40, 26.6), J.Mid to o(36.5, 40.6), J.Elbow to o(53.8, 29), J.Hand to o(66.8, 30.1), J.Hip to o(40, 54.6), J.Knee to o(41, 73.5), J.Ankle to o(40, 92.5), J.Toe to o(48, 92.5)),
	),
)

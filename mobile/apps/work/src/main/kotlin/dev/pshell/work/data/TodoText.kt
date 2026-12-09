package dev.pshell.work.data

/**
 * Tasks.md as core/services/Todos.qml reads and writes it, ported function by
 * function (pure: text in, text out), so an edit on the phone leaves the file
 * as the shell would. A `## heading` is a group, a `###` below it one of its
 * categories; a task is `- [m] text`, the mark its state, the lines indented
 * below it its description, ⏫ 🔼 🔽 its priority, [[name]] a linked note.
 * Tested against the shell's own functions (tools/todo_fixtures.js).
 */
object TodoText {
	const val INBOX = "Inbox"

	data class State(val mark: String, val name: String, val icon: String)

	val states = listOf(
		State(" ", "Open", "circle_outline"),
		State("/", "In progress", "progress_clock"),
		State("!", "Important", "alert_circle_outline"),
		State("?", "Question", "help_circle_outline"),
		State(">", "Later", "arrow_right_circle_outline"),
		State("r", "Ready to ship", "rocket_launch_outline"),
		State("x", "Done", "check_circle"),
		State("-", "Cancelled", "close_circle_outline"),
	)

	fun state(mark: String) = states.firstOrNull { it.mark == (if (mark == "X") "x" else mark) } ?: states[0]

	private val taskPattern = Regex("^(\\s*)[-*+]\\s+\\[(.)\\](?:\\s+(.*))?$")
	private val priorityPattern = Regex("[ \\t]*(🔺|⏫|🔼|🔽|⏬)\uFE0F?")
	private val linkPattern = Regex("[ \\t]*\\[\\[([^\\]|#]+)(?:[|#][^\\]]*)?\\]\\]")
	private val trailing = Regex("\\s+$")
	private val headingPattern = Regex("^(#{1,6})\\s+(.*)$")
	private val headingTail = Regex("\\s+#+\\s*$")
	private val rulePattern = Regex("^ {0,3}([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")
	private val bulletPattern = Regex("^(\\s*)(?:[-*+]|(\\d+[.)]))\\s+(.*)$")
	private val fencePattern = Regex("^\\s*(```|~~~)")
	private val lead = Regex("^\\s*")
	private val markPattern = Regex("^(\\s*[-*+]\\s+\\[)(.)(\\])")
	private val listStart = Regex("^\\s*([-*+]|\\d+[.)])\\s")
	private val anyHeading = Regex("^#{1,6}\\s")
	private val groupHeading = Regex("^(#{1,2})\\s+(.*)$")
	private val categoryHeading = Regex("^###\\s+(.*)$")

	fun isDone(mark: String) = mark == "x" || mark == "X"

	fun priorityOf(text: String): Int = priorityPattern.findAll(text).maxOfOrNull {
		when (it.groupValues[1]) {
			"⏫", "🔺" -> 3
			"🔼" -> 2
			else -> 1
		}
	} ?: 0

	fun withoutPriority(text: String) = text.replace(priorityPattern, "").replace(trailing, "")

	fun linksOf(text: String): List<String> {
		val out = ArrayList<String>()
		for (match in linkPattern.findAll(text)) {
			val name = match.groupValues[1].trim()
			if (name.isNotEmpty() && name !in out) out += name
		}
		return out
	}

	fun withoutLinks(text: String) = text.replace(linkPattern, "").replace(trailing, "")

	fun columns(space: String) = space.replace("\t", "    ").length

	data class Line(
		val line: Int, val kind: String, val level: Int = 0, val indent: Int = 0, val done: Boolean = false, val text: String = "",
		val mark: String = "", val closed: Boolean = false, val raw: String = "", val priority: Int = 0, val notes: List<String> = emptyList(),
		var note: String = "", val lines: MutableList<Int> = mutableListOf(), val columns: Int = 0,
	)

	fun parse(text: String): List<Line> {
		val out = ArrayList<Line>()
		val lines = text.replace("\r\n", "\n").split("\n").toMutableList()
		if (lines.isNotEmpty() && lines.last() == "") lines.removeAt(lines.lastIndex)
		var fence = false
		var owner: Line? = null
		var gap = false
		for ((i, line) in lines.withIndex()) {
			if (fencePattern.containsMatchIn(line)) {
				fence = !fence
				owner = null
				continue
			}
			if (fence) {
				out += Line(i, "code", text = line)
				continue
			}
			if (line.trim().isEmpty()) {
				if (owner != null) {
					gap = true
					continue
				}
				out += Line(i, "blank")
				continue
			}
			val rule = rulePattern.matches(line)
			val heading = if (rule) null else headingPattern.find(line)
			val task = if (rule || heading != null) null else taskPattern.find(line)
			val bullet = if (rule || heading != null || task != null) null else bulletPattern.find(line)
			if (owner != null && !rule && heading == null && task == null && bullet == null) {
				val space = lead.find(line)!!.value
				if (!gap || columns(space) > owner.columns) {
					owner.note += (if (owner.note.isEmpty()) "" else "\n") + line.trim()
					owner.lines += i
					gap = false
					continue
				}
			}
			if (owner != null && gap) out += Line(i - 1, "blank")
			owner = null
			gap = false
			when {
				rule -> out += Line(i, "rule")
				heading != null -> out += Line(i, "heading", level = heading.groupValues[1].length, text = heading.groupValues[2].replace(headingTail, ""))
				task != null -> {
					val mark = task.groupValues[2]
					val raw = task.groups[3]?.value ?: ""
					val made = Line(
						i, "task", indent = task.groupValues[1].replace("\t", "  ").length / 2, done = isDone(mark),
						text = withoutLinks(withoutPriority(raw)), mark = mark, closed = isDone(mark) || mark == "-", raw = raw,
						priority = priorityOf(raw), notes = linksOf(raw), lines = mutableListOf(i), columns = columns(task.groupValues[1]),
					)
					owner = made
					out += made
				}
				bullet != null -> out += Line(i, "bullet", indent = bullet.groupValues[1].replace("\t", "  ").length / 2, text = bullet.groupValues[3])
				else -> out += Line(i, "text", text = line.trim())
			}
		}
		return out
	}

	data class Task(
		val key: String, val line: Int, val lines: List<Int>, val mark: String, val done: Boolean, val closed: Boolean, val text: String,
		val raw: String, val priority: Int, val notes: List<String>, val note: String, val indent: Int, val group: String, val section: String,
	)

	data class Group(val name: String, var line: Int, var open: Int = 0, var done: Int = 0, val tasks: MutableList<Task> = mutableListOf(), val categories: MutableList<String> = mutableListOf()) {
		/** open tasks first by priority, then as in the file; done ones as in the file */
		val ordered: List<Task> get() = tasks.filter { !it.closed }.sortedWith(compareBy({ -it.priority }, { it.line })) + tasks.filter { it.closed }
	}

	data class Board(val groups: List<Group>, val tasks: List<Task>)

	fun board(text: String): Board {
		val groups = ArrayList<Group>()
		val tasks = ArrayList<Task>()
		val seen = HashMap<String, Int>()
		val inbox = Group(INBOX, -1)
		var current: Group? = null
		var section = ""
		for (entry in parse(text)) {
			if (entry.kind == "heading") {
				if (entry.level <= 2) {
					val name = entry.text.trim()
					current = if (name.lowercase() == INBOX.lowercase()) inbox else groups.firstOrNull { it.name == name }
					if (current === inbox) inbox.line = entry.line
					else if (current == null) {
						current = Group(name, entry.line)
						groups += current
					}
					section = ""
				} else if (entry.level == 3) {
					section = entry.text.trim()
					val group = current ?: inbox
					if (section.isNotEmpty() && section !in group.categories) group.categories += section
				}
				continue
			}
			if (entry.kind != "task") continue
			val group = current ?: inbox
			val id = "${group.name}\u0001${entry.text}"
			seen[id] = (seen[id] ?: 0) + 1
			val task = Task("$id\u0001${seen[id]}", entry.line, entry.lines, entry.mark, entry.done, entry.closed, entry.text, entry.raw,
				entry.priority, entry.notes, entry.note, entry.indent, group.name, section)
			group.tasks += task
			tasks += task
			if (task.done) group.done += 1 else if (!task.closed) group.open += 1
		}
		return Board(listOf(inbox) + groups, tasks)
	}

	/** cancelled tasks don't count */
	fun counts(text: String): Pair<Int, Int> {
		var total = 0
		var done = 0
		for (line in text.split("\n")) {
			val task = taskPattern.find(line.removeSuffix("\r")) ?: continue
			if (task.groupValues[2] == "-") continue
			total += 1
			if (isDone(task.groupValues[2])) done += 1
		}
		return total to done
	}

	// ── edits (pure: text in, text out) ──────────────────────────────────
	fun withMark(text: String, index: Int, mark: String): String {
		val lines = text.split("\n").toMutableList()
		val line = lines.getOrNull(index) ?: return text
		lines[index] = markPattern.find(line)?.let { line.replaceRange(it.groups[2]!!.range, mark) } ?: line
		return lines.joinToString("\n")
	}

	fun markAt(text: String, index: Int): String = text.split("\n").getOrNull(index)?.let { taskPattern.find(it)?.groupValues?.get(2) } ?: ""

	fun toggled(text: String, index: Int) = withMark(text, index, if (isDone(markAt(text, index))) " " else "x")

	/** open → in progress → done → open */
	fun cycled(text: String, index: Int): String {
		val mark = markAt(text, index)
		return withMark(text, index, if (mark == "/") "x" else if (isDone(mark)) " " else "/")
	}

	fun signOf(level: Int) = when (level) {
		3 -> "⏫"
		2 -> "🔼"
		1 -> "🔽"
		else -> ""
	}

	fun withPriority(text: String, index: Int, level: Int): String {
		val lines = text.split("\n").toMutableList()
		if (index !in lines.indices) return text
		val sign = signOf(level)
		lines[index] = withoutPriority(lines[index]) + (if (sign.isEmpty()) "" else " $sign")
		return lines.joinToString("\n")
	}

	fun taskLine(lead: String, mark: String, text: String, notes: List<String>, priority: Int): String {
		val links = notes.joinToString("") { " [[$it]]" }
		val sign = signOf(priority)
		return "$lead- [$mark] ${text.trim()}$links${if (sign.isEmpty()) "" else " $sign"}"
	}

	private fun leadOf(line: String) = lead.find(line)!!.value

	/** [start, end) of the lines a task takes: its own, its description and whatever is indented below it */
	fun blockOf(lines: List<String>, start: Int): IntRange {
		val own = columns(leadOf(lines.getOrElse(start) { "" }))
		var end = start + 1
		var last = start + 1
		var gap = false
		while (end < lines.size) {
			val line = lines[end]
			if (line.trim().isEmpty()) {
				gap = true
				end += 1
				continue
			}
			val space = columns(leadOf(line))
			val plain = !listStart.containsMatchIn(line) && !anyHeading.containsMatchIn(line) && !rulePattern.matches(line)
			if (space > own || (!gap && plain)) {
				end += 1
				last = end
				gap = false
				continue
			}
			break
		}
		return start until last
	}

	private fun headingTitle(line: String): String? = groupHeading.find(line)?.let { it.groupValues[2].replace(headingTail, "").trim() }

	/** [start, stop) of a group's lines after its heading; null: not there */
	fun groupRange(lines: List<String>, name: String): IntRange? {
		val isInbox = name == INBOX
		val isGroup = { line: String -> Regex("^#{1,2}\\s").containsMatchIn(line) }
		var start = lines.indexOfFirst { line ->
			val title = headingTitle(line) ?: return@indexOfFirst false
			if (isInbox) title.lowercase() == INBOX.lowercase() else title == name
		}
		val stop: Int
		if (start >= 0) {
			start += 1
			stop = lines.withIndex().indexOfFirst { (index, line) -> index >= start && isGroup(line) }
		} else {
			if (!isInbox) return null
			stop = lines.indexOfFirst(isGroup)
			if (stop == 0) return null
			start = 0
		}
		return start until (if (stop < 0) lines.size else stop)
	}

	/** [start, stop) of a category of a group ("": the tasks before its first category); null: not there */
	fun sectionRange(lines: List<String>, groupName: String, section: String): IntRange? {
		val group = groupRange(lines, groupName) ?: return null
		val isCategory = { line: String -> Regex("^###\\s").containsMatchIn(line) }
		if (section.isEmpty()) {
			val first = lines.withIndex().indexOfFirst { (index, line) -> index in group && isCategory(line) }
			return group.first until (if (first < 0) group.last + 1 else first)
		}
		val at = lines.withIndex().indexOfFirst { (index, line) ->
			index in group && categoryHeading.find(line)?.let { it.groupValues[1].replace(headingTail, "").trim() == section } == true
		}
		if (at < 0) return null
		val next = lines.withIndex().indexOfFirst { (index, line) -> index > at && index in group && isCategory(line) }
		return (at + 1) until (if (next < 0) group.last + 1 else next)
	}

	private fun endOf(lines: List<String>, range: IntRange): Int {
		var end = range.first
		for (i in range) if (lines[i].trim().isNotEmpty()) end = i + 1
		return end
	}

	fun withBlockIn(text: String, groupName: String, block: List<String>, section: String = ""): String {
		val lines = text.replace(Regex("\n+$"), "").split("\n").toMutableList()
		if (lines.size == 1 && lines[0] == "") lines.removeAt(0)
		if (groupRange(lines, groupName) == null) {
			if (groupName == INBOX) lines.addAll(0, listOf("## $INBOX", ""))
			else {
				if (lines.isNotEmpty()) lines += ""
				lines += "## $groupName"
			}
		}
		var range = sectionRange(lines, groupName, section)
		if (range == null) {
			val group = groupRange(lines, groupName)!!
			val at = endOf(lines, group)
			lines.addAll(at, listOf("", "### $section"))
			range = sectionRange(lines, groupName, section)!!
		}
		lines.addAll(endOf(lines, range), block)
		return lines.joinToString("\n") + "\n"
	}

	fun withTaskIn(text: String, groupName: String, task: String, priority: Int = 0) =
		withBlockIn(text, groupName, listOf(taskLine("", " ", task, emptyList(), priority)))

	fun withoutBlock(text: String, line: Int): String {
		val lines = text.split("\n").toMutableList()
		val block = blockOf(lines, line)
		repeat(block.last - block.first + 1) { lines.removeAt(block.first) }
		return lines.joinToString("\n")
	}

	fun movedTo(text: String, line: Int, groupName: String, section: String = ""): String {
		val lines = text.split("\n").toMutableList()
		val block = blockOf(lines, line)
		val space = leadOf(lines[line])
		val moved = lines.subList(block.first, block.last + 1).map { if (it.startsWith(space)) it.substring(space.length) else it.replace(Regex("^\\s+"), "") }
		repeat(block.last - block.first + 1) { lines.removeAt(block.first) }
		return withBlockIn(lines.joinToString("\n"), groupName, moved, section)
	}

	/** new text and description; the mark, priority and notes stay */
	fun withContent(text: String, line: Int, title: String, description: String): String {
		val lines = text.split("\n").toMutableList()
		val task = taskPattern.find(lines.getOrElse(line) { "" }) ?: return text
		val space = task.groupValues[1]
		val raw = task.groups[3]?.value ?: ""
		lines[line] = taskLine(space, task.groupValues[2], title, linksOf(raw), priorityOf(raw))
		var end = line + 1
		while (end < lines.size && lines[end].trim().isNotEmpty() && columns(leadOf(lines[end])) > columns(space) && !listStart.containsMatchIn(lines[end])) end += 1
		val below = description.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.map { "$space\t$it" }
		repeat(end - line - 1) { lines.removeAt(line + 1) }
		lines.addAll(line + 1, below)
		return lines.joinToString("\n")
	}

	/** "#group" picks the group (the start of its name is enough), "!" "!!" "!!!" the priority (Todos.addTask) */
	fun addTask(text: String, groupName: String, input: String): Pair<String, String> {
		val groups = board(text).groups
		var group = groupName.ifEmpty { INBOX }
		var priority = 0
		val words = ArrayList<String>()
		for (word in input.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }) {
			if (Regex("^!{1,3}$").matches(word)) {
				priority = word.length
				continue
			}
			if (Regex("^#\\S").containsMatchIn(word)) {
				val wanted = word.substring(1).lowercase()
				val match = groups.firstOrNull { it.name.lowercase() == wanted } ?: groups.firstOrNull { it.name.lowercase().startsWith(wanted) }
				if (match != null) {
					group = match.name
					continue
				}
			}
			words += word
		}
		val clean = words.joinToString(" ").trim()
		if (clean.isEmpty()) return text to ""
		return withTaskIn(text, group, clean, priority) to group
	}
}

package dev.pshell.work

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.work.data.TodoText
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Test

/** Tasks.md as Todos.qml reads and writes it, against the shell's own functions (tools/todo_fixtures.js). */
class TodoTest {
	private val data = parseJson(javaClass.getResource("/todo_parity.json")!!.readText())
	private val sample = data["sample"].str

	private fun compare(name: String, expected: JsonElement?, text: String) {
		val board = TodoText.board(text)
		val groups = expected["groups"].list
		assertEquals("$name groups", groups.map { it["name"].str }, board.groups.map { it.name })
		for ((g, group) in groups.zip(board.groups)) {
			assertEquals("$name ${group.name}", g["line"].long.toInt(), group.line)
			assertEquals("$name ${group.name} open", g["open"].long.toInt(), group.open)
			assertEquals("$name ${group.name} done", g["done"].long.toInt(), group.done)
			assertEquals("$name ${group.name} categories", g["categories"].list.map { it.str }, group.categories)
			assertEquals("$name ${group.name} order", g["order"].list.map { it.str }, group.ordered.map { it.key })
		}
		val tasks = expected["tasks"].list
		assertEquals("$name tasks", tasks.size, board.tasks.size)
		for ((t, task) in tasks.zip(board.tasks)) {
			val what = "$name: ${task.text}"
			assertEquals(what, t["key"].str, task.key)
			assertEquals(what, t["line"].long.toInt(), task.line)
			assertEquals(what, t["lines"].list.map { it.long.toInt() }, task.lines)
			assertEquals(what, t["mark"].str, task.mark)
			assertEquals(what, t["done"].bool, task.done)
			assertEquals(what, t["closed"].bool, task.closed)
			assertEquals(what, t["text"].str, task.text)
			assertEquals(what, t["raw"].str, task.raw)
			assertEquals(what, t["priority"].long.toInt(), task.priority)
			assertEquals(what, t["notes"].list.map { it.str }, task.notes)
			assertEquals(what, t["note"].str, task.note)
			assertEquals(what, t["indent"].long.toInt(), task.indent)
			assertEquals(what, t["group"].str, task.group)
			assertEquals(what, t["section"].str, task.section)
		}
	}

	@Test
	fun parsesLikeTheShell() {
		compare("sample", data["board"], sample)
		assertEquals(data["counts"]["total"].long.toInt() to data["counts"]["done"].long.toInt(), TodoText.counts(sample))
	}

	private fun line(text: String) = TodoText.board(sample).tasks.first { it.text == text }.line

	@Test
	fun editsLikeTheShell() {
		val mine = mapOf(
			"mark" to { TodoText.withMark(sample, line("PayPal Express button"), "/") },
			"cycle-open" to { TodoText.cycled(sample, line("PayPal Express button")) },
			"cycle-progress" to { TodoText.cycled(sample, line("Checkout address validation")) },
			"cycle-done" to { TodoText.cycled(sample, line("Send November invoice") + 1) },
			"toggle" to { TodoText.toggled(sample, line("Call the bank")) },
			"priority-3" to { TodoText.withPriority(sample, line("Ask client about tax display"), 3) },
			"priority-0" to { TodoText.withPriority(sample, line("Checkout address validation"), 0) },
			"add-inbox" to { TodoText.withTaskIn(sample, "Inbox", "Buy stamps", 0) },
			"add-work" to { TodoText.withTaskIn(sample, "Work", "Deploy hotfix", 2) },
			"add-new-group" to { TodoText.withTaskIn(sample, "Garden", "Cut the hedge", 0) },
			"add-empty" to { TodoText.withTaskIn("", "Inbox", "First", 1) },
			"add-no-inbox-heading" to { TodoText.withTaskIn("- [ ] loose\n\n## Work\n- [ ] w\n", "Inbox", "Second", 0) },
			"add-category" to { TodoText.withBlockIn(sample, "Work", listOf("- [ ] Into admin"), "Admin") },
			"add-new-category" to { TodoText.withBlockIn(sample, "Home", listOf("- [ ] Fix the tap"), "Repairs") },
			"delete-with-block" to { TodoText.withoutBlock(sample, line("Ask client about tax display")) },
			"delete-with-note" to { TodoText.withoutBlock(sample, line("Checkout address validation")) },
			"content" to { TodoText.withContent(sample, line("Checkout address validation"), "Checkout: address check", "new note\n\nsecond line") },
			"content-empty" to { TodoText.withContent(sample, line("Checkout address validation"), "Checkout", "") },
			"move" to { TodoText.movedTo(sample, line("PayPal Express button"), "Home", "") },
			"move-category" to { TodoText.movedTo(sample, line("Loose task without a category"), "Work", "Admin") },
		)
		val boards = data["boards"].list.associate { it["name"].str to it["board"] }
		for (edit in data["edits"].list) {
			val name = edit["name"].str
			val result = mine.getValue(name)()
			assertEquals(name, edit["result"].str, result)
			compare(name, boards[name], result)
		}
	}

	@Test
	fun addReadsGroupAndPriority() {
		val (text, group) = TodoText.addTask(sample, "Inbox", "Fix the gate #hom !!")
		assertEquals("Home", group)
		val task = TodoText.board(text).tasks.first { it.text == "Fix the gate" }
		assertEquals("Home", task.group)
		assertEquals(2, task.priority)
		assertEquals(sample to "", TodoText.addTask(sample, "Inbox", "!!! #work"))
	}
}

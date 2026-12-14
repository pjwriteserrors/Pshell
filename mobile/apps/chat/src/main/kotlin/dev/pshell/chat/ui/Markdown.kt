package dev.pshell.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Theme

/** An answer's Markdown, the common part: fenced code, headings, lists, `code`, **bold**, *italic*. */
@Composable
fun Markdown(text: String, modifier: Modifier = Modifier, trailing: String = "", onCopyCode: ((String) -> Unit)? = null) {
	val blocks = remember(text) { blocks(text) }
	val code = SpanStyle(fontFamily = Theme.mono, fontSize = 12.5.sp, background = Theme.colors.surface2)
	SelectionContainer(modifier) {
		Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
			blocks.forEachIndexed { index, block ->
				val last = index == blocks.lastIndex
				when (block) {
					is Block.Code -> androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2)) {
						Text(
							block.text, Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 44.dp),
							color = Theme.colors.fg, style = Theme.text(12.5f).copy(fontFamily = Theme.mono, lineHeight = 1.4.em), softWrap = false,
						)
						if (onCopyCode != null) androidx.compose.foundation.layout.Box(
							Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(4.dp).clip(androidx.compose.foundation.shape.CircleShape)
								.clickable { onCopyCode(block.text) }.padding(8.dp),
						) { dev.pshell.lib.ui.Glyph("content_copy", 16f, Theme.colors.muted) }
					}
					is Block.Item -> Row {
						Text(block.mark, Modifier.width(if (block.mark.length > 2) 24.dp else 16.dp), color = Theme.colors.muted, style = Theme.text(14f).copy(lineHeight = 1.55.em))
						Text(inline(block.text + if (last) trailing else "", code), color = Theme.colors.fg, style = Theme.text(14f).copy(lineHeight = 1.55.em))
					}
					is Block.Heading -> Text(inline(block.text, code), color = Theme.colors.fg, style = Theme.text(15f, 700).copy(lineHeight = 1.4.em))
					is Block.Para -> Text(inline(block.text + if (last) trailing else "", code), color = Theme.colors.fg, style = Theme.text(14f).copy(lineHeight = 1.55.em))
				}
			}
		}
	}
}

@Composable
private fun <T> remember(key: Any, calc: () -> T): T = androidx.compose.runtime.remember(key, calc)

sealed interface Block {
	data class Code(val text: String) : Block
	data class Item(val mark: String, val text: String) : Block
	data class Heading(val text: String) : Block
	data class Para(val text: String) : Block
}

private val numbered = Regex("^\\s*(\\d+)[.)]\\s+(.*)")
private val bullet = Regex("^\\s*[-*•]\\s+(.*)")

fun blocks(text: String): List<Block> {
	val out = mutableListOf<Block>()
	val para = StringBuilder()
	fun flush() {
		if (para.isNotBlank()) out += Block.Para(para.toString().trim())
		para.clear()
	}
	val lines = text.lines()
	var i = 0
	while (i < lines.size) {
		val line = lines[i]
		if (line.trimStart().startsWith("```")) {
			flush()
			val code = StringBuilder()
			i++
			while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
				code.appendLine(lines[i])
				i++
			}
			out += Block.Code(code.toString().trimEnd())
			i++
			continue
		}
		val n = numbered.find(line)
		val b = bullet.find(line)
		when {
			line.isBlank() -> flush()
			line.trimStart().startsWith("#") -> {
				flush()
				out += Block.Heading(line.trimStart().trimStart('#').trim())
			}
			n != null -> {
				flush()
				out += Block.Item("${n.groupValues[1]}.", n.groupValues[2])
			}
			b != null -> {
				flush()
				out += Block.Item("•", b.groupValues[1])
			}
			else -> {
				if (para.isNotEmpty()) para.append('\n')
				para.append(line)
			}
		}
		i++
	}
	flush()
	return out
}

private val inlinePattern = Regex("`([^`]+)`|\\*\\*([^*]+)\\*\\*|(?<![*\\w])\\*([^*\\s][^*]*)\\*(?!\\w)")

fun inline(text: String, code: SpanStyle): AnnotatedString = buildAnnotatedString {
	var at = 0
	for (match in inlinePattern.findAll(text)) {
		append(text.substring(at, match.range.first))
		when {
			match.groupValues[1].isNotEmpty() -> withStyle(code) { append(match.groupValues[1]) }
			match.groupValues[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(match.groupValues[2]) }
			else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(match.groupValues[3]) }
		}
		at = match.range.last + 1
	}
	append(text.substring(at))
}

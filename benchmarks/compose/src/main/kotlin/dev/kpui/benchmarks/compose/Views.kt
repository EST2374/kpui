package dev.kpui.benchmarks.compose

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.kpui.benchmarks.LINE_HEIGHT
import dev.kpui.benchmarks.LIST_HEADER_HEIGHT
import dev.kpui.benchmarks.ROW_HEIGHT
import dev.kpui.benchmarks.Token
import dev.kpui.benchmarks.codeLine
import dev.kpui.benchmarks.feedPost

// The views of :benchmarks (Views.kt there) written the way a Compose developer would write the
// same tree: same sizes, colours and texts, foundation only (no Material), so both sides draw
// the same picture. The runner opens the scene at a density of 1, so a dp is a pixel.

private val Ink = Color(0xFF1F2328)
private val Muted = Color(0xFF656D76)
private val Hairline = Color(0xFFD0D7DE)
private val Hover = Color(0xFFEAEEF2)

/**
 * Counts how often the composable of a row or a line ran, the twin of the `views` column:
 * kpui counts rendered views, Compose recomposes functions.
 */
object Recompositions {
    /** Runs since the program started; the runner reads the difference around a frame. */
    var count = 0L
}

/** The state of one row of [BigList]; assigning [revision] is the "small change". */
class RowModel(val index: Int) {
    /** Shown in the row. */
    var revision by mutableIntStateOf(0)
}

/** A row as `RowView` draws it: three texts and a hover background. */
@Composable
fun ListRow(model: RowModel, style: TextStyle) {
    Recompositions.count++
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().height(ROW_HEIGHT.dp)
            .hoverable(interactions)
            .background(if (hovered) Hover else Color.Transparent)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText("#${model.index}", Modifier.width(64.dp), style = style.copy(color = Muted))
        BasicText("Row ${model.index} of the list", Modifier.weight(1f), style = style)
        BasicText("rev ${model.revision}", style = style.copy(color = Muted))
    }
}

/**
 * The twin of `BigListView`. With a [ScrollState] it is the same tree as kpui's: a plain,
 * non-virtualised column in a scroll container with every row composed, so the comparison is of
 * frameworks, not of list strategies. With a [LazyListState] it is a `LazyColumn`, which is what
 * a Compose developer would write for 10 000 rows.
 */
@Composable
fun BigList(rows: List<RowModel>, scroll: ScrollableState) {
    val style = remember { TextStyle(color = Ink, fontSize = 13.sp) }
    Column(Modifier.fillMaxSize().background(Color.White)) {
        Row(
            Modifier.fillMaxWidth().height(LIST_HEADER_HEIGHT.dp)
                .drawBehind {
                    val y = size.height - 0.5f
                    drawLine(Hairline, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText("${rows.size} rows", style = style.copy(fontWeight = FontWeight.SemiBold))
        }
        when (scroll) {
            is LazyListState -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll) {
                items(rows.size) { ListRow(rows[it], style) }
            }
            is ScrollState -> Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)) {
                for (row in rows) ListRow(row, style)
            }
            else -> error("No list for ${scroll::class.simpleName}")
        }
    }
}

/**
 * The twin of `EditorView`: a lazy list of [LINE_HEIGHT]-tall lines in a monospace font, each a
 * row of coloured tokens behind a line-number gutter, as kpui's `uniformList` lays them out.
 */
@Composable
fun Editor(lineCount: Int, columns: Int, state: LazyListState) {
    val style = remember { TextStyle(color = Ink, fontSize = 13.sp, fontFamily = FontFamily.Monospace) }
    val gutter = remember { style.copy(color = Muted) }
    // Styles are made once per token, not in every composition: kinder to Compose than a
    // `copy` per text, which is what a quick port would do.
    val lines = remember(lineCount, columns) {
        List(lineCount) { line -> codeLine(line, columns).map { StyledToken(it, style.copy(color = Color(it.color.argb))) } }
    }
    Box(Modifier.fillMaxSize().background(Color.White)) {
        LazyColumn(Modifier.fillMaxSize(), state = state) {
            items(lines.size) { index ->
                Recompositions.count++
                Row(Modifier.height(LINE_HEIGHT.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText((index + 1).toString().padStart(5), Modifier.width(56.dp), style = gutter)
                    for (token in lines[index]) BasicText(token.token.text, style = token.style, softWrap = false, maxLines = 1)
                }
            }
        }
    }
}

private class StyledToken(val token: Token, val style: TextStyle)

/**
 * The twin of `FeedView`: [count] posts of mixed heights in a `LazyColumn`, each its author and
 * a wrapped body, with a hover background and a hairline below.
 */
@Composable
fun Feed(count: Int, state: LazyListState) {
    val style = remember { TextStyle(color = Ink, fontSize = 13.sp) }
    val author = remember { style.copy(fontWeight = FontWeight.SemiBold) }
    Box(Modifier.fillMaxSize().background(Color.White)) {
        LazyColumn(Modifier.fillMaxSize(), state = state) {
            items(count) { index ->
                Recompositions.count++
                val post = remember(index) { feedPost(index) }
                val interactions = remember { MutableInteractionSource() }
                val hovered by interactions.collectIsHoveredAsState()
                Column(
                    Modifier.fillMaxWidth()
                        .hoverable(interactions)
                        .background(if (hovered) Hover else Color.Transparent)
                        .drawBehind {
                            val y = size.height - 0.5f
                            drawLine(Hairline, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    BasicText(post.author, style = author)
                    Spacer(Modifier.height(2.dp))
                    BasicText(post.body, style = style)
                }
            }
        }
    }
}

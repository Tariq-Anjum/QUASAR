package dev.localnotes.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.localnotes.core.content.Markdown
import dev.localnotes.core.content.MdBlock
import dev.localnotes.core.content.MdSpan

/** Shows Markdown text formatted, the way it will read. */
@Composable
fun MarkdownView(text: String, modifier: Modifier = Modifier, onToggleTask: ((index: Int) -> Unit)? = null) {
    val blocks = Markdown.parse(text)
    var taskIndex = 0
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            when (b) {
                is MdBlock.Heading -> Text(spans(b.spans), style = when (b.level) {
                    1 -> MaterialTheme.typography.headlineSmall
                    2 -> MaterialTheme.typography.titleLarge
                    else -> MaterialTheme.typography.titleMedium
                }, fontWeight = FontWeight.SemiBold)
                is MdBlock.Paragraph -> Text(spans(b.spans), style = MaterialTheme.typography.bodyLarge)
                is MdBlock.Bullet -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
                    Text("•  "); Text(spans(b.spans), style = MaterialTheme.typography.bodyLarge)
                }
                is MdBlock.Numbered -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
                    Text("${b.number}.  "); Text(spans(b.spans), style = MaterialTheme.typography.bodyLarge)
                }
                is MdBlock.Task -> {
                    val i = taskIndex++
                    Row(Modifier.padding(start = (b.indent * 16).dp)) {
                        androidx.compose.material3.Checkbox(checked = b.done, modifier = Modifier.semantics { contentDescription = "Task ${i + 1}" }, onCheckedChange = onToggleTask?.let { f -> { _: Boolean -> f(i) } })
                        Text(spans(b.spans), style = MaterialTheme.typography.bodyLarge,
                            textDecoration = if (b.done) TextDecoration.LineThrough else null,
                            modifier = Modifier.padding(top = 12.dp))
                    }
                }
                is MdBlock.Quote -> Row {
                    Text(" ", Modifier.width(4.dp).background(MaterialTheme.colorScheme.primary))
                    Text(spans(b.spans), Modifier.padding(start = 12.dp), fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is MdBlock.Code -> Text(b.text, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                        .horizontalScroll(rememberScrollState()).padding(12.dp))
                is MdBlock.Table -> Column(Modifier.horizontalScroll(rememberScrollState())) {
                    Row { b.header.forEach { Text(spans(it), Modifier.width(120.dp).padding(4.dp), fontWeight = FontWeight.Bold) } }
                    HorizontalDivider()
                    b.rows.forEach { r -> Row { r.forEach { Text(spans(it), Modifier.width(120.dp).padding(4.dp)) } } }
                }
                MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 8.dp))
            }
        }
    }
}

fun spans(list: List<MdSpan>): AnnotatedString = buildAnnotatedString {
    list.forEach { s ->
        val style = SpanStyle(
            fontWeight = if (s.bold) FontWeight.Bold else null,
            fontStyle = if (s.italic) FontStyle.Italic else null,
            fontFamily = if (s.code) FontFamily.Monospace else null,
            textDecoration = if (s.strike) TextDecoration.LineThrough else null,
        )
        if (s.url != null) {
            withLink(LinkAnnotation.Url(s.url, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)))) {
                withStyle(style) { append(s.text) }
            }
        } else withStyle(style) { append(s.text) }
    }
}

package it.brancatelli.imagobook.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.commonmark.node.*
import org.commonmark.parser.Parser

private val parser = Parser.builder().build()

// Render Markdown as native text. Never interpret HTML or fetch a Markdown image.
fun markdown(source: String, color: Color, preview: Boolean): AnnotatedString = buildAnnotatedString {
    fun render(node: Node, depth: Int, linked: Boolean) {
        if (depth > 64) return
        val before = length
        val style = when (node) {
            is org.commonmark.node.Text -> { append(node.literal); return }
            is Code -> { withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(node.literal) }; return }
            is SoftLineBreak, is HardLineBreak -> { append('\n'); return }
            is HtmlInline -> { append(node.literal); return }
            is HtmlBlock -> { append(node.literal); return }
            is FencedCodeBlock -> { withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(node.literal) }; return }
            is IndentedCodeBlock -> { withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(node.literal) }; return }
            is StrongEmphasis, is Heading -> SpanStyle(fontWeight = FontWeight.Bold)
            is Emphasis -> SpanStyle(fontStyle = FontStyle.Italic)
            is ListItem -> { append("• "); null }
            else -> null
        }
        val url = if (preview || linked) null else when (node) {
            is Link -> mediaUrl(node.destination)
            is Image -> mediaUrl(node.destination)
            else -> null
        }
        var child = node.firstChild
        while (child != null) {
            render(child, depth + 1, linked || url != null)
            child = child.next
        }
        if (node is Image && length == before) append(node.destination)
        if (length > before) {
            if (style != null) addStyle(style, before, length)
            if (url != null) addLink(LinkAnnotation.Url(url,
                TextLinkStyles(style = SpanStyle(color = color, textDecoration = TextDecoration.Underline))), before, length)
        }
        if (node is Block && node.next != null && length > 0 && node !is FencedCodeBlock && node !is IndentedCodeBlock) append('\n')
    }
    render(parser.parse(source), 0, false)
}

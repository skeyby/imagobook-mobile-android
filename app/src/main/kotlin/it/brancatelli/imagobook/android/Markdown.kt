package it.brancatelli.imagobook.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import java.net.URI
import java.net.URISyntaxException
import java.util.BitSet
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.commonmark.node.*
import org.commonmark.node.Paragraph
import org.commonmark.parser.Parser

private val parser = Parser.builder().build()

// Only explicit contacts, never a URL authority, dial sequences or control characters.
private val phone = Regex("""\+?[0-9() .-]+""")
private val mailbox = Regex("""[^@\s/:,?]+@[^@\s/:,?]+""")

internal fun contactUrl(raw: String): String? {
    val scheme = raw.substringBefore(':').lowercase()
    if (scheme != "tel" && scheme != "mailto") return null
    val uri = try { URI(raw) } catch (_: URISyntaxException) { return null }
    if (!uri.isOpaque || uri.rawFragment != null) return null
    val value = uri.schemeSpecificPart
    if (value.any { it.isISOControl() }) return null
    if (scheme == "tel") {
        if (!phone.matches(value) || value.none { it in '0'..'9' }) return null
    } else if (!value.substringBefore('?').split(',').all { mailbox.matches(it) }) return null
    return "$scheme:${uri.rawSchemeSpecificPart}"
}

// Let a link read like the surrounding text while keeping touch and keyboard feedback.
fun inlineLinkStyles(color: Color) = TextLinkStyles(
    style = SpanStyle(color = color, textDecoration = TextDecoration.None),
    pressedStyle = SpanStyle(background = color.copy(alpha = .16f)),
    focusedStyle = SpanStyle(background = color.copy(alpha = .12f)),
    hoveredStyle = SpanStyle(background = color.copy(alpha = .08f))
)

// Render Markdown as native text. Never interpret HTML or fetch a Markdown image.
fun markdown(source: String, color: Color, preview: Boolean, baseUri: String? = null,
             navigate: (SocialLink) -> Unit): AnnotatedString = buildAnnotatedString {
    val base = mediaUrl(baseUri)?.toHttpUrlOrNull()
    fun resolve(raw: String) = raw.toHttpUrlOrNull() ?: base?.resolve(raw)
    val excluded = BitSet()
    val authored = mutableMapOf<IntRange, String>()
    val styles = inlineLinkStyles(color)
    fun render(node: Node, depth: Int, linked: Boolean) {
        if (depth > 64) return
        val before = length
        val style = when (node) {
            is org.commonmark.node.Text -> { append(node.literal); return }
            is Code -> { append(node.literal); SpanStyle(fontFamily = FontFamily.Monospace) }
            is SoftLineBreak, is HardLineBreak -> { append('\n'); return }
            is HtmlInline -> { append(node.literal); return }
            is HtmlBlock -> { append(node.literal); return }
            is FencedCodeBlock -> { append(node.literal); SpanStyle(fontFamily = FontFamily.Monospace) }
            is IndentedCodeBlock -> { append(node.literal); SpanStyle(fontFamily = FontFamily.Monospace) }
            is StrongEmphasis, is Heading -> SpanStyle(fontWeight = FontWeight.Bold)
            is Emphasis -> SpanStyle(fontStyle = FontStyle.Italic)
            is ListItem -> { append("• "); null }
            else -> null
        }
        val destination = when (node) {
            is Link -> node.destination
            is Image -> node.destination
            else -> null
        }
        var child = node.firstChild
        while (child != null) {
            render(child, depth + 1, linked || destination != null)
            child = child.next
        }
        if (node is Image && length == before) append(node.destination)
        if (length > before) {
            if (style != null) addStyle(style, before, length)
            if (node is Code || node is FencedCodeBlock || node is IndentedCodeBlock || node is Image)
                excluded.set(before, length)
            if (!linked && destination != null) authored[before until length] = destination
        }
        if (node is Block && node.next != null && length > 0 && node !is FencedCodeBlock && node !is IndentedCodeBlock) {
            append('\n')
            if (node is Paragraph && node.parent is Document && node.next is Paragraph) append('\n')
        }
    }
    render(parser.parse(source), 0, false)
    val plain = toAnnotatedString().text
    val linked = BitSet()
    for (range in authored.keys) linked.set(range.first, range.last + 1)
    for ((range, link) in socialLinks(plain)) {
        if (excluded.nextSetBit(range.first) in range) continue
        if (linked.nextSetBit(range.first) in range) {
            // Only a Markdown link labelled with exactly one hashtag can become an internal link.
            val url = authored[range]?.let(::resolve) ?: continue
            if (link !is SocialLink.Tag || url.username.isNotEmpty() || url.password.isNotEmpty()) continue
            authored.remove(range)
        }
        addLink(LinkAnnotation.Clickable(plain.substring(range), styles) { navigate(link) }, range.first, range.last + 1)
    }
    if (!preview) for ((range, raw) in authored) {
        val url = contactUrl(raw) ?: mediaUrl(resolve(raw)?.toString()) ?: continue
        addLink(LinkAnnotation.Url(url, styles), range.first, range.last + 1)
    }
}

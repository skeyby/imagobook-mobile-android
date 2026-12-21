package it.brancatelli.imagobook.android

sealed interface SocialLink {
    data class Mention(val username: String, val domain: String) : SocialLink {
        val handle get() = "@$username@$domain"
        fun matches(user: String, host: String) =
            username.lowercase() == user.lowercase() && domain.lowercase() == host.lowercase()
    }

    data class Tag(val name: String) : SocialLink {
        init { require(name == name.lowercase() && tagName.matches(name)) }
        val title get() = "#$name"
    }
}

private const val TAG = """[\p{L}\p{N}_]{1,100}"""
private val tagName = Regex(TAG)
private const val LABEL = """[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"""
private val socialPattern = Regex(
    """(?<![\p{L}\p{M}\p{N}_@/+.-])@([\p{L}\p{N}_][\p{L}\p{M}\p{N}_.-]*)@($LABEL(?:\.$LABEL)*)""" +
        """(?![\p{L}\p{M}\p{N}_@/-]|\.+[\p{L}\p{M}\p{N}_@-]|:[0-9])""" +
        """|(?<![\p{L}\p{M}\p{N}_/#&;])#($TAG)(?![\p{L}\p{M}\p{N}_])"""
)
private val webAddress = Regex("""(?i)(?:https?://|www\.|(?<![\p{L}\p{N}.-])[\p{L}\p{N}.-]+\.[a-z]{2,}[/#?])[^\s<>]*""")

// Work in UTF-16 offsets of the rendered text, including handles split by Markdown emphasis.
fun socialLinks(text: String): Sequence<Pair<IntRange, SocialLink>> = sequence {
    val urls = webAddress.findAll(text).iterator()
    var url = if (urls.hasNext()) urls.next() else null
    for (match in socialPattern.findAll(text)) {
        while (url != null && url.range.last < match.range.first) url = if (urls.hasNext()) urls.next() else null
        if (url != null && url.range.first <= match.range.last) continue
        val tag = match.groups[3]?.value?.lowercase()
        val link = when {
            tag == null -> SocialLink.Mention(match.groupValues[1], match.groupValues[2])
            tagName.matches(tag) -> SocialLink.Tag(tag)
            else -> continue
        }
        yield(match.range to link)
    }
}

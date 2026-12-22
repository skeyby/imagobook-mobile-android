package it.brancatelli.imagobook.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

@Composable
fun Avatar(author: Author, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(LocalContentColor.current.copy(alpha = .08f)),
        contentAlignment = Alignment.Center) {
        Text(author.name.take(1), style = if (size >= 80.dp) MaterialTheme.typography.headlineLarge
            else MaterialTheme.typography.titleMedium)
        author.avatar?.let {
            AsyncImage(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
fun CommentRow(row: ReplyRow, onProfile: (Author) -> Unit, navigate: (SocialLink) -> Unit) {
    val item = row.comment
    Column(Modifier.fillMaxWidth().padding(start = (16 * row.depth.coerceAtMost(3)).dp)
        .background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (row.missingParent) Text(stringResource(R.string.parent_missing),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.clickable { onProfile(item.author) }.heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Avatar(item.author, 32.dp)
            Text(item.author.name, style = MaterialTheme.typography.titleSmall)
        }
        if (item.content.isNotBlank()) SelectionContainer { RichText(item.content, navigate, baseUri = item.uri) }
        if (item.edited) Text(stringResource(R.string.edited), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        AttachmentLinks(item.attachments)
    }
}

@Composable
fun AttachmentLinks(items: List<Media>) {
    val color = LocalContentColor.current
    items.forEach { media ->
        val label = media.alt ?: stringResource(R.string.open_attachment, media.mime)
        val url = mediaUrl(media.url)
        Text(buildAnnotatedString {
            if (url != null) withLink(LinkAnnotation.Url(url, inlineLinkStyles(color))) { append(label) }
            else append(stringResource(R.string.media_failed))
        }, Modifier.padding(12.dp), color = color)
    }
}

@Composable
fun ReactionFeedback(reaction: Reaction, verify: () -> Unit) {
    if (reaction.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    else reaction.issue?.let { issue ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val message = stringResource(when (issue) {
                LikeIssue.REJECTED -> when (reaction.status) {
                    403 -> R.string.like_forbidden
                    404 -> R.string.unavailable
                    else -> R.string.like_rejected
                }
                LikeIssue.UNCERTAIN -> R.string.like_unknown
                LikeIssue.RELOAD -> R.string.like_refresh
            })
            Text(httpMessage(message, reaction.status), Modifier.weight(1f),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = verify) { Text(stringResource(R.string.verify_like)) }
        }
    }
}

@Composable
fun RichText(source: String, navigate: (SocialLink) -> Unit, modifier: Modifier = Modifier,
             small: Boolean = false, preview: Boolean = false, baseUri: String? = null) {
    val color = LocalContentColor.current
    val currentNavigate by rememberUpdatedState(navigate)
    val text = remember(source, color, preview, baseUri) { markdown(source, color, preview, baseUri) { currentNavigate(it) } }
    Text(text, modifier, style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        maxLines = if (preview) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
}

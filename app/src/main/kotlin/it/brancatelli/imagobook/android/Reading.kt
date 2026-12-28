package it.brancatelli.imagobook.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil3.compose.AsyncImage

internal fun readingIntent(raw: String): Intent? {
    val url = contactUrl(raw) ?: mediaUrl(raw) ?: return null
    val uri = url.toUri()
    val action = when (uri.scheme) {
        "mailto" -> Intent.ACTION_SENDTO
        "tel" -> Intent.ACTION_DIAL
        "https" -> Intent.ACTION_VIEW
        else -> return null
    }
    return Intent(action, uri)
}

@Composable
internal fun rememberReadingLinks(): UriHandler {
    val context = LocalContext.current
    return remember(context) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val intent = readingIntent(uri) ?: return
                try {
                    context.startActivity(intent)
                    return
                } catch (_: ActivityNotFoundException) {
                    // A tablet may not have a dialler or mail app.
                } catch (_: SecurityException) {
                    // The device may restrict external activities.
                }
                Toast.makeText(context, R.string.link_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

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
internal fun CommentRow(
    row: ReplyRow, model: ImagoModel, post: Post, videos: FeedVideos,
    active: Boolean, fullscreen: Boolean, onFullscreen: (Boolean) -> Unit
) {
    val item = row.comment
    if (item.hidden) {
        Text(stringResource(R.string.hidden_comment), Modifier.testTag(row.key)
            .padding(start = (16 + 12 * row.depth.coerceAtMost(3)).dp, top = 12.dp, bottom = 12.dp),
            color = LocalContentColor.current.copy(alpha = .65f), style = MaterialTheme.typography.bodySmall)
        return
    }
    val level = row.depth.coerceAtMost(3)
    val line = LocalContentColor.current.copy(alpha = .1f)
    val secondary = LocalContentColor.current.copy(alpha = .65f)
    val reply = stringResource(if (row.depth == 0) R.string.comment else R.string.reply_level, row.depth)
    Column(Modifier.testTag(row.key).fillMaxWidth().padding(horizontal = 16.dp)
        .semantics { isTraversalGroup = true }
        .drawBehind {
            if (level > 0) {
                val inset = (12 * (level - 1)).dp.toPx() + .5f
                val x = if (layoutDirection == LayoutDirection.Ltr) inset else size.width - inset
                drawLine(line, Offset(x, 12.dp.toPx()), Offset(x, size.height - 12.dp.toPx()), 1f)
            }
        }.padding(start = (12 * level).dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (row.missingParent || row.depth > 3) {
            val label = row.parentName?.let { stringResource(R.string.parent_author, it) }
                ?: stringResource(R.string.parent_missing)
            Text(label, Modifier.padding(top = 12.dp), color = secondary, style = MaterialTheme.typography.labelSmall)
        }
        if (item.author.deleted) Text(stringResource(R.string.deleted_author), style = MaterialTheme.typography.bodySmall)
        else {
            val open = stringResource(R.string.open_comment_author, item.author.name)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(role = Role.Button) { model.profile(item.author) }
                    .heightIn(min = 44.dp).clearAndSetSemantics { contentDescription = open; stateDescription = reply },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Avatar(item.author, 24.dp)
                    Text(item.author.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }
                CommentActions(model, post, item)
            }
        }
        if (item.content.isNotBlank()) SelectionContainer { RichText(item.content, model::navigate, baseUri = item.uri) }
        if (item.edited) Text(stringResource(R.string.edited), style = MaterialTheme.typography.labelSmall, color = secondary)
        val (visuals, files) = remember(item.attachments) { item.attachments.partition { it.visual } }
        if (visuals.isNotEmpty()) {
            val pager = rememberPagerState { visuals.size }
            val shape = RoundedCornerShape(4.dp)
            MediaCarousel(visuals, pager, row.key, videos, active, fullscreen, onFullscreen,
                Modifier.fillMaxWidth().clip(shape).border(Dp.Hairline, LocalContentColor.current.copy(alpha = .2f), shape)) {
                if (visuals.size > 1) CarouselPages(pager, visuals.any { it.video },
                    Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
        }
        AttachmentLinks(files)
    }
}

@Composable
fun AttachmentLinks(items: List<Media>, modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    val linkColor = MaterialTheme.colorScheme.primary
    items.forEach { media ->
        val label = media.alt ?: stringResource(R.string.open_attachment, media.mime)
        val url = mediaUrl(media.url)
        Row(modifier.heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.paperclip), null, Modifier.size(16.dp))
            Text(buildAnnotatedString {
                if (url != null) withLink(LinkAnnotation.Url(url, inlineLinkStyles(linkColor))) { append(label) }
                else append(stringResource(R.string.attachment_unavailable))
            }, style = MaterialTheme.typography.bodySmall, color = color)
        }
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
             small: Boolean = false, preview: Boolean = false, baseUri: String? = null,
             actionLabel: Boolean = false) {
    val color = MaterialTheme.colorScheme.primary
    val currentNavigate by rememberUpdatedState(navigate)
    val text = remember(source, color, preview, baseUri) { markdown(source, color, preview, baseUri) { currentNavigate(it) } }
    Text(text, modifier, color = if (actionLabel) color else LocalContentColor.current,
        style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        maxLines = if (preview) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
}

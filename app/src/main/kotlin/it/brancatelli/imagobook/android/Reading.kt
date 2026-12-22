package it.brancatelli.imagobook.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.PagerState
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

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
    row: ReplyRow, onProfile: (Author) -> Unit, navigate: (SocialLink) -> Unit, videos: FeedVideos,
    active: Boolean, fullscreen: Boolean, onFullscreen: (Boolean) -> Unit
) {
    val item = row.comment
    val level = row.depth.coerceAtMost(3)
    val line = LocalContentColor.current.copy(alpha = .1f)
    val secondary = LocalContentColor.current.copy(alpha = .65f)
    val reply = stringResource(if (row.depth == 0) R.string.comment else R.string.reply_level, row.depth)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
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
        val open = stringResource(R.string.open_comment_author, item.author.name)
        Row(Modifier.clickable(role = Role.Button) { onProfile(item.author) }
            .heightIn(min = 44.dp).clearAndSetSemantics { contentDescription = open; stateDescription = reply },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Avatar(item.author, 24.dp)
            Text(item.author.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
        }
        if (item.content.isNotBlank()) SelectionContainer { RichText(item.content, navigate, baseUri = item.uri) }
        if (item.edited) Text(stringResource(R.string.edited), style = MaterialTheme.typography.labelSmall, color = secondary)
        val (visuals, files) = remember(item.attachments) { item.attachments.partition { it.visual } }
        if (visuals.isNotEmpty()) {
            val pager = rememberPagerState { visuals.size }
            val shape = RoundedCornerShape(4.dp)
            MediaCarousel(visuals, pager, row.key, videos, active, fullscreen, onFullscreen,
                Modifier.fillMaxWidth().clip(shape).border(Dp.Hairline, LocalContentColor.current.copy(alpha = .2f), shape)) {
                if (visuals.size > 1) CommentPages(pager, visuals.any { it.video },
                    Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
        }
        AttachmentLinks(files)
    }
}

@Composable
private fun CommentPages(pager: PagerState, mixed: Boolean, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val count = pager.pageCount
    val current = pager.currentPage
    val label = stringResource(if (mixed) R.string.attachment_position else R.string.photo_position,
        current + 1, count)
    @Composable
    fun Arrow(next: Boolean) {
        val destination = current + if (next) 1 else -1
        val enabled = destination in 0 until count
        val action = when {
            mixed && next -> R.string.next_attachment
            mixed -> R.string.previous_attachment
            next -> R.string.next_photo
            else -> R.string.previous_photo
        }
        IconButton(onClick = { scope.launch { pager.animateScrollToPage(destination) } }, enabled = enabled) {
            Icon(painterResource(R.drawable.chevron_back), stringResource(action),
                Modifier.size(18.dp).rotate(if (next) 180f else 0f),
                tint = Color.White.copy(alpha = if (enabled) 1f else .38f))
        }
    }
    Row(modifier.clip(CircleShape).background(Color.Black.copy(alpha = .65f)),
        verticalAlignment = Alignment.CenterVertically) {
        Arrow(next = false)
        Text(stringResource(R.string.position, current + 1, count),
            Modifier.clearAndSetSemantics { contentDescription = label },
            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Arrow(next = true)
    }
}

@Composable
fun AttachmentLinks(items: List<Media>, modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    items.forEach { media ->
        val label = media.alt ?: stringResource(R.string.open_attachment, media.mime)
        val url = mediaUrl(media.url)
        Row(modifier.heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.paperclip), null, Modifier.size(16.dp))
            Text(buildAnnotatedString {
                if (url != null) withLink(LinkAnnotation.Url(url, inlineLinkStyles(color))) { append(label) }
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
             small: Boolean = false, preview: Boolean = false, baseUri: String? = null) {
    val color = LocalContentColor.current
    val currentNavigate by rememberUpdatedState(navigate)
    val text = remember(source, color, preview, baseUri) { markdown(source, color, preview, baseUri) { currentNavigate(it) } }
    Text(text, modifier, style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        maxLines = if (preview) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
}

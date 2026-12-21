package it.brancatelli.imagobook.android

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

@Composable
fun NavigationBar(state: Screen, back: () -> Unit, refresh: () -> Unit) {
    val context = LocalContext.current
    val profile = state.profile
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) {
            Icon(painterResource(R.drawable.arrow), stringResource(R.string.back), Modifier.rotate(180f))
        }
        Text(profile?.author?.name ?: stringResource(if (state.detail != null) R.string.detail else R.string.profile),
            modifier = Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (profile != null) {
            IconButton(onClick = {
                val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, profile.handle)
                context.startActivity(Intent.createChooser(intent, null))
            }) { Icon(painterResource(R.drawable.share), stringResource(R.string.share_profile)) }
            IconButton(onClick = refresh, enabled = !state.loading) {
                Icon(painterResource(R.drawable.refresh), stringResource(R.string.refresh))
            }
        }
    }
}

@Composable
fun Avatar(author: Author, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        Text(author.name.take(1), style = MaterialTheme.typography.titleMedium)
        author.avatar?.let {
            AsyncImage(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
fun ProfileHeader(profile: Profile) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Avatar(profile.author, 84.dp)
        SelectionContainer { Text(profile.handle, style = MaterialTheme.typography.titleSmall) }
        profile.author.type?.takeUnless { it == "person" }?.let {
            Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        }
        profile.biography?.let { SelectionContainer { RichText(it) } }
    }
}

@Composable
fun CommentRow(row: ReplyRow, onProfile: (Author) -> Unit) {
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
        if (item.content.isNotBlank()) SelectionContainer { RichText(item.content) }
        AttachmentLinks(item.attachments)
    }
}

@Composable
fun AttachmentLinks(items: List<Media>) {
    val color = MaterialTheme.colorScheme.primary
    items.forEach { media ->
        val label = media.alt ?: stringResource(R.string.open_attachment, media.mime)
        val url = mediaUrl(media.url)
        Text(buildAnnotatedString {
            if (url != null) withLink(LinkAnnotation.Url(url)) { append(label) }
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
fun RichText(source: String, modifier: Modifier = Modifier, small: Boolean = false, preview: Boolean = false) {
    val color = MaterialTheme.colorScheme.primary
    val text = remember(source, color, preview) { markdown(source, color, preview) }
    Text(text, modifier, style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        maxLines = if (preview) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
}

package it.brancatelli.imagobook.android

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun CircleFrame(diameter: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val fill = remember(dark) {
        Brush.verticalGradient(if (dark) listOf(Color(0xff3d3d3d), Color(0xff2b2b2b))
            else listOf(Color(0xffebebeb), Color(0xffd9d9d9)))
    }
    val edge = (if (dark) Color.White else Color.Black).copy(alpha = .2f)
    Box(Modifier.size(diameter).clip(CircleShape).background(fill).border(Dp.Hairline, edge, CircleShape)
        .then(modifier), contentAlignment = Alignment.Center) { content() }
}

@Composable
fun NavigationBar(state: Screen, back: () -> Unit, account: @Composable () -> Unit) {
    val tag = state.social as? SocialLink.Tag
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = back),
            contentAlignment = Alignment.Center) {
            CircleFrame(44.dp) { Icon(painterResource(R.drawable.chevron_back), stringResource(R.string.back)) }
        }
        Text(tag?.title ?: state.profile?.author?.name ?: stringResource(if (state.detail != null) R.string.detail else R.string.profile),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
            textAlign = TextAlign.Center, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        account()
    }
}

@Composable
fun AccountMenu(state: Screen, model: ImagoModel, expanded: Boolean, show: (Boolean) -> Unit, refresh: () -> Unit) {
    val account = state.account
    val label = stringResource(R.string.account)
    Box {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { show(true) }
            .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            CircleFrame(44.dp) {
                if (account == null) Text("⋮") else Avatar(account, 44.dp)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { show(false) }) {
            DropdownMenuItem(
                text = { Text(account?.name ?: stringResource(R.string.account_missing),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
                leadingIcon = { account?.let { Avatar(it, 32.dp) } },
                enabled = account != null,
                onClick = { show(false); account?.let(model::profile) }
            )
            HorizontalDivider()
            if (state.detail == null) DropdownMenuItem(text = { Text(stringResource(R.string.refresh)) },
                onClick = { show(false); refresh() }, enabled = !state.loading)
            DropdownMenuItem(text = { Text(stringResource(R.string.logout)) }, onClick = { model.disconnect() })
        }
    }
}

@Composable
fun ProfileHeader(profile: Profile?, tag: SocialLink.Tag?, target: FollowTarget?, model: ImagoModel) {
    val title = tag?.title ?: profile?.handle ?: return
    val follow = target?.let(model::followState)
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom) {
            // Reserve the left slot on one's own profile to keep the portrait centered.
            if (target == null) Spacer(Modifier.size(52.dp))
            else FollowButton(title, target, follow) { model.follow(target, it) }
            CircleFrame(88.dp) {
                if (profile != null) Avatar(profile.author, 88.dp)
                else Icon(painterResource(R.drawable.hashtag), null)
            }
            CircleFrame(52.dp, Modifier.clickable(role = Role.Button) {
                val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, title)
                context.startActivity(Intent.createChooser(intent, null))
            }) {
                Icon(painterResource(R.drawable.share), stringResource(if (tag == null) R.string.share_profile else R.string.share_tag))
            }
        }
        follow?.issue?.let {
            val reason = when (it) {
                FollowIssue.READ -> R.string.follow_read_error
                FollowIssue.CHANGED -> R.string.follow_changed
                FollowIssue.UNCONFIRMED -> R.string.follow_unknown
                FollowIssue.UNAVAILABLE -> R.string.follow_unavailable
                FollowIssue.REFUSED -> R.string.follow_refused
            }
            Text(httpMessage(stringResource(reason), follow.httpStatus), style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center)
        }
        if (profile != null) {
            SelectionContainer {
                Text(profile.handle, color = LocalContentColor.current.copy(alpha = .65f),
                    fontSize = 15.sp, textAlign = TextAlign.Center)
            }
            profile.author.type?.takeUnless { it == "person" }?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            profile.biography?.let {
                SelectionContainer { RichText(it, model::navigate, Modifier.fillMaxWidth(), small = true) }
            }
        }
    }
}

@Composable
private fun FollowButton(title: String, target: FollowTarget, state: FollowState?, perform: (FollowStatus?) -> Unit) {
    val status = state?.status
    var confirm by remember(target, status) { mutableStateOf(false) }
    val pending = status == FollowStatus.PENDING
    val unavailable = state?.issue == FollowIssue.UNAVAILABLE
    val busy = state == null || state.busy
    val (icon, label) = when {
        unavailable -> R.drawable.follow_add to R.string.follow_disabled
        status == null -> R.drawable.refresh to R.string.check_follow
        pending -> R.drawable.follow_pending to R.string.follow_pending
        status == FollowStatus.ACCEPTED -> R.drawable.follow_check to R.string.unfollow
        target is FollowTarget.Person -> R.drawable.follow_person to R.string.follow
        else -> R.drawable.follow_add to R.string.follow
    }
    CircleFrame(52.dp, Modifier.clickable(enabled = !busy && !unavailable, role = Role.Button) {
        if (status == null || status == FollowStatus.NONE) perform(status)
        else confirm = true
    }) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        else Icon(painterResource(icon), stringResource(label),
            tint = LocalContentColor.current.copy(alpha = if (unavailable) .4f else 1f))
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(if (pending) R.string.withdraw_prompt else R.string.unfollow_prompt, title)) },
        confirmButton = {
            TextButton(onClick = { confirm = false; perform(status) }) {
                Text(stringResource(if (pending) R.string.withdraw else R.string.unfollow), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel_follow)) } }
    )
}

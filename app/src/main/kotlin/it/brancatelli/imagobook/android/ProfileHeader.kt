package it.brancatelli.imagobook.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
        val title = when {
            state.settings -> stringResource(R.string.settings)
            state.detail != null -> stringResource(R.string.detail)
            else -> tag?.title ?: state.profile?.author?.name ?: stringResource(R.string.profile)
        }
        Text(title,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
            textAlign = TextAlign.Center, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        account()
    }
}

@Composable
fun AccountMenu(state: Screen, model: ImagoModel, expanded: Boolean, show: (Boolean) -> Unit) {
    val account = model.account
    val person = account.person
    val label = stringResource(R.string.account)
    val host = remember(state.instance) { state.instance.removePrefix("https://").removeSuffix("/") }
    Box {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { show(true) }
            .clearAndSetSemantics {
                contentDescription = label
                person?.let { stateDescription = it.name }
            }, contentAlignment = Alignment.Center) {
            CircleFrame(44.dp) {
                if (person == null) Icon(painterResource(R.drawable.account), null) else Avatar(person, 44.dp)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { show(false) },
            modifier = Modifier.widthIn(min = 240.dp), shape = RoundedCornerShape(18.dp),
            containerColor = captionPaper()) {
            Text(host, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (person != null) {
                AccountRow(person.name, icon = { Avatar(person, 28.dp) }) {
                    show(false)
                    model.profile(person)
                }
            } else if (account.loading) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                    Text(stringResource(R.string.account_loading))
                }
            }
            account.issue?.let { issue ->
                Text(httpMessage(stringResource(R.string.account_missing), issue.status),
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp).widthIn(max = 300.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AccountRow(stringResource(R.string.account_retry), icon = {
                    Icon(painterResource(R.drawable.refresh), null)
                }, onClick = model::loadAccount)
            }
            AccountRow(stringResource(if (state.key == 0) R.string.refresh else R.string.refresh_home),
                enabled = !model.homeLoading, icon = { Icon(painterResource(R.drawable.refresh), null) }) {
                show(false)
                model.refreshHome()
            }
            HorizontalDivider(Modifier.padding(horizontal = 10.dp))
            AccountRow(stringResource(R.string.settings), icon = {
                Icon(painterResource(R.drawable.gear), null)
            }) {
                show(false)
                model.settings()
            }
        }
    }
}

@Composable
private fun AccountRow(label: String, enabled: Boolean = true, icon: @Composable () -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = LocalContentColor.current
        CompositionLocalProvider(LocalContentColor provides if (enabled) color else color.copy(alpha = .4f)) {
            Box(Modifier.size(28.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) { icon() }
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp)
        }
    }
}

@Composable
fun ProfileHeader(profile: Profile?, tag: SocialLink.Tag?, target: FollowTarget?, model: ImagoModel) {
    val title = tag?.title ?: profile?.handle ?: return
    val follow = target?.let(model::followState)
    val person = profile?.author
    val relation = person?.let { model.relation(it.id) }
    val canUnblock = person != null && relation?.blocking == true && !model.blocksUnavailable &&
        person.canManageBlock(model.account.person, blocking = true)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Bottom) {
            when {
                canUnblock -> CircleFrame(52.dp, Modifier.clickable(role = Role.Button) {
                    model.showPanel(BlockPanel(person, false))
                }) {
                    Icon(painterResource(R.drawable.profile_lock), stringResource(R.string.unblock_named, person.name),
                        Modifier.size(26.dp), tint = MaterialTheme.colorScheme.error)
                }
                target != null -> FollowButton(title, target, profile, follow) { model.follow(target, it) }
                else -> Spacer(Modifier.size(52.dp))
            }
            CircleFrame(88.dp) {
                if (profile != null) Avatar(profile.author, 88.dp)
                else Icon(painterResource(R.drawable.hashtag), null)
            }
            val item = if (tag != null) SharedItem("hashtag", tag.name, title, title)
                else SharedItem("person", checkNotNull(profile).author.id, title, title)
            ShareMenu(item, model, if (tag == null) R.string.share_profile else R.string.share_tag,
                person = profile?.author)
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
            if (relation?.restricted == true) {
                Text(stringResource(if (relation.blocking) R.string.block_done else R.string.restricted_profile),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            } else profile.biography?.let {
                SelectionContainer { RichText(it, model::navigate, Modifier.fillMaxWidth(), small = true, baseUri = profile.uri) }
            }
        }
    }
}

@Composable
private fun FollowButton(title: String, target: FollowTarget, profile: Profile?,
                         state: FollowState?, perform: (FollowStatus?) -> Unit) {
    val status = state?.status
    var confirm by remember(target, status) { mutableStateOf(false) }
    var menu by remember(target, status) { mutableStateOf(false) }
    val pending = status == FollowStatus.PENDING
    val blocked = status == FollowStatus.NONE && profile?.canRequest == false
    val unavailable = state?.issue == FollowIssue.UNAVAILABLE
    val busy = state == null || state.busy
    val (icon, label) = when {
        blocked -> R.drawable.follow_blocked to R.string.follow_disabled
        unavailable -> R.drawable.follow_add to R.string.follow_disabled
        status == null -> R.drawable.refresh to R.string.check_follow
        pending -> R.drawable.follow_pending to R.string.follow_pending
        status == FollowStatus.ACCEPTED -> R.drawable.follow_check to R.string.unfollow
        profile?.requiresApproval == true -> R.drawable.follow_person to R.string.follow_request
        target is FollowTarget.Person -> R.drawable.follow_person to R.string.follow
        else -> R.drawable.follow_add to R.string.follow
    }
    Box {
        CircleFrame(52.dp, Modifier.clickable(enabled = !busy && !unavailable, role = Role.Button) {
            when {
                blocked -> menu = true
                status == null || status == FollowStatus.NONE -> perform(status)
                profile != null -> menu = true
                else -> confirm = true
            }
        }) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            else Icon(painterResource(icon), stringResource(label),
                tint = LocalContentColor.current.copy(alpha = if (unavailable || blocked) .4f else 1f))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false },
            shape = RoundedCornerShape(16.dp), containerColor = captionPaper()) {
            val heading = when {
                blocked -> R.string.follow_disabled
                pending -> R.string.follow_pending
                else -> R.string.follow_accepted
            }
            Text(stringResource(heading), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleSmall)
            DropdownMenuItem(text = { Text(stringResource(R.string.follow_refresh)) }, enabled = !busy,
                onClick = { menu = false; perform(null) })
            if (pending || status == FollowStatus.ACCEPTED) {
                DropdownMenuItem(text = {
                    Text(stringResource(if (pending) R.string.withdraw else R.string.unfollow),
                        color = MaterialTheme.colorScheme.error)
                }, enabled = !busy, onClick = { menu = false; confirm = true })
            }
        }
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

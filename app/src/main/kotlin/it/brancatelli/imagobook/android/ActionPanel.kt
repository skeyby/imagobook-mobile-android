package it.brancatelli.imagobook.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import android.content.Intent
import androidx.compose.ui.semantics.*

internal abstract class ActionPanel(val title: Int) {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<Int?>(null)
    var status by mutableStateOf<Int?>(null)
    var success by mutableStateOf<Int?>(null)
    var text by mutableStateOf("")
    var uncertain by mutableStateOf(false)
    open fun failed(e: Exception, model: ImagoModel) {
        status = (e as? Failure)?.status
        if (e is WriteUnconfirmed) uncertain = true
        error = if (e is VerificationRequired) R.string.verify_address else R.string.request_failed
    }
    open val dirty get() = text.isNotBlank()
    @Composable abstract fun Content(model: ImagoModel)
}

@Composable
internal fun ActionDialog(panel: ActionPanel, model: ImagoModel) {
    var discard by remember { mutableStateOf(false) }
    fun close() {
        if (panel.busy) return
        if (panel.dirty && panel.success == null) discard = true else model.showPanel(null)
    }
    AlertDialog(onDismissRequest = ::close, title = { Text(stringResource(panel.title)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val success = panel.success
                if (success != null) Text(stringResource(success))
                else {
                    panel.Content(model)
                    if (panel.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    panel.error?.let { Text(httpMessage(stringResource(it), panel.status), color = MaterialTheme.colorScheme.error) }
                }
            }
        }, confirmButton = {
            TextButton(enabled = !panel.busy, onClick = ::close) { Text(stringResource(R.string.close_view)) }
        })
    if (discard) AlertDialog(onDismissRequest = { discard = false },
        title = { Text(stringResource(R.string.discard_question)) },
        confirmButton = { TextButton(onClick = { model.showPanel(null) }) { Text(stringResource(R.string.discard_draft)) } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.keep_draft)) } })
}

@Composable
internal fun ActionPanel.Send(enabled: Boolean, send: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    if (uncertain) Text(stringResource(R.string.uncertain_write))
    Button(enabled = enabled && !busy, onClick = { if (uncertain) confirm = true else send() }) {
        Text(stringResource(R.string.send))
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        text = { Text(stringResource(R.string.uncertain_write)) },
        confirmButton = { TextButton(onClick = { confirm = false; send() }) { Text(stringResource(R.string.send_again)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel_post)) } })
}

internal class CommentPanel(private val post: Post) : ActionPanel(R.string.comment_write) {
    @Composable override fun Content(model: ImagoModel) {
        OutlinedTextField(text, { text = it }, enabled = !busy, minLines = 3, maxLines = 8,
            label = { Text(stringResource(R.string.comment)) })
        Send(text.isNotBlank()) {
            val draft = text
            model.perform(this, { comment(it, post.id, draft) }) {
                success = R.string.comment_done
                model.createdComment(post, it)
            }
        }
    }
}

private class BoostPanel(val post: Post) :
    ActionPanel(if (post.directBoost == true) R.string.undo_boost else R.string.boost) {
    override fun failed(e: Exception, model: ImagoModel) {
        super.failed(e, model)
        model.uncertainBoosts[post.id] = true
        error = R.string.check_post
    }
    @Composable override fun Content(model: ImagoModel) {
        Text(stringResource(if (post.directBoost == true) R.string.undo_prompt else R.string.boost_prompt))
        Button(enabled = !busy && error == null, onClick = {
            model.perform(this, { boost(it, post) }) {
                model.boosted(post)
                success = R.string.boost_done
            }
        }) { Text(stringResource(title)) }
    }
}

internal class SharePanel(private val item: SharedItem, private val self: String) : ActionPanel(R.string.share_private) {
    private var term by mutableStateOf("")
    private var results by mutableStateOf<List<Recipient>?>(null)
    private var selected by mutableStateOf<Recipient?>(null)

    @Composable override fun Content(model: ImagoModel) {
        Text(item.title, maxLines = 3, style = MaterialTheme.typography.titleSmall)
        val recipient = selected
        if (recipient == null) {
            OutlinedTextField(term, { term = it; results = null; error = null }, enabled = !busy, singleLine = true,
                label = { Text(stringResource(R.string.recipient)) },
                placeholder = { Text(stringResource(R.string.find_account)) })
            if (term.trim().length < 2 || status == 422) Text(stringResource(R.string.search_length))
            Button(enabled = !busy && term.trim().length >= 2, onClick = {
                results = null
                val query = term
                model.perform(this, { recipients(it, query, self) }) { results = it.filterNot { person -> model.relation(person.author.id)?.restricted == true } }
            }) { Text(stringResource(R.string.search)) }
            results?.let { people ->
                if (people.isEmpty()) Text(stringResource(R.string.no_results))
                for (person in people) TextButton(onClick = { selected = person }) {
                    Text(person.author.name + "\n" + person.handle)
                }
            }
        } else {
            Text(recipient.handle)
            TextButton(enabled = !busy, onClick = { selected = null; error = null }) { Text(stringResource(R.string.change)) }
            OutlinedTextField(text, { text = it }, maxLines = 6, enabled = !busy,
                label = { Text(stringResource(R.string.share_note)) })
            val valid = text.trim().let { it.codePointCount(0, it.length) <= 5000 }
            if (!valid) Text(stringResource(R.string.share_limit))
            Send(valid) {
                val draft = text
                model.perform(this, { sendShare(it, recipient.author.id, self, item, draft) }) {
                    success = R.string.share_done
                }
            }
        }
    }
}

@Composable
internal fun PostActions(post: Post, model: ImagoModel) {
    val external = mediaUrl(post.uri)
    ShareMenu(SharedItem("post", post.id, post.content.ifBlank { post.author.name }, external),
        model, R.string.post_actions, post)
}

@Composable
internal fun ShareMenu(item: SharedItem, model: ImagoModel, label: Int, post: Post? = null,
                       person: Author? = null) {
    val context = LocalContext.current
    val self = model.account.person?.id
    val loading = model.screen.collectAsState().value.loading
    val relation = person?.let { model.relation(it.id) }
    val blocking = relation?.blocking == true
    val canShare = relation?.restricted != true
    val canBlock = person != null && !model.blocksUnavailable && person.canManageBlock(model.account.person, blocking)
    var menu by remember(item, loading, canBlock, canShare) { mutableStateOf(false) }
    if (!canShare && !canBlock) {
        Spacer(Modifier.size(52.dp))
        return
    }
    Box {
        if (post == null) CircleFrame(52.dp, Modifier.clickable(role = Role.Button) { menu = true }) {
            if (canBlock) Icon(painterResource(R.drawable.more_actions), stringResource(R.string.profile_actions))
            else Icon(painterResource(R.drawable.share), stringResource(label))
        } else IconButton(enabled = !loading, onClick = { menu = true }) {
            val description = stringResource(label)
            CircleFrame(44.dp) {
                Icon(painterResource(R.drawable.more_actions), description)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (post != null && post.directBoost != null &&
                (post.directBoost || post.visibility in listOf("public", "unlisted"))) {
                if (model.uncertainBoosts.containsKey(post.id)) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.check_post)) },
                        onClick = { menu = false; model.refresh() })
                } else DropdownMenuItem(text = {
                    Text(stringResource(if (post.directBoost) R.string.undo_boost else R.string.boost))
                }, enabled = !model.reaction(post).busy, onClick = { menu = false; model.showPanel(BoostPanel(post)) })
            }
            if (canShare) DropdownMenuItem(text = { Text(stringResource(R.string.share_private)) },
                leadingIcon = { MenuIcon(R.drawable.settings_mail) }, enabled = self != null,
                onClick = { menu = false; model.showPanel(SharePanel(item, checkNotNull(self))) })
            if (post != null) ModerationItems(model, post, null) { menu = false }
            if (canShare) item.external?.let { text ->
                DropdownMenuItem(text = { Text(stringResource(R.string.share_out)) },
                    leadingIcon = { MenuIcon(R.drawable.share) }, onClick = {
                        menu = false
                        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                        context.startActivity(Intent.createChooser(intent, null))
                    })
            }
            if (canBlock && person != null) {
                if (canShare) HorizontalDivider()
                DropdownMenuItem(text = {
                    val action = if (blocking) R.string.unblock_named else R.string.block_named
                    Text(stringResource(action, person.name), color = MaterialTheme.colorScheme.error)
                }, leadingIcon = { MenuIcon(if (blocking) R.drawable.follow_person else R.drawable.block_account) },
                    onClick = {
                        menu = false
                        model.showPanel(BlockPanel(person, !blocking))
                    })
            }
        }
    }
}

@Composable
private fun MenuIcon(icon: Int) {
    Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
}

package it.brancatelli.imagobook.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.*
import okhttp3.HttpUrl

internal class DisconnectPanel : ActionPanel(R.string.logout) {
    @Composable override fun Content(model: ImagoModel) {
        Text(stringResource(R.string.disconnect_prompt))
        TextButton(onClick = { model.disconnect() }) { Text(stringResource(title), color = MaterialTheme.colorScheme.error) }
    }
}

internal class BlocksPanel : ActionPanel(R.string.blocked) {
    private var rows by mutableStateOf<List<Author>?>(null)
    private var next by mutableStateOf<HttpUrl?>(null)
    private val seen = mutableSetOf<String>()
    private var invalid by mutableStateOf(false)

    private fun load(model: ImagoModel) {
        if (invalid) {
            rows = null
            next = null
            seen.clear()
            invalid = false
        }
        val page = next
        model.perform(this, { blocks(it, page) }) { result ->
            rows = (rows.orEmpty() + result.authors).distinctBy { it.id }
            next = result.next
            model.recordBlocks(rows.orEmpty(), next == null)
            if (next != null && !seen.add(next!!.queryParameter("after")!!.lowercase())) {
                invalid = true
                error = R.string.cursor
            }
        }
    }

    override fun failed(e: Exception, model: ImagoModel) {
        super.failed(e, model)
        if (next == null && status in listOf(404, 405, 501)) {
            model.unsupportedBlocks()
            error = R.string.unsupported
        }
        invalid = e is Failure && e.problem == Problem.CURSOR
    }

    @Composable override fun Content(model: ImagoModel) {
        LaunchedEffect(Unit) { if (rows == null && !busy && error == null) load(model) }
        val users = rows
        if (users != null && users.isEmpty()) Text(stringResource(R.string.blocked_empty))
        for (person in users.orEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (person.deleted) Text(stringResource(R.string.deleted_author), Modifier.weight(1f))
                else {
                    Row(Modifier.weight(1f).clickable(enabled = !busy, role = Role.Button) {
                        model.showPanel(null)
                        model.profile(person)
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Avatar(person, 44.dp)
                        Text(person.name)
                    }
                    BlockButton(model, person)
                }
            }
        }
        if (!busy && !model.blocksUnavailable && (next != null || error != null)) {
            TextButton(onClick = { load(model) }) {
                Text(stringResource(if (invalid) R.string.restart else if (error != null) R.string.retry else R.string.more_people))
            }
        }
    }
}

@Composable
internal fun BlockButton(model: ImagoModel, person: Author) {
    val blocked = model.relation(person.id)?.blocking == true
    TextButton(onClick = { model.showPanel(BlockPanel(person, !blocked)) }) {
        if (blocked) Icon(painterResource(R.drawable.lock), null, tint = MaterialTheme.colorScheme.error)
        Text(stringResource(if (blocked) R.string.unblock else R.string.block), color = MaterialTheme.colorScheme.error)
    }
}

internal class BlockPanel(private val person: Author, private val block: Boolean) :
    ActionPanel(if (block) R.string.block else R.string.unblock) {
    @Composable override fun Content(model: ImagoModel) {
        Text(stringResource(if (block) R.string.block_prompt else R.string.unblock_prompt, person.name))
        val self = model.account.person
        Button(enabled = self != null && self.id != person.id && !busy && error == null, onClick = {
            model.perform(this, { blockStatus(it, person.id, block) }) {
                model.applyBlock(person.id, it)
                if (!it.restricted && model.screen.value.profile?.author?.id == person.id) model.refresh()
                success = if (block) R.string.block_done else R.string.unblock_done
            }
        }) { Text(stringResource(title)) }
    }
}

private class ReportPanel(private val post: String, private val comment: String?) :
    ActionPanel(if (comment == null) R.string.report_post else R.string.report_comment) {
    private var reason by mutableStateOf<Reason?>(null)
    @Composable override fun Content(model: ImagoModel) {
        Text(stringResource(R.string.report_note))
        val labels = listOf(R.string.spam, R.string.harassment, R.string.hate, R.string.illegal, R.string.other)
        for (choice in Reason.entries) {
            Row(Modifier.fillMaxWidth().clickable(enabled = !busy, role = Role.RadioButton) { reason = choice }
                .heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = reason == choice, onClick = null)
                Text(stringResource(labels[choice.ordinal]), Modifier.padding(start = 12.dp))
            }
        }
        OutlinedTextField(text, { text = it }, enabled = !busy, maxLines = 5,
            label = { Text(stringResource(R.string.report_details)) })
        val valid = text.trim().let { it.codePointCount(0, it.length) <= 1000 }
        if (!valid) Text(stringResource(R.string.report_limit))
        Send(reason != null && valid) {
            val value = checkNotNull(reason)
            val details = text
            model.perform(this, { report(it, post, comment, value, details) }) { success = R.string.report_done }
        }
    }
}

@Composable
internal fun ModerationItems(model: ImagoModel, post: Post, comment: Comment?, close: () -> Unit) {
    val person = comment?.author ?: post.author
    if (model.account.person?.let { it.id != person.id } != true || person.deleted || comment?.hidden == true) return
    if (post.visibility != null && post.visibility != "direct") {
        val label = if (comment == null) R.string.report_post else R.string.report_comment
        DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
            close()
            model.showPanel(ReportPanel(post.id, comment?.id))
        })
    }
    if (!model.blocksUnavailable) DropdownMenuItem(text = { Text(stringResource(R.string.block)) },
        onClick = { close(); model.showPanel(BlockPanel(person, true)) })
}

@Composable
internal fun CommentActions(model: ImagoModel, post: Post, comment: Comment) {
    if (model.account.person?.let { it.id != comment.author.id } != true || comment.hidden || comment.author.deleted ||
        (model.blocksUnavailable && (post.visibility == null || post.visibility == "direct"))) return
    var menu by remember(comment) { mutableStateOf(false) }
    val description = stringResource(R.string.comment_actions)
    Box {
        IconButton(onClick = { menu = true }) { Text("•••", Modifier.semantics { contentDescription = description }) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ModerationItems(model, post, comment) { menu = false }
        }
    }
}

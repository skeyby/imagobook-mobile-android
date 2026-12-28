package it.brancatelli.imagobook.android

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val rowStyle = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
private val noteStyle = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)

@Composable
internal fun DraftFields(draft: Draft, state: ComposeState, model: PostComposer) {
    val ink = LocalContentColor.current
    val edge = ink.copy(alpha = .2f)
    val secondary = ink.copy(alpha = .62f)
    Column(Modifier.captionFrame(edge, inset = 4.dp, bottom = 0.dp)
        .padding(horizontal = 14.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AttachmentControls(draft, state.editing && state.busy == null, model)
        HorizontalDivider(thickness = Dp.Hairline, color = edge)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RowIcon(R.drawable.post_alt)
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(stringResource(R.string.alt_text), style = rowStyle, fontWeight = FontWeight.Medium)
                key(draft.media.file) {
                    DraftText(draft.selected.alt, R.string.alt_text, R.string.alt_hint, state.editing, 1, 5, rowStyle) {
                        model.edit { if (media == draft.media) describe(it) else this }
                    }
                }
                if (draft.selected.altLength > 1000) Text(stringResource(R.string.alt_limit), style = rowStyle,
                    color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }

    val card = RoundedCornerShape(12.dp)
    Column(Modifier.padding(horizontal = 12.dp).padding(top = 14.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.clip(card).background(captionPaper()).border(Dp.Hairline, edge, card)) {
            Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RowIcon(R.drawable.post_caption)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(stringResource(R.string.detail), style = rowStyle, fontWeight = FontWeight.Medium)
                    DraftText(draft.caption, R.string.caption, R.string.caption_hint, state.editing, 2, 8, rowStyle) {
                        model.edit { copy(caption = it) }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(start = 46.dp, end = 14.dp), thickness = Dp.Hairline, color = edge)
            AudiencePicker(draft.audience, state.editing, secondary) { model.edit { copy(audience = it) } }
            HorizontalDivider(Modifier.padding(start = 46.dp, end = 14.dp), thickness = Dp.Hairline, color = edge)
            LocationRow(draft, state, model, secondary)
            HorizontalDivider(Modifier.padding(start = 46.dp, end = 14.dp), thickness = Dp.Hairline, color = edge)
            WarningRow(draft, state.editing, model)
        }
    }
}

@Composable
private fun DraftText(value: String, label: Int, hint: Int, enabled: Boolean, min: Int, max: Int,
                      style: TextStyle, change: (String) -> Unit) {
    val ink = LocalContentColor.current
    val description = stringResource(label)
    BasicTextField(value, change, Modifier.fillMaxWidth().semantics { contentDescription = description },
        enabled = enabled, minLines = min, maxLines = max, textStyle = style.copy(color = ink),
        cursorBrush = SolidColor(ink), decorationBox = { input ->
            Box {
                if (value.isEmpty()) Text(stringResource(hint), style = style, color = ink.copy(alpha = .58f),
                    modifier = Modifier.clearAndSetSemantics {})
                input()
            }
        })
}

@Composable
private fun RowIcon(icon: Int) {
    Box(Modifier.size(22.dp, 20.dp), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null)
    }
}

@Composable
private fun AudiencePicker(audience: Audience, enabled: Boolean, secondary: Color, select: (Audience) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button) { menu = true }
        .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RowIcon(R.drawable.post_globe)
        Text(stringResource(R.string.audience), Modifier.weight(1f), style = rowStyle, fontWeight = FontWeight.Medium)
        Box(Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(audience.label()), Modifier.weight(1f, fill = false),
                    style = rowStyle, color = secondary)
                Icon(painterResource(R.drawable.post_choices), null, tint = secondary)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = captionPaper()) {
                Audience.entries.forEach { option ->
                    DropdownMenuItem(text = { Text(stringResource(option.label()), style = rowStyle) },
                        trailingIcon = {
                            if (audience == option) Icon(painterResource(R.drawable.follow_check), null)
                        },
                        modifier = Modifier.semantics { selected = audience == option },
                        onClick = { menu = false; select(option) })
                }
            }
        }
    }
}

@Composable
private fun LocationRow(draft: Draft, state: ComposeState, model: PostComposer, secondary: Color) {
    val location = rememberLauncherForActivityResult(RequestPermission(), model::locate)
    val pending = state.busy == DraftWork.LOCATION
    val checked = pending || draft.location != null
    Row(Modifier.fillMaxWidth().toggleable(checked, state.editing, Role.Switch) {
        if (it) location.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        else model.cancelLocation()
    }.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RowIcon(R.drawable.post_pin)
        Text(stringResource(R.string.include_city), Modifier.weight(1f), style = rowStyle, fontWeight = FontWeight.Medium)
        ToggleTrack(checked)
    }
    val message = when {
        pending -> R.string.locating
        state.locationIssue == LocationIssue.DENIED -> R.string.location_denied
        state.locationIssue == LocationIssue.DISABLED -> R.string.location_off
        state.locationIssue == LocationIssue.UNAVAILABLE -> R.string.error_location
        checked -> R.string.city_enabled
        else -> null
    }
    if (message != null) Text(stringResource(message),
        Modifier.padding(start = 46.dp, end = 14.dp, bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style = noteStyle, color = secondary)
}

private fun Audience.label() = when (this) {
    Audience.PUBLIC -> R.string.audience_public
    Audience.UNLISTED -> R.string.audience_unlisted
    Audience.FOLLOWERS -> R.string.audience_followers
}

@Composable
private fun ToggleTrack(checked: Boolean) {
    val thumb by animateDpAsState(if (checked) 24.dp else 0.dp, label = "location")
    val track = if (checked) Color(0xff34c759) else if (isSystemInDarkTheme()) Color(0xff5b5b60) else Color(0xffd5d5da)
    Box(Modifier.size(62.dp, 28.dp).background(track, CircleShape).padding(2.dp)) {
        Box(Modifier.offset { IntOffset(thumb.roundToPx(), 0) }.size(34.dp, 24.dp).background(Color.White, CircleShape))
    }
}

@Composable
private fun WarningRow(draft: Draft, enabled: Boolean, model: PostComposer) {
    Row(Modifier.fillMaxWidth().toggleable(draft.sensitive, enabled, Role.Switch) { model.edit { copy(sensitive = it) } }
        .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RowIcon(R.drawable.eye_slash)
        Text(stringResource(R.string.cw), Modifier.weight(1f), style = rowStyle, fontWeight = FontWeight.Medium)
        ToggleTrack(draft.sensitive)
    }
    if (draft.sensitive) {
        Column(Modifier.padding(start = 46.dp, end = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DraftText(draft.reason, R.string.warning_reason, R.string.warning_reason, enabled, 1, 5, rowStyle) {
                model.edit { copy(reason = it) }
            }
            val invalid = draft.reasonLength > 255
            val color = if (invalid) MaterialTheme.colorScheme.error else LocalContentColor.current.copy(alpha = .7f)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(if (invalid) R.string.warning_too_long else R.string.warning_explanation),
                    Modifier.weight(1f), style = noteStyle, color = color)
                Text("${draft.reasonLength} / 255", style = noteStyle, color = color)
            }
        }
    }
}

@Composable
private fun AttachmentControls(draft: Draft, enabled: Boolean, model: PostComposer) {
    var add by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<java.io.File?>(null) }
    val count = draft.items.size
    val index = draft.index
    val label = stringResource(R.string.composer_add)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box {
            Row(Modifier.clickable(enabled, role = Role.Button) { add = true }.heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleFrame(44.dp) {
                    Text("+", Modifier.clearAndSetSemantics { if (count > 1) contentDescription = label }, fontSize = 23.sp)
                }
                if (count == 1) Text(label, style = rowStyle)
            }
            DropdownMenu(expanded = add, onDismissRequest = { add = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.pick_media)) },
                    leadingIcon = { Icon(painterResource(R.drawable.library), null) },
                    onClick = { add = false; model.requestSource(false) })
                DropdownMenuItem(text = { Text(stringResource(R.string.camera_title)) },
                    leadingIcon = { Icon(painterResource(R.drawable.camera), null, Modifier.size(24.dp)) },
                    onClick = { add = false; model.requestSource(true) })
            }
        }
        if (count > 1) {
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { model.edit { copy(index = (index - 1).coerceAtLeast(0)) } }, enabled = enabled && index > 0) {
                Icon(painterResource(R.drawable.chevron_back), stringResource(R.string.previous_attachment))
            }
            val position = stringResource(R.string.attachment_position, index + 1, count)
            Text("${index + 1} / $count", Modifier.clearAndSetSemantics { contentDescription = position }, style = rowStyle)
            IconButton(onClick = { model.edit { copy(index = (index + 1).coerceAtMost(items.lastIndex)) } }, enabled = enabled && index < count - 1) {
                Icon(painterResource(R.drawable.chevron_back), stringResource(R.string.next_attachment), Modifier.rotate(180f))
            }
            Box {
                IconButton(enabled = enabled, onClick = { manage = true }) {
                    Icon(painterResource(R.drawable.more_actions), stringResource(R.string.composer_manage))
                }
                DropdownMenu(expanded = manage, onDismissRequest = { manage = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.composer_earlier)) }, enabled = index > 0,
                        leadingIcon = { Icon(painterResource(R.drawable.arrow), null, Modifier.rotate(180f)) },
                        onClick = { manage = false; model.edit { move(-1) } })
                    DropdownMenuItem(text = { Text(stringResource(R.string.composer_later)) }, enabled = index < count - 1,
                        leadingIcon = { Icon(painterResource(R.drawable.arrow), null) },
                        onClick = { manage = false; model.edit { move(1) } })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(stringResource(R.string.composer_remove), color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(painterResource(R.drawable.settings_trash), null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { manage = false; remove = draft.media.file })
                }
            }
        }
    }
    if (draft.invalidAlt >= 0 && draft.invalidAlt != index) TextButton(
        onClick = { model.edit { copy(index = draft.invalidAlt) } }, enabled = enabled
    ) { Text(stringResource(R.string.bad_alt_position, draft.invalidAlt + 1), color = MaterialTheme.colorScheme.error) }
    remove?.let { file ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text(stringResource(R.string.composer_remove_prompt)) },
            confirmButton = { TextButton(onClick = { remove = null; model.remove(file) }) {
                Text(stringResource(R.string.composer_remove), color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text(stringResource(R.string.cancel_post)) } })
    }
}

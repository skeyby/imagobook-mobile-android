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

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import coil3.compose.AsyncImage

@Composable
internal fun SettingsPage(state: Screen, model: ImagoModel, back: () -> Unit) {
    val host = state.instance.removePrefix("https://").removeSuffix("/")
    val links = LocalUriHandler.current
    val language = stringResource(R.string.app_language)
    val root = "https://apps.brancatelli.it/" + (if (language == "en") "" else "$language/") + "imagobook/"
    val info = state.instanceInfo
    Column(Modifier.fillMaxSize().background(feedBackground()).safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally) {
        NavigationBar(state, back) { Spacer(Modifier.size(48.dp)) }
        Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
            SectionTitle(R.string.account)
            SettingsCard {
                val person = model.account.person
                if (person != null) {
                    Row(Modifier.settingRow { model.profile(person) }, verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Avatar(person, 44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(person.name, fontWeight = FontWeight.SemiBold)
                            person.handle?.let { Secondary(it) }
                        }
                        Indicator(false)
                    }
                } else if (model.account.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Setting(R.string.account_retry, R.drawable.refresh, action = model::loadAccount)
                Rule()
                Setting(R.string.blocked, R.drawable.follow_blocked, enabled = !model.blocksUnavailable) {
                    model.showPanel(BlocksPanel())
                }
            }

            SectionTitle(R.string.settings_instance)
            SettingsCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        info?.icon?.let { AsyncImage(it, null, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp))) }
                        Column {
                            info?.name?.let { Text(it, fontWeight = FontWeight.SemiBold) }
                            Secondary(host)
                        }
                    }
                    info?.description?.let { Text(it) }
                    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else if (state.error != null) TextButton(onClick = { model.load(true) }) {
                        Text(stringResource(R.string.settings_retry))
                    }
                }
                info?.rules?.let { Rule(); Setting(R.string.rules, R.drawable.settings_document, true) { links.openUri(it) } }
                info?.privacy?.let { Rule(); Setting(R.string.privacy_instance, R.drawable.lock, true) { links.openUri(it) } }
                info?.contact?.let { Rule(); Setting(R.string.settings_admin, R.drawable.account) { model.profile(it) } }
                info?.email?.let { Rule(); Setting(R.string.settings_mail, R.drawable.settings_mail, true) { links.openUri("mailto:$it") } }
            }

            SectionTitle(R.string.app_name)
            SettingsCard {
                Setting(R.string.settings_about, R.drawable.post_info, indicator = false) { model.showPanel(AboutPanel()) }
                Rule()
                Setting(R.string.app_privacy, R.drawable.lock, true) { links.openUri(root + "privacy/") }
                Rule()
                Setting(R.string.support, R.drawable.settings_help, true) { links.openUri(root + "support/") }
            }

            SectionTitle(R.string.settings_access)
            SettingsCard {
                Setting(R.string.logout, R.drawable.logout, destructive = true, indicator = false) {
                    model.showPanel(DisconnectPanel())
                }
            }
            Spacer(Modifier.height(24.dp))
            if (model.deletionUncertain) Text(stringResource(R.string.delete_uncertain))
            else if (!model.deletionUnavailable) {
                SettingsCard {
                    Setting(R.string.settings_delete, R.drawable.settings_trash, destructive = true) {
                        model.showPanel(DeletionPanel(host))
                    }
                }
                Secondary(stringResource(R.string.settings_removal), Modifier.padding(12.dp))
            }
        }
    }
}

@Composable
private fun SectionTitle(label: Int) {
    Text(stringResource(label), Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    val paper = if (isSystemInDarkTheme()) Color(0xff242424) else Color.White
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(paper), content = content)
}

@Composable
private fun Rule() = HorizontalDivider(Modifier.padding(start = 52.dp), thickness = androidx.compose.ui.unit.Dp.Hairline)

@Composable
private fun Secondary(value: String, modifier: Modifier = Modifier) {
    Text(value, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun Modifier.settingRow(enabled: Boolean = true, action: () -> Unit) = fillMaxWidth()
    .clickable(enabled = enabled, role = Role.Button, onClick = action).heightIn(min = 52.dp).padding(16.dp, 12.dp)

@Composable
private fun Indicator(external: Boolean) {
    val icon = if (external) R.drawable.settings_external else R.drawable.chevron_back
    Icon(painterResource(icon), null, Modifier.size(16.dp).rotate(if (external) 0f else 180f),
        tint = LocalContentColor.current.copy(alpha = .55f))
}

@Composable
private fun Setting(label: Int, icon: Int, external: Boolean = false, enabled: Boolean = true,
                    destructive: Boolean = false, indicator: Boolean = true, action: () -> Unit) {
    val tint = when {
        !enabled -> LocalContentColor.current.copy(alpha = .4f)
        destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Row(Modifier.settingRow(enabled, action), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(painterResource(icon), null, Modifier.size(22.dp), tint = tint)
        Text(stringResource(label), Modifier.weight(1f),
            color = if (external || destructive || !indicator || !enabled) tint else LocalContentColor.current)
        if (indicator) Indicator(external)
    }
}

private class AboutPanel : ActionPanel(R.string.settings_about) {
    @Composable override fun Content(model: ImagoModel) {
        val context = LocalContext.current
        val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0) }
        Text(stringResource(R.string.app_name) + " " + version.versionName + " (" + version.longVersionCode + ")")
        Text(stringResource(R.string.settings_description))
    }
}

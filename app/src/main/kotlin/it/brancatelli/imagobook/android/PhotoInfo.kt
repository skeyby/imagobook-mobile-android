package it.brancatelli.imagobook.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import androidx.compose.ui.platform.LocalConfiguration

data class Exif(val camera: String?, val lens: String?, val settings: String,
                val equivalent: String?, val bias: String?, val flash: String?)

internal fun JSONObject.exif(): Exif {
    fun field(key: String) = text(key)?.trim()?.takeIf { it.length in 1..128 && it.none(Char::isISOControl) }
    fun equipment(make: String?, model: String?) = when {
        make == null -> model
        model == null -> make
        model.startsWith(make, true) -> model
        else -> "$make $model"
    }
    fun unit(key: String, suffix: String) = field(key)?.let {
        if (it.toDoubleOrNull() != null || key == "exposureTime" && it.matches(Regex("[0-9]+/[0-9]+"))) "$it $suffix" else it
    }
    val aperture = field("fNumber")?.let { if (it.toDoubleOrNull() == null) it else "f/$it" }
    val iso = field("iso")?.let { if (it.startsWith("ISO", true)) it else "ISO $it" }
    return Exif(equipment(field("make"), field("model")), equipment(field("lensMake"), field("lensModel")),
        listOfNotNull(unit("focalLength", "mm"), aperture, unit("exposureTime", "s"), iso).joinToString(" · "),
        unit("focalLengthIn35mmFilm", "mm"), unit("exposureBiasValue", "EV"), field("flash"))
}

data class PostInfo(val published: String?, val generator: String?, val place: String?)

internal fun JSONObject.postInfo(): PostInfo {
    val generator = optJSONObject("postGenerator")?.run {
        val name = text("name") ?: return@run null
        text("platform")?.let { "$name ($it)" } ?: name
    }
    val place = optJSONObject("postAttributes")?.optJSONObject("postLocation")?.run {
        listOfNotNull(text("locationName"), text("locationRegion"), text("locationCountryName")
            ?: text("locationCountryCode")).distinctBy { it.lowercase() }.joinToString(", ").ifBlank { null }
    }
    return PostInfo(text("postPublishedAt"), generator, place)
}

@Composable
internal fun PostInformation(post: Post, selected: Media?, model: ImagoModel) {
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(post.info?.published, locale) {
        runCatching { OffsetDateTime.parse(post.info?.published).atZoneSameInstant(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)) }.getOrNull()
    }
    val exif = selected?.takeUnless { it.video }?.exif
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (post.visuals.isEmpty()) PostActions(post, model)
        post.info?.generator?.let {
            Text(stringResource(R.string.post_via, it), style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.End, color = LocalContentColor.current.copy(alpha = .7f))
        }
        date?.let { MetadataLine(it, R.drawable.metadata_clock) }
        post.info?.place?.let { MetadataLine(it, R.drawable.post_pin) }
        if (exif != null) {
            val flash = exif.flash?.let {
                val bits = it.toUIntOrNull()
                if (bits == null) stringResource(R.string.flash_value, it)
                else stringResource(if (bits and 1u == 1u) R.string.flash_yes else R.string.flash_no)
            }
            val extra = listOfNotNull(exif.equivalent?.let { stringResource(R.string.equivalent, it) },
                exif.bias, flash).joinToString(" · ")
            val lines = listOfNotNull(exif.camera, exif.lens, exif.settings, extra).filter { it.isNotBlank() }
            if (lines.isNotEmpty()) Surface(shape = MaterialTheme.shapes.small,
                color = LocalContentColor.current.copy(alpha = .06f), contentColor = LocalContentColor.current) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    lines.forEachIndexed { index, text ->
                        Text(text, style = if (index == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        post.quote?.let { quote ->
            var revealed by remember(quote) { mutableStateOf(false) }
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(stringResource(R.string.quote), style = MaterialTheme.typography.labelMedium)
                    if (quote.gated && !revealed) {
                        Text(quote.warning ?: stringResource(R.string.cw))
                        TextButton(onClick = { revealed = true }) { Text(stringResource(R.string.reveal)) }
                    } else {
                        Column(Modifier.fillMaxWidth().clickable { model.detail(quote, "") }.padding(vertical = 8.dp)) {
                            if (!quote.author.deleted) Text(quote.author.name, style = MaterialTheme.typography.titleSmall)
                            Text(quote.content.ifBlank { stringResource(R.string.open_post) }, maxLines = 4)
                            Text(stringResource(R.string.open_post), color = MaterialTheme.colorScheme.primary)
                        }
                        if (quote.gated) TextButton(onClick = { revealed = false }) { Text(stringResource(R.string.hide)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataLine(value: String, icon: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(value, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.End)
        Icon(painterResource(icon), null, Modifier.size(15.dp))
    }
}

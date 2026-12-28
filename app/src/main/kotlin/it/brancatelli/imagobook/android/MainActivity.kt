package it.brancatelli.imagobook.android

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import android.os.Bundle
import androidx.activity.ComponentActivity
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.size.Size
import coil3.request.maxBitmapSize
import kotlinx.coroutines.Dispatchers
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class ImagoApplication : android.app.Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        // Drafts survive Activity recreation, never a new application process.
        draftFolder().listFiles()?.forEach { it.delete() }
    }

    override fun newImageLoader(context: android.content.Context) = ImageLoader.Builder(context)
        .components {
            add(IdentityAvif)
            add(OkHttpNetworkFetcherFactory(callFactory = { photoClient() }))
        }
        .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(2))
        .maxBitmapSize(Size(4096, 4096))
        .diskCachePolicy(CachePolicy.DISABLED)
        .build()
}

class MainActivity : ComponentActivity() {
    private val model by viewModels<ImagoModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        receive(intent)
        setContent {
            val state by model.screen.collectAsStateWithLifecycle()
            val colors = if (isSystemInDarkTheme()) darkColorScheme(primary = Color(0xffbebaff))
                else lightColorScheme(primary = Color(0xff5047cf))
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colorResource(R.color.paper), contentColor = colors.onSurface) {
                    when {
                        state.starting -> Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        state.connected -> Browse(state, model)
                        else -> LoginScreen(state, model::connect, { model.disconnect() })
                    }
                }
            }
            LaunchedEffect(state.browser) {
                val url = state.browser ?: return@LaunchedEffect
                model.browserOpened()
                try {
                    CustomTabsIntent.Builder().build().launchUrl(this@MainActivity, url.toString().toUri())
                } catch (_: ActivityNotFoundException) {
                    model.disconnect(Problem.BROWSER)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(incoming: Intent) {
        val callback = incoming.dataString.takeIf { incoming.action == Intent.ACTION_VIEW }
        incoming.data = null
        model.start(callback)
    }
}

@Composable
fun Problem.message(status: Int? = null): String {
    val message = stringResource(when (this) {
        Problem.FORBIDDEN -> R.string.forbidden
        Problem.UNAVAILABLE -> R.string.unavailable
        Problem.ORIGIN -> R.string.bad_origin
        Problem.CALLBACK -> R.string.bad_callback
        Problem.DENIED -> R.string.denied
        Problem.SESSION, Problem.CLIENT -> R.string.session_expired
        Problem.NETWORK -> R.string.network
        Problem.SERVER -> if (status == null) R.string.server else R.string.request_failed
        Problem.CURSOR -> R.string.cursor
        Problem.STORAGE -> R.string.storage
        Problem.BROWSER -> R.string.browser
    })
    return httpMessage(message, status)
}

@Composable
fun httpMessage(message: String, status: Int?): String {
    if (status == null) return message
    val reason = when (status) {
        429 -> R.string.rate_limited
        503 -> R.string.service_unavailable
        else -> null
    }
    val text = if (reason == null) message else stringResource(R.string.with_reason, message, stringResource(reason))
    return stringResource(R.string.with_status, text, status)
}

@Composable
internal fun LoginScreen(state: Screen, connect: (String) -> Unit, cancel: () -> Unit) {
    var address by rememberSaveable { mutableStateOf(state.instance) }
    val error = state.error?.takeUnless { it == Problem.ORIGIN && address != state.instance }
    val focus = LocalFocusManager.current
    val enabled = !state.loading && !state.waiting
    fun submit() {
        if (enabled && address.isNotBlank()) {
            focus.clearFocus()
            connect(address)
        }
    }
    Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 510.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(28.dp)) {
            Image(painterResource(R.drawable.wordmark), stringResource(R.string.app_name),
                Modifier.align(Alignment.CenterHorizontally).width(240.dp).aspectRatio(328f / 140))
            Spacer(Modifier.height(46.dp))
            Text(stringResource(R.string.headline), Modifier.semantics { heading() },
                fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 38.sp, letterSpacing = (-1).sp)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.intro), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(32.dp))
            Text(stringResource(R.string.address), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), enabled = enabled,
                singleLine = true, shape = RoundedCornerShape(14.dp),
                placeholder = { Text(stringResource(R.string.placeholder)) },
                isError = error == Problem.ORIGIN,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false,
                    imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { submit() }))
            Spacer(Modifier.height(14.dp))
            if (state.waiting) {
                Text(stringResource(R.string.continue_browser))
                TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
            } else {
                Button(onClick = ::submit, enabled = enabled && address.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp), shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = .14f),
                        disabledContentColor = MaterialTheme.colorScheme.primary)) {
                    Text(stringResource(if (state.loading) R.string.connecting else R.string.connect),
                        Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    if (state.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(painterResource(R.drawable.arrow), null)
                }
            }
            if (state.deleted) Text(stringResource(R.string.delete_done))
            error?.let { Text(it.message(), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val subtle = MaterialTheme.colorScheme.onSurfaceVariant
                Icon(painterResource(R.drawable.lock), null, tint = subtle)
                Text(stringResource(R.string.privacy), color = subtle, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

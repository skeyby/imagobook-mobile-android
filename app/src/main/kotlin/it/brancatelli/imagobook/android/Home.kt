package it.brancatelli.imagobook.android

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.Lifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.max

@Composable
fun Browse(state: Screen, model: ImagoModel) {
    val holder = rememberSaveableStateHolder()
    fun back() {
        holder.removeState(state.key)
        model.back()
    }
    BackHandler(enabled = state.key != 0, onBack = ::back)
    holder.SaveableStateProvider(state.key) {
        Home(state, model, ::back)
    }
}

@Composable
fun Home(state: Screen, model: ImagoModel, back: () -> Unit) {
    val home = state.key == 0
    val detail = state.detail
    val thread = remember(detail?.discussion) { detail?.discussion?.rows().orEmpty() }
    val posts = if (detail == null) state.posts else listOfNotNull(detail.post)
    val list = rememberLazyListState()
    var menu by remember { mutableStateOf(false) }
    var heading by rememberSaveable { mutableStateOf(true) }
    val scroll = remember {
        object : NestedScrollConnection {
            var distance = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y * distance < 0) distance = 0f
                distance += consumed.y
                if (kotlin.math.abs(distance) > 16f) heading = distance > 0
                return Offset.Zero
            }
        }
    }
    val visible by remember {
        derivedStateOf { list.layoutInfo.visibleItemsInfo.map { it.key }.toSet() }
    }
    val center by remember {
        derivedStateOf {
            val layout = list.layoutInfo
            val top = layout.viewportStartOffset
            val end = layout.viewportEndOffset
            layout.visibleItemsInfo.maxByOrNull {
                min(it.offset + it.size, end) - max(it.offset, top)
            }?.takeIf {
                min(it.offset + it.size, end) - max(it.offset, top) >= min(it.size, end - top) / 2
            }?.key
        }
    }
    val foreground = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val background = if (isSystemInDarkTheme()) Color(0xff222225) else Color(0xffeeeeef)
    val gap = with(LocalDensity.current) { 5.toDp() }
    var lastRevision by rememberSaveable { mutableIntStateOf(state.revision) }
    LaunchedEffect(state.revision) {
        if (state.revision != lastRevision) {
            list.scrollToItem(0)
            lastRevision = state.revision
            heading = true
        }
    }
    val nearEnd by remember {
        derivedStateOf {
            val layout = list.layoutInfo
            (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) >= layout.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, state.loading, state.error, state.more, detail?.readable, posts.size, thread.size) {
        if (state.more && !state.loading && state.error == null &&
            (nearEnd || (detail?.readable == true && thread.isEmpty()))) model.load(false)
    }
    Column(Modifier.fillMaxSize().background(background).safeDrawingPadding()) {
        if (!home) NavigationBar(state, back) { model.load(true) }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize().nestedScroll(scroll),
                contentPadding = PaddingValues(top = if (home) 72.dp else 0.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(gap)) {
                state.profile?.let { profile -> item { ProfileHeader(profile) } }
                items(posts, key = { it.id }) { post ->
                    PostRow(post, post.id in visible, foreground && center == post.id && !menu, model, detail)
                }
                if (detail?.readable == true) {
                    item {
                        Text(stringResource(R.string.comments), Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.titleMedium)
                    }
                    items(thread, key = { "comment-" + it.comment.id }) { CommentRow(it, model::profile) }
                }
                item {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        when {
                            state.loading -> CircularProgressIndicator()
                            state.error != null -> {
                                Text(state.error.message(state.errorStatus))
                                TextButton(onClick = model::retry) {
                                    Text(stringResource(if (state.error == Problem.CURSOR) R.string.restart else R.string.retry))
                                }
                            }
                            detail?.readable == true && thread.isEmpty() && !state.more -> Text(stringResource(R.string.no_comments))
                            detail == null && posts.isEmpty() && !state.more ->
                                Text(stringResource(if (home) R.string.empty else R.string.profile_empty))
                        }
                    }
                }
            }
            if (home) androidx.compose.animation.AnimatedVisibility(heading, enter = slideInVertically { -it }, exit = slideOutVertically { -it }) {
                Box(Modifier.fillMaxWidth().height(68.dp).background(background), contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.signature), stringResource(R.string.home), Modifier.height(56.dp))
                }
            }
            if (home) Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                val account = state.account
                val accountLabel = stringResource(R.string.account)
                IconButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = accountLabel }.background(MaterialTheme.colorScheme.surface, CircleShape)) {
                    Text(account?.name?.take(1) ?: "⋮")
                    if (account?.avatar != null) AsyncImage(account.avatar, null,
                        Modifier.size(42.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(account?.name ?: stringResource(R.string.account_missing),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
                        leadingIcon = { account?.let { Avatar(it, 32.dp) } },
                        enabled = account != null,
                        onClick = { menu = false; account?.let(model::profile) }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(stringResource(R.string.refresh)) },
                        onClick = { menu = false; model.load(true) }, enabled = !state.loading)
                    DropdownMenuItem(text = { Text(stringResource(R.string.logout)) }, onClick = { model.disconnect() })
                }
            }
        }
    }
}

private val shade = Color.Black.copy(alpha = .64f)

@Composable
fun PostRow(post: Post, visible: Boolean, active: Boolean, model: ImagoModel, detail: Detail? = null) {
    val reaction = model.reaction(post)
    val inDetail = detail != null
    var controls by remember { mutableStateOf(false) }
    var mediaVisible by remember { mutableStateOf(false) }
    var consent by remember(post.id, post.gated, post.content, post.warning, post.attachments) { mutableStateOf(false) }
    val covered = post.gated && if (detail != null) !detail.revealed else !consent || !visible
    fun reveal(show: Boolean) {
        if (inDetail) model.revealDetail(show) else consent = show
    }
    LaunchedEffect(visible) { if (!visible) consent = false }
    val initial = post.visuals.indexOfFirst { it.id == detail?.selectedId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = initial) { post.visuals.size }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var height by remember { mutableIntStateOf(0) }
    val edge = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isSystemInDarkTheme()) .26f else .14f)
    val shape = RoundedCornerShape(4.dp)
    val frame = Modifier.fillMaxWidth().clip(shape).border(Dp.Hairline, edge, shape)
    if (covered) {
        val first = post.visuals.firstOrNull()
        val size = if (height > 0) Modifier.height(with(density) { height.toDp() })
            else Modifier.aspectRatio((first?.aspect ?: 1f).coerceIn(.6f, 1.6f))
        Box(frame.then(size).background(Color.DarkGray).clickable(
            role = androidx.compose.ui.semantics.Role.Button, onClick = { reveal(true) }),
            contentAlignment = Alignment.Center) {
            if (Build.VERSION.SDK_INT >= 31 && first?.safePreview != null) {
                AsyncImage(first.safePreview, null, Modifier.matchParentSize().blur(36.dp), contentScale = ContentScale.Crop)
            }
            Box(Modifier.matchParentSize().background(shade))
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(post.warning ?: stringResource(R.string.cw), color = Color.White,
                    maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.reveal), Modifier.padding(top = 10.dp), color = Color.White)
            }
        }
        return
    }

    Column(Modifier.onSizeChanged { height = it.height }) {
        if (post.visuals.isNotEmpty()) Box(frame.onGloballyPositioned { coordinates ->
            // A long caption can still be visible when the video has scrolled off screen.
            val viewport = coordinates.parentLayoutCoordinates?.parentLayoutCoordinates?.size?.height
                ?: coordinates.size.height
            val threshold = min(viewport, coordinates.size.height) / 2f
            mediaVisible = threshold > 0 && coordinates.boundsInWindow().height >= threshold
        }) {
            HorizontalPager(pager, verticalAlignment = Alignment.CenterVertically) { index ->
                val media = post.visuals[index]
                key(media) {
                    val toggle: () -> Unit = { model.react(post) }
                    if (media.video && active && mediaVisible && index == pager.settledPage) {
                        Video(media, reaction, toggle) { controls = it }
                    } else Photo(media, reaction, toggle)
                }
            }
            if (!controls) Row(Modifier.align(Alignment.BottomStart).padding(10.dp).fillMaxWidth(.77f),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(CircleShape).background(shade).clickable { model.profile(post.author) }.padding(5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    post.author.avatar?.let {
                        AsyncImage(it, null, Modifier.size(26.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                    }
                    Text(post.author.name, Modifier.padding(horizontal = 7.dp), color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!controls && reaction.liked) {
                val liked = stringResource(R.string.liked)
                Text("♥", Modifier.align(Alignment.BottomEnd).padding(14.dp).clearAndSetSemantics { contentDescription = liked },
                    color = Color(0xffe83838), style = MaterialTheme.typography.headlineSmall)
            }
            if (post.gated) TextButton(onClick = { reveal(false) },
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(shade, CircleShape)) {
                Text(stringResource(R.string.hide), color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            if (!controls && post.visuals.size > 1) {
                Text(stringResource(R.string.position, pager.currentPage + 1, post.visuals.size),
                    Modifier.align(Alignment.TopEnd).padding(10.dp).background(shade, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    color = Color.White, style = MaterialTheme.typography.labelSmall)
                for (delta in listOf(-1, 1)) {
                    val destination = pager.currentPage + delta
                    if (destination in post.visuals.indices) {
                        IconButton({ scope.launch { pager.animateScrollToPage(destination) } },
                            Modifier.align(if (delta < 0) Alignment.CenterStart else Alignment.CenterEnd)) {
                            Icon(painterResource(R.drawable.arrow),
                                stringResource(if (delta < 0) R.string.previous else R.string.next),
                                Modifier.background(shade, CircleShape).padding(5.dp).rotate(if (delta < 0) 180f else 0f),
                                tint = Color.White)
                        }
                    }
                }
            }
        }
        if (inDetail && post.gated && post.visuals.isEmpty()) {
            TextButton(onClick = { reveal(false) }) { Text(stringResource(R.string.hide)) }
        }
        if (inDetail && post.visuals.isEmpty()) {
            Text(post.author.name, Modifier.clickable { model.profile(post.author) }.padding(16.dp),
                style = MaterialTheme.typography.titleMedium)
        }
        if (!inDetail || post.content.isNotBlank()) {
            val radius = 6.dp
            val appendix = Modifier.padding(horizontal = 9.dp).padding(bottom = 6.dp)
                .fillMaxWidth().clip(RoundedCornerShape(bottomStart = radius, bottomEnd = radius))
                .background(MaterialTheme.colorScheme.surface)
                .drawWithContent {
                    drawContent()
                    val r = radius.toPx()
                    val w = size.width - .5f
                    val h = size.height - .5f
                    val outline = Path().apply {
                        moveTo(.5f, 0f)
                        lineTo(.5f, h - r)
                        quadraticTo(.5f, h, r, h)
                        lineTo(w - r, h)
                        quadraticTo(w, h, w, h - r)
                        lineTo(w, 0f)
                    }
                    drawPath(outline, edge, style = Stroke(1f))
                }
            val text = post.content.ifBlank { stringResource(R.string.open_post) }
            if (inDetail) {
                SelectionContainer {
                    RichText(text, appendix.padding(horizontal = 12.dp, vertical = 8.dp), small = true)
                }
            } else {
                RichText(text, appendix.clickable(onClickLabel = stringResource(R.string.open_post)) {
                    model.detail(post, post.visuals.getOrNull(pager.currentPage)?.id.orEmpty())
                }.padding(horizontal = 12.dp, vertical = 8.dp), small = true, preview = true)
            }
        }
        if (inDetail) {
            post.sharedBy?.let {
                Text(stringResource(R.string.shared_by, it.name), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            AttachmentLinks(post.attachments.filterNot { it.visual })
        }
        ReactionFeedback(reaction) { model.react(post, readOnly = true) }
    }
}

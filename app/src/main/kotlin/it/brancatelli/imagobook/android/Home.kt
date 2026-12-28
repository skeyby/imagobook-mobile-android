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
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutBounds
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.Lifecycle
import coil3.compose.AsyncImage
import kotlin.math.roundToInt

@Composable
fun Browse(state: Screen, model: ImagoModel) {
    val holder = rememberSaveableStateHolder()
    fun back() {
        holder.removeState(state.key)
        model.back()
    }
    BackHandler(enabled = state.key != 0, onBack = ::back)
    val ink = if (isSystemInDarkTheme()) Color.White else Color(0xff171717)
    CompositionLocalProvider(LocalContentColor provides ink, LocalUriHandler provides rememberReadingLinks(),
        LocalHdrPhotos provides rememberHdrPhotos()) {
        val compose = model.composer.state
        if (compose != null) ComposePost(compose, model.composer)
        else holder.SaveableStateProvider(state.key) {
            if (state.settings) SettingsPage(state, model, ::back)
            else ZoomHost { Home(state, model, ::back) }
            model.panel?.let { panel -> key(panel) { ActionDialog(panel, model) } }
        }
    }
}

@Composable
fun Home(state: Screen, model: ImagoModel, back: () -> Unit) {
    val home = state.key == 0
    val detail = state.detail
    val limited = state.profile?.let { model.relation(it.author.id)?.restricted } == true
    val target = state.followTarget(model.account.person).takeUnless { limited }
    LaunchedEffect(target) {
        if (target != null) model.follow(target)
    }
    val thread = remember(detail?.discussion) { detail?.discussion?.rows().orEmpty() }
    val posts = if (detail == null) state.posts else listOfNotNull(detail.post)
    val list = rememberLazyListState()
    var fullscreenRow by remember { mutableStateOf<String?>(null) }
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
    val videos = remember { FeedVideos() }
    LaunchedEffect(list, fullscreenRow) {
        if (fullscreenRow == null) videos.track(list)
    }
    val foreground = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val background = feedBackground()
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
    LaunchedEffect(model.panel, nearEnd, state.loading, state.error, state.more, detail?.readable, posts.size, thread.size) {
        if (state.more && !state.loading && state.error == null &&
            (nearEnd || (detail?.readable == true && thread.isEmpty()))) model.load(false)
    }
    val accountMenu: @Composable () -> Unit = {
        AccountMenu(state, model, menu) { menu = it }
    }
    Column(Modifier.fillMaxSize().background(background).safeDrawingPadding()) {
        if (!home) NavigationBar(state, back, accountMenu)
        PullToRefreshBox(isRefreshing = state.loading && state.retryReset,
            onRefresh = model::refresh, modifier = Modifier.fillMaxSize()) {
            val viewport = LocalHdrPhotos.current?.viewport
            val listModifier = Modifier.fillMaxSize().nestedScroll(scroll)
            LazyColumn(if (viewport == null) listModifier else listModifier.layoutBounds(viewport), state = list,
                contentPadding = PaddingValues(top = if (home) 72.dp else 0.dp, bottom = if (home) 100.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(gap)) {
                val tag = state.social as? SocialLink.Tag
                if (state.personId != null || state.social != null) item {
                    ProfileHeader(state.profile, tag, target, model)
                    if (state.loadingProfile || state.profileIssue != null) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (state.loadingProfile) Text(stringResource(R.string.profile_loading))
                            else state.profileIssue?.let { issue ->
                                if (state.social is SocialLink.Mention && issue.problem == Problem.UNAVAILABLE)
                                    Text(stringResource(R.string.mention_missing, state.social.handle))
                                else Text(issue.problem.message(issue.status))
                                TextButton(onClick = model::retryProfile, enabled = !state.loading) {
                                    Text(stringResource(R.string.profile_retry))
                                }
                            }
                        }
                    }
                }
                items(posts, key = { it.id }) { post ->
                    val fullscreen = fullscreenRow == post.id
                    val active = fullscreen || (foreground && !menu && fullscreenRow == null && post.id in visible)
                    PostRow(post, post.id in visible || fullscreen, active, model, detail, videos, fullscreen) { expanded ->
                        if (expanded) fullscreenRow = post.id
                        else if (fullscreenRow == post.id) fullscreenRow = null
                    }
                }
                if (detail?.readable == true) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.comments), Modifier.weight(1f).padding(vertical = 12.dp),
                                style = MaterialTheme.typography.titleMedium)
                            if (detail.post?.visibility != "direct" && !detail.discussion.unsupported) {
                                TextButton(enabled = !state.loading && state.error == null, onClick = {
                                    detail.post?.let { model.showPanel(CommentPanel(it)) }
                                }) { Text(stringResource(R.string.comment_write)) }
                            }
                        }
                    }
                    items(thread, key = { it.key }) { row ->
                        val fullscreen = fullscreenRow == row.key
                        val active = fullscreen || (foreground && !menu && fullscreenRow == null && row.key in visible)
                        CommentRow(row, model, checkNotNull(detail.post), videos, active, fullscreen) { expanded ->
                            if (expanded) fullscreenRow = row.key
                            else if (fullscreenRow == row.key) fullscreenRow = null
                        }
                    }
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
                            detail?.readable == true && detail.discussion.unsupported ->
                                Text(stringResource(R.string.comments_unsupported))
                            detail?.readable == true && !state.more -> {
                                if (thread.isEmpty()) Text(stringResource(R.string.no_comments))
                                Text(stringResource(R.string.remote_comments), Modifier.padding(top = 12.dp),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            state.social is SocialLink.Tag && posts.isEmpty() && !state.more ->
                                Text(stringResource(R.string.tag_empty, state.social.title))
                            limited -> Text(stringResource(R.string.restricted_profile))
                            detail == null && posts.isEmpty() && !state.more && state.profileIssue == null ->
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
            if (home) Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) { accountMenu() }
            if (home) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)) {
                CircleFrame(88.dp, Modifier.clickable(role = Role.Button, onClick = model.composer::open)) {
                    Icon(painterResource(R.drawable.camera), stringResource(R.string.create_post), Modifier.size(50.dp))
                }
            }
        }
    }
}

private val shade = Color.Black.copy(alpha = .64f)

@Composable
internal fun PostRow(post: Post, visible: Boolean, active: Boolean, model: ImagoModel, detail: Detail? = null,
            videos: FeedVideos = remember { FeedVideos() }, fullscreen: Boolean = false, onFullscreen: (Boolean) -> Unit = {}) {
    val reaction = model.reaction(post)
    val inDetail = detail != null
    var consent by remember(post.id, post.gated, post.content, post.warning, post.attachments, post.quote, post.info) { mutableStateOf(false) }
    val covered = post.gated && if (detail != null) !detail.revealed else !consent || !visible
    fun reveal(show: Boolean) {
        if (inDetail) model.revealDetail(show) else consent = show
    }
    LaunchedEffect(visible) { if (!visible) consent = false }
    val initial = post.visuals.indexOfFirst { it.id == detail?.selectedId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = initial) { post.visuals.size }
    val density = LocalDensity.current
    val first = post.visuals.firstOrNull()
    val firstAspect = remember(first) { mutableFloatStateOf(first?.aspect ?: 1f) }
    var height by remember(post.id, post.content, post.warning, post.attachments, density) { mutableIntStateOf(0) }
    val text = post.content.ifBlank { stringResource(R.string.open_post) }
    val edge = LocalContentColor.current.copy(alpha = .2f)
    val shape = RoundedCornerShape(4.dp)
    val frame = Modifier.fillMaxWidth().clip(shape).border(Dp.Hairline, edge, shape)
    if (covered) {
        // A re-covered row may have been displaying another page of the carousel.
        val row = if (height > 0) Modifier.height(with(density) { height.toDp() }) else Modifier
        Column(row) {
            val size = if (height > 0) Modifier.weight(1f) else Modifier
            Box(frame.then(size).background(Color.DarkGray).clickable(
                role = androidx.compose.ui.semantics.Role.Button, onClick = { reveal(true) }),
                contentAlignment = Alignment.Center) {
                // Leave room for long warnings and large text even on panoramic media.
                Spacer(Modifier.fillMaxWidth().aspectRatio(firstAspect.floatValue))
                if (Build.VERSION.SDK_INT >= 31 && first?.safePreview != null) {
                    AsyncImage(first.safePreview, null, Modifier.matchParentSize().blur(36.dp),
                        contentScale = ContentScale.Crop, onSuccess = { result ->
                            if (height == 0 && (first.width == null || first.height == null || first.safePreview == first.url)) {
                                val image = result.result.image
                                if (image.width > 0 && image.height > 0)
                                    firstAspect.floatValue = image.width.toFloat() / image.height
                            }
                        })
                }
                Box(Modifier.matchParentSize().background(shade))
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(post.warning ?: stringResource(R.string.cw), color = Color.White,
                        maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.reveal), Modifier.padding(top = 10.dp), color = Color.White)
                }
            }
            if (!inDetail) MaskedCaption(text, edge)
        }
        return
    }

    Column(Modifier.onSizeChanged { height = it.height }) {
        if (post.visuals.isNotEmpty()) MediaCarousel(
            post.visuals, pager, post.id, videos, active, fullscreen, onFullscreen, frame,
            open = if (inDetail) null else { id -> model.detail(post, id) }, firstAspect = firstAspect, like = MediaLike(reaction) { model.react(post) },
            cover = if (post.gated) ({ reveal(false) }) else null
        ) {
            if (inDetail) Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) { PostActions(post, model) }
            val multiple = post.visuals.size > 1
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    val dark = isSystemInDarkTheme()
                    val badge = if (dark) Color(0xcc29292c) else Color(0xddeeeff1)
                    Row(Modifier.clip(CircleShape).background(badge).clickable(enabled = !post.author.deleted) { model.profile(post.author) }
                        .padding(start = 5.dp, end = 9.dp, top = 5.dp, bottom = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        CompositionLocalProvider(LocalContentColor provides if (dark) Color.White else Color(0xff171717)) {
                            if (!post.author.deleted) Avatar(post.author, 24.dp)
                            Text(if (post.author.deleted) stringResource(R.string.deleted_author) else post.author.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (multiple) CarouselPages(pager, post.visuals.any { it.video }, Modifier)
                // Equal side widths keep the counter centred regardless of author length and like state.
                Box(if (multiple) Modifier.weight(1f) else Modifier, contentAlignment = Alignment.CenterEnd) {
                    if (reaction.liked) {
                        val liked = stringResource(R.string.liked)
                        Box(Modifier.size(34.dp).background(shade, CircleShape)
                            .clearAndSetSemantics { contentDescription = liked }, contentAlignment = Alignment.Center) {
                            Text("♥", color = Color(0xffe83838), style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
            if (post.gated) IconButton(onClick = { reveal(false) },
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp)) {
                Icon(painterResource(R.drawable.eye_slash), stringResource(R.string.hide),
                    Modifier.size(44.dp).background(shade, CircleShape).padding(11.dp), tint = Color.White)
            }
        }
        if (inDetail && post.gated && post.visuals.isEmpty()) {
            TextButton(onClick = { reveal(false) }) { Text(stringResource(R.string.hide)) }
        }
        if (inDetail && post.visuals.isEmpty()) {
            Text(if (post.author.deleted) stringResource(R.string.deleted_author) else post.author.name, Modifier.clickable(enabled = !post.author.deleted) { model.profile(post.author) }.padding(16.dp),
                style = MaterialTheme.typography.titleMedium)
        }
        if (!inDetail || post.content.isNotBlank()) {
            val appendix = Modifier.captionFrame(edge)
            if (inDetail) {
                SelectionContainer {
                    RichText(text, model::navigate, appendix.padding(horizontal = 12.dp, vertical = 8.dp), small = true, baseUri = post.uri)
                }
            } else {
                RichText(text, model::navigate, appendix.clickable(onClickLabel = stringResource(R.string.open_post)) {
                    model.detail(post, post.visuals.getOrNull(pager.currentPage)?.id.orEmpty())
                }.padding(horizontal = 12.dp, vertical = 8.dp), small = true, preview = true, baseUri = post.uri,
                    actionLabel = post.content.isBlank())
            }
        }
        if (inDetail) {
            PostInformation(post, post.visuals.getOrNull(pager.currentPage), model)
            post.sharedBy?.takeUnless { it.deleted }?.let {
                Text(stringResource(R.string.shared_by, it.name), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            AttachmentLinks(post.attachments.filterNot { it.visual }, Modifier.padding(horizontal = 12.dp))
        }
        ReactionFeedback(reaction) { model.react(post, readOnly = true) }
    }
}

@Composable
internal fun feedBackground() = if (isSystemInDarkTheme()) Color(0xff141414) else Color(0xfff0f0f0)

@Composable
internal fun captionPaper() = if (isSystemInDarkTheme()) Color(0xff1f1f1f) else Color(0xfffefefe)

@Composable
internal fun Modifier.captionFrame(edge: Color, inset: Dp = 9.dp, bottom: Dp = 6.dp): Modifier {
    val radius = 6.dp
    return padding(horizontal = inset).padding(bottom = bottom)
        .fillMaxWidth().clip(RoundedCornerShape(bottomStart = radius, bottomEnd = radius))
        .background(captionPaper())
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
}

// Measure the same three-line appendix without composing protected text, links or semantics.
@Composable
private fun MaskedCaption(source: String, edge: Color) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodySmall
    val text = remember(source) { markdown(source, Color.Unspecified, preview = true) {} }
    Spacer(Modifier.captionFrame(edge).padding(horizontal = 12.dp, vertical = 8.dp)
        .layout { measurable, constraints ->
            val result = measurer.measure(text, style, maxLines = 3, overflow = TextOverflow.Ellipsis,
                constraints = constraints)
            val space = measurable.measure(constraints.copy(minHeight = result.size.height))
            layout(space.width, space.height) { space.place(0, 0) }
        }
        .drawBehind {
            val lines = (size.height / style.lineHeight.toPx()).roundToInt().coerceIn(1, 3)
            val step = size.height / lines
            repeat(lines) { i ->
                val y = step * (i + .5f)
                drawLine(edge.copy(alpha = .09f), Offset(0f, y), Offset(size.width * .72f, y), 5.dp.toPx())
            }
        })
}

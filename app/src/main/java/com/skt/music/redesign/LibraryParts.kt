package com.skt.music.redesign

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.imageLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

val DefaultLibraryTint = Color(0xFF3A3358)
val LooperOrange = Color(0xFFFF7A1A)
val EmptyPlaylistBg = Color(0xFF2A1C14)
val EmptyPlaylistIcon = Color(0xFFE9D5C8)

/** Returns the single shared app ImageLoader (already configured with GIF/WebP decoders & cache caps). */
@Composable
fun rememberGifImageLoader(): ImageLoader {
    val ctx = LocalContext.current.applicationContext
    return remember(ctx) { ctx.imageLoader }
}

/**
 * Page tint derived from the first non-null art URI:
 * darkVibrant mixed 30% with muted, cross-faded 400 ms.
 * Falls back to Looper purple (#3A3358) when no art is available.
 */
@Composable
fun rememberPageTint(artUris: List<String?>): Color {
    val ctx = LocalContext.current
    val motion = LocalMotion.current
    val firstArt = remember(artUris) { artUris.firstOrNull { !it.isNullOrBlank() } }
    val target by produceState(initialValue = DefaultLibraryTint, key1 = firstArt) {
        value = if (firstArt == null) {
            DefaultLibraryTint
        } else {
            val pal = loadArtPalette(ctx, firstArt, 100)
            if (pal == ArtPalette.Default) DefaultLibraryTint
            else lerpColor(pal.darkVibrant, pal.muted, 0.30f)
        }
    }
    val animSpec = if (motion.reduce) snap() else tween<Color>(400, easing = SktEaseInOut)
    val animated by animateColorAsState(targetValue = target, animationSpec = animSpec, label = "pageTint")
    return animated
}

/**
 * Shared Library top bar overlaid above scrolling content.
 * Scroll collapse fraction is read inside graphicsLayer / drawBehind (no recomposition per frame).
 */
@Composable
fun LibraryTopBar(
    onBack: () -> Unit,
    collapseFraction: () -> Float,
    modifier: Modifier = Modifier,
    title: String? = null,
    collapsedContent: (@Composable RowScope.() -> Unit)? = null,
    onSort: (() -> Unit)? = null,
    dimSortWhenCollapsed: Boolean = false,
    onSearch: (() -> Unit)? = null,
    onProfile: (() -> Unit)? = null,
    onAdd: (() -> Unit)? = null,
    alwaysDarkBar: Boolean = false
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val totalH = statusTop + 62.dp

    Box(
        modifier
            .fillMaxWidth()
            .height(totalH + 8.dp)
            .drawBehind {
                val c = if (alwaysDarkBar) 1f else collapseFraction().coerceIn(0f, 1f)
                if (c > 0.005f) {
                    val topAlpha = 0.92f * c
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = topAlpha),
                            0.78f to Color.Black.copy(alpha = topAlpha * 0.94f),
                            1f to Color.Transparent
                        )
                    )
                }
            }
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = statusTop + 8.dp)
                .height(46.dp)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Back circle (46 dp)
            Box(
                Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .bounceClick(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }

            // Collapsed title block
            Box(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp)
                    .graphicsLayer {
                        val c = collapseFraction().coerceIn(0f, 1f)
                        alpha = ((c - 0.7f) / 0.3f).coerceIn(0f, 1f)
                    }
            ) {
                if (collapsedContent != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, content = collapsedContent)
                } else if (title != null) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onSort != null) {
                    Box(
                        Modifier
                            .size(46.dp)
                            .graphicsLayer {
                                val c = collapseFraction().coerceIn(0f, 1f)
                                alpha = ((c - 0.65f) / 0.35f).coerceIn(0f, 1f)
                            }
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (dimSortWhenCollapsed) 0.08f else 0.12f))
                            .bounceClick {
                                if (collapseFraction() > 0.5f) onSort()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Sort,
                            contentDescription = "Sort",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                if (onAdd != null) {
                    TopBarCircle(Icons.Rounded.Add, "Add songs", onAdd)
                }
                if (onSearch != null) {
                    TopBarCircle(Icons.Rounded.Search, "Search", onSearch)
                }
                if (onProfile != null) {
                    TopBarCircle(Icons.Rounded.Person, "Settings", onProfile)
                }
            }
        }
    }
}

@Composable
private fun TopBarCircle(icon: ImageVector, cd: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .bounceClick(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = cd, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

/**
 * CollapsingPage — Looper hero header with tinted gradient, big faded icon silhouette,
 * eyebrow/title/subtitle, optional sort circle, and pure-black scrolling content underneath.
 */
@Composable
fun CollapsingPage(
    tint: Color,
    bigIcon: ImageVector,
    eyebrow: String,
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onSort: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    onProfile: () -> Unit = {},
    extraBottomProvider: () -> Dp = { 0.dp },
    content: LazyListScope.() -> Unit
) {
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val heroHeightDp = 300.dp + statusTop * 0.45f
    val topBarHeightDp = statusTop + 62.dp
    val collapseRangePx = with(density) { (heroHeightDp - topBarHeightDp).coerceAtLeast(1.dp).toPx() }

    val collapseFraction: () -> Float = {
        if (listState.firstVisibleItemIndex > 0) 1f
        else (listState.firstVisibleItemScrollOffset / collapseRangePx).coerceIn(0f, 1f)
    }
    val listPadding = remember(bottomInset, extraBottomProvider) {
        DynamicBottomPaddingValues(
            baseBottom = bottomInset + 24.dp,
            extraBottomProvider = extraBottomProvider
        )
    }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        LazyColumn(
            state = listState,
            contentPadding = listPadding,
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "hero") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(heroHeightDp)
                        .background(
                            Brush.verticalGradient(
                                0f to tint.copy(alpha = 0.55f),
                                0.55f to tint.copy(alpha = 0.30f),
                                1f to Color.Black
                            )
                        )
                ) {
                    // Big faded silhouette icon
                    Icon(
                        imageVector = bigIcon,
                        contentDescription = null,
                        tint = Color.Black.copy(alpha = 0.55f),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = statusTop + 56.dp)
                            .size(154.dp)
                            .graphicsLayer {
                                val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else collapseRangePx
                                val c = collapseFraction()
                                translationY = -off * 0.45f
                                alpha = (1f - c * 1.4f).coerceIn(0f, 1f)
                            }
                    )

                    // Bottom-aligned eyebrow + title + subtitle (+ optional sort button)
                    Row(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 18.dp)
                            .graphicsLayer {
                                val off = if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset.toFloat() else collapseRangePx
                                val c = collapseFraction()
                                translationY = -off * 0.5f
                                alpha = (1f - c * 1.4f).coerceIn(0f, 1f)
                            },
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = eyebrow,
                                color = Color.White.copy(alpha = 0.60f),
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 30.sp
                            )
                            Text(
                                text = title,
                                color = Color.White,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 40.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = subtitle,
                                color = Color.White.copy(alpha = 0.60f),
                                fontSize = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (onSort != null) {
                            Spacer(Modifier.width(12.dp))
                            Box(
                                Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.12f))
                                    .bounceClick(onClick = onSort),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.Sort,
                                    contentDescription = "Sort",
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }

            content()
        }

        LibraryTopBar(
            onBack = onBack,
            collapseFraction = collapseFraction,
            title = title,
            onSort = onSort,
            dimSortWhenCollapsed = onSort != null,
            onSearch = onSearch,
            onProfile = onProfile,
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
}

/**
 * SongRowLib — exact Looper song row used across all Library lists.
 */
@Composable
fun SongRowLib(
    song: SongUi,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    index: Int? = null,
    showIndex: Boolean = false,
    showStar: Boolean = true,
    indexModifier: Modifier = Modifier
) {
    val pal = LocalPalette.current
    val scope = rememberCoroutineScope()
    val motion = LocalMotion.current
    val starScale = remember { Animatable(1f) }
    val activeAccent = remember(pal.accent) { ensureReadable(pal.accent) }

    Row(
        modifier
            .fillMaxWidth()
            .height(78.dp)
            .bounceClick(onClick = onClick)
            .padding(
                start = if (showIndex) 20.dp else 24.dp,
                end = 14.dp
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showIndex && index != null) {
            Box(
                indexModifier.width(24.dp).fillMaxHeight(),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = index.toString(),
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(4.dp))
        }

        // Art 56 dp rounded 8 dp (themed DefaultAlbumArt when missing)
        ArtImage(
            uri = song.artUri,
            modifier = Modifier.size(56.dp),
            shape = RoundedCornerShape(8.dp),
            seed = "${song.id}_${song.title}"
        )

        Spacer(Modifier.width(14.dp))

        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                color = if (isCurrent) activeAccent else Color.White,
                fontSize = 17.sp,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = remember(song.artist, song.album) {
                listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" • ")
            }
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.60f),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (showStar) {
            Box(
                Modifier
                    .size(44.dp)
                    .bounceClick {
                        scope.launch {
                            if (!motion.reduce) {
                                starScale.animateTo(1.25f, tween(90))
                                starScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
                            }
                        }
                        onToggleFavorite()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (song.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = if (song.isFavorite) "Remove from favorites" else "Add to favorites",
                    tint = if (song.isFavorite) LooperOrange else Color.White.copy(alpha = 0.45f),
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            scaleX = starScale.value
                            scaleY = starScale.value
                        }
                )
            }
        }

        Box(
            Modifier
                .size(44.dp)
                .bounceClick(onClick = onMore),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.MoreVert,
                contentDescription = "More options",
                tint = Color.White.copy(alpha = 0.70f),
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

/**
 * ActionRow — Play pill + Shuffle / optional Sort / optional More / optional Info circles.
 */
@Composable
fun ActionRow(
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
    onSort: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    onInfo: (() -> Unit)? = null
) {
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier
                .height(44.dp)
                .widthIn(min = 122.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f))
                .bounceClick(onClick = onPlay)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(6.dp))
            Text("Play", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        }
        ActionCircle(Icons.Rounded.Shuffle, "Shuffle", onShuffle)
        if (onSort != null) ActionCircle(Icons.AutoMirrored.Rounded.Sort, "Sort", onSort)
        if (onMore != null) ActionCircle(Icons.Rounded.MoreHoriz, "More", onMore)
        if (onInfo != null) ActionCircle(Icons.Rounded.Info, "Info", onInfo)
    }
}

@Composable
private fun ActionCircle(icon: ImageVector, cd: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.14f))
            .bounceClick(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = cd, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

/** Sort option definition and Looper SortSheet. */
data class SortOption(
    val id: String,
    val label: String,
    val icon: ImageVector
)

@Composable
fun SortSheet(
    visible: Boolean,
    options: List<SortOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = "Sort By",
    directionLabel: String? = null,
    onToggleDirection: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    val dragY = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 80.dp.toPx() }
    val dismissVelPx = with(density) { 750.dp.toPx() }
    val isLooperStyle = directionLabel != null

    LaunchedEffect(visible) { if (visible) dragY.snapTo(0f) }
    BackHandler(enabled = visible, onBack = onDismiss)

    val fadeInSpec = if (motion.reduce) snap<Float>() else tween(220, easing = EmphasizedDecelerate)
    val fadeOutSpec = if (motion.reduce) snap<Float>() else tween(220, easing = EmphasizedDecelerate)
    val slideInSpec = if (motion.reduce) snap() else tween<IntOffset>(300, easing = EmphasizedDecelerate)
    val slideOutSpec = if (motion.reduce) snap() else tween<IntOffset>(240, easing = SktEaseInOut)

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(fadeInSpec),
        exit = fadeOut(fadeOutSpec),
        modifier = modifier.fillMaxSize()
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxSheetH = maxHeight * 0.78f
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.50f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .heightIn(max = maxSheetH)
                    .animateEnterExit(
                        enter = slideInVertically(slideInSpec) { it },
                        exit = slideOutVertically(slideOutSpec) { it }
                    )
                    .graphicsLayer { translationY = dragY.value.coerceAtLeast(0f) }
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(if (isLooperStyle) Color(0xFF0A0A0A) else Color(0xFF1B1B1B))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            val vt = VelocityTracker()
                            detectVerticalDragGestures(
                                onDragStart = { vt.resetTracking() },
                                onDragEnd = {
                                    val vy = vt.calculateVelocity().y
                                    if (dragY.value >= dismissThresholdPx || vy >= dismissVelPx) onDismiss()
                                    else scope.launch {
                                        dragY.animateTo(0f, if (motion.reduce) snap() else spring(0.8f, 420f))
                                    }
                                },
                                onDragCancel = {
                                    scope.launch {
                                        dragY.animateTo(0f, if (motion.reduce) snap() else spring(0.8f, 420f))
                                    }
                                }
                            ) { change, dy ->
                                change.consume()
                                vt.addPosition(change.uptimeMillis, change.position)
                                scope.launch { dragY.snapTo((dragY.value + dy).coerceAtLeast(0f)) }
                            }
                        }
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(
                                top = if (isLooperStyle) 10.dp else 12.dp,
                                bottom = if (isLooperStyle) 0.dp else 10.dp
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .width(if (isLooperStyle) 40.dp else 36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isLooperStyle) Color(0xFF3A3A3C)
                                    else Color.White.copy(alpha = 0.25f)
                                )
                        )
                    }
                    if (isLooperStyle) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = title,
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            if (directionLabel != null && onToggleDirection != null) {
                                Row(
                                    Modifier
                                        .minimumInteractiveComponentSize()
                                        .height(36.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0xFF1C1C1E))
                                        .bounceClick {
                                            haptic()
                                            onToggleDirection()
                                        }
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SwapVert,
                                        contentDescription = "Toggle sort direction",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = directionLabel,
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 14.dp)
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(options.size, key = { options[it].id }) { i ->
                        val opt = options[i]
                        val selected = opt.id == selectedId
                        val cardBg = if (isLooperStyle) {
                            Color(if (selected) 0xFF1F1F21 else 0xFF141414)
                        } else {
                            Color.White.copy(alpha = if (selected) 0.10f else 0.06f)
                        }
                        val cardHeight = if (isLooperStyle) 56.dp else 52.dp
                        val cardCorner = if (isLooperStyle) 16.dp else 14.dp
                        val iconTint = if (isLooperStyle) {
                            Color(0xFF9A9AA0)
                        } else {
                            Color.White.copy(alpha = if (selected) 0.90f else 0.60f)
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(cardHeight)
                                .clip(RoundedCornerShape(cardCorner))
                                .background(cardBg)
                                .bounceClick {
                                    haptic()
                                    onSelect(opt.id)
                                    scope.launch {
                                        delay(120L)
                                        onDismiss()
                                    }
                                }
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = opt.icon,
                                contentDescription = null,
                                tint = iconTint,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Text(
                                text = opt.label,
                                color = Color.White,
                                fontSize = if (isLooperStyle) 16.sp else 17.sp,
                                fontWeight = if (isLooperStyle) {
                                    FontWeight.Medium
                                } else if (selected) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "Selected",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LooperPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    topOffset: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val state = rememberPullToRefreshState()
    val haptic = rememberHaptic()
    val density = LocalDensity.current
    var thresholdCrossed by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        snapshotFlow { state.distanceFraction >= 1f }
            .distinctUntilChanged()
            .collect { crossed ->
                if (crossed && !isRefreshing && !thresholdCrossed) {
                    haptic()
                }
                thresholdCrossed = crossed
            }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        state = state,
        modifier = modifier,
        indicator = {
            val showIndicator by remember {
                derivedStateOf { isRefreshing || state.distanceFraction > 0.01f }
            }
            if (showIndicator) {
                val p = if (isRefreshing) 1f else state.distanceFraction.coerceIn(0f, 1.25f)
                val clamped = p.coerceIn(0f, 1f)
                val scale = lerp(0.6f, 1f, clamped)
                val translatePx = p * with(density) { 72.dp.toPx() }
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(10f)
                        .padding(top = topOffset)
                        .graphicsLayer {
                            translationY = translatePx
                            scaleX = scale
                            scaleY = scale
                            alpha = if (isRefreshing) 1f else (p / 0.25f).coerceIn(0f, 1f)
                        }
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2A2A2C)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        CircularProgressIndicator(
                            progress = { clamped },
                            color = Color.White,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        },
        content = content
    )
}

/**
 * Reusable Playlist cover artwork:
 * Animated GIF/WebP cover (if enabled) > static coverUri > 2x2 mosaic of first 4 arts > single art > brown empty tile.
 */
@Composable
fun PlaylistArtTile(
    playlist: PlaylistUi,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    iconSize: Dp = 48.dp,
    preferAnimated: Boolean = true
) {
    val animUri = if (preferAnimated) playlist.animatedCoverUri else null
    val staticUri = playlist.coverUri
    val nonNullArts = remember(playlist.arts) { playlist.arts.filterNotNull() }

    Box(modifier.clip(shape), contentAlignment = Alignment.Center) {
        when {
            !animUri.isNullOrBlank() -> {
                val loader = rememberGifImageLoader()
                AsyncImage(
                    model = animUri,
                    imageLoader = loader,
                    contentDescription = playlist.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            !staticUri.isNullOrBlank() -> {
                ArtImage(staticUri, Modifier.fillMaxSize(), RectangleShape)
            }
            nonNullArts.size >= 4 -> {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        ArtImage(nonNullArts[0], Modifier.weight(1f).fillMaxHeight(), RectangleShape)
                        ArtImage(nonNullArts[1], Modifier.weight(1f).fillMaxHeight(), RectangleShape)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        ArtImage(nonNullArts[2], Modifier.weight(1f).fillMaxHeight(), RectangleShape)
                        ArtImage(nonNullArts[3], Modifier.weight(1f).fillMaxHeight(), RectangleShape)
                    }
                }
            }
            nonNullArts.isNotEmpty() -> {
                ArtImage(nonNullArts[0], Modifier.fillMaxSize(), RectangleShape)
            }
            else -> {
                DefaultAlbumArt(
                    modifier = Modifier.fillMaxSize(),
                    seed = "playlist_${playlist.id}_${playlist.name}",
                    shape = RectangleShape
                )
            }
        }
    }
}

/** Empty state helper centered nicely inside a LazyColumn. */
@Composable
fun LibraryEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    if (!LocalSongsLoaded.current) return
    Column(
        modifier
            .fillMaxWidth()
            .padding(vertical = 64.dp, horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.35f),
            modifier = Modifier.size(44.dp)
        )
        Text(
            text = title,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.50f),
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}


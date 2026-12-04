package app.reelbox.tv.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.Graph
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Kind
import app.reelbox.tv.data.Quality
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.LocalAppearance
import coil.compose.AsyncImage

/** Darkens the lower part of a poster so badges, progress and the artwork's own text sit on calm ground. */
private val PosterScrim = Brush.verticalGradient(listOf(Color.Transparent, Color(0x990B0A08)))

/**
 * D-pad friendly clickable. On focus it lifts slightly and lights up with a thin accent ring and a
 * soft halo of the same colour around it. Scale, ring and halo are read in the draw phase only,
 * so the animation never recomposes the content.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    shape: Shape = GoldTokens.ShapeM,
    focusScale: Float = 1.06f,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    // OK-key bookkeeping (plain fields: only read in the key handler, never in composition).
    val ok = remember { OkKeyState() }
    val lit by animateFloatAsState(
        if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing),
        label = "focus",
    )
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier
            .graphicsLayer {
                val s = 1f + (focusScale - 1f) * lit
                scaleX = s
                scaleY = s
            }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused?.invoke() else ok.reset()
            }
            // OK on a remote. Only a press that *started here* counts: when a dialog or screen opens while OK
            // is still held (hold OK → options dialog), that hold's repeats and its release land on the new
            // screen's first button and used to press it ("Watch", "Add to favourites"…). Those are swallowed.
            // With a long-press action we handle OK fully ourselves: the first repeat is the long press (once),
            // otherwise the release is the click; nothing reaches combinedClickable, so its own key long-press
            // can't fire a second time.
            .onPreviewKeyEvent { e ->
                val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (!isOk) return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> when {
                        e.nativeKeyEvent.repeatCount == 0 -> {
                            ok.down = true
                            ok.longFired = false
                            onLongClick != null
                        }
                        !ok.down -> true // a hold that began before this got focus
                        onLongClick != null -> {
                            if (!ok.longFired) { ok.longFired = true; onLongClick() }
                            true
                        }
                        else -> false
                    }
                    KeyEventType.KeyUp -> {
                        val pressedHere = ok.down
                        val wasLong = ok.longFired
                        ok.reset()
                        when {
                            !pressedHere -> true // release of a press that began elsewhere
                            onLongClick == null -> false // combinedClickable turns it into the click
                            wasLong -> true
                            else -> { onClick(); true }
                        }
                    }
                    else -> false
                }
            }
            .drawWithContent {
                val t = lit
                if (t < 0.01f) {
                    drawContent()
                } else {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    // Halo first (its inner half ends up under the content), then the content, then the ring.
                    drawOutline(outline, accent.copy(alpha = GoldTokens.FocusHaloAlpha * t), style = Stroke(GoldTokens.FocusHalo.toPx()))
                    drawContent()
                    drawOutline(outline, accent.copy(alpha = t), style = Stroke(GoldTokens.FocusRing.toPx()))
                }
            }
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) { content(focused) }
}

/** Whether the OK key went down on this item, and whether that hold already fired the long press. */
private class OkKeyState {
    var down = false
    var longFired = false
    fun reset() { down = false; longFired = false }
}

@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onFocused: (() -> Unit)? = null,
) {
    Focusable(onClick, modifier, onFocused = onFocused, shape = GoldTokens.Pill, focusScale = 1.05f) { focused ->
        val accent = MaterialTheme.colorScheme.primary
        val fill = when {
            focused -> Modifier.background(GoldTokens.accentBrush(accent))
            primary -> Modifier.background(accent.copy(alpha = 0.22f)).border(1.dp, accent.copy(alpha = 0.6f), GoldTokens.Pill)
            else -> Modifier.background(Color.White.copy(alpha = 0.08f))
        }
        Box(fill.padding(horizontal = 20.dp, vertical = 10.dp)) {
            Text(
                text, color = if (focused) GoldTokens.onAccent(accent) else GoldTokens.TextHi,
                fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp, maxLines = 1,
            )
        }
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Focusable(onClick, modifier, shape = GoldTokens.Pill, focusScale = 1.05f) { focused ->
        val accent = MaterialTheme.colorScheme.primary
        val fill = when {
            focused -> Modifier.background(GoldTokens.accentBrush(accent))
            selected -> Modifier.background(accent.copy(alpha = 0.22f)).border(1.dp, accent.copy(alpha = 0.7f), GoldTokens.Pill)
            else -> Modifier.background(Color.White.copy(alpha = 0.06f))
        }
        Box(fill.padding(horizontal = 14.dp, vertical = 7.dp)) {
            Text(
                text, fontSize = 13.sp, maxLines = 1,
                color = when {
                    focused -> GoldTokens.onAccent(accent)
                    selected -> GoldTokens.TextHi
                    else -> GoldTokens.TextDim
                },
                fontWeight = if (focused || selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier.padding(start = 4.dp, bottom = 8.dp, top = 14.dp),
        style = MaterialTheme.typography.titleMedium, color = GoldTokens.TextHi, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
fun RatingBadge(value: Double?, source: String? = null, modifier: Modifier = Modifier) {
    if (value == null) return
    Row(modifier.background(GoldTokens.Ink.copy(alpha = 0.75f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text("★ " + "%.1f".format(value), color = GoldTokens.GoldMid, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        if (source != null) Text(" $source", color = GoldTokens.TextDim, fontSize = 10.sp)
    }
}

@Composable
fun QualityBadge(q: Quality, modifier: Modifier = Modifier) {
    if (q == Quality.UNKNOWN) return
    Text(
        q.label,
        modifier.background(GoldTokens.Ink.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
            .border(1.dp, GoldTokens.LineStrong, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        color = GoldTokens.GoldLight, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 0.4.sp,
    )
}

/** Poster (2:3) for movies/series, logo tile (16:9) for live channels. */
@Composable
fun PosterCard(
    item: CatalogItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    progress: Float? = null,
    number: Int? = null,
    baseWidth: Dp = 130.dp,
    /** Title under the poster; compact rows leave it out (the hero above shows the focused title). */
    showTitle: Boolean = true,
) {
    val lib = Graph.library
    val appearance = LocalAppearance.current
    Graph.meta.version.collectAsState().value // recompose when metadata arrives
    val width = baseWidth * appearance.cardScale
    val isLive = item.kind == Kind.LIVE
    val accent = MaterialTheme.colorScheme.primary
    var cardFocused by remember { mutableStateOf(false) }
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        if (number != null) {
            // Big numeral in the accent gradient, kept faint so the poster stays the subject.
            Text(
                "$number", Modifier.padding(end = 2.dp),
                style = TextStyle(
                    brush = GoldTokens.accentBrush(accent), alpha = 0.38f,
                    fontSize = (width.value * 0.55f).sp, fontWeight = FontWeight.Black, letterSpacing = (-3).sp,
                ),
            )
        }
        Column(Modifier.width(if (isLive) width * 1.4f else width).onFocusChanged { cardFocused = it.hasFocus }) {
            Focusable(
                onClick = { onClick() },
                onLongClick = onLongClick,
                onFocused = {
                    Graph.meta.request(item)
                    onFocused?.invoke()
                },
                modifier = Modifier.fillMaxWidth().aspectRatio(if (isLive) 16f / 9f else 2f / 3f),
            ) {
                Box(Modifier.fillMaxSize().background(GoldTokens.Raised)) {
                    val img = lib.poster(item)
                    if (img != null) {
                        AsyncImage(
                            model = img, contentDescription = item.title,
                            contentScale = if (isLive) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().padding(if (isLive) 12.dp else 0.dp),
                        )
                        if (!isLive) {
                            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.32f).background(PosterScrim))
                        }
                    } else {
                        Text(
                            item.title, Modifier.align(Alignment.Center).padding(10.dp),
                            textAlign = TextAlign.Center, maxLines = 4,
                            color = GoldTokens.TextDim, style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    Row(Modifier.align(Alignment.TopStart).padding(6.dp)) { QualityBadge(item.bestQuality) }
                    if (appearance.showRatings && !isLive) {
                        val r = lib.rating(item)
                        RatingBadge(r?.value, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                    }
                    if (progress != null && progress > 0f) {
                        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(GoldTokens.Ink.copy(alpha = 0.6f))) {
                            Box(Modifier.fillMaxWidth(progress).height(3.dp).background(accent))
                        }
                    }
                    // Hairline frame so dark posters don't melt into the background.
                    Box(Modifier.fillMaxSize().border(1.dp, GoldTokens.Line, GoldTokens.ShapeM))
                }
            }
            if (showTitle) {
                Text(
                    item.title, Modifier.padding(top = 7.dp, start = 2.dp), fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (cardFocused) GoldTokens.TextHi else GoldTokens.TextDim,
                    fontWeight = if (cardFocused) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
fun ItemRow(
    row: app.reelbox.tv.data.Library.Row,
    onClick: (CatalogItem) -> Unit,
    onFocused: (CatalogItem) -> Unit = {},
    onLongClick: ((CatalogItem) -> Unit)? = null,
    progress: (CatalogItem) -> Float? = { null },
    /** Netflix-style density for Home / Movies / Series: small title, ~100dp posters, no caption. */
    compact: Boolean = false,
) {
    if (row.items.isEmpty()) return
    val gutter = if (compact) CompactGutter else GoldTokens.Gutter
    Column {
        if (compact) {
            Text(
                row.title, Modifier.padding(start = gutter + 2.dp, top = 4.dp),
                fontSize = 15.sp, color = GoldTokens.TextHi, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        } else {
            SectionTitle(row.title, Modifier.padding(start = gutter))
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = gutter, vertical = 8.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(if (compact) 10.dp else GoldTokens.Gap),
        ) {
            itemsIndexed(row.items, key = { i, x -> "$i-${x.key}" }) { i, item ->
                PosterCard(
                    item, onClick = { onClick(item) }, onFocused = { onFocused(item) },
                    onLongClick = onLongClick?.let { f -> { f(item) } },
                    progress = progress(item), number = if (row.numbered) i + 1 else null,
                    baseWidth = if (compact) CompactPosterWidth else 130.dp,
                    showTitle = !compact,
                )
            }
        }
    }
}

/** Left edge of compact rows and the hero on Home / Movies / Series. */
val CompactGutter = 28.dp
/** Poster width in compact rows: three rows fit on a 540dp-tall TV screen with a small hero. */
val CompactPosterWidth = 100.dp

/** Full-bleed background image with a soft vignette so text on top always reads. */
@Composable
fun Backdrop(url: String?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.6f)
        }
        val bg = MaterialTheme.colorScheme.background
        // Left: solid where the title sits, fading out across the picture.
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(0f to bg, 0.32f to bg.copy(alpha = 0.85f), 0.62f to bg.copy(alpha = 0.25f), 1f to Color.Transparent),
            ),
        )
        // Top and bottom: a light veil at the top; the rows sit on solid ground at the bottom.
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to bg.copy(alpha = 0.45f), 0.22f to Color.Transparent, 0.5f to bg.copy(alpha = 0.55f), 0.78f to bg),
            ),
        )
    }
}

@Composable
fun Centered(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = GoldTokens.TextDim, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

package app.reelbox.tv.ui.components

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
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
import app.reelbox.tv.ui.LocalAppearance
import coil.compose.AsyncImage

/** D-pad friendly clickable: scales up and draws an accent border when focused. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Focusable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocused: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(10.dp),
    focusScale: Float = 1.06f,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var longFired by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) focusScale else 1f, label = "focusScale")
    val accent = MaterialTheme.colorScheme.primary
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused?.invoke()
            }
            // Holding OK on a remote arrives as repeated key-downs; treat the first repeat as a long press
            // and swallow the rest (including the key-up) so it doesn't also count as a click.
            .onPreviewKeyEvent { e ->
                val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                if (onLongClick == null || !isOk) return@onPreviewKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown ->
                        if (e.nativeKeyEvent.repeatCount > 0) {
                            if (!longFired) { longFired = true; onLongClick() }
                            true
                        } else { longFired = false; false }
                    KeyEventType.KeyUp -> if (longFired) { longFired = false; true } else false
                    else -> false
                }
            }
            .then(if (focused) Modifier.border(3.dp, accent, shape) else Modifier)
            .clip(shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) { content(focused) }
}

@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onFocused: (() -> Unit)? = null,
) {
    Focusable(onClick, modifier, onFocused = onFocused, shape = RoundedCornerShape(50), focusScale = 1.05f) { focused ->
        val bg = when {
            focused -> Color.White
            primary -> MaterialTheme.colorScheme.primary
            else -> Color.White.copy(alpha = 0.12f)
        }
        Box(Modifier.background(bg).padding(horizontal = 20.dp, vertical = 10.dp)) {
            Text(text, color = if (focused) Color.Black else Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Focusable(onClick, modifier, shape = RoundedCornerShape(50), focusScale = 1.05f) { focused ->
        val bg = when {
            focused -> Color.White
            selected -> MaterialTheme.colorScheme.primary
            else -> Color.White.copy(alpha = 0.08f)
        }
        Box(Modifier.background(bg).padding(horizontal = 14.dp, vertical = 7.dp)) {
            Text(text, color = if (focused) Color.Black else Color.White, fontSize = 13.sp, maxLines = 1)
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 4.dp, bottom = 8.dp, top = 14.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
fun RatingBadge(value: Double?, source: String? = null, modifier: Modifier = Modifier) {
    if (value == null) return
    Row(modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text("★ " + "%.1f".format(value), color = Color(0xFFFFC94D), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        if (source != null) Text(" $source", color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
    }
}

@Composable
fun QualityBadge(q: Quality, modifier: Modifier = Modifier) {
    if (q == Quality.UNKNOWN) return
    Text(
        q.label, modifier.background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
        color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Black,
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
) {
    val lib = Graph.library
    val appearance = LocalAppearance.current
    Graph.meta.version.collectAsState().value // recompose when metadata arrives
    val width = baseWidth * appearance.cardScale
    val isLive = item.kind == Kind.LIVE
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        if (number != null) {
            Text(
                "$number", fontSize = (width.value * 0.55f).sp, fontWeight = FontWeight.Black,
                color = Color.White.copy(alpha = 0.18f), modifier = Modifier.padding(end = 2.dp),
            )
        }
        Column(Modifier.width(if (isLive) width * 1.4f else width)) {
            Focusable(
                onClick = { onClick() },
                onLongClick = onLongClick,
                onFocused = {
                    Graph.meta.request(item)
                    onFocused?.invoke()
                },
                modifier = Modifier.fillMaxWidth().aspectRatio(if (isLive) 16f / 9f else 2f / 3f),
            ) {
                Box(Modifier.fillMaxSize().background(Color(0xFF1C1C24))) {
                    val img = lib.poster(item)
                    if (img != null) {
                        AsyncImage(
                            model = img, contentDescription = item.title,
                            contentScale = if (isLive) ContentScale.Fit else ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().padding(if (isLive) 12.dp else 0.dp),
                        )
                    } else {
                        Text(
                            item.title, Modifier.align(Alignment.Center).padding(8.dp),
                            textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, maxLines = 4,
                        )
                    }
                    Row(Modifier.align(Alignment.TopStart).padding(6.dp)) { QualityBadge(item.bestQuality) }
                    if (appearance.showRatings && !isLive) {
                        val r = lib.rating(item)
                        RatingBadge(r?.value, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                    }
                    if (progress != null && progress > 0f) {
                        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.Black.copy(alpha = 0.6f))) {
                            Box(Modifier.fillMaxWidth(progress).height(4.dp).background(MaterialTheme.colorScheme.primary))
                        }
                    }
                }
            }
            Text(
                item.title, Modifier.padding(top = 6.dp, start = 2.dp), fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White.copy(alpha = 0.85f),
            )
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
) {
    if (row.items.isEmpty()) return
    Column {
        SectionTitle(row.title, Modifier.padding(start = 40.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 40.dp, vertical = 8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
            itemsIndexed(row.items, key = { i, x -> "$i-${x.key}" }) { i, item ->
                PosterCard(
                    item, onClick = { onClick(item) }, onFocused = { onFocused(item) },
                    onLongClick = onLongClick?.let { f -> { f(item) } },
                    progress = progress(item), number = if (row.numbered) i + 1 else null,
                )
            }
        }
    }
}

/** Full-bleed background image with gradients so text on top stays readable. */
@Composable
fun Backdrop(url: String?, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), alpha = 0.55f)
        }
        val bg = MaterialTheme.colorScheme.background
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(bg, bg.copy(alpha = 0.7f), Color.Transparent))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, bg.copy(alpha = 0.5f), bg))))
    }
}

@Composable
fun Centered(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center)
    }
}

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

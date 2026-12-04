package app.reelbox.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbox.tv.data.Avatars
import app.reelbox.tv.data.Profile
import coil.compose.AsyncImage

/** A profile's photo if one was uploaded, otherwise its coloured square with the first letter. */
@Composable
fun ProfileAvatar(
    p: Profile?,
    modifier: Modifier = Modifier,
    size: Dp? = null,
    corner: Dp = 8.dp,
    letterSize: TextUnit = 16.sp,
) {
    val ctx = LocalContext.current
    val photo = remember(p?.avatar) { Avatars.file(ctx, p?.avatar) }
    val shape = RoundedCornerShape(corner)
    Box(
        (if (size != null) modifier.size(size) else modifier).clip(shape).background(Color(p?.color ?: 0xFF555555)),
        contentAlignment = Alignment.Center,
    ) {
        Text(p?.name?.take(1)?.uppercase() ?: "?", fontSize = letterSize, fontWeight = FontWeight.Black, color = Color.White)
        if (photo != null) {
            AsyncImage(model = photo, contentDescription = p?.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

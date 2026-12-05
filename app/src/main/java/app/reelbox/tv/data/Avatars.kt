package app.reelbox.tv.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.reelbox.tv.Graph
import java.io.File
import java.io.FileOutputStream

/** Profile photos: uploaded from a phone (Phone remote → Profiles), stored small in the app's files. */
object Avatars {
    private const val SIZE = 384

    fun dir(ctx: Context) = File(ctx.filesDir, "avatars").apply { mkdirs() }

    fun file(ctx: Context, name: String?): File? =
        name?.takeIf { it.isNotBlank() && !it.contains('/') }?.let { File(dir(ctx), it) }?.takeIf { it.exists() }

    /** Decode, centre-crop to a square, shrink and save; returns false if the bytes aren't an image. */
    fun save(ctx: Context, profileId: String, bytes: ByteArray): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return false
        val side = minOf(src.width, src.height)
        val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val scaled = if (side > SIZE) Bitmap.createScaledBitmap(square, SIZE, SIZE, true) else square
        val safeId = profileId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(40)
        val name = "$safeId-${System.currentTimeMillis()}.jpg"
        val out = File(dir(ctx), name)
        FileOutputStream(out).use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        if (scaled !== square) scaled.recycle()
        if (square !== src) square.recycle()
        src.recycle()
        var old: String? = null
        Graph.store.update { st ->
            st.copy(profiles = st.profiles.map { if (it.id == profileId) { old = it.avatar; it.copy(avatar = name) } else it })
        }
        old?.let { file(ctx, it)?.delete() }
        // Keep the reinstall backup in step, so the photo survives too.
        Thread { runCatching { Graph.store.backupNow() } }.start()
        return true
    }

    fun remove(ctx: Context, profileId: String) {
        var old: String? = null
        Graph.store.update { st ->
            st.copy(profiles = st.profiles.map { if (it.id == profileId) { old = it.avatar; it.copy(avatar = null) } else it })
        }
        old?.let { file(ctx, it)?.delete() }
    }
}

package app.reelbox.tv.data

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Coil set up for TV sticks with 1–2 GB of RAM: a bounded bitmap cache, posters and logos cached on
 * disk (IPTV logo servers often send no-cache headers, which are ignored), RGB_565 for opaque images
 * on low-RAM devices, and no crossfade animations.
 */
object ImageLoaders {

    /** Fire TV Sticks (1–2 GB) and anything Android itself calls low-RAM. */
    fun isLowRam(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        if (am.isLowRamDevice) return true
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return (info.totalMem in 1 until LOW_RAM_BYTES) || am.memoryClass <= 192
    }

    fun create(context: Context): ImageLoader {
        val app = context.applicationContext
        val low = isLowRam(app)
        val diskBytes = run {
            val free = runCatching { StatFs(app.cacheDir.path).availableBytes }.getOrDefault(0L)
            (free / 50).coerceIn(MIN_DISK, if (low) 96L * MB else 192L * MB)
        }
        return ImageLoader.Builder(app)
            .memoryCache {
                MemoryCache.Builder(app)
                    .maxSizePercent(if (low) 0.15 else 0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(app.cacheDir, "image_cache"))
                    .maxSizeBytes(diskBytes)
                    .build()
            }
            .okHttpClient {
                // Shares the app's connection pool; short timeouts so a dead logo host can't pile up requests.
                Net.client.newBuilder()
                    .readTimeout(20, TimeUnit.SECONDS)
                    .addInterceptor { chain ->
                        chain.proceed(chain.request().newBuilder().header("User-Agent", Net.USER_AGENT).build())
                    }
                    .build()
            }
            .respectCacheHeaders(false)
            .allowRgb565(low)
            .crossfade(false)
            .build()
    }

    private const val MB = 1024L * 1024L
    private const val MIN_DISK = 16L * MB
    private const val LOW_RAM_BYTES = 3L * 1024L * MB
}

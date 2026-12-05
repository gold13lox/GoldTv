package app.reelbox.tv

import kotlinx.coroutines.launch
import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import app.reelbox.tv.data.CatalogRepository
import app.reelbox.tv.data.ChannelHealth
import app.reelbox.tv.data.EpgRepo
import app.reelbox.tv.data.ImageLoaders
import app.reelbox.tv.data.Library
import app.reelbox.tv.data.MetadataRepo
import app.reelbox.tv.data.UserStore

/** Manual dependency graph: small app, no DI framework needed. */
object Graph {
    lateinit var store: UserStore
    lateinit var catalog: CatalogRepository
    lateinit var meta: MetadataRepo
    lateinit var epg: EpgRepo
    lateinit var library: Library
    lateinit var health: ChannelHealth
}

class App : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        app.reelbox.tv.data.CrashReports.install(this)
        Graph.store = UserStore(this)
        Graph.catalog = CatalogRepository(this)
        Graph.meta = MetadataRepo(this, Graph.store)
        Graph.epg = EpgRepo(this)
        Graph.library = Library(Graph.catalog, Graph.meta, Graph.store)
        Graph.health = ChannelHealth(this)
        // Installs from before the gold redesign saved the old red default: switch those to gold once.
        Graph.store.updateSettings { s ->
            if (s.designVersion >= 1) s
            else s.copy(accent = if (s.accent == 0xFFE50914) 0xFFF2C24B else s.accent, designVersion = 1)
        }
        app.reelbox.tv.net.NetworkMonitor.start(this)
        app.reelbox.tv.data.Updater.start(this)
        // Live TV's per-playlist index (countries, types, smart order) is kept on disk so later starts just read it.
        app.reelbox.tv.ui.screens.live.LiveIndexStore.dir = filesDir
        // Sort live channels into countries/types in the background whenever a playlist loads,
        // so Live TV opens straight into the country view.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            Graph.catalog.catalog.collect { c ->
                runCatching { app.reelbox.tv.ui.screens.live.Countries.warm(c.live) }
            }
        }
        app.reelbox.tv.data.CrashReports.uploadPending()
        app.reelbox.tv.data.PhoneRemoteServer.install(this)
        app.reelbox.tv.data.trakt.TraktSync.start(this)
    }

    /** Coil singleton tuned for low-RAM TV sticks (bounded memory cache, disk cache, RGB_565). */
    override fun newImageLoader(): ImageLoader = ImageLoaders.create(this)
}

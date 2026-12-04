package app.reelbox.tv

import android.app.Application
import app.reelbox.tv.data.CatalogRepository
import app.reelbox.tv.data.EpgRepo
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
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.store = UserStore(this)
        Graph.catalog = CatalogRepository(this)
        Graph.meta = MetadataRepo(this, Graph.store)
        Graph.epg = EpgRepo(this)
        Graph.library = Library(Graph.catalog, Graph.meta, Graph.store)
        app.reelbox.tv.net.NetworkMonitor.start(this)
    }
}

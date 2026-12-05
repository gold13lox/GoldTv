package app.reelbox.tv.data

import app.reelbox.tv.Graph

/**
 * Live channels watched most recently (newest first): the "Recent" group in Live TV and the
 * last-channel button in the player. Kept in the settings file, so it survives restarts.
 */
object Recents {
    private const val MAX = 30

    fun list(): List<String> = Graph.store.state.value.settings.recentChannels

    /** Call once a channel has really been watched (a few seconds), not for every zap. */
    fun add(key: String) {
        Graph.store.updateSettings { s ->
            if (s.recentChannels.firstOrNull() == key) s
            else s.copy(recentChannels = (listOf(key) + s.recentChannels.filter { it != key }).take(MAX))
        }
    }

    /** The most recently watched channel that isn't [current]. */
    fun previous(current: String?): String? = list().firstOrNull { it != current }

    fun clear() = Graph.store.updateSettings { it.copy(recentChannels = emptyList()) }
}

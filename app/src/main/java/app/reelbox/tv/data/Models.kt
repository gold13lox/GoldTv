package app.reelbox.tv.data

import kotlinx.serialization.Serializable

enum class SourceType { XTREAM, M3U }

@Serializable
data class SourceConfig(
    val type: SourceType,
    val name: String,
    val url: String,
    val username: String = "",
    val password: String = "",
    /** Optional XMLTV guide URL. Xtream sources fall back to the provider's xmltv.php. */
    val epgUrl: String = "",
)

enum class Kind { LIVE, MOVIE, SERIES }

enum class Quality(val rank: Int, val label: String) {
    UHD(4, "4K"), FHD(3, "FHD"), HD(2, "HD"), SD(1, "SD"), UNKNOWN(0, "")
}

/** One playable copy of a title. The same movie often exists 2–4 times in a playlist. */
@Serializable
data class StreamVariant(
    val url: String,
    val quality: Quality,
    val rawName: String,
    val category: String = "",
    val streamId: Int? = null,
)

@Serializable
data class Episode(
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val plot: String? = null,
    val still: String? = null,
    val durationSecs: Int? = null,
    val rating: Double? = null,
    val variants: List<StreamVariant>,
)

/** A deduplicated title (movie / series / channel) with all of its source variants. */
@Serializable
data class CatalogItem(
    val key: String,
    val kind: Kind,
    val title: String,
    val year: Int? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val plot: String? = null,
    val genres: List<String> = emptyList(),
    val providerRating: Double? = null,
    val tmdbId: Int? = null,
    val variants: List<StreamVariant> = emptyList(),
    /** Xtream series ids (one per duplicate entry); episodes are fetched on demand. */
    val seriesIds: List<Int> = emptyList(),
    /** M3U playlists list episodes inline, so they're grouped at load time. */
    val episodes: List<Episode> = emptyList(),
    val categories: List<String> = emptyList(),
    val epgId: String? = null,
    val archiveDays: Int = 0,
    val adult: Boolean = false,
    val added: Long = 0,
    val number: Int? = null,
    val cast: List<String> = emptyList(),
    val director: String? = null,
) {
    val bestQuality: Quality get() = variants.maxByOrNull { it.quality.rank }?.quality ?: Quality.UNKNOWN
}

@Serializable
data class Catalog(
    val live: List<CatalogItem> = emptyList(),
    val movies: List<CatalogItem> = emptyList(),
    val series: List<CatalogItem> = emptyList(),
    val loadedAt: Long = 0,
) {
    @kotlinx.serialization.Transient
    val byKey: Map<String, CatalogItem> = HashMap<String, CatalogItem>((live.size + movies.size + series.size) * 4 / 3 + 16).also { m ->
        // Filled directly (no 100k-entry temporary list); a later duplicate key wins, as before.
        for (i in live) m[i.key] = i
        for (i in movies) m[i.key] = i
        for (i in series) m[i.key] = i
    }
    val isEmpty get() = live.isEmpty() && movies.isEmpty() && series.isEmpty()
}

// ---------------- Metadata ----------------

@Serializable
data class PersonRef(val id: Int = 0, val name: String, val role: String? = null, val photo: String? = null)

@Serializable
data class Meta(
    val tmdbId: Int? = null,
    val mediaType: String = "",
    val title: String? = null,
    val overview: String? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    val genres: List<String> = emptyList(),
    val year: Int? = null,
    val imdbId: String? = null,
    val imdb: Double? = null,
    val rottenTomatoes: Int? = null,
    val tmdb: Double? = null,
    /** Number of TMDB votes behind [tmdb]; 0 = unknown. Used to ignore ratings from a handful of votes. */
    val tmdbVotes: Int = 0,
    /** Streaming services carrying this title (see [Services]); empty = unknown. */
    val services: List<String> = emptyList(),
    /** Version of the metadata format; older cached entries are fetched again once. */
    val schema: Int = 0,
    val cast: List<PersonRef> = emptyList(),
    val directors: List<PersonRef> = emptyList(),
    val runtimeMin: Int? = null,
    /** TMDB `original_language` (ISO 639-1, e.g. "en", "ar", "ko"); null = unknown. */
    val originalLanguage: String? = null,
    /** TMDB `spoken_languages` (ISO 639-1 codes). */
    val spokenLanguages: List<String> = emptyList(),
    /** Number of IMDb votes behind [imdb] (from OMDb); 0 = unknown. */
    val imdbVotes: Int = 0,
    val seasons: Int? = null,
    val fetchedAt: Long = 0,
    val notFound: Boolean = false,
)

data class EpisodeMeta(
    val name: String?,
    val overview: String?,
    val still: String?,
    val tmdb: Double?,
    val imdb: Double?,
)

data class PersonDetails(
    val id: Int,
    val name: String,
    val bio: String?,
    val photo: String?,
    val credits: List<Credit>,
)

data class Credit(val tmdbId: Int, val mediaType: String, val title: String, val year: Int?, val role: String?)

// ---------------- EPG ----------------

@Serializable
data class Programme(val start: Long, val stop: Long, val title: String, val desc: String? = null)

// ---------------- User data ----------------

@Serializable
data class Profile(
    val id: String,
    val name: String,
    val color: Long,
    val isKid: Boolean = false,
    val pin: String? = null,
    val hideAdult: Boolean = true,
    val blockedGenres: Set<String> = emptySet(),
    /** Photo file name in filesDir/avatars (uploaded from the phone remote); null = coloured letter. */
    val avatar: String? = null,
)

@Serializable
data class WatchEntry(
    val itemKey: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
    val episodeId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

@Serializable
data class TrackPref(val audioLang: String? = null, val subtitleLang: String? = null, val subtitlesOff: Boolean = false)

/** Learned per show: where the intro sits and how long the end credits are. */
@Serializable
data class SkipMarks(val introStartMs: Long? = null, val introEndMs: Long? = null, val creditsLengthMs: Long? = null)

@Serializable
data class ProfileData(
    val history: Map<String, WatchEntry> = emptyMap(),
    val episodeProgress: Map<String, Float> = emptyMap(),
    val favorites: Set<String> = emptySet(),
    val trackPrefs: Map<String, TrackPref> = emptyMap(),
)

enum class RecStatus { SCHEDULED, RECORDING, DONE, FAILED, CANCELLED }

@Serializable
data class Recording(
    val id: String,
    val title: String,
    val channelKey: String,
    val url: String,
    val startAt: Long,
    val endAt: Long,
    val file: String,
    val status: RecStatus = RecStatus.SCHEDULED,
    val error: String? = null,
)

@Serializable
data class AppSettings(
    val tmdbKey: String = "",
    val omdbKey: String = "",
    val metadataLanguage: String = "en-US",
    val enrichInBackground: Boolean = true,
    // Appearance
    val accent: Long = 0xFFF2C24B, // GoldTv gold (ui.GOLD_ACCENT)
    /** One-time look migrations already applied (1 = switched the old red default to gold). */
    val designVersion: Int = 0,
    val cardScale: Float = 1f,
    val fontScale: Float = 1f,
    val fontFamily: String = "sans",
    val showRatingsOnCards: Boolean = true,
    // Playback
    val autoNextEpisode: Boolean = true,
    val autoSkipIntro: Boolean = false,
    val audioPassthrough: Boolean = false,
    val maxQuality: Quality = Quality.UHD,
    val liveFormat: String = "ts",
    val showProviderCategories: Boolean = false,
    // Smooth playback (anti-lag)
    /** "low" = fast zapping, small buffer; "balanced"; "max" = large buffer for flaky providers/VPN. */
    val bufferPreset: String = "balanced",
    /** "auto" | "hardware" | "software" video decoding. */
    val decoderMode: String = "auto",
    val frameRateMatching: Boolean = false,
    val showStreamStats: Boolean = false,
    /** Custom User-Agent sent to the provider; blank = app default. */
    val userAgent: String = "",
    // VPN (NordVPN or any other)
    val showVpnBadge: Boolean = true,
    /** Refuse to start playback while no VPN is active. */
    val requireVpn: Boolean = false,
    // Live TV extras
    /** Hide channels that keep failing to play (they come back automatically when they work again). */
    val hideDeadChannels: Boolean = true,
    /** Live TV groups: "country" (TiviMate-style: Canada, United States, UK… with their categories) or "type" (News, Sports…). */
    val liveGroupMode: String = "country",
    /** Live channel order: "provider" (playlist order, like TiviMate), "number" or "az". */
    val liveChannelOrder: String = "provider",
    // Trakt (watch history / progress / watchlist sync). Keys come from the user's own Trakt API app.
    val traktClientId: String = "",
    val traktClientSecret: String = "",
    val traktAccessToken: String = "",
    val traktRefreshToken: String = "",
    val traktExpiresAt: Long = 0,
    val traktUser: String = "",
    // Phone remote: a web page on the home network for searching / typing / voice dictation from a phone.
    val phoneRemoteEnabled: Boolean = true,
    /** Optional fine-grained GitHub token (Issues: read & write on the GoldTv repo) so crash reports post themselves. */
    val githubCrashToken: String = "",
    // ---- Watching comfort (keep new fields at the end) ----
    /** Live channels watched most recently, newest first (see [Recents]): "Recent" group, last-channel button. */
    val recentChannels: List<String> = emptyList(),
    /** OK on a channel in Live TV: false = preview first, OK again for full screen (TiviMate); true = full screen at once. */
    val liveOkFullScreen: Boolean = false,
    /** Picture shape in the full-screen player: "fit" | "stretch" | "zoom". */
    val videoResize: String = "fit",
    /** "Remind me" entries for upcoming programmes (see [Reminders]). */
    val reminders: List<Reminder> = emptyList(),
    /** The last few things typed into Search, newest first (shown as shortcuts under the search box). */
    val recentSearches: List<String> = emptyList(),
)

@Serializable
data class AppState(
    val sources: List<SourceConfig> = emptyList(),
    val activeSource: Int = 0,
    val profiles: List<Profile> = listOf(Profile("default", "Me", 0xFFE50914)),
    val lastProfileId: String? = null,
    val profileData: Map<String, ProfileData> = emptyMap(),
    val skipMarks: Map<String, SkipMarks> = emptyMap(),
    val settings: AppSettings = AppSettings(),
    val recordings: List<Recording> = emptyList(),
    val multiView: List<String> = emptyList(),
) {
    val source: SourceConfig? get() = sources.getOrNull(activeSource) ?: sources.firstOrNull()
}

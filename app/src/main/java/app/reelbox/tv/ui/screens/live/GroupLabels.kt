package app.reelbox.tv.ui.screens.live

import app.reelbox.tv.data.GenreClassifier
import app.reelbox.tv.data.LanguageDetect

/** "Recent" group: the channels watched last, newest first (see data/Recents.kt). */
internal const val GROUP_RECENT = "Recent"

/** Focus key of the "Options" row under the groups list (can't clash with a group name). */
internal const val OPTIONS_ROW_KEY = "\u0000group-options"

/** Focus key of the "Search" row above it. */
internal const val SEARCH_ROW_KEY = "\u0000group-search"

/**
 * The groups list in display order: Favorites, Recent, All, the English-speaking countries, then the
 * rest (see [GroupOrder]). [groups] is what [liveGroups] built.
 */
internal fun arrangeGroups(groups: List<String>, withRecent: Boolean): List<String> = GroupOrder.arrange(
    groups, GROUP_FAVORITES, GROUP_ALL, GROUP_RECENT, withRecent,
    isCountry = { isCountryGroup(it) },
    countryOf = { countryOf(it) },
    // The provider's own categories ("AR | AFLAM", "TURKISH SERIES"…) go below the English ones.
    isForeign = { g ->
        g !in GenreClassifier.LIVE_GROUPS && LanguageDetect.category(groupLabel(g)) == LanguageDetect.Signal.FOREIGN
    },
)

/** Row text without the indentation and arrow that [groupLabel] bakes in (the row draws those itself). */
internal fun groupTitle(g: String): String = when (g) {
    GROUP_FAVORITES -> "♥  Favorites"
    GROUP_RECENT -> "↺  Recent"
    else -> groupLabel(g).trim().removeSuffix("▸").trim()
}

/** 0 = top level (Favorites, a country…), 1 = a section inside a country, 2 = a sport inside Sports. */
internal fun groupLevel(g: String): Int = when {
    isCountryGroup(g) || countryOf(g) == null -> 0
    isSectionGroup(g) -> 1
    else -> 2
}

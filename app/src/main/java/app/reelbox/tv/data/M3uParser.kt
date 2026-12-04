package app.reelbox.tv.data

import java.io.BufferedReader

data class M3uEntry(val name: String, val url: String, val attrs: Map<String, String>, val group: String)

/** Streaming M3U/M3U8 parser; handles 100 MB playlists without loading them whole. */
object M3uParser {
    private val attrRe = Regex("""([\w-]+)="([^"]*)"""")
    // Compiled once: kindOf() runs for every line of 100k-entry playlists.
    private val videoFileRe = Regex("""\.(mp4|mkv|avi|mov|wmv|m4v)(\?|$)""")
    private val episodeRe = Regex("""(?i)\bS\d{1,2}\s?E\d{1,4}\b""")

    fun parse(
        reader: BufferedReader,
        onHeader: (Map<String, String>) -> Unit = {},
        onEntry: (M3uEntry) -> Unit,
    ) {
        var inf: String? = null
        var grp: String? = null
        while (true) {
            val line = reader.readLine()?.trim() ?: break
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTM3U") -> onHeader(attrs(line))
                line.startsWith("#EXTINF") -> { inf = line; grp = null }
                line.startsWith("#EXTGRP:") -> grp = line.substringAfter(':').trim()
                line.startsWith("#") -> Unit
                else -> {
                    val info = inf
                    if (info != null) {
                        val a = attrs(info)
                        val name = titleOf(info).ifBlank { a["tvg-name"] ?: line.substringAfterLast('/') }
                        onEntry(M3uEntry(name, line, a, a["group-title"]?.takeIf { it.isNotBlank() } ?: grp ?: "Uncategorized"))
                    }
                    inf = null
                }
            }
        }
    }

    private fun attrs(line: String): Map<String, String> {
        if (line.indexOf('"') < 0) return emptyMap()
        val out = HashMap<String, String>(8)
        var m = attrRe.find(line)
        while (m != null) {
            out[m.groupValues[1].lowercase()] = m.groupValues[2]
            m = m.next()
        }
        return out
    }

    /** Title = text after the first comma that is outside quotes. */
    private fun titleOf(line: String): String {
        var inQuotes = false
        for (i in line.indices) {
            val c = line[i]
            if (c == '"') inQuotes = !inQuotes
            else if (c == ',' && !inQuotes) return line.substring(i + 1).trim()
        }
        return ""
    }

    fun kindOf(e: M3uEntry): Kind {
        val u = e.url.lowercase()
        val g = e.group.lowercase()
        return when {
            "/series/" in u -> Kind.SERIES
            "/movie/" in u -> Kind.MOVIE
            videoFileRe.containsMatchIn(u) ->
                if (episodeRe.containsMatchIn(e.name) || "series" in g || "serie" in g) Kind.SERIES else Kind.MOVIE
            // Groups named "Movies" are often live movie *channels*, so only trust the URL here.
            else -> Kind.LIVE
        }
    }
}

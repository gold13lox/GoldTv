package app.reelbox.tv.data

import kotlin.math.max
import kotlin.math.min

/**
 * Typo-tolerant search. "brekin bad" finds Breaking Bad, "lotr" finds The Lord of the Rings.
 * Scores: exact substring > every word prefix-matches > acronym > per-word edit distance.
 */
object FuzzySearch {

    data class Hit<T>(val item: T, val score: Double)

    /** [simplifiedText] must already be passed through [Normalizer.simplify] (precompute it once). */
    fun <T> search(query: String, items: List<T>, limit: Int = 200, simplifiedText: (T) -> String): List<Hit<T>> {
        val q = Normalizer.simplify(query)
        if (q.isBlank()) return emptyList()
        val qTokens = q.split(' ').filter { it.isNotBlank() }
        val hits = ArrayList<Hit<T>>()
        for (item in items) {
            val s = score(q, qTokens, simplifiedText(item))
            if (s >= 0.55) hits += Hit(item, s)
        }
        return hits.sortedByDescending { it.score }.take(limit)
    }

    fun score(q: String, qTokens: List<String>, t: String): Double {
        if (t.isEmpty()) return 0.0
        if (t == q) return 1.0
        if (t.startsWith(q)) return 0.97
        if (t.contains(q)) return 0.92
        val tTokens = t.split(' ').filter { it.isNotBlank() }
        if (qTokens.all { qt -> tTokens.any { it.startsWith(qt) } }) return 0.88
        val acronym = tTokens.joinToString("") { it.take(1) }
        if (q.length >= 3 && !q.contains(' ') && (acronym.startsWith(q) || acronym.removePrefix("t").startsWith(q))) return 0.85

        // Average best per-word similarity, so a single typo doesn't sink the match.
        var total = 0.0
        for (qt in qTokens) {
            var best = 0.0
            for (tt in tTokens) {
                val cmp = if (tt.length > qt.length + 2) tt.take(qt.length + 1) else tt
                best = max(best, similarity(qt, cmp))
            }
            total += best
        }
        return total / qTokens.size * 0.85
    }

    /** 1 - normalized Damerau-Levenshtein distance. */
    fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val n = a.length
        val m = b.length
        if (n == 0 || m == 0) return 0.0
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) d[i][0] = i
        for (j in 0..m) d[0][j] = j
        for (i in 1..n) for (j in 1..m) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = min(min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                d[i][j] = min(d[i][j], d[i - 2][j - 2] + 1)
            }
        }
        return 1.0 - d[n][m].toDouble() / max(n, m)
    }
}

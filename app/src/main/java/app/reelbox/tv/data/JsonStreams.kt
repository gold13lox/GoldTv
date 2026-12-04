package app.reelbox.tv.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.decodeToSequence
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.PushbackInputStream

/**
 * Streams the items of a big JSON array (Xtream get_live_streams / get_vod_streams / get_series)
 * one object at a time, so the whole response never sits in memory as a String + JSON tree.
 */
@OptIn(ExperimentalSerializationApi::class)
internal object JsonStreams {

    /**
     * Calls [onItem] for every object in a top-level array. Some panels return an object keyed by id
     * instead of an array; its object values are used then. Anything else yields nothing.
     * Returns the number of objects delivered.
     */
    fun forEachObject(input: InputStream, onItem: (JsonObject) -> Unit): Int {
        val pb = PushbackInputStream(if (input is BufferedInputStream) input else BufferedInputStream(input, 1 shl 16), 1)
        // Skip a UTF-8 BOM and leading whitespace, then peek at the first real character.
        var b: Int
        do {
            b = pb.read()
        } while (b == 0xEF || b == 0xBB || b == 0xBF || b == ' '.code || b == '\n'.code || b == '\r'.code || b == '\t'.code)
        if (b == -1) return 0
        pb.unread(b)

        var n = 0
        when (b) {
            '['.code -> {
                Net.json.decodeToSequence(pb, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED).forEach { e ->
                    if (e is JsonObject) { onItem(e); n++ }
                }
            }
            '{'.code -> {
                val root = Net.json.decodeFromStream(JsonElement.serializer(), pb)
                if (root is JsonObject) root.values.forEach { v -> if (v is JsonObject) { onItem(v); n++ } }
            }
            else -> Unit
        }
        return n
    }
}

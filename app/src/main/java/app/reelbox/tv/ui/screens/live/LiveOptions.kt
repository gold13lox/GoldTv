package app.reelbox.tv.ui.screens.live

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.reelbox.tv.Graph
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.components.Chip
import app.reelbox.tv.ui.components.TvButton

/**
 * Live TV list options (Menu or hold OK on a group, or the "Options" row under the groups): the
 * switches that used to sit on top of the groups list, plus "check this group". Every choice applies
 * at once; Back closes.
 */
@Composable
internal fun LiveOptionsDialog(
    /** Group the dialog was opened on (for "check its channels"); its row text and channel count. */
    groupTitle: String,
    groupCount: Int,
    /** Null while countries are still being worked out, or when the playlist has none. */
    byCountry: Boolean?,
    onGroupMode: (byCountry: Boolean) -> Unit,
    onCheckGroup: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state by Graph.store.state.collectAsState()
    val s = state.settings
    val first = remember { FocusRequester() }
    // Opened while OK may still be held on a group: ignore that hold until a fresh key press arrives.
    val armed = remember { booleanArrayOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(500.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).border(1.dp, GoldTokens.Line, GoldTokens.ShapeL)
                .onPreviewKeyEvent { e ->
                    if (armed[0]) false
                    else if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) { armed[0] = true; false }
                    else true
                }
                .padding(22.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Live TV options", style = MaterialTheme.typography.titleLarge, color = GoldTokens.TextHi)

            OptionLabel("Channel order")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // "provider" = the playlist's own order, tidied: networks together, English first.
                listOf("provider" to "Smart", "number" to "By number", "az" to "A–Z").forEachIndexed { i, (v, label) ->
                    Chip(
                        label, s.liveChannelOrder == v || (v == "provider" && s.liveChannelOrder !in setOf("number", "az")),
                        { Graph.store.updateSettings { it.copy(liveChannelOrder = v) } },
                        if (i == 0) Modifier.focusRequester(first) else Modifier,
                    )
                }
            }

            if (byCountry != null) {
                OptionLabel("Groups")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("By country", byCountry, { if (!byCountry) onGroupMode(true) })
                    Chip("By type (News, Sports…)", !byCountry, { if (byCountry) onGroupMode(false) })
                }
            }

            OptionLabel("OK on a channel")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Preview first", !s.liveOkFullScreen, { Graph.store.updateSettings { it.copy(liveOkFullScreen = false) } })
                Chip("Full screen at once", s.liveOkFullScreen, { Graph.store.updateSettings { it.copy(liveOkFullScreen = true) } })
            }

            OptionLabel("Channels that don't work")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Hide", s.hideDeadChannels, { Graph.store.updateSettings { it.copy(hideDeadChannels = true) } })
                Chip("Show, dimmed", !s.hideDeadChannels, { Graph.store.updateSettings { it.copy(hideDeadChannels = false) } })
            }
            if (groupCount > 0) {
                TvButton("Check the $groupCount channels in \"$groupTitle\" now", onCheckGroup, Modifier.padding(top = 4.dp))
                Text(
                    "Tries each channel once and marks the ones that don't answer as offline.",
                    color = GoldTokens.TextFaint, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }

            TvButton("Close", onDismiss, Modifier.padding(top = 6.dp))
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
    }
}

@Composable
private fun OptionLabel(text: String) {
    Text(text, Modifier.padding(top = 6.dp), color = GoldTokens.TextDim, fontSize = 13.sp)
}

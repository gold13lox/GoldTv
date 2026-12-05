package app.reelbox.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.reelbox.tv.data.CatalogItem
import app.reelbox.tv.data.Programme
import app.reelbox.tv.data.Recorder
import app.reelbox.tv.data.Reminders
import app.reelbox.tv.ui.AppViewModel
import app.reelbox.tv.ui.GoldTokens
import app.reelbox.tv.ui.components.TvButton
import java.text.DateFormat
import java.util.Date

/**
 * What to do with a programme picked in the TV guide or in search: watch it if it is on now,
 * otherwise "remind me" (a pop-up inside GoldTv a minute before it starts) or record it.
 */
@Composable
fun ProgrammeDialog(vm: AppViewModel, ch: CatalogItem, pr: Programme, onDismiss: () -> Unit, onWatch: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val now = remember(pr) { System.currentTimeMillis() }
    val onNow = now in pr.start until pr.stop
    val upcoming = pr.start > now
    val hasReminder = remember(ch.key, pr.start) { Reminders.has(ch.key, pr.start) }
    val first = remember { FocusRequester() }
    val time = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    val day = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    // "Today" is left out; anything further away says which day.
    val sameDay = day.format(Date(now)) == day.format(Date(pr.start))
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(440.dp).background(GoldTokens.Elevated, GoldTokens.ShapeL).border(1.dp, GoldTokens.Line, GoldTokens.ShapeL).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(pr.title, style = MaterialTheme.typography.titleLarge, color = GoldTokens.TextHi, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "${ch.title}  ·  ${if (sameDay) "" else day.format(Date(pr.start)) + ", "}${time.format(Date(pr.start))} – ${time.format(Date(pr.stop))}" +
                    if (onNow) "  ·  on now" else "",
                color = GoldTokens.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            pr.desc?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = GoldTokens.TextFaint, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (onNow) {
                TvButton("▶  Watch now", { onDismiss(); if (onWatch != null) onWatch() else vm.playLive(ch) }, Modifier.focusRequester(first), primary = true)
            }
            if (upcoming) {
                TvButton(
                    if (hasReminder) "✓  Reminder is set · remove it" else "Remind me when it starts",
                    {
                        val on = Reminders.toggle(ch, pr)
                        vm.say(if (on) "Reminder set. GoldTv will ask a minute before it starts (while the app is open)." else "Reminder removed")
                        onDismiss()
                    },
                    Modifier.focusRequester(first), primary = true,
                )
            }
            if (pr.stop > now) {
                TvButton(if (onNow) "●  Record the rest" else "●  Record", {
                    Recorder.schedule(ctx, ch, pr.title, if (onNow) now else pr.start - 60_000, pr.stop + 180_000)
                    vm.say(if (onNow) "Recording ${pr.title}" else "Recording scheduled. Keep the device on standby, not unplugged.")
                    onDismiss()
                })
            }
            TvButton("Close", onDismiss, if (!onNow && !upcoming) Modifier.focusRequester(first) else Modifier)
        }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
    }
}

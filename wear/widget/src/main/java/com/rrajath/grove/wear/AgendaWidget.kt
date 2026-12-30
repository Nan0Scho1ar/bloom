package com.rrajath.grove.wear

import android.app.PendingIntent
import android.content.Context
import androidx.compose.remote.creation.compose.action.rememberPendingIntentAction
import androidx.compose.remote.creation.compose.layout.RemoteAlignment
import androidx.compose.remote.creation.compose.layout.RemoteArrangement
import androidx.compose.remote.creation.compose.layout.RemoteBox
import androidx.compose.remote.creation.compose.layout.RemoteColumn
import androidx.compose.remote.creation.compose.layout.RemoteText
import androidx.compose.remote.creation.compose.modifier.RemoteModifier
import androidx.compose.remote.creation.compose.modifier.background
import androidx.compose.remote.creation.compose.modifier.fillMaxSize
import androidx.compose.remote.creation.compose.modifier.fillMaxWidth
import androidx.compose.remote.creation.compose.modifier.onTouchUp
import androidx.compose.remote.creation.compose.modifier.padding
import androidx.compose.remote.creation.compose.state.rc
import androidx.compose.remote.creation.compose.state.rdp
import androidx.compose.remote.creation.compose.state.rs
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.glance.wear.AssociateWithGlanceWearWidget
import androidx.glance.wear.GlanceWearWidget
import androidx.glance.wear.GlanceWearWidgetService
import androidx.glance.wear.WearWidgetData
import androidx.glance.wear.WearWidgetDocument
import androidx.glance.wear.core.WearWidgetParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The watch-side agenda surface. Draws whatever the phone last pushed; it never
 * reads `.org` files, because the vault lives on the phone and the phone is its
 * only writer (docs/concepts/write-lock.md).
 */
class AgendaWidget : GlanceWearWidget() {

    override suspend fun provideWidgetData(
        context: Context,
        params: WearWidgetParams,
    ): WearWidgetData {
        val snapshot = WearAgendaStore.load(context)

        // Ask the phone for a fresher agenda, but draw the cached one now rather
        // than waiting: the link may be slow or down, and a stale list beats an
        // empty card. The reply arrives as a data push and redraws us. The
        // request reports what we already hold, so an unchanged agenda produces
        // no push and therefore no redraw loop (see WearAgendaPusher.pushIfBehind).
        CoroutineScope(Dispatchers.IO).launch { WearLink.requestAgenda(context) }

        return WearWidgetDocument(
            background = {
                RemoteBox(modifier = RemoteModifier.fillMaxSize().background(Color.Black.rc))
            },
        ) {
            AgendaWidgetContent(context, snapshot, visibleRows(params))
        }
    }
}

/**
 * How many rows fit this container. The system draws the same widget at several
 * sizes (SMALL, LARGE, fullscreen), and the surface does not scroll — a fixed
 * count silently clips on the small one, dropping rows off-screen with no hint
 * that they exist. Measuring from the reported height keeps the "+N more" line
 * honest at every size.
 */
private fun visibleRows(params: WearWidgetParams): Int {
    val usable = params.heightDp - params.verticalPaddingDp * 2 - MORE_LINE_DP
    return (usable / ROW_DP).toInt().coerceIn(1, MAX_VISIBLE_ROWS)
}

@Composable
fun AgendaWidgetContent(context: Context, snapshot: WearAgendaStore.Snapshot?, visibleRows: Int) {
    RemoteColumn(
        modifier = RemoteModifier.fillMaxSize().padding(horizontal = 14.rdp, vertical = 10.rdp),
        verticalArrangement = RemoteArrangement.Top,
        horizontalAlignment = RemoteAlignment.Start,
    ) {
        when {
            snapshot == null ->
                RemoteText(text = "Open Bloom on your phone".rs, color = Muted.rc)

            snapshot.rows.isEmpty() ->
                RemoteText(text = "Nothing scheduled".rs, color = Muted.rc)

            else -> {
                // The surface does not scroll, so anything beyond what fits is
                // summarised by the "+N more" line rather than drawn off-screen
                // where it would silently disappear.
                val shown = snapshot.rows.take(visibleRows)
                for (row in shown) {
                    AgendaRowView(context, row)
                }
                val hidden = snapshot.rows.size - shown.size
                if (hidden > 0 || snapshot.truncated) {
                    val more = if (snapshot.truncated) "+$hidden more…" else "+$hidden more"
                    RemoteText(text = more.rs, color = Muted.rc)
                }
            }
        }
    }
}

/** One tappable row. Tapping asks the phone to mark it done; the watch writes nothing. */
@Composable
private fun AgendaRowView(context: Context, row: WearProtocol.Row) {
    val action = rememberPendingIntentAction { ctx: Context ->
        PendingIntent.getBroadcast(
            ctx,
            MarkDoneReceiver.requestCode(row),
            MarkDoneReceiver.intent(ctx, row),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
    RemoteColumn(
        modifier = RemoteModifier.fillMaxWidth().padding(vertical = 4.rdp).onTouchUp(action),
    ) {
        RemoteText(
            text = row.title.rs,
            color = (if (row.overdue) Overdue else Color.White).rc,
        )
        RemoteText(text = row.whenLabel.rs, color = Muted.rc)
    }
}

/** Close enough to the phone's overdue accent for a glanceable surface. */
private val Overdue = Color(0xFFB4596A)
private val Muted = Color(0xFF9E9E9E)

// Measured against a real render, not guessed: a Wear OS 7 widget container
// reports around 166 x 114 dp even at the fullscreen container type, which is
// far smaller than the physical screen suggests. A row is the title line plus
// the date line plus its vertical padding.
private const val ROW_DP = 32f

/** Headroom kept for the "+N more" line so it is never the thing that clips. */
private const val MORE_LINE_DP = 16f

/** Past this the list stops being glanceable, however tall the container is. */
private const val MAX_VISIBLE_ROWS = 4

@AssociateWithGlanceWearWidget(AgendaWidget::class)
class AgendaWidgetService : GlanceWearWidgetService() {
    override val widget: GlanceWearWidget = AgendaWidget()
}

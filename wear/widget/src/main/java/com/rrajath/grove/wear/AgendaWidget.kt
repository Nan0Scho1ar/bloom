package com.rrajath.grove.wear

import android.content.Context
import androidx.compose.remote.creation.compose.layout.RemoteBox
import androidx.compose.remote.creation.compose.layout.RemoteColumn
import androidx.compose.remote.creation.compose.layout.RemoteText
import androidx.compose.remote.creation.compose.modifier.RemoteModifier
import androidx.compose.remote.creation.compose.modifier.background
import androidx.compose.remote.creation.compose.modifier.fillMaxSize
import androidx.compose.remote.creation.compose.state.rc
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

        // Ask the phone for a fresh agenda, but draw the cached one now rather
        // than waiting: the link may be slow or down, and a stale list beats an
        // empty card. The reply arrives as a data push and redraws us.
        CoroutineScope(Dispatchers.IO).launch { WearLink.requestAgenda(context) }

        return WearWidgetDocument(
            background = {
                RemoteBox(modifier = RemoteModifier.fillMaxSize().background(Color.Black.rc))
            },
        ) {
            AgendaWidgetContent(snapshot)
        }
    }
}

@Composable
fun AgendaWidgetContent(snapshot: WearAgendaStore.Snapshot?) {
    RemoteColumn(modifier = RemoteModifier.fillMaxSize()) {
        RemoteText(text = "Bloom".rs, color = Color.White.rc)

        when {
            snapshot == null ->
                RemoteText(text = "Open Bloom on your phone".rs, color = Color.Gray.rc)

            snapshot.rows.isEmpty() ->
                RemoteText(text = "Nothing scheduled".rs, color = Color.Gray.rc)

            else -> {
                // The phone already capped the list; this is the on-screen cap,
                // which is about legibility on a small round display.
                for (row in snapshot.rows.take(VISIBLE_ROWS)) {
                    RemoteText(
                        text = row.title.rs,
                        color = (if (row.overdue) OverdueColor else Color.White).rc,
                    )
                    RemoteText(text = row.whenLabel.rs, color = Color.Gray.rc)
                }
                val hidden = snapshot.rows.size - VISIBLE_ROWS
                if (hidden > 0 || snapshot.truncated) {
                    RemoteText(text = "+$hidden more".rs, color = Color.Gray.rc)
                }
            }
        }
    }
}

/** Matches the phone's overdue accent closely enough for a 1-bit-of-attention surface. */
private val OverdueColor = Color(0xFFB4596A)

private const val VISIBLE_ROWS = 4

@AssociateWithGlanceWearWidget(AgendaWidget::class)
class AgendaWidgetService : GlanceWearWidgetService() {
    override val widget: GlanceWearWidget = AgendaWidget()
}

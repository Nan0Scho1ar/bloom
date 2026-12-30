package com.rrajath.grove.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.tasks.await

private const val TAG = "GroveWear" // i18n: log tag

/**
 * Receives agenda pushes from the phone and redraws the widget.
 *
 * Play Services binds this, so a push lands even when nothing of the watch app
 * is running — which is the normal case, since a widget is drawn by the system
 * and not by us.
 */
class WearDataListener : WearableListenerService() {

    override fun onDataChanged(events: DataEventBuffer) {
        for (event in events) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            val item = event.dataItem
            if (item.uri.path != WearProtocol.PATH_AGENDA) continue

            val bytes = DataMapItem.fromDataItem(item).dataMap.toByteArray()
            WearAgendaStore.save(this, bytes)
            Log.i(TAG, "agenda updated from phone; redrawing widget")
            // Fire and forget: triggerUpdateAll suspends, but the binding only
            // lasts for this callback, so it is driven to completion here.
            kotlinx.coroutines.runBlocking {
                runCatching { AgendaWidget().triggerUpdateAll(this@WearDataListener) }
                    .onFailure { Log.w(TAG, "widget redraw failed: ${it.message}") }
            }
        }
    }
}

/** Watch -> phone calls. Every one is best-effort: the phone is often out of range. */
object WearLink {

    /**
     * Asks the phone to send the current agenda. Used when the widget composes,
     * because the phone cannot push on every vault change (see
     * [WearProtocol.PATH_REQUEST_AGENDA] for why).
     */
    suspend fun requestAgenda(context: Context) {
        // Report what we already hold so the phone can tell a real need from the
        // echo of its own push; otherwise the pair live-locks (see pushIfBehind).
        val have = WearAgendaStore.load(context)?.generatedAt ?: 0L
        send(context, WearProtocol.PATH_REQUEST_AGENDA, WearProtocol.encodeAgendaRequest(have))
    }

    /**
     * Asks the phone to mark [row] done. The watch does not change its own copy
     * optimistically: the phone may legitimately decide the write is a no-op (the
     * heading moved, it was already done), and a wrist showing a row as done that
     * the vault still has open is worse than a redraw a second later.
     */
    suspend fun markDone(context: Context, row: WearProtocol.Row) {
        send(context, WearProtocol.PATH_MARK_DONE, WearProtocol.encodeMarkDone(row))
    }

    private suspend fun send(context: Context, path: String, payload: ByteArray) {
        val nodes: List<Node> = runCatching {
            Wearable.getNodeClient(context).connectedNodes.await()
        }.getOrElse {
            Log.w(TAG, "no node list ($path): ${it.message}")
            return
        }
        if (nodes.isEmpty()) {
            Log.w(TAG, "no connected phone to send $path to")
            return
        }
        val client: MessageClient = Wearable.getMessageClient(context)
        for (node in nodes) {
            runCatching { client.sendMessage(node.id, path, payload).await() }
                .onFailure { Log.w(TAG, "send $path to ${node.displayName} failed: ${it.message}") }
        }
    }
}

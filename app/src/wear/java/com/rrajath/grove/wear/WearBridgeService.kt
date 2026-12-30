package com.rrajath.grove.wear

import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.attach.FollowAction
import com.rrajath.grove.widget.Widgets
import com.rrajath.grove.widget.markLedgerRowDone
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "GroveWear" // i18n: log tag

/**
 * The phone end of the watch link. Play Services binds this to deliver messages,
 * so a watch tap wakes the app even when nothing of Bloom is running — which a
 * runtime-registered `MessageClient` listener could not do.
 *
 * The watch never touches the vault. A mark-done from the wrist lands here and
 * runs [markLedgerRowDone], the *same* function the Agenda widget's checkbox
 * calls, so the write keeps its lock discipline, its `relocateHeadline` lookup,
 * its repeater and auto-archive semantics, and the race coverage in
 * `testing/race/` — without adding a vault write path.
 */
class WearBridgeService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WearProtocol.PATH_MARK_DONE -> handleMarkDone(event)
            WearProtocol.PATH_REQUEST_AGENDA -> handleAgendaRequest(event)
            else -> Log.w(TAG, "ignoring message on unknown path ${event.path}")
        }
    }

    // WearableListenerService callbacks already arrive on a background thread,
    // and the binding is held only for the duration of this call, so the work
    // has to finish before returning rather than being launched and abandoned.
    private fun handleMarkDone(event: MessageEvent) = runBlocking<Unit> {
        val request = WearProtocol.decodeMarkDone(event.data) ?: return@runBlocking run {
            Log.w(TAG, "undecodable mark-done payload (wrong protocol version?)")
        }
        val app = applicationContext as GroveApplication

        // app.vault is a StateFlow seeded null until the settings DataStore read
        // finishes. A watch tap very often revives a process Android had killed,
        // so reading .value here would silently no-op on a cold start — the same
        // trap MarkDoneAction documents.
        val vault = withTimeoutOrNull(5_000) { app.vault.filterNotNull().first() }
            ?: return@runBlocking run {
                Log.w(TAG, "vault still null after 5s; dropping mark-done for ${request.fileName}")
            }

        val written = markLedgerRowDone(
            vault,
            request.fileName,
            request.lineIndex,
            title = request.title,
            planningKind = request.planningKind,
            activeDate = request.activeDate,
            settings = app.settingsRepository,
        )
        if (written == null) {
            // Legitimate: already done, heading gone, nothing to advance. Push
            // anyway so the watch stops showing a row the phone won't action.
            Log.i(TAG, "mark-done wrote nothing for ${request.fileName}:${request.lineIndex}")
            WearAgendaPusher.push(app, force = true)
            return@runBlocking
        }

        for ((file, text) in written.reindex) {
            app.reindexNow(file, text)
            app.syncManager.requestReindex(file, text, written.reason)
        }
        written.archived?.let { app.attachmentFollow.filesRewritten(it, FollowAction.Archived) }
        Widgets.refreshAll(this@WearBridgeService)
        // Unprompted push: the row just actioned should leave the wrist without
        // the watch having to ask again.
        WearAgendaPusher.push(app, force = true)
    }

    private fun handleAgendaRequest(event: MessageEvent) = runBlocking<Unit> {
        val have = WearProtocol.decodeAgendaRequest(event.data)
        WearAgendaPusher.pushIfBehind(applicationContext as GroveApplication, have)
    }
}

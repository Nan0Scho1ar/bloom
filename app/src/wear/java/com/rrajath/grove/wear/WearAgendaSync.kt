package com.rrajath.grove.wear

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.rrajath.grove.GroveApplication
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "GroveWear" // i18n: log tag

/**
 * Pushes the agenda to the watch whenever the vault changes, so the wrist is
 * current without being looked at.
 *
 * Without this the exchange is pull-only: the watch learns about a change when
 * its widget next composes, so an edit on the phone — or a Syncthing pull, or a
 * reminder completing something — leaves the wrist stale until someone raises
 * their arm. Mark-done already pushed back, which made the link look
 * bidirectional when it was only half of one.
 *
 * Deliberately observes the index itself rather than being called from
 * `GroveApplication`: that lives in :app's *main* source set and so cannot
 * reference this `wear`-build-type-only code. [Starter] gets it running.
 */
object WearAgendaSync {

    /**
     * Matches `WidgetSearch`'s debounce. A reindex commits one transaction per
     * file, so a sync pass touching twenty files would otherwise be twenty
     * pushes at Data Layer cost; the first emission passes straight through so
     * a cold start is not delayed.
     */
    private const val INDEX_CHANGE_DEBOUNCE_MS = 500L

    private val started = AtomicBoolean(false)

    @OptIn(FlowPreview::class)
    fun start(app: GroveApplication) {
        if (!started.compareAndSet(false, true)) return
        app.appScope.launch {
            var first = true
            flow {
                emitAll(
                    app.database.indexDao().notesChanged().debounce {
                        if (first) 0L.also { first = false } else INDEX_CHANGE_DEBOUNCE_MS
                    },
                )
            }
                // A slow link must not make index changes queue up behind it.
                .conflate()
                .collect {
                    // Not forced: the pusher's content signature drops this when
                    // the change did not affect anything the watch shows (a note
                    // body edit, a file outside the window).
                    WearAgendaPusher.push(app)
                }
        }
        Log.i(TAG, "watching the index for watch pushes")
    }

    /**
     * Starts [WearAgendaSync] at process start.
     *
     * A `ContentProvider` purely as a startup hook — the same trick
     * androidx.startup uses — because it is declared in this build type's own
     * manifest and so needs no cooperation from main. Providers are created
     * *before* `Application.onCreate`, hence the post: by the time the main
     * looper runs it, `GroveApplication`'s fields exist.
     */
    class Starter : ContentProvider() {
        override fun onCreate(): Boolean {
            val app = context?.applicationContext as? GroveApplication ?: return false
            Handler(Looper.getMainLooper()).post { start(app) }
            return true
        }

        override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
    }
}

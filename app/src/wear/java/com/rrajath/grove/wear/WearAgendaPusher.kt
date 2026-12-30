package com.rrajath.grove.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.data.toNoteMeta
import com.rrajath.grove.ui.agenda.repeaterKind
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.widget.LedgerBuckets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "GroveWear" // i18n: log tag

/**
 * Builds the agenda projection the watch renders and puts it on the Data Layer.
 *
 * Reuses [LedgerBuckets] rather than re-deriving anything, so the wrist shows
 * exactly what the Agenda widget shows for the same vault — bucketing, ordering,
 * overdue handling and the "delayed" rules all come from one place.
 */
object WearAgendaPusher {

    /**
     * A week plus overdue. Deliberately shorter than the phone widget's window:
     * a watch face shows a handful of rows, and every row costs Data Layer bytes
     * and battery on a device with neither to spare.
     */
    private const val WINDOW_DAYS = 7

    /**
     * Signature of the last payload actually sent. The Data Layer de-duplicates
     * byte-identical items, but only *after* waking the link; skipping the put
     * entirely when nothing changed keeps an idle phone from poking the watch on
     * every sync pass.
     */
    private val lastSignature = AtomicReference<String?>(null)

    /**
     * The [WearProtocol.KEY_GENERATED_AT] of the last payload actually sent, so a
     * request can be answered only when the watch reports holding something older.
     */
    private val lastGeneratedAt = AtomicReference(0L)

    /**
     * Answers a watch's request for the agenda. Pushes only when the watch is
     * genuinely behind — its [haveGeneratedAt] differs from what was last sent,
     * or the content changed since.
     *
     * Without this check the pair live-locks: a push redraws the widget, the
     * redraw composes it, composing requests the agenda, and the phone pushes
     * again — about once a second, forever.
     */
    suspend fun pushIfBehind(app: GroveApplication, haveGeneratedAt: Long) {
        if (haveGeneratedAt != 0L && haveGeneratedAt == lastGeneratedAt.get()) {
            // The watch already has exactly what we last sent; this request is the
            // echo of our own push, not a real need.
            return
        }
        push(app, force = true)
    }

    /** [force] skips the unchanged check, for a push right after a write. */
    suspend fun push(app: GroveApplication, force: Boolean = false) {
        val rows = try {
            projectRows(app)
        } catch (e: Exception) {
            // Mirrors LedgerWidget: a malformed vault degrades to an empty
            // agenda rather than taking the surface down.
            Log.e(TAG, "failed to project agenda for the watch; sending nothing", e)
            return
        }

        val signature = rows.joinToString("|") { "${it.fileName}@${it.lineIndex}:${it.keyword}:${it.whenLabel}" }
        if (!force && signature == lastSignature.get()) return

        val truncated = rows.size > WearProtocol.MAX_ROWS
        val capped = rows.take(WearProtocol.MAX_ROWS)

        val generatedAt = System.currentTimeMillis()
        val request = PutDataMapRequest.create(WearProtocol.PATH_AGENDA).apply {
            dataMap.putInt(WearProtocol.KEY_VERSION, WearProtocol.VERSION)
            dataMap.putLong(WearProtocol.KEY_GENERATED_AT, generatedAt)
            dataMap.putBoolean(WearProtocol.KEY_TRUNCATED, truncated)
            dataMap.putDataMapArrayList(
                WearProtocol.KEY_ROWS,
                ArrayList(capped.map { WearProtocol.encodeRow(it) }),
            )
        }.asPutDataRequest().setUrgent()

        try {
            Wearable.getDataClient(app as Context).putDataItem(request).await()
            lastSignature.set(signature)
            lastGeneratedAt.set(generatedAt)
            Log.i(TAG, "pushed ${capped.size} agenda rows to the watch (truncated=$truncated)")
        } catch (e: Exception) {
            // No paired watch, Play Services missing, link down: all normal and
            // all non-fatal. Leave lastSignature alone so the next attempt retries.
            Log.w(TAG, "could not push agenda to the watch: ${e.message}")
        }
    }

    private suspend fun projectRows(app: GroveApplication): List<WearProtocol.Row> {
        val settings = app.settingsRepository.settings.first()
        // A fresh Room read, deliberately NOT app.widgetNotes. That is a
        // SharedFlow(replay = 1), so first() hands back whatever was cached —
        // which, right after a mark-done, still predates the reindex. The watch
        // then receives the row it just completed, and because that payload's
        // generatedAt is what the phone last sent, pushIfBehind concludes the
        // watch is current and never corrects it. Pushes are rare (deduped by
        // signature), so one query each is cheap next to being permanently stale.
        val notes = app.database.indexDao().plannedNotes().first()
        val today = LocalDate.now()
        val open = notes.map { it.toNoteMeta() }.filter { !it.isDoneKeyword }

        return LedgerBuckets.build(open, today, WINDOW_DAYS, settings).flatMap { section ->
            val label = section.label.resolve(app)
            section.rows.map { row ->
                WearProtocol.Row(
                    fileName = row.fileName,
                    lineIndex = row.lineIndex,
                    title = row.title,
                    keyword = row.keyword,
                    priority = row.priority,
                    whenLabel = label,
                    overdue = section.isOverdue,
                    // Echoed back with a mark-done so the phone reproduces the
                    // Agenda widget's repeater semantics exactly; see
                    // markDoneParameters in LedgerWidget.kt.
                    planningKind = row.repeaterKind?.name,
                    activeDate = row.activeTs?.date?.toString(),
                )
            }
        }
    }
}

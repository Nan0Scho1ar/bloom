package com.rrajath.grove.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.DataMap
import java.io.File

private const val TAG = "GroveWear" // i18n: log tag

/**
 * The last agenda the phone sent, held on the watch.
 *
 * A cache, never a source of truth: the vault lives on the phone and the phone
 * is its only writer. Persisted to a file so the widget can draw immediately
 * after a reboot or a process kill instead of showing an empty card while the
 * link wakes up — a widget that renders blank on every cold start reads as
 * broken even when the link is healthy.
 */
object WearAgendaStore {

    private const val FILE_NAME = "agenda.datamap"

    @Volatile
    private var cached: Snapshot? = null

    /** [truncated] means the phone had more rows than [WearProtocol.MAX_ROWS]. */
    data class Snapshot(
        val rows: List<WearProtocol.Row>,
        val generatedAt: Long,
        val truncated: Boolean,
    )

    fun save(context: Context, bytes: ByteArray) {
        runCatching {
            file(context).writeBytes(bytes)
            cached = decode(bytes)
        }.onFailure { Log.w(TAG, "could not persist agenda: ${it.message}") }
    }

    /** Null before the phone has ever sent anything, or when the stored copy is unreadable. */
    fun load(context: Context): Snapshot? {
        cached?.let { return it }
        val f = file(context)
        if (!f.exists()) return null
        return runCatching { decode(f.readBytes()) }
            .onFailure { Log.w(TAG, "discarding unreadable stored agenda: ${it.message}") }
            .getOrNull()
            ?.also { cached = it }
    }

    private fun decode(bytes: ByteArray): Snapshot? {
        val map = DataMap.fromByteArray(bytes)
        // A payload from a newer phone build is ignored rather than
        // half-rendered: the watch can be updated independently and will lag.
        if (map.getInt(WearProtocol.KEY_VERSION, -1) != WearProtocol.VERSION) {
            Log.w(TAG, "ignoring agenda payload of unsupported version")
            return null
        }
        val rows = map.getDataMapArrayList(WearProtocol.KEY_ROWS).orEmpty().map(WearProtocol::decodeRow)
        return Snapshot(
            rows = rows,
            generatedAt = map.getLong(WearProtocol.KEY_GENERATED_AT, 0L),
            truncated = map.getBoolean(WearProtocol.KEY_TRUNCATED, false),
        )
    }

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)
}

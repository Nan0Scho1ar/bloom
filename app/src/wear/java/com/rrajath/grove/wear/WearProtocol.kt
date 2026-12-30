package com.rrajath.grove.wear

import com.google.android.gms.wearable.DataMap

/**
 * The phone <-> watch wire contract.
 *
 * **This file is duplicated verbatim** in the standalone watch build at
 * `wear/widget/src/main/java/com/rrajath/grove/wear/WearProtocol.kt`. The two
 * apps are separate Gradle builds on different AGP versions (see
 * `wear/settings.gradle.kts`), so they cannot share a module; copying one small
 * file is the price. `WearProtocolInSyncTest` fails the build if the copies drift.
 *
 * Shape of the exchange:
 * - **Phone -> watch**, a `DataClient` item at [PATH_AGENDA]: a bounded, already
 *   formatted projection of the agenda. The phone owns formatting because it has
 *   the locale, the string resources and the settings; the watch only draws.
 * - **Watch -> phone**, a `MessageClient` message at [PATH_MARK_DONE]: the five
 *   fields `markLedgerRowDone` needs. The watch never writes to the vault; the
 *   phone performs the write under `Vault.withWriteLock` like every other
 *   surface (see docs/concepts/write-lock.md).
 *
 * Keys are short because Data Layer items are size-capped and every byte here is
 * multiplied by [MAX_ROWS].
 */
object WearProtocol {

    /** Bumped on any breaking change to the payload; the watch ignores items it can't read. */
    const val VERSION = 1

    const val PATH_AGENDA = "/bloom/agenda"
    const val PATH_MARK_DONE = "/bloom/action/mark-done"

    /**
     * Watch -> phone: "send me the agenda". The exchange is pull-based because a
     * push on every index change would need a call site in `GroveApplication`,
     * which lives in :app's *main* source set and so cannot reference this
     * `wear`-build-type-only code. The watch asks when its widget is composed,
     * and the phone also pushes unprompted right after a mark-done so the row it
     * just actioned disappears without a round trip.
     */
    const val PATH_REQUEST_AGENDA = "/bloom/request/agenda"

    const val KEY_VERSION = "v"
    const val KEY_GENERATED_AT = "g"
    const val KEY_ROWS = "r"
    const val KEY_TRUNCATED = "x"

    private const val KEY_FILE = "f"
    private const val KEY_LINE = "l"
    private const val KEY_TITLE = "t"
    private const val KEY_KEYWORD = "k"
    private const val KEY_PRIORITY = "p"
    private const val KEY_WHEN = "w"
    private const val KEY_OVERDUE = "o"
    private const val KEY_PLANNING_KIND = "pk"
    private const val KEY_ACTIVE_DATE = "ad"

    /**
     * How many rows the phone will ever send. The Data Layer caps an item at
     * roughly 100 KB and a watch screen shows a handful of rows, so this is set
     * by legibility rather than by the cap; it also keeps the payload far away
     * from the limit (the same discipline `WidgetPaging.plan` applies to the
     * 1 MB binder limit on the phone).
     */
    const val MAX_ROWS = 25

    /**
     * One agenda row as it crosses to the watch. [whenLabel] is display-ready and
     * localized by the phone. [planningKind] and [activeDate] carry no meaning on
     * the watch; they are echoed back with a mark-done so the phone can reproduce
     * the Agenda widget's repeater semantics exactly (see `markDoneParameters`).
     */
    data class Row(
        val fileName: String,
        val lineIndex: Int,
        val title: String,
        val keyword: String?,
        val priority: String?,
        val whenLabel: String,
        val overdue: Boolean,
        val planningKind: String?,
        val activeDate: String?,
    )

    fun encodeRow(row: Row): DataMap = DataMap().apply {
        putString(KEY_FILE, row.fileName)
        putInt(KEY_LINE, row.lineIndex)
        putString(KEY_TITLE, row.title)
        putString(KEY_KEYWORD, row.keyword.orEmpty())
        putString(KEY_PRIORITY, row.priority.orEmpty())
        putString(KEY_WHEN, row.whenLabel)
        putBoolean(KEY_OVERDUE, row.overdue)
        putString(KEY_PLANNING_KIND, row.planningKind.orEmpty())
        putString(KEY_ACTIVE_DATE, row.activeDate.orEmpty())
    }

    fun decodeRow(map: DataMap): Row = Row(
        fileName = map.getString(KEY_FILE).orEmpty(),
        lineIndex = map.getInt(KEY_LINE, -1),
        title = map.getString(KEY_TITLE).orEmpty(),
        keyword = map.getString(KEY_KEYWORD).orEmpty().ifEmpty { null },
        priority = map.getString(KEY_PRIORITY).orEmpty().ifEmpty { null },
        whenLabel = map.getString(KEY_WHEN).orEmpty(),
        overdue = map.getBoolean(KEY_OVERDUE, false),
        planningKind = map.getString(KEY_PLANNING_KIND).orEmpty().ifEmpty { null },
        activeDate = map.getString(KEY_ACTIVE_DATE).orEmpty().ifEmpty { null },
    )

    /**
     * The agenda request body: the [KEY_GENERATED_AT] of the snapshot the watch
     * already holds, or 0 when it has none.
     *
     * This is what stops a request/push feedback loop. A push makes the watch
     * redraw, a redraw composes the widget, and composing asks for the agenda
     * again — so a phone that answers every request unconditionally pushes
     * forever at redraw speed. Reporting what the watch already has lets the
     * phone answer only when the watch is genuinely behind.
     */
    fun encodeAgendaRequest(haveGeneratedAt: Long): ByteArray = DataMap().apply {
        putInt(KEY_VERSION, VERSION)
        putLong(KEY_GENERATED_AT, haveGeneratedAt)
    }.toByteArray()

    /** The [KEY_GENERATED_AT] the watch reports holding; 0 when unreadable or absent. */
    fun decodeAgendaRequest(bytes: ByteArray): Long {
        val map = runCatching { DataMap.fromByteArray(bytes) }.getOrNull() ?: return 0L
        if (map.getInt(KEY_VERSION, -1) != VERSION) return 0L
        return map.getLong(KEY_GENERATED_AT, 0L)
    }

    /** The mark-done message body: exactly the fields `markLedgerRowDone` takes. */
    fun encodeMarkDone(row: Row): ByteArray = DataMap().apply {
        putInt(KEY_VERSION, VERSION)
        putString(KEY_FILE, row.fileName)
        putInt(KEY_LINE, row.lineIndex)
        putString(KEY_TITLE, row.title)
        putString(KEY_PLANNING_KIND, row.planningKind.orEmpty())
        putString(KEY_ACTIVE_DATE, row.activeDate.orEmpty())
    }.toByteArray()

    /** Null when the payload is unreadable or from a future [VERSION]. */
    fun decodeMarkDone(bytes: ByteArray): MarkDone? {
        val map = runCatching { DataMap.fromByteArray(bytes) }.getOrNull() ?: return null
        if (map.getInt(KEY_VERSION, -1) != VERSION) return null
        val file = map.getString(KEY_FILE).orEmpty().ifEmpty { return null }
        return MarkDone(
            fileName = file,
            lineIndex = map.getInt(KEY_LINE, -1),
            title = map.getString(KEY_TITLE).orEmpty().ifEmpty { null },
            planningKind = map.getString(KEY_PLANNING_KIND).orEmpty().ifEmpty { null },
            activeDate = map.getString(KEY_ACTIVE_DATE).orEmpty().ifEmpty { null },
        )
    }

    data class MarkDone(
        val fileName: String,
        val lineIndex: Int,
        val title: String?,
        val planningKind: String?,
        val activeDate: String?,
    )
}

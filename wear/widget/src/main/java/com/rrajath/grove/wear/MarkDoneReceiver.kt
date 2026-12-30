package com.rrajath.grove.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.runBlocking

private const val TAG = "GroveWear" // i18n: log tag

/**
 * The widget's done tap. A widget is drawn by the system, outside this app's
 * process, so a tap arrives as a PendingIntent broadcast rather than a lambda.
 *
 * All this does is forward the row to the phone. The watch never edits the
 * vault, and deliberately does not grey the row out optimistically: the phone
 * may decide the write is a no-op (heading moved, already done, repeater
 * advanced instead), and a wrist claiming "done" while the vault still has the
 * task open is a worse failure than a redraw half a second later.
 */
class MarkDoneReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val file = intent.getStringExtra(EXTRA_FILE).orEmpty()
        if (file.isEmpty()) {
            Log.w(TAG, "mark-done tap with no file name; ignoring")
            return
        }
        val row = WearProtocol.Row(
            fileName = file,
            lineIndex = intent.getIntExtra(EXTRA_LINE, -1),
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
            keyword = null,
            priority = null,
            whenLabel = "",
            overdue = false,
            planningKind = intent.getStringExtra(EXTRA_PLANNING_KIND),
            activeDate = intent.getStringExtra(EXTRA_ACTIVE_DATE),
        )
        // goAsync would be tidier, but the send is a couple of hundred ms over a
        // local link and the receiver has no other work to do.
        val pending = goAsync()
        try {
            runBlocking { WearLink.markDone(context, row) }
            Log.i(TAG, "sent mark-done for ${row.fileName}:${row.lineIndex}")
        } finally {
            pending.finish()
        }
    }

    companion object {
        const val ACTION = "com.rrajath.grove.wear.MARK_DONE"
        const val EXTRA_FILE = "file"
        const val EXTRA_LINE = "line"
        const val EXTRA_TITLE = "title"
        const val EXTRA_PLANNING_KIND = "planningKind"
        const val EXTRA_ACTIVE_DATE = "activeDate"

        /** Distinct per row, so the rows' PendingIntents don't collapse into one. */
        fun requestCode(row: WearProtocol.Row): Int = (row.fileName + "@" + row.lineIndex).hashCode()

        fun intent(context: Context, row: WearProtocol.Row): Intent =
            Intent(ACTION).setClass(context, MarkDoneReceiver::class.java).apply {
                putExtra(EXTRA_FILE, row.fileName)
                putExtra(EXTRA_LINE, row.lineIndex)
                putExtra(EXTRA_TITLE, row.title)
                putExtra(EXTRA_PLANNING_KIND, row.planningKind)
                putExtra(EXTRA_ACTIVE_DATE, row.activeDate)
            }
    }
}

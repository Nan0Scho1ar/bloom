package com.rrajath.grove.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The wire contract, exercised without a watch.
 *
 * The Data Layer itself cannot be tested here — it needs two paired devices and
 * Play Services on both. What *can* be pinned down is that everything the phone
 * encodes, the watch decodes back identically, because a field that silently
 * fails to survive the trip shows up as a blank row or a mark-done that does
 * nothing, with no error on either side.
 *
 * Lives in the watch build rather than :app because AGP only generates unit test
 * tasks for the `testBuildType` (`debug`), which has no Play Services and so no
 * `DataMap`. Testing the watch's copy is enough: `WearProtocolInSyncTest` proves
 * the phone's copy is byte-identical.
 */
// Robolectric, not a plain JVM test: DataMap's byte-array serialization calls
// into libcore.io.Memory. Pinned to SDK 34 because Robolectric 4.16 has no
// runtime for the module's compileSdk 37; nothing here is SDK-sensitive.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearProtocolRoundTripTest {

    private val row = WearProtocol.Row(
        fileName = "projects/acme.org",
        lineIndex = 42,
        title = "Ship the thing",
        keyword = "TODO",
        priority = "A",
        whenLabel = "Tomorrow",
        overdue = false,
        planningKind = "SCHEDULED",
        activeDate = "2026-12-31",
    )

    @Test
    fun `a row survives encode and decode unchanged`() {
        assertEquals(row, WearProtocol.decodeRow(WearProtocol.encodeRow(row)))
    }

    @Test
    fun `null fields stay null rather than becoming empty strings`() {
        // The wire format uses "" as the null sentinel because DataMap has no
        // nullable putString. If decode stopped mapping "" back to null, a
        // keyword-less row would gain a phantom empty keyword and the phone's
        // repeater branch in markLedgerRowDone would take the wrong path.
        val bare = row.copy(keyword = null, priority = null, planningKind = null, activeDate = null)
        val decoded = WearProtocol.decodeRow(WearProtocol.encodeRow(bare))
        assertNull(decoded.keyword)
        assertNull(decoded.priority)
        assertNull(decoded.planningKind)
        assertNull(decoded.activeDate)
        assertEquals(bare, decoded)
    }

    @Test
    fun `a mark-done message carries exactly what markLedgerRowDone needs`() {
        val decoded = WearProtocol.decodeMarkDone(WearProtocol.encodeMarkDone(row))!!
        assertEquals(row.fileName, decoded.fileName)
        assertEquals(row.lineIndex, decoded.lineIndex)
        assertEquals(row.title, decoded.title)
        assertEquals(row.planningKind, decoded.planningKind)
        assertEquals(row.activeDate, decoded.activeDate)
    }

    @Test
    fun `a mark-done with no file name is rejected rather than acted on`() {
        val empty = WearProtocol.encodeMarkDone(row.copy(fileName = ""))
        assertNull(WearProtocol.decodeMarkDone(empty))
    }

    @Test
    fun `garbage is rejected instead of throwing`() {
        // The watch can be a different app version; a malformed or foreign
        // payload must degrade, not crash the bridge service.
        assertNull(WearProtocol.decodeMarkDone(byteArrayOf(1, 2, 3, 4)))
        assertNull(WearProtocol.decodeMarkDone(ByteArray(0)))
    }
}

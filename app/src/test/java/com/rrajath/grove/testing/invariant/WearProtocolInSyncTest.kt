package com.rrajath.grove.testing.invariant

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The phone and the watch are separate Gradle builds (different AGP versions, see
 * `wear/settings.gradle.kts`), so they cannot share a module and the wire contract
 * exists as two copies of one file. Nothing but this test stops them drifting —
 * and drift here fails silently at runtime: the watch simply shows nothing, or a
 * mark-done quietly does nothing, with no compile error anywhere.
 *
 * Runs in the phone build, which is the one CI executes.
 */
class WearProtocolInSyncTest {

    private val phoneCopy = File("src/wear/java/com/rrajath/grove/wear/WearProtocol.kt")
    private val watchCopy = File("../wear/widget/src/main/java/com/rrajath/grove/wear/WearProtocol.kt")

    @Test
    fun `the two copies of WearProtocol are byte-identical`() {
        // The wear feature is opt-in; a checkout without it has neither file.
        assumeTrue(
            "WearProtocol.kt not present in this checkout; skipping",
            phoneCopy.exists() || watchCopy.exists(),
        )
        assertEquals(
            "Only the phone copy exists; wear/ is missing its WearProtocol.kt",
            true,
            watchCopy.exists(),
        )
        assertEquals(
            "Only the watch copy exists; app/src/wear is missing its WearProtocol.kt",
            true,
            phoneCopy.exists(),
        )
        assertEquals(
            "WearProtocol.kt has drifted between the phone and watch builds. " +
                "Copy one over the other: the Data Layer has no schema negotiation, " +
                "so a mismatch is an invisible runtime failure, not a build error.",
            phoneCopy.readText(),
            watchCopy.readText(),
        )
    }
}

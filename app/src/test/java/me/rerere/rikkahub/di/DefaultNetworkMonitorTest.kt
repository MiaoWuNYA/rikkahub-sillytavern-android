package me.rerere.rikkahub.di

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.Closeable

class DefaultNetworkMonitorTest {
    private var evictions = 0
    private var registrations = 0
    private var releases = 0
    private val monitor = DefaultNetworkMonitor({ evictions++ }) {
        registrations++
        Closeable { releases++ }
    }

    @Test
    fun handoverIgnoresInitialDuplicateAndStaleEvents() {
        monitor.available(1)
        monitor.capabilities(1, false)
        monitor.available(1)
        monitor.capabilities(1, false)
        assertEquals(0, evictions)

        monitor.available(2)
        monitor.capabilities(2, true)
        monitor.lost(1)
        monitor.capabilities(1, false)
        assertEquals(1, evictions)
        monitor.lost(2)
        monitor.lost(2)
        monitor.available(3)
        monitor.capabilities(3, false)
        assertEquals(2, evictions)
    }

    @Test
    fun vpnChangesOnSameNetworkEvictOncePerTransition() {
        monitor.available(1)
        monitor.capabilities(1, false)
        monitor.capabilities(1, true)
        monitor.capabilities(1, true)
        assertEquals(1, evictions)
        monitor.capabilities(1, false)
        assertEquals(2, evictions)
    }

    @Test
    fun failedRegistrationCanBeClosedAndLateCallbacksAreIgnored() {
        val unavailable = DefaultNetworkMonitor({ evictions++ }) { null }
        unavailable.close()
        unavailable.close()
        unavailable.available(1)
        unavailable.lost(1)
        assertEquals(0, evictions)
    }

    @Test
    fun callbackDuringUnregisterCannotEvictOrReleaseTwice() {
        val active = DefaultNetworkMonitor({ evictions++ }) { observer ->
            observer.available(1)
            Closeable {
                releases++
                observer.lost(1)
                observer.close()
            }
        }
        active.close()
        assertEquals(1, releases)
        assertEquals(0, evictions)
    }

    @Test
    fun closeUnregistersOnceAndIgnoresQueuedCallbacks() {
        monitor.available(1)
        monitor.capabilities(1, true)
        monitor.close()
        monitor.close()
        monitor.capabilities(1, false)
        monitor.lost(1)
        monitor.available(2)
        assertEquals(0, evictions)
        assertEquals(1, registrations)
        assertEquals(1, releases)
    }
}

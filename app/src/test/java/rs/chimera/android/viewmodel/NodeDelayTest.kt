package rs.chimera.android.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NodeDelayTest {
    @Test
    fun largeBatchLimitsConcurrencyAndKeepsGoingAfterFailure() = runTest {
        val names = List(1000) { it.toString() }
        val failure = IllegalStateException("offline")
        var active = 0
        var peak = 0
        val tested = mutableListOf<String>()
        val result = testNodeDelays(names) { name ->
            tested.add(name)
            peak = maxOf(peak, ++active)
            delay(10)
            active--
            if (name == "42") failure else null
        }
        assertSame(failure, result)
        assertEquals(8, peak)
        assertEquals(names.size, tested.size)
        assertEquals(names.toSet(), tested.toSet())
    }

    @Test
    fun cancellationDropsQueuedNodes() = runTest {
        val full = CompletableDeferred<Unit>()
        var started = 0
        var finished = 0
        val job = launch {
            testNodeDelays(List(1000) { it.toString() }) {
                if (++started == 8) full.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    finished++
                }
            }
        }
        full.await()
        job.cancelAndJoin()
        assertEquals(8, started)
        assertEquals(started, finished)
    }
}

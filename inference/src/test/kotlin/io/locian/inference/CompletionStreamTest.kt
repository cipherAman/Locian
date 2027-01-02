// SPDX-License-Identifier: Apache-2.0
package io.locian.inference

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CompletionStreamTest {
    @Test fun slowReaderReceivesEveryPieceInOrder() = runBlocking {
        val expected = List(256) { "piece $it" }
        val pieces = (expected + listOf("", "[EOG]")).iterator()
        val actual = flow { emitCompletion { pieces.next() } }
            .flowOn(Dispatchers.Default).buffer(2).onEach { delay(1) }.toList()
        assertEquals(expected, actual)
    }

    @Test fun cancelledDecodeCannotFailParentWhenNativeCallIsInterrupted() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val stop = CountDownLatch(1)
        val worker = launch(Dispatchers.Default) {
            flow {
                emitCompletion {
                    entered.complete(Unit)
                    check(stop.await(2, TimeUnit.SECONDS))
                    error("Generation interrupted")
                }
            }.collect()
        }
        withTimeout(2000) { entered.await() }
        worker.cancel()
        stop.countDown()
        worker.join()
        assertTrue(worker.isCancelled)
    }

    @Test fun decodeFailureWithoutCancellationReachesCollector() = runBlocking {
        val failure = runCatching { flow { emitCompletion { null } }.collect() }
        assertEquals("Native generation failed", failure.exceptionOrNull()?.message)
    }
}

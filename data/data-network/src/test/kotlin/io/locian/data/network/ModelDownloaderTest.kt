// SPDX-License-Identifier: Apache-2.0
package io.locian.data.network

import io.locian.core.model.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ModelDownloaderTest {
    @get:Rule val folder = TemporaryFolder()
    private val bytes = "GGUFabcdefgh"
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val target get() = File(folder.root, "test.gguf")
    private val temp get() = File(folder.root, "test.gguf.download")

    private fun request(handler: Interceptor) =
        ModelDownloader(OkHttpClient.Builder().addInterceptor(handler).build())
            .downloadModel("test", "https://example.invalid/test", target, hash, bytes.length.toLong())

    private fun Interceptor.Chain.reply(code: Int, text: String, range: String = "") =
        Response.Builder().request(request()).code(code).message("test").protocol(Protocol.HTTP_1_1)
            .header("Content-Range", range).body(text.toResponseBody()).build()

    @Test fun catalogPinsEveryFile() {
        val models = ModelCatalog.curatedModels
        assertTrue(models.isNotEmpty())
        assertEquals(models.size, models.distinctBy { it.filename }.size)
        for (model in models) {
            assertTrue(model.downloadUrl.contains(Regex("/resolve/[0-9a-f]{40}/")))
            assertTrue(model.sha256.orEmpty().matches(Regex("[0-9a-f]{64}")))
            assertTrue(model.sizeBytes > 0)
        }
    }

    @Test fun resumesAtExactOffset() = runBlocking {
        temp.writeText(bytes.take(8))
        val result = request {
            assertEquals("bytes=8-", it.request().header("Range"))
            it.reply(206, bytes.drop(8), "bytes 8-11/12")
        }.last()
        assertEquals(DownloadStatus.COMPLETED, result.status)
        assertEquals(bytes, target.readText())
    }

    @Test fun recoversWrongRangeAndUnsatisfiableRangeOnce() = runBlocking {
        for (code in listOf(206, 416)) {
            target.writeText("previous")
            temp.writeText(bytes.take(8))
            var calls = 0
            val result = request {
                if (++calls == 1) it.reply(code, bytes.drop(4), "bytes 4-11/12")
                else {
                    assertNull(it.request().header("Range"))
                    it.reply(200, bytes)
                }
            }.last()
            assertEquals(2, calls)
            assertEquals(DownloadStatus.COMPLETED, result.status)
            assertEquals(bytes, target.readText())
        }
    }

    @Test fun completedTempCanBeVerifiedOffline() = runBlocking {
        temp.writeText(bytes)
        assertEquals(DownloadStatus.COMPLETED, request { error("Unexpected request") }.last().status)
        assertEquals(bytes, target.readText())
    }

    @Test fun checksumFailurePreservesPreviousFile() = runBlocking {
        target.writeText("previous")
        val result = request { it.reply(200, bytes.reversed()) }.last()
        assertEquals(DownloadStatus.FAILED, result.status)
        assertEquals("previous", target.readText())
        assertFalse(temp.exists())
    }

    @Test fun cancellationInterruptsBlockedIo() = runBlocking {
        val entered = CountDownLatch(1)
        val job = launch(Dispatchers.IO) {
            request { chain ->
                entered.countDown()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!chain.call().isCanceled() && System.nanoTime() < deadline) Thread.sleep(5)
                throw IOException("cancelled")
            }.last()
        }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        withTimeout(1500) { job.cancelAndJoin() }
    }
}

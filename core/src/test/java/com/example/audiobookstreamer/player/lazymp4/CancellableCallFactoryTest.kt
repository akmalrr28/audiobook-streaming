package com.example.audiobookstreamer.player.lazymp4

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class CancellableCallFactoryTest {

    private val baseClient = OkHttpClient()

    @Test
    fun cancelTokenAbortsInFlightCallOnWorkerThreadOnly() {
        val workerCallRef = AtomicReference<Call?>()
        val otherCallRef = AtomicReference<Call?>()
        val factory = CancellableCallFactory(baseClient)

        val workerStarted = CountDownLatch(1)
        val allowWorkerExit = CountDownLatch(1)
        val workerToken = CallCancellationToken()

        val worker = Thread {
            factory.withToken(workerToken) {
                val call = factory.newCall(Request.Builder().url("https://example.com/book.m4b").build())
                workerCallRef.set(call)
                workerStarted.countDown()
                allowWorkerExit.await(2, TimeUnit.SECONDS)
            }
        }
        worker.start()
        assertTrue(workerStarted.await(2, TimeUnit.SECONDS))

        // Unrelated call on another thread (e.g. background metadata/chapter loader).
        val otherToken = CallCancellationToken()
        factory.withToken(otherToken) {
            val otherCall = factory.newCall(Request.Builder().url("https://example.com/meta.m4b").build())
            otherCallRef.set(otherCall)

            // Canceling the audio worker token must abort ONLY the worker call.
            workerToken.cancel()
            assertTrue(workerCallRef.get()!!.isCanceled())
            assertFalse(otherCall.isCanceled())
        }

        allowWorkerExit.countDown()
        worker.join(2_000)
        assertFalse(otherCallRef.get()!!.isCanceled())
    }

    @Test
    fun preCanceledTokenImmediatelyCancelsNewlyCreatedCall() {
        val factory = CancellableCallFactory(baseClient)
        val token = CallCancellationToken()
        token.cancel()

        lateinit var call: Call
        factory.withToken(token) {
            call = factory.newCall(Request.Builder().url("https://example.com/book.m4b").build())
        }

        assertTrue(token.isCanceled)
        assertTrue(call.isCanceled())
    }

    @Test
    fun reusedWorkerThreadIsIsolatedFromStaleTokenCancel() {
        val factory = CancellableCallFactory(baseClient)
        val firstToken = CallCancellationToken()
        val secondToken = CallCancellationToken()

        lateinit var firstCall: Call
        factory.withToken(firstToken) {
            firstCall = factory.newCall(Request.Builder().url("https://example.com/chunk1.m4b").build())
        }

        lateinit var secondCall: Call
        factory.withToken(secondToken) {
            secondCall = factory.newCall(Request.Builder().url("https://example.com/chunk2.m4b").build())
            // Late cancel on the old token must NOT affect the new load on the same thread.
            firstToken.cancel()
            assertFalse(firstCall.isCanceled())
            assertFalse(secondCall.isCanceled())
        }
    }

    @Test
    fun sequentialCallsWithinSameLoadCancelLatestActiveCall() {
        val factory = CancellableCallFactory(baseClient)
        val token = CallCancellationToken()

        lateinit var call1: Call
        lateinit var call2: Call
        factory.withToken(token) {
            call1 = factory.newCall(Request.Builder().url("https://example.com/hole1.m4b").build())
            call2 = factory.newCall(Request.Builder().url("https://example.com/hole2.m4b").build())
            token.cancel()
        }

        assertFalse(call1.isCanceled())
        assertTrue(call2.isCanceled())
    }
}

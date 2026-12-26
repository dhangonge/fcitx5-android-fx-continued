/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class VoiceCloudHttpTest {
    private fun endpoint(base: String = "https://voice.invalid/v1", enabled: Boolean = true) =
        CloudEndpoint(base, "fictional-model", "fictional-test-key", enabled)

    private fun http(onCall: (Call) -> Unit = {}, reply: (Request) -> Pair<Int, String>): VoiceCloudHttp {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (code, body) = reply(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Synthetic response")
                .body(body.toResponseBody()).build()
        }.build()
        return VoiceCloudHttp(object : Call.Factory {
            override fun newCall(request: Request): Call = client.newCall(request).also(onCall)
        })
    }

    private suspend fun expectReason(reason: VoiceCloudException.Reason, operation: suspend () -> String) {
        try {
            operation()
            fail("Expected safe cloud error: $reason")
        } catch (error: VoiceCloudException) {
            assertEquals(reason, error.reason)
            assertFalse(error.message.orEmpty().contains("fictional-test-key"))
        }
    }

    @Test(timeout = 10000)
    fun transcriptionUsesV1MultipartAndPcmWav() = runBlocking {
        val pcm = byteArrayOf(0, 0, 1, 0, -1, 127)
        var count = 0
        val client = http { request ->
            count++
            assertEquals("POST", request.method)
            assertEquals("/v1/audio/transcriptions", request.url.encodedPath)
            assertEquals("Bearer fictional-test-key", request.header("Authorization"))
            val wire = Buffer().also { request.body!!.writeTo(it) }.readByteArray()
            val envelope = String(wire, Charsets.ISO_8859_1)
            assertTrue(request.body!!.contentType().toString().startsWith("multipart/form-data;"))
            assertTrue(request.body!!.isOneShot())
            assertTrue(envelope.contains("name=\"model\""))
            assertTrue(envelope.contains("\r\n\r\nfictional-model\r\n"))
            assertTrue(envelope.contains("name=\"file\"; filename=\"speech.wav\""))
            assertTrue(envelope.contains("Content-Type: audio/wav"))
            val start = envelope.indexOf("RIFF")
            assertTrue(start >= 0)
            val wav = wire.copyOfRange(start, start + 44 + pcm.size)
            assertEquals(44 + pcm.size, wav.size)
            assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
            fun little(offset: Int, bytes: Int) = (0 until bytes).fold(0) { value, i ->
                value or ((wav[offset + i].toInt() and 255) shl (8 * i))
            }
            assertEquals(wav.size - 8, little(4, 4))
            assertEquals(1, little(20, 2))
            assertEquals(1, little(22, 2))
            assertEquals(16000, little(24, 4))
            assertEquals(32000, little(28, 4))
            assertEquals(2, little(32, 2))
            assertEquals(16, little(34, 2))
            assertEquals(pcm.size, little(40, 4))
            assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))
            200 to "{\"text\":\"虚构识别文字\"}"
        }
        assertEquals("虚构识别文字", client.transcribe(endpoint(), pcm))
        assertEquals(1, count)
    }

    @Test(timeout = 10000)
    fun correctionSendsOnlyRecognizedTextAsUserMessage() = runBlocking {
        val original = "今天晴天"
        val client = http { request ->
            assertEquals("/v1/chat/completions", request.url.encodedPath)
            assertEquals("Bearer fictional-test-key", request.header("Authorization"))
            val json = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertEquals("fictional-model", json.getValue("model").jsonPrimitive.content)
            val messages = json.getValue("messages").jsonArray.map { it.jsonObject }
            val users = messages.filter { it.getValue("role").jsonPrimitive.content == "user" }
            assertEquals(1, users.size)
            assertEquals(original, users.single().getValue("content").jsonPrimitive.content)
            assertTrue(messages.all { it.getValue("role").jsonPrimitive.content in setOf("system", "user") })
            200 to "{\"choices\":[{\"message\":{\"content\":\"今天晴天。\"}}]}"
        }
        assertEquals("今天晴天。", client.correct(endpoint(), original))
    }

    @Test(timeout = 10000)
    fun unauthorizedAndRateLimitedAreSafeErrorsWithoutRetry() = runBlocking {
        for ((code, reason) in listOf(401 to VoiceCloudException.Reason.UNAUTHORIZED, 429 to VoiceCloudException.Reason.RATE_LIMITED)) {
            val count = AtomicInteger()
            val client = http { count.incrementAndGet(); code to "server details must not escape" }
            expectReason(reason) { client.transcribe(endpoint(), byteArrayOf(0, 0)) }
            expectReason(reason) { client.correct(endpoint(), "测试") }
            assertEquals(2, count.get())
        }
    }

    @Test(timeout = 10000)
    fun emptyAndExpandedResponsesAreRejected() = runBlocking {
        expectReason(VoiceCloudException.Reason.EMPTY_RESPONSE) {
            http { 200 to "{\"text\":\"   \"}" }.transcribe(endpoint(), byteArrayOf(0, 0))
        }
        expectReason(VoiceCloudException.Reason.EMPTY_RESPONSE) {
            http { 200 to "{\"choices\":[{\"message\":{\"content\":\"\"}}]}" }.correct(endpoint(), "测试")
        }
        val expanded = "无关新增内容".repeat(1000)
        expectReason(VoiceCloudException.Reason.CORRECTION_REJECTED) {
            http { 200 to "{\"choices\":[{\"message\":{\"content\":\"$expanded\"}}]}" }.correct(endpoint(), "测试")
        }
    }

    @Test(timeout = 10000)
    fun disabledAndInsecureEndpointsNeverReachTransport() = runBlocking {
        val count = AtomicInteger()
        val client = http { count.incrementAndGet(); 200 to "{}" }
        for ((config, reason) in listOf(
            endpoint(enabled = false) to VoiceCloudException.Reason.DISABLED,
            endpoint("http://voice.invalid/v1") to VoiceCloudException.Reason.INVALID_ENDPOINT
        )) {
            expectReason(reason) { client.transcribe(config, byteArrayOf(0, 0)) }
            expectReason(reason) { client.correct(config, "测试") }
        }
        assertEquals(0, count.get())
    }

    @Test(timeout = 10000)
    fun cancellationDiscardsLateSyntheticResponse() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val exited = CountDownLatch(1)
        val count = AtomicInteger()
        var captured: Call? = null
        val client = http(onCall = { captured = it }) {
            count.incrementAndGet()
            entered.countDown()
            try {
                check(release.await(5, TimeUnit.SECONDS))
                200 to "{\"choices\":[{\"message\":{\"content\":\"晚到结果\"}}]}"
            } finally {
                exited.countDown()
            }
        }
        val pending = async { client.correct(endpoint(), "测试") }
        try {
            // Start the coroutine before blocking on the interceptor's worker thread.
            kotlinx.coroutines.yield()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            pending.cancel()
            assertTrue(captured!!.isCanceled())
            release.countDown()
            try {
                pending.await()
                fail("Cancelled request returned late text")
            } catch (_: CancellationException) {
                assertTrue(pending.isCancelled)
            }
            assertTrue(exited.await(5, TimeUnit.SECONDS))
            assertEquals(1, count.get())
        } finally {
            release.countDown()
            pending.cancel()
        }
    }
}

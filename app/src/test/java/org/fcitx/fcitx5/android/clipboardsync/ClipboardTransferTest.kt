/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.clipboardsync.network.ClipboardData
import org.fcitx.fcitx5.android.clipboardsync.network.HashUtils
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient.ServerBackend
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClipboardHistoryRecord
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ClipboardTransferTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base = "http://127.0.0.1:${server.address.port}"
    private val downloads = AtomicInteger()
    private val transferred = AtomicInteger()
    private val conditional = AtomicInteger()
    private val uploads = CopyOnWriteArrayList<String>()
    private val original = ByteArray(4096) { it.toByte() }
    @Volatile private var payload = original
    @Volatile private var history: List<SyncClipboardHistoryRecord>? = listOf(record(1))
    @Volatile private var etag: String? = null
    @Volatile private var offline = false
    private var revision: String? = null
    private val json = Json { encodeDefaults = true }

    private fun record(second: Int) = SyncClipboardHistoryRecord(
        type = "File",
        hash = HashUtils.calculateFileHash("photo.png", payload),
        lastModified = "2026-01-01T00:00:0${second}Z",
        hasData = true,
        size = payload.size.toLong()
    )

    private fun HttpExchange.reply(body: ByteArray, status: Int = 200) {
        sendResponseHeaders(status, body.size.toLong())
        responseBody.use { it.write(body) }
    }

    init {
        server.createContext("/") { exchange ->
            exchange.use { ex ->
                val path = ex.requestURI.path
                val body = ex.requestBody.use { it.readBytes() }
                when {
                    path.endsWith("/api/history/query") -> {
                        val page = history
                        if (page == null) ex.reply(byteArrayOf(), 404)
                        else ex.reply(json.encodeToString(page).toByteArray())
                    }
                    ex.requestMethod == "PUT" -> {
                        if (offline) ex.reply(byteArrayOf(), 503)
                        else {
                            uploads += path
                            ex.reply(byteArrayOf())
                        }
                    }
                    path.endsWith("/SyncClipboard.json") -> {
                        val validator = etag
                        if (validator != null) ex.responseHeaders.add("ETag", validator)
                        if (validator != null && ex.requestHeaders.getFirst("If-None-Match") == validator) {
                            conditional.incrementAndGet()
                            ex.sendResponseHeaders(304, -1)
                        } else {
                            val data = ClipboardData(
                                type = "File", dataName = "photo.png", hasData = true,
                                hash = record(1).hash, size = payload.size.toLong()
                            )
                            ex.reply(json.encodeToString(data).toByteArray())
                        }
                    }
                    path == "/api/current" ->
                        ex.reply("""{"id":"one","type":"image","hasImage":true,"timestamp":1000}""".toByteArray())
                    path.endsWith("/data") || "/file/" in path || "/api/image/" in path -> {
                        downloads.incrementAndGet()
                        transferred.addAndGet(payload.size)
                        ex.reply(payload)
                    }
                    else -> ex.reply(body, 404)
                }
            }
        }
        server.start()
    }

    @After fun close() = server.stop(0)

    private fun poll(
        backend: ServerBackend = ServerBackend.SYNCCLIPBOARD,
        accept: (ClipboardData) -> Boolean = { true }
    ): List<ClipboardData> {
        val result = SyncClient.fetchClipboard(
            save = { _, bytes, _ -> "content://test/" + HashUtils.sha256(bytes) },
            serverUrl = base, username = "test", pass = "test", backend = backend,
            lastRevision = revision, preDownloadFilter = accept
        )
        revision = result.revision
        return result.items
    }

    @Test fun unchangedHistoryAndNoEtagDownloadOnlyOnceOverTenPolls() {
        assertEquals(1, poll().size)
        repeat(9) { assertTrue(poll().isEmpty()) }
        assertEquals(1, downloads.get())
        assertEquals(4096, transferred.get())
    }

    @Test fun etagSurvivesHistoryCursorAndReselectingAnOlderImageWorks() {
        etag = "\"a\""
        val first = poll().single().text
        repeat(9) { assertTrue(poll().isEmpty()) }
        assertEquals(9, conditional.get())
        payload = original.reversedArray()
        etag = "\"b\""
        assertNotEquals(first, poll().single().text)
        payload = original
        etag = "\"a\""
        assertEquals(first, poll().single().text)
        assertEquals(3, downloads.get())
    }

    @Test fun latestEligibleHistoryItemIsTheOnlyDownloadAndIsNotFetchedAgain() {
        poll()
        payload = original.reversedArray()
        val another = record(2)
        payload = ByteArray(original.size) { 42 }
        history = history.orEmpty() + another + record(3)
        assertEquals("content://test/" + HashUtils.sha256(payload), poll().single().text)
        assertTrue(poll().isEmpty())
        assertEquals(2, downloads.get())
    }

    @Test fun missingHistoryApiAndSameNameDifferentContent() {
        history = null
        val first = poll().single()
        repeat(9) { assertTrue(poll().isEmpty()) }
        payload = original.reversedArray()
        assertNotEquals(first.text, poll().single().text)
        assertEquals(2, downloads.get())
    }

    @Test fun oneClipDuplicateEventsDoNotFetchTheImageAgain() {
        repeat(10) { poll(ServerBackend.ONECLIP) }
        assertEquals(1, downloads.get())
    }

    @Test fun rejectsOnlyTheActualUploadEvenWhenRenamed() {
        val upload = RecentUploadedFile("a", HashUtils.sha256(payload), payload.size.toLong())
        assertTrue(upload.matches("a", HashUtils.calculateFileHash("renamed.png", payload), "renamed.png", null))
        assertFalse(upload.matches("b", upload.hash, null, null))
        assertFalse(upload.matches("a", "", "photo.png", upload.size))
        fun accept(data: ClipboardData) = !upload.matches("a", data.hash, data.dataName, data.size)
        assertTrue(poll(accept = ::accept).isEmpty())
        assertEquals(0, downloads.get())
        payload = original.reversedArray()
        assertEquals(1, poll(accept = ::accept).size)
        assertEquals(1, downloads.get())
    }

    @Test fun differentServerCannotDrainOfflineItemsAfterProcessRestart() {
        fun target(path: String) = SyncTarget.read(mapOf("server_address" to "$base/$path"))
        val a = target("a")
        val b = target("b")
        var queue = PendingUploads()
        fun drain(target: SyncTarget) {
            val entry = queue.next(target) ?: return
            SyncClient.putSyncClipboardText(target.address, target.username, target.password, entry.content)
            queue.complete(entry)
        }
        offline = true
        queue.enqueue(a, "for A")
        assertThrows(IOException::class.java) { drain(a) }
        val saved = json.encodeToString(queue.snapshot())
        queue = PendingUploads().apply { restore(json.decodeFromString(saved)) }
        offline = false
        drain(b)
        assertTrue(uploads.isEmpty())
        queue.enqueue(b, "for B")
        drain(b)
        drain(a)
        assertEquals(listOf("/b/SyncClipboard.json", "/a/SyncClipboard.json"), uploads.toList())
    }
}

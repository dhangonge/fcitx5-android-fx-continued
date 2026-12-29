/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.buffer
import okio.source
import org.fcitx.fcitx5.android.clipboardsync.network.ClipboardData
import org.fcitx.fcitx5.android.clipboardsync.network.HashUtils
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient.ServerBackend
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClipboardHistoryRecord
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContent
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ClipboardTransferTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base = "http://127.0.0.1:${server.address.port}"
    private val downloads = AtomicInteger()
    private val transferred = AtomicInteger()
    private val conditional = AtomicInteger()
    private val historyRequests = AtomicInteger()
    @Volatile private var historyPage: ((Int) -> List<SyncClipboardHistoryRecord>)? = null
    private val uploads = CopyOnWriteArrayList<String>()
    @Volatile private var beforePutResponse: (() -> Unit)? = null
    private val original = ByteArray(4096) { it.toByte() }
    @Volatile private var payload = original
    @Volatile private var history: List<SyncClipboardHistoryRecord>? = listOf(record(1))
    @Volatile private var etag: String? = null
    @Volatile private var oneClipId = "one"
    @Volatile private var offline = false
    @Volatile private var current: ClipboardData? = null
    @Volatile private var disposition: String? = null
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
                        historyRequests.incrementAndGet()
                        val number = body.toString(Charsets.UTF_8).substringAfter("page=").substringBefore('&').toInt()
                        val page = historyPage?.invoke(number) ?: history
                        if (page == null) ex.reply(byteArrayOf(), 404)
                        else ex.reply(json.encodeToString(page).toByteArray())
                    }
                    ex.requestMethod == "PUT" -> {
                        beforePutResponse?.invoke()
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
                            val data = current ?: ClipboardData(
                                type = "File", dataName = "photo.png", hasData = true,
                                hash = record(1).hash, size = payload.size.toLong()
                            )
                            ex.reply(json.encodeToString(data).toByteArray())
                        }
                    }
                    path == "/api/current" ->
                        ex.reply("""{"id":"$oneClipId","type":"image","hasImage":true,"timestamp":1000}""".toByteArray())
                    path.endsWith("/data") || "/file/" in path || "/api/image/" in path -> {
                        downloads.incrementAndGet()
                        transferred.addAndGet(payload.size)
                        disposition?.let { ex.responseHeaders.set("Content-Disposition", it) }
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
        return listOfNotNull(result.item)
    }

    @Test fun onlySavedFilesCanBecomeLocalAttachments() {
        val path = "content://example.invalid/document"
        current = ClipboardData(text = path)
        val literal = poll().single()
        assertTrue(literal.isText)
        assertEquals(path, literal.text)
        current = ClipboardData(type = "File", text = path)
        assertTrue(poll().isEmpty())
        assertEquals(0, downloads.get())
        current = ClipboardData(type = "File", dataName = "hello.txt", hasData = true)
        assertFalse(poll().single().isText)
        assertEquals(1, downloads.get())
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

    @Test fun lateHistoryAfterConditionalResponseDoesNotDownloadTheCurrentImageAgain() {
        etag = "W/\"one\""
        val first = poll().single()
        assertTrue(poll().isEmpty())
        history = listOf(record(2))
        assertTrue(poll().isEmpty())
        assertTrue(poll().isEmpty())
        assertEquals(2, conditional.get())
        assertEquals(1, downloads.get())

        payload = original.reversedArray()
        etag = "\"two\""
        assertNotEquals(first.text, poll().single().text)
        assertEquals(2, downloads.get())
    }

    @Test fun changedOrMissingEtagKeepsAnUnchangedHashAndUpgradesOldValidators() {
        history = null
        etag = "\"old\""
        revision = "etag:\"old\""
        assertTrue(poll().isEmpty())
        assertEquals(1, conditional.get())
        etag = "\"new\""
        assertNotNull(poll().single())
        etag = "\"newer\""
        assertTrue(poll().isEmpty())
        etag = null
        assertTrue(poll().isEmpty())
        assertEquals(1, downloads.get())
        payload = original.reversedArray()
        assertEquals(1, poll().size)
        assertEquals(2, downloads.get())
    }

    @Test fun repeatedFullHistoryPageStopsWhenItDoesNotAddItems() {
        poll()
        val records = List(50) { record(2).copy(hash = "updated-$it") }
        historyPage = { page -> if (page <= 3) records else emptyList() }
        assertEquals(1, poll().size)
        assertEquals(3, historyRequests.get())
        assertEquals(2, downloads.get())
    }

    @Test fun overlappingHistoryPagesKeepNewerEditsAndContinueToTheLastPage() {
        poll()
        val first = List(50) { record(2).copy(hash = "entry-$it") }
        val second = first.takeLast(1) + List(49) { record(3).copy(hash = "next-$it") }
        val newest = record(4).copy(hash = first.first().hash)
        historyPage = { page ->
            when (page) {
                1 -> first
                2 -> second
                3 -> listOf(newest)
                else -> emptyList()
            }
        }
        assertEquals(newest.hash, poll().single().hash)
        assertEquals(4, historyRequests.get())
        assertEquals(2, downloads.get())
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

    private var pull = RemoteClipboardPull()
    private var stored: String? = null

    private fun target(account: String = "test", profile: String = "syncclipboard") =
        SyncTarget.read(mapOf(
            "server_address" to base, "server_profile_type" to profile, "username_$profile" to account
        ))

    private val saves = mutableListOf<String>()

    private fun fetch(
        account: String = "test",
        root: String? = null,
        readable: Boolean = true,
        profile: String = "syncclipboard",
        filter: SyncFilterPrefs.State = SyncFilterPrefs.State(),
        accept: (ClipboardData) -> Boolean = { true }
    ): SyncClient.FetchResult {
        return pull.fetch(
            target = target(account, profile),
            directory = root,
            canRead = { readable && it in saves },
            save = { _, _, _ -> "content://test/${saves.size}".also { saves += it } },
            filter = filter,
            accept = accept
        )
    }

    @Test fun savedProgressSurvivesRestartsWithoutMixingAccountsOrRewritingUnchangedState() {
        etag = "\"first\""
        pull.restore("""{"syncclipboard|$base":"etag:old"}""")
        val first = fetch()
        assertNotNull(first.item)
        pull.complete(target(), first) { stored = it }
        assertFalse(requireNotNull(stored).contains(base))
        pull = RemoteClipboardPull().apply { restore(requireNotNull(stored)) }
        val same = fetch()
        assertTrue(same.unchanged)
        pull.complete(target(), same) { fail("Unchanged progress should not write preferences") }

        val second = fetch(account = "other")
        assertNotNull(second.item)
        pull.complete(target(account = "other"), second) { stored = it }
        pull = RemoteClipboardPull().apply { restore(requireNotNull(stored)) }
        assertTrue(fetch().unchanged)
        assertTrue(fetch(account = "other").unchanged)
        assertEquals(2, downloads.get())
        assertEquals(3, conditional.get())
    }

    @Test fun failedProgressWriteDoesNotLoseThePendingFile() {
        val first = fetch()
        assertNotNull(first.item)
        try {
            pull.complete(target(), first) { throw IOException("write failed") }
            fail("Expected progress save to fail")
        } catch (_: IOException) {
            assertEquals(first.item, fetch().item)
        }
        pull.complete(target(), first) { stored = it }
        pull = RemoteClipboardPull().apply { restore(requireNotNull(stored)) }
        assertTrue(fetch().unchanged)
        assertEquals(1, downloads.get())
    }

    @Test fun disconnectedHistoryRetriesTheSavedFileAndOnlyCommitsOnSuccess() {
        etag = "\"a\""
        val first = fetch()
        val saved = requireNotNull(first.item)
        repeat(9) { assertEquals(saved, fetch().item) }
        assertEquals(9, conditional.get())
        assertEquals(1, downloads.get())
        assertEquals(4096, transferred.get())
        assertEquals(listOf(saved.text), saves)
        pull.complete(target(), first) { stored = it }
        assertNull(fetch().item)
        assertEquals(1, downloads.get())
    }

    @Test fun oneClipEventsRetryHistoryWithoutSavingAnotherCopy() {
        val first = fetch(profile = "oneclip")
        val image = requireNotNull(first.item)
        assertEquals(1_000_000L, image.remoteTimestamp)
        repeat(9) { assertEquals(image, fetch(profile = "oneclip").item) }
        assertEquals(listOf(image.text), saves)
        pull.complete(target(profile = "oneclip"), first) { stored = it }
        pull = RemoteClipboardPull().apply { restore(requireNotNull(stored)) }
        assertNull(fetch(profile = "oneclip").item)
        assertEquals(1, downloads.get())
        oneClipId = "two"
        assertNotEquals(image.text, requireNotNull(fetch(profile = "oneclip").item).text)
        assertEquals(2, downloads.get())
    }

    @Test fun clearingOneClipDoesNotAcknowledgeThePendingItem() {
        val first = fetch(profile = "oneclip")
        oneClipId = ""
        val empty = fetch(profile = "oneclip")
        assertNull(empty.item)
        assertNotEquals(first.revision, empty.revision)
        pull.complete(target(profile = "oneclip"), empty) { stored = it }
        oneClipId = "one"
        assertNotNull(fetch(profile = "oneclip").item)
        assertEquals(2, downloads.get())
    }

    @Test fun emptyOneClipSelectionClearsOnlyItsOwnSavedRevision() {
        pull.complete(target(), fetch()) { stored = it }
        oneClipId = "empty"
        val oneClip = target(profile = "oneclip")
        pull.complete(oneClip, fetch(profile = "oneclip")) { stored = it }
        oneClipId = ""
        pull.complete(oneClip, fetch(profile = "oneclip")) { stored = it }
        pull = RemoteClipboardPull().apply { restore(requireNotNull(stored)) }
        assertTrue(fetch().unchanged)
        oneClipId = "empty"
        assertNotNull(fetch(profile = "oneclip").item)
        assertEquals(3, downloads.get())
    }

    @Test fun pendingImportSurvivesLateHistoryAndAChangedValidator() {
        etag = "\"one\""
        val first = requireNotNull(fetch().item)
        history = listOf(record(2))
        assertEquals(first, fetch().item)
        etag = "\"two\""
        assertEquals(first, fetch().item)
        assertEquals(first, fetch().item)
        assertEquals(1, downloads.get())
        assertEquals(1, saves.size)
    }

    @Test fun newerSelectionReplacesTheUncommittedFileWithoutReplayingIt() {
        val first = requireNotNull(fetch().item)
        payload = original.reversedArray()
        history = history.orEmpty() + record(2)
        val newer = requireNotNull(fetch().item)
        assertNotEquals(first.text, newer.text)
        assertEquals(newer, fetch().item)
        assertEquals(2, downloads.get())
        assertNull(fetch { false }.item)
    }

    @Test fun rejectedSelectionDoesNotReintroducePreviousPendingFile() {
        assertNotNull(fetch().item)
        payload = original.reversedArray()
        history = history.orEmpty() + record(2)
        val rejected = fetch { false }
        assertNull(rejected.item)
        assertFalse(rejected.unchanged)
        assertEquals(1, downloads.get())
    }

    @Test fun pendingFilesAreScopedToAccountAndDirectoryAndMustStillExist() {
        val a = requireNotNull(fetch().item)
        val b = requireNotNull(fetch(account = "other").item)
        val c = requireNotNull(fetch(account = "other", root = "dir").item)
        val d = requireNotNull(fetch(account = "other", root = "dir", readable = false).item)
        assertEquals(4, setOf(a.text, b.text, c.text, d.text).size)
        assertEquals(d, fetch(account = "other", root = "dir").item)
        assertEquals(4, downloads.get())
    }

    @Test fun switchingBetweenCurrentAndHistoryApisKeepsTheValidator() {
        etag = "\"a\""
        val saved = requireNotNull(fetch().item)
        history = null
        assertEquals(saved, fetch().item)
        history = listOf(record(1))
        assertEquals(saved, fetch().item)
        assertEquals(2, conditional.get())
        assertEquals(1, downloads.get())
    }

    @Test fun shortProviderReadsDoNotDuplicateSavedFilesOrAcceptTruncatedContent() {
        fun chunks(bytes: ByteArray) = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(len, 37))
        }
        assertTrue(SyncClient.contentMatches(chunks(original), original))
        assertTrue(SyncClient.contentMatches(chunks(byteArrayOf()), byteArrayOf()))
        assertFalse(SyncClient.contentMatches(chunks(original.copyOf(original.size - 1)), original))
        assertFalse(SyncClient.contentMatches(chunks(original + 1.toByte()), original))
        assertFalse(SyncClient.contentMatches(chunks(original.reversedArray()), original))
    }

    @Test fun theServerCanEchoTheUploadBeforeAcknowledgingIt() = runBlocking {
        val echoes = UploadEchoes()
        val name = "截图 1 + 2 #%.png"
        val hash = HashUtils.calculateFileHash(name, payload)
        val checks = CopyOnWriteArrayList<Boolean>()
        beforePutResponse = {
            checks += echoes.matches("a", hash, name, payload.size.toLong())
            checks += echoes.matches("a", payload)
            checks += echoes.matches("b", payload)
            checks += echoes.snapshot().isEmpty()
        }
        val sent = echoes.upload("a") { started ->
            SyncClient.putSyncClipboardFile("$base/sub/SYNCCLIPBOARD.JSON", "test", "test", name, payload, started)
        }
        assertEquals(listOf("/sub/file/$name", "/sub/SYNCCLIPBOARD.JSON"), uploads)
        assertEquals(List(2) { listOf(true, true, false, true) }.flatten(), checks)
        assertEquals(payload.size.toLong(), requireNotNull(sent).size)
        val saved = Json.encodeToString(echoes.snapshot())
        val restored = UploadEchoes().apply { restore(Json.decodeFromString(saved)) }
        assertTrue(restored.matches("a", payload))
        assertFalse(restored.matches("a", payload.reversedArray()))
    }

    @Test fun rejectedUploadDoesNotSuppressALaterRemoteFile() = runBlocking {
        val echoes = UploadEchoes()
        offline = true
        val observed = AtomicBoolean()
        beforePutResponse = { observed.set(echoes.matches("a", payload)) }
        try {
            echoes.upload("a") { started ->
                SyncClient.putSyncClipboardFile(base, "test", "test", "photo.png", payload, started)
            }
            fail("Expected the server to reject the file")
        } catch (_: IOException) {
            assertTrue(observed.get())
        }
        assertFalse(echoes.matches("a", payload))
        assertTrue(echoes.snapshot().isEmpty())
    }

    @Test fun consecutiveScreenshotsAndTextUseOnlySuccessfulRecentFiles() = runBlocking {
        var now = 1000L
        val echoes = UploadEchoes { now }
        val second = original.reversedArray()
        echoes.upload("a") { it(original) }
        echoes.upload("a") { it(second) }
        assertNull(echoes.upload("a") { })
        assertTrue(echoes.matches("a", original))
        assertTrue(echoes.matches("a", second))
        assertFalse(echoes.matches("b", second))
        now += 600_001L
        assertFalse(echoes.matches("a", original))
        assertFalse(echoes.matches("a", second))
    }

    @Test fun knownOversizeIsSkippedBeforeTheRequestAndHiddenSizesAreCheckedOnResponse() {
        val limit = SyncFilterPrefs.State(maxFileSizeValue = 1L, maxFileSizeUnit = SyncFilterPrefs.FileSizeUnit.KB)
        assertNull(fetch(filter = limit).item)
        assertEquals(0, downloads.get())
        current = ClipboardData(type = "File", dataName = "photo.png", hasData = true, hash = record(1).hash)
        val skipped = fetch(filter = limit)
        assertNull(skipped.item)
        pull.complete(target(), skipped) { stored = it }
        repeat(5) { assertNull(fetch(filter = limit).item) }
        assertEquals(1, downloads.get())
        assertNull(fetch(profile = "oneclip", filter = limit).item)
        assertEquals(2, downloads.get())
        assertTrue(saves.isEmpty())
    }

    @Test fun chunkedBodiesStopAtTheLimitAndExactLengthIsAccepted() {
        val chunks = ByteArrayInputStream(ByteArray(128 * 1024))
        chunks.source().buffer().asResponseBody().use {
            assertNull(SyncClient.readWithinLimit(it, 1024L))
            assertTrue(chunks.available() in 1 until 128 * 1024)
        }
        val exact = Buffer().write(original).asResponseBody()
        assertArrayEquals(original, SyncClient.readWithinLimit(exact, original.size.toLong()))
        val declared = Buffer().write(original).asResponseBody(contentLength = original.size.toLong())
        assertNull(SyncClient.readWithinLimit(declared, 4095L))
    }

    @Test fun sizeLimitIncludesAnExactKilobyteEvenWithUnknownRemoteSize() {
        payload = original.copyOf(1024)
        current = ClipboardData(type = "File", dataName = "photo.png", hasData = true, hash = record(1).hash)
        val limit = SyncFilterPrefs.State(maxFileSizeValue = 1L, maxFileSizeUnit = SyncFilterPrefs.FileSizeUnit.KB)
        assertNotNull(fetch(filter = limit).item)
        assertEquals(1, saves.size)
        assertTrue(limit.copy(maxFileSizeValue = Long.MAX_VALUE).acceptsFile(null, 1L))
    }

    @Test fun externalTextUsesDecodedCodePointsAndIgnoresItsTransportFilename() {
        val filter = SyncFilterPrefs.State(blockedExtensions = setOf("txt"), minTextChars = 2, maxTextChars = 2)
        fun receive(text: String): String? {
            payload = text.toByteArray()
            current = ClipboardData(
                type = "Text", text = "preview", dataName = "data.txt", hasData = true,
                hash = HashUtils.sha256(payload)
            )
            return fetch(filter = filter).item?.text
        }
        assertEquals("😀𠀀", receive("😀𠀀"))
        assertNull(receive("🙂"))
        assertNull(receive("abc"))
        assertNull(receive("a".repeat(100)))
        assertTrue(saves.isEmpty())
    }

    @Test fun historyFileNameAndOneClipImageAreCheckedBeforeSaving() {
        val blocked = SyncFilterPrefs.extensions("  .JPG, .PNG，ZIp  jpg ")
        assertEquals(setOf("jpg", "png", "zip"), blocked)
        val filter = SyncFilterPrefs.State(blockedExtensions = blocked)
        val first = fetch(filter = filter)
        assertNull(first.item)
        pull.complete(target(), first) { stored = it }
        assertEquals(0, downloads.get())
        history = listOf(record(2).copy(hash = "new-file"))
        disposition = "attachment; filename=album.ZIP"
        assertNull(fetch(filter = filter).item)
        assertEquals(1, downloads.get())
        assertNull(fetch(profile = "oneclip", filter = filter).item)
        assertTrue(saves.isEmpty())
    }

    private fun PendingUploads.drain(target: SyncTarget) {
        while (true) {
            val entry = next(target) ?: return
            SyncClient.putSyncClipboardText(target.address, target.username, target.password, entry.content)
            complete(entry)
        }
    }

    @Test fun delayedEventsAndPendingCopiesNeverReachTheNewServer() {
        val other = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val received = CopyOnWriteArrayList<String>()
        other.createContext("/") { exchange ->
            exchange.use {
                val body = it.requestBody.bufferedReader().use { reader -> reader.readText() }
                received += json.decodeFromString<ClipboardData>(body).text
                it.reply(byteArrayOf())
            }
        }
        other.start()
        try {
            val settings = mapOf("server_address" to base, "quick_sync" to true)
            val a = ClipboardUploadSession.refresh(null, settings, 100)!!
            val b = ClipboardUploadSession.refresh(
                a, settings + ("server_address" to "http://127.0.0.1:${other.address.port}"), 200
            )!!
            val queue = PendingUploads()
            fun copy(session: ClipboardUploadSession, time: Long, value: String) {
                if (session.accepts(time)) queue.enqueue(session.target, ClipboardContent(value))
            }
            copy(a, 150, "first")
            copy(b, 150, "first")
            queue.drain(b.target)
            assertTrue(received.isEmpty())
            copy(b, 250, "second")
            queue.drain(b.target)
            assertEquals(listOf("second"), received.toList())
            assertEquals("first", queue.next(a.target)?.content)
            queue.drain(a.target)
            assertEquals(listOf("/SyncClipboard.json"), uploads.toList())
            assertTrue(queue.snapshot().isEmpty())
        } finally {
            other.stop(0)
        }
    }

    @Test fun differentServerCannotDrainOfflineItemsAfterProcessRestart() {
        fun target(path: String) = SyncTarget.read(mapOf("server_address" to "$base/$path"))
        val a = target("a")
        val b = target("b")
        var queue = PendingUploads()
        offline = true
        queue.enqueue(a, ClipboardContent("for A"))
        assertThrows(IOException::class.java) { queue.drain(a) }
        val saved = json.encodeToString(queue.snapshot())
        queue = PendingUploads().apply { restore(json.decodeFromString(saved)) }
        offline = false
        queue.drain(b)
        assertTrue(uploads.isEmpty())
        queue.enqueue(b, ClipboardContent("for B"))
        queue.drain(b)
        queue.drain(a)
        assertEquals(listOf("/b/SyncClipboard.json", "/a/SyncClipboard.json"), uploads.toList())
    }
}

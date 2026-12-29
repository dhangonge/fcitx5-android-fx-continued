package org.fcitx.fcitx5.android.clipboardsync.network

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import org.fcitx.fcitx5.android.clipboardsync.SyncFilterPrefs
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import java.io.IOException
import java.io.InputStream
import java.net.URLDecoder
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.concurrent.TimeUnit

internal typealias IncomingFile = (fileName: String, bytes: ByteArray, mimeType: String) -> String?

object SyncClient {
    class StaleClipboardContentException(message: String, cause: Throwable? = null) : IOException(message, cause)

    enum class ServerBackend {
        SYNCCLIPBOARD,
        ONECLIP,
        CLIPCASCADE;

        companion object {
            fun fromProfileType(profileType: String?): ServerBackend {
                return when {
                    profileType.equals("oneclip", ignoreCase = true) -> ONECLIP
                    profileType.equals("clipcascade", ignoreCase = true) -> CLIPCASCADE
                    else -> SYNCCLIPBOARD
                }
            }
        }
    }

    internal data class FetchResult(
        val item: ClipboardData?,
        val revision: String?,
        val unchanged: Boolean = false
    )

    private const val TAG = "FcitxClipboardSync"
    private const val SYNCCLIPBOARD_HISTORY_PAGE_SIZE = 50
    private const val SAVED_URI_READY_RETRY_COUNT = 10
    private const val SAVED_URI_READY_RETRY_DELAY_MS = 150L
    private val ONECLIP_UNSUPPORTED_FILE_TYPES = setOf("code", "file")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val OCTET_STREAM_TYPE = "application/octet-stream".toMediaType()

    internal fun fetchClipboard(
        save: IncomingFile,
        serverUrl: String,
        username: String,
        pass: String,
        backend: ServerBackend,
        lastRevision: String? = null,
        filter: SyncFilterPrefs.State = SyncFilterPrefs.State(),
        preDownloadFilter: (ClipboardData) -> Boolean = { true }
    ): FetchResult {
        val download = Download(save, filter, preDownloadFilter)
        val result = when (backend) {
            ServerBackend.SYNCCLIPBOARD -> fetchSyncClipboard(
                download = download,
                serverUrl = serverUrl,
                username = username,
                pass = pass,
                lastRevision = lastRevision
            )

            ServerBackend.ONECLIP -> fetchOneClipClipboard(
                download = download,
                serverUrl = serverUrl,
                lastRevision = lastRevision
            )

            ServerBackend.CLIPCASCADE -> {
                throw UnsupportedOperationException("ClipCascade uses a live websocket session instead of polling")
            }
        }
        val item = result.item
        return if (item != null && !filter.accepts(item)) result.copy(item = null) else result
    }

    private class Download(
        val save: IncomingFile,
        private val filter: SyncFilterPrefs.State,
        private val accept: (ClipboardData) -> Boolean
    ) {
        fun allows(data: ClipboardData) = filter.accepts(data, metadataOnly = true) && accept(data)

        fun read(body: ResponseBody?, name: String, text: Boolean): ByteArray? {
            if (body == null) return null
            if (!text && !filter.acceptsFile(name, body.contentLength())) return null
            // A Unicode code point needs at most four bytes in UTF-8. Check character counts after decoding.
            val limit = if (text) filter.maxTextChars?.times(4L) else filter.maxFileSizeBytes
            return readWithinLimit(body, limit)
        }
    }

    internal fun readWithinLimit(body: ResponseBody, limit: Long?): ByteArray? {
        val length = body.contentLength()
        val maximum = minOf(limit ?: Long.MAX_VALUE, Int.MAX_VALUE.toLong())
        if (length > maximum) return null
        // request() leaves the bytes buffered for bytes() and stops reading an oversized chunked response.
        if (length < 0 && body.source().request(maximum + 1L)) return null
        return body.bytes()
    }

    fun putClipboard(
        context: Context,
        serverUrl: String,
        username: String,
        pass: String,
        backend: ServerBackend,
        content: String,
        onFileRead: (ByteArray) -> Unit = {}
    ) {
        when (backend) {
            ServerBackend.SYNCCLIPBOARD -> putSyncClipboard(
                context = context,
                serverUrl = serverUrl,
                username = username,
                pass = pass,
                content = content,
                onFileRead = onFileRead
            )

            ServerBackend.ONECLIP -> putOneClip(
                context = context,
                serverUrl = serverUrl,
                content = content,
                onFileRead = onFileRead
            )

            ServerBackend.CLIPCASCADE -> runBlocking {
                val client = ClipCascadeClient(
                    serverUrl = serverUrl,
                    username = username,
                    password = pass
                )
                try {
                    client.connect { }
                    val outgoing = buildClipCascadeClipboardData(context, content, onFileRead)
                    client.sendClipboard(
                        payload = outgoing.payload,
                        type = outgoing.type,
                        filename = outgoing.filename
                    )
                } finally {
                    client.close()
                }
            }
        }
    }

    fun testConnection(
        serverUrl: String,
        username: String,
        pass: String,
        backend: ServerBackend
    ): Result<String> {
        return try {
            val request = when (backend) {
                ServerBackend.SYNCCLIPBOARD -> {
                    val (_, jsonUrl) = getBaseAndJsonUrl(serverUrl)
                    Request.Builder()
                        .url(jsonUrl)
                        .header("Authorization", Credentials.basic(username, pass))
                        .get()
                        .build()
                }

                ServerBackend.ONECLIP -> {
                    val historyUrl = oneClipUrl(serverUrl, "/api/current")
                    Request.Builder()
                        .url(historyUrl)
                        .get()
                        .build()
                }

                ServerBackend.CLIPCASCADE -> {
                    return runBlocking {
                        runCatching {
                            ClipCascadeClient(serverUrl, username, pass).testConnection()
                        }
                    }
                }
            }

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    Result.success("Connection Successful: ${response.code}")
                } else {
                    Result.failure(IOException("HTTP ${response.code}: ${response.message}"))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "[Test] Error", e)
            Result.failure(e)
        }
    }

    private fun fetchSyncClipboard(
        download: Download,
        serverUrl: String,
        username: String,
        pass: String,
        lastRevision: String?
    ): FetchResult {
        fetchSyncClipboardHistory(
            download = download,
            serverUrl = serverUrl,
            username = username,
            pass = pass,
            lastRevision = lastRevision
        )?.let { return it }

        return fetchSyncClipboardCurrent(
            download = download,
            serverUrl = serverUrl,
            username = username,
            pass = pass,
            lastRevision = decodeSyncClipboardHistoryCursor(lastRevision)?.currentRevision ?: lastRevision
        )
    }

    // The current endpoint supplies an HTTP validator. History only carries the content hash.
    @Serializable
    private data class CurrentRevision(val etag: String? = null, val token: String? = null) {
        fun encode(): String? = when {
            etag == null -> token
            token?.startsWith(REVISION_HASH_PREFIX) == true -> REVISION_CURRENT_PREFIX + json.encodeToString(this)
            else -> REVISION_ETAG_PREFIX + etag
        }

        companion object {
            fun decode(value: String?): CurrentRevision = when {
                value == null -> CurrentRevision()
                value.startsWith(REVISION_CURRENT_PREFIX) -> runCatching {
                    json.decodeFromString<CurrentRevision>(value.removePrefix(REVISION_CURRENT_PREFIX))
                }.getOrElse { CurrentRevision() }
                value.startsWith(REVISION_ETAG_PREFIX) -> CurrentRevision(etag = value.removePrefix(REVISION_ETAG_PREFIX))
                else -> CurrentRevision(token = value)
            }
        }
    }

    private fun fetchSyncClipboardCurrent(
        download: Download,
        serverUrl: String,
        username: String,
        pass: String,
        lastRevision: String?
    ): FetchResult {
        val previous = CurrentRevision.decode(lastRevision)
        val (partialData, newEtag) = fetchClipboardJson(serverUrl, username, pass, previous.etag)
        if (partialData == null) {
            val revision = previous.copy(etag = newEtag ?: previous.etag).encode()
            return FetchResult(null, revision, unchanged = true)
        }
        val token = buildRevisionToken(partialData)
        val revision = CurrentRevision(newEtag, token).encode()
        val unchanged = if (previous.token != null && token != null) {
            token == previous.token
        } else {
            newEtag != null && newEtag == previous.etag
        }
        if (unchanged) {
            return FetchResult(null, revision, unchanged = true)
        }
        if (!download.allows(partialData)) return FetchResult(null, revision)

        val data = downloadDetails(download, serverUrl, username, pass, partialData)
        return FetchResult(data, revision)
    }

    private fun fetchSyncClipboardHistory(
        download: Download,
        serverUrl: String,
        username: String,
        pass: String,
        lastRevision: String?
    ): FetchResult? {
        val cursor = decodeSyncClipboardHistoryCursor(lastRevision)
        if (cursor == null) {
            val bootstrapPage = querySyncClipboardHistoryPage(
                serverUrl = serverUrl,
                username = username,
                pass = pass,
                page = 1,
                modifiedAfter = null
            ) ?: return null

            val bootstrapCursor = buildBootstrapHistoryCursor(bootstrapPage)

            val currentResult = fetchSyncClipboardCurrent(
                download = download,
                serverUrl = serverUrl,
                username = username,
                pass = pass,
                lastRevision = lastRevision
            )

            return bootstrapCursor?.let { currentResult.withHistory(it) } ?: currentResult
        }

        val queriedRecords = linkedMapOf<String, SyncClipboardHistoryRecord>()
        var page = 1
        while (true) {
            val pageRecords = querySyncClipboardHistoryPage(
                serverUrl = serverUrl,
                username = username,
                pass = pass,
                page = page,
                modifiedAfter = cursor.modifiedAfter
            ) ?: return null
            val count = queriedRecords.size
            for (record in pageRecords) {
                val id = syncClipboardHistoryProfileId(record)
                val old = queriedRecords[id]
                if (old == null || historyRecordModifiedAtMillis(record) > historyRecordModifiedAtMillis(old)) {
                    queriedRecords[id] = record
                }
            }
            // Some servers ignore page and keep returning the same full page.
            if (pageRecords.size < SYNCCLIPBOARD_HISTORY_PAGE_SIZE || queriedRecords.size == count) break
            page += 1
        }

        val sortedRecords = filterAndSortHistoryRecords(queriedRecords.values, cursor)
        if (sortedRecords.isEmpty()) {
            // Re-selecting a previous item does not necessarily advance history.
            return fetchSyncClipboardCurrent(
                download, serverUrl, username, pass, cursor.currentRevision
            ).withHistory(cursor)
        }

        val nextCursor = advanceSyncClipboardHistoryCursor(cursor, sortedRecords)
        // The IME imports only the last eligible item. Resolve it before fetching any payload.
        for (record in sortedRecords.asReversed()) {
            if (record.isDeleted) continue
            val metadata = historyRecordToClipboardData(record)
            if (!download.allows(metadata)) continue
            val revision = buildRevisionToken(metadata)
            if (revision != null && revision == CurrentRevision.decode(cursor.currentRevision).token) {
                return FetchResult(null, cursor.currentRevision, unchanged = true).withHistory(nextCursor)
            }
            val data = if (record.hasData) {
                downloadSyncClipboardHistoryData(download, serverUrl, username, pass, record, metadata)
            } else {
                metadata
            }
            return FetchResult(data, revision).withHistory(nextCursor)
        }
        return FetchResult(null, cursor.currentRevision).withHistory(nextCursor)
    }

    private fun FetchResult.withHistory(cursor: SyncClipboardHistoryCursor): FetchResult =
        copy(revision = encodeSyncClipboardHistoryCursor(cursor.copy(currentRevision = revision)))

    private fun fetchOneClipClipboard(
        download: Download,
        serverUrl: String,
        lastRevision: String?
    ): FetchResult {
        val currentRequest = Request.Builder()
            .url(oneClipUrl(serverUrl, "/api/current"))
            .get()
            .build()

        client.newCall(currentRequest).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Failed to load OneClip current item: ${response.code} ${response.message}")
            }

            val item = json.decodeFromString<ClipboardData>(response.body?.string().orEmpty())
            if (item.id.isBlank()) {
                // An empty selection also supersedes a file waiting for history to reconnect.
                return FetchResult(null, null)
            }
            val revision = buildOneClipRevision(item)

            if (revision == lastRevision) {
                return FetchResult(null, revision, unchanged = true)
            }
            if (!download.allows(item)) {
                return FetchResult(null, revision)
            }

            val normalizedType = item.type.lowercase(Locale.ROOT)
            if (normalizedType == "image" || item.hasImage) {
                val imageData = downloadOneClipImage(
                    download = download,
                    serverUrl = serverUrl,
                    itemId = item.id,
                    timestamp = item.timestamp
                )
                return FetchResult(imageData, revision)
            }
            if (normalizedType in ONECLIP_UNSUPPORTED_FILE_TYPES) {
                Log.d(TAG, "[Pull] Ignoring unsupported OneClip file-like item: type=$normalizedType id=${item.id}")
                return FetchResult(null, revision)
            }

            return FetchResult(
                item.copy(
                    type = "Text",
                    hash = item.id,
                    remoteTimestamp = (item.timestamp * 1000).toLong()
                ),
                revision
            )
        }
    }

    private fun putSyncClipboard(
        context: Context,
        serverUrl: String,
        username: String,
        pass: String,
        content: String,
        onFileRead: (ByteArray) -> Unit
    ) {
        val uri = content.toClipboardUriOrNull()
        if (uri == null) {
            putSyncClipboardText(serverUrl, username, pass, content)
            return
        }
        val fileName = getFileName(context, uri) ?: "unknown_file"
        val bytes = readClipboardUriBytes(context, uri)
            ?: throw StaleClipboardContentException("Clipboard URI is no longer readable")
        putSyncClipboardFile(serverUrl, username, pass, fileName, bytes, onFileRead)
    }

    private fun fileUrl(base: String, name: String) =
        base.toHttpUrl().newBuilder().addPathSegment("file").addPathSegment(name).build()

    internal fun putSyncClipboardFile(
        serverUrl: String,
        username: String,
        pass: String,
        fileName: String,
        bytes: ByteArray,
        onFileRead: (ByteArray) -> Unit
    ) {
        val (baseUrl, jsonUrl) = getBaseAndJsonUrl(serverUrl)
        val credential = Credentials.basic(username, pass)
        val request = Request.Builder()
            .url(fileUrl(baseUrl, fileName))
            .header("Authorization", credential)
            .put(bytes.toRequestBody(OCTET_STREAM_TYPE))
            .build()

        onFileRead(bytes)
        client.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("File upload failed: ${it.code}")
        }
        // Let the server generate its own file hash.
        val data = ClipboardData(
            type = "File",
            text = fileName,
            hash = "",
            hasData = true,
            dataName = fileName,
            size = bytes.size.toLong()
        )
        uploadSyncClipboardJson(jsonUrl, credential, data)
    }

    internal fun putSyncClipboardText(serverUrl: String, username: String, pass: String, content: String) {
        val data = ClipboardData(
            type = "Text",
            text = content,
            hash = HashUtils.sha256(content),
            size = content.toByteArray().size.toLong()
        )
        uploadSyncClipboardJson(getBaseAndJsonUrl(serverUrl).second, Credentials.basic(username, pass), data)
    }

    private fun putOneClip(
        context: Context,
        serverUrl: String,
        content: String,
        onFileRead: (ByteArray) -> Unit
    ) {
        val uri = content.toClipboardUriOrNull()
        try {
            primeOneClipSession(serverUrl)
            if (uri != null && isImageUri(context, uri)) {
                val bytes = readClipboardUriBytes(context, uri)
                    ?: throw StaleClipboardContentException("Clipboard image URI is no longer readable: $uri")
                onFileRead(bytes)
                uploadOneClipImage(serverUrl, bytes)
            } else if (uri != null && !isReadableClipboardUri(context, uri)) {
                throw StaleClipboardContentException("Clipboard URI is no longer readable: $uri")
            } else {
                uploadOneClipText(serverUrl, content)
            }
        } catch (e: Exception) {
            Log.e(TAG, "[Push] OneClip upload failed", e)
            throw e
        }
    }

    @Throws(IOException::class)
    private fun fetchClipboardJson(
        serverUrl: String,
        username: String,
        pass: String,
        etag: String? = null
    ): Pair<ClipboardData?, String?> {
        val (_, jsonUrl) = getBaseAndJsonUrl(serverUrl)
        val credential = Credentials.basic(username, pass)
        val requestBuilder = Request.Builder()
            .url(jsonUrl)
            .header("Authorization", credential)
            .get()

        if (!etag.isNullOrEmpty()) {
            requestBuilder.header("If-None-Match", etag)
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            if (response.code == 304) {
                return null to (response.header("ETag") ?: etag)
            }

            if (!response.isSuccessful) {
                throw IOException("Failed to load current clipboard: ${response.code}")
            }

            val newEtag = response.header("ETag")
            var bodyString = response.body?.string() ?: ""
            if (bodyString.startsWith("\uFEFF")) {
                bodyString = bodyString.substring(1)
            }
            return json.decodeFromString<ClipboardData>(bodyString) to newEtag
        }
    }

    @Throws(IOException::class)
    private fun downloadDetails(
        download: Download,
        serverUrl: String,
        username: String,
        pass: String,
        data: ClipboardData
    ): ClipboardData? {
        if (!data.hasData || data.dataName.isEmpty()) {
            return data
        }

        val (baseUrl, _) = getBaseAndJsonUrl(serverUrl)
        val credential = Credentials.basic(username, pass)
        val fileReq = Request.Builder()
            .url(fileUrl(baseUrl, data.dataName))
            .header("Authorization", credential)
            .get()
            .build()

        var newData = data

        client.newCall(fileReq).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Failed to download file: $response")
            val bytes = download.read(response.body, data.dataName, data.isText) ?: return null

            if (data.hash.isNotEmpty()) {
                val calculatedHash = if (data.isText) {
                    HashUtils.sha256(bytes)
                } else {
                    val digest = HashUtils.sha256(bytes)
                    if (digest.equals(data.hash, ignoreCase = true)) digest
                    else HashUtils.fileHashFromDigest(data.dataName, digest)
                }

                if (!calculatedHash.equals(data.hash, ignoreCase = true)) {
                    val message = "[Pull] Hash mismatch"
                    if (data.isText) {
                        Log.w(TAG, "$message; continuing with downloaded text")
                    } else {
                        Log.w(TAG, "$message; ignoring downloaded file")
                        return data.copy(text = "")
                    }
                }
            }

            if (data.isText) {
                newData = data.copy(
                    text = String(bytes, Charsets.UTF_8),
                    mimeType = "text/plain"
                )
            } else {
                val mimeType = response.body?.contentType()?.toString().orEmpty()
                val saved = download.save(data.dataName, bytes, mimeType.ifBlank { "*/*" })
                newData = data.copy(
                    text = saved.orEmpty(),
                    size = bytes.size.toLong(),
                    mimeType = mimeType
                )
            }
        }

        return newData
    }

    private fun uploadSyncClipboardJson(url: String, credential: String, data: ClipboardData) {
        val jsonString = json.encodeToString(data)
        val body = jsonString.toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", credential)
            .put(body)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("SyncClipboard JSON upload failed: ${response.code} ${response.message}")
            }
        }
    }

    private fun uploadOneClipText(serverUrl: String, text: String) {
        val requestBody = json.encodeToString(OneClipUploadTextRequest(text))
            .toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(oneClipUrl(serverUrl, "/api/upload"))
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("OneClip text upload failed: ${response.code} ${response.message}")
            }

            val resultBody = response.body?.string().orEmpty()
            val result = runCatching { json.decodeFromString<OneClipUploadResponse>(resultBody) }.getOrNull()
            if (result != null && !result.status.equals("success", ignoreCase = true)) {
                throw IOException(result.message.ifBlank { "OneClip text upload failed" })
            }
        }
    }

    private fun uploadOneClipImage(serverUrl: String, bytes: ByteArray) {
        val base64Image = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val requestBody = json.encodeToString(OneClipUploadImageRequest(base64Image))
            .toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(oneClipUrl(serverUrl, "/api/upload-image"))
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("OneClip image upload failed: ${response.code} ${response.message}")
            }

            val resultBody = response.body?.string().orEmpty()
            val result = runCatching { json.decodeFromString<OneClipUploadResponse>(resultBody) }.getOrNull()
            if (result != null && !result.status.equals("success", ignoreCase = true)) {
                throw IOException(result.message.ifBlank { "OneClip image upload failed" })
            }
        }
    }

    private fun primeOneClipSession(serverUrl: String) {
        val warmupPaths = listOf("/", "/api/current")
        for (path in warmupPaths) {
            val request = Request.Builder()
                .url(oneClipUrl(serverUrl, path))
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("OneClip warmup failed for $path: ${response.code} ${response.message}")
                }
            }
        }
    }

    private fun downloadOneClipImage(
        download: Download,
        serverUrl: String,
        itemId: String,
        timestamp: Double
    ): ClipboardData? {
        val request = Request.Builder()
            .url(oneClipUrl(serverUrl, "/api/image/$itemId"))
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Failed to download OneClip image: ${response.code} ${response.message}")
            }

            val mimeType = response.body?.contentType()?.toString().orEmpty().ifBlank { "image/png" }
            val fileName = buildOneClipImageFileName(itemId, timestamp, mimeType)
            val bytes = download.read(response.body, fileName, text = false) ?: return null
            val savedUri = download.save(fileName, bytes, mimeType)

            return ClipboardData(
                id = itemId,
                type = "Image",
                text = savedUri.orEmpty(),
                hash = itemId,
                remoteTimestamp = (timestamp * 1000).toLong(),
                hasData = true,
                dataName = fileName,
                size = bytes.size.toLong(),
                mimeType = mimeType
            )
        }
    }

    fun saveIncomingBytes(
        context: Context,
        dirUri: Uri?,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = "*/*"
    ): Uri? {
        if (dirUri != null) {
            val savedInConfiguredDir = saveFile(
                context = context,
                dirUri = dirUri,
                fileName = fileName,
                bytes = bytes,
                mimeType = mimeType
            )
            if (savedInConfiguredDir != null) {
                return savedInConfiguredDir
            }
            Log.w(TAG, "[Pull] Failed to save file in configured directory, falling back to app cache")
        } else {
            Log.i(TAG, "[Pull] No download directory configured, saving incoming file to app cache")
        }
        return saveFileInAppCache(
            context = context,
            fileName = fileName,
            bytes = bytes
        )
    }

    fun buildClipCascadeImageFileName(filename: String?): String {
        val normalized = filename
            ?.substringAfterLast('/')
            ?.trim()
            .orEmpty()
        if (normalized.isNotEmpty()) {
            return normalized
        }
        return "ClipCascade-${System.currentTimeMillis()}.png"
    }

    fun guessClipCascadeImageMimeType(filename: String?): String {
        val extension = filename
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        return when (extension) {
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "image/png"
        }
    }

    fun buildClipCascadeClipboardData(
        context: Context,
        content: String,
        onFileRead: (ByteArray) -> Unit = {}
    ): ClipCascadeClipboardData {
        val uri = content.toClipboardUriOrNull()
        if (uri != null) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes != null) {
                val fileName = getFileName(context, uri) ?: "clipcascade-file"
                onFileRead(bytes)
                val payloadType = if (isImageUri(context, uri)) {
                    "image"
                } else {
                    "file_eager"
                }
                return ClipCascadeClipboardData(
                    payload = Base64.encodeToString(bytes, Base64.NO_WRAP),
                    type = payloadType,
                    filename = fileName
                )
            }
        }

        return ClipCascadeClipboardData(
            payload = content,
            type = "text"
        )
    }

    private fun saveFile(
        context: Context,
        dirUri: Uri,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = "*/*"
    ): Uri? {
        return try {
            val dir = DocumentFile.fromTreeUri(context, dirUri)
            if (dir != null && dir.isDirectory) {
                val targetFile = resolveWritableTargetFile(
                    context = context,
                    dir = dir,
                    fileName = fileName,
                    bytes = bytes,
                    mimeType = mimeType
                )
                if (targetFile != null) {
                    val (file, created) = targetFile
                    if (created) writeBytes(context, file.uri, bytes)
                    waitUntilReadable(context, file.uri, bytes.size)
                } else {
                    null
                }
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "[Pull] Failed to save file", e)
            null
        }
    }

    private fun saveFileInAppCache(
        context: Context,
        fileName: String,
        bytes: ByteArray
    ): Uri? {
        return try {
            val uri = ClipboardUriStore.saveIncoming(context, fileName, bytes)
            waitUntilReadable(context, uri, bytes.size)
        } catch (e: Exception) {
            Log.e(TAG, "[Pull] Failed to save file in app cache", e)
            null
        }
    }

    private fun resolveWritableTargetFile(
        context: Context,
        dir: DocumentFile,
        fileName: String,
        bytes: ByteArray,
        mimeType: String
    ): Pair<DocumentFile, Boolean>? {
        val existingFile = dir.findFile(fileName)?.takeIf { it.isFile }
        if (existingFile == null) {
            return dir.createFile(mimeType, fileName)?.let { it to true }
        }
        if (contentMatchesExisting(context, existingFile.uri, bytes)) {
            return existingFile to false
        }

        val contentHash = HashUtils.sha256(bytes).take(8)
        for (attempt in 0..99) {
            val candidateName = buildCollisionSafeFileName(fileName, contentHash, attempt)
            val candidateFile = dir.findFile(candidateName)?.takeIf { it.isFile }
            if (candidateFile == null) {
                Log.i(TAG, "[Pull] Using a separate file for different content")
                return dir.createFile(mimeType, candidateName)?.let { it to true }
            }
            if (contentMatchesExisting(context, candidateFile.uri, bytes)) {
                return candidateFile to false
            }
        }

        throw IOException("Unable to find writable SAF target for $fileName")
    }

    private fun buildCollisionSafeFileName(
        fileName: String,
        contentHash: String,
        attempt: Int
    ): String {
        val lastDot = fileName.lastIndexOf('.')
        val hasExtension = lastDot > 0 && lastDot < fileName.length - 1
        val baseName = if (hasExtension) fileName.substring(0, lastDot) else fileName
        val extension = if (hasExtension) fileName.substring(lastDot + 1) else ""
        val suffix = if (attempt == 0) contentHash else "$contentHash-$attempt"
        val normalizedBase = baseName.ifBlank { "clip" }
        return if (extension.isNotEmpty()) {
            "$normalizedBase-$suffix.$extension"
        } else {
            "$normalizedBase-$suffix"
        }
    }

    private fun writeBytes(context: Context, uri: Uri, bytes: ByteArray) {
        val resolver = context.contentResolver
        val stream = runCatching { resolver.openOutputStream(uri, "rwt") }
            .getOrNull()
            ?: resolver.openOutputStream(uri, "wt")
            ?: throw IOException("Failed to open output stream for $uri")

        stream.use {
            it.write(bytes)
            it.flush()
        }
    }

    private fun contentMatchesExisting(context: Context, uri: Uri, bytes: ByteArray): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { contentMatches(it, bytes) } == true
        }.getOrDefault(false)
    }

    internal fun contentMatches(input: InputStream, bytes: ByteArray): Boolean {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var offset = 0
        while (offset < bytes.size) {
            // DocumentsProviders may return short reads for a complete file.
            val read = input.read(buffer, 0, minOf(buffer.size, bytes.size - offset))
            if (read <= 0) return false
            for (index in 0 until read) {
                if (buffer[index] != bytes[offset + index]) return false
            }
            offset += read
        }
        return input.read() == -1
    }

    private fun waitUntilReadable(context: Context, uri: Uri, expectedSize: Int): Uri? {
        repeat(SAVED_URI_READY_RETRY_COUNT) { attempt ->
            val isReadable = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    var total = 0
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count <= 0) break
                        total += count
                        if (total >= expectedSize) break
                    }
                    if (expectedSize <= 0) {
                        total == 0 && input.read() == -1
                    } else {
                        total >= expectedSize
                    }
                } == true
            }.getOrDefault(false)
            if (isReadable) {
                return uri
            }
            if (attempt < SAVED_URI_READY_RETRY_COUNT - 1) {
                Thread.sleep(SAVED_URI_READY_RETRY_DELAY_MS)
            }
        }
        Log.w(TAG, "[Pull] Saved file is not readable yet")
        return null
    }

    private fun buildOneClipImageFileName(itemId: String, timestamp: Double, mimeType: String): String {
        val normalizedSubtype = mimeType
            .substringAfter('/', "png")
            .substringBefore(';')
            .substringBefore('+')
            .lowercase(Locale.ROOT)
            .let {
                when (it) {
                    "jpeg" -> "jpg"
                    "svg+xml" -> "svg"
                    else -> it.ifBlank { "png" }
                }
            }
        val unixSeconds = timestamp.toLong().takeIf { it > 0 } ?: System.currentTimeMillis() / 1000
        return "OneClip-$unixSeconds-$itemId.$normalizedSubtype"
    }

    private fun querySyncClipboardHistoryPage(
        serverUrl: String,
        username: String,
        pass: String,
        page: Int,
        modifiedAfter: String?
    ): List<SyncClipboardHistoryRecord>? {
        val (baseUrl, _) = getBaseAndJsonUrl(serverUrl)
        val credential = Credentials.basic(username, pass)
        val formBody = FormBody.Builder()
            .add("page", page.toString())
            .apply {
                modifiedAfter
                    ?.takeIf { it.isNotBlank() }
                    ?.let { add("modifiedAfter", it) }
            }
            .build()

        val request = Request.Builder()
            .url("${baseUrl}api/history/query")
            .header("Authorization", credential)
            .post(formBody)
            .build()

        client.newCall(request).execute().use { response ->
            if (response.code == 404 || response.code == 405) {
                return null
            }
            if (!response.isSuccessful) {
                throw IOException("Failed to query SyncClipboard history: ${response.code} ${response.message}")
            }

            val body = response.body?.string().orEmpty()
            return json.decodeFromString(body)
        }
    }

    private fun buildBootstrapHistoryCursor(
        records: List<SyncClipboardHistoryRecord>
    ): SyncClipboardHistoryCursor? {
        val newestModifiedAt = records.maxOfOrNull(::historyRecordModifiedAtMillis) ?: return null
        val seenIds = records
            .filter { historyRecordModifiedAtMillis(it) == newestModifiedAt }
            .map(::syncClipboardHistoryProfileId)
            .distinct()
        return buildHistoryCursor(newestModifiedAt, seenIds)
    }

    private fun filterAndSortHistoryRecords(
        records: Collection<SyncClipboardHistoryRecord>,
        cursor: SyncClipboardHistoryCursor
    ): List<SyncClipboardHistoryRecord> {
        val cursorMillis = parseIsoTimestampMillis(cursor.modifiedAfter)
        val seenIds = cursor.seenProfileIdsAtModifiedAfter.toHashSet()
        return records.asSequence()
            .filter { record ->
                val modifiedAt = historyRecordModifiedAtMillis(record)
                when {
                    modifiedAt > cursorMillis -> true
                    modifiedAt < cursorMillis -> false
                    else -> syncClipboardHistoryProfileId(record) !in seenIds
                }
            }
            .sortedWith(
                compareBy<SyncClipboardHistoryRecord>(
                    ::historyRecordModifiedAtMillis,
                    ::historyRecordCreateAtMillis
                ).thenBy(::syncClipboardHistoryProfileId)
            )
            .toList()
    }

    private fun advanceSyncClipboardHistoryCursor(
        current: SyncClipboardHistoryCursor,
        records: List<SyncClipboardHistoryRecord>
    ): SyncClipboardHistoryCursor {
        var latestModifiedAt = parseIsoTimestampMillis(current.modifiedAfter)
        val seenIds = current.seenProfileIdsAtModifiedAfter.toMutableSet()
        for (record in records) {
            val modifiedAt = historyRecordModifiedAtMillis(record)
            val profileId = syncClipboardHistoryProfileId(record)
            when {
                modifiedAt > latestModifiedAt -> {
                    latestModifiedAt = modifiedAt
                    seenIds.clear()
                    seenIds += profileId
                }

                modifiedAt == latestModifiedAt -> {
                    seenIds += profileId
                }
            }
        }
        return buildHistoryCursor(latestModifiedAt, seenIds.toList())
    }

    private fun buildHistoryCursor(
        modifiedAfterMillis: Long,
        seenIds: List<String>
    ): SyncClipboardHistoryCursor {
        return SyncClipboardHistoryCursor(
            modifiedAfter = OffsetDateTime.ofInstant(
                Instant.ofEpochMilli(modifiedAfterMillis),
                ZoneOffset.UTC
            ).toString(),
            seenProfileIdsAtModifiedAfter = seenIds.distinct().sorted()
        )
    }

    private fun encodeSyncClipboardHistoryCursor(cursor: SyncClipboardHistoryCursor): String {
        val serialized = json.encodeToString(cursor)
        return REVISION_SYNCCLIPBOARD_HISTORY_PREFIX + serialized.encodeUtf8().base64()
    }

    private fun decodeSyncClipboardHistoryCursor(revision: String?): SyncClipboardHistoryCursor? {
        val encoded = revision
            ?.takeIf { it.startsWith(REVISION_SYNCCLIPBOARD_HISTORY_PREFIX) }
            ?.removePrefix(REVISION_SYNCCLIPBOARD_HISTORY_PREFIX)
            ?: return null
        return runCatching {
            val jsonText = encoded.decodeBase64()?.utf8() ?: return null
            json.decodeFromString<SyncClipboardHistoryCursor>(jsonText)
        }.getOrNull()
    }

    private fun historyRecordToClipboardData(record: SyncClipboardHistoryRecord): ClipboardData {
        return ClipboardData(
            id = syncClipboardHistoryProfileId(record),
            type = record.type,
            text = record.text,
            hash = record.hash,
            hasData = record.hasData,
            size = record.size,
            remoteTimestamp = historyRecordModifiedAtMillis(record)
        )
    }

    private fun downloadSyncClipboardHistoryData(
        download: Download,
        serverUrl: String,
        username: String,
        pass: String,
        record: SyncClipboardHistoryRecord,
        metadata: ClipboardData
    ): ClipboardData? {
        val (baseUrl, _) = getBaseAndJsonUrl(serverUrl)
        val credential = Credentials.basic(username, pass)
        val profileId = syncClipboardHistoryProfileId(record)
        val request = Request.Builder()
            .url("${baseUrl}api/history/$profileId/data")
            .header("Authorization", credential)
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Failed to download SyncClipboard history data: ${response.code} ${response.message}")
            }

            val mimeType = response.body?.contentType()?.toString().orEmpty().ifBlank { "application/octet-stream" }
            val fileName = extractSyncClipboardHistoryFileName(
                response.header("Content-Disposition"),
                record,
                mimeType
            )

            val bytes = download.read(response.body, fileName, metadata.isText) ?: return null
            if (metadata.isText) {
                return metadata.copy(
                    text = String(bytes, Charsets.UTF_8),
                    dataName = fileName,
                    size = bytes.size.toLong(),
                    mimeType = "text/plain"
                )
            }

            val savedUri = download.save(fileName, bytes, mimeType)
            return metadata.copy(
                text = savedUri.orEmpty(),
                dataName = fileName,
                size = bytes.size.toLong(),
                mimeType = mimeType
            )
        }
    }

    private fun extractSyncClipboardHistoryFileName(
        contentDisposition: String?,
        record: SyncClipboardHistoryRecord,
        mimeType: String
    ): String {
        contentDisposition
            ?.substringAfter("filename*=", "")
            ?.takeIf { it.isNotBlank() }
            ?.substringBefore(';')
            ?.trim()
            ?.trim('"')
            ?.substringAfter("''", "")
            ?.let {
                return URLDecoder.decode(it, Charsets.UTF_8.name())
            }

        contentDisposition
            ?.substringAfter("filename=", "")
            ?.takeIf { it.isNotBlank() }
            ?.substringBefore(';')
            ?.trim()
            ?.trim('"')
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        val baseName = "SyncClipboard-${record.hash.lowercase(Locale.ROOT)}"
        if (record.type.equals("Image", ignoreCase = true) || mimeType.startsWith("image/")) {
            return "$baseName.${extensionFromMimeType(mimeType, "png")}"
        }
        return "$baseName.${extensionFromMimeType(mimeType, "bin")}"
    }

    private fun extensionFromMimeType(mimeType: String, fallback: String): String {
        return mimeType
            .substringAfter('/', fallback)
            .substringBefore(';')
            .substringBefore('+')
            .lowercase(Locale.ROOT)
            .let {
                when (it) {
                    "jpeg" -> "jpg"
                    "plain" -> "txt"
                    else -> it.ifBlank { fallback }
                }
            }
    }

    private fun syncClipboardHistoryProfileId(record: SyncClipboardHistoryRecord): String {
        return "${record.type}-${record.hash}"
    }

    private fun historyRecordModifiedAtMillis(record: SyncClipboardHistoryRecord): Long {
        return parseIsoTimestampMillis(record.lastModified.ifBlank { record.createTime })
    }

    private fun historyRecordCreateAtMillis(record: SyncClipboardHistoryRecord): Long {
        return parseIsoTimestampMillis(record.createTime.ifBlank { record.lastModified })
    }

    private fun parseIsoTimestampMillis(value: String): Long {
        if (value.isBlank()) {
            return 0L
        }
        return runCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }
            .getOrElse { 0L }
    }

    private fun getFileName(context: Context, uri: Uri): String? {
        var result: String? = null
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, null, null, null, null)
            }.getOrNull()?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index != -1) {
                        result = cursor.getString(index)
                    }
                }
            }
        }
        if (result == null) {
            result = uri.path
            if (result != null) {
                val cut = result.lastIndexOf('/')
                if (cut != -1) {
                    result = result.substring(cut + 1)
                }
            }
        }
        return result
    }

    private fun isImageUri(context: Context, uri: Uri): Boolean {
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?: getFileName(context, uri)?.substringAfterLast('.', "")?.let { extension ->
                when (extension.lowercase(Locale.ROOT)) {
                    "png" -> "image/png"
                    "jpg", "jpeg" -> "image/jpeg"
                    "webp" -> "image/webp"
                    "gif" -> "image/gif"
                    else -> null
                }
            }

        return mimeType?.startsWith("image/") == true
    }

    internal fun isReadableClipboardUri(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { true } == true
        }.getOrDefault(false)
    }

    private fun readClipboardUriBytes(context: Context, uri: Uri): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
    }

    private fun String.toClipboardUriOrNull(): Uri? {
        return if (startsWith("content://") || startsWith("file://")) Uri.parse(this) else null
    }

    private fun buildRevisionToken(data: ClipboardData): String? {
        return when {
            data.hash.isNotBlank() -> REVISION_HASH_PREFIX + data.type + ":" + data.hash.lowercase(Locale.ROOT)
            data.id.isNotBlank() && !data.hasData -> REVISION_ONECLIP_PREFIX + data.id
            data.hasData -> {
                val metadata = HashUtils.sha256(json.encodeToString(data))
                // Without a validator a file can be replaced in place. Recheck at least once a minute.
                val window = if (data.timestamp > 0.0) 0L else System.currentTimeMillis() / 60_000L
                "file:$metadata:$window"
            }
            data.text.isNotBlank() -> REVISION_TEXT_PREFIX + HashUtils.sha256(data.text)
            else -> null
        }
    }

    private fun buildOneClipRevision(data: ClipboardData): String {
        val timestampPart = data.timestamp
            .takeIf { it > 0.0 }
            ?.toString()
            .orEmpty()
        val contentPart = when {
            data.text.isNotBlank() -> HashUtils.sha256(data.text)
            data.hasImage -> "image"
            else -> data.type.lowercase(Locale.ROOT)
        }
        return buildString {
            append(REVISION_ONECLIP_PREFIX)
            append(data.id)
            if (timestampPart.isNotEmpty()) {
                append(':')
                append(timestampPart)
            }
            if (contentPart.isNotEmpty()) {
                append(':')
                append(contentPart)
            }
        }
    }

    private fun resolveUrl(url: String): String {
        val trimmed = url.trim()
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    private fun getBaseAndJsonUrl(serverUrl: String): Pair<String, String> {
        var url = resolveUrl(serverUrl)
        if (url.endsWith("SyncClipboard.json", ignoreCase = true)) {
            val base = url.dropLast("SyncClipboard.json".length)
            return base to url
        }
        if (!url.endsWith("/")) url += "/"
        return url to "${url}SyncClipboard.json"
    }

    private fun oneClipUrl(serverUrl: String, path: String): String {
        val base = resolveUrl(serverUrl).trimEnd('/')
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        return base + normalizedPath
    }

    private const val REVISION_CURRENT_PREFIX = "synccurrent:"
    private const val REVISION_ETAG_PREFIX = "etag:"
    private const val REVISION_HASH_PREFIX = "hash:"
    private const val REVISION_SYNCCLIPBOARD_HISTORY_PREFIX = "synchistory:"
    private const val REVISION_TEXT_PREFIX = "text:"
    private const val REVISION_ONECLIP_PREFIX = "oneclip:"
}

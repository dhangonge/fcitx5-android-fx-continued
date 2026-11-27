/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice.cloud

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.URI

enum class CloudService { ASR, CORRECTION }

// Not a data class: never include a key in toString(), logs or exception messages.
class CloudEndpoint(val baseUrl: String, val model: String, val apiKey: String, val enabled: Boolean) {
    internal fun checkedBase(): HttpUrl {
        val uri = runCatching { URI(baseUrl) }.getOrNull()
        val url = baseUrl.toHttpUrlOrNull()
        if (url == null || !url.isHttps || uri == null || uri.rawAuthority.isNullOrEmpty() ||
            uri.rawAuthority.contains('@') || uri.rawQuery != null || uri.rawFragment != null ||
            baseUrl.length > 4096 || model.isBlank() || model.length > 512 || model.any(Char::isISOControl) ||
            apiKey.isEmpty() || apiKey.length > 4096 || apiKey.any { it.code !in 33..126 }) {
            throw VoiceCloudException(VoiceCloudException.Reason.INVALID_ENDPOINT)
        }
        return url
    }
}

class VoiceCloudException(val reason: Reason) : IOException(reason.name) {
    enum class Reason {
        INVALID_ENDPOINT, DISABLED, UNAUTHORIZED, RATE_LIMITED, TIMEOUT, NETWORK, HTTP,
        EMPTY_RESPONSE, INVALID_RESPONSE, CORRECTION_REJECTED
    }
}

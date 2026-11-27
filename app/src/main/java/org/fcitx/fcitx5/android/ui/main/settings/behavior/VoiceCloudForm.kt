/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.fcitx.fcitx5.android.input.voice.cloud.CloudEndpoint
import java.net.URI

internal sealed interface CloudFormResult {
    class Ready(val endpoint: CloudEndpoint) : CloudFormResult
    enum class Invalid : CloudFormResult { URL, MODEL, KEY }
}

internal fun validateCloudForm(address: String, model: String, key: String, saved: CloudEndpoint?): CloudFormResult {
    val base = address.trim().trimEnd('/')
    val parsed = base.toHttpUrlOrNull()
    val uri = runCatching { URI(base) }.getOrNull()
    if (parsed == null || !parsed.isHttps || uri?.rawAuthority == null || uri.rawUserInfo != null ||
        uri.rawAuthority.contains('@') || uri.rawQuery != null || uri.rawFragment != null) {
        return CloudFormResult.Invalid.URL
    }
    val id = model.trim()
    if (id.isEmpty() || id.any(Char::isISOControl)) return CloudFormResult.Invalid.MODEL
    // Bind the old key to the full base path, not merely the domain (shared API gateways).
    val secret = key.trim().ifEmpty { saved?.takeIf { it.baseUrl.trimEnd('/') == base }?.apiKey.orEmpty() }
    if (secret.isEmpty() || secret.any { it.code !in 33..126 }) return CloudFormResult.Invalid.KEY
    return CloudFormResult.Ready(CloudEndpoint(base, id, secret, false))
}

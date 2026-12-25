/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.update

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object UpdateRepositoryPolicy {
    private const val TTL_MS = 2 * 60 * 1000L

    fun select(releases: JsonArray, includePrerelease: Boolean): JsonObject? =
        releases.asSequence().map { it.jsonObject }.firstOrNull {
            it["draft"]?.jsonPrimitive?.booleanOrNull != true &&
                (includePrerelease || it["prerelease"]?.jsonPrimitive?.booleanOrNull == false)
        }

    fun canReuse(cached: ReleaseInfo?, forceRefresh: Boolean, now: Long): Boolean =
        !forceRefresh && cached != null && !cached.isStale && cached.fetchedAt > 0 &&
            now - cached.fetchedAt in 0 until TTL_MS

    fun fallback(cached: ReleaseInfo?, failure: Exception): ReleaseInfo =
        cached?.copy(isStale = true) ?: throw failure
}

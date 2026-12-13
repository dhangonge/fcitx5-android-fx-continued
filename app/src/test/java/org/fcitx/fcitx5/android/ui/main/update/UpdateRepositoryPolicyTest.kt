/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.update

import java.io.IOException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRepositoryPolicyTest {
    private val releases = Json.parseToJsonElement("""[
        {"tag_name":"draft", "draft":true, "prerelease":false},
        {"tag_name":"nightly", "prerelease":true},
        {"tag_name":"0.1.3-Vega-2", "prerelease":false}
    ]""").jsonArray
    private val cached = ReleaseInfo("tag", "release", "", emptyList(), fetchedAt = 2345L)

    @Test fun stableSkipsDraftsAndPrereleases() {
        val release = UpdateRepositoryPolicy.select(releases, false)!!
        assertEquals("0.1.3-Vega-2", release.getValue("tag_name").jsonPrimitive.content)
    }

    @Test fun previewIncludesNightly() {
        val release = UpdateRepositoryPolicy.select(releases, true)!!
        assertEquals("nightly", release.getValue("tag_name").jsonPrimitive.content)
    }

    @Test fun failurePreservesPersistedTimeAndRequiresRetry() {
        val persisted = Json.decodeFromString<ReleaseInfo>(Json.encodeToString(cached))
        val fallback = UpdateRepositoryPolicy.fallback(persisted, IOException("offline"))
        assertTrue(fallback.isStale)
        assertEquals(2345L, fallback.fetchedAt)
        assertFalse(UpdateRepositoryPolicy.canReuse(fallback, false, 3000L))
        assertThrows(IOException::class.java) { UpdateRepositoryPolicy.fallback(null, IOException()) }
    }

    @Test fun manualRefreshAndExpiryBypassCache() {
        assertTrue(UpdateRepositoryPolicy.canReuse(cached, false, 3000L))
        assertFalse(UpdateRepositoryPolicy.canReuse(cached, true, 3000L))
        assertFalse(UpdateRepositoryPolicy.canReuse(cached, false, 123000L))
    }
}

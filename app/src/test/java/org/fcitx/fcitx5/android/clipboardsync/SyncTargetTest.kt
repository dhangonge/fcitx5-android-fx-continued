/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SyncTargetTest {
    private fun target(
        address: String = "https://a.invalid",
        user: String = "alice",
        password: String = "test-only",
        profile: String = "syncclipboard"
    ) = SyncTarget.read(mapOf(
        "server_profile_type" to profile,
        "server_address" to address,
        "username_$profile" to user,
        "password_$profile" to password
    ))

    private val queue = PendingUploads()
    private val a = target()
    private val b = target("https://b.invalid")

    @Test fun missingOrExplicitlyClearedAddressesNeverSelectAnotherServer() {
        assertEquals("", SyncTarget.read(emptyMap<String, String>()).address)
        val settings = mapOf(
            "server_profile_type" to "syncclipboard",
            "server_address_custom" to "https://a.invalid",
            "server_address_syncclipboard" to "https://b.invalid"
        )
        assertEquals("https://b.invalid", SyncTarget.read(settings).address)
        val cleared = SyncTarget.read(settings + ("server_address" to "   "))
        assertEquals("", cleared.address)
        assertNull(queue.enqueue(cleared, "private"))
        assertEquals("", SyncTarget.read(settings - "server_address_syncclipboard").address)
        assertEquals("", SyncTarget.read(settings - "server_profile_type").address)
    }

    @Test fun legacyProfileInferenceDoesNotOverrideAnExplicitChoice() {
        val old = mapOf("server_address" to " http://192.168.10.45:8899 ")
        assertEquals("oneclip", SyncTarget.read(old).profileKey)
        val chosen = SyncTarget.read(old + ("server_profile_type" to "syncclipboard"))
        assertEquals("syncclipboard", chosen.profileKey)
        assertEquals("http://192.168.10.45:8899", chosen.address)
        val selfHosted = mapOf("server_address" to "https://a.invalid")
        assertEquals("custom", SyncTarget.read(selfHosted).profileKey)
    }

    @Test fun switchingServersWhileOfflineAndRestartingDoesNotRedirectUploads() {
        queue.enqueue(a, "offline-a")
        assertNull(queue.next(b))
        queue.enqueue(b, "new-b")
        val serialized = Json.encodeToString(queue.snapshot())
        assertFalse(serialized.contains("test-only"))
        assertFalse(serialized.contains("alice"))
        val restored = PendingUploads().apply { restore(Json.decodeFromString(serialized)) }
        assertEquals("new-b", restored.next(b)?.content)
        restored.complete(restored.next(b)!!)
        assertNull(restored.next(b))
        assertEquals("offline-a", restored.next(a)?.content)
    }

    @Test fun oldQueueWithoutDestinationIsNeverDrained() {
        queue.restore(Json.decodeFromString("""[{"content":"old","enqueuedAt":1}]"""))
        assertNull(queue.next(a))
        assertNull(queue.next(b))
        queue.enqueue(a, "old")
        assertEquals(2, queue.snapshot().size)
        assertEquals("old", queue.next(a)?.content)
    }

    @Test fun accountAndProfileAreIsolatedButPasswordRotationKeepsQueue() {
        queue.enqueue(a, "a")
        assertNull(queue.next(target(user = "bob")))
        assertNull(queue.next(target(profile = "custom")))
        val updated = target(password = "updated")
        assertFalse(updated.matches(a))
        assertEquals("a", queue.next(updated)?.content)
        assertNull(queue.enqueue(target(address = ""), "missing target"))
    }

    @Test fun echoAndLateCompletionCannotDropOtherEntries() {
        val inFlight = queue.enqueue(a, "same")!!
        queue.enqueue(b, "same")
        queue.enqueue(a, "other")
        val repeated = queue.enqueue(a, "same")!!
        assertFalse(queue.complete(inFlight))
        assertNull(queue.next(b, repeated))
        assertSame(repeated, queue.next(a, repeated))
        assertTrue(queue.acknowledge(a, "same"))
        assertEquals("other", queue.next(a)?.content)
        assertEquals("same", queue.next(b)?.content)
    }

    @Test fun boundedQueueKeepsNewestAndDeduplicatesPerTarget() {
        repeat(70) { queue.enqueue(a, it.toString()) }
        assertEquals(50, queue.snapshot().size)
        assertEquals("20", queue.next(a)?.content)
        queue.enqueue(a, "20")
        assertEquals("21", queue.next(a)?.content)
        assertEquals(50, queue.snapshot().size)
    }
}

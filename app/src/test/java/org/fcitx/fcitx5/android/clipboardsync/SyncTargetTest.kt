/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContent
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

    @Test fun manualUploadsAndBlankAddressesDoNotSubscribeToClipboardChanges() {
        val settings = mapOf("server_address" to a.address)
        assertNull(ClipboardUploadSession.refresh(null, settings, 10))
        assertNull(ClipboardUploadSession.refresh(null, settings + ("quick_sync" to false), 10))
        assertNull(ClipboardUploadSession.refresh(null, mapOf("quick_sync" to true), 10))
        val active = ClipboardUploadSession.refresh(null, settings + ("quick_sync" to true), 20)!!
        assertNull(ClipboardUploadSession.refresh(active, settings + ("quick_sync" to false), 30))
        assertNull(ClipboardUploadSession.refresh(active, mapOf("quick_sync" to true, "server_address" to " "), 30))
    }

    @Test fun refreshKeepsTheCopyTimeBoundaryUntilTheAccountChanges() {
        val settings = mapOf(
            "quick_sync" to true,
            "server_address" to a.address,
            "server_profile_type" to a.profileKey,
            "username_syncclipboard" to a.username
        )
        val first = ClipboardUploadSession.refresh(null, settings, 10)!!
        val same = ClipboardUploadSession.refresh(first, settings + ("sync_interval" to 20), 30)!!
        assertSame(first, same)
        assertTrue(same.accepts(20))
        val other = ClipboardUploadSession.refresh(same, settings + ("username_syncclipboard" to "bob"), 40)!!
        assertFalse(other.accepts(20))
        assertFalse(other.accepts(40))
        assertTrue(other.accepts(41))
        assertTrue(other.accepts(null))
        assertEquals("bob", other.target.username)
    }

    @Test fun reEnablingSyncDoesNotReplayCopiesFromThePausedInterval() {
        val settings = mapOf("quick_sync" to true, "server_address" to a.address)
        val first = ClipboardUploadSession.refresh(null, settings, 10)
        val stopped = ClipboardUploadSession.refresh(first, settings + ("quick_sync" to false), 20)
        val resumed = ClipboardUploadSession.refresh(stopped, settings, 30)!!
        assertFalse(resumed.accepts(15))
        assertFalse(resumed.accepts(25))
        assertTrue(resumed.accepts(35))
    }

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
        assertNull(queue.enqueue(cleared, ClipboardContent("private")))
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

    @Test fun explicitEmptyAccountDoesNotReturnToDefaultsAfterSwitchingProfiles() {
        val settings = mapOf(
            "server_profile_type" to "syncclipboard",
            "server_address" to "https://a.invalid",
            "username_syncclipboard" to "",
            "password_syncclipboard" to "",
            "username_custom" to "other",
            "password_custom" to "other-test",
            "username" to "last-user",
            "password" to "last-test",
            SyncTarget.MIGRATION_VERSION_KEY to 1
        )
        val cleared = SyncTarget.read(settings)
        assertEquals("", cleared.username)
        assertEquals("", cleared.password)
        val other = SyncTarget.select(settings, "custom", "https://b.invalid")
        assertEquals("other", other.username)
        assertEquals("other-test", other.password)
        val restored = SyncTarget.select(settings + ("username" to other.username), "syncclipboard", cleared.address)
        assertTrue(cleared.matches(restored))
        assertTrue(SyncTarget.legacyAccountChanges(settings).isEmpty())
    }

    @Test fun singleAccountMigrationKeepsTheOriginalPairTogether() {
        val old = mapOf("server_address" to "https://a.invalid", "username" to "alice", "password" to "kept")
        val before = SyncTarget.read(old)
        val other = SyncTarget.select(old, "syncclipboard", "https://b.invalid")
        assertNotEquals(before.username, other.username)
        assertNotEquals(before.password, other.password)
        val migrated = old + SyncTarget.legacyAccountChanges(old)
        assertEquals("alice", migrated["username_custom"])
        assertEquals("kept", migrated["password_custom"])
        assertTrue(before.matches(SyncTarget.read(migrated)))
        val next = SyncTarget.select(migrated, "syncclipboard", "https://b.invalid")
        assertNotEquals(before.username, next.username)
        assertNotEquals(before.password, next.password)
    }

    @Test fun aGlobalAccountMirrorIsNeverMixedIntoAPartialProfile() {
        val existing = mapOf(
            "server_profile_type" to "syncclipboard",
            "server_address" to "https://a.invalid",
            "username_syncclipboard" to "alice",
            "username" to "other",
            "password" to "foreign-test",
            "password_custom" to "custom-test"
        )
        val migrated = existing + SyncTarget.legacyAccountChanges(existing)
        val current = SyncTarget.read(migrated)
        assertEquals("alice", current.username)
        assertNotEquals("foreign-test", current.password)
        assertEquals("custom-test", migrated["password_custom"])
        assertEquals("", SyncTarget.select(migrated, "oneclip", "https://b.invalid").password)
    }

    @Test fun removeOldSeededValuesOnlyDuringTheFirstMigration() {
        val old = mapOf(
            "server_profile_type" to "oneclip",
            "username_oneclip" to "admin",
            "password_oneclip" to "admin123",
            "password_clipcascade" to "123456"
        )
        val changes = SyncTarget.legacyAccountChanges(old)
        assertEquals("", changes["username_oneclip"])
        assertEquals("", changes["password_oneclip"])
        assertEquals("admin123", changes["password_clipcascade"])
        assertTrue(SyncTarget.legacyAccountChanges(old + (SyncTarget.MIGRATION_VERSION_KEY to 1)).isEmpty())
    }

    @Test fun switchingServersWhileOfflineAndRestartingDoesNotRedirectUploads() {
        queue.enqueue(a, ClipboardContent("offline-a"))
        assertNull(queue.next(b))
        queue.enqueue(b, ClipboardContent("new-b"))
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
        queue.enqueue(a, ClipboardContent("old"))
        assertEquals(2, queue.snapshot().size)
        assertEquals("old", queue.next(a)?.content)
    }

    @Test fun accountAndProfileAreIsolatedButPasswordRotationKeepsQueue() {
        queue.enqueue(a, ClipboardContent("a"))
        assertNull(queue.next(target(user = "bob")))
        assertNull(queue.next(target(profile = "custom")))
        val updated = target(password = "updated")
        assertFalse(updated.matches(a))
        assertEquals("a", queue.next(updated)?.content)
        assertNull(queue.enqueue(target(address = ""), ClipboardContent("missing target")))
    }

    @Test fun echoAndLateCompletionCannotDropOtherEntries() {
        val inFlight = queue.enqueue(a, ClipboardContent("same"))!!
        queue.enqueue(b, ClipboardContent("same"))
        queue.enqueue(a, ClipboardContent("other"))
        val repeated = queue.enqueue(a, ClipboardContent("same"))!!
        assertFalse(queue.complete(inFlight))
        assertNull(queue.next(b, repeated))
        assertSame(repeated, queue.next(a, repeated))
        assertTrue(queue.acknowledge(a, ClipboardContent("same")))
        assertEquals("other", queue.next(a)?.content)
        assertEquals("same", queue.next(b)?.content)
    }

    @Test fun typedPathAndDocumentSurviveOfflineQueueIndependently() {
        val path = "content://example.invalid/document"
        val literal = ClipboardContent(path)
        val file = ClipboardContent(path, attachment = true)
        queue.enqueue(a, literal)
        queue.enqueue(a, file)
        assertEquals(2, queue.snapshot().size)
        val restored = PendingUploads()
        restored.restore(Json.decodeFromString(Json.encodeToString(queue.snapshot())))
        assertEquals(false, restored.next(a)?.attachment)
        assertTrue(restored.acknowledge(a, literal))
        assertEquals(true, restored.next(a)?.attachment)
        assertFalse(restored.acknowledge(a, literal))
        assertTrue(restored.acknowledge(a, file))
        assertNull(restored.next(a))
    }

    @Test fun oldAmbiguousQueueItemsAreNotReadOrSentAsPaths() {
        queue.restore(listOf(
            PendingUploadEntry("file:///test.txt", a.identity),
            PendingUploadEntry("content://example.invalid/test", a.identity),
            PendingUploadEntry("plain", a.identity)
        ))
        assertEquals("plain", queue.next(a)?.content)
        assertTrue(queue.acknowledge(a, ClipboardContent("plain")))
        assertNull(queue.next(a))
        assertNull(queue.enqueue(a, ClipboardContent("not a document", attachment = true)))
    }

    @Test fun boundedQueueKeepsNewestAndDeduplicatesPerTarget() {
        repeat(70) { queue.enqueue(a, ClipboardContent(it.toString())) }
        assertEquals(50, queue.snapshot().size)
        assertEquals("20", queue.next(a)?.content)
        queue.enqueue(a, ClipboardContent("20"))
        assertEquals("21", queue.next(a)?.content)
        assertEquals(50, queue.snapshot().size)
    }
}

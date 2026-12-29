/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.clipboardsync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadRetryTest {
    private fun target(address: String = "https://a.invalid", account: String = "alice", password: String = "test") =
        SyncTarget.read(mapOf(
            "server_address" to address,
            "server_profile_type" to "syncclipboard",
            "username_syncclipboard" to account,
            "password_syncclipboard" to password
        ))

    @Test fun repeatedAutomaticTriggersKeepTheFailureDeadline() {
        val retry = UploadRetry()
        val endpoint = target()
        assertTrue(retry.canAttempt(endpoint, 1_000))
        retry.failed(endpoint, 1_000)
        for (now in listOf(1_000L, 2_000L, 3_999L)) {
            assertFalse(retry.canAttempt(target(), now))
        }
        assertTrue(retry.canAttempt(endpoint, 4_000))
        retry.failed(endpoint, 4_000)
        assertFalse(retry.canAttempt(endpoint, 13_999))
        assertTrue(retry.canAttempt(endpoint, 14_000))
        retry.failed(endpoint, 14_000)
        assertFalse(retry.canAttempt(endpoint, 43_999))
        assertTrue(retry.canAttempt(endpoint, 44_000))
        retry.failed(endpoint, 44_000)
        assertFalse(retry.canAttempt(endpoint, 73_999))
        assertTrue(retry.canAttempt(endpoint, 74_000))
    }

    @Test fun changedServerOrAccountCanConnectImmediately() {
        val retry = UploadRetry()
        val endpoint = target()
        retry.failed(endpoint, 1_000)
        assertTrue(retry.canAttempt(target(address = "https://b.invalid"), 1_001))
        assertTrue(retry.canAttempt(target(account = "bob"), 1_001))
        assertTrue(retry.canAttempt(target(password = "updated"), 1_001))
        assertFalse(retry.canAttempt(endpoint, 1_001))
    }

    @Test fun successfulManualRetryClearsBackoffWithoutReleasingAnotherTarget() {
        val retry = UploadRetry()
        val endpoint = target()
        retry.failed(endpoint, 1_000)
        retry.succeeded(target(address = "https://b.invalid"))
        assertFalse(retry.canAttempt(endpoint, 1_001))
        retry.succeeded(endpoint)
        assertTrue(retry.canAttempt(endpoint, 1_001))
        retry.failed(endpoint, 2_000)
        assertTrue(retry.canAttempt(endpoint, 5_000))
    }
}

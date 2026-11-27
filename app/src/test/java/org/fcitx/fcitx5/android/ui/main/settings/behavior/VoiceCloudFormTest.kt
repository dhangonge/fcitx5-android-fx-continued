/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.input.voice.cloud.CloudEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VoiceCloudFormTest {
    private val base = "https://test.invalid/gateway/one/v1"
    private val saved = CloudEndpoint(base, "model", "test-only", true)

    @Test fun savingNeverActivatesAService() {
        val result = validateCloudForm("$base/", "new-model", "", saved) as CloudFormResult.Ready
        assertEquals("test-only", result.endpoint.apiKey)
        assertFalse(result.endpoint.enabled)
    }

    @Test fun changingHostPortOrBasePathRequiresANewKey() {
        for (changed in listOf("https://other.invalid/v1", "$base/tenant", "https://test.invalid:8443/gateway/one/v1")) {
            assertEquals(CloudFormResult.Invalid.KEY, validateCloudForm(changed, "model", "", saved))
        }
    }

    @Test fun rejectsAmbiguousOrInsecureTargets() {
        for (url in listOf("http://test.invalid", "https://user:pass@test.invalid", "https://@test.invalid",
            "$base?key=secret", "$base#fragment", "https:example.invalid", "https://test.invalid/a b")) {
            assertEquals(CloudFormResult.Invalid.URL, validateCloudForm(url, "model", "test-only", null))
        }
    }
}
